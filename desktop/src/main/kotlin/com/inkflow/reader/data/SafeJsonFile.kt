package com.inkflow.reader.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Writes the app's JSON state files so that a crash, a full disk or a killed process leaves either
 * the complete old version or the complete new one.
 * The Android and desktop copies of this file are identical; change both together.
 */
object SafeJsonFile {

    /** Points where tests can make a write fail. */
    internal enum class Step { HALF_WRITTEN, BEFORE_REPLACE }

    private const val REPLACE_ATTEMPTS = 5

    /** Always taken last, so it cannot deadlock. Keeps two writers from sharing one temp file. */
    private val writeLock = Any()

    /** Throws if anything fails; [target] is then unchanged. Never falls back to overwriting in place. */
    fun write(target: File, text: String) = write(target, text) {}

    internal fun write(target: File, text: String, onStep: (Step) -> Unit) = synchronized(writeLock) {
        val temp = File(target.path + ".tmp")
        try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val half = bytes.size / 2
            FileOutputStream(temp).use { out ->
                out.write(bytes, 0, half)
                onStep(Step.HALF_WRITTEN)
                out.write(bytes, half, bytes.size - half)
                out.fd.sync()
            }
            onStep(Step.BEFORE_REPLACE)
            replace(temp, target)
        } catch (e: Throwable) {
            if (temp.isFile) temp.delete()
            throw e
        }
    }

    /** On Windows, antivirus or indexing can hold the target open for a moment, so retry briefly. */
    private fun replace(temp: File, target: File) {
        for (attempt in 1..REPLACE_ATTEMPTS) {
            try {
                Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                return
            } catch (e: FileSystemException) {
                if (attempt == REPLACE_ATTEMPTS) throw e
                Thread.sleep(10L shl attempt)
            }
        }
    }
}
