package com.inkflow.reader.data

import java.io.IOException

/**
 * [keptCount] books are still on the shelf, because deleting them could not be recorded: the next sync would
 * have brought them back. [deletedCount] others are gone. The message is for the user.
 */
class BooksNotDeletedException(val keptCount: Int, val deletedCount: Int, cause: Throwable) :
    IOException(describe(keptCount, deletedCount, cause), cause) {

    private companion object {
        fun describe(kept: Int, deleted: Int, cause: Throwable): String {
            val result = if (deleted == 0) "沒有刪除" else "已刪除 $deleted 本，另有 $kept 本沒有刪除"
            val advice = if (cause is StoragePausedException) "本機資料檔暫時無法讀取，請稍後再試。" else "無法儲存刪除紀錄，請確認儲存空間後再試。"
            return "$result：$advice"
        }
    }
}

/**
 * Runs [delete] and returns what the user has to know if it did not fully succeed.
 * The Android and desktop copies of this file are identical; change both together.
 */
fun deletionProblem(delete: () -> Unit): String? = try {
    delete()
    null
} catch (e: BooksNotDeletedException) {
    e.message
} catch (e: IOException) {
    "變更沒有完整儲存，請確認儲存空間。"
}
