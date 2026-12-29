package yos.music.player.ui.widgets.basic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import yos.music.player.R
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight

@Composable
fun SearchTextField(
    text: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val outline by animateColorAsState(
        if (focused) colors.primary.copy(alpha = 0.50f) else Color.Transparent, label = "FilterFocus"
    )
    val secondary = colors.onSurfaceVariant
    BasicTextField(
        value = text,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = colors.onBackground, fontSize = 16.sp, lineHeight = 22.sp),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp)
            .background(colors.surfaceVariant, CircleShape).border(1.dp, outline, CircleShape),
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { editor ->
            Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_uitabbar_search), null, Modifier.size(21.dp), tint = secondary)
                Box(Modifier.weight(1f).padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
                    contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(placeholder, fontSize = 16.sp, lineHeight = 22.sp,
                        color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    editor()
                }
                if (text.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.Cancel, stringResource(R.string.search_clear), Modifier.size(20.dp),
                            tint = secondary)
                    }
                } else Spacer(Modifier.size(14.dp))
            }
        }
    )
}

/** 相邻输入框的组内位置：决定外沿圆角与分割线归属 */
enum class YosDialogFieldPosition { Single, First, Middle, Last }

/**
 * 弹窗输入框：iOS 表单单元格风格——纯白底、外沿 0.5dp 细线，相邻字段
 * 以 [YosDialogFieldPosition] 拼成一组（首字段上圆角、末字段下圆角、
 * 中间收方，交界处的描边叠出细分隔线）。
 */
@Composable
fun YosDialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    position: YosDialogFieldPosition = YosDialogFieldPosition.Single,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = remember(position) {
        when (position) {
            YosDialogFieldPosition.Single -> YosRoundedCornerShape(12.dp)
            YosDialogFieldPosition.First -> YosRoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
            YosDialogFieldPosition.Middle -> YosRoundedCornerShape(0.dp)
            YosDialogFieldPosition.Last -> YosRoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
        }
    }
    val fieldBackground = Color.White withNight Color(0xFF2C2C30)
    val hairline = (Color.Black withNight Color.White).copy(alpha = 0.15f)
    val fixedLineHeight = 22.sp
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = TextStyle(
            color = Color.Black withNight Color.White,
            fontSize = 16.sp,
            lineHeight = fixedLineHeight
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        interactionSource = interactionSource,
        modifier = modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(fieldBackground, shape)
            ) {
                // 单行输入框固定 48dp 高度，确保空态/英文/中文下高度与基线完全一致；
                // 多行输入框保持 48dp 最小高度，避免空态塌陷同时允许内容自然换行。
                val contentModifier = if (singleLine) {
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 14.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 13.dp)
                }
                Box(
                    modifier = contentModifier,
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 15.sp,
                            lineHeight = fixedLineHeight,
                            color = (Color.Black withNight Color.White).copy(alpha = 0.4f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    inner()
                }
                // 相邻字段间只以横向细线分割，不带外框。
                // 分割线画在未缩进的外层，直接全宽；不能用负 padding 抵消
                // 内层缩进（Compose padding 不接受负值，会直接崩溃）。
                if (position == YosDialogFieldPosition.First || position == YosDialogFieldPosition.Middle) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(hairline)
                    )
                }
            }
        }
    )
}
