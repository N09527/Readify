package com.inkflow.reader

import com.inkflow.reader.sync.GoogleDriveClient
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.sync.WebDavClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A list that cannot be read must never look like an empty folder. */
class CloudListingTest {

    private val folder = "https://dav.example.com/dav/Readify/books/"

    private fun response(href: String, inner: String = "") =
        "<d:response><d:href>$href</d:href><d:propstat><d:prop>$inner</d:prop></d:propstat></d:response>"

    private fun multistatus(vararg responses: String) =
        "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">${responses.joinToString("")}</d:multistatus>"

    private val self = response("/dav/Readify/books/", "<d:resourcetype><d:collection/></d:resourcetype>")
    private val bookA = response("/dav/Readify/books/A.txt", "<d:getcontentlength>12</d:getcontentlength>")

    private fun assertUnreadable(label: String, read: () -> List<RemoteFileEntry>) {
        val result = runCatching(read)
        assertTrue(result.isFailure, "$label: read as ${result.getOrNull()}")
    }

    @Test
    fun `a WebDAV folder is read, also when it is really empty`() {
        val listed = WebDavClient.parseListing(multistatus(self, bookA), folder)
        assertEquals(listOf("A.txt" to 12L), listed.map { it.name to it.sizeBytes })
        assertEquals(emptyList<RemoteFileEntry>(), WebDavClient.parseListing(multistatus(self), folder))
        assertEquals(emptyList<RemoteFileEntry>(), WebDavClient.parseListing("<multistatus xmlns=\"DAV:\"/>", folder))
        assertEquals(
            listOf("A.txt"),
            WebDavClient.parseListing(
                "<D:multistatus xmlns:D=\"DAV:\"><D:response><D:href>$folder</D:href></D:response>" +
                    "<D:response><D:href>${folder}A.txt</D:href></D:response></D:multistatus >\n", folder
            ).map { it.name }
        )
    }

    @Test
    fun `a WebDAV file without a size is not taken for an empty one`() {
        val listed = WebDavClient.parseListing(
            multistatus(
                self,
                response("/dav/Readify/books/empty", "<d:getcontentlength>0</d:getcontentlength>"),
                response("/dav/Readify/books/none"),
                response("/dav/Readify/books/blank", "<d:getcontentlength/>"),
                response("/dav/Readify/books/negative", "<d:getcontentlength>-1</d:getcontentlength>"),
            ),
            folder
        )
        assertEquals(listOf(0L, null, null, null), listed.map { it.sizeBytes })
    }

    @Test
    fun `a WebDAV answer that is not a complete list is an error`() {
        val whole = multistatus(self, bookA)
        val answers = mapOf(
            "empty" to "",
            "sign-in page" to "<html><body>Sign in</body></html>",
            "other XML" to "<?xml version=\"1.0\"?><d:error xmlns:d=\"DAV:\"/>",
            "JSON" to "{\"error\":\"busy\"}",
            "cut off between two files" to whole.substringBefore("<d:response><d:href>/dav/Readify/books/A.txt"),
            "cut off in a file" to whole.substringBefore("</d:prop></d:propstat></d:response></d:multistatus>"),
            "file without a path" to multistatus(self, "<d:response><d:propstat/></d:response>"),
        )
        for ((label, body) in answers) assertUnreadable(label) { WebDavClient.parseListing(body, folder) }
    }

    @Test
    fun `a Google Drive folder is read, also when it is really empty`() {
        val body = """{"files":[{"id":"1","name":"A.txt","size":"12","mimeType":"text/plain"},
            {"id":"2","name":"sub","mimeType":"application/vnd.google-apps.folder"}]}"""
        assertEquals(
            listOf(
                RemoteFileEntry("A.txt", sizeBytes = 12L, remoteId = "1"),
                RemoteFileEntry("sub", isDirectory = true, remoteId = "2"),
            ),
            GoogleDriveClient.parseFiles(body)
        )
        assertEquals(emptyList<RemoteFileEntry>(), GoogleDriveClient.parseFiles("""{ "files": [] }"""))
    }

    @Test
    fun `a Google Drive answer without a file list is an error`() {
        val answers = mapOf(
            "empty" to "",
            "sign-in page" to "<html><body>Sign in</body></html>",
            "no list" to "{}",
            "error with HTTP 200" to """{"error":{"code":500}}""",
            "list of another type" to """{"files":"A.txt"}""",
            "null" to """{"files":null}""",
            "cut off" to """{"files":[{"id":"1","name":"A.txt"}""",
            "file without an id" to """{"files":[{"name":"A.txt"}]}""",
            "not a file" to """{"files":["A.txt"]}""",
        )
        for ((label, body) in answers) assertUnreadable(label) { GoogleDriveClient.parseFiles(body) }
    }
}
