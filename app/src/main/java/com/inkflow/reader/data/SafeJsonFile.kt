package com.inkflow.reader.data

import java.io.File

/**
 * Writes the app's JSON state files.
 * The Android and desktop copies of this file are identical; change both together.
 */
object SafeJsonFile {

    /** Points where tests can make a write fail. */
    internal enum class Step { HALF_WRITTEN, BEFORE_REPLACE }

    fun write(target: File, text: String) = write(target, text) {}

    internal fun write(target: File, text: String, onStep: (Step) -> Unit) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val half = bytes.size / 2
        target.outputStream().use { out ->
            out.write(bytes, 0, half)
            onStep(Step.HALF_WRITTEN)
            out.write(bytes, half, bytes.size - half)
        }
        onStep(Step.BEFORE_REPLACE)
    }
}
