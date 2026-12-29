package com.inkflow.reader.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** [file] could not be saved on this device. It still holds what it held before. */
class StateSaveException(file: File, cause: Throwable) :
    IOException("無法寫入這台裝置的資料檔 ${file.name}：${cause.message ?: cause.javaClass.simpleName}", cause)

/**
 * Writes the app's JSON state files so that a crash, a full disk or a killed process leaves either
 * the complete old version or the complete new one, and reads the important ones so that a damaged
 * or unreadable file is never mistaken for an empty one.
 * The Android and desktop copies of this file are identical; change both together.
 */
object SafeJsonFile {

    /** Points where tests can make a write fail. */
    internal enum class Step { HALF_WRITTEN, BEFORE_REPLACE }

    enum class Status {
        /** Read normally, or never written yet. */
        OK,

        /** Damaged or missing; now holds the backup again. */
        RESTORED,

        /** Some records are damaged and were left out. The original was copied aside. */
        PARTIAL,

        /** Damaged, and no usable backup. The damaged file was moved aside. */
        LOST,

        /** Cannot be read right now. Writes are dropped until a read succeeds. */
        PAUSED,
    }

    /** What a parser got out of a file. It should throw when nothing is usable. */
    class Parsed<T>(val value: T, val skippedRecords: Boolean = false)

    private const val REPLACE_ATTEMPTS = 5
    private const val READ_ATTEMPTS = 3
    private const val MAX_CORRUPT_COPIES = 3
    private const val BACKUP_ROTATION_MS = 24L * 60 * 60 * 1000
    private val CORRUPT_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")

    /** Always taken last, so it cannot deadlock. Keeps two writers from sharing one temp file. */
    private val writeLock = Any()

    // Keyed by path and shared by the whole process: Android has more than one AppRepository.
    private val paused = HashSet<String>()
    private val backedUp = HashSet<String>()
    private val replacements = HashMap<String, Int>()

    /**
     * Throws [StateSaveException] if anything fails; [target] is then unchanged. Never falls back to overwriting in place.
     * During a sync it must reach [com.inkflow.reader.sync.CloudSyncManager], which counts it as an error.
     * Does nothing while [isPaused], because the caller's data then does not include what is on disk.
     */
    fun write(target: File, text: String) = synchronized(writeLock) {
        if (!isPaused(target)) {
            try {
                write(target, text) {}
            } catch (e: Exception) {
                throw StateSaveException(target, e)
            }
        }
    }

    fun isPaused(target: File): Boolean = synchronized(writeLock) { target.absolutePath in paused }

    /** Goes up whenever [read] had to return something other than the file's own full content. */
    fun replacementCount(target: File): Int = synchronized(writeLock) { replacements[target.absolutePath] ?: 0 }

    /**
     * Reads [target], falling back to its backups. Never throws and never returns [empty] without
     * reporting why, except for a file that was never written.
     *
     * The first good read after a start also refreshes the backups, `.bak` and the older `.bak.prev`.
     * Not for files with credentials: this keeps copies of them.
     *
     * @param onStatus gets the outcome, and for [Status.RESTORED] the time the backup was made
     */
    fun <T> read(target: File, empty: T, onStatus: (Status, Long) -> Unit, parse: (String) -> Parsed<T>): T =
        read(target, empty, onStatus, parse) { Files.readAllBytes(it.toPath()) }

