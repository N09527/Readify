package com.inkflow.reader.sync

import com.inkflow.reader.model.BookFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The decisions behind the cloud library. Whole syncs and the list are covered by the desktop CloudLibraryTests. */
class CloudLibraryTest {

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

    @Test
    fun `unrecorded files are listed by file name, without extensions and unknown formats`() {
        val files = (existing + "notes.dat").map { RemoteFileEntry(name = it, sizeBytes = 5L) }
        val listed = CloudLibrary.unrecordedFiles(files, setOf("live.txt", "deleted.txt"), "_ext_") {
            BookFormat.EPUB.takeIf { _ -> it.endsWith(".epub") }
        }
        assertEquals(
            listOf(CloudOnlyBook("cloudOnly", "cloudOnly.epub", "", BookFormat.EPUB, "cloudOnly.epub", 5L, true)),
            listed
        )
    }

    private val book = CloudOnlyBook("a", "A", "", BookFormat.TXT, "a.txt", 1L, true)

    @Test
    fun `deleting needs a confirmation`() = runBlocking {
        val deleted = mutableListOf<CloudOnlyBook>()
        val model = CloudLibraryModel(
            list = { Result.success(listOf(book)) },
            retrieve = { error("unused") },
            delete = { deleted += it; Result.success(Unit) }
        )
        model.refresh()
        model.confirmDelete()
        model.askDelete(book)
        model.cancelDelete()
        model.confirmDelete()
        assertEquals(emptyList<CloudOnlyBook>(), deleted)

        model.askDelete(book)
        model.confirmDelete()
        model.confirmDelete()
        assertEquals(listOf(book), deleted)
        assertEquals(emptyList<CloudOnlyBook>(), model.state.value.books)
    }

    @Test
    fun `a list that cannot be read is an error, not an empty list`() = runBlocking {
        val model = CloudLibraryModel(
            list = { Result.failure(IOException("offline")) },
            retrieve = { error("unused") },
            delete = { error("unused") }
        )
        model.refresh()
        assertNull(model.state.value.books)
        assertTrue(model.state.value.isError)
    }
}
