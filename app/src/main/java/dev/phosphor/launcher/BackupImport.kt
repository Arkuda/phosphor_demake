package dev.phosphor.launcher

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Import half of the portable format (B2): capped reads, an immutable plan
 * built once, one rollback snapshot through [AtomicFile], and serialized
 * applies so two imports or an import plus an edit can never interleave.
 * Nothing here resolves or launches anything from the file.
 */
object BackupImport {
    const val MAX_BYTES = 4 * 1024 * 1024

    sealed interface Read {
        data class Ok(val text: String) : Read
        object TooLarge : Read
        object Failed : Read
    }

    /**
     * Reads at most [MAX_BYTES] bytes so an oversize file is refused whole
     * instead of being truncated. The text is kept in memory; the URI is never
     * re-read between validation and apply.
     */
    fun readCapped(context: Context, uri: Uri): Read =
        try {
            context.contentResolver.openInputStream(uri)?.use { readStream(it) } ?: Read.Failed
        } catch (_: Exception) {
            Read.Failed
        }

    /** Capped drain of [stream]; oversize streams are refused, never truncated. */
    internal fun readStream(stream: java.io.InputStream): Read {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(chunk)
            if (n <= 0) break
            total += n
            if (total > MAX_BYTES) return Read.TooLarge
            buffer.write(chunk, 0, n)
        }
        return Read.Ok(buffer.toString("UTF-8"))
    }

    /** Immutable per-file view: present sections plus known fields in stored form. */
    data class Plan(
        val createdAt: String,
        val appVersion: String,
        val sections: List<BackupCodec.Section>,
        val values: Map<String, Any?>,
    ) {
        fun sectionsFor(set: Set<BackupCodec.Section>): List<BackupCodec.Section> =
            sections.filter { it in set }
    }

    fun plan(valid: BackupCodec.Validation.Ok): Plan {
        val root = valid.root
        val sectionsObj = root.getJSONObject("sections")
        val sections = mutableListOf<BackupCodec.Section>()
        val values = HashMap<String, Any?>()
        for (name in sectionsObj.keys()) {
            val section = BackupCodec.sectionFor(name) ?: continue
            sections.add(section)
            val obj = sectionsObj.getJSONObject(name)
            for (key in obj.keys()) {
                // Unknown keys never enter the plan, so they never reach prefs.
                val field = BackupCodec.field(key) ?: continue
                values[key] = when (field.type) {
                    BackupCodec.Type.BOOL -> obj.getBoolean(key)
                    BackupCodec.Type.INT -> obj.getInt(key)
                    else -> obj.get(key).toString()
                }
            }
        }
        return Plan(
            createdAt = root.optString("createdAt", ""),
            appVersion = root.optString("appVersion", ""),
            sections = sections,
            values = values,
        )
    }

    private fun snapshotFile(context: Context): AtomicFile =
        AtomicFile(File(context.noBackupFilesDir, "phosphor-rollback.json"))

    fun snapshotExists(context: Context): Boolean = snapshotFile(context).baseFile.exists()

    /** Current values of [keys]; a missing key is represented by `null`. */
    private fun currentValues(keys: List<String>, prefs: SharedPreferences): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        for (key in keys) {
            map[key] = when (val raw = prefs.all[key]) {
                is Boolean -> raw
                is Int -> raw
                is String -> raw
                else -> null
            }
        }
        return map
    }

    /** Persists [values] through [AtomicFile]; false when the snapshot failed. */
    private fun writeSnapshot(context: Context, values: Map<String, Any?>): Boolean =
        runCatching {
            val obj = JSONObject()
            for ((key, value) in values) {
                val entry = JSONObject()
                when (value) {
                    is Boolean -> { entry.put("t", "b"); entry.put("v", value) }
                    is Int -> { entry.put("t", "i"); entry.put("v", value) }
                    is String -> { entry.put("t", "s"); entry.put("v", value) }
                    else -> entry.put("t", "a")
                }
                obj.put(key, entry)
            }
            val file = snapshotFile(context)
            val out = file.startWrite()
            try {
                out.write(obj.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
            true
        }.getOrDefault(false)

    /** `null` value means the key was absent and must be removed on rollback. */
    fun readSnapshot(context: Context): Map<String, Any?>? =
        runCatching {
            val file = snapshotFile(context)
            if (!file.baseFile.exists()) return null
            val obj = JSONObject(String(file.readFully(), Charsets.UTF_8))
            val map = LinkedHashMap<String, Any?>()
            for (key in obj.keys()) {
                val entry = obj.getJSONObject(key)
                map[key] = when (entry.getString("t")) {
                    "b" -> entry.getBoolean("v")
                    "i" -> entry.getInt("v")
                    "s" -> entry.getString("v")
                    else -> null
                }
            }
            map
        }.getOrNull()

    fun deleteSnapshot(context: Context) {
        runCatching { snapshotFile(context).delete() }
    }

    sealed interface Apply {
        object Busy : Apply
        object SnapshotFailed : Apply
        data class CommitFailed(val verified: Boolean) : Apply
        object Ok : Apply
    }

    private val lock = Any()

    @Volatile
    private var busy = false

    /**
     * Applies [sections] present in the file: only fields the file describes
     * are written, empty values clear, missing fields never touch prefs, and
     * there is no `clear()`. One `commit()` on a worker thread; a false commit
     * restores the snapshot and verifies it, keeping rollback access on error.
     */
    fun apply(
        context: Context,
        prefs: SharedPreferences,
        plan: Plan,
        sections: Set<BackupCodec.Section>,
        onDone: (Apply) -> Unit,
    ) {
        synchronized(lock) {
            if (busy) {
                onDone(Apply.Busy)
                return
            }
            busy = true
        }
        val handler = Handler(Looper.getMainLooper())
        Thread {
            var result: Apply = Apply.Busy
            try {
                val keys = plan.sectionsFor(sections).flatMap { section ->
                    BackupCodec.fields.filter { it.section == section }
                }.map { it.key }.filter { it in plan.values }
                val snap = currentValues(keys, prefs)
                if (!writeSnapshot(context, snap)) {
                    result = Apply.SnapshotFailed
                } else {
                    lastSnapshot = snap
                    val editor = prefs.edit()
                    for ((key, value) in keys.map { it to plan.values[it] }) {
                        when (value) {
                            is Boolean -> editor.putBoolean(key, value)
                            is Int -> editor.putInt(key, value)
                            else -> editor.putString(key, value as String?)
                        }
                    }
                    if (editor.commit()) {
                        result = Apply.Ok
                    } else {
                        // Memory may already have changed; restore and verify.
                        restoreSnapshot(prefs)
                        result = Apply.CommitFailed(verifySnapshot(context, prefs))
                    }
                }
            } catch (_: Exception) {
                result = Apply.CommitFailed(false)
            } finally {
                synchronized(lock) { busy = false }
            }
            handler.post { onDone(result) }
        }.start()
    }

    /** Rolls back the last apply; the snapshot stays so rollback is repeatable. */
    fun rollback(context: Context, prefs: SharedPreferences, onDone: (Boolean) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        Thread {
            val ok = synchronized(lock) {
                val snap = readSnapshot(context) ?: return@synchronized false
                val editor = prefs.edit()
                for ((key, value) in snap) {
                    when (value) {
                        null -> editor.remove(key)
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                        else -> editor.putString(key, value as String?)
                    }
                }
                editor.commit()
            }
            handler.post { onDone(ok) }
        }.start()
    }

    private fun restoreSnapshot(prefs: SharedPreferences) {
        val snap = lastSnapshot ?: return
        val editor = prefs.edit()
        for ((key, value) in snap) {
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                else -> editor.putString(key, value as String?)
            }
        }
        editor.commit()
    }

    private var lastSnapshot: Map<String, Any?>? = null

    private fun verifySnapshot(context: Context, prefs: SharedPreferences): Boolean {
        val snap = lastSnapshot ?: return false
        return snap.all { (key, value) ->
            when (value) {
                null -> !prefs.contains(key)
                is Boolean -> prefs.getBoolean(key, false) == value
                is Int -> prefs.getInt(key, 0) == value
                else -> prefs.getString(key, null) == value
            }
        }
    }
}