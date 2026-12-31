package yos.music.player.data.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.WEBDAV_USER_AGENT
import yos.music.player.data.remote.WebDavPropfindParser
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.X509TrustManager

internal const val DEFAULT_BACKUP_WEBDAV_PATH = "/flamingo_backup.json"
private const val DEFAULT_BACKUP_FILENAME = "flamingo_backup.json"

@Immutable
data class BackupWebDavConfig(
    val url: String = "",
    val username: String = "",
    val remotePath: String = DEFAULT_BACKUP_WEBDAV_PATH,
    val skipSslVerify: Boolean = false
) {
    val isConfigured: Boolean get() = url.isNotBlank()
    val displayHost: String get() = displayHostOf(url)
}

internal fun normalizeBackupWebDavUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim().trimEnd('/')
    val url = trimmed.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
        ?.toHttpUrlOrNull()
    require(
        url != null &&
            url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.query == null &&
            url.fragment == null
    ) {
        "请输入完整的 WebDAV 地址，例如 https://dav.jianguoyun.com/dav"
    }
    return url.toString().trimEnd('/')
}

internal fun normalizeBackupRemotePath(rawPath: String): String {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty()) return DEFAULT_BACKUP_WEBDAV_PATH
    require("://" !in trimmed && '\\' !in trimmed) {
        "备份路径只需填写相对路径，如 /flamingo_backup.json"
    }
    val rawParts = trimmed.split('/').filter { it.isNotEmpty() }
    require(rawParts.none { it.replace("%2e", ".", ignoreCase = true) in listOf(".", "..") }) {
        "备份路径中不能包含 . 或 .. 目录"
    }
    if (rawParts.isEmpty()) return DEFAULT_BACKUP_WEBDAV_PATH
    val parts = if (trimmed.endsWith('/')) rawParts + DEFAULT_BACKUP_FILENAME else rawParts
    return parts.joinToString(separator = "/", prefix = "/")
}

internal fun buildBackupWebDavTargetUrl(baseUrl: String, remotePath: String): String {
    val normalizedBase = normalizeBackupWebDavUrl(baseUrl)
    val normalizedPath = normalizeBackupRemotePath(remotePath)
    val builder = normalizedBase.toHttpUrl().newBuilder()
    for (segment in normalizedPath.split('/')) {
        if (segment.isEmpty()) continue
        val decoded = WebDavPropfindParser.percentDecode(segment)
        builder.addPathSegment(decoded)
    }
    return builder.build().toString()
}

internal fun parentDirectoriesOf(remotePath: String): List<String> {
    val parts = normalizeBackupRemotePath(remotePath).split('/').filter { it.isNotEmpty() }
    if (parts.size <= 1) return emptyList()
    val dirs = ArrayList<String>(parts.size - 1)
    var current = ""
    for (i in 0 until parts.lastIndex) {
        current = "$current/${parts[i]}"
        dirs.add(current)
    }
    return dirs
}

internal fun displayHostOf(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    val parsed = trimmed.toHttpUrlOrNull() ?: return trimmed
    val defaultPort = if (parsed.scheme.equals("https", ignoreCase = true)) 443 else 80
    return if (parsed.port != defaultPort) "${parsed.host}:${parsed.port}" else parsed.host
}

object BackupWebDavStore {
    private const val PREFS_NAME = "backup_webdav_creds"
    private const val KEY_PASSWORD = "backup_webdav_password"

    private val credLock = Any()
    @Volatile
    private var credPrefs: SharedPreferences? = null

