package com.inkflow.reader.sync

import org.junit.Assert.assertEquals
import org.junit.Test

/** Syncs never remove orphaned book files. Whole syncs are covered by the desktop CloudStateRebuildTests. */
class OrphanCleanupTest {

    private val existing = setOf("live.txt", "cloudOnly.epub", "deleted.txt", "_ext_old.apk", "_ext_kept.apk")

    @Test
    fun `a sync deletes only what the user deleted or uninstalled`() {
        assertEquals(
            listOf("_ext_old.apk", "deleted.txt"),
            CloudLibrary.filesToDelete(setOf("deleted.txt", "gone.txt"), setOf("live.txt"), setOf("_ext_old.apk"), existing)
        )
        assertEquals(emptyList<String>(), CloudLibrary.filesToDelete(emptySet(), setOf("live.txt"), emptySet(), existing))
        assertEquals(emptyList<String>(), CloudLibrary.filesToDelete(emptySet(), emptySet(), emptySet(), existing))
    }

    @Test
    fun `a book that is back on a shelf is not deleted`() {
        assertEquals(
            emptyList<String>(),
            CloudLibrary.filesToDelete(setOf("live.txt"), setOf("live.txt"), emptySet(), existing)
        )
    }
}
