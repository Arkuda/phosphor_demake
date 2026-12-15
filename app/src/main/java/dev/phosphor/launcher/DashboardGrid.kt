package dev.phosphor.launcher

/**
 * Pure 12x24 grid math for user dashboard layouts. Zero-based, stores grid
 * fractions instead of pixels. The same rectangles feed drawing, hit tests and
 * accessibility, so the result may never overlap, leave the area, or shrink
 * below the per-type minimum.
 */
object DashboardGrid {
    const val COLS = 12
    const val ROWS = 24

    /** Grid cell request as stored in a layout. */
    data class Cell(val col: Int, val row: Int, val colSpan: Int, val rowSpan: Int)

    /** Rectangle in logical units (the 540-wide canvas space). */
    data class Px(val x: Float, val y: Float, val w: Float, val h: Float) {
        fun intersects(o: Px) =
            x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
    }

    /** Clamp a request to the grid and the per-type minimum; never negative. */
    fun clamp(cell: Cell, minCols: Int, minRows: Int): Cell {
        val colSpan = cell.colSpan.coerceAtLeast(1).coerceAtLeast(minCols).coerceAtMost(COLS)
        val rowSpan = cell.rowSpan.coerceAtLeast(1).coerceAtLeast(minRows).coerceAtMost(ROWS)
        return Cell(
            cell.col.coerceIn(0, COLS - colSpan),
            cell.row.coerceIn(0, ROWS - rowSpan),
            colSpan, rowSpan,
        )
    }

    fun overlaps(a: Cell, b: Cell) =
        a.col < b.col + b.colSpan && b.col < a.col + a.colSpan &&
            a.row < b.row + b.rowSpan && b.row < a.row + a.rowSpan

    /**
     * Places blocks in list order, each at its requested (clamped) cell, pushed
     * down until free. A block with no free position returns null; the renderer
     * skips it and shows the adaptive fallback. The source layout is never
     * modified.
     */
    fun place(cells: List<Cell>, mins: List<Pair<Int, Int>> = emptyList()): List<Cell?> {
        val placed = ArrayList<Cell?>(cells.size)
        val taken = ArrayList<Cell>()
        cells.forEachIndexed { i, cell ->
            val min = mins.getOrElse(i) { 1 to 1 }
            val c = clamp(cell, min.first, min.second)
            var row = c.row
            var found: Cell? = null
            while (row + c.rowSpan <= ROWS) {
                val candidate = Cell(c.col, row, c.colSpan, c.rowSpan)
                if (taken.none { overlaps(it, candidate) }) { found = candidate; break }
                row++
            }
            placed.add(found)
            found?.let { taken.add(it) }
        }
        return placed
    }

    /**
     * Per-type minimum grid size. Minimums guard extremes only: they may widen
     * a too-tiny request, but stay narrow enough that user-chosen compact
     * columns (a 3-wide events column next to a voice button) remain placeable.
     */
    fun minSizeFor(kind: DashboardBlock.Kind, fontScale: Float): Pair<Int, Int> = when (kind) {
        DashboardBlock.Kind.CLOCK -> 6 to (if (fontScale > 1.05f) 5 else 4)
        DashboardBlock.Kind.WEATHER -> 6 to 6
        DashboardBlock.Kind.SYSTEM -> 5 to 5
        DashboardBlock.Kind.NET -> 5 to 5
        // Quick panels scroll, so vertical space is not a hard minimum.
        DashboardBlock.Kind.QUICK -> 5 to (if (fontScale > 1.05f) 6 else 5)
        DashboardBlock.Kind.MONTH -> 6 to 6
        DashboardBlock.Kind.EVENTS -> 3 to 4
        DashboardBlock.Kind.MEDIA -> 6 to 4
        DashboardBlock.Kind.TASKS -> 4 to 5
        DashboardBlock.Kind.VOICE -> 3 to 3
    }

    /** Pixel rectangles for placed cells inside [areaY, areaY+areaH]; null stays null. */
    fun pixels(
        placed: List<Cell?>,
        areaY: Float,
        areaH: Float,
        marginX: Float,
        gap: Float,
        logicalWidth: Float,
    ): List<Px?> {
        val cellW = (logicalWidth - 2 * marginX - gap * (COLS - 1)) / COLS
        val cellH = (areaH - gap * (ROWS - 1)) / ROWS
        if (cellW <= 0f || cellH <= 0f) return placed.map { null }
        return placed.map { c ->
            c?.let {
                Px(
                    marginX + it.col * (cellW + gap),
                    areaY + it.row * (cellH + gap),
                    it.colSpan * cellW + (it.colSpan - 1) * gap,
                    it.rowSpan * cellH + (it.rowSpan - 1) * gap,
                )
            }
        }
    }
}