    private fun ensureCredPrefs(context: Context): SharedPreferences {
        credPrefs?.let { return it }
        val appCtx = context.applicationContext
        synchronized(credLock) {
            credPrefs?.let { return it }
            return try {
                val masterKey = MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appCtx,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (_: Exception) {
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }.also { credPrefs = it }
        }
    }

    fun loadConfig(): BackupWebDavConfig = BackupWebDavConfig(
        url = SettingsLibrary.BackupWebDavUrl.trim().trimEnd('/'),
        username = SettingsLibrary.BackupWebDavUsername.trim(),
        remotePath = SettingsLibrary.BackupWebDavPath.trim().ifEmpty { DEFAULT_BACKUP_WEBDAV_PATH },
        skipSslVerify = SettingsLibrary.BackupWebDavSkipSsl
    )

    fun saveConfig(context: Context, config: BackupWebDavConfig, password: String?): BackupWebDavConfig {
        val normalized = BackupWebDavConfig(
            url = normalizeBackupWebDavUrl(config.url),
            username = config.username.trim(),
            remotePath = normalizeBackupRemotePath(config.remotePath),
            skipSslVerify = config.skipSslVerify
        )
        if (password != null) {
            val prefs = ensureCredPrefs(context)
            val saved = prefs.edit().apply {
                if (password.isBlank()) remove(KEY_PASSWORD) else putString(KEY_PASSWORD, password)
            }.commit()
            if (!saved) throw IOException("备份 WebDAV 凭据保存失败")
        }
        SettingsLibrary.BackupWebDavUrl = normalized.url
        SettingsLibrary.BackupWebDavUsername = normalized.username
        SettingsLibrary.BackupWebDavPath = normalized.remotePath
        SettingsLibrary.BackupWebDavSkipSsl = normalized.skipSslVerify
        return normalized
    }

    fun clearConfig(context: Context) {
        val prefs = ensureCredPrefs(context)
        prefs.edit().remove(KEY_PASSWORD).commit()
        SettingsLibrary.BackupWebDavUrl = ""
        SettingsLibrary.BackupWebDavUsername = ""
        SettingsLibrary.BackupWebDavPath = DEFAULT_BACKUP_WEBDAV_PATH
        SettingsLibrary.BackupWebDavSkipSsl = false
    }

    fun getPassword(context: Context): String =
        ensureCredPrefs(context).getString(KEY_PASSWORD, null).orEmpty()
}

internal object BackupWebDavClient {
    private val propfindBody = """
        <?xml version="1.0" encoding="utf-8"?>
        <D:propfind xmlns:D="DAV:"><D:prop><D:displayname/><D:resourcetype/></D:prop></D:propfind>
    """.trimIndent().toRequestBody("application/xml".toMediaType())

    private fun buildClient(config: BackupWebDavConfig, password: String, writeTimeoutMin: Long = 0L): OkHttpClient {
        val builder = RemoteServerManager.sharedHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(if (writeTimeoutMin > 0L) 60 else 30, TimeUnit.SECONDS)
            .apply {
                if (writeTimeoutMin > 0L) {
                    writeTimeout(writeTimeoutMin, TimeUnit.MINUTES)
                }
            }
            .addInterceptor { chain ->
                val reqBuilder = chain.request().newBuilder()
                    .header("User-Agent", WEBDAV_USER_AGENT)
                if (config.username.isNotBlank()) {
                    reqBuilder.header("Authorization", Credentials.basic(config.username, password))
                }
                chain.proceed(reqBuilder.build())
            }
        if (config.skipSslVerify) {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    fun testConnection(config: BackupWebDavConfig, password: String): String {
        val baseUrl = try {
            normalizeBackupWebDavUrl(config.url)
        } catch (e: IllegalArgumentException) {
            return e.message ?: "请输入完整的 WebDAV 地址"
        }
        return runCatching {
            val client = buildClient(config, password)
            client.newCall(
                Request.Builder()
                    .url(baseUrl)
                    .method("PROPFIND", propfindBody)
                    .header("Depth", "0")
                    .build()
            ).execute().use { resp ->
                when {
                    resp.isSuccessful -> "连接成功"
                    resp.code == 401 -> "认证失败：账号或密码错误（HTTP 401）"
                    resp.code == 403 -> "访问被拒绝：请检查权限（HTTP 403）"
                    resp.code == 404 -> "地址不存在（HTTP 404）"
                    else -> "连接失败：HTTP ${resp.code}"
                }
            }
        }.getOrElse { errorMessage(config, it) }
    }

    fun uploadBackupJson(config: BackupWebDavConfig, password: String, json: String) {
        val baseUrl = normalizeBackupWebDavUrl(config.url)
        val cleanPath = normalizeBackupRemotePath(config.remotePath)
        val client = buildClient(config, password, writeTimeoutMin = 2L)
        try {
            for (dir in parentDirectoriesOf(cleanPath)) {
                val dirUrl = buildBackupWebDavTargetUrl(baseUrl, dir).trimEnd('/') + "/"
                client.newCall(
                    Request.Builder()
                        .url(dirUrl)
                        .method("MKCOL", ByteArray(0).toRequestBody(null))
                        .build()
                ).execute().use { resp ->
                    when {
                        resp.code == 401 -> throw IOException("WebDAV 认证失败：账号或密码错误（HTTP 401）")
                        resp.code == 403 -> throw IOException("WebDAV 拒绝创建目录 $dir（HTTP 403）")
                        // 2xx created, 301/302 redirect, 405/409 already exists.
                        else -> Unit
                    }
                }
            }
            val targetUrl = buildBackupWebDavTargetUrl(baseUrl, cleanPath)
            val body = json.toByteArray(Charsets.UTF_8)
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            client.newCall(Request.Builder().url(targetUrl).put(body).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        401 -> "认证失败：账号或密码错误（HTTP 401）"
                        403 -> "访问被拒绝：无写入权限（HTTP 403）"
                        409 -> "父目录不存在或路径冲突（HTTP 409）"
                        507 -> "存储空间不足（HTTP 507）"
                        else -> "上传失败：HTTP ${resp.code}"
                    }
                    throw IOException("WebDAV $hint")
                }
            }
        } catch (io: IOException) {
            throw IOException(errorMessage(config, io), io)
        }
    }

