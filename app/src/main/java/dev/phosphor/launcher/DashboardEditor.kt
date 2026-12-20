package dev.phosphor.launcher

import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Why a proposed cell cannot be committed right now. */
object EditorReason {
    const val OVERLAP = "overlap"
    const val BOUNDS = "bounds"
    const val SMALL = "small"
}

/**
 * Pure working copy of a dashboard draft: snapshots for undo/redo, grid-valid
 * moves, top-to-bottom free-spot search for new blocks. No Android view types,
 * so the unit tests drive it directly.
 */
class EditorDraft(initial: List<DashboardBlock>) {
    var blocks: MutableList<DashboardBlock> = initial.toMutableList()
        private set

    /** Font scale the minimum sizes were measured with; the editor keeps it in sync. */
    var fontScale = 1f
    private val undoStack = ArrayDeque<List<DashboardBlock>>()
    private val redoStack = ArrayDeque<List<DashboardBlock>>()

    private fun minsList(): List<Pair<Int, Int>> = blocks.map { DashboardGrid.minSizeFor(it.kind, fontScale) }

    internal fun setOptions(index: Int, zone: String, fmt: String) {
        val b = blocks.getOrNull(index) ?: return
        val opts = JSONObject(b.options.toString())
        if (zone == "system") opts.remove("zone") else opts.put("zone", zone)
        opts.put("fmt", fmt)
        blocks[index] = b.copy(options = opts)
    }

    fun canUndo() = undoStack.isNotEmpty()
    fun canRedo() = redoStack.isNotEmpty()

    fun undo(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(blocks.map { it })
        blocks = prev.toMutableList()
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(blocks.map { it })
        blocks = next.toMutableList()
        return true
    }

    private fun snapshot() {
        undoStack.addLast(blocks.map { it })
        redoStack.clear()
    }

    /** Null when [cell] for block [index] is allowed; [mins] has one entry per block plus the newcomer. */
    fun reasonFor(index: Int, cell: DashboardGrid.Cell, mins: List<Pair<Int, Int>>): String? {
        val min = mins.getOrElse(index) { 1 to 1 }
        if (cell.colSpan < min.first || cell.rowSpan < min.second) return EditorReason.SMALL
        if (cell.col < 0 || cell.row < 0 ||
            cell.col + cell.colSpan > DashboardGrid.COLS ||
            cell.row + cell.rowSpan > DashboardGrid.ROWS
        ) return EditorReason.BOUNDS
        blocks.forEachIndexed { i, b ->
            if (i == index) return@forEachIndexed
            val c = b.cell()
            if (c.col < cell.col + cell.colSpan && cell.col < c.col + c.colSpan &&
                c.row < cell.row + cell.rowSpan && cell.row < c.row + c.rowSpan
            ) return EditorReason.OVERLAP
        }
        return null
    }

    fun tryMove(index: Int, col: Int, row: Int): Boolean {
        val b = blocks.getOrNull(index) ?: return false
        val cell = DashboardGrid.Cell(col, row, b.colSpan, b.rowSpan)
        if (reasonFor(index, cell, minsList()) != null) return false
        snapshot()
        blocks[index] = b.copy(col = cell.col, row = cell.row)
        return true
    }

    fun tryResize(index: Int, colSpan: Int, rowSpan: Int): Boolean {
        val b = blocks.getOrNull(index) ?: return false
        val cell = DashboardGrid.Cell(b.col, b.row, colSpan, rowSpan)
        if (reasonFor(index, cell, minsList()) != null) return false
        snapshot()
        blocks[index] = b.copy(colSpan = cell.colSpan, rowSpan = cell.rowSpan)
        return true
    }

    /** First free spot top-to-bottom for a new block of the given kind, or null. */
    fun addBlock(kind: DashboardBlock.Kind, extraMin: Pair<Int, Int> = DashboardGrid.minSizeFor(kind, fontScale)): Int? {
        val mins = minsList() + extraMin
        val index = blocks.size
        val span = DashboardGrid.clamp(DashboardGrid.Cell(0, 0, extraMin.first, extraMin.second), extraMin.first, extraMin.second)
        var row = 0
        while (row + span.rowSpan <= DashboardGrid.ROWS) {
            val cell = DashboardGrid.Cell(0, row, span.colSpan, span.rowSpan)
            if (reasonFor(index, cell, mins) == null) {
                snapshot()
                blocks.add(DashboardBlock("b${blocks.size}-${System.nanoTime()}", kind, cell.col, cell.row, cell.colSpan, cell.rowSpan, JSONObject()))
                return index
            }
            row++
        }
        return null
    }

