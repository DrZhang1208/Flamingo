package yos.music.player.ui.widgets

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

// buffered 默认 1f：音量条等场景不需要缓冲层，视觉与原来完全一致
internal fun DrawScope.drawPlaybackProgress(progress: Float, barHeightPx: Float, buffered: Float = 1f) {
    val fraction = progress.coerceIn(0f, 1f)
    // 已缓冲永远不少于已播放（缓冲百分比短暂滞后于播放位置时，不倒退遮住播放填充）
    val bufferedFraction = buffered.coerceIn(0f, 1f).coerceAtLeast(fraction)
    val barHeight = barHeightPx.coerceAtLeast(1f).coerceAtMost(size.height)
    val top = (size.height - barHeight) / 2f
    // 胶囊两端用标准圆弧（半径=条高一半）：半圆本身曲率恒定、处处光滑，不需要再套
    // squircle 连续曲率公式——squircle 是给「圆角小于边长一半、两段弧之间还有直线
    // 过渡」的方角卡片用的；套在胶囊这种首尾正好拼成整圆的退化形状上，两条弧在
    // 中点衔接处反而会出现尖点。半圆弧端 + CornerRadius 就是这里真正平滑的画法。
    val corners = CornerRadius(barHeight / 2f)
    // 未播轨道 0.3 白；已缓冲层叠加 0.22 白（与轨道合成等效 ~0.45 白）；已播填充纯白。
    // 不加坡口辉光（条身上下泛光观感差）。缓冲层保持克制，既能看清已缓存进度，又不抢已播进度的视觉层次。
    // 音量条复用此函数，buffered 保持默认 1f 时缓冲层与已播填充重合，不产生额外绘制层的视觉差异。
    drawRoundRect(Color.White.copy(alpha = 0.3f), topLeft = Offset(0f, top),
        size = Size(size.width, barHeight), cornerRadius = corners)
    // Map progress between the end-cap centres. Zero progress stays circular;
    // the fill grows continuously without a squeezed cap or an early plateau.
    val diameter = barHeight.coerceAtMost(size.width)
    if (bufferedFraction > fraction) {
        val bufferedWidth = diameter + (size.width - diameter) * bufferedFraction
        drawRoundRect(Color.White.copy(alpha = 0.22f), topLeft = Offset(0f, top),
            size = Size(bufferedWidth, barHeight), cornerRadius = corners)
    }
    val width = diameter + (size.width - diameter) * fraction
    drawRoundRect(Color.White, topLeft = Offset(0f, top),
        size = Size(width, barHeight), cornerRadius = corners)
}
