package com.inkflow.reader.sync

import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A book in the cloud library that is not on this device's shelf. */
data class CloudOnlyBook(
    val id: String,
    /** Falls back to the file name when the cloud has only the file and no record of the book. */
    val title: String,
    val author: String,
    val format: BookFormat,
    val fileName: String,
    val sizeBytes: Long,
    /** False when only the record is in the cloud, e.g. because the other device does not sync book files. */
    val fileInCloud: Boolean,
)

/**
 * The cloud library keeps every book until the user removes it: by deleting it from a shelf, which leaves a deletion
 * record, or by hand in the cloud library list. A book file that no record refers to is never removed by a sync.
 * The Android and desktop copies of this file are identical; change both together.
 */
internal object CloudLibrary {

    /** The only files a sync may delete: those of books the user deleted, and packages of uninstalled extensions. */
    fun filesToDelete(
        deletedBooks: Set<String>,
        live: Set<String>,
        uninstalledExtensions: Set<String>,
        existing: Set<String>,
    ): List<String> =
        ((deletedBooks - live) + uninstalledExtensions).filter { it in existing }.distinct().sorted()

    /** Book files in the cloud that nothing in [known] accounts for. */
    fun unrecordedFiles(
        files: Collection<RemoteFileEntry>,
        known: Set<String>,
        extensionPrefix: String,
        formatOf: (String) -> BookFormat?,
    ): List<CloudOnlyBook> = files.mapNotNull { file ->
        if (file.name in known || file.name.startsWith(extensionPrefix)) return@mapNotNull null
        val id = file.name.substringBeforeLast('.')
        val format = formatOf(file.name)
        if (id.isBlank() || format == null) return@mapNotNull null
        CloudOnlyBook(id, file.name, "", format, file.name, file.sizeBytes, fileInCloud = true)
    }
}

/** State of the cloud library list. Deleting takes two steps: [askDelete], then [confirmDelete]. */
class CloudLibraryModel(
    private val list: suspend () -> Result<List<CloudOnlyBook>>,
    private val retrieve: suspend (CloudOnlyBook) -> Result<BookItem>,
    private val delete: suspend (CloudOnlyBook) -> Result<Unit>,
) {
    data class State(
        /** null until the list has been read. */
        val books: List<CloudOnlyBook>? = null,
        val busy: String? = null,
        val message: String? = null,
        val isError: Boolean = false,
        val pendingDelete: CloudOnlyBook? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** @param quiet keeps the last message, for a refresh the user did not ask for */
    suspend fun refresh(quiet: Boolean = false) = run("正在讀取雲端書庫…", keepMessage = quiet) {
        list().fold(
            onSuccess = { books -> _state.update { it.copy(books = books) } },
            onFailure = { fail("讀取雲端書庫失敗：${it.message}") },
        )
    }

    suspend fun retrieve(book: CloudOnlyBook) = run("正在取回「${book.title}」…") {
        retrieve.invoke(book).fold(
            onSuccess = { done(book, "已將「${it.title}」加入這台書架") },
            onFailure = { fail("取回「${book.title}」失敗：${it.message}") },
        )
    }

    fun askDelete(book: CloudOnlyBook) = _state.update { if (it.busy == null) it.copy(pendingDelete = book) else it }

    fun cancelDelete() = _state.update { it.copy(pendingDelete = null) }

    suspend fun confirmDelete() {
        val book = _state.value.pendingDelete ?: return
        cancelDelete()
        run("正在刪除雲端的「${book.title}」…") {
            delete.invoke(book).fold(
                onSuccess = { done(book, "已從雲端書庫刪除「${book.title}」") },
                onFailure = { fail("刪除「${book.title}」失敗：${it.message}") },
            )
        }
    }

    private suspend fun run(busy: String, keepMessage: Boolean = false, action: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { if (keepMessage) it.copy(busy = busy) else it.copy(busy = busy, message = null, isError = false) }
        try {
            action()
        } finally {
            _state.update { it.copy(busy = null) }
        }
    }

    private fun done(book: CloudOnlyBook, message: String) =
        _state.update { it.copy(books = it.books?.minus(book), message = message) }

    private fun fail(message: String) = _state.update { it.copy(message = message, isError = true) }
}
