package com.inkflow.reader.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decisions behind the orphan clean-up. Whole syncs are covered by the desktop CloudStateRebuildTests. */
class OrphanCleanupTest {

    private val existing = setOf("live.txt", "cloudOnly.epub", "_ext_pkg.apk")
    private val live = setOf("live.txt")

    @Test
    fun `the first sync after a rebuild removes no orphans`() {
        assertEquals(emptyList<String>(), OrphanCleanup.orphans(existing, live, "_ext_", marked = true))
    }

    @Test
    fun `any other sync removes unreferenced book files but not extensions`() {
        assertEquals(listOf("cloudOnly.epub"), OrphanCleanup.orphans(existing, live, "_ext_", marked = false))
    }

    @Test
    fun `the mark is set by a rebuild and cleared only by a sync that listed the book files`() {
        assertTrue(OrphanCleanup.markNextState(rebuilding = true, marked = false, bookFilesListed = true))
        assertTrue(OrphanCleanup.markNextState(rebuilding = true, marked = false, bookFilesListed = false))
        assertTrue(OrphanCleanup.markNextState(rebuilding = false, marked = true, bookFilesListed = false))
        assertFalse(OrphanCleanup.markNextState(rebuilding = false, marked = true, bookFilesListed = true))
        assertFalse(OrphanCleanup.markNextState(rebuilding = false, marked = false, bookFilesListed = true))
        assertFalse(OrphanCleanup.markNextState(rebuilding = false, marked = false, bookFilesListed = false))
    }
}
