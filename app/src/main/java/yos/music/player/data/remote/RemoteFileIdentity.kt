package yos.music.player.data.remote

/**
 * 远程文件的「版本指纹」：用于判断本地缓存/已提取的标签是否还对应远程文件的当前版本。
 *
 * 两个用途共用同一套比对逻辑：
 * 1. 元数据编辑回传成功后，记录新指纹，避免下次播放时把自己刚写回的新版本误判为「变了」。
 * 2. 播放前的轻量校验：无论文件是被本 App 编辑过，还是被用户在别处直接修改过，
 *    只要指纹不一致，就统一走“本地缓存失效，重新下载”的路径，不需要为两种来源分别处理。
 *
 * WebDAV 优先用 ETag（服务器保证内容变化就变，最可靠）；没有 ETag（或 SMB 场景，
 * SMB 协议没有 ETag 概念）退回 lastModified + size 的组合比对。
 */
data class RemoteFileIdentity(
    val etag: String? = null,
    val lastModified: Long? = null,
    val size: Long? = null
) {
    /** 指纹完全缺失（两个请求都没拿到任何可比对字段）时视为「未知」，不参与比对判定 */
    val isUnknown: Boolean get() = etag == null && lastModified == null && size == null

    /**
     * 与另一份指纹是否代表同一版本。
     * 任一方指纹未知时无法判断，保守返回 true（不触发失效重缓存，避免网络抖动导致的误判）。
     */
    fun matches(other: RemoteFileIdentity?): Boolean {
        if (other == null || isUnknown || other.isUnknown) return true
        if (etag != null && other.etag != null) return etag == other.etag
        return lastModified == other.lastModified && size == other.size
    }
}
