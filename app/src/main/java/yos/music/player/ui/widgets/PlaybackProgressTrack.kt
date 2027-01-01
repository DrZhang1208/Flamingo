package yos.music.player.ui.widgets

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import yos.music.liquidglass.addSuperellipseRoundRect

private val playbackTrackPath = Path()

// buffered 默认 1f：音量条等场景不需要缓冲层，视觉与原来完全一致
internal fun DrawScope.drawPlaybackProgress(progress: Float, barHeightPx: Float, buffered: Float = 1f) {
    val fraction = progress.coerceIn(0f, 1f)
    // 已缓冲永远不少于已播放（缓冲百分比短暂滞后于播放位置时，不倒退遮住播放填充）
    val bufferedFraction = buffered.coerceIn(0f, 1f).coerceAtLeast(fraction)
    val barHeight = barHeightPx.coerceAtLeast(1f).coerceAtMost(size.height)
    val top = (size.height - barHeight) / 2f
    val bottom = top + barHeight
    // 统一采用超椭圆平滑胶囊（Impeller / Apple RSuperellipse 在半径=条高一半时严格无尖点）
    val radiusPx = barHeight / 2f
    // 未播轨道 0.3 白；已缓冲层叠加 0.22 白（与轨道合成等效 ~0.45 白）；已播填充纯白。
    // 不加坡口辉光（条身上下泛光观感差）。缓冲层保持克制，既能看清已缓存进度，又不抢已播进度的视觉层次。
    // 音量条复用此函数，buffered 保持默认 1f 时缓冲层与已播填充重合，不产生额外绘制层的视觉差异。
    playbackTrackPath.reset()
    playbackTrackPath.addSuperellipseRoundRect(Rect(0f, top, size.width, bottom), radiusPx)
    drawPath(playbackTrackPath, color = Color.White.copy(alpha = 0.3f))
    // Map progress between the end-cap centres. Zero progress stays circular;
    // the fill grows continuously without a squeezed cap or an early plateau.
    val diameter = barHeight.coerceAtMost(size.width)
    if (bufferedFraction > fraction) {
        val bufferedWidth = diameter + (size.width - diameter) * bufferedFraction
        playbackTrackPath.reset()
        playbackTrackPath.addSuperellipseRoundRect(Rect(0f, top, bufferedWidth, bottom), radiusPx)
        drawPath(playbackTrackPath, color = Color.White.copy(alpha = 0.22f))
    }
    val width = diameter + (size.width - diameter) * fraction
    playbackTrackPath.reset()
    playbackTrackPath.addSuperellipseRoundRect(Rect(0f, top, width, bottom), radiusPx)
    drawPath(playbackTrackPath, color = Color.White)
}