    fun duplicate(index: Int): Int? {
        val b = blocks.getOrNull(index) ?: return null
        val mins = minsList() + DashboardGrid.minSizeFor(b.kind, fontScale)
        val index2 = blocks.size
        var col = b.col
        var row = 0
        while (row + b.rowSpan <= DashboardGrid.ROWS) {
            val cell = DashboardGrid.Cell(col, row, b.colSpan, b.rowSpan)
            if (reasonFor(index2, cell, mins) == null) {
                snapshot()
                var id = "${b.id}-copy"
                while (blocks.any { it.id == id }) id += "-copy"
                blocks.add(b.copy(id = id, col = cell.col, row = cell.row))
                return index2
            }
            col++
            if (col + b.colSpan > DashboardGrid.COLS) { col = 0; row++ }
        }
        return null
    }

    fun remove(index: Int): Boolean {
        if (index !in blocks.indices) return false
        snapshot()
        blocks.removeAt(index)
        return true
    }

    fun toJson(id: String, name: String): JSONObject {
        val root = JSONObject()
        root.put("version", DashboardLayout.SUPPORTED_VERSION)
        root.put("id", id)
        root.put("name", name)
        val arr = JSONArray()
        blocks.forEach { arr.put(it.toJson()) }
        root.put("blocks", arr)
        return root
    }

    companion object {
        /** Clock, weather and tasks seed used when no layout is saved yet. */
        fun defaultBlocks(): List<DashboardBlock> = listOf(
            DashboardBlock("clock", DashboardBlock.Kind.CLOCK, 0, 0, 12, 4, JSONObject()),
            DashboardBlock("weather", DashboardBlock.Kind.WEATHER, 0, 4, 6, 6, JSONObject()),
            DashboardBlock("quick", DashboardBlock.Kind.QUICK, 6, 4, 6, 6, JSONObject()),
            DashboardBlock("tasks", DashboardBlock.Kind.TASKS, 0, 10, 6, 5, JSONObject()),
            DashboardBlock("system", DashboardBlock.Kind.SYSTEM, 6, 10, 6, 5, JSONObject()),
        )
    }
}

/**
 * Visual block editor over the dashboard canvas (H2). Owns a working copy
 * ([EditorDraft]); the saved layout is untouched until "save". Gestures are
 * consumed here before [TerminalView] ever sees them, and block bodies are
 * drawn without their normal hits so neither touch nor TalkBack can launch
 * anything while editing.
 */
class DashboardEditor(private val view: TerminalView) {
    private val host = view.host
    var active = false
        private set
    var draft: EditorDraft? = null
        private set
    var selected = -1
        private set
    /** Opened while "dashboard" is not in the page list: preview only until confirmed. */
    var missingPage = false
        private set

    private var layoutId = "user"
    private var layoutName = "custom"
    /** 0 = nothing selected, 1 = built-in preset (save creates a copy), 2 = custom item. */
    private var srcKind = 0
    private var srcId = ""
    private var srcName = ""
    private var srcLayoutId = ""
    private var srcLayoutName = ""
    private var dragMode = 0
    private var startCell: DashboardGrid.Cell? = null
    private var proposed: DashboardGrid.Cell? = null
    private var lastValid: DashboardGrid.Cell? = null
    private var reason: String? = null
    private var dragBaseX = 0f
    private var dragBaseY = 0f
    private var moved = false
    private var lastTargets: List<TouchTarget> = emptyList()
    private var lastFont = 1f
    private var geomKey = ""
    private var geomRects: List<DashboardGrid.Px?>? = null
    private var geomMins: List<Pair<Int, Int>> = emptyList()

    val dirty: Boolean
        get() {
            val d = draft ?: return false
            val saved = when (srcKind) {
                2 -> DashboardLibrary.load(host.prefs).items.firstOrNull { it.id == srcId }?.layout?.toJson()
                1 -> DashboardLibrary.presets().firstOrNull { it.id == srcId }?.layout?.toJson()
                else -> null
            } ?: ""
            return d.toJson(srcLayoutId, srcLayoutName).toString() != saved
        }

