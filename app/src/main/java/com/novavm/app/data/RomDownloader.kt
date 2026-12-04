package com.novavm.app.data

import com.novavm.app.engine.RuntimePackageItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/** 下载任务状态。 */
enum class DownloadStatus(val label: String) {
    IDLE("空闲"),
    DOWNLOADING("下载中"),
    PAUSED("已暂停"),
    COMPLETED("已完成"),
    FAILED("下载失败"),
    CANCELLED("已取消")
}

/**
 * 单个镜像的下载进度快照。
 *
 * [totalBytes] 为 `-1` 表示服务器没给出 `Content-Length`（总量未知），
 * 此时 [progressFraction] 返回 0，界面应改用“已下载 xx”文案而不是百分比。
 */
data class RomDownloadState(
    val catalogId: String,
    val fileName: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val errorMessage: String? = null,
    val savedPath: String? = null
) {

    /** 0f..1f 的完成度；总量未知且未完成时为 0f。 */
    val progressFraction: Float
        get() {
            if (status == DownloadStatus.COMPLETED) return 1f
            if (totalBytes <= 0L) return 0f
            return (downloadedBytes.toDouble() / totalBytes.toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        }

    /** 形如 `42%` 的百分比文案。 */
    val percentLabel: String
        get() = "${(progressFraction * 100f).toInt()}%"

    /** 形如 `128.0 MB / 1.5 GB` 的体量文案，总量未知时右侧显示“未知”。 */
    val sizeLabel: String
        get() {
            val total = if (totalBytes > 0L) RomDownloader.formatBytes(totalBytes) else "未知"
            return "${RomDownloader.formatBytes(downloadedBytes)} / $total"
        }

    /** 形如 `3.2 MB/s` 的速度文案。 */
    val speedLabel: String
        get() = RomDownloader.formatSpeed(speedBytesPerSec)

    /** 任务仍在进行（下载中或暂停，可继续）。 */
    val isActive: Boolean
        get() = status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED

    /** 任务已结束（成功、失败或取消）。 */
    val isFinished: Boolean
        get() = status == DownloadStatus.COMPLETED ||
            status == DownloadStatus.FAILED ||
            status == DownloadStatus.CANCELLED
}

/**
 * 通用镜像下载器：断点续传 + 手动重定向 + 进度广播。
 *
 * 行为约定：
 * - 先写 `<目标目录>/downloads/<id>.part`，支持 `Range: bytes=<n>-` 续传；
 * - 服务器不支持 Range（返回 200 而非 206）时，丢弃残片从头开始，绝不拼出一个坏镜像；
 * - 手动跟随 301/302/303/307/308，最多 [MAX_REDIRECTS] 跳，支持跨协议（http→https）、
 *   跨主机跳转，并能解析相对 `Location`；
 * - 拿到 2xx 后校验 `Content-Type`：一旦是 `text/html`（典型情况是源站把目录页当成
 *   文件返回），立即以 [HTML_CONTENT_ERROR] 失败该地址，从而自动回退到备用镜像；
 * - 主地址失败时按顺序回退到 [RomCatalogItem.mirrorUrl] 与
 *   [RomCatalogItem.extraMirrors]（阿里云 → USTC → 官方 → TUNA，空白项自动跳过）；
 * - 进度写入按 [progressIntervalMs] 节流，避免高频刷新拖垮 Compose；
 * - 完成后原子重命名进 `romRepository.imagesDir`，并调用
 *   [RomRepository.registerExistingImage] 自动登记，用户无需再手动导入；
 * - [cancel] 会删掉残片，[pause] 保留残片以便再次 [startDownload] 续传。
 *
 * 全程不依赖 Android API，可直接在 JVM 单元测试里断言。
 */
class RomDownloader(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val progressIntervalMs: Long = 250L,
    /** 运行时包（QEMU 二进制、UEFI 固件等）的落盘根目录。 */
    val runtimeDir: File = defaultRuntimeDir()
) {

    private val _downloads = MutableStateFlow<Map<String, RomDownloadState>>(emptyMap())

    /** 以 catalogId（或运行时包 id）为键的全部下载任务状态。 */
    val downloads: StateFlow<Map<String, RomDownloadState>> = _downloads.asStateFlow()

    private val lock = Any()
    private val jobs = HashMap<String, Job>()
    private val tokens = HashMap<String, Long>()
    private var tokenSeed = 0L

    /** 运行时包下载目录：`<runtimeDir>/downloads`。 */
    val runtimeDownloadsDir: File
        get() = File(runtimeDir, DOWNLOAD_DIR_NAME)

    companion object {
        const val DOWNLOAD_DIR_NAME = "downloads"
        const val PART_SUFFIX = ".part"

        /** 最多跟随几跳重定向。 */
        const val MAX_REDIRECTS = 6

        /** 服务器把文件页当下载页返回时的统一错误文案。 */
        const val HTML_CONTENT_ERROR = "链接返回了 HTML 页面而非二进制镜像"

        private const val BUFFER_SIZE = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 30_000

        /**
         * 伪装成 curl 的 UA。
         *
         * SourceForge 的 `/download` 入口对浏览器 UA 返回「正在准备下载…」的 HTML 倒计时
         * 页面，只有命令行 UA 才会立刻回 302 直链；USTC / 阿里云 / 各高校镜像站对陌生的
         * 自定义 UA 也常见直接 403。用标准 curl UA 两边都能拿到二进制本体。
         */
        private const val USER_AGENT = "curl/8.7.1"

        private val UNITS = arrayOf("KB", "MB", "GB", "TB", "PB")

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        /** 运行时包的默认根目录（Android 上即应用临时/缓存目录）。 */
        fun defaultRuntimeDir(): File =
            File(System.getProperty("java.io.tmpdir") ?: ".", "novavm-runtime")

        /** 人类可读的体量文案，例如 `0 B` / `512 B` / `1.5 KB` / `2.0 GB`。 */
        fun formatBytes(bytes: Long): String {
            if (bytes < 0L) return "未知"
            if (bytes < 1024L) return "$bytes B"
            var value = bytes.toDouble() / 1024.0
            var index = 0
            while (value >= 1024.0 && index < UNITS.lastIndex) {
                value /= 1024.0
                index++
            }
            val text = if (value >= 100.0) {
                String.format(Locale.ROOT, "%.0f", value)
            } else {
                String.format(Locale.ROOT, "%.1f", value)
            }
            return "$text ${UNITS[index]}"
        }

        /** 速度文案，例如 `0 B/s` / `1.0 KB/s` / `3.0 MB/s`。 */
        fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec < 0L) return "未知"
            if (bytesPerSec == 0L) return "0 B/s"
            return formatBytes(bytesPerSec) + "/s"
        }

        /**
         * 该状态码是否属于需要手动跟随的重定向。
         *
         * 303 在语义上要求改成 GET，本项目下载本身只用 GET，因此与其余码等价处理。
         */
        fun isRedirectStatus(code: Int): Boolean = code in REDIRECT_CODES

        /**
         * `Content-Type` 是否是 HTML 页面（下载地址填成目录页、被登录/跳转页拦截时命中）。
         * 大小写不敏感，忽略 `; charset=...` 之类的参数。
         */
        fun isHtmlContentType(contentType: String?): Boolean {
            val value = contentType?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (value.isEmpty()) return false
            return value.contains("text/html") || value.contains("application/xhtml")
        }

        /**
         * 把 `Location` 头解析成绝对地址：
         * - `http(s)://...` 直接采用（跨协议 / 跨主机）；
         * - `//host/path` 继承 [baseUrl] 的协议；
         * - 其余按相对路径解析。
         */
        fun resolveRedirect(baseUrl: String, location: String): String {
            val target = location.trim()
            if (target.isEmpty()) return baseUrl
            val lower = target.lowercase(Locale.ROOT)
            if (lower.startsWith("http://") || lower.startsWith("https://")) return target
            return try {
                URI(baseUrl).resolve(target).toString()
            } catch (error: Exception) {
                baseUrl
            }
        }
    }

    // ---------------------------------------------------------------- 查询

    /** 取某个镜像的下载状态。 */
    fun stateOf(catalogId: String): RomDownloadState? = _downloads.value[catalogId]

    // ---------------------------------------------------------------- 控制

    /**
     * 开始（或继续）下载目录条目 [item]。
     *
     * 已经开始下载的任务会被忽略；已暂停/失败/取消的任务会从残片续传。
     * 完成后自动登记进传进来的 [romRepository]。
     */
    fun startDownload(item: RomCatalogItem, romRepository: RomRepository) {
        if (stateOf(item.id)?.status == DownloadStatus.DOWNLOADING) return

        val fileName = resolveFileName(item)
        val partFile = File(downloadsDir(romRepository), "${item.id}$PART_SUFFIX")
        val token = beginTask(item.id, fileName, partFile)

        val job = scope.launch {
            runTransfer(
                catalogId = item.id,
                fileName = fileName,
                partFile = partFile,
                candidates = candidateUrls(item.downloadUrl, item.mirrorUrl, item.extraMirrors),
                token = token,
                commit = { part ->
                    val target = commitFile(part, romRepository, fileName)
                    var warning: String? = null
                    runCatching {
                        romRepository.registerExistingImage(
                            file = target,
                            displayName = "${item.name} ${item.version}",
                            architecture = item.architecture
                        )
                    }.onFailure { error ->
                        warning = "镜像已下载，但登记到镜像库失败：" +
                            (error.message ?: error.javaClass.simpleName)
                    }
                    CommitOutcome(file = target, warning = warning)
                }
            )
        }
        synchronized(lock) { jobs[item.id] = job }
    }

    /**
     * 下载运行时包（QEMU 可执行文件、UEFI 固件等）到 [runtimeDownloadsDir]。
     *
     * 与目录镜像共用同一份 [downloads] 状态流、`.part` 续传、重定向跟随与 HTML 拦截，
     * 因此界面可以复用同一套进度组件。[onCompletedFile] 在文件落盘后回调。
     */
    fun startRuntimeDownload(
        itemId: String,
        fileName: String,
        url: String,
        mirrorUrl: String = "",
        onCompletedFile: (File) -> Unit = {}
    ) {
        startRuntimeTransfer(
            itemId = itemId,
            fileName = fileName,
            url = url,
            mirrorUrl = mirrorUrl,
            targetDir = runtimeDownloadsDir,
            onCompletedFile = onCompletedFile
        )
    }

    /**
     * 下载一条运行时目录项（[RuntimePackageItem]）。
     *
     * 与目录镜像共用同一份 [downloads] 状态流与同一条传输管线：`.part` 续传、
     * 手动跟随 301/302/303/307/308（最多 [MAX_REDIRECTS] 跳）、HTML 页面拦截，
     * 并且主链接命中 [HTML_CONTENT_ERROR] 时自动回退到 [RuntimePackageItem.mirrorUrl]。
     * 落盘位置 `<runtimeDir>/downloads/<targetFileName>`，[onCompletedFile] 在文件就位后回调。
     *
     * @param item 运行时目录项（QEMU 二进制、UEFI 固件或整包）。
     * @param runtimeDir 运行时组件的下载根目录，内部再建 `downloads/` 子目录。
     * @param onCompletedFile 下载完成回调，入参是最终文件。
     */
    fun startRuntimeDownload(
        item: RuntimePackageItem,
        runtimeDir: File,
        onCompletedFile: (File) -> Unit
    ) {
        startRuntimeTransfer(
            itemId = item.id,
            fileName = item.targetFileName,
            url = item.downloadUrl,
            mirrorUrl = item.mirrorUrl,
            targetDir = File(runtimeDir, DOWNLOAD_DIR_NAME),
            onCompletedFile = onCompletedFile
        )
    }

    /** [startRuntimeDownload] 的公共实现：把 [targetDir] 换成实际落盘目录。 */
    private fun startRuntimeTransfer(
        itemId: String,
        fileName: String,
        url: String,
        mirrorUrl: String,
        targetDir: File,
        onCompletedFile: (File) -> Unit
    ) {
        require(itemId.isNotBlank()) { "itemId must not be blank" }
        if (stateOf(itemId)?.status == DownloadStatus.DOWNLOADING) return

        val declared = sanitizeFileName(fileName)
        val targetName = if (declared.isBlank()) itemId else declared
        val dir = targetDir
        val partFile = File(dir, "$itemId$PART_SUFFIX")
        val token = beginTask(itemId, targetName, partFile)

        val job = scope.launch {
            runTransfer(
                catalogId = itemId,
                fileName = targetName,
                partFile = partFile,
                candidates = candidateUrls(url, mirrorUrl),
                token = token,
                commit = { part ->
                    ensureDir(dir)
                    val target = uniqueTarget(dir, targetName)
                    moveInto(part, target)
                    // 关键：这里绝不能用 runCatching 把异常吞掉。安装阶段的
                    // RuntimeSetupManager.importBinary / importRuntimeArchive 一旦失败，
                    // 必须让异常冒泡到 runTransfer 的兜底分支，状态才会真的变成
                    // DownloadStatus.FAILED 并带上真实原因；否则界面显示「已完成」，
                    // 用户拿到的却是一个起不来的运行时。
                    try {
                        onCompletedFile(target)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        throw IOException(
                            "文件已下载，但安装失败：" +
                                (error.message ?: error.javaClass.simpleName),
                            error
                        )
                    }
                    CommitOutcome(file = target, warning = null)
                }
            )
        }
        synchronized(lock) { jobs[itemId] = job }
    }

    /** 暂停下载：保留残片，下次 [startDownload] 续传。 */
    fun pause(catalogId: String) {
        val current = stateOf(catalogId) ?: return
        if (current.status != DownloadStatus.DOWNLOADING) return
        publish(current.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
        cancelJob(catalogId)
    }

    /** 取消下载并丢弃残片。 */
    fun cancel(catalogId: String) {
        val current = stateOf(catalogId) ?: return
        if (current.isFinished) return
        publish(current.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L))
        cancelJob(catalogId)
    }

    /** 取消全部进行中的任务。 */
    fun cancelAll() {
        val ids = synchronized(lock) { jobs.keys.toList() }
        ids.forEach(::cancel)
    }

    /** 从状态表中移除一条记录（不影响已落盘的镜像文件）。 */
    fun forget(catalogId: String) {
        _downloads.update { it - catalogId }
    }

    // ---------------------------------------------------------------- 内部

    private fun publish(state: RomDownloadState) {
        _downloads.update { it + (state.catalogId to state) }
    }

    /** 只有当前 token 还匹配时才写入，避免旧任务覆盖新任务的状态。 */
    private fun publishIfCurrent(catalogId: String, token: Long, state: RomDownloadState) {
        if (!isCurrent(catalogId, token)) return
        publish(state)
    }

    private fun isCurrent(catalogId: String, token: Long): Boolean =
        synchronized(lock) { tokens[catalogId] == token }

    private fun cancelJob(catalogId: String) {
        synchronized(lock) { jobs.remove(catalogId) }?.cancel()
    }

    /** 重置任务槽并广播初始状态，返回本次任务的 token。 */
    private fun beginTask(catalogId: String, fileName: String, partFile: File): Long {
        val alreadyOnDisk = if (partFile.isFile) partFile.length() else 0L
        val knownTotal = stateOf(catalogId)?.totalBytes?.takeIf { it > 0L } ?: -1L

        val token = synchronized(lock) {
            jobs.remove(catalogId)?.cancel()
            val next = ++tokenSeed
            tokens[catalogId] = next
            next
        }

        publish(
            RomDownloadState(
                catalogId = catalogId,
                fileName = fileName,
                downloadedBytes = alreadyOnDisk,
                totalBytes = knownTotal,
                speedBytesPerSec = 0L,
                status = DownloadStatus.DOWNLOADING
            )
        )
        return token
    }

    /** 主地址 + 备用镜像 + 额外镜像（去重、去空白项，保持目录里声明的顺序）。 */
    private fun candidateUrls(
        primary: String,
        mirror: String,
        extraMirrors: List<String> = emptyList()
    ): List<String> = (listOf(primary, mirror) + extraMirrors)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    /** 一次尝试结束后的提交结果。 */
    private data class CommitOutcome(val file: File, val warning: String?)

    /** 单次下载尝试的可变计数，失败时用于回报残片进度。 */
    private class TransferCounters {
        var downloaded = 0L
        var totalBytes = -1L

        /** 本次尝试实际写入磁盘的字节数，用于判断残片是否可信。 */
        var written = 0L
    }

    /**
     * 依次尝试 [candidates]，首个成功的地址完成后交给 [commit] 落盘。
     *
     * 每个地址失败（HTTP 错误、HTML 页面、连接中断）都会留下计数里的进度，然后回退
     * 到下一个地址；全部失败时才把最后一条错误上报给用户。
     */
    private suspend fun runTransfer(
        catalogId: String,
        fileName: String,
        partFile: File,
        candidates: List<String>,
        token: Long,
        commit: (File) -> CommitOutcome
    ) = withContext(Dispatchers.IO) {
        val counters = TransferCounters()
        try {
            ensureDir(partFile.parentFile)

            var lastError: Exception? = null
            var succeeded = false
            for (url in candidates) {
                counters.written = 0L
                counters.downloaded = if (partFile.isFile) partFile.length() else 0L
                counters.totalBytes = stateOf(catalogId)?.totalBytes?.takeIf { it > 0L } ?: -1L
                try {
                    transferFrom(url, catalogId, fileName, partFile, token, counters)
                    succeeded = true
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // 本次尝试写进了不可信的字节（HTML 页面、半个文件），残片必须丢掉，
                    // 否则下一个地址续传时会拼出一个坏镜像。
                    if (counters.written > 0L) {
                        partFile.delete()
                        counters.downloaded = 0L
                    }
                    lastError = error
                }
            }
            if (!succeeded) {
                throw lastError
                    ?: IOException("没有可用的下载地址（共尝试 ${candidates.size} 个）")
            }

            val outcome = commit(partFile)
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = outcome.file.name,
                    downloadedBytes = counters.downloaded,
                    totalBytes = maxOf(counters.totalBytes, counters.downloaded),
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.COMPLETED,
                    errorMessage = outcome.warning,
                    savedPath = outcome.file.absolutePath
                )
            )
        } catch (cancelled: CancellationException) {
            val existing = stateOf(catalogId)
            val finalStatus = when (existing?.status) {
                DownloadStatus.PAUSED -> DownloadStatus.PAUSED
                else -> DownloadStatus.CANCELLED
            }
            val bytesKept = bytesOnDisk(partFile, counters.downloaded)
            if (finalStatus == DownloadStatus.CANCELLED) partFile.delete()
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = fileName,
                    downloadedBytes = bytesKept,
                    totalBytes = counters.totalBytes,
                    speedBytesPerSec = 0L,
                    status = finalStatus,
                    errorMessage = null,
                    savedPath = null
                )
            )
            throw cancelled
        } catch (error: Exception) {
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = fileName,
                    downloadedBytes = bytesOnDisk(partFile, counters.downloaded),
                    totalBytes = counters.totalBytes,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.FAILED,
                    errorMessage = error.message?.takeIf { it.isNotBlank() }
                        ?: "下载失败：${error.javaClass.simpleName}",
                    savedPath = null
                )
            )
        } finally {
            synchronized(lock) {
                // 只清理自己的任务槽，避免把后来重启的任务引用抹掉。
                if (tokens[catalogId] == token) jobs.remove(catalogId)
            }
        }
    }

    /** 从 [url] 把字节写进 [partFile]，带续传、重定向与 HTML 校验。 */
    private suspend fun transferFrom(
        url: String,
        catalogId: String,
        fileName: String,
        partFile: File,
        token: Long,
        counters: TransferCounters
    ) {
        val (connection, offset) = openForDownload(url, partFile)
        try {
            val contentLength = connection.contentLengthLong
            counters.totalBytes = if (contentLength > 0L) contentLength + offset else -1L
            counters.downloaded = offset
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = fileName,
                    downloadedBytes = counters.downloaded,
                    totalBytes = counters.totalBytes,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.DOWNLOADING
                )
            )

            var lastSampleBytes = counters.downloaded
            var lastSampleAt = clock()
            var lastPublishAt = lastSampleAt
            val buffer = ByteArray(BUFFER_SIZE)

            connection.inputStream.use { input ->
                FileOutputStream(partFile, offset > 0L).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        counters.downloaded += read
                        counters.written += read

                        val now = clock()
                        if (now - lastPublishAt >= progressIntervalMs) {
                            val elapsed = (now - lastSampleAt).coerceAtLeast(1L)
                            val speed = (counters.downloaded - lastSampleBytes) * 1000L / elapsed
                            lastSampleBytes = counters.downloaded
                            lastSampleAt = now
                            lastPublishAt = now
                            publishIfCurrent(
                                catalogId,
                                token,
                                RomDownloadState(
                                    catalogId = catalogId,
                                    fileName = fileName,
                                    downloadedBytes = counters.downloaded,
                                    totalBytes = counters.totalBytes,
                                    speedBytesPerSec = speed,
                                    status = DownloadStatus.DOWNLOADING
                                )
                            )
                        }
                    }
                }
            }

            if (counters.totalBytes > 0L && counters.downloaded < counters.totalBytes) {
                throw IOException(
                    formatError(
                        "连接提前中断：${formatBytes(counters.downloaded)} / " +
                            formatBytes(counters.totalBytes),
                        url
                    )
                )
            }
            if (counters.downloaded <= 0L) {
                throw IOException(formatError("服务器返回空内容，无法作为镜像", url))
            }
        } finally {
            connection.disconnect()
        }
    }

    /** 从 URL 里取主机名；解析不出来就退回原始字符串，错误文案总要有个定位锚点。 */
    private fun hostOf(url: String): String =
        try {
            URI(url).host?.takeIf { it.isNotBlank() } ?: url
        } catch (error: Exception) {
            url
        }

    /**
     * 统一的错误文案：`HTTP 状态码 · 主机名 · 中文原因`，缺哪段省哪段。
     *
     * 用户看到的是一句话，能直接判断是「域名不通」「镜像 403」「返回了 HTML 页面」
     * 还是「传到一半断了」，也方便截图反馈。
     */
    private fun formatError(reason: String, url: String, statusCode: Int? = null): String =
        listOfNotNull(
            statusCode?.let { "HTTP $it" },
            hostOf(url).takeIf { it.isNotBlank() },
            reason.takeIf { it.isNotBlank() }
        ).joinToString(" · ")

    /**
     * 打开 [url] 并推进到最终的 2xx 响应：手动跟随重定向、校验状态码与 `Content-Type`。
     * 服务器无视 `Range` 时丢弃残片从头下载，返回「连接 + 实际起始偏移」。
     */
    private fun openForDownload(url: String, partFile: File): Pair<HttpURLConnection, Long> {
        var offset = if (partFile.isFile) partFile.length() else 0L
        var connection = openConnectionFollowingRedirects(url, offset)
        var code = connection.responseCode
        if (offset > 0L && code != HttpURLConnection.HTTP_PARTIAL) {
            // 服务器无视 Range，残片作废，从头再来。
            connection.disconnect()
            partFile.delete()
            offset = 0L
            connection = openConnectionFollowingRedirects(url, 0L)
            code = connection.responseCode
        }
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException(formatError("服务器拒绝了该请求", url, code))
        }
        if (isHtmlContentType(connection.contentType)) {
            connection.disconnect()
            throw IOException(formatError(HTML_CONTENT_ERROR, url))
        }
        return connection to offset
    }

    /**
     * 打开连接并手动跟随最多 [MAX_REDIRECTS] 跳重定向。
     *
     * 手动处理（`instanceFollowRedirects = false`）才能覆盖跨协议（http→https）与
     * 跨主机跳转，同时保留 `Range` 头。
     */
    private fun openConnectionFollowingRedirects(
        urlString: String,
        resumeFrom: Long
    ): HttpURLConnection {
        var current = urlString
        var hops = 0
        while (true) {
            val connection = openConnection(current, resumeFrom)
            val code = try {
                connection.responseCode
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }
            if (!isRedirectStatus(code)) return connection

            val location = try {
                connection.getHeaderField("Location")
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }
            connection.disconnect()
            if (location.isNullOrBlank()) {
                throw IOException(formatError("服务器没有给出跳转地址（Location）", current, code))
            }
            if (hops >= MAX_REDIRECTS) {
                throw IOException(formatError("重定向超过 $MAX_REDIRECTS 次，已放弃该地址", current))
            }
            current = resolveRedirect(current, location)
            hops++
        }
    }

    private fun openConnection(urlString: String, resumeFrom: Long): HttpURLConnection {
        val connection = URL(urlString).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        // 重定向统一由 openConnectionFollowingRedirects 手动处理。
        connection.instanceFollowRedirects = false
        connection.requestMethod = "GET"
        // 伪装成 curl + 接受任意内容类型：SourceForge 会直接回 302 直链（而不是倒计时
        // HTML 页），国内镜像也不会因为 UA 陌生或缺少 Accept 直接 403。每个请求（包括
        // 每一跳重定向后的新连接）都从这里发出，所以请求头只需在这里统一设置一次。
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", "*/*")
        if (resumeFrom > 0L) {
            connection.setRequestProperty("Range", "bytes=$resumeFrom-")
        }
        return connection
    }

    /** 下载目录：`<romRepository.rootDir>/downloads`。 */
    private fun downloadsDir(romRepository: RomRepository): File =
        File(romRepository.rootDir, DOWNLOAD_DIR_NAME)

    /**
     * 落到 `roms/images/` 下的最终文件名：优先用条目声明的 [RomCatalogItem.fileName]，
     * 其次取 URL 末段，最后兜底 `名称-版本.img`，再清洗成安全字符。
     */
    private fun resolveFileName(item: RomCatalogItem): String {
        val fromUrl = item.downloadUrl
            .substringAfterLast('/')
            .substringBefore('?')
            .substringBefore('#')
        // 目录声明了 fileName 就用它；空白时才从 URL 末段推断。
        val candidate = item.fileName
            .ifBlank { fromUrl }
            .takeIf { it.contains('.') && !it.startsWith("index") }
            ?: "${item.name}-${item.version}.img"
        val cleaned = sanitizeFileName(candidate)
        return if (cleaned.isBlank()) "${item.id}.img" else cleaned
    }

    /** 只保留文件名里安全的字符，顺带消掉路径穿越的可能。 */
    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        return base
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_', '.')
            .take(120)
    }

    private fun commitFile(partFile: File, romRepository: RomRepository, fileName: String): File {
        val imagesDir = romRepository.imagesDir
        ensureDir(imagesDir)
        val target = uniqueTarget(imagesDir, fileName)
        moveInto(partFile, target)
        return target
    }

    private fun moveInto(partFile: File, target: File) {
        if (partFile.renameTo(target)) return
        partFile.copyTo(target, overwrite = true)
        partFile.delete()
    }

    private fun uniqueTarget(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem-$counter$ext")
            counter++
        }
        return candidate
    }

    private fun bytesOnDisk(partFile: File, downloaded: Long): Long =
        if (partFile.isFile) maxOf(downloaded, partFile.length()) else downloaded

    private fun ensureDir(dir: File?) {
        if (dir == null || dir.isDirectory) return
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IOException("无法创建目录：${dir.absolutePath}")
        }
    }
}
