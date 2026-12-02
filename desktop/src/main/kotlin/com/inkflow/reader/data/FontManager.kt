package com.inkflow.reader.data

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.inkflow.reader.model.LocalFontItem
import java.awt.Font as AwtFont
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object FontManager {

    private val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc")
    private val composeFontCache = ConcurrentHashMap<String, FontFamily>()
    private val awtFontCache = ConcurrentHashMap<String, AwtFont>()

    private val WINDOWS_COMMON_CJK_FONTS = listOf(
        "msjh.ttc" to "微軟正黑體 (Microsoft JhengHei)",
        "msjhbd.ttc" to "微軟正黑體 粗體",
        "kaiu.ttf" to "標楷體 (DFKai-SB)",
        "mingliu.ttc" to "新細明體 / 細明體 (PMingLiU)",
        "YuGothR.ttc" to "游ゴシック (Yu Gothic)",
        "YuGothM.ttc" to "游ゴシック Medium",
        "yumin.ttf" to "游明朝 (Yu Mincho)",
        "msgothic.ttc" to "MS ゴシック",
        "msmincho.ttc" to "MS 明朝",
        "simsun.ttc" to "宋體 (SimSun)",
        "msyh.ttc" to "微軟雅黑 (Microsoft YaHei)"
    )

    fun scanAvailableFonts(customFolderPath: String?): List<LocalFontItem> {
        val result = mutableListOf<LocalFontItem>()
        val seenPaths = HashSet<String>()

        fun addFontFile(file: File, sourceLabel: String, overrideName: String? = null) {
            if (!file.isFile || file.length() <= 0L) return
            val ext = file.extension.lowercase()
            if (ext !in FONT_EXTENSIONS) return
            val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            if (!seenPaths.add(canonical.lowercase())) return
            val name = overrideName ?: file.nameWithoutExtension
            result.add(LocalFontItem(displayName = name, pathOrUri = file.absolutePath, sourceLabel = sourceLabel))
        }

        // 1. Readify 內建匯入字型資料夾
        DesktopPaths.fontsDir.listFiles()
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { addFontFile(it, "已匯入字型") }

        // 2. 使用者自訂字型掃描資料夾
        if (!customFolderPath.isNullOrBlank()) {
            val customDir = File(customFolderPath)
            if (customDir.isDirectory) {
                customDir.walkTopDown().maxDepth(3).forEach { f ->
                    addFontFile(f, "自訂字型資料夾")
                }
            }
        }

        // 3. Windows 系統常見正體中文／日文字型與使用者已安裝字型
        val winDir = System.getenv("WINDIR")?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
        val sysFontsDir = File(winDir, "Fonts")
        if (sysFontsDir.isDirectory) {
            for ((fileName, label) in WINDOWS_COMMON_CJK_FONTS) {
                addFontFile(File(sysFontsDir, fileName), "Windows 系統字型", label)
            }
        }
        val localAppData = System.getenv("LOCALAPPDATA")
        if (!localAppData.isNullOrBlank()) {
            val userWinFonts = File(localAppData, "Microsoft/Windows/Fonts")
            if (userWinFonts.isDirectory) {
                userWinFonts.listFiles()
                    ?.sortedBy { it.name.lowercase() }
                    ?.forEach { addFontFile(it, "使用者安裝字型") }
            }
        }

        return result
    }

    fun importFontFile(sourceFile: File): LocalFontItem {
        val ext = sourceFile.extension.lowercase()
        require(ext in FONT_EXTENSIONS) { "不支援的字型格式：.${ext}（請選擇 .ttf、.otf 或 .ttc）" }
        val target = File(DesktopPaths.fontsDir, sourceFile.name)
        if (sourceFile.absolutePath != target.absolutePath) {
            sourceFile.copyTo(target, overwrite = true)
        }
        return LocalFontItem(
            displayName = target.nameWithoutExtension,
            pathOrUri = target.absolutePath,
            sourceLabel = "已匯入字型"
        )
    }

    fun resolveComposeFontFamily(customFontPath: String?): FontFamily {
        if (customFontPath.isNullOrBlank()) return FontFamily.Default
        val file = File(customFontPath)
        if (!file.isFile) return FontFamily.Default
        return composeFontCache.computeIfAbsent(file.absolutePath) {
            runCatching {
                FontFamily(
                    Font(file = file, weight = FontWeight.Normal),
                    Font(file = file, weight = FontWeight.Bold)
                )
            }.getOrDefault(FontFamily.Default)
        }
    }

    fun resolveAwtFont(customFontPath: String?, sizePx: Float, bold: Boolean): AwtFont {
        val style = if (bold) AwtFont.BOLD else AwtFont.PLAIN
        if (!customFontPath.isNullOrBlank()) {
            val file = File(customFontPath)
            if (file.isFile) {
                val base = awtFontCache.computeIfAbsent(file.absolutePath) {
                    runCatching { AwtFont.createFont(AwtFont.TRUETYPE_FONT, file) }
                        .getOrElse { AwtFont(AwtFont.SANS_SERIF, AwtFont.PLAIN, 16) }
                }
                return base.deriveFont(style, sizePx)
            }
        }
        return AwtFont(AwtFont.SANS_SERIF, style, sizePx.toInt().coerceAtLeast(10)).deriveFont(style, sizePx)
    }
}
