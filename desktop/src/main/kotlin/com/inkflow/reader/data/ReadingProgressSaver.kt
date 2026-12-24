package com.inkflow.reader.data

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Saves reading progress off the UI thread, one at a time and in the order it was submitted. */
object ReadingProgressSaver {

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "reading-progress-saver").apply { isDaemon = true }
    }

    fun submit(save: () -> Unit) {
        executor.execute { runCatching(save).onFailure { StorageHealth.reportSaveFailure() } }
    }

    /** Waits until everything submitted so far is saved. False if that took longer than [timeoutMs]. */
    fun flush(timeoutMs: Long = 10_000L): Boolean =
        runCatching { executor.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS) }.isSuccess
}
