package yos.music.player.ui.widgets.basic

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import yos.music.player.dockEase
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassDock
import yos.music.player.ui.theme.isFlamingoInDarkMode

@Stable
data class NavItem(val label: String, val iconResId: Int)

/** 横屏侧栏宽度 */
val SideNavigatorWidth = 132.dp

/** 底部 tab 栏向上扩展的透明触控高度：
 *  迷你播放条收起后与 tab 栏之间有一条 ~10px 的缝隙，两层都不消费触摸，
 *  点击会穿透命中列表内容。把 tab 的命中区域向上延伸同等范围，
 *  视觉不变（透明），只是让这层缝隙的点击落在 tab 切换上。 */
val TabTouchExtensionPx = 12.dp

/**
 * 横屏侧栏导航：与底栏同源的导航项竖排在左侧，
 * 视觉与底栏一致（30dp 图标 + 12sp Medium 文字，选中珊瑚红）。
 * contentStartInset：横屏挖孔让位——栏背景保持从屏幕左缘开始的原样式，
 * 仅图标+文字缩进，避开摄像头开孔。
 */
@Composable
fun SideNavigator(
    nowLabel: () -> String,
    onLabelChange: (String) -> Unit,
    items: List<NavItem>,
    modifier: Modifier,
    contentStartInset: Dp = 0.dp
) {
    Column(
        modifier
            .fillMaxHeight()
            // 栏宽随让位增长：文字可用宽度与原样式一致，不换行
            .width(SideNavigatorWidth + contentStartInset),
        verticalArrangement = Arrangement.Center
    ) {
        items.forEach { item ->
            SideNavigatorItem(item, nowLabel, onLabelChange, contentStartInset, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun SideNavigatorItem(
    item: NavItem,
    nowLabel: () -> String,
    onLabelChange: (String) -> Unit,
    contentStartInset: Dp,
    modifier: Modifier
) =
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onLabelChange(item.label)
            }
            // 让位缩进只加 inset 本身：图标自带的 24dp 起始内边距保留，
            // 避免双重 padding 把文字挤出栏宽；点击热区仍是整行
            .padding(start = contentStartInset)
    ) {
        val color = animateColorAsState(if (nowLabel() == item.label) MaterialTheme.colorScheme.primary else Color.Gray)

        Icon(
            painterResource(item.iconResId),
            contentDescription = null,
            tint = color.value,
            modifier = Modifier
                .padding(start = 24.dp)
                .size(26.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            item.label,
            color = color.value,
            fontSize = 16.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            fontWeight = FontWeight.Medium
        )
    }

@Composable
fun BottomNavigator(
    nowLabel: () -> String,
    onLabelChange: (String) -> Unit,
    items: List<NavItem>,
    modifier: Modifier
) {
    // 显式求和：windowInsetsBottomHeight 总高=inset 本身（手势导航下仅几十像素，内容被压没）
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier
            .fillMaxWidth()
            .height(navBottom + 64.dp)
        //.background(Color.White withNight Color.Black)
    ) {
        /*Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(0.08f)
                .height(1.6.dp)
                .background(Color.Black withNight Color.White)
        )*/
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            items.forEach { item ->
                NavigatorItem(item, nowLabel, onLabelChange)
            }
        }
        // 触控扩展层：与上方 Row 等宽等分，点击等效于点击对应 tab。
        // 用负 offset 把自身移到 Box 边界之外：Box 视觉高度与内部布局完全不变，
        // 仅这条透明层向上探出，堵住迷你条与 tab 栏之间的穿透缝隙。
        // 后声明的兄弟位于轴测上层，可拦截触控；无任何绘制内容。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TabTouchExtensionPx)
                .offset(y = -TabTouchExtensionPx)
        ) {
            items.forEach { item ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onLabelChange(item.label)
                        }
                )
            }
        }
    }
}

@Composable
fun RowScope.NavigatorItem(
    item: NavItem,
    nowLabel: () -> String,
    onLabelChange: (String) -> Unit
) =
    Column(
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxHeight()
            .weight(1f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = /*ripple(bounded = true, radius = 68.dp)*/ null
            ) {
                onLabelChange(item.label)
            }
    ) {
        val color = animateColorAsState(if (nowLabel() == item.label) MaterialTheme.colorScheme.primary else Color.Gray)

        Icon(
            painterResource(item.iconResId),
            contentDescription = null,
            tint = color.value,
            modifier = Modifier
                .size(30.dp)
                .padding(bottom = 0.dp)
        )
        Text(
            item.label,
            color = color.value,
            fontSize = 12.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }

/**
 * Floating iOS 26/27-style Liquid Glass Bottom Dock (ported from prism_ui NavigationDock).
 * Renders a refracting glass pill with an interactive sliding raised-glass lens.
 */
@Composable
fun LiquidGlassBottomDock(
    nowLabel: () -> String,
    onLabelChange: (String) -> Unit,
    items: List<NavItem>,
    backdrop: LiquidGlassBackdropState?,
    modifier: Modifier = Modifier,
    height: Dp,
    collapse: Float,
    compactLabel: String,
    onExpand: () -> Unit
) {
    val isDark = isFlamingoInDarkMode()
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
    val activeColor = MaterialTheme.colorScheme.primary
    val currentLabel = nowLabel()
    val selectedIndex = remember(items, currentLabel) {
        items.indexOfFirst { it.label == currentLabel }.coerceAtLeast(0)
    }
    val inactiveColor = if (isDark) Color(0xFFC4C4CC) else Color(0xFF424248)

    val folded = collapse > 0.01f
    val interaction = remember { MutableInteractionSource() }
    val compactModifier = if (folded) Modifier
        .clickable(interactionSource = interaction, indication = null, onClick = onExpand)
        .clearAndSetSemantics {
            contentDescription = compactLabel
            onClick { onExpand(); true }
        } else Modifier
    Box(modifier.then(compactModifier), contentAlignment = Alignment.Center) {
        LiquidGlassDock(
            itemCount = items.size,
            selectedIndex = selectedIndex,
            onSelect = { idx ->
                items.getOrNull(idx)?.let { onLabelChange(it.label) }
            },
            backdrop = backdrop,
            isDark = isDark,
            dockHeight = height,
            collapse = collapse,
            barPadding = 4.dp,
            surfaceContainer = surfaceContainer,
            activeColor = activeColor,
            modifier = Modifier.fillMaxWidth()
        ) { index, selected ->
            val item = items[index]
            // Preserve the same glyph, lens and measured label throughout. Its
            // centre travels to the middle of the pill as the caption dissolves.
            val fade = dockEase(collapse / 0.54f)
            Column(
                modifier = Modifier.graphicsLayer { alpha = if (selected) 1f else 1f - fade },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    painter = painterResource(item.iconResId),
                    contentDescription = item.label,
                    tint = inactiveColor,
                    modifier = Modifier.size(24.dp).graphicsLayer {
                        translationY = 6.5.dp.toPx() * fade
                        scaleX = 1f + 0.25f * collapse
                        scaleY = scaleX
                    }
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = item.label,
                    color = inactiveColor,
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.height(12.dp).graphicsLayer { alpha = 1f - fade }
                )
            }
        }
    }
}
