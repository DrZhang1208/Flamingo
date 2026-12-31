package yos.music.player.code

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.uiRefreshTrigger
import yos.music.player.code.utils.lrc.LocalLyricsLoader
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.chooseLyricCandidate
import yos.music.player.code.utils.player.ReplayGainController
import yos.music.player.code.utils.player.ReplayGainTags
import yos.music.player.code.utils.player.extractReplayGainFromExoMetadata
import yos.music.player.code.utils.player.extractReplayGainFromPropertyMap
import yos.music.player.code.utils.player.shouldAcceptMetadataStatus
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.MusicLibrary.toYosMediaItem
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.uri
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.CachedTags
import yos.music.player.data.remote.RemoteRetryManager
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteTagExtractor
import yos.music.player.data.remote.RemoteUri
import java.io.File

/**
 * 曲目元数据、音质参数与歌词/背景预热的同步协调器：
 * 负责 `onTracksChanged`、`onMediaMetadataChanged`、`onMediaItemTransition` 与远程标签提取写回。
 */
@OptIn(UnstableApi::class)
internal class RemoteTrackMetadataSync(
    private val serviceScope: CoroutineScope,
    private val localLyricsLoader: LocalLyricsLoader,
    private val onPrefetchNextTrack: (String) -> Unit,
    private val onStartFullTrackCache: (String) -> Unit,
    private val onPreloadBackground: (String?, Uri?) -> Unit
) {
    private var tagExtractJob: Job? = null

    fun cancelTagExtract() {
        tagExtractJob?.cancel()
    }

    fun onTracksChanged(player: ExoPlayer, tracks: Tracks) {
        if (tracks.isEmpty) return

        val path = player.currentMediaItem?.localConfiguration?.uri
        val thisPath = path?.path
        val rawUri = path?.toString() ?: ""
        val isRemote = RemoteUri.parseServerId(rawUri) != null

        var samplingRate = 0
        var bitrate = 0
        var haveJOC = false
        var replayGainTags: ReplayGainTags? = null

        for (i in tracks.groups) {
            for (j in 0 until i.length) {
                if (!i.isTrackSelected(j)) continue
                val trackFormat = i.getTrackFormat(j)
                samplingRate = trackFormat.sampleRate
                bitrate = AudioMetadataUtils.normalizeBitrateKbps(trackFormat.bitrate)
                haveJOC = trackFormat.sampleMimeType?.contains("-joc", ignoreCase = true) ?: false
                trackFormat.metadata?.let { meta ->
                    if (replayGainTags == null) replayGainTags = extractReplayGainFromExoMetadata(meta)
                }
                break
            }
        }
        if (replayGainTags != null) {
            ReplayGainController.updateTrackTags(replayGainTags)
        }

        val playerDuration = player.duration
        serviceScope.launch {
            if (player.currentMediaItem?.localConfiguration?.uri?.toString() != rawUri) return@launch
            MediaViewModelObject.isDolby.value = haveJOC
            if (samplingRate > 0) MediaViewModelObject.samplingRate.intValue = samplingRate
            if (bitrate > 0) MediaViewModelObject.bitrate.intValue = bitrate
            if (playerDuration > 0L && !isRemote) {
                val cur = musicPlaying.value
                if (cur != null && cur.uri?.toString() == rawUri && cur.serverId == null && cur.duration != playerDuration) {
                    val corrected = cur.copy(duration = playerDuration)
                    musicPlaying.value = corrected
                    MusicLibrary.postSongUpdate(corrected)
                }
            }
        }

        if (!isRemote && thisPath != null) {
            val capturedUri = rawUri
            localLyricsLoader.load(
                trackKey = capturedUri,
                audioPath = thisPath,
                durationMs = playerDuration.coerceAtLeast(0L),
                currentPositionMs = player.currentPosition.toInt()
            )
            onPrefetchNextTrack(capturedUri)
            serviceScope.launch(Dispatchers.IO) {
                runCatching {
                    if (replayGainTags == null) {
                        val file = File(thisPath)
                        if (file.isFile) {
                            android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                                val props = com.kyant.taglib.TagLib.getMetadata(pfd.dup().detachFd(), false)?.propertyMap
                                if (props != null) {
                                    extractReplayGainFromPropertyMap(props)?.let { rg ->
                                        if (player.currentMediaItem?.localConfiguration?.uri?.toString() == capturedUri) {
                                            ReplayGainController.updateTrackTags(rg)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (samplingRate == 0 || bitrate == 0) {
                        val audioInfo = AudioMetadataUtils.getQualityInfos(thisPath)
                        withContext(PlaybackThread.dispatcher) {
                            if (player.currentMediaItem?.localConfiguration?.uri?.toString() != capturedUri) return@withContext
                            if (samplingRate == 0) MediaViewModelObject.samplingRate.intValue = audioInfo.second
                            if (bitrate == 0) MediaViewModelObject.bitrate.intValue = audioInfo.first
                        }
                    }
                    val cur = musicPlaying.value
                    if (cur != null && (cur.trackNumber == null || cur.discNumber == null)) {
                        val trackNo = AudioMetadataUtils.getTrackNumber(thisPath)
                        val discNo = AudioMetadataUtils.getDiscNumber(thisPath)
                        if (trackNo != null || discNo != null) {
                            withContext(PlaybackThread.dispatcher) {
                                if (player.currentMediaItem?.localConfiguration?.uri?.toString() == capturedUri) {
                                    applyTags(
                                        cur, "TAGLIB",
                                        title = null, artist = null, album = null,
                                        thumb = null, year = null, lyrics = null,
                                        trackNumber = trackNo, discNumber = discNo
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (isRemote && (samplingRate == 0 || bitrate == 0)) {
            val cur = musicPlaying.value
            val capturedUri = rawUri
            if (cur != null && ((cur.bitrate ?: 0) > 0 || (cur.sampleRate ?: 0) > 0)) {
                serviceScope.launch {
                    if (player.currentMediaItem?.localConfiguration?.uri?.toString() != capturedUri) return@launch
                    if (samplingRate == 0) MediaViewModelObject.samplingRate.intValue = cur.sampleRate ?: 0
                    if (bitrate == 0) MediaViewModelObject.bitrate.intValue =
                        AudioMetadataUtils.reliableBitrateKbps(cur.bitrate, cur.fileSize, cur.duration) ?: 0
                }
            } else {
                serviceScope.launch(Dispatchers.IO) {
                    val localFile = OfflineDownloadManager.getDownloadedFile(capturedUri)
                    val localSize = localFile?.length()
                    val cached = RemoteTagDatabase.get(capturedUri)
                    val localQuality = if (localFile != null && ((cached?.sampleRate ?: 0) == 0 || (cached?.bitrate ?: 0) == 0)) {
                        runCatching { AudioMetadataUtils.getQualityInfos(localFile.absolutePath) }.getOrNull()
                    } else null
                    withContext(PlaybackThread.dispatcher) {
                        if (player.currentMediaItem?.localConfiguration?.uri?.toString() != capturedUri) return@withContext
                        if (samplingRate == 0) {
                            MediaViewModelObject.samplingRate.intValue =
                                cached?.sampleRate?.takeIf { it > 0 } ?: localQuality?.second ?: 0
                        }
                        if (bitrate == 0) {
                            val resolvedBitrate = AudioMetadataUtils.reliableBitrateKbps(
                                cached?.bitrate ?: localQuality?.first,
                                localSize ?: cached?.fileSize ?: cur?.fileSize,
                                cached?.duration ?: cur?.duration
                            ) ?: 0
                            MediaViewModelObject.bitrate.intValue = resolvedBitrate
                        }
                    }
                }
            }
        }
    }

    private fun applyTags(
        item: YosMediaItem,
        source: String,
        title: String?,
        artist: String?,
        album: String?,
        thumb: Uri?,
        year: Int?,
        lyrics: String?,
        duration: Long? = null,
        trackNumber: Int? = null,
        discNumber: Int? = null,
        albumArtist: String? = null,
        genre: String? = null,
        composer: String? = null,
        bitrate: Int? = null,
        sampleRate: Int? = null,
        channels: Int? = null,
        sidecarLyrics: String? = null,
        translationLyrics: String? = null
    ) {
        val cur = musicPlaying.value ?: return
        if (item.uri != null && cur.uri != item.uri) return
        val overwrite = source != "EXOPLAYER"
        val u = cur.copy(
            title = if (overwrite && title != null) title else cur.title,
            artists = if (overwrite && artist != null) artist else cur.artists,
            album = if (overwrite && album != null) album else cur.album,
            albumArtists = if (overwrite && albumArtist != null) albumArtist else cur.albumArtists,
            genre = if (overwrite && genre != null) genre else cur.genre,
            composer = if (overwrite && composer != null) composer else cur.composer,
            thumb = if (overwrite && thumb != null) thumb else cur.thumb,
            releaseYear = year ?: cur.releaseYear, recordingYear = year ?: cur.recordingYear,
            trackNumber = if (overwrite && trackNumber != null) trackNumber else cur.trackNumber,
            discNumber = if (overwrite && discNumber != null) discNumber else cur.discNumber,
            bitrate = AudioMetadataUtils.reliableBitrateKbps(bitrate ?: cur.bitrate, cur.fileSize, duration ?: cur.duration) ?: bitrate ?: cur.bitrate,
            sampleRate = sampleRate ?: cur.sampleRate,
            channels = channels ?: cur.channels,
            tagScanStatus = if (overwrite) "COMPLETE" else cur.tagScanStatus,
            duration = if (overwrite && duration != null && duration > 0 && duration != cur.duration) duration else cur.duration
        )
        musicPlaying.value = u
        if (source != "EXOPLAYER") {
            serviceScope.launch {
                MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(
                    trackKey = u.uri?.toString(),
                    artworkUri = u.thumb
                )
            }
        }
        if (u.thumb != cur.thumb || u.title != cur.title || u.artists != cur.artists || u.album != cur.album) {
            val mc = MediaController.commandPlayer()
            val idx = mc?.currentMediaItemIndex
            if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                mc.currentMediaItem?.localConfiguration?.uri == u.uri
            ) {
                mc.replaceMediaItem(idx, u.toMediaItem(loadRemoteTags = false))
            }
        }
        MusicLibrary.postSongUpdate(u)
        uiRefreshTrigger++
        val lyricCandidate = chooseLyricCandidate(lyrics, sidecarLyrics)
        if (lyricCandidate != null) {
            LyricsController.submitRawLyricsAsync(
                item.uri?.toString(),
                lyricCandidate.first,
                MediaController.livePlayer()?.currentPosition?.toInt() ?: 0,
                when (source) {
                    "DB_CACHE" -> LyricSource.REMOTE_CACHE
                    "REMOTE_SCAN" -> LyricSource.REMOTE_SCAN
                    else -> lyricCandidate.second
                },
                translationText = translationLyrics
            )
        }
        // The extractor owns the disk record. Never re-serialize it on a cache hit
        // or persist temporary session metadata (e.g. lock-screen lyric titles).
        yos.music.player.data.objects.LibraryObject.updateSongInTargetList(u)
    }

    fun onMediaMetadataChanged(metadata: MediaMetadata) {
        val current = musicPlaying.value ?: return
        val newTitle = metadata.title?.toString()
        val newArtist = metadata.artist?.toString()
        val newAlbum = metadata.albumTitle?.toString()
        val newArtwork = metadata.artworkUri
        val newTrackNumber = metadata.trackNumber?.toString()?.toIntOrNull()
        val newDiscNumber = metadata.discNumber?.toString()?.toIntOrNull()
        val newYear = metadata.releaseYear ?: metadata.recordingYear
        val changed = (newTitle != null && newTitle != current.title) ||
            (newArtist != null && newArtist != current.artists) ||
            (newAlbum != null && newAlbum != current.album) ||
            (newArtwork != null && newArtwork != current.thumb)
        val needTrackDisc = (newTrackNumber != null && current.trackNumber == null) ||
            (newDiscNumber != null && current.discNumber == null)
        val needYear = newYear != null && current.releaseYear != newYear && current.recordingYear != newYear
        if (changed || needYear) {
            applyTags(current, "EXOPLAYER", newTitle, newArtist, newAlbum, newArtwork, newYear, null)
        }
        if (needTrackDisc) {
            applyTags(
                current, "TAGLIB",
                title = null, artist = null, album = null, thumb = null,
                year = null, lyrics = null,
                trackNumber = if (current.trackNumber == null) newTrackNumber else null,
                discNumber = if (current.discNumber == null) newDiscNumber else null
            )
        }
    }

    fun handleTrackTransition(mediaItem: MediaItem) {
        tagExtractJob?.cancel()
        val rawYosItem = mediaItem.toYosMediaItem()
        val queueItem = MediaController.playingMusicList.value
            ?.getOrNull(MediaController.currentQueueIndex.intValue)
            ?.takeIf { it.uri == rawYosItem.uri }
        val yosItem = if (queueItem != null &&
            shouldAcceptMetadataStatus(rawYosItem.tagScanStatus, queueItem.tagScanStatus)
        ) queueItem else rawYosItem
        if (yosItem.serverId == null) {
            MediaController.onCase(yosItem)
            return
        }
        // Publish the transition before Media3 dispatches metadata for the new item.
        val rawUri = yosItem.uri?.toString() ?: return
        musicPlaying.value = yosItem
        if (yosItem !== rawYosItem &&
            (yosItem.thumb != rawYosItem.thumb || yosItem.title != rawYosItem.title ||
                yosItem.artists != rawYosItem.artists || yosItem.album != rawYosItem.album)
        ) {
            val mc = MediaController.commandPlayer()
            val idx = mc?.currentMediaItemIndex
            if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                mc.currentMediaItem?.localConfiguration?.uri == yosItem.uri
            ) {
                mc.replaceMediaItem(idx, yosItem.toMediaItem(loadRemoteTags = false))
            }
        }
        LyricsController.activateTrack(rawUri, MediaController.livePlayer()?.currentPosition?.toInt() ?: 0)
        onPrefetchNextTrack(rawUri)
        tagExtractJob = serviceScope.launch(Dispatchers.IO) {
            val localFile = OfflineDownloadManager.getDownloadedFile(rawUri)
            val dlRecord = if (localFile != null) OfflineDownloadManager.getRecord(rawUri) else null
            val cached = RemoteTagDatabase.get(rawUri)
            val dlCoverUri = dlRecord?.localCoverPath
                ?.let { File(it) }
                ?.takeIf { it.isFile && it.length() > 0L }
                ?.let { Uri.fromFile(it) }
            val coverMissing = cached?.coverPath != null &&
                !File(cached.coverPath.removePrefix("file://").removePrefix("file:")).exists()
            val coverUri = dlCoverUri ?: if (!coverMissing) cached?.coverPath?.let { Uri.parse(it) } else null
            val fileSize = localFile?.length()
            withContext(PlaybackThread.dispatcher) {
                if (MediaController.livePlayer()?.currentMediaItem?.localConfiguration?.uri != yosItem.uri) {
                    return@withContext
                }
                if (localFile == null) onStartFullTrackCache(rawUri)
                val artwork = coverUri ?: musicPlaying.value?.thumb ?: yosItem.thumb
                MediaViewModelObject.setNowPlayingBackground(rawUri, artwork)
                onPreloadBackground(rawUri, artwork)
                if (dlRecord != null) {
                    applyTags(
                        yosItem,
                        "DB_CACHE",
                        dlRecord.title.ifBlank { cached?.title },
                        dlRecord.artists ?: cached?.artist,
                        dlRecord.album ?: cached?.album,
                        coverUri,
                        dlRecord.releaseYear ?: cached?.year,
                        cached?.lyrics,
                        dlRecord.duration.takeIf { it > 0L } ?: cached?.duration,
                        dlRecord.trackNumber ?: cached?.trackNumber,
                        dlRecord.discNumber ?: cached?.discNumber,
                        dlRecord.albumArtists ?: cached?.albumArtist,
                        dlRecord.genre ?: cached?.genre,
                        dlRecord.composer ?: cached?.composer,
                        dlRecord.bitrate ?: cached?.bitrate,
                        dlRecord.sampleRate ?: cached?.sampleRate,
                        dlRecord.channels ?: cached?.channels,
                        sidecarLyrics = cached?.sidecarLyrics,
                        translationLyrics = cached?.translationLyrics
                    )
                } else if (cached != null) {
                    applyTags(
                        yosItem,
                        "DB_CACHE",
                        cached.title,
                        cached.artist,
                        cached.album,
                        coverUri,
                        cached.year,
                        cached.lyrics,
                        cached.duration,
                        cached.trackNumber,
                        cached.discNumber,
                        cached.albumArtist,
                        cached.genre,
                        cached.composer,
                        cached.bitrate,
                        cached.sampleRate,
                        cached.channels,
                        sidecarLyrics = cached.sidecarLyrics,
                        translationLyrics = cached.translationLyrics
                    )
                }
                val effBitrate = dlRecord?.bitrate ?: cached?.bitrate
                val effSampleRate = dlRecord?.sampleRate ?: cached?.sampleRate
                val effChannels = dlRecord?.channels ?: cached?.channels
                val effFileSize = fileSize ?: cached?.fileSize ?: yosItem.fileSize
                val effDuration = dlRecord?.duration?.takeIf { it > 0L } ?: cached?.duration ?: yosItem.duration
                if ((effBitrate ?: 0) > 0 || (effSampleRate ?: 0) > 0) {
                    val reliableBr = AudioMetadataUtils.reliableBitrateKbps(
                        effBitrate ?: yosItem.bitrate,
                        effFileSize,
                        effDuration
                    ) ?: effBitrate ?: yosItem.bitrate
                    val updated = (musicPlaying.value ?: yosItem).copy(
                        bitrate = reliableBr,
                        sampleRate = effSampleRate ?: yosItem.sampleRate,
                        channels = effChannels ?: yosItem.channels
                    )
                    musicPlaying.value = updated
                    MusicLibrary.postSongUpdate(updated)
                    MediaViewModelObject.samplingRate.intValue = effSampleRate ?: 0
                    MediaViewModelObject.bitrate.intValue = reliableBr ?: 0
                }
            }
            currentCoroutineContext().ensureActive()
            if (localFile != null) {
                hydrateFromLocalDownload(yosItem, localFile, dlRecord, cached)
            } else {
                extractAndApplyTags(yosItem)
            }
        }
    }

    private suspend fun hydrateFromLocalDownload(
        item: YosMediaItem,
        localFile: File,
        dlRecord: yos.music.player.data.download.DownloadRecord?,
        cached: CachedTags?
    ) {
        val uri = item.uri?.toString() ?: return
        val sidecar = dlRecord?.localSidecarLyricPath
            ?.let { File(it) }
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.let { runCatching { yos.music.player.code.utils.lrc.LyricsTextDecoder.decode(it.readBytes()) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?: cached?.sidecarLyrics
        val translation = dlRecord?.localTranslationLyricPath
            ?.let { File(it) }
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.let { runCatching { yos.music.player.code.utils.lrc.LyricsTextDecoder.decode(it.readBytes()) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?: cached?.translationLyrics
        val embeddedLyrics = runCatching {
            AudioMetadataUtils.extractEmbeddedLyrics(localFile.absolutePath)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: cached?.lyrics

        currentCoroutineContext().ensureActive()
        val quality = if ((dlRecord?.bitrate ?: cached?.bitrate ?: 0) == 0 ||
            (dlRecord?.sampleRate ?: cached?.sampleRate ?: 0) == 0
        ) {
            runCatching { AudioMetadataUtils.getQualityInfos(localFile.absolutePath) }.getOrNull()
        } else null
        val coverUri = dlRecord?.localCoverPath
            ?.let { File(it) }
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.let { Uri.fromFile(it) }

        val fileSize = localFile.length()
        val resolvedBitrate = dlRecord?.bitrate ?: cached?.bitrate ?: quality?.first?.takeIf { it > 0 }
        val resolvedSampleRate = dlRecord?.sampleRate ?: cached?.sampleRate ?: quality?.second?.takeIf { it > 0 }

        withContext(PlaybackThread.dispatcher) {
            if (musicPlaying.value?.uri != item.uri) return@withContext
            val candidate = chooseLyricCandidate(embeddedLyrics, sidecar)
            if (candidate != null) {
                LyricsController.submitRawLyricsAsync(
                    uri,
                    candidate.first,
                    MediaController.livePlayer()?.currentPosition?.toInt() ?: 0,
                    candidate.second,
                    translationText = translation
                )
            }
            if (coverUri != null && musicPlaying.value?.thumb != coverUri) {
                val cur = musicPlaying.value ?: item
                val updated = cur.copy(thumb = coverUri)
                musicPlaying.value = updated
                MediaController.syncQueueMetadata(listOf(updated))
                MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(uri, coverUri)
            }
            if ((resolvedBitrate ?: 0) > 0 || (resolvedSampleRate ?: 0) > 0) {
                val reliableBr = AudioMetadataUtils.reliableBitrateKbps(
                    resolvedBitrate,
                    fileSize,
                    dlRecord?.duration?.takeIf { it > 0L } ?: cached?.duration ?: item.duration
                ) ?: resolvedBitrate
                if (reliableBr != null && reliableBr > 0) MediaViewModelObject.bitrate.intValue = reliableBr
                if (resolvedSampleRate != null && resolvedSampleRate > 0) MediaViewModelObject.samplingRate.intValue = resolvedSampleRate
            }
        }
    }

    private suspend fun extractAndApplyTags(item: YosMediaItem) {
        val path = item.uri?.path ?: return
        val serverId = item.serverId ?: return
        val uri = item.uri?.toString() ?: return
        try {
            if (!RemoteServerManager.isConnected(serverId)) {
                RemoteServerManager.connect(serverId)
            }
            val result = RemoteTagExtractor.extract(serverId, path, uri)
            currentCoroutineContext().ensureActive()
            RemoteTagDatabase.putPlaybackTags(uri, item, result)
            withContext(PlaybackThread.dispatcher) {
                if (musicPlaying.value?.uri != item.uri) return@withContext
                RemoteRetryManager.onTagExtractSuccess(uri)
                MediaController.refreshJob?.cancel()
                applyTags(
                    item, "TAGLIB",
                    result.title ?: item.title,
                    result.artist ?: item.artists,
                    result.album ?: item.album,
                    result.coverUri, result.year, result.lyrics,
                    result.duration,
                    result.trackNumber,
                    result.discNumber,
                    result.albumArtist,
                    result.genre,
                    result.composer,
                    result.bitrate,
                    result.sampleRate,
                    result.channels,
                    sidecarLyrics = result.sidecarLyrics,
                    translationLyrics = result.translationLyrics
                )
                val q = musicPlaying.value
                if (q != null && ((result.bitrate ?: 0) > 0 || (result.sampleRate ?: 0) > 0 || (result.channels ?: 0) > 0)) {
                    val updated = q.copy(
                        bitrate = AudioMetadataUtils.reliableBitrateKbps(
                            result.bitrate ?: q.bitrate,
                            q.fileSize,
                            result.duration ?: q.duration
                        ) ?: result.bitrate ?: q.bitrate,
                        sampleRate = result.sampleRate ?: q.sampleRate,
                        channels = result.channels ?: q.channels
                    )
                    if (updated != q) {
                        musicPlaying.value = updated
                        MusicLibrary.postSongUpdate(updated)
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            RemoteRetryManager.onTagExtractFailed(uri, serverId, path, failure)
        }
    }
}
