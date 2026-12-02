package com.inkflow.reader.data

import java.io.File

object DesktopPaths {

    val appDataDir: File by lazy {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val base = when {
            os.contains("win") -> {
                System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
                    ?: File(System.getProperty("user.home"), "AppData/Roaming")
            }
            os.contains("mac") -> {
                File(System.getProperty("user.home"), "Library/Application Support")
            }
            else -> {
                System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                    ?: File(System.getProperty("user.home"), ".local/share")
            }
        }
        File(base, "Readify").apply { mkdirs() }
    }

    val cacheDir: File by lazy {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val base = when {
            os.contains("win") -> {
                System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
                    ?: File(System.getProperty("user.home"), "AppData/Local")
            }
            os.contains("mac") -> {
                File(System.getProperty("user.home"), "Library/Caches")
            }
            else -> {
                System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                    ?: File(System.getProperty("user.home"), ".cache")
            }
        }
        File(base, "Readify").apply { mkdirs() }
    }

    val booksDir: File by lazy { File(appDataDir, "books").apply { mkdirs() } }
    val coversDir: File by lazy { File(appDataDir, "covers").apply { mkdirs() } }
    val fontsDir: File by lazy { File(appDataDir, "fonts").apply { mkdirs() } }
    val extensionApksDir: File by lazy { File(appDataDir, "extension_apks").apply { mkdirs() } }
    val oneechanRootDir: File by lazy { File(appDataDir, "oneechan").apply { mkdirs() } }

    fun resolveBundledHostJar(): File? {
        val codeSourceDir = runCatching {
            File(DesktopPaths::class.java.protectionDomain.codeSource.location.toURI()).parentFile
        }.getOrNull()
        val candidates = buildList {
            System.getProperty("readify.extensionHostJar")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getenv("READIFY_EXTENSION_HOST_JAR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { resDir ->
                add(File(resDir, "oneechan-extension-host.jar"))
                add(File(resDir, "common/oneechan-extension-host.jar"))
            }
            if (codeSourceDir != null) {
                add(File(codeSourceDir, "resources/oneechan-extension-host.jar"))
                add(File(codeSourceDir, "oneechan-extension-host.jar"))
                codeSourceDir.parentFile?.let { appRoot ->
                    add(File(appRoot, "app/resources/oneechan-extension-host.jar"))
                    add(File(appRoot, "resources/oneechan-extension-host.jar"))
                }
            }
            add(File("app/resources/oneechan-extension-host.jar"))
            add(File("app-resources/common/oneechan-extension-host.jar"))
            add(File("desktop/app-resources/common/oneechan-extension-host.jar"))
            add(File("../ios/Vendor/oneechan-runtime/extension-host/host-desktop/build/libs/oneechan-extension-host.jar"))
            add(File("ios/Vendor/oneechan-runtime/extension-host/host-desktop/build/libs/oneechan-extension-host.jar"))
        }
        return candidates.firstOrNull { it.isFile && it.length() > 0L }
    }

    fun resolveJavaLauncher(windowlessOnWindows: Boolean = true): String {
        val javaHome = System.getProperty("java.home").orEmpty()
        val isWin = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        if (javaHome.isNotBlank()) {
            val binDir = File(javaHome, "bin")
            if (isWin) {
                if (windowlessOnWindows) {
                    val javaw = File(binDir, "javaw.exe")
                    if (javaw.isFile) return javaw.absolutePath
                }
                val javaExe = File(binDir, "java.exe")
                if (javaExe.isFile) return javaExe.absolutePath
            } else {
                val javaBin = File(binDir, "java")
                if (javaBin.isFile) return javaBin.absolutePath
            }
        }
        return if (isWin && windowlessOnWindows) "javaw" else "java"
    }
}
