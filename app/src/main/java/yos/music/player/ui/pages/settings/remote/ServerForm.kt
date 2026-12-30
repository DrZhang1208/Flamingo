package yos.music.player.ui.pages.settings.remote

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import yos.music.player.data.remote.ServerConfig
import yos.music.player.data.remote.ServerType
import yos.music.player.data.remote.SmbAddress
import yos.music.player.data.remote.SmbTransport

/** Keep the password out of the form model and the persisted server JSON. */
internal data class ServerForm(
    val server: String = "",
    val path: String = "",
    val username: String = "",
    val label: String = "",
    val port: String = "",
    val domain: String = "",
    val skipSsl: Boolean = false
) {
    fun config(type: ServerType, initial: ServerConfig?): ServerConfig {
        val user = username.trim().ifEmpty { null }
        val base = (initial ?: ServerConfig(type = type, label = "", host = "")).copy(
            username = user, authRequired = user != null
        )
        if (type == ServerType.SMB) {
            require(server.isNotBlank()) { "请输入服务器地址" }
            val fallback = if (port.isBlank()) SmbTransport.DEFAULT_PORT else port.trim().toIntOrNull() ?: 0
            require(fallback in 1..65535) { "端口范围为 1–65535" }
            val address = SmbAddress.parse(server, fallback)
            require(port.isBlank() || fallback == address.port) { "服务器地址和端口栏中的端口不一致" }
            return base.copy(
                host = address.server, port = address.port, domain = domain.trim().ifEmpty { null },
                label = label.trim().ifEmpty { address.server }
            )
        }

        val url = server.trim().takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            ?.toHttpUrlOrNull()
        if (type == ServerType.ALIST) {
            require(url != null && url.username.isEmpty() && url.password.isEmpty() &&
                url.query == null && url.fragment == null) { "请输入完整的 AList / OpenList URL，例如 https://alist.example.com" }
            val folder = path.trim().trimEnd('/')
            require("://" !in folder && '\\' !in folder) { "地址只需填写目录，如 /音乐" }
            val parts = folder.split('/').filter { it.isNotEmpty() }
            require(parts.none { it.replace("%2e", ".", ignoreCase = true) in listOf(".", "..") }) {
                "地址中不能包含 . 或 .. 目录"
            }
            return base.copy(
                host = url.toString().trimEnd('/'),
                basePath = if (parts.isEmpty()) "" else parts.joinToString("/", prefix = "/"),
                skipSslVerify = skipSsl,
                label = label.trim().ifEmpty { url.host }
            )
        }
        require(url != null && url.username.isEmpty() && url.password.isEmpty() &&
            url.query == null && url.fragment == null) { "请输入完整的 WebDAV URL，例如 https://nas.example.com/dav" }
        val folder = path.trim().trimEnd('/')
        require("://" !in folder && '\\' !in folder) { "地址只需填写目录，如 /音乐" }
        val parts = folder.split('/').filter { it.isNotEmpty() }
        require(parts.none { it.replace("%2e", ".", ignoreCase = true) in listOf(".", "..") }) {
            "地址中不能包含 . 或 .. 目录"
        }
        // Store the complete endpoint as before. All transports and mounted song paths remain relative to it.
        val root = url.encodedPath.trimEnd('/')
        val endpoint = if (parts.isEmpty()) url else {
            val suffix = parts.joinToString("/", prefix = "/")
            url.newBuilder().encodedPath(root + suffix).build()
        }
        return base.copy(
            host = endpoint.toString().trimEnd('/'), skipSslVerify = skipSsl,
            label = label.trim().ifEmpty { url.host },
            // The saved path remembers the field boundary even for custom endpoints without /dav.
            basePath = if (parts.isEmpty()) "" else endpoint.encodedPath.removePrefix(root)
        )
    }

    companion object {
        private val davSegment = Regex("/(?:web)?dav(?=/|$)", RegexOption.IGNORE_CASE)

        fun from(config: ServerConfig?): ServerForm {
            if (config == null) return ServerForm()
            val form = ServerForm(
                server = config.host.trimEnd('/'), username = config.username.orEmpty(), label = config.label,
                domain = config.domain.orEmpty(), skipSsl = config.skipSslVerify
            )
            if (config.type == ServerType.SMB) {
                val smb = runCatching { SmbAddress.parse(config.host, config.port) }.getOrNull()
                val port = smb?.port ?: config.port
                return form.copy(server = smb?.server ?: config.host,
                    port = if (port == SmbTransport.DEFAULT_PORT) "" else port.toString())
            }
            if (config.type == ServerType.ALIST) {
                return form.copy(path = config.basePath.trimEnd('/').let { if (it == "/") "" else it })
            }
            // Older versions only stored a full URL. Only split a complete path segment, never a host named "dav".
            if (config.basePath == "") return form
            val url = config.host.toHttpUrlOrNull() ?: return form
            val suffix = config.basePath.orEmpty().takeIf { it.length > 1 && it.startsWith('/') && url.encodedPath.endsWith(it) }
                ?: davSegment.find(url.encodedPath)?.let { url.encodedPath.substring(it.range.last + 1) }
            if (suffix.isNullOrBlank() || suffix == "/") return form
            val root = url.toString().removeSuffix(suffix)
            // Keep encoded delimiters inside their original segment when editing readable Unicode paths.
            val displayPath = url.pathSegments.takeLast(suffix.count { it == '/' }).joinToString("/", prefix = "/") {
                it.replace("%", "%25").replace("/", "%2F").replace("\\", "%5C")
            }
            return form.copy(server = root.trimEnd('/'), path = displayPath.trimEnd('/'))
        }
    }
}
