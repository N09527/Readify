import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.20"
    id("org.jetbrains.compose") version "1.7.3"
}

group = "com.inkflow.reader"
version = "1.4.0.1"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")

    implementation("org.json:json:20240303")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.github.houbb:opencc4j:1.14.0")
    implementation("org.apache.pdfbox:pdfbox:2.0.32")
    implementation("net.sf.sevenzipjbinding:sevenzipjbinding:16.02-2.01")
    implementation("net.sf.sevenzipjbinding:sevenzipjbinding-all-platforms:16.02-2.01")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}

compose.desktop {
    application {
        mainClass = "com.inkflow.reader.desktop.MainKt"

        jvmArgs += listOf(
            "-Xmx2048m",
            "-Dfile.encoding=UTF-8",
            "-Dreadify.version=1.4.0.1",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Readify"
            // Windows jpackage requires 3-part MAJOR.MINOR.PATCH; Inno Setup carries full 1.4.0.1
            packageVersion = "1.4.1"
            description = "Readify 電子書與漫畫閱讀器（支援直排、雙頁、擴充來源與跨裝置雲端同步）"
            vendor = "Readify"
            copyright = "Copyright (c) 2026 Readify"
            includeAllModules = true

            val resDir = project.layout.projectDirectory.dir("app-resources")
            if (resDir.asFile.exists()) {
                appResourcesRootDir.set(resDir)
            }

            windows {
                menuGroup = "Readify"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f49d561-9a2e-4f84-b193-4e20d1400001"
                val iconFileCandidate = project.file("src/main/resources/icon.ico")
                if (iconFileCandidate.exists()) {
                    iconFile.set(iconFileCandidate)
                }
            }
        }
    }
}
