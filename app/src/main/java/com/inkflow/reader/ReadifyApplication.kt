package com.inkflow.reader

import android.app.Application
import android.content.Context
import android.os.Build
import android.webkit.WebView
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import nl.adaptivity.xmlutil.XmlDeclMode
import nl.adaptivity.xmlutil.core.XmlVersion
import nl.adaptivity.xmlutil.serialization.XML
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.dsl.module

class ReadifyApplication : Application() {

    @OptIn(ExperimentalSerializationApi::class)
    override fun onCreate() {
        super.onCreate()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val process = getProcessName()
            if (packageName != process) {
                runCatching { WebView.setDataDirectorySuffix(process) }
            }
        }

        if (GlobalContext.getOrNull() == null) {
            val app = this
            startKoin {
                modules(
                    module {
                        single<Application> { app }
                        single<Context> { app }
                        single { NetworkHelper(app) }
                        single { JavaScriptEngine(app) }
                        single {
                            Json {
                                ignoreUnknownKeys = true
                                explicitNulls = false
                                isLenient = true
                            }
                        }
                        single<ProtoBuf> { ProtoBuf }
                        single {
                            XML {
                                defaultPolicy {
                                    ignoreUnknownChildren()
                                }
                                autoPolymorphic = true
                                xmlDeclMode = XmlDeclMode.Charset
                                indent = 2
                                xmlVersion = XmlVersion.XML10
                            }
                        }
                    }
                )
            }
        }
    }
}
