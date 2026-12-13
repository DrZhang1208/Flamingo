package yos.music.player.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/**
 * 横屏挖孔/刘海的对称安全边距（竖屏为 0）。
 *
 * 不挂在 AnimatedNavHost 整体 padding 上——那会把页面自身背景推离右缘，
 * 露出主 Surface 的纯白底（视觉上一条白带）。由右缘内容元素自行消费：
 * 页头右上按钮、搜索框、播放/随机按钮、列表行菜单、专辑/艺人列表、
 * 设置项等。横向滚动区块不消费，保持全宽完整显示；条目内的菜单按钮
 * 消费它，保证不停在挖孔下方。
 */
val LocalLandscapeEndInset = staticCompositionLocalOf { 0.dp }

/**
 * 当前内容是否渲染在设置页横屏右侧详情栏内。
 * 栏内页面的 Title 列表整体加右边距（顶栏背景仍全宽），
 * 而非逐行元素缩进——右栏选项行、分隔线、悬停面整体让位。
 */
val LocalSettingsDetailPane = staticCompositionLocalOf { false }

/**
 * 设置右栏详情页列表的整体右边距值（在覆盖组件级让位之前捕获的真实值）。
 * 右栏内 LocalLandscapeEndInset 被覆盖为 0（避免栏内页面如文件夹歌曲列表的
 * 搜索框/按钮/菜单按钮与列表整体让位叠加成双层），列表让位改读本值。
 */
val LocalSettingsDetailEndInset = staticCompositionLocalOf { 0.dp }

/**
 * 设置横屏右栏的返回动作：栈中存在上层页面时为 popPane；
 * 无上层（一级子页）时为 null——Title 顶栏据此隐藏返回按钮，
 * 不再落回 navController.popBackStack()（会跳出设置页到其它 tab）。
 */
val LocalSettingsPaneBack = staticCompositionLocalOf<(() -> Unit)?> { null }
