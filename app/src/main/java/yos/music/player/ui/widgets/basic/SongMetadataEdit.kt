package yos.music.player.ui.widgets.basic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.cormor.overscroll.core.overScrollVertical
import yos.music.liquidglass.LiquidGlassIconButton
import yos.music.liquidglass.LiquidGlassPillButton
import yos.music.liquidglass.LocalLiquidGlassConfig
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.ui.theme.isFlamingoInDarkMode
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.AudioMetadataEditController
import yos.music.player.code.AudioTagEditor
import yos.music.player.code.utils.lrc.LyricsTextDecoder
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import java.util.Locale

private enum class EditTab(val label: String) {
    Basic("基本信息"),
    Lyrics("内嵌歌词"),
    Advanced("高级")
}

private data class ExtraTagEntry(val id: Long, val key: String, val value: String)

/**
 * 独立路由页面 [UI.EditMetadata] 的入参承载与导航入口：
 * 与 LibraryObject.setTargetAlbumName + navController.toUI(UI.AlbumInfo) 同模式，
 * 列表页与播放页均通过 [open] 跳转到 NavHost 内的独立编辑页面。
 */
object SongMetadataEditorHost {
    var targetMusic by mutableStateOf<YosMediaItem?>(null)
        private set

    private var mainNavControllerRef: java.lang.ref.WeakReference<androidx.navigation.NavController>? = null
    private var closeNowPlayingRef: (() -> Unit)? = null

    fun bindNavController(navController: androidx.navigation.NavController, closeNowPlaying: () -> Unit) {
        mainNavControllerRef = java.lang.ref.WeakReference(navController)
        closeNowPlayingRef = closeNowPlaying
    }

    fun unbindNavController(navController: androidx.navigation.NavController) {
        if (mainNavControllerRef?.get() === navController) {
            mainNavControllerRef = null
            closeNowPlayingRef = null
        }
    }

    fun open(music: YosMediaItem, navController: androidx.navigation.NavController? = null) {
        targetMusic = music
        // 无论从播放页的专辑页、歌词页、播放队列还是列表进入，统一先收起播放页
        closeNowPlayingRef?.invoke()
        val nav = navController ?: mainNavControllerRef?.get() ?: return
        nav.navigate(yos.music.player.ui.UI.EditMetadata) {
            launchSingleTop = true
        }
    }
}

@Composable
fun SongMetadataEditPage(navController: androidx.navigation.NavController) {
    val music = SongMetadataEditorHost.targetMusic
    if (music == null) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }
    SongMetadataEditScreen(
        music = music,
        onClose = { navController.popBackStack() }
    )
}

