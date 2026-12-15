package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardGridTest {
    private val C = { col: Int, row: Int, cs: Int, rs: Int -> DashboardGrid.Cell(col, row, cs, rs) }

    @Test
    fun clampKeepsBlockInsideGrid() {
        val c = DashboardGrid.clamp(C(10, 20, 5, 8), 1, 1)
        assertTrue(c.col + c.colSpan <= DashboardGrid.COLS)
        assertTrue(c.row + c.rowSpan <= DashboardGrid.ROWS)
    }

    @Test
    fun negativeSizesBecomeOne() {
        val c = DashboardGrid.clamp(C(-4, -2, -3, 0), 1, 1)
        assertEquals(1, c.colSpan)
        assertEquals(1, c.rowSpan)
        assertEquals(0, c.col)
        assertEquals(0, c.row)
    }

    @Test
    fun minimumExpandsSpan() {
        val c = DashboardGrid.clamp(C(0, 0, 2, 2), 4, 3)
        assertEquals(4, c.colSpan)
        assertEquals(3, c.rowSpan)
    }

    @Test
    fun overlappingBlocksPushDownWithoutOverlap() {
        val placed = DashboardGrid.place(listOf(C(0, 0, 6, 6), C(0, 0, 6, 6)))
        val a = placed[0]!!
        val b = placed[1]!!
        assertFalse(DashboardGrid.overlaps(a, b))
        assertEquals(6, b.row)
    }

    @Test
    fun blockThatCannotFitIsNull() {
        val placed = DashboardGrid.place(List(25) { C(0, it, 12, 1) }, List(25) { 1 to 1 })
        assertNotNull(placed[0])
        assertNull(placed[24])
    }

    @Test
    fun pixelsDisjointAndInsideArea() {
        val placed = DashboardGrid.place(
            listOf(C(0, 0, 6, 6), C(6, 0, 6, 6), C(0, 6, 12, 6)),
            List(3) { 1 to 1 },
        )
        val px = DashboardGrid.pixels(placed, 43f, 1000f, 16f, 10f, 540f).map { it!! }
        for (i in px.indices) for (j in i + 1 until px.size) assertFalse(px[i].intersects(px[j]))
        px.forEach { p ->
            assertTrue(p.x >= 16f && p.y >= 43f)
            assertTrue(p.x + p.w <= 540f && p.y + p.h <= 1043f)
        }
    }

    @Test
    fun layoutRejectsDuplicateIds() {
        val json = """{"version":1,"id":"a","name":"a","blocks":[
            {"id":"x","kind":"clock","col":0,"row":0,"colSpan":6,"rowSpan":4},
            {"id":"x","kind":"weather","col":0,"row":4,"colSpan":6,"rowSpan":6}]}"""
        assertNull(DashboardLayout.parse(json))
    }

    @Test
    fun layoutRejectsBadBlocks() {
        val neg = """{"version":1,"id":"a","name":"a","blocks":[{"id":"x","kind":"clock","col":0,"row":-1,"colSpan":6,"rowSpan":4}]}"""
        assertNull(DashboardLayout.parse(neg))
        val fut = """{"version":2,"id":"a","name":"a","blocks":[{"id":"x","kind":"clock","col":0,"row":0,"colSpan":6,"rowSpan":4}]}"""
        assertNull(DashboardLayout.parse(fut))
        val kind = """{"version":1,"id":"a","name":"a","blocks":[{"id":"x","kind":"nope","col":0,"row":0,"colSpan":6,"rowSpan":4}]}"""
        assertNull(DashboardLayout.parse(kind))
        val zone = """{"version":1,"id":"a","name":"a","blocks":[{"id":"x","kind":"clock","col":0,"row":0,"colSpan":6,"rowSpan":4,"options":{"zone":"Not/AZone"}}]}"""
        assertNull(DashboardLayout.parse(zone))
        val out = """{"version":1,"id":"a","name":"a","blocks":[{"id":"x","kind":"clock","col":8,"row":0,"colSpan":6,"rowSpan":4}]}"""
        assertNull(DashboardLayout.parse(out))
    }

    @Test
    fun layoutRoundTrip() {
        val lay = DashboardLayout.parse(
            """{"version":1,"id":"a","name":"n","blocks":[{"id":"x","kind":"clock","col":0,"row":0,"colSpan":6,"rowSpan":4,"options":{"zone":"Europe/Moscow","fmt":"12"}}]}"""
        )!!
        val back = DashboardLayout.parse(lay.toJson())!!
        assertEquals(lay.id, back.id)
        assertEquals(lay.name, back.name)
        assertEquals(lay.blocks[0].kind, back.blocks[0].kind)
        assertEquals("Europe/Moscow", back.blocks[0].options.optString("zone"))
        assertEquals("12", back.blocks[0].options.optString("fmt"))
    }

    @Test
    fun compactNarrowBlocksStayPlaceable() {
        // Regression: a 3-wide events column beside a voice button must place.
        // Type minimums guard extremes only and must not widen the request
        // into a collision that pushes the block off the grid.
        val kinds = listOf(
            DashboardBlock.Kind.CLOCK, DashboardBlock.Kind.CLOCK,
            DashboardBlock.Kind.QUICK, DashboardBlock.Kind.QUICK,
            DashboardBlock.Kind.WEATHER, DashboardBlock.Kind.TASKS,
            DashboardBlock.Kind.VOICE, DashboardBlock.Kind.EVENTS,
        )
        val cells = listOf(
            C(0, 0, 6, 4), C(6, 0, 6, 4),
            C(0, 4, 6, 8), C(6, 4, 6, 8),
            C(0, 12, 12, 6), C(0, 18, 6, 6),
            C(6, 18, 3, 3), C(9, 18, 3, 6),
        )
        val mins = kinds.map { DashboardGrid.minSizeFor(it, 1.0f) }
        val placed = DashboardGrid.place(cells, mins)
        assertTrue(placed.all { it != null })
        assertEquals(C(9, 18, 3, 6), placed[7])
    }
}