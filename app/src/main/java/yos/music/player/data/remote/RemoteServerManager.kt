package yos.music.player.data.remote

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.reflect.TypeToken
import jcifs.smb.SmbException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import java.io.InputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import yos.music.player.SharedGson
import yos.music.player.data.libraries.MusicLibrary

enum class ServerType { WEBDAV, SMB, ALIST }

fun ServerType.displayLabel(): String = when (this) {
    ServerType.WEBDAV -> "WebDAV"
    ServerType.SMB -> "SMB"
    ServerType.ALIST -> "AList / OpenList"
}
enum class RemoteConnectionState { UNKNOWN, CHECKING, CONNECTED, DISCONNECTED }

data class ServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val type: ServerType,
    val label: String,
    val host: String,
    val port: Int = 8080,
    val shareName: String? = null,
    val basePath: String = "/",
    val username: String? = null,
    val authRequired: Boolean = true,
    val skipSslVerify: Boolean = false,
    val mountFolders: List<String> = emptyList(),
    val domain: String? = null
)

data class RemoteFile(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedDate: Long
)

internal fun ServerConfig.assignedId(): ServerConfig =
    if (id.isEmpty()) copy(id = UUID.randomUUID().toString()) else this

internal class ServerRemovalIncomplete(cause: Exception) :
    IOException("媒体库已卸载，但服务器删除失败。请重试或重新挂载目录。", cause)

// Callers publish the returned list only after all stores have accepted the change.
internal fun commitServerConfig(
    previous: List<ServerConfig>,
    server: ServerConfig,
    remove: Boolean,
    persist: (List<ServerConfig>) -> Boolean,
    unmount: (String) -> Boolean,
    saveCredential: () -> Boolean
): List<ServerConfig> {
    val remaining = previous.filterNot { it.id == server.id }
    val next = if (remove) remaining else remaining + server
    if (!persist(next)) throw IOException("服务器配置保存失败")
    var unmounted = false
    try {
        if (remove) {
            if (!unmount(server.id)) throw IOException("媒体库保存失败")
            unmounted = true
        }
        if (!saveCredential()) throw IOException("服务器凭据保存失败")
    } catch (failure: Exception) {
        val restored = persist(previous)
        if (unmounted) throw ServerRemovalIncomplete(failure)
        if (!restored) throw IOException("服务器配置恢复失败", failure)
        throw failure
    }
    return next
}

object RemoteServerManager {
    private const val CRED_PREFS_NAME = "remote_servers_creds"

    private val gson get() = SharedGson
    private val credLock = Any()

    internal val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val configLock = Any()
    @Volatile private var configsLoaded = false
    @Volatile private var configCache: List<ServerConfig> = emptyList()
    @Volatile private var credPrefs: android.content.SharedPreferences? = null

    private val webDavTransport by lazy { WebDavTransport(baseClient = sharedHttpClient) }
    private val smbTransport = SmbTransport()
    private val alistTransport by lazy { AlistTransport(baseClient = sharedHttpClient) }
    private val transports get() = listOf<RemoteTransport>(webDavTransport, smbTransport, alistTransport)

    private val _connectionStates = MutableStateFlow<Map<String, RemoteConnectionState>>(emptyMap())
    val connectionStates: StateFlow<Map<String, RemoteConnectionState>> = _connectionStates
    private val serverErrors = java.util.concurrent.ConcurrentHashMap<String, String>()