    fun downloadBackupJson(config: BackupWebDavConfig, password: String): String {
        val baseUrl = normalizeBackupWebDavUrl(config.url)
        val cleanPath = normalizeBackupRemotePath(config.remotePath)
        val targetUrl = buildBackupWebDavTargetUrl(baseUrl, cleanPath)
        val client = buildClient(config, password)
        try {
            client.newCall(
                Request.Builder()
                    .url(targetUrl)
                    .header("Accept-Encoding", "identity")
                    .build()
            ).execute().use { resp ->
                val subtype = resp.body?.contentType()?.subtype
                when {
                    resp.code == 401 -> throw IOException("WebDAV 认证失败：账号或密码错误（HTTP 401）")
                    resp.code == 403 -> throw IOException("WebDAV 访问被拒绝：请检查读取权限（HTTP 403）")
                    resp.code == 404 || resp.code == 410 -> throw IOException("未找到备份文件（HTTP ${resp.code}）")
                    !resp.isSuccessful -> throw IOException("WebDAV 下载失败：HTTP ${resp.code}")
                    subtype == "html" || subtype == "xhtml+xml" ->
                        throw IOException("WebDAV 返回了网页而非备份文件，请检查地址与认证信息")
                }
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) throw IOException("备份文件内容为空")
                return text
            }
        } catch (io: IOException) {
            throw IOException(errorMessage(config, io), io)
        }
    }

    private fun errorMessage(config: BackupWebDavConfig, e: Throwable): String {
        val msg = (e.message ?: e.javaClass.simpleName).ifBlank { e.javaClass.simpleName }
        if (msg.startsWith("WebDAV ")) return msg
        return when (e) {
            is SSLHandshakeException, is SSLException -> {
                val hint = if (config.url.trim().startsWith("https://", ignoreCase = true)) {
                    "（若为自签名证书可勾选「跳过 SSL 证书验证」；若服务器是 http 请改为 http://）"
                } else {
                    "（若使用 https 且为自签名证书可勾选「跳过 SSL 证书验证」）"
                }
                "SSL 握手失败：$msg $hint"
            }
            is UnknownHostException -> "连接失败：无法解析主机（请检查地址是否正确）"
            is SocketTimeoutException -> "连接失败：超时（请检查网络与服务器状态）"
            else -> msg
        }
    }
}
