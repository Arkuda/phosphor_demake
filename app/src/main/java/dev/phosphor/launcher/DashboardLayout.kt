package dev.phosphor.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** User dashboard layout: versioned JSON, validated once at parse time. */
data class DashboardBlock(
    val id: String,
    val kind: Kind,
    val col: Int,
    val row: Int,
    val colSpan: Int,
    val rowSpan: Int,
    val options: JSONObject,
) {
    enum class Kind(val key: String) {
        CLOCK("clock"), WEATHER("weather"), SYSTEM("system"), NET("net"), QUICK("quick"),
        MONTH("month"), EVENTS("events"), MEDIA("media"), TASKS("tasks"), VOICE("voice");

        companion object {
            fun fromKey(key: String) = entries.firstOrNull { it.key == key }
        }
    }

    fun cell() = DashboardGrid.Cell(col, row, colSpan, rowSpan)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.key)
        .put("col", col)
        .put("row", row)
        .put("colSpan", colSpan)
        .put("rowSpan", rowSpan)
        .put("options", options)
}

data class DashboardLayout(
    val version: Int,
    val id: String,
    val name: String,
    val blocks: List<DashboardBlock>,
) {
    fun toJson(): String = JSONObject()
        .put("version", version)
        .put("id", id)
        .put("name", name)
        .put("blocks", JSONArray().apply { blocks.forEach { put(it.toJson()) } })
        .toString()

    companion object {
        const val SUPPORTED_VERSION = 1
        const val MAX_BLOCKS = 40

        /**
         * Null on any violation: unknown or future version, blank or duplicate
         * block ids, negative/out-of-grid sizes, unknown kind, bad clock options.
         */
        fun parse(raw: String): DashboardLayout? {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            if (root.optInt("version", -1) != SUPPORTED_VERSION) return null
            val id = root.optString("id", "").trim()
            val name = root.optString("name", "").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            val arr = root.optJSONArray("blocks") ?: return null
            if (arr.length() == 0 || arr.length() > MAX_BLOCKS) return null
            val seen = HashSet<String>()
            val blocks = ArrayList<DashboardBlock>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                val blockId = o.optString("id", "").trim()
                if (blockId.isEmpty() || !seen.add(blockId)) return null
                val kind = DashboardBlock.Kind.fromKey(o.optString("kind", "")) ?: return null
                val col = o.optInt("col", Int.MIN_VALUE)
                val row = o.optInt("row", Int.MIN_VALUE)
                val colSpan = o.optInt("colSpan", Int.MIN_VALUE)
                val rowSpan = o.optInt("rowSpan", Int.MIN_VALUE)
                if (col < 0 || row < 0 || colSpan < 1 || rowSpan < 1) return null
                if (col + colSpan > DashboardGrid.COLS || row + rowSpan > DashboardGrid.ROWS) return null
                val options = o.optJSONObject("options") ?: JSONObject()
                if (!validOptions(kind, options)) return null
                blocks.add(DashboardBlock(blockId, kind, col, row, colSpan, rowSpan, options))
            }
            return DashboardLayout(SUPPORTED_VERSION, id, name, blocks)
        }

        private fun validOptions(kind: DashboardBlock.Kind, o: JSONObject): Boolean {
            if (kind != DashboardBlock.Kind.CLOCK) return true
            val zone = o.optString("zone", "")
            if (zone.isNotEmpty() && runCatching { ZoneId.of(zone) }.isFailure) return false
            val fmt = o.optString("fmt", "24")
            return fmt == "24" || fmt == "12"
        }
    }
}