    /** Opens [item] when given (preview from the layouts menu), else the active one. */
    fun open(item: DashboardLibrary.Item? = null) {
        val lib = DashboardLibrary.load(host.prefs)
        val target = item ?: lib.active?.let { DashboardLibrary.find(lib, it) }
        val blocks = target?.layout?.blocks?.map {
            it.copy(options = JSONObject(it.options.toString()))
        }
        when {
            target != null && target.builtIn -> {
                // Built-ins store an empty name and resolve display names via
                // nameRes; the saved copy must carry the resolved name, since
                // blank names fail library validation.
                val shown = DashboardLibrary.displayName(target)
                srcKind = 1; srcId = target.id; srcName = shown
                srcLayoutId = target.layout.id; srcLayoutName = target.layout.name
                layoutId = DashboardLibrary.newId(); layoutName = shown
            }
            target != null -> {
                srcKind = 2; srcId = target.id; srcName = target.name
                srcLayoutId = target.layout.id; srcLayoutName = target.layout.name
                layoutId = target.id; layoutName = target.name
            }
            else -> {
                srcKind = 0; srcId = ""; srcName = ""
                srcLayoutId = ""; srcLayoutName = ""
                layoutId = "user"; layoutName = "custom"
            }
        }
        draft = EditorDraft(blocks ?: EditorDraft.defaultBlocks())
        missingPage = false
        selected = -1
        dragMode = 0
        geomKey = ""
        active = true
        view.invalidate()
    }

    fun openPreview(item: DashboardLibrary.Item? = null) {
        open(item)
        missingPage = true
    }

    fun close() {
        active = false
        draft = null
        selected = -1
        dragMode = 0
        view.invalidate()
    }

    fun onPageAdded() {
        missingPage = false
        view.invalidate()
    }

    // ------------------------------------------------------------- geometry

    private val scale: Float get() = view.width / 540f
    private val logicalHeight: Float get() = if (scale <= 0f) 1000f else view.height / scale
    private val barHeight: Float get() = max(34f, 17f * lastFont + 12f)
    private val fieldY: Float get() = barHeight + 6f
    private val fieldH: Float get() = logicalHeight - fieldY * 2f
    private val cellW: Float get() = (540f - 32f - GAP * (DashboardGrid.COLS - 1)) / DashboardGrid.COLS
    private val cellH: Float get() = (fieldH - GAP * (DashboardGrid.ROWS - 1)) / DashboardGrid.ROWS

    private fun rects(): List<DashboardGrid.Px?> {
        val d = draft ?: return emptyList()
        val key = "${d.blocks.hashCode()}|$lastFont|${logicalHeight.toInt()}"
        if (geomRects == null || geomKey != key) {
            geomMins = d.blocks.map { DashboardGrid.minSizeFor(it.kind, lastFont) }
            val placed = DashboardGrid.place(d.blocks.map { it.cell() }, geomMins)
            geomRects = DashboardGrid.pixels(placed, fieldY, fieldH, 16f, GAP, 540f)
            geomKey = key
        }
        return geomRects!!
    }

    // ------------------------------------------------------------- drawing

