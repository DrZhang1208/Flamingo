package yos.music.player.data.remote

/**
 * 播放前的远程文件变更检测：纯判定逻辑独立出来方便单测，不依赖网络/Android 运行时。
 *
 * 覆盖两类来源，判定逻辑完全一致：
 * 1. 本 App 编辑元信息后回传——commit() 已经把本地记录的指纹更新为上传后的新版本，
 *    这里再读到的「当前」指纹与本地一致，不会误判。
 * 2. 用户在别处（电脑/其他客户端）直接修改了远程文件——本地记录的还是旧指纹，
 *    这里读到「当前」指纹发现不一致，判定需要失效重新缓存。
 */
object RemoteCacheInvalidation {
    /**
     * @param cached 本地记录的指纹（RemoteTagDatabase.getIdentity 的结果，可能为 null——从未记录过）
     * @param current 刚从服务器取到的「当前」指纹
     * @return true 表示需要失效本地缓存，重新下载
     */
    fun shouldInvalidate(cached: RemoteFileIdentity?, current: RemoteFileIdentity): Boolean {
        // 从未记录过指纹：无法比对，不强制失效（第一次播放走正常提取流程，随后才有指纹可比）
        if (cached == null) return false
        return !cached.matches(current)
    }
}
