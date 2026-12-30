package yos.music.player.data.remote

/**
 * 远程曲库 URI 约定收口：`webdav://<serverId>/<path>`、`smb://<serverId>/<path>`、`alist://<serverId>/<path>`。
 * serverId 是 ServerConfig.id（UUID），host 部分不参与寻址，由 DataSource 再查表取真实地址。
 */
object RemoteUri {

    const val WEBDAV_SCHEME = "webdav"
    const val SMB_SCHEME = "smb"
    const val ALIST_SCHEME = "alist"

    val SCHEMES = setOf(WEBDAV_SCHEME, SMB_SCHEME, ALIST_SCHEME)

    fun schemeFor(type: ServerType): String = when (type) {
        ServerType.WEBDAV -> WEBDAV_SCHEME
        ServerType.SMB -> SMB_SCHEME
        ServerType.ALIST -> ALIST_SCHEME
    }

    fun buildUri(serverId: String, path: String, type: ServerType): String {
        val clean = path.trimStart('/')
        val prefix = "${schemeFor(type)}://$serverId"
        return if (clean.isEmpty()) prefix else "$prefix/$clean"
    }

    /** 从 webdav://、smb://、alist:// 形式的 URI 提取 serverId，非远程 URI 返回 null */
    fun parseServerId(rawUri: String): String? {
        val scheme = rawUri.substringBefore("://", missingDelimiterValue = "")
        if (scheme !in SCHEMES) return null
        return rawUri.substringAfter("$scheme://").substringBefore("/").ifEmpty { null }
    }

    /** 从 webdav://<serverId>/<path>、smb://<serverId>/<path>、alist://<serverId>/<path> 提取远程路径部分，非远程 URI 返回 null */
    fun parseRemotePath(rawUri: String): String? {
        val scheme = rawUri.substringBefore("://", missingDelimiterValue = "")
        if (scheme !in SCHEMES) return null
        val serverId = rawUri.substringAfter("$scheme://").substringBefore("/").ifEmpty { return null }
        return rawUri.substringAfter("$scheme://$serverId/", missingDelimiterValue = "")
    }

    fun isRemoteScheme(scheme: String?): Boolean = scheme in SCHEMES
}