@Composable
private fun SongMetadataEditScreen(
    music: YosMediaItem,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriKey = music.uri?.toString() ?: ""

    var retryToken by remember(uriKey) { mutableIntStateOf(0) }
    var downloadedBytes by remember(uriKey, retryToken) { mutableLongStateOf(0L) }
    var totalBytes by remember(uriKey, retryToken) { mutableLongStateOf(-1L) }
    var errorMessage by remember(uriKey, retryToken) { mutableStateOf<String?>(null) }
    var session by remember(uriKey, retryToken) {
        mutableStateOf<AudioMetadataEditController.PreparedEditSession?>(null)
    }

    // 顶栏「保存」动作由表单注册，表单就绪后才启用；保存期间禁用返回防止中途删除临时文件
    var saveAction by remember(uriKey, retryToken) { mutableStateOf<(() -> Unit)?>(null) }
    var saving by remember(uriKey, retryToken) { mutableStateOf(false) }

    BackHandler(enabled = !saving, onBack = onClose)

    LaunchedEffect(uriKey, retryToken) {
        errorMessage = null
        downloadedBytes = 0L
        totalBytes = -1L
        session = null
        saveAction = null
        saving = false
        try {
            val prepared = AudioMetadataEditController.prepareForEdit(
                context = context,
                music = music,
                isCancelled = { !isActive },
                onProgress = { dl, total ->
                    downloadedBytes = dl
                    totalBytes = total
                }
            )
            session = prepared
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            errorMessage = e.message ?: "准备文件失败"
        }
    }

    DisposableEffect(session) {
        val current = session
        onDispose { current?.releaseIfNotUploading() }
    }

    val isDark = isFlamingoInDarkMode()
    val glassEnabled = LocalLiquidGlassConfig.current.enabled
    val pageBgColor = MaterialTheme.colorScheme.secondary
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
    val metadataBackdropState = rememberLiquidGlassBackdropState()

    Box(
        Modifier
            .fillMaxSize()
            // 使用分组表单页中性底色（浅色 #F2F1F6 / 深色 #000002），使浅色与深色模式下的白色/深灰圆角卡片与输入框同样清晰分明
            .background(pageBgColor)
            .clickable(remember { MutableInteractionSource() }, null) {} // 拦截底层点击穿透
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding()
        ) {
            // 独立页面顶栏（液态玻璃模式下返回与保存按钮均采用悬浮液态玻璃按钮）
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (glassEnabled) {
                    LiquidGlassIconButton(
                        onClick = onClose,
                        enabled = !saving,
                        backdrop = metadataBackdropState,
                        isDark = isDark,
                        size = 40.dp,
                        surfaceContainer = surfaceContainer
                    ) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(id = R.drawable.ic_back),
                            contentDescription = "返回",
                            tint = Color(0xFF141416) withNight Color.White,
                            modifier = Modifier.size(16.5.dp)
                        )
                    }
                } else {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .clickable(enabled = !saving, onClick = onClose),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.Black withNight Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(
                        text = "编辑信息",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = music.title?.ifBlank { null } ?: defaultTitle,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(0.55f)
                    )
                }
                if (session != null && saveAction != null) {
                    if (glassEnabled) {
                        LiquidGlassPillButton(
                            onClick = { saveAction?.invoke() },
                            enabled = !saving,
                            backdrop = metadataBackdropState,
                            isDark = isDark,
                            height = 38.dp,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            surfaceContainer = surfaceContainer,
                            tintColor = MaterialTheme.colorScheme.primary
                        ) {
                            if (saving) {
                                CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("保存", fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        Box(
                            Modifier
                                .padding(end = 2.dp)
                                .clip(YosRoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = if (saving) 0.5f else 1f))
                                .clickable(enabled = !saving) { saveAction?.invoke() }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (saving) {
                                CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("保存", fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // 内容区
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (glassEnabled) {
                            Modifier.liquidGlassSource(
                                state = metadataBackdropState,
                                backgroundColor = pageBgColor
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
            val activeSession = session
            when {
                errorMessage != null -> {
                    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                        PrepareErrorContent(
                            message = errorMessage!!,
                            onRetry = { retryToken++ },
                            onClose = onClose
                        )
                    }
                }
                activeSession == null -> {
                    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                        PreparingFileContent(
                            downloadedBytes = downloadedBytes,
                            totalBytes = totalBytes,
                            onCancel = onClose
                        )
                    }
                }
                else -> {
                    MetadataEditForm(
                        session = activeSession,
                        saving = saving,
                        onSavingChanged = { saving = it },
                        onRegisterSave = { saveAction = it },
                        onSaved = onClose,
                        scope = scope
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun PreparingFileContent(
    downloadedBytes: Long,
    totalBytes: Long,
    onCancel: () -> Unit
) {
    val progress = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    Column(
        Modifier.fillMaxWidth().clip(YosRoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.onSecondary).padding(20.dp)
    ) {
        Text("正在准备音频文件…", fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Text(
            "远程音频需完整下载到临时目录后写入标签并同步回服务器。",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.alpha(0.55f)
        )
        Spacer(Modifier.height(16.dp))
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)} (${(progress * 100).toInt()}%)",
                fontSize = 12.sp,
                modifier = Modifier.alpha(0.6f)
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (downloadedBytes > 0L) "已接收 ${formatBytes(downloadedBytes)}" else "正在连接服务器…",
                fontSize = 12.sp,
                modifier = Modifier.alpha(0.6f)
            )
        }
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.fillMaxWidth().height(40.dp).clip(YosRoundedCornerShape(10.dp))
                .background((Color.Black withNight Color.White).copy(alpha = 0.08f))
                .clickable(onClick = onCancel),
            contentAlignment = Alignment.Center
        ) {
            Text("取消", fontSize = 14.sp)
        }
    }
}

@Composable
private fun PrepareErrorContent(
    message: String,
    onRetry: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().clip(YosRoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.onSecondary).padding(20.dp)
    ) {
        Text("无法编辑此音频", fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(message, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.alpha(0.65f))
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).height(40.dp).clip(YosRoundedCornerShape(10.dp))
                    .background((Color.Black withNight Color.White).copy(alpha = 0.08f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Text("返回", fontSize = 14.sp)
            }
            Box(
                Modifier.weight(1f).height(40.dp).clip(YosRoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClick = onRetry),
                contentAlignment = Alignment.Center
            ) {
                Text("重试", fontSize = 14.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun MetadataEditForm(
    session: AudioMetadataEditController.PreparedEditSession,
    saving: Boolean,
    onSavingChanged: (Boolean) -> Unit,
    onRegisterSave: (() -> Unit) -> Unit,
    onSaved: () -> Unit,
    scope: kotlinx.coroutines.CoroutineScope
) {
    val context = LocalContext.current
    val initial = session.metadata.fields
    val tech = session.metadata.technical

    var activeTab by remember(session) { mutableStateOf(EditTab.Basic) }

    // 基本信息字段
    var title by remember(session) { mutableStateOf(initial.title ?: session.music.title ?: "") }
    var artist by remember(session) { mutableStateOf(initial.artist ?: "") }
    var album by remember(session) { mutableStateOf(initial.album ?: "") }
    var albumArtist by remember(session) { mutableStateOf(initial.albumArtist ?: "") }
    var genre by remember(session) { mutableStateOf(initial.genre ?: "") }
    var year by remember(session) { mutableStateOf(initial.year?.toString() ?: "") }
    var trackNumber by remember(session) { mutableStateOf(initial.trackNumber?.toString() ?: "") }
    var trackTotal by remember(session) { mutableStateOf(initial.trackTotal?.toString() ?: "") }
    var discNumber by remember(session) { mutableStateOf(initial.discNumber?.toString() ?: "") }
    var discTotal by remember(session) { mutableStateOf(initial.discTotal?.toString() ?: "") }
    var composer by remember(session) { mutableStateOf(initial.composer ?: "") }
    var lyricist by remember(session) { mutableStateOf(initial.lyricist ?: "") }
    var bpm by remember(session) { mutableStateOf(initial.bpm?.toString() ?: "") }
    var label by remember(session) { mutableStateOf(initial.label ?: "") }
    var copyright by remember(session) { mutableStateOf(initial.copyright ?: "") }
    var comment by remember(session) { mutableStateOf(initial.comment ?: "") }

    // 内嵌歌词
    var lyrics by remember(session) { mutableStateOf(initial.lyrics ?: "") }

    // 封面状态
    var coverAction by remember(session) { mutableStateOf<AudioTagEditor.CoverAction>(AudioTagEditor.CoverAction.Keep) }
    val previewBitmap = remember(session, coverAction) {
        val bytes = when (val act = coverAction) {
            AudioTagEditor.CoverAction.Keep -> session.metadata.cover?.bytes
            AudioTagEditor.CoverAction.Clear -> null
            is AudioTagEditor.CoverAction.Replace -> act.bytes
        }
        bytes?.let { decodeSampledBitmap(it, 256) }
    }
    val coverDesc = remember(session, coverAction) {
        when (val act = coverAction) {
            AudioTagEditor.CoverAction.Keep -> session.metadata.cover?.let { c ->
                val dim = if (c.width > 0 && c.height > 0) "${c.width}×${c.height} · " else ""
                "${dim}${formatBytes(c.bytes.size.toLong())}"
            } ?: "无内嵌封面"
            AudioTagEditor.CoverAction.Clear -> "保存后将清除内嵌封面"
            is AudioTagEditor.CoverAction.Replace -> "已选择新封面 · ${formatBytes(act.bytes.size.toLong())}"
        }
    }

    // 高级原始标签
    var nextTagId by remember(session) { mutableLongStateOf(1L) }
    val extraTagList = remember(session) {
        mutableStateListOf<ExtraTagEntry>().apply {
            var id = 1L
            initial.extraTags.orEmpty().forEach { (k, vals) ->
                add(ExtraTagEntry(id++, k, vals.joinToString("; ")))
            }
            nextTagId = id
        }
    }
    var newTagKey by remember(session) { mutableStateOf("") }
    var newTagValue by remember(session) { mutableStateOf("") }

    val saveInFlight = remember(session) { java.util.concurrent.atomic.AtomicBoolean(false) }
    var pendingRetrySave by remember(session) { mutableStateOf<(() -> Unit)?>(null) }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val retry = pendingRetrySave
        pendingRetrySave = null
        if (result.resultCode == android.app.Activity.RESULT_OK && retry != null) {
            retry()
        } else {
            saveInFlight.set(false)
            onSavingChanged(false)
            Toast.makeText(context, "未授予文件写入权限，无法保存", Toast.LENGTH_SHORT).show()
        }
    }

    // 注册顶栏保存逻辑
    LaunchedEffect(
        session, title, artist, album, albumArtist, genre, year,
        trackNumber, trackTotal, discNumber, discTotal, composer, lyricist,
        bpm, label, copyright, comment, lyrics, coverAction, extraTagList.toList()
    ) {
        fun performSave() {
            if (!saveInFlight.compareAndSet(false, true)) return
            onSavingChanged(true)
            val extraMap = LinkedHashMap<String, List<String>>()
            extraTagList.forEach { entry ->
                val k = entry.key.trim().uppercase()
                val vals = entry.value.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                if (k.isNotEmpty() && vals.isNotEmpty()) extraMap[k] = vals
            }
            val fields = AudioTagEditor.EditableFields(
                title = title.trim().ifEmpty { null },
                artist = artist.trim().ifEmpty { null },
                album = album.trim().ifEmpty { null },
                albumArtist = albumArtist.trim().ifEmpty { null },
                genre = genre.trim().ifEmpty { null },
                year = year.trim().toIntOrNull(),
                trackNumber = trackNumber.trim().toIntOrNull(),
                trackTotal = trackTotal.trim().toIntOrNull(),
                discNumber = discNumber.trim().toIntOrNull(),
                discTotal = discTotal.trim().toIntOrNull(),
                composer = composer.trim().ifEmpty { null },
                lyricist = lyricist.trim().ifEmpty { null },
                bpm = bpm.trim().toIntOrNull(),
                label = label.trim().ifEmpty { null },
                copyright = copyright.trim().ifEmpty { null },
                comment = comment.trim().ifEmpty { null },
                lyrics = lyrics.ifBlank { null },
                extraTags = extraMap
            )
            scope.launch {
                try {
                    AudioMetadataEditController.saveEdit(context, session, fields, coverAction)
                    withContext(Dispatchers.Main) {
                        val msg = if (session.isRemote) "已保存，正在后台同步到服务器" else "已保存"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        onSaved()
                    }
                } catch (needPerm: yos.music.player.code.NeedMediaWritePermissionException) {
                    withContext(Dispatchers.Main) {
                        saveInFlight.set(false)
                        pendingRetrySave = { performSave() }
                        runCatching {
                            writePermissionLauncher.launch(
                                androidx.activity.result.IntentSenderRequest.Builder(needPerm.intentSender).build()
                            )
                        }.onFailure {
                            pendingRetrySave = null
                            onSavingChanged(false)
                            Toast.makeText(context, "无法拉起系统写入授权弹窗", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        saveInFlight.set(false)
                        onSavingChanged(false)
                        Toast.makeText(context, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        onRegisterSave { performSave() }
    }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { pickedUri ->
        if (pickedUri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val resized = runCatching { resizeCoverFromUri(context, pickedUri) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (resized != null && resized.isNotEmpty()) {
                    coverAction = AudioTagEditor.CoverAction.Replace(resized, "image/jpeg")
                } else {
                    Toast.makeText(context, "图片读取或压缩失败，请选择其他图片", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val lyricsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pickedUri ->
        if (pickedUri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val maxBytes = 2 * 1024 * 1024 // 限制最大 2MB，防止误选超大文件导致 OOM
            var tooLarge = false
            val text = runCatching {
                context.contentResolver.openInputStream(pickedUri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            tooLarge = true
                            return@use null
                        }
                        out.write(buf, 0, n)
                    }
                    LyricsTextDecoder.decode(out.toByteArray())
                }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                when {
                    tooLarge -> Toast.makeText(context, "歌词文件过大（超过 2MB）", Toast.LENGTH_SHORT).show()
                    !text.isNullOrBlank() -> {
                        lyrics = text
                        Toast.makeText(context, "已导入歌词", Toast.LENGTH_SHORT).show()
                    }
                    else -> Toast.makeText(context, "未能读取歌词内容", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // 固定顶部分段 Tab 栏
        Row(
            Modifier.fillMaxWidth()
                .clip(YosRoundedCornerShape(10.dp))
                .background((Color.Black withNight Color.White).copy(alpha = 0.06f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            EditTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Box(
                    Modifier.weight(1f).height(34.dp)
                        .clip(YosRoundedCornerShape(8.dp))
                        .background(if (selected) (Color.White withNight Color(0xFF3A3A3E)) else Color.Transparent)
                        .clickable { activeTab = tab },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.alpha(if (selected) 1f else 0.6f)
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 可滚动主体内容（底部留白避开迷你播放条与导航栏）
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 128.dp)
        ) {
            when (activeTab) {
                EditTab.Basic -> {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(72.dp).clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.onSecondary)
                                .clickable {
                                    runCatching {
                                        coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    }.onFailure {
                                        Toast.makeText(context, "未找到可用的图片选择器", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (previewBitmap != null) {
                                Image(
                                    bitmap = previewBitmap.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(72.dp)
                                )
                            } else {
                                Text("无封面", fontSize = 11.sp, modifier = Modifier.alpha(0.5f))
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(coverDesc, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.6f))
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallActionChip("更换封面") {
                                    runCatching {
                                        coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    }.onFailure {
                                        Toast.makeText(context, "未找到可用的图片选择器", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                if (previewBitmap != null) {
                                    SmallActionChip("清除封面") {
                                        coverAction = AudioTagEditor.CoverAction.Clear
                                    }
                                }
                            }
                        }
                    }

                    Column {
                        YosDialogTextField(title, { title = it }, placeholder = "标题", position = YosDialogFieldPosition.First)
                        YosDialogTextField(artist, { artist = it }, placeholder = "艺术家", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(album, { album = it }, placeholder = "专辑", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(albumArtist, { albumArtist = it }, placeholder = "专辑艺人", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(genre, { genre = it }, placeholder = "流派", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(
                            year, { year = it }, placeholder = "年份（如 2024）",
                            position = YosDialogFieldPosition.Middle,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        YosDialogTextField(composer, { composer = it }, placeholder = "作曲", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(lyricist, { lyricist = it }, placeholder = "作词", position = YosDialogFieldPosition.Middle)
                        Row(Modifier.fillMaxWidth()) {
                            YosDialogTextField(
                                trackNumber, { trackNumber = it }, placeholder = "音轨号",
                                modifier = Modifier.weight(1f),
                                position = YosDialogFieldPosition.Middle,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            YosDialogTextField(
                                trackTotal, { trackTotal = it }, placeholder = "总轨数",
                                modifier = Modifier.weight(1f),
                                position = YosDialogFieldPosition.Middle,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                        }
                        Row(Modifier.fillMaxWidth()) {
                            YosDialogTextField(
                                discNumber, { discNumber = it }, placeholder = "碟号",
                                modifier = Modifier.weight(1f),
                                position = YosDialogFieldPosition.Middle,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            YosDialogTextField(
                                discTotal, { discTotal = it }, placeholder = "总碟数",
                                modifier = Modifier.weight(1f),
                                position = YosDialogFieldPosition.Middle,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                        }
                        YosDialogTextField(
                            bpm, { bpm = it }, placeholder = "BPM",
                            position = YosDialogFieldPosition.Middle,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        YosDialogTextField(label, { label = it }, placeholder = "唱片公司 / 厂牌", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(copyright, { copyright = it }, placeholder = "版权信息", position = YosDialogFieldPosition.Middle)
                        YosDialogTextField(
                            comment, { comment = it }, placeholder = "备注",
                            position = YosDialogFieldPosition.Last,
                            singleLine = false
                        )
                    }
                }

                EditTab.Lyrics -> {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SmallActionChip("-0.5s") {
                            lyrics = AudioTagEditor.shiftLrcTimestamps(lyrics, -500L)
                        }
                        SmallActionChip("+0.5s") {
                            lyrics = AudioTagEditor.shiftLrcTimestamps(lyrics, 500L)
                        }
                        SmallActionChip("导入文件") {
                            runCatching {
                                lyricsPicker.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                            }.onFailure {
                                Toast.makeText(context, "未找到可用的文件选择器", Toast.LENGTH_SHORT).show()
                            }
                        }
                        if (lyrics.isNotEmpty()) {
                            SmallActionChip("清空") { lyrics = "" }
                        }
                    }
                    YosDialogTextField(
                        value = lyrics,
                        onValueChange = { lyrics = it },
                        placeholder = "在此编辑内嵌歌词（支持纯文本或 [00:12.34] LRC 时间轴）",
                        modifier = Modifier.heightIn(min = 380.dp),
                        position = YosDialogFieldPosition.Single,
                        singleLine = false
                    )
                    Spacer(Modifier.height(8.dp))
                    val lineCount = if (lyrics.isBlank()) 0 else lyrics.lines().size
                    Text(
                        "内嵌歌词写入音频文件本身 · 当前 $lineCount 行 / ${lyrics.length} 字",
                        fontSize = 12.sp,
                        modifier = Modifier.alpha(0.5f)
                    )
                }

                EditTab.Advanced -> {
                    Column(
                        Modifier.fillMaxWidth().clip(YosRoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.onSecondary).padding(14.dp)
                    ) {
                        Text("音频技术信息", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        val srText = if (tech.sampleRateHz > 0) String.format(Locale.US, "%.1f kHz", tech.sampleRateHz / 1000f) else "未知"
                        val brText = if (tech.bitrateKbps > 0) "${tech.bitrateKbps} kbps" else "未知"
                        val chText = when (tech.channels) {
                            1 -> "单声道"
                            2 -> "立体声"
                            0 -> "未知"
                            else -> "${tech.channels} 声道"
                        }
                        Text(
                            "${tech.format} · ${formatBytes(tech.fileSizeBytes)} · $srText · $brText · $chText",
                            fontSize = 13.sp,
                            modifier = Modifier.alpha(0.65f)
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        "扩展 / 自定义原始标签（保留未触碰的 ReplayGain、ISRC 等字段）",
                        fontSize = 12.sp,
                        modifier = Modifier.alpha(0.6f).padding(bottom = 8.dp)
                    )

                    if (extraTagList.isEmpty()) {
                        Text("当前文件没有额外的扩展标签", fontSize = 13.sp, modifier = Modifier.alpha(0.45f).padding(bottom = 12.dp))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            extraTagList.forEach { entry ->
                                androidx.compose.runtime.key(entry.id) {
                                    Column(
                                        Modifier.fillMaxWidth().clip(YosRoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.onSecondary)
                                            .padding(10.dp)
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(entry.key, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.alpha(0.75f))
                                            Text(
                                                "删除",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.clickable {
                                                    extraTagList.removeAll { it.id == entry.id }
                                                }
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(YosRoundedCornerShape(12.dp))
                                                .border(
                                                    width = 0.5.dp,
                                                    color = (Color.Black withNight Color.White).copy(alpha = 0.12f),
                                                    shape = YosRoundedCornerShape(12.dp)
                                                )
                                        ) {
                                            YosDialogTextField(
                                                value = entry.value,
                                                onValueChange = { newVal ->
                                                    val pos = extraTagList.indexOfFirst { it.id == entry.id }
                                                    if (pos >= 0) extraTagList[pos] = extraTagList[pos].copy(value = newVal)
                                                },
                                                placeholder = "值（多个值用 ; 分隔）",
                                                position = YosDialogFieldPosition.Single
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    Column {
                        YosDialogTextField(newTagKey, { newTagKey = it }, placeholder = "新标签键（如 MOOD / ISRC）", position = YosDialogFieldPosition.First)
                        YosDialogTextField(newTagValue, { newTagValue = it }, placeholder = "新标签值", position = YosDialogFieldPosition.Last)
                    }
                    Spacer(Modifier.height(8.dp))
                    SmallActionChip("添加自定义标签") {
                        val k = newTagKey.trim().uppercase()
                        val v = newTagValue.trim()
                        if (k.isEmpty() || v.isEmpty()) {
                            Toast.makeText(context, "请输入标签键和值", Toast.LENGTH_SHORT).show()
                        } else if (k in AudioTagEditor.STANDARD_KEYS) {
                            Toast.makeText(context, "「$k」属于标准字段，请在基本信息或歌词页编辑", Toast.LENGTH_SHORT).show()
                        } else {
                            val existingIdx = extraTagList.indexOfFirst { it.key.equals(k, ignoreCase = true) }
                            if (existingIdx >= 0) {
                                extraTagList[existingIdx] = extraTagList[existingIdx].copy(value = v)
                            } else {
                                extraTagList.add(ExtraTagEntry(nextTagId++, k, v))
                            }
                            newTagKey = ""
                            newTagValue = ""
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallActionChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(8.dp))
            .background((Color.Black withNight Color.White).copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 12.sp)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    return when {
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

private fun decodeSampledBitmap(bytes: ByteArray, maxSize: Int): Bitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    var sample = 1
    while (opts.outWidth / sample > maxSize * 2 || opts.outHeight / sample > maxSize * 2) {
        sample *= 2
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

/** 两阶段降采样读取并压缩封面：避免 48MP+ 原图全量解码触发 OOM，以及极端宽高比截断为 0 崩掉 */
private fun resizeCoverFromUri(
    context: android.content.Context,
    uri: android.net.Uri,
    maxDimension: Int = 1200
): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val rawW = bounds.outWidth
    val rawH = bounds.outHeight
    if (rawW <= 0 || rawH <= 0) return null

    var sample = 1
    while (rawW / (sample * 2) >= maxDimension && rawH / (sample * 2) >= maxDimension) {
        sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, decodeOpts)
    } ?: return null

    var scaled: Bitmap? = null
    return try {
        val scale = maxDimension.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1)
        val target = if (scale < 1f) {
            val w = (decoded.width * scale).toInt().coerceAtLeast(1)
            val h = (decoded.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, w, h, true).also { scaled = it }
        } else decoded
        val out = java.io.ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, 90, out)
        out.toByteArray()
    } finally {
        if (scaled != null && scaled !== decoded) scaled?.recycle()
        decoded.recycle()
    }
}