    var lastParseError: String = ""
        private set

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "opus", "ape", "aiff", "alac", "dsf", "dff"
    )

    @Volatile var appContext: Context? = null
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        if (credPrefs == null) {
            val appCtx = context.applicationContext
            Thread {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                ensureCredPrefs(appCtx)
            }.start()
        }
    }

    private fun ensureCredPrefs(context: Context? = appContext): android.content.SharedPreferences? {
        credPrefs?.let { return it }
        val appCtx = context ?: return null
        synchronized(credLock) {
            credPrefs?.let { return it }
            credPrefs = try {
                val masterKey = MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appCtx, CRED_PREFS_NAME, masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (_: Exception) {
                appCtx.getSharedPreferences(CRED_PREFS_NAME, Context.MODE_PRIVATE)
            }
            return credPrefs
        }
    }

    // --- Config persistence ---

    private enum class Change { ADD, UPDATE, REMOVE }

    private fun commit(config: ServerConfig, password: String?, change: Change) {
        val remove = change == Change.REMOVE
        synchronized(configLock) {
            if (!configsLoaded) {
                val saved = MusicLibrary.loadRemoteServers()
                if (!saved.isNullOrBlank()) {
                    loadConfigs(saved)
                    if (!configsLoaded) throw IOException("服务器配置读取失败")
                }
            }
            val exists = configCache.any { it.id == config.id }
            if (change == Change.ADD && exists || change != Change.ADD && !exists) {
                throw IOException("服务器列表已变更，请重新打开设置")
            }
            // Check credential access before an unmount can evict any cached data.
            val key = "pwd_${config.id}"
            val prefs = if (remove || password != null || !config.authRequired) {
                ensureCredPrefs() ?: throw IOException("服务器凭据读取失败")
            } else null
            val old = prefs?.getString(key, null)
            val next = if (remove) null else password?.ifBlank { null }
            configCache = commitServerConfig(
                configCache, config, remove,
                persist = { MusicLibrary.saveRemoteServers(gson.toJson(it)) },
                unmount = { MusicLibrary.unmountRemoteServer(it) >= 0 }
            ) {
                if (prefs == null || old == next) return@commitServerConfig true
                // commit() may change the process-local value even when disk I/O fails.
                fun write(value: String?) = prefs.edit().apply {
                    if (value == null) this.remove(key) else putString(key, value)
                }.commit()
                if (runCatching { write(next) }.getOrDefault(false)) true else {
                    write(old)
                    false
                }
            }
            configsLoaded = true
        }
    }

    fun addServer(config: ServerConfig, password: String?): ServerConfig {
        val finalConfig = config.assignedId()
        commit(finalConfig, password, Change.ADD)
        updateConnectionState(finalConfig.id, RemoteConnectionState.UNKNOWN)
        serverErrors.remove(finalConfig.id)
        return finalConfig
    }

    fun updateServer(config: ServerConfig, password: String?) {
        commit(config, password, Change.UPDATE)
        disconnect(config.id)
        updateConnectionState(config.id, RemoteConnectionState.UNKNOWN)
        serverErrors.remove(config.id)
    }

    fun removeServer(serverId: String) {
        val current = getServer(serverId) ?: return
        commit(current, null, Change.REMOVE)
        disconnect(serverId)
        _connectionStates.update { it - serverId }
        serverErrors.remove(serverId)
    }

    fun getServer(serverId: String) = configCache.find { it.id == serverId }
    fun getAllServers() = configCache
    fun getPassword(serverId: String) = ensureCredPrefs()?.getString("pwd_$serverId", null)

    /** Boot, playback and scanning may all try to restore the same saved snapshot.
     * Once a configuration has been installed, a stale disk read must never overwrite edits. */
    fun loadConfigs(json: String?) {
        if (configsLoaded || json.isNullOrBlank()) return
        val parsed = runCatching {
            gson.fromJson<List<ServerConfig>>(json, object : TypeToken<List<ServerConfig>>() {}.type)
        }.getOrNull() ?: return
        synchronized(configLock) {
            if (configsLoaded) return
            configCache = parsed
            configsLoaded = true
        }
        syncConnectionStates()
    }

    fun saveConfigs(): String = gson.toJson(configCache)

    // --- Connection ---

    private fun transportFor(config: ServerConfig): RemoteTransport = when (config.type) {
        ServerType.WEBDAV -> webDavTransport
        ServerType.SMB -> smbTransport
        ServerType.ALIST -> alistTransport
    }

    fun testConnection(config: ServerConfig, password: String?): String {
        if (config.host.isBlank()) {
            return when (config.type) {
                ServerType.SMB -> "请输入服务器地址"
                ServerType.WEBDAV -> "请输入 WebDAV 地址"
                ServerType.ALIST -> "请输入 AList / OpenList 地址"
            }
        }
        return runCatching {
            transportFor(config).testConnection(config, password)
        }.getOrElse { e ->
            connectionErrorMessage(config, e)
        }
    }

    fun connect(serverId: String, password: String? = null): Boolean {
        val cfg = getServer(serverId) ?: return false
        updateConnectionState(serverId, RemoteConnectionState.CHECKING)
        serverErrors.remove(serverId)
        lastParseError = ""
        return runCatching {
            transportFor(cfg).connect(cfg, password ?: getPassword(serverId))
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            true
        }.getOrElse { e ->
            markServerFailure(serverId, cfg, e)
            false
        }
    }

    fun disconnect(serverId: String) {
        transports.forEach { it.disconnect(serverId) }
        updateConnectionState(serverId, RemoteConnectionState.DISCONNECTED)
    }

    fun disconnectAll() = configCache.map { it.id }.forEach { disconnect(it) }

    fun isConnected(serverId: String) = getConnectionState(serverId) == RemoteConnectionState.CONNECTED

    fun getConnectionState(serverId: String): RemoteConnectionState {
        return _connectionStates.value[serverId] ?: RemoteConnectionState.UNKNOWN
    }

    fun getConnectionError(serverId: String): String? = serverErrors[serverId]

    fun refreshConnectionState(serverId: String): Boolean = connect(serverId)

    fun refreshAllConnectionStates() {
        configCache.forEach { config ->
            connect(config.id)
        }
    }

    fun getWebDavClient(serverId: String): okhttp3.OkHttpClient? = webDavTransport.clientFor(serverId)

    fun getOrCreateWebDavClient(serverId: String): okhttp3.OkHttpClient? {
        webDavTransport.clientFor(serverId)?.let { return it }
        val cfg = getServer(serverId)?.takeIf { it.type == ServerType.WEBDAV } ?: return null
        return webDavTransport.getOrCreateClient(cfg)
    }

    fun getOrCreateWebDavPlaybackClient(serverId: String): okhttp3.OkHttpClient? {
        val cfg = getServer(serverId)?.takeIf { it.type == ServerType.WEBDAV } ?: return null
        return webDavTransport.getOrCreatePlaybackClient(cfg)
    }

    fun getSmbContext(serverId: String): jcifs.CIFSContext? = smbTransport.contextFor(serverId)

    fun getOrCreateSmbContext(serverId: String): jcifs.CIFSContext? {
        smbTransport.contextFor(serverId)?.let { return it }
        val cfg = getServer(serverId)?.takeIf { it.type == ServerType.SMB } ?: return null
        return smbTransport.getOrCreateContext(cfg)
    }

    internal fun openAlistPlaybackResponse(
        serverId: String,
        remotePath: String,
        fileUri: String,
        range: String?
    ): okhttp3.Response {
        val cfg = getServer(serverId)?.takeIf { it.type == ServerType.ALIST }
            ?: throw IOException("AList / OpenList server not found: $serverId")
        return alistTransport.openPlaybackResponse(cfg, remotePath, fileUri, range)
    }

    /** 网络恢复或播放重连前调用：驱逐 WebDAV/AList 连接池的半开连接，并重置陈旧 SMB 会话 */
    fun onNetworkRestored() {
        webDavTransport.evictConnections()
        alistTransport.evictConnections()
        smbTransport.resetContexts()
    }

    // --- File listing ---

    fun listFolder(serverId: String, remotePath: String): List<RemoteFile> {
        val cfg = getServer(serverId) ?: return emptyList()
        return runCatching {
            listFolderOrThrow(serverId, remotePath)
        }.getOrElse { e ->
            markServerFailure(serverId, cfg, e)
            emptyList()
        }
    }

    fun listAudioFiles(serverId: String, remotePath: String): List<RemoteFile> {
        return listFolder(serverId, remotePath).filter { !it.isDirectory && isAudioFile(it.name) }
    }

    fun listFolderOrThrow(serverId: String, remotePath: String): List<RemoteFile> {
        val cfg = getServer(serverId) ?: return emptyList()
        return try {
            val result = transportFor(cfg).listFolder(cfg, remotePath)
            lastParseError = ""
            serverErrors.remove(serverId)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            result
        } catch (e: Exception) {
            markServerFailure(serverId, cfg, e)
            throw e
        }
    }

    fun listAudioFilesOrThrow(serverId: String, remotePath: String): List<RemoteFile> {
        return listFolderOrThrow(serverId, remotePath).filter { !it.isDirectory && isAudioFile(it.name) }
    }

    private fun isAudioFile(name: String) = name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

    // --- File reading ---

    fun readFileBytes(serverId: String, remotePath: String, offset: Long, length: Int): ByteArray {
        require(offset >= 0 && length > 0)
        val cfg = getServer(serverId) ?: return ByteArray(0)
        return try {
            val bytes = transportFor(cfg).readFileBytes(cfg, remotePath, offset, length)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            bytes
        } catch (e: Exception) {
            if (e !is WebDavFileAccessException && e !is RemoteFileNotFoundException) markServerFailure(serverId, cfg, e)
            throw e
        }
    }

    fun openFileStream(serverId: String, remotePath: String): InputStream {
        val cfg = getServer(serverId) ?: throw IllegalStateException("Server not found")
        return try {
            val stream = transportFor(cfg).openFileStream(cfg, remotePath)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            stream
        } catch (e: Exception) {
            if (e !is WebDavFileAccessException && e !is RemoteFileNotFoundException) markServerFailure(serverId, cfg, e)
            throw e
        }
    }

    fun getFileSize(serverId: String, remotePath: String): Long {
        val cfg = getServer(serverId) ?: return 0L
        return runCatching {
            val size = transportFor(cfg).getFileSize(cfg, remotePath)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            size
        }.getOrElse {
            if (it !is WebDavFileAccessException && it !is RemoteFileNotFoundException) markServerFailure(serverId, cfg, it)
            0L
        }
    }

    /** 轻量元数据校验：失败静默返回「未知」指纹，调用方据此不阻塞播放 */
    fun headMetadata(serverId: String, remotePath: String): RemoteFileIdentity {
        val cfg = getServer(serverId) ?: return RemoteFileIdentity()
        return runCatching {
            val identity = transportFor(cfg).headMetadata(cfg, remotePath)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            identity
        }.getOrElse { RemoteFileIdentity() }
    }

    /**
     * 元数据编辑回传：整体覆盖上传，失败抛异常（不能静默吞掉——调用方要据此决定是否更新本地缓存）。
     * 失败时特意不调用 markServerFailure：上传本身耗时长、更容易超时，若因此断开整个服务器的
     * 连接，会让用户在上传失败后看到无关的「未连接」提示，而其实只是这一次上传没成功，
     * 播放等其它操作此前一直是正常的。连接状态交给常规的播放/列表请求去维护即可。
     */
    fun uploadFile(serverId: String, remotePath: String, localFile: java.io.File): RemoteFileIdentity {
        val cfg = getServer(serverId) ?: throw IllegalStateException("Server not found: $serverId")
        return try {
            val identity = transportFor(cfg).uploadFile(cfg, remotePath, localFile)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
            identity
        } catch (e: Exception) {
            throw java.io.IOException(connectionErrorMessage(cfg, e), e)
        }
    }

    /** 独立流式下载完整文件到本地暂存文件（元信息编辑专用，不经过播放器 SimpleCache） */
    fun downloadFileTo(
        serverId: String,
        remotePath: String,
        destination: java.io.File,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) {
        val cfg = getServer(serverId) ?: throw IllegalStateException("Server not found: $serverId")
        try {
            transportFor(cfg).downloadFile(cfg, remotePath, destination, isCancelled, onProgress)
            updateConnectionState(serverId, RemoteConnectionState.CONNECTED)
        } catch (denied: WebDavFileAccessException) {
            throw denied
        } catch (missing: RemoteFileNotFoundException) {
            throw missing
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            throw java.io.IOException(connectionErrorMessage(cfg, e), e)
        }
    }

    // --- Error normalization ---

    private fun connectionErrorMessage(cfg: ServerConfig, e: Throwable): String {
        val msg = (e.message ?: e.javaClass.simpleName).ifBlank { e.javaClass.simpleName }
        if (cfg.type == ServerType.SMB && e is SmbException) {
            return when (e.ntStatus) {
                SmbException.NT_STATUS_LOGON_FAILURE -> "认证失败：用户名或密码错误"
                SmbException.NT_STATUS_ACCESS_DENIED, SmbException.NT_STATUS_NETWORK_ACCESS_DENIED ->
                    "访问被拒绝：该账号无权访问服务器的共享列表"
                SmbException.NT_STATUS_BAD_NETWORK_NAME -> "找不到共享或路径不存在"
                SmbException.NT_STATUS_CONNECTION_REFUSED -> "连接被拒绝：请检查端口（默认 445）与服务器在线状态"
                else -> "SMB 连接失败：$msg"
            }
        }
        return when (e) {
            is javax.net.ssl.SSLHandshakeException, is javax.net.ssl.SSLException -> {
                val schemeHint = if (cfg.host.trim().startsWith("https://", ignoreCase = true)) {
                    "（如果服务器是 http，请把地址改成 http://；若是自签名证书可勾选「跳过 SSL 证书验证」）"
                } else {
                    "（若使用 https 且为自签名证书可勾选「跳过 SSL 证书验证」）"
                }
                "${cfg.type.displayLabel()} SSL 握手失败：$msg $schemeHint"
            }
            is java.net.UnknownHostException -> "连接失败：无法解析主机（请检查地址是否正确）"
            is java.net.SocketTimeoutException -> "连接失败：超时（请检查网络、端口、服务器在线状态）"
            else -> "连接失败：$msg"
        }
    }

    private fun updateConnectionState(serverId: String, state: RemoteConnectionState) {
        _connectionStates.update { states -> states + (serverId to state) }
    }

    private fun syncConnectionStates() {
        val activeIds = configCache.map { it.id }.toSet()
        // 清掉已删除服务器在各传输层残留的连接（disconnect 幂等，两个传输都调）
        (_connectionStates.value.keys - activeIds).forEach { staleId ->
            transports.forEach { it.disconnect(staleId) }
        }
        // 兼容 API 23，避免调用 Java 8 Collection.removeIf
        serverErrors.keys.toList().forEach { key ->
            if (key !in activeIds) serverErrors.remove(key)
        }
        _connectionStates.update { old ->
            activeIds.associateWith { id -> old[id] ?: RemoteConnectionState.UNKNOWN }
        }
    }

    private fun markServerFailure(serverId: String, cfg: ServerConfig, e: Throwable) {
        val message = connectionErrorMessage(cfg, e)
        lastParseError = message
        serverErrors[serverId] = message
        transports.forEach { it.disconnect(serverId) }
        updateConnectionState(serverId, RemoteConnectionState.DISCONNECTED)
    }
}
