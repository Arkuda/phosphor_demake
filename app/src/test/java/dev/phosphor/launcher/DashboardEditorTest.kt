package dev.phosphor.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardEditorTest {
    private fun draft() = EditorDraft(EditorDraft.defaultBlocks())

    @Test
    fun defaultDraftIsValid() {
        val d = draft()
        val mins = d.blocks.map { DashboardGrid.minSizeFor(it.kind, 1f) }
        d.blocks.forEachIndexed { i, b ->
            assertNull("block $i invalid", d.reasonFor(i, b.cell(), mins))
        }
    }

    @Test
    fun moveOntoOccupiedCellIsRejected() {
        val d = draft()
        val before = d.blocks.map { it.cell() }
        assertFalse(d.tryMove(1, 0, 0)) // weather onto clock
        assertEquals(before, d.blocks.map { it.cell() })
        assertFalse(d.canUndo())
    }

    @Test
    fun moveOutOfBoundsIsRejected() {
        val d = draft()
        assertFalse(d.tryMove(0, -1, 0))
        assertFalse(d.tryMove(0, 5, 0))
    }

    @Test
    fun validMoveIntoFreeSpace() {
        val d = draft()
        assertTrue(d.tryMove(1, 6, 15)) // free row below the defaults
        assertEquals(DashboardGrid.Cell(6, 15, 6, 6), d.blocks[1].cell())
    }

    @Test
    fun moveThenUndoRestoresThenRedoReapplies() {
        val d = draft()
        assertTrue(d.tryMove(4, 0, 15)) // system down to free row
        assertEquals(DashboardGrid.Cell(0, 15, 6, 5), d.blocks[4].cell())
        assertTrue(d.undo())
        assertEquals(DashboardGrid.Cell(6, 10, 6, 5), d.blocks[4].cell())
        assertTrue(d.redo())
        assertEquals(DashboardGrid.Cell(0, 15, 6, 5), d.blocks[4].cell())
        assertFalse(d.canRedo())
    }

    @Test
    fun resizeBelowMinimumRejected() {
        val d = draft()
        assertFalse(d.tryResize(0, 1, 1)) // clock min is wider/taller
    }

    @Test
    fun addBlockFindsFreeSpotTopToBottom() {
        val d = draft()
        val idx = d.addBlock(DashboardBlock.Kind.MONTH)
        assertNotNull(idx)
        val b = d.blocks[idx!!]
        val mins = d.blocks.map { DashboardGrid.minSizeFor(it.kind, 1f) }
        assertNull(d.reasonFor(idx, b.cell(), mins))
        val placed = DashboardGrid.place(d.blocks.map { it.cell() }, mins)
        assertEquals(placed.size, placed.toSet().size)
    }

    @Test
    fun fullGridRejectsNewBlock() {
        val d = EditorDraft(List(DashboardGrid.ROWS) { i ->
            DashboardBlock("b$i", DashboardBlock.Kind.CLOCK, 0, i, DashboardGrid.COLS, 1, JSONObject())
        })
        assertNull(d.addBlock(DashboardBlock.Kind.CLOCK))
    }

    @Test
    fun duplicateGetsUniqueIdAndNoOverlap() {
        val d = draft()
        val idx = d.duplicate(0)
        assertNotNull(idx)
        val a = d.blocks[0]
        val b = d.blocks[idx!!]
        assertTrue(a.id != b.id)
        val mins = d.blocks.map { DashboardGrid.minSizeFor(it.kind, 1f) }
        assertNull(d.reasonFor(idx, b.cell(), mins))
    }

    @Test
    fun removeShrinksList() {
        val d = draft()
        val n = d.blocks.size
        assertTrue(d.remove(0))
        assertEquals(n - 1, d.blocks.size)
        assertFalse(d.remove(99))
    }

    @Test
    fun undoStackClearedByNewEditAfterRedo() {
        val d = draft()
        d.tryMove(4, 0, 15)
        d.undo()
        d.tryMove(3, 0, 15)
        assertFalse(d.canRedo())
    }

    @Test
    fun jsonRoundTripsThroughLayoutParser() {
        val d = draft()
        val json = d.toJson("user", "custom").toString()
        val lay = DashboardLayout.parse(json)
        assertNotNull(lay)
        assertEquals(lay!!.blocks.size, d.blocks.size)
        assertEquals(lay.blocks.map { it.cell() }, d.blocks.map { it.cell() })
    }
}