    internal fun <T> read(
        target: File,
        empty: T,
        onStatus: (Status, Long) -> Unit,
        parse: (String) -> Parsed<T>,
        readBytes: (File) -> ByteArray,
    ): T = synchronized(writeLock) {
        val path = target.absolutePath
        try {
            val bytes = readOrNull(target, readBytes)
            val parsed = bytes?.let { tryParse(it, parse) }
            if (parsed != null) {
                if (!parsed.skippedRecords) {
                    paused.remove(path)
                    if (backedUp.add(path)) runCatching { backUp(target, bytes) }
                    onStatus(Status.OK, 0L)
                } else {
                    val isNew = keepCorruptCopy(target, bytes)
                    paused.remove(path)
                    if (isNew) replaced(path)
                    onStatus(if (isNew) Status.PARTIAL else Status.OK, 0L)
                }
                return parsed.value
            }

            var backup: Parsed<T>? = null
            var backupTime = 0L
            var damaged = bytes != null
            if (bytes != null) moveAside(target, target)
            for (file in listOf(backupOf(target), olderBackupOf(target))) {
                val backupBytes = readOrNull(file, readBytes) ?: continue
                backup = tryParse(backupBytes, parse)
                if (backup != null) {
                    backupTime = file.lastModified()
                    // If this fails, the next read restores again.
                    runCatching { writeBytes(target, backupBytes) }
                    break
                }
                damaged = true
                // Out of the way, or the next rotation would push it over the good older backup.
                moveAside(file, target)
            }
            paused.remove(path)
            if (backup != null || damaged) replaced(path)
            val status = if (backup != null) Status.RESTORED else if (damaged) Status.LOST else Status.OK
            onStatus(status, backupTime)
            backup?.value ?: empty
        } catch (e: IOException) {
            // Also when a damaged file cannot be kept: writing would then destroy the only copy.
            paused.add(path)
            onStatus(Status.PAUSED, 0L)
            empty
        }
    }

    /** Makes the next [read] behave like the first one after a start. */
    internal fun forgetSessionForTest() = synchronized(writeLock) { backedUp.clear() }

    private fun backupOf(target: File) = File(target.path + ".bak")
    private fun olderBackupOf(target: File) = File(target.path + ".bak.prev")

    private fun replaced(path: String) {
        replacements[path] = (replacements[path] ?: 0) + 1
    }

    private fun <T> tryParse(bytes: ByteArray, parse: (String) -> Parsed<T>): Parsed<T>? =
        runCatching { parse(String(bytes, Charsets.UTF_8)) }.getOrNull()

    /** Null only if the file certainly does not exist. Something else may hold it briefly, so retry. */
    private fun readOrNull(file: File, readBytes: (File) -> ByteArray): ByteArray? {
        // Once paused, don't make every page turn wait for the retries.
        val attempts = if (file.absolutePath in paused) 1 else READ_ATTEMPTS
        for (attempt in 1..attempts) {
            if (Files.notExists(file.toPath())) return null
            try {
                return readBytes(file)
            } catch (e: IOException) {
                if (attempt == attempts) throw e
                Thread.sleep(25L shl attempt)
            }
        }
        return null
    }

    private fun backUp(target: File, bytes: ByteArray) {
        val backup = backupOf(target)
        val older = olderBackupOf(target)
        if (backup.isFile) {
            if (Files.readAllBytes(backup.toPath()).contentEquals(bytes)) return
            // Rotating on every start would leave two copies from the same hour.
            if (!older.isFile || System.currentTimeMillis() - older.lastModified() > BACKUP_ROTATION_MS) {
                replace(backup, older)
            }
        }
        writeBytes(backup, bytes)
    }

    private fun corruptCopies(target: File): List<File> =
        target.absoluteFile.parentFile?.listFiles { f -> f.name.startsWith(target.name + ".corrupt-") }
            .orEmpty().sortedBy { it.name }

    private fun newCorruptFile(target: File): File {
        while (true) {
            val file = File(target.path + ".corrupt-" + LocalDateTime.now().format(CORRUPT_TIME))
            if (!file.exists()) return file
            Thread.sleep(1)
        }
    }

    private fun moveAside(file: File, target: File) {
        replace(file, newCorruptFile(target))
        pruneCorruptCopies(target)
    }

    /** False if the same content was already kept; a file with a damaged record is read many times. */
    private fun keepCorruptCopy(target: File, bytes: ByteArray): Boolean {
        val known = corruptCopies(target).any {
            it.length() == bytes.size.toLong() && Files.readAllBytes(it.toPath()).contentEquals(bytes)
        }
        if (known) return false
        writeBytes(newCorruptFile(target), bytes)
        pruneCorruptCopies(target)
        return true
    }

    private fun pruneCorruptCopies(target: File) {
        corruptCopies(target).dropLast(MAX_CORRUPT_COPIES).forEach { it.delete() }
    }

    internal fun write(target: File, text: String, onStep: (Step) -> Unit) =
        writeBytes(target, text.toByteArray(Charsets.UTF_8), onStep)

    private fun writeBytes(target: File, bytes: ByteArray, onStep: (Step) -> Unit = {}) = synchronized(writeLock) {
        val temp = File(target.path + ".tmp")
        try {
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
