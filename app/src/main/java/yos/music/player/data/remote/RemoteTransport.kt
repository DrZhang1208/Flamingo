package yos.music.player.data.remote

import java.io.InputStream

/**
 * 远程服务器的协议传输层。实现负责各自的连接/会话缓存，错误一律以异常上抛，
 * 由 RemoteServerManager 统一归一化为连接状态与用户可见的错误文案。
 */
internal interface RemoteTransport {

    /** 建立并缓存连接（含一次连通性验证），失败抛异常 */
    fun connect(config: ServerConfig, password: String?)

    /** 丢弃缓存的连接（尽力关闭，不抛异常） */
    fun disconnect(serverId: String)

    /** 是否已持有该服务器的活跃客户端 */
    fun hasClient(serverId: String): Boolean

    /** 无副作用的连接测试，返回给 UI 直显的结果文案 */
    fun testConnection(config: ServerConfig, password: String?): String

    fun listFolder(config: ServerConfig, remotePath: String): List<RemoteFile>

    fun readFileBytes(config: ServerConfig, remotePath: String, offset: Long, length: Int): ByteArray

    fun openFileStream(config: ServerConfig, remotePath: String): InputStream

    fun getFileSize(config: ServerConfig, remotePath: String): Long

    /**
     * 只取元数据、不取内容：用于播放前的轻量变更检测（本 App 编辑回传后，或用户在别处
     * 直接改了文件）。实现应尽量避免建立新连接之外的额外开销（WebDAV 用 HEAD，
     * SMB 直接读文件属性，都不需要整文件读取）。
     */
    fun headMetadata(config: ServerConfig, remotePath: String): RemoteFileIdentity

    /**
     * 整体覆盖上传本地文件到远程路径（标签/封面编辑回传专用），返回上传后的新指纹。
     * 远程端必须保证这是整体替换而非追加/合并——taglib 写标签可能改变文件前部字节长度，
     * 后续字节的偏移会整体变化，局部写协议无法安全处理这种情况。
     */
    fun uploadFile(config: ServerConfig, remotePath: String, localFile: java.io.File): RemoteFileIdentity

    /**
     * 将远程文件完整流式下载到本地目标文件（独立于播放器 SimpleCache，专用于元信息编辑暂存）。
     * 支持取消检查与实时字节进度回调；失败或取消时由实现清理半截文件并抛异常。
     */
    fun downloadFile(
        config: ServerConfig,
        remotePath: String,
        destination: java.io.File,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    )
}
