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
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.uiRefreshTrigger
import yos.music.player.code.utils.lrc.LocalLyricsLoader
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.chooseLyricCandidate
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

        for (i in tracks.groups) {
            for (j in 0 until i.length) {
                if (!i.isTrackSelected(j)) continue
                val trackFormat = i.getTrackFormat(j)
                samplingRate = trackFormat.sampleRate
                bitrate = AudioMetadataUtils.normalizeBitrateKbps(trackFormat.bitrate)
                haveJOC = trackFormat.sampleMimeType?.contains("-joc", ignoreCase = true) ?: false
                break
            }
        }

        val playerDuration = player.duration
        serviceScope.launch(Dispatchers.Main) {
            if (player.currentMediaItem?.localConfiguration?.uri?.toString() != rawUri) return@launch
            MediaViewModelObject.isDolby.value = haveJOC
            if (samplingRate > 0) MediaViewModelObject.samplingRate.intValue = samplingRate
            if (bitrate > 0) MediaViewModelObject.bitrate.intValue = bitrate
            if (playerDuration > 0L && !isRemote) {
                val cur = musicPlaying.value
                if (cur != null && cur.uri?.toString() == rawUri && cur.serverId == null && cur.duration != playerDuration) {
                    val corrected = cur.copy(duration = playerDuration)
                    musicPlaying.value = corrected
                    MusicLibrary.updateSongInFullList(corrected)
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
                    if (samplingRate == 0 || bitrate == 0) {
                        val audioInfo = AudioMetadataUtils.getQualityInfos(thisPath)
                        withContext(Dispatchers.Main) {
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
                            withContext(Dispatchers.Main) {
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
            val localFile = OfflineDownloadManager.getDownloadedFile(capturedUri)
            if (cur != null && ((cur.bitrate ?: 0) > 0 || (cur.sampleRate ?: 0) > 0)) {
                serviceScope.launch(Dispatchers.Main) {
                    if (player.currentMediaItem?.localConfiguration?.uri?.toString() != capturedUri) return@launch
                    if (samplingRate == 0) MediaViewModelObject.samplingRate.intValue = cur.sampleRate ?: 0
                    if (bitrate == 0) MediaViewModelObject.bitrate.intValue =
                        AudioMetadataUtils.reliableBitrateKbps(cur.bitrate, cur.fileSize, cur.duration) ?: 0
                }
            } else {
                serviceScope.launch(Dispatchers.IO) {
                    val cached = RemoteTagDatabase.get(capturedUri)
                    val localQuality = if (localFile != null && ((cached?.sampleRate ?: 0) == 0 || (cached?.bitrate ?: 0) == 0)) {
                        runCatching { AudioMetadataUtils.getQualityInfos(localFile.absolutePath) }.getOrNull()
                    } else null
                    withContext(Dispatchers.Main) {
                        if (player.currentMediaItem?.localConfiguration?.uri?.toString() != capturedUri) return@withContext
                        if (samplingRate == 0) {
                            MediaViewModelObject.samplingRate.intValue =
                                cached?.sampleRate?.takeIf { it > 0 } ?: localQuality?.second ?: 0
                        }
                        if (bitrate == 0) {
                            val resolvedBitrate = AudioMetadataUtils.reliableBitrateKbps(
                                cached?.bitrate ?: localQuality?.first,
                                localFile?.length() ?: cached?.fileSize ?: cur?.fileSize,
                                cached?.duration ?: cur?.duration
                            ) ?: 0
                            MediaViewModelObject.bitrate.intValue = resolvedBitrate
                        }
                    }
                }
            }
        }
    }

    fun applyTags(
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
            serviceScope.launch(Dispatchers.Main) {
                MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(
                    trackKey = u.uri?.toString(),
                    artworkUri = u.thumb
                )
            }
        }
        if (u.thumb != cur.thumb || u.title != cur.title || u.artists != cur.artists || u.album != cur.album) {
            val mc = mediaControl
            val idx = mc?.currentMediaItemIndex
            if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                mc.currentMediaItem?.localConfiguration?.uri == u.uri
            ) {
                mc.replaceMediaItem(idx, u.toMediaItem())
            }
        }
        MusicLibrary.updateSongInFullList(u)
        uiRefreshTrigger++
        val lyricCandidate = chooseLyricCandidate(lyrics, sidecarLyrics)
        if (lyricCandidate != null) {
            LyricsController.submitRawLyrics(
                item.uri?.toString(),
                lyricCandidate.first,
                mediaControl?.currentPosition?.toInt() ?: 0,
                when (source) {
                    "DB_CACHE" -> LyricSource.REMOTE_CACHE
                    "REMOTE_SCAN" -> LyricSource.REMOTE_SCAN
                    else -> lyricCandidate.second
                },
                translationText = translationLyrics
            )
        }
        if (item.serverId != null) {
            val tagUri = item.uri?.toString() ?: ""
            val cachedForMerge = RemoteTagDatabase.get(tagUri)
            RemoteTagDatabase.put(
                tagUri,
                CachedTags(
                    uri = tagUri,
                    title = u.title,
                    artist = u.artists,
                    album = u.album,
                    albumArtist = u.albumArtists,
                    genre = u.genre,
                    year = u.releaseYear ?: u.recordingYear,
                    duration = if (u.duration > 0) u.duration else null,
                    trackNumber = u.trackNumber,
                    discNumber = u.discNumber,
                    composer = u.composer,
                    coverPath = u.thumb?.toString() ?: cachedForMerge?.coverPath,
                    lyrics = lyrics ?: cachedForMerge?.lyrics,
                    sidecarLyrics = sidecarLyrics ?: cachedForMerge?.sidecarLyrics,
                    translationLyrics = translationLyrics ?: cachedForMerge?.translationLyrics,
                    bitrate = u.bitrate,
                    sampleRate = u.sampleRate,
                    channels = u.channels,
                    fileSize = u.fileSize
                )
            )
        }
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
        val yosItem = mediaItem.toYosMediaItem()
        MediaController.countingUri = yosItem.uri?.toString()
        if (yosItem.serverId != null) {
            val rawUri = yosItem.uri?.toString() ?: ""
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
            val hasTags = cached != null && (cached.artist != null || cached.album != null || cached.lyrics != null)
            serviceScope.launch(Dispatchers.Main) {
                if (mediaControl?.currentMediaItem?.localConfiguration?.uri != yosItem.uri) return@launch
                val trackKey = yosItem.uri?.toString()
                LyricsController.activateTrack(
                    trackKey,
                    mediaControl?.currentPosition?.toInt() ?: 0
                )
                onPrefetchNextTrack(trackKey ?: "")
                if (localFile == null) {
                    trackKey?.let { onStartFullTrackCache(it) }
                }
                musicPlaying.value = yosItem
                MediaViewModelObject.setNowPlayingBackground(
                    trackKey = yosItem.uri?.toString(),
                    artworkUri = coverUri ?: yosItem.thumb
                )
                onPreloadBackground(trackKey, coverUri ?: yosItem.thumb)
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
                } else if (hasTags && cached != null) {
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
                val effFileSize = localFile?.length() ?: cached?.fileSize ?: yosItem.fileSize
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
                    MusicLibrary.updateSongInFullList(updated)
                    MediaViewModelObject.samplingRate.intValue = effSampleRate ?: 0
                    MediaViewModelObject.bitrate.intValue = reliableBr ?: 0
                }
            }
            if (localFile != null) {
                tagExtractJob = serviceScope.launch(Dispatchers.IO) {
                    hydrateFromLocalDownload(yosItem, localFile, dlRecord, cached)
                }
            } else {
                tagExtractJob = serviceScope.launch(Dispatchers.IO) { extractAndApplyTags(yosItem) }
            }
        } else {
            MediaController.onCase(yosItem)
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

        val resolvedBitrate = dlRecord?.bitrate ?: cached?.bitrate ?: quality?.first?.takeIf { it > 0 }
        val resolvedSampleRate = dlRecord?.sampleRate ?: cached?.sampleRate ?: quality?.second?.takeIf { it > 0 }

        withContext(Dispatchers.Main) {
            if (musicPlaying.value?.uri != item.uri) return@withContext
            val candidate = chooseLyricCandidate(embeddedLyrics, sidecar)
            if (candidate != null) {
                LyricsController.submitRawLyrics(
                    uri,
                    candidate.first,
                    mediaControl?.currentPosition?.toInt() ?: 0,
                    candidate.second,
                    translationText = translation
                )
            }
            if (coverUri != null && musicPlaying.value?.thumb != coverUri) {
                val cur = musicPlaying.value ?: item
                val updated = cur.copy(thumb = coverUri)
                musicPlaying.value = updated
                MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(uri, coverUri)
            }
            if ((resolvedBitrate ?: 0) > 0 || (resolvedSampleRate ?: 0) > 0) {
                val reliableBr = AudioMetadataUtils.reliableBitrateKbps(
                    resolvedBitrate,
                    localFile.length(),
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
            RemoteTagDatabase.put(
                uri,
                CachedTags(
                    uri = uri,
                    title = result.title ?: item.title,
                    artist = result.artist ?: item.artists,
                    album = result.album ?: item.album,
                    albumArtist = result.albumArtist ?: item.albumArtists,
                    genre = result.genre ?: item.genre,
                    year = result.year ?: item.releaseYear ?: item.recordingYear,
                    duration = if ((result.duration ?: 0) > 0) result.duration else null,
                    trackNumber = result.trackNumber ?: item.trackNumber,
                    discNumber = result.discNumber ?: item.discNumber,
                    composer = result.composer ?: item.composer,
                    coverPath = result.coverUri?.toString(),
                    lyrics = result.lyrics,
                    sidecarLyrics = result.sidecarLyrics,
                    translationLyrics = result.translationLyrics,
                    bitrate = AudioMetadataUtils.reliableBitrateKbps(result.bitrate, item.fileSize, result.duration ?: item.duration),
                    sampleRate = result.sampleRate,
                    channels = result.channels,
                    fileSize = item.fileSize
                )
            )
            withContext(Dispatchers.Main) {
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
                    musicPlaying.value = q.copy(
                        bitrate = AudioMetadataUtils.reliableBitrateKbps(
                            result.bitrate ?: q.bitrate,
                            q.fileSize,
                            result.duration ?: q.duration
                        ) ?: result.bitrate ?: q.bitrate,
                        sampleRate = result.sampleRate ?: q.sampleRate,
                        channels = result.channels ?: q.channels
                    )
                }
                musicPlaying.value?.let { MusicLibrary.updateSongInFullList(it) }
                uiRefreshTrigger++
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            RemoteRetryManager.onTagExtractFailed(uri, serverId, path)
        }
    }
}
