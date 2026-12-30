package yos.music.player.data.remote

/** Accept a server alone (enumerate shares) or a direct share, including Windows UNC paths. */
internal data class SmbAddress(val host: String, val port: Int, val folder: String) {
    val server: String get() = host + folder
    val authority: String get() = if (port == SmbTransport.DEFAULT_PORT) host else "$host:$port"

    companion object {
        private val authorityPattern = Regex("""(\[[0-9A-Fa-f:.]+]|[^:/@?#\s\[\]]+)(?::([0-9]+))?""")

        fun parse(input: String, fallbackPort: Int): SmbAddress {
            val raw = input.trim().replace('\\', '/')
            val path = when {
                raw.startsWith("smb://", ignoreCase = true) -> raw.drop(6)
                raw.startsWith("//") -> raw.drop(2)
                else -> raw
            }
            val match = authorityPattern.matchEntire(path.substringBefore('/'))
            require(match != null) { "请填写主机名、IP 或 smb://主机/共享名" }
            val (host, inlinePort) = match.destructured
            val port = if (inlinePort.isEmpty()) fallbackPort else inlinePort.toIntOrNull() ?: 0
            require(port in 1..65535) { "端口范围为 1–65535" }
            val parts = path.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
            require(parts.none { it == "." || it == ".." || '?' in it }) { "请输入有效的共享路径" }
            return SmbAddress(host, port, parts.joinToString("") { "/$it" })
        }
    }
}