    fun draw(u: TerminalUi) {
        lastFont = u.fontScale
        val d = draft ?: return
        d.fontScale = lastFont
        val ink = u.ink
        val rects = rects()
        val compact = logicalHeight < 1100f
        // Field with a faint grid so the snap target is visible.
        u.rect(8f, fieldY - 6f, 524f, fieldH + 12f, TerminalUi.withAlpha(ink.faint, 90))
        for (c in 0..DashboardGrid.COLS) {
            val x = 16f + c * (cellW + GAP) - GAP / 2f
            u.line(x, fieldY - 6f, x, fieldY + fieldH + 6f, TerminalUi.withAlpha(ink.border, 26), 0.6f)
        }
        for (r in 0..DashboardGrid.ROWS) {
            val y = fieldY + r * (cellH + GAP) - GAP / 2f
            u.line(8f, y, 532f, y, TerminalUi.withAlpha(ink.border, 26), 0.6f)
        }
        u.recordHits = false
        d.blocks.forEachIndexed { i, b ->
            val p = rects.getOrNull(i) ?: return@forEachIndexed
            val saved = u.canvas.save()
            u.canvas.clipRect(p.x, p.y, p.x + p.w, p.y + p.h)
            view.drawBlock(u, p.x, p.y, p.w, p.h, b)
            u.canvas.restoreToCount(saved)
            if (i == selected) {
                u.rect(p.x - 1.5f, p.y - 1.5f, p.w + 3f, 3f, ink.accent)
                u.rect(p.x - 1.5f, p.y + p.h - 1.5f, p.w + 3f, 3f, ink.accent)
                u.rect(p.x - 1.5f, p.y - 1.5f, 3f, p.h + 3f, ink.accent)
                u.rect(p.x + p.w - 1.5f, p.y - 1.5f, 3f, p.h + 3f, ink.accent)
                u.rect(p.x + p.w - 12f, p.y + p.h - 12f, 12f, 12f, ink.accent)
            }
        }
        u.recordHits = true
        val prop = proposed
        if (dragMode != 0 && prop != null && selected in d.blocks.indices) {
            val x = 16f + prop.col * (cellW + GAP)
            val y = fieldY + prop.row * (cellH + GAP)
            val w = prop.colSpan * cellW + (prop.colSpan - 1) * GAP
            val h = prop.rowSpan * cellH + (prop.rowSpan - 1) * GAP
            val bad = reason != null
            val col = if (bad) ink.warn else ink.accent
            u.rect(x - 2f, y - 2f, w + 4f, 3f, col)
            u.rect(x - 2f, y + h - 1f, w + 4f, 3f, col)
            u.rect(x - 2f, y - 2f, 3f, h + 4f, col)
            u.rect(x + w - 1f, y - 2f, 3f, h + 4f, col)
            val label = reasonLabel(u, reason)
            if (label != null) {
                val ty = if (y + h + 30f > fieldY + fieldH) y - 26f else y + h + 6f
                u.text(label, x, ty, 16f, col, w + 120f)
            }
        }
        // Top bar: cancel / title / stock / save (or add page while previewing).
        // Widths follow measured labels so long RU strings never ellipsize.
        val bh = barHeight
        val buttonH = bh - 4f
        u.rect(0f, 0f, 540f, bh, TerminalUi.withAlpha(ink.faint, 220))
        if (missingPage) {
            val cancelL = L10n.text(R.string.term_editor_cancel)
            val addL = L10n.text(R.string.term_editor_missing_add)
            val size = fitBarSize(16f, u.textWidth(cancelL, 16f) + u.textWidth(addL, 16f), 516f)
            val cw = u.textWidth(cancelL, size) + 6f
            val aw = u.textWidth(addL, size) + 6f
            u.text(L10n.text(R.string.term_editor_missing_title), 10f, (bh - 17f * lastFont) / 2f, 17f, ink.warn, 536f - cw - aw - 14f)
            barBtn(u, addL, 536f - cw - 4f - aw, 2f, aw, buttonH, size) { host.editorAddPage() }
            barBtn(u, cancelL, 536f - cw, 2f, cw, buttonH, size) { close() }
            u.text(L10n.text(R.string.term_editor_missing_body), 16f, fieldY + fieldH - 24f, 16f, ink.warn, 508f)
        } else {
            val cancelL = L10n.text(R.string.term_editor_cancel)
            val stockL = L10n.text(R.string.term_editor_standard)
            val saveL = L10n.text(R.string.term_editor_save)
            val size = fitBarSize(16f, u.textWidth(cancelL, 16f) + u.textWidth(saveL, 16f) + u.textWidth(stockL, 16f), 506f)
            val cw = u.textWidth(cancelL, size) + 6f
            val sw = u.textWidth(saveL, size) + 6f
            val kw = u.textWidth(stockL, size) + 6f
            val cancelEnd = 4f + cw
            val saveStart = 536f - sw
            val stockStart = saveStart - 4f - kw
            barBtn(u, cancelL, 4f, 2f, cw, buttonH, size) { requestClose() }
            val gap = stockStart - 8f - cancelEnd
            val titleL = L10n.text(R.string.term_editor_title)
            if (u.textWidth(titleL, 18f) <= gap) {
                u.text(titleL, cancelEnd + 8f + (gap - u.textWidth(titleL, 18f)) / 2f, (bh - 18f * lastFont) / 2f, 18f, ink.fg, gap)
            }
            barBtn(u, stockL, stockStart, 2f, kw, buttonH, size) { restoreStandard() }
            barBtn(u, saveL, saveStart, 2f, sw, buttonH, size) { save() }
        }
        // Bottom bar: add / undo / redo, then the selected block's actions.
        val by = logicalHeight - bh
        u.rect(0f, by, 540f, bh, TerminalUi.withAlpha(ink.faint, 220))
        val baseL = listOf(
            L10n.text(R.string.term_editor_add),
            L10n.text(R.string.term_editor_undo),
            L10n.text(R.string.term_editor_redo),
        )
        val baseC = listOf<() -> Unit>(
            { addBlock() },
            { if (d.undo()) afterEdit() },
            { if (d.redo()) afterEdit() },
        )
        val haveSelection = selected in d.blocks.indices
        val more = if (haveSelection) L10n.text(R.string.term_editor_more) else ""
        val moreW = if (haveSelection) max(84f, u.textWidth(more, 16f) + 8f) else 0f
        val baseWidth = baseL.sumOf { u.textWidth(it, 16f).toDouble() }.toFloat()
        val baseSize = fitBarSize(16f, baseWidth, 532f - moreW - 34f)
        var bx = 4f
        baseL.forEachIndexed { i, l ->
            val w = u.textWidth(l, baseSize) + 6f
            barBtn(u, l, bx, by + 2f, w, buttonH, baseSize, baseC[i])
            bx += w + 2f
        }
        val actionsX = bx + 10f
        if (haveSelection) {
            // Widths follow the measured label so EN and RU both fit without ellipsis.
            val labels = listOf(
                L10n.text(R.string.term_editor_params),
                L10n.text(R.string.term_editor_duplicate),
                L10n.text(R.string.term_editor_delete),
                more,
            )
            val clicks = listOf<() -> Unit>({ params() }, { duplicate() }, { deleteSelected() }, { blockMenu() })
            val widths = labels.map { u.textWidth(it, 12f) + 4f }
            val total = widths.sum() + 2f * (widths.size - 1)
            if (compact || actionsX + total > 536f) {
                barBtn(u, more, 536f - moreW, by + 2f, moreW, buttonH) { blockMenu() }
            } else {
                var ax = actionsX
                for (i in labels.indices) {
                    barBtn(u, labels[i], ax, by + 2f, widths[i], buttonH, 12f, clicks[i])
                    ax += widths[i] + 2f
                }
            }
        }
        lastTargets = u.targets
    }

