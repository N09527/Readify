package com.inkflow.reader.sync

import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

class CloudLibraryModel(
    private val list: suspend () -> Result<List<CloudOnlyBook>>,
    private val retrieve: suspend (CloudOnlyBook) -> Result<BookItem>,
    private val delete: suspend (CloudOnlyBook) -> Result<Unit>,
) {
    data class State(
        val books: List<CloudOnlyBook>? = null,
        val busy: String? = null,
        val message: String? = null,
        val isError: Boolean = false,
        val pendingDelete: CloudOnlyBook? = null,
    )

    val state: StateFlow<State> = MutableStateFlow(State())

    suspend fun refresh() {}
    suspend fun retrieve(book: CloudOnlyBook) {}
    fun askDelete(book: CloudOnlyBook) {}
    fun cancelDelete() {}
    suspend fun confirmDelete() {}
}
