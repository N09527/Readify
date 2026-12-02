package com.inkflow.reader.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.Component
import java.awt.Desktop
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

object FileDialogs {

    @Volatile
    private var lastDirectory: File? = null

    suspend fun pickBookFiles(parent: Component? = null): List<File> = withContext(Dispatchers.Swing) {
        val chooser = JFileChooser(lastDirectory).apply {
            dialogTitle = "選擇要匯入的電子書或漫畫檔案（可多選）"
            isMultiSelectionEnabled = true
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = FileNameExtensionFilter(
                "支援的電子書與漫畫 (*.epub, *.txt, *.pdf, *.cbz, *.cbr, *.zip, *.mobi, *.azw3)",
                "epub", "txt", "pdf", "cbz", "cbr", "zip", "mobi", "prc", "azw3", "kf8"
            )
        }
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            val selected = chooser.selectedFiles?.toList().orEmpty()
            selected.firstOrNull()?.parentFile?.let { lastDirectory = it }
            selected
        } else emptyList()
    }

    suspend fun pickDirectory(parent: Component? = null, title: String = "選擇資料夾"): File? = withContext(Dispatchers.Swing) {
        val chooser = JFileChooser(lastDirectory).apply {
            dialogTitle = title
            isMultiSelectionEnabled = false
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.also { lastDirectory = it.parentFile ?: it }
        } else null
    }

    suspend fun pickApkFile(parent: Component? = null): File? = withContext(Dispatchers.Swing) {
        val chooser = JFileChooser(lastDirectory).apply {
            dialogTitle = "選擇擴充套件安裝包 (.apk)"
            isMultiSelectionEnabled = false
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = FileNameExtensionFilter("Android 擴充套件 (*.apk)", "apk")
        }
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.also { lastDirectory = it.parentFile }
        } else null
    }

    suspend fun pickFontFile(parent: Component? = null): File? = withContext(Dispatchers.Swing) {
        val chooser = JFileChooser(lastDirectory).apply {
            dialogTitle = "選擇字型檔案 (.ttf / .otf / .ttc)"
            isMultiSelectionEnabled = false
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = FileNameExtensionFilter("字型檔案 (*.ttf, *.otf, *.ttc)", "ttf", "otf", "ttc")
        }
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.also { lastDirectory = it.parentFile }
        } else null
    }

    suspend fun pickSaveBackupZip(parent: Component? = null, defaultFileName: String): File? = withContext(Dispatchers.Swing) {
        val baseDir = lastDirectory ?: File(System.getProperty("user.home"), "Downloads").takeIf { it.isDirectory }
        val chooser = JFileChooser(baseDir).apply {
            dialogTitle = "匯出 Readify 完整備份檔 (.zip)"
            selectedFile = if (baseDir != null) File(baseDir, defaultFileName) else File(defaultFileName)
            fileFilter = FileNameExtensionFilter("Readify 備份壓縮檔 (*.zip)", "zip")
        }
        if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            val raw = chooser.selectedFile ?: return@withContext null
            lastDirectory = raw.parentFile
            if (raw.name.endsWith(".zip", ignoreCase = true)) raw else File(raw.parentFile, "${raw.name}.zip")
        } else null
    }

    suspend fun pickOpenBackupFile(parent: Component? = null): File? = withContext(Dispatchers.Swing) {
        val chooser = JFileChooser(lastDirectory).apply {
            dialogTitle = "選擇要還原的 Readify 備份檔 (.zip / .json)"
            isMultiSelectionEnabled = false
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = FileNameExtensionFilter("Readify 備份檔 (*.zip, *.json)", "zip", "json")
        }
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.also { lastDirectory = it.parentFile }
        } else null
    }

    fun openSystemBrowser(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(trimmed))
                true
            } else {
                val os = System.getProperty("os.name").orEmpty().lowercase()
                when {
                    os.contains("win") -> ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", trimmed).start()
                    os.contains("mac") -> ProcessBuilder("open", trimmed).start()
                    else -> ProcessBuilder("xdg-open", trimmed).start()
                }
                true
            }
        }.getOrDefault(false)
    }

    fun openSystemFolder(dir: File): Boolean {
        if (!dir.exists()) dir.mkdirs()
        return runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir)
                true
            } else {
                val os = System.getProperty("os.name").orEmpty().lowercase()
                when {
                    os.contains("win") -> ProcessBuilder("explorer.exe", dir.absolutePath).start()
                    os.contains("mac") -> ProcessBuilder("open", dir.absolutePath).start()
                    else -> ProcessBuilder("xdg-open", dir.absolutePath).start()
                }
                true
            }
        }.getOrDefault(false)
    }
}
