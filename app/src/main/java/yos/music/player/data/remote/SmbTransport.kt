package yos.music.player.data.remote

import jcifs.CIFSContext
import jcifs.SmbTransportPool
import jcifs.context.CIFSContextWrapper
import jcifs.DialectVersion
import jcifs.ResolverType
import jcifs.config.BaseConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * SMB 传输实现（jcifs-ng，SMB 2.0.2 ~ 3.1.1）。
 * 路径约定与 WebDAV 一致：remotePath 是相对服务器根（共享）的无前导斜杠路径；
 * remotePath 为空表示服务器根，listFolder 会枚举共享列表。
 */
internal class SmbTransport : RemoteTransport {

    private val contexts = ConcurrentHashMap<String, CIFSContext>()

    /** 供 SmbDataSource 复用已建立的会话与连接池 */
    fun contextFor(serverId: String): CIFSContext? = contexts[serverId]

    /** 播放时按需获取会话：兼容 API 23，竞争失败时关闭多余会话防止泄漏 */
    fun getOrCreateContext(config: ServerConfig): CIFSContext {
        contexts[config.id]?.let { return it }
        val created = buildContext(config, null)
        val existing = contexts.putIfAbsent(config.id, created)
        if (existing != null) {
            runCatching { created.close() }
            return existing
        }
        return created
    }

    /** 网络切换/恢复时清理陈旧 SMB 会话，避免继续复用已断开的底层连接 */
    fun resetContexts() {
        val snapshot = contexts.keys.toList()
        snapshot.forEach { id ->
            contexts.remove(id)?.let { ctx -> runCatching { ctx.close() } }
        }
    }

    /**
     * 只用 DNS 解析（NetBIOS 广播解析在无 WINS 的家庭网络会阻塞数十秒）；
     * 下限 SMB202：现代 NAS 默认禁用 SMB1，主动协商 SMB1 反而容易被直接拒绝。
     * 必须走 BaseConfiguration(true)：无参构造不会 initDefaults，machineId 等
     * 字段留 null，SMB2 协商时 NPE。
     */
    private class FlamingoConfiguration : BaseConfiguration(true) {
        init {
            initProtocolVersions(DialectVersion.SMB202, DialectVersion.SMB311)
        }

        override fun getResolveOrder(): List<ResolverType> = listOf(ResolverType.RESOLVER_DNS)
        override fun getConnTimeout(): Int = CONN_TIMEOUT_MS
        override fun getSoTimeout(): Int = IO_TIMEOUT_MS
        override fun getResponseTimeout(): Int = IO_TIMEOUT_MS
    }

    private fun buildContext(config: ServerConfig, password: String?): CIFSContext {
        val address = SmbAddress.parse(config.host, config.port.takeIf { it in 1..65535 } ?: DEFAULT_PORT)
        val base = BaseContext(FlamingoConfiguration())
        val pwd = password ?: RemoteServerManager.getPassword(config.id)
        val authenticator = if ((config.username.isNullOrBlank()) && pwd.isNullOrBlank()) {
            NtlmPasswordAuthenticator()
        } else {
            NtlmPasswordAuthenticator(config.domain ?: "", config.username ?: "", pwd ?: "")
        }
        val context = base.withCredentials(authenticator)
        if (address.port == DEFAULT_PORT || address.folder.isNotEmpty()) return context

        // jcifs-ng 2.1.10 recreates the IPC$ URL without a port when enumerating shares.
        // Keep that RPC on this server's configured port without redirecting other hosts.
        val pool = context.transportPool
        val serverPool = object : SmbTransportPool by pool {
            override fun getSmbTransport(
                tc: CIFSContext, name: String, port: Int, exclusive: Boolean, forceSigning: Boolean
            ): jcifs.SmbTransport {
                val useServerPort = name.equals(address.host, true) && (port <= 0 || port == DEFAULT_PORT)
                return pool.getSmbTransport(tc, name, if (useServerPort) address.port else port, exclusive, forceSigning)
            }
        }
        return object : CIFSContextWrapper(context) {
            override fun getTransportPool() = serverPool
        }
    }

    /** 真实 jcifs URL：smb://host[:port]/path；445 端口省略 */
    fun buildUrl(config: ServerConfig, path: String): String = buildUrlFor(config, path)

    override fun connect(config: ServerConfig, password: String?) {
        val ctx = buildContext(config, password)
        try {
            // 按配置验证共享列表或指定的共享目录。
            SmbFile(buildUrl(config, ""), ctx).use { root ->
                root.listFiles()
            }
        } catch (t: Throwable) {
            runCatching { ctx.close() }
            throw t
        }
        contexts.put(config.id, ctx)?.let { old ->
            if (old !== ctx) runCatching { old.close() }
        }
    }

    override fun disconnect(serverId: String) {
        contexts.remove(serverId)?.let { runCatching { it.close() } }
    }

    override fun hasClient(serverId: String): Boolean = contexts.containsKey(serverId)

    override fun testConnection(config: ServerConfig, password: String?): String {
        val ctx = buildContext(config, password)
        return try {
            SmbFile(buildUrl(config, ""), ctx).use { root ->
                root.listFiles()
            }
            "连接成功，可访问服务器目录"
        } finally {
            runCatching { ctx.close() }
        }
    }

