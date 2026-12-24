package com.inkflow.reader.sync

/** Not implemented yet: the tests come first. */
internal object CloudStateRepair {
    suspend fun backUp(
        client: CloudStorageClient,
        stateFile: String,
        damaged: ByteArray,
        nowMs: Long = System.currentTimeMillis(),
    ): String = ""

    suspend fun replaceState(
        client: CloudStorageClient,
        stateFile: String,
        damaged: ByteArray,
        rebuilt: ByteArray,
    ) {
        client.uploadBytes(stateFile, rebuilt).getOrThrow()
    }
}