    private fun fitBarSize(size: Float, measured: Float, available: Float): Float =
        if (measured <= available) size else size * available / measured

    private fun barBtn(
        u: TerminalUi, label: String, x: Float, y: Float, w: Float, h: Float,
        size: Float = 16f, click: () -> Unit,
    ) {
        u.hit(label, x, y, w, h, click = click)
        u.text(label, x + (w - u.textWidth(label, size)) / 2f, y + (h - size * lastFont) / 2f, size, u.ink.fg, w)
    }

    private fun reasonLabel(u: TerminalUi, reason: String?): String? = when (reason) {
        EditorReason.OVERLAP -> L10n.text(R.string.term_editor_reason_overlap)
        EditorReason.BOUNDS -> L10n.text(R.string.term_editor_reason_bounds)
        EditorReason.SMALL -> L10n.text(R.string.term_editor_reason_small)
        else -> null
    }

    // ------------------------------------------------------------- gestures

    fun onTouch(e: MotionEvent) {
        val s = scale
        if (s <= 0f) return
        val x = e.x / s
        val y = e.y / s
        val d = draft ?: return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragBaseX = x; dragBaseY = y; moved = false
                // Bar buttons live in lastTargets; tapping them must not clear the
                // selection first, or every block-scoped action loses its target.
                if (lastTargets.any { it.rect.contains(x, y) }) {
                    dragMode = 0
                    startCell = null
                    view.invalidate()
                    return
                }
                val rects = rects()
                val idx = rects.indices.lastOrNull { rects[it] != null && x >= rects[it]!!.x && x <= rects[it]!!.x + rects[it]!!.w && y >= rects[it]!!.y && y <= rects[it]!!.y + rects[it]!!.h }
                if (idx != null) {
                    selected = idx
                    val p = rects[idx]!!
                    val b = d.blocks[idx]
                    startCell = b.cell()
                    dragMode = if (x >= p.x + p.w - 14f && y >= p.y + p.h - 14f) 2 else 1
                    proposed = startCell
                    lastValid = startCell
                    reason = null
                } else {
                    selected = -1
                    dragMode = 0
                    startCell = null
                }
                view.invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode == 0 || startCell == null) return
                val dx = x - dragBaseX
                val dy = y - dragBaseY
                if (!moved && (abs(dx) > SLOP || abs(dy) > SLOP)) moved = true
                if (!moved) return
                val stepX = cellW + GAP
                val stepY = cellH + GAP
                proposed = if (dragMode == 1) DashboardGrid.Cell(
                    startCell!!.col + (dx / stepX).roundToInt(),
                    startCell!!.row + (dy / stepY).roundToInt(),
                    startCell!!.colSpan, startCell!!.rowSpan,
                ) else DashboardGrid.Cell(
                    startCell!!.col, startCell!!.row,
                    (startCell!!.colSpan + (dx / stepX).roundToInt()).coerceAtLeast(1),
                    (startCell!!.rowSpan + (dy / stepY).roundToInt()).coerceAtLeast(1),
                )
                reason = d.reasonFor(selected, proposed!!, minsForDrag())
                if (reason == null) lastValid = proposed
                view.invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (dragMode != 0) {
                    val cell = lastValid
                    if (reason == null && cell != null && startCell != null && cell != startCell) {
                        if (dragMode == 1) d.tryMove(selected, cell.col, cell.row) else d.tryResize(selected, cell.colSpan, cell.rowSpan)
                        afterEdit()
                    }
                    dragMode = 0
                    proposed = null
                } else if (!moved) {
                    lastTargets.lastOrNull { it.rect.contains(x, y) }?.click?.invoke()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                dragMode = 0
                proposed = null
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                dragMode = 0
                proposed = null
            }
        }
    }

    private fun minsForDrag(): List<Pair<Int, Int>> =
        (draft?.blocks?.map { DashboardGrid.minSizeFor(it.kind, lastFont) } ?: emptyList())

    private fun afterEdit() {
        geomKey = ""
        if (selected >= (draft?.blocks?.size ?: 0)) selected = -1
        view.invalidate()
    }

    // ------------------------------------------------------------- commands

    private fun addBlock() {
        val d = draft ?: return
        host.choose(L10n.text(R.string.term_editor_kind), kinds.map { kindLabel(it) }) { n ->
            val kind = kinds[n]
            val idx = d.addBlock(kind)
            if (idx == null) host.toast(L10n.text(R.string.term_editor_nofree))
            else selected = idx
            afterEdit()
        }
    }

    private fun duplicate() {
        val d = draft ?: return
        if (selected < 0) return
        if (d.duplicate(selected) == null) host.toast(L10n.text(R.string.term_editor_nofree))
        afterEdit()
    }

    private fun deleteSelected() {
        val d = draft ?: return
        if (selected < 0) return
        d.remove(selected)
        selected = -1
        afterEdit()
    }

    private fun blockMenu() {
        val d = draft ?: return
        if (selected < 0) return
        host.choose(blockLabel(d.blocks[selected]), listOf(
            L10n.text(R.string.term_editor_params),
            L10n.text(R.string.term_editor_duplicate),
            L10n.text(R.string.term_editor_delete),
            L10n.text(R.string.term_editor_nudge),
            L10n.text(R.string.term_editor_width),
            L10n.text(R.string.term_editor_height),
        )) { n ->
            when (n) {
                0 -> params()
                1 -> duplicate()
                2 -> deleteSelected()
                3 -> nudgeMenu()
                4 -> sizeMenu(0)
                5 -> sizeMenu(1)
            }
        }
    }

    /** Button alternatives to dragging: exact column/row span without touch gestures. */
    private fun sizeMenu(which: Int) {
        val d = draft ?: return
        if (selected !in d.blocks.indices) return
        val b = d.blocks[selected]
        val min = DashboardGrid.minSizeFor(b.kind, d.fontScale)
        val max = if (which == 0) DashboardGrid.COLS - b.col else DashboardGrid.ROWS - b.row
        val from = if (which == 0) min.first else min.second
        if (from > max) {
            host.toast(L10n.text(R.string.term_editor_nosize))
            return
        }
        host.choose(if (which == 0) L10n.text(R.string.term_editor_width) else L10n.text(R.string.term_editor_height),
            (from..max).map { it.toString() }) { n ->
            val span = (from..max).toList()[n]
            if (which == 0) d.tryResize(selected, span, b.rowSpan) else d.tryResize(selected, b.colSpan, span)
            afterEdit()
        }
    }

    private fun nudgeMenu() {
        val d = draft ?: return
        if (selected < 0) return
        host.choose(L10n.text(R.string.term_editor_nudge), listOf("↑", "↓", "←", "→")) { n ->
            val b = d.blocks[selected]
            when (n) {
                0 -> d.tryMove(selected, b.col, b.row - 1)
                1 -> d.tryMove(selected, b.col, b.row + 1)
                2 -> d.tryMove(selected, b.col - 1, b.row)
                3 -> d.tryMove(selected, b.col + 1, b.row)
            }
            afterEdit()
        }
    }

    private fun params() {
        val d = draft ?: return
        if (selected !in d.blocks.indices) return
        val b = d.blocks[selected]
        if (b.kind != DashboardBlock.Kind.CLOCK) {
            host.toast(L10n.text(R.string.term_editor_noparams))
            return
        }
        host.choose(L10n.text(R.string.term_editor_params), listOf("24 h", "12 h", L10n.text(R.string.term_editor_zone))) { n ->
            when (n) {
                0 -> d.setOptions(selected, b.options.opt("zone")?.toString() ?: "", "24")
                1 -> d.setOptions(selected, b.options.opt("zone")?.toString() ?: "", "12")
                2 -> chooseZone(selected)
            }
            afterEdit()
        }
    }

    private fun chooseZone(index: Int) {
        val zones = listOf("system", "UTC", "Europe/Samara", "Europe/Moscow", "Europe/Kaliningrad",
            "Asia/Yerevan", "Asia/Novosibirsk", "Asia/Vladivostok", "America/New_York")
        host.choose(L10n.text(R.string.term_editor_zone), zones) { n ->
            val b = draft?.blocks?.getOrNull(index) ?: return@choose
            draft?.setOptions(index, zones[n], b.options.optString("fmt", "24"))
            afterEdit()
        }
    }

    fun save() {
        val d = draft ?: return
        val json = d.toJson(layoutId, layoutName)
        val layout = DashboardLayout.parse(json.toString())
        if (layout == null) {
            host.toast(L10n.text(R.string.term_editor_save_failed))
            return
        }
        val lib = DashboardLibrary.load(host.prefs)
        val stored = if (srcKind == 2) {
            // Editing a custom item updates it in place under the same id.
            val old = lib.items.firstOrNull { it.id == srcId }
            if (old == null) lib.with(DashboardLibrary.Item(layoutId, layoutName, layout, false))
            else lib.with(old.copy(name = layoutName, layout = layout))
        } else {
            // Preset or empty source: save always creates a new copy and activates it.
            val copy = DashboardLibrary.Item(layoutId, layoutName, layout, false)
            lib.with(copy).withActive(layoutId)
        }
        DashboardLibrary.save(host.prefs, stored)
        host.toast(L10n.text(R.string.term_editor_saved))
    }

    fun restoreStandard() {
        DashboardLibrary.save(host.prefs, DashboardLibrary.load(host.prefs).withActive(null))
        host.toast(L10n.text(R.string.term_editor_standard_done))
        close()
    }

    fun requestClose() {
        if (!dirty) {
            close()
            return
        }
        host.choose(
            L10n.text(R.string.term_editor_unsaved_title),
            listOf(L10n.text(R.string.term_editor_unsaved_continue), L10n.text(R.string.term_editor_unsaved_discard)),
        ) { n -> if (n == 1) close() }
    }

    private fun blockLabel(b: DashboardBlock): String = kindLabel(b.kind)

    companion object {
        val kinds = DashboardBlock.Kind.entries.toList()
        const val SLOP = 8f

        fun kindLabel(kind: DashboardBlock.Kind): String = when (kind) {
            DashboardBlock.Kind.CLOCK -> L10n.text(R.string.term_block_clock)
            DashboardBlock.Kind.WEATHER -> L10n.text(R.string.page_weather)
            DashboardBlock.Kind.SYSTEM -> L10n.text(R.string.term_editor_kind_system)
            DashboardBlock.Kind.NET -> L10n.text(R.string.term_editor_kind_net)
            DashboardBlock.Kind.QUICK -> L10n.text(R.string.term_editor_kind_quick)
            DashboardBlock.Kind.MONTH -> L10n.text(R.string.term_editor_kind_month)
            DashboardBlock.Kind.EVENTS -> L10n.text(R.string.term_block_events)
            DashboardBlock.Kind.MEDIA -> L10n.text(R.string.page_media)
            DashboardBlock.Kind.TASKS -> L10n.text(R.string.page_todo)
            DashboardBlock.Kind.VOICE -> L10n.text(R.string.term_block_voice)
        }
        private const val GAP = 10f
    }
}

