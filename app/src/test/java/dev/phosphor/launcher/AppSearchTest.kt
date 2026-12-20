package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppSearchTest {
    @Test fun exactMatchesKeepPriorityOverTypos() {
        val search = AppSearch()
        assertEquals(0, search.rank("cat", "catalog"))
        assertEquals(10, search.rank("cat", "my cat"))
        assertEquals(20, search.rank("cat", "chat"))
        assertEquals(30, search.rank("cat", "cap"))
        assertNull(search.rank("cat", "xcap"))
    }

    @Test fun typoThresholdAndPrefixSurviveWorkspaceReuse() {
        val search = AppSearch()
        assertEquals(30, search.rank("calx", "xcalc settings"))
        assertNull(search.rank("calx", "xyzlq settings"))
        // The extra character after the query-length prefix counts as an edit.
        assertNull(search.rank("cat", "cax menu"))
        assertEquals(30, search.rank("cat", "cax"))
        assertNull(search.rank("notes", "no"))
        assertEquals(30, search.rank("notes", "note"))
        assertEquals(30, search.rank("x", "q"))
        assertNull(search.rank("xx", "q"))
    }
}
