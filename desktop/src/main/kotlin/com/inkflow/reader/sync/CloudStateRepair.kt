package com.inkflow.reader.sync

import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The cloud sync state exists but cannot be parsed. The user may choose to rebuild it from this device. */
class CorruptCloudStateException(message: String, cause: Throwable) : IllegalStateException(message, cause)

/**
 * The cloud side of rebuilding a corrupt sync state.
 *
 * The damaged file is copied to a new name and then overwritten, rather than renamed: at no point is the state file
 * missing, which other devices would take for a first sync. If any step fails, the damaged state is still in place.
 */
internal object CloudStateRepair {

    /** Keeps [damaged] next to [stateFile] under a new name and returns that name. Fails unless the copy reads back. */
    suspend fun backUp(
        client: CloudStorageClient,
        stateFile: String,
        damaged: ByteArray,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmssSSS", Locale.US).format(Date(nowMs))
        val backupName = "${stateFile.removeSuffix(".json")}.corrupt-$stamp.json"
        client.uploadBytes(backupName, damaged).getOrThrow()
        repeat(3) { attempt ->
            // A file that was just uploaded can take a moment to show up.
            if (attempt > 0) delay(1_000L)
            if (client.downloadBytes(backupName).getOrThrow()?.contentEquals(damaged) == true) return backupName
        }
        throw IllegalStateException("無法確認損壞的雲端紀錄已備份；已中止重建，未改動雲端同步紀錄")
    }

    /**
     * Replaces [stateFile] only if it is still exactly [damaged]. This protects a state another device has repaired
     * meanwhile, and a healthy state that merely arrived incomplete the first time.
     */
    suspend fun replaceState(
        client: CloudStorageClient,
        stateFile: String,
        damaged: ByteArray,
        rebuilt: ByteArray,
    ) {
        val current = client.downloadBytes(stateFile).getOrThrow()
        if (current == null || !current.contentEquals(damaged)) {
            throw IllegalStateException("雲端同步紀錄在重建期間已變動；已中止重建，未覆寫，請重新同步")
        }
        client.uploadBytes(stateFile, rebuilt, "application/json; charset=utf-8").getOrThrow()
    }
}

/**
 * Orphan clean-up: removing cloud book files that no record refers to.
 *
 * A rebuilt state only knows the rebuilding device's shelf, so books that exist nowhere but in the cloud look like
 * orphans. The rebuild therefore marks the state it writes, and the first full sync that reads the mark, on whichever
 * device, removes no orphans. The mark lives in the cloud state itself: it arrives together with the rebuild,
 * survives restarts, and goes away only when that sync has uploaded its own state.
 */
internal object OrphanCleanup {

    const val REBUILT_MARK = "rebuiltAwaitingFirstSync"

    /** [marked]: the state this sync read carries [REBUILT_MARK]. */
    fun orphans(existing: Set<String>, live: Set<String>, extensionPrefix: String, marked: Boolean): List<String> =
        if (marked) emptyList() else existing.filter { !it.startsWith(extensionPrefix) && it !in live }

    /** Whether the state being written needs the mark. A sync that did not look at the book files does not count. */
    fun markNextState(rebuilding: Boolean, marked: Boolean, bookFilesListed: Boolean): Boolean =
        rebuilding || (marked && !bookFilesListed)
}
