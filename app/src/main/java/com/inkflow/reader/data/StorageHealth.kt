package com.inkflow.reader.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local data cannot be read right now, so a sync would work with incomplete data. */
class StoragePausedException : IOException("本機資料檔暫時無法讀取，已中止同步，未寫入本機與雲端；請稍後再試")

/**
 * Tells the screen what happened to a damaged or unreadable state file.
 * The Android and desktop copies of this file are identical; change both together.
 */
object StorageHealth {

    data class Notice(val message: String, val canDismiss: Boolean = true)

    private const val SAVE_FAILURE = "save"

    private val _notices = MutableStateFlow<Map<String, Notice>>(emptyMap())

    /** Keyed by the file's display name. */
    val notices: StateFlow<Map<String, Notice>> = _notices.asStateFlow()

    /** For [SafeJsonFile.read]; [label] is what the user calls the content of the file. */
    fun reporter(label: String): (SafeJsonFile.Status, Long) -> Unit = { status, backupTime ->
        when (status) {
            // Other notices stay until the user has seen them.
            SafeJsonFile.Status.OK -> _notices.update { if (it[label]?.canDismiss == false) it - label else it }
            SafeJsonFile.Status.RESTORED -> show(
                label,
                "「$label」資料檔損壞或遺失，已還原為 ${formatTime(backupTime)} 的備份。之後的變更可能不在其中，請檢查。"
            )
            SafeJsonFile.Status.PARTIAL -> show(label, "「$label」有部分紀錄損壞，已略過；原檔已另存。")
            SafeJsonFile.Status.LOST -> show(label, "「$label」讀取失敗，也沒有可用的備份，目前是空的；損壞的檔案已另存。")
            SafeJsonFile.Status.PAUSED -> show(
                label,
                "「$label」暫時無法讀取，已暫停寫入。恢復之前的變更不會儲存，也不會同步。",
                canDismiss = false
            )
        }
    }

    fun reportSaveFailure() = show(SAVE_FAILURE, "閱讀進度儲存失敗，請確認磁碟空間與資料夾權限。")

    fun dismiss() = _notices.update { all -> all.filterValues { !it.canDismiss } }

    private fun show(key: String, message: String, canDismiss: Boolean = true) =
        _notices.update { it + (key to Notice(message, canDismiss)) }

    private fun formatTime(ms: Long): String = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.ROOT).format(Date(ms))
}