    override fun listFolder(config: ServerConfig, remotePath: String): List<RemoteFile> {
        val ctx = getOrCreateContext(config)
        // jcifs 目录 URL 必须带尾部斜杠，否则子项 URL 会与父路径直接拼接（music + a.wav = musica.wav）
        val rawUrl = buildUrl(config, remotePath.trimEnd('/'))
        val url = if (rawUrl.endsWith("/")) rawUrl else "$rawUrl/"
        SmbFile(url, ctx).use { dir ->
            if (!dir.isDirectory()) {
                throw java.io.IOException("SMB 路径不是目录: $remotePath")
            }
            val parent = remotePath.trim('/').trimEnd('/')
            return dir.listFiles().mapNotNull { entry ->
                val isDir = entry.isDirectory()
                val name = entry.name.trimEnd('/')
                // 过滤 IPC$ 等管理共享
                if (name.isEmpty() || name == "." || name.endsWith("$")) return@mapNotNull null
                val entryPath = if (parent.isEmpty()) name else "$parent/$name"
                RemoteFile(
                    name = name,
                    path = entryPath,
                    isDirectory = isDir,
                    size = if (isDir) 0L else entry.length(),
                    modifiedDate = entry.lastModified()
                )
            }
        }
    }

    override fun readFileBytes(config: ServerConfig, remotePath: String, offset: Long, length: Int): ByteArray {
        val ctx = getOrCreateContext(config)
        SmbFile(buildUrl(config, remotePath), ctx).use { file ->
            SmbRandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val buf = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = raf.read(buf, read, length - read)
                    if (n <= 0) break
                    read += n
                }
                return if (read == length) buf else buf.copyOf(read)
            }
        }
    }

    override fun openFileStream(config: ServerConfig, remotePath: String): InputStream {
        val ctx = getOrCreateContext(config)
        val file = SmbFile(buildUrl(config, remotePath), ctx)
        val stream = try {
            file.openInputStream()
        } catch (t: Throwable) {
            runCatching { file.close() }
            throw t
        }
        return object : java.io.FilterInputStream(stream) {
            override fun close() {
                try { super.close() } finally { runCatching { file.close() } }
            }
        }
    }

    override fun getFileSize(config: ServerConfig, remotePath: String): Long {
        val ctx = getOrCreateContext(config)
        return runCatching {
            SmbFile(buildUrl(config, remotePath), ctx).use { it.length() }
        }.getOrDefault(0L)
    }

    override fun headMetadata(config: ServerConfig, remotePath: String): RemoteFileIdentity {
        val ctx = getOrCreateContext(config)
        return runCatching {
            SmbFile(buildUrl(config, remotePath), ctx).use {
                // SMB 协议没有 ETag 概念，用 lastModified + size 组合比对
                RemoteFileIdentity(lastModified = it.lastModified(), size = it.length())
            }
        }.getOrDefault(RemoteFileIdentity())
    }

    override fun uploadFile(config: ServerConfig, remotePath: String, localFile: java.io.File): RemoteFileIdentity {
        val ctx = getOrCreateContext(config)
        SmbFile(buildUrl(config, remotePath), ctx).use { file ->
            file.openOutputStream().use { out ->
                localFile.inputStream().use { input -> input.copyTo(out) }
            }
            return RemoteFileIdentity(lastModified = file.lastModified(), size = file.length())
        }
    }

    override fun downloadFile(
        config: ServerConfig,
        remotePath: String,
        destination: java.io.File,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        val ctx = getOrCreateContext(config)
        try {
            SmbFile(buildUrl(config, remotePath), ctx).use { file ->
                val total = file.length()
                if (total <= 0L) throw java.io.IOException("SMB 文件不存在或为空: $remotePath")
                onProgress(0L, total)
                destination.parentFile?.mkdirs()
                destination.outputStream().use { out ->
                    file.openInputStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            if (isCancelled()) {
                                throw java.util.concurrent.CancellationException("下载已取消")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastReport >= 100L || downloaded >= total) {
                                lastReport = now
                                onProgress(downloaded, total)
                            }
                        }
                        if (downloaded < total) {
                            throw java.io.EOFException("SMB 下载流被提前截断 ($downloaded / $total)")
                        }
                        onProgress(downloaded, total)
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { destination.delete() }
            throw t
        }
    }

    companion object {
        const val DEFAULT_PORT = 445
        private const val CONN_TIMEOUT_MS = 8_000
        private const val IO_TIMEOUT_MS = 15_000

        /** 供 SmbDataSource 构建真实 jcifs URL：smb://host[:port]/path；445 端口省略。
         *  路径必须保持原始字符：jcifs 不做百分号解码，中文/空格按原样走 SMB 的 UTF-16 编码。 */
        fun buildUrlFor(config: ServerConfig, path: String): String {
            val port = config.port.takeIf { it in 1..65535 } ?: DEFAULT_PORT
            val address = SmbAddress.parse(config.host, port)
            return "smb://${address.authority}${address.folder}/${path.trimStart('/')}"
        }
    }
}
