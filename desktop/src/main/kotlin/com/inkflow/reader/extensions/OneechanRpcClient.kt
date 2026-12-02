package com.inkflow.reader.extensions

import com.inkflow.reader.data.DesktopPaths
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class OneechanRpcClient(
    private val onToast: (String) -> Unit = {},
) {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        classDiscriminator = "type"
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()

    @Volatile
    private var hostProcess: Process? = null

    @Volatile
    private var hostPort: Int = 0

    @Volatile
    private var hostToken: String = ""

    @Volatile
    private var initializedUserAgent: String? = null

    private val pendingJobs = ConcurrentHashMap<String, CompletableDeferred<HostInstalledExtensionDto>>()
    private val recentCompletedJobs = ConcurrentHashMap<String, Result<HostInstalledExtensionDto>>()

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            shutdown()
        })
    }

    val isHostJarAvailable: Boolean
        get() = DesktopPaths.resolveBundledHostJar() != null

    suspend fun ensureStarted(customUserAgent: String? = null) {
        if (customUserAgent != null) {
            initializedUserAgent = customUserAgent
        }
        val currentProc = hostProcess
        if (currentProc != null && currentProc.isAlive && hostPort > 0) {
            return
        }
        startMutex.withLock {
            val again = hostProcess
            if (again != null && again.isAlive && hostPort > 0) return

            val hostJar = DesktopPaths.resolveBundledHostJar()
                ?: throw IllegalStateException("找不到內嵌擴充執行主機 (oneechan-extension-host.jar)")

            val freePort = ServerSocket(0).use { it.localPort }
            val token = UUID.randomUUID().toString()
            val javaCmd = DesktopPaths.resolveJavaLauncher(windowlessOnWindows = true)
            val dataDir = DesktopPaths.oneechanRootDir

            val cmd = listOf(
                javaCmd,
                "-XX:+UnlockDiagnosticVMOptions",
                "-XX:-BytecodeVerificationRemote",
                "-Djava.awt.headless=true",
                "-Dfile.encoding=UTF-8",
                "-Xmx768m",
                "-jar",
                hostJar.absolutePath,
                "--data",
                dataDir.absolutePath,
                "--port",
                freePort.toString(),
                "--token",
                token
            )

            val logFile = File(DesktopPaths.cacheDir, "oneechan-host.log")
            val pb = ProcessBuilder(cmd)
                .directory(DesktopPaths.appDataDir)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.to(logFile))

            val proc = pb.start()
            hostProcess = proc
            hostPort = freePort
            hostToken = token

            // Wait until /health returns 200
            var healthy = false
            repeat(60) {
                if (!proc.isAlive) {
                    val errLog = runCatching { logFile.readText().takeLast(600) }.getOrDefault("")
                    throw IllegalStateException("擴充主機啟動失敗（Exit ${proc.exitValue()}）：$errLog")
                }
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("http://127.0.0.1:$freePort/health")
                        .header("X-Oneechan-Token", token)
                        .get()
                        .build()
                    httpClient.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) {
                    healthy = true
                    return@repeat
                }
                delay(150)
            }
            if (!healthy) {
                proc.destroyForcibly()
                hostProcess = null
                throw IllegalStateException("等待擴充主機就緒逾時")
            }

            startEventStream(freePort, token)

            val ua = initializedUserAgent?.takeIf { it.isNotBlank() }
            callRaw(
                "host.init",
                json.encodeToJsonElement(
                    HostInitParamsDto(
                        userAgent = ua,
                        replaceAndroidUserAgents = true,
                        bypassEnabled = true,
                        nativeNet = false,
                        webView = false
                    )
                )
            )
        }
    }

    private fun startEventStream(port: Int, token: String) {
        scope.launch {
            while (hostProcess?.isAlive == true && hostPort == port) {
                runCatching {
                    val req = Request.Builder()
                        .url("http://127.0.0.1:$port/events")
                        .header("X-Oneechan-Token", token)
                        .get()
                        .build()
                    sseClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream(), Charsets.UTF_8))
                        var line = reader.readLine()
                        while (line != null) {
                            if (line.startsWith("data:")) {
                                val rawData = line.removePrefix("data:").trim()
                                if (rawData.isNotEmpty()) {
                                    handleSsePayload(rawData)
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                }
                delay(1000)
            }
        }
    }

    private fun handleSsePayload(rawJson: String) {
        val evt = runCatching { json.decodeFromString(RpcEventDto.serializer(), rawJson) }.getOrNull() ?: return
        when (evt.event) {
            "ext.progress" -> {
                val prog = runCatching { json.decodeFromJsonElement(HostExtProgressEvent.serializer(), evt.data) }.getOrNull() ?: return
                when (prog.phase) {
                    "DONE" -> {
                        val ext = prog.extension
                        val res = if (ext != null) {
                            Result.success(ext)
                        } else {
                            Result.failure(IllegalStateException("擴充套件安裝完成但未回傳資訊"))
                        }
                        recentCompletedJobs[prog.jobId] = res
                        pendingJobs.remove(prog.jobId)?.let { def ->
                            res.fold(onSuccess = { def.complete(it) }, onFailure = { def.completeExceptionally(it) })
                        }
                    }
                    "FAILED" -> {
                        val msg = prog.error?.message?.ifBlank { "擴充套件安裝失敗" } ?: "擴充套件安裝失敗"
                        val err = IllegalStateException(msg)
                        recentCompletedJobs[prog.jobId] = Result.failure(err)
                        pendingJobs.remove(prog.jobId)?.completeExceptionally(err)
                    }
                }
            }
            "host.toast" -> {
                val obj = evt.data as? JsonObject ?: return
                val text = obj["text"]?.toString()?.trim('"').orEmpty()
                if (text.isNotBlank()) onToast(text)
            }
            "net.challengeRequired" -> {
                val obj = evt.data as? JsonObject ?: return
                val challengeId = obj["challengeId"]?.toString()?.trim('"').orEmpty()
                if (challengeId.isNotBlank()) {
                    // Unblock JVM challenge solver immediately so request returns clear Cloudflare message
                    scope.launch {
                        runCatching {
                            callRaw(
                                "net.challengeResolved",
                                json.parseToJsonElement(
                                    """{"challengeId":"$challengeId","solved":false,"reason":"請在瀏覽器開啟網站並將 cf_clearance Cookie 匯入擴充設定"}"""
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun callRaw(method: String, params: JsonElement = JsonObject(emptyMap())): JsonElement = withContext(Dispatchers.IO) {
        ensureStarted()
        val reqId = UUID.randomUUID().toString()
        val payload = json.encodeToString(RpcRequestDto.serializer(), RpcRequestDto(reqId, method, params))
        val httpReq = Request.Builder()
            .url("http://127.0.0.1:$hostPort/rpc")
            .header("X-Oneechan-Token", hostToken)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val rawResp = httpClient.newCall(httpReq).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("擴充主機通訊錯誤 (HTTP ${resp.code})：$text")
            }
            text
        }
        val rpcResp = json.decodeFromString(RpcResponseDto.serializer(), rawResp)
        rpcResp.error?.let { err ->
            throw IllegalStateException(err.message.ifBlank { "擴充主機錯誤 (${err.code})" })
        }
        rpcResp.result ?: JsonObject(emptyMap())
    }

    suspend fun awaitInstallJob(jobId: String, timeoutMs: Long = 180_000L): HostInstalledExtensionDto {
        val deferred = CompletableDeferred<HostInstalledExtensionDto>()
        pendingJobs[jobId] = deferred
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pendingJobs.remove(jobId)
        }
    }

    fun registerJobWaiter(): Pair<String, CompletableDeferred<HostInstalledExtensionDto>> {
        val deferred = CompletableDeferred<HostInstalledExtensionDto>()
        return "" to deferred
    }

    suspend fun launchAndAwaitJob(startCall: suspend () -> HostJobDto): HostInstalledExtensionDto {
        val job = startCall()
        recentCompletedJobs.remove(job.jobId)?.let { return it.getOrThrow() }
        val deferred = CompletableDeferred<HostInstalledExtensionDto>()
        pendingJobs[job.jobId] = deferred
        recentCompletedJobs.remove(job.jobId)?.let {
            pendingJobs.remove(job.jobId)
            return it.getOrThrow()
        }
        return try {
            withTimeout(180_000L) {
                deferred.await()
            }
        } finally {
            pendingJobs.remove(job.jobId)
            recentCompletedJobs.remove(job.jobId)
        }
    }

    fun shutdown() {
        val proc = hostProcess
        hostProcess = null
        hostPort = 0
        if (proc != null && proc.isAlive) {
            runCatching {
                proc.destroy()
                if (!proc.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
    }
}
