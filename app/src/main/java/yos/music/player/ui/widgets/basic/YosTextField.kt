package yos.music.player.ui.widgets.basic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import yos.music.liquidglass.SmoothPillShape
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
            .background(colors.surfaceVariant, SmoothPillShape).border(1.dp, outline, SmoothPillShape),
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

/** 标题和提示都放在编辑器的装饰区内，点击整行即可聚焦。 */
@Composable
fun YosDialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    position: YosDialogFieldPosition = YosDialogFieldPosition.Single,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    hint: String = "",
    enabled: Boolean = true,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    val shape = remember(position) {
        when (position) {
            YosDialogFieldPosition.Single -> YosRoundedCornerShape(18.dp)
            YosDialogFieldPosition.First -> YosRoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
            YosDialogFieldPosition.Middle -> RectangleShape
            YosDialogFieldPosition.Last -> YosRoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
        }
    }
    val fieldBackground = Color.White withNight Color(0xFF2C2C30)
    val ink = Color.Black withNight Color.White
    val textColor = ink.copy(alpha = if (enabled) 1f else 0.45f)
    val style = TextStyle(
        color = textColor,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        textAlign = if (singleLine) TextAlign.End else TextAlign.Start
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.fillMaxWidth().background(fieldBackground, shape),
        decorationBox = { inner ->
            val editor: @Composable (Modifier) -> Unit = { editorModifier ->
                // 将可用宽度传给 inner，短文本及光标也能贴齐右端。
                Box(
                    modifier = editorModifier,
                    contentAlignment = if (singleLine) Alignment.CenterEnd else Alignment.TopStart,
                    propagateMinConstraints = true
                ) {
                    if (value.isEmpty() && hint.isNotEmpty()) {
                        Text(
                            text = hint,
                            style = style,
                            color = ink.copy(alpha = if (enabled) 0.48f else 0.34f),
                            maxLines = if (singleLine) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    inner()
                }
            }
            Box(Modifier.fillMaxWidth()) {
                if (singleLine) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .padding(start = 16.dp, end = if (trailingIcon == null) 16.dp else 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, color = textColor, fontSize = 16.sp, lineHeight = 22.sp)
                        Spacer(Modifier.size(8.dp))
                        editor(Modifier.weight(1f))
                        trailingIcon?.invoke()
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = textColor, fontSize = 16.sp, lineHeight = 22.sp,
                                modifier = Modifier.weight(1f))
                            trailingIcon?.invoke()
                        }
                        Spacer(Modifier.height(8.dp))
                        editor(Modifier.fillMaxWidth())
                    }
                }
                if (position == YosDialogFieldPosition.First || position == YosDialogFieldPosition.Middle) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp)
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(ink.copy(alpha = 0.15f))
                    )
                }
            }
        }
    )
}
