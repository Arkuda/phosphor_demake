package dev.phosphor.launcher

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Reads the prefs snapshot for [BackupCodec] and writes the document over SAF off the UI thread. */
object BackupStore {

    fun suggestedName(): String =
        "phosphor-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".phosphor"

    @Suppress("DEPRECATION")
    fun appVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

    /** Stored values per registry key; `null` when the key is absent. */
    fun snapshot(prefs: SharedPreferences): Map<String, Any?> {
        val result = HashMap<String, Any?>()
        for (field in BackupCodec.fields) {
            result[field.key] = when (field.type) {
                BackupCodec.Type.BOOL -> if (prefs.contains(field.key)) prefs.getBoolean(field.key, false) else null
                BackupCodec.Type.INT -> if (prefs.contains(field.key)) prefs.getInt(field.key, 0) else null
                else -> prefs.getString(field.key, null)
            }
        }
        return result
    }

    fun build(context: Context, prefs: SharedPreferences, sections: Set<BackupCodec.Section>): String =
        BackupCodec.build(
            snapshot = snapshot(prefs),
            sections = sections,
            appVersion = appVersion(context),
            createdAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(),
        )

    /**
     * Writes [content] to [uri]; the success callback runs on the main thread and
     * only after the stream closed without an error. Cancel and write failures are
     * reported separately by the caller through [onResult].
     */
    fun writeAsync(context: Context, uri: Uri, content: String, onResult: (Boolean, String?) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        Thread {
            val error = runCatching {
                val bytes = content.toByteArray(Charsets.UTF_8)
                // Same cap as import; oversize documents fail whole, never truncated.
                if (bytes.size > BackupImport.MAX_BYTES) throw IllegalStateException("too-large")
                context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                    stream.write(bytes)
                    stream.flush()
                } ?: throw IllegalStateException("no-stream")
            }.exceptionOrNull()
            handler.post { onResult(error == null, error?.message) }
        }.start()
    }
}