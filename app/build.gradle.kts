import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Built-in Google sign-in client. CI passes it from repository secrets; a local build can set
// readify.googleClientId / readify.googleClientSecret in local.properties. Without it, users enter their own client.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

fun builtInOAuthField(envName: String, propertyName: String): String {
    val value = System.getenv(envName)?.takeIf { it.isNotBlank() } ?: localProperties.getProperty(propertyName).orEmpty()
    return "\"" + value.trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

android {
    namespace = "com.inkflow.reader"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.inkflow.reader"
        minSdk = 33
        targetSdk = 36
        versionCode = 33
        versionName = "1.7.2"

        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_ID", builtInOAuthField("READIFY_GOOGLE_CLIENT_ID", "readify.googleClientId"))
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_SECRET", builtInOAuthField("READIFY_GOOGLE_CLIENT_SECRET", "readify.googleClientSecret"))

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val persistentKeystorePath = System.getenv("READIFY_KEYSTORE_FILE")
        ?.takeIf { it.isNotBlank() && file(it).isFile }
    val persistentSigning = if (persistentKeystorePath != null) {
        signingConfigs.create("persistent") {
            storeFile = file(persistentKeystorePath)
            storePassword = System.getenv("READIFY_KEYSTORE_PASSWORD").orEmpty()
            keyAlias = System.getenv("READIFY_KEY_ALIAS").orEmpty()
            keyPassword = System.getenv("READIFY_KEY_PASSWORD").orEmpty()
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    } else null

    buildTypes {
        debug {
            if (persistentSigning != null) {
                signingConfig = persistentSigning
            }
        }
        release {
            if (persistentSigning != null) {
                signingConfig = persistentSigning
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.preference:preference-ktx:1.2.1")

    implementation(platform("androidx.compose:compose-bom:2026.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Extension Sources (Tachiyomi / Mihon / Keiyoushi extlib 1.3–1.6 binary compatibility runtime)
    implementation(kotlin("reflect"))
    implementation(platform("org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.11.0"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.11.0")
    implementation("io.github.pdvrieze.xmlutil:core-android:1.0.1")
    implementation("io.github.pdvrieze.xmlutil:serialization:1.0.1")
    implementation("com.squareup.okio:okio:3.18.2")
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("com.squareup.okhttp3:logging-interceptor:5.4.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.4.0")
    implementation("com.squareup.okhttp3:okhttp-brotli:5.4.0")
    implementation("com.squareup.okhttp3:okhttp-zstd:5.4.0")
    implementation("io.reactivex:rxjava:1.3.8")
    implementation("io.reactivex:rxandroid:1.2.1")
    implementation("app.cash.quickjs:quickjs-android:0.9.2")
    implementation(platform("io.insert-koin:koin-bom:4.0.4"))
    implementation("io.insert-koin:koin-core")
    implementation("com.github.null2264:injekt-koin:aad18b6148")

    // EPUB & MOBI/AZW3 HTML/XML parsing (also shared with extension sources)
    implementation("org.jsoup:jsoup:1.24.1")

    // Traditional / Simplified Chinese conversion (Taiwan standard via ZhTwConverterUtil)
    implementation("com.github.houbb:opencc4j:1.14.0")

    // PDF text extraction for PDF Reflow mode
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // RAR4 / RAR5 / 7z archive extraction for CBR comic archives (16KB ELF aligned)
    implementation("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.03")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1") {
        // 160 MB for drawing and SQLite, which no test uses.
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
    debugImplementation("androidx.compose.ui:ui-tooling")
}
