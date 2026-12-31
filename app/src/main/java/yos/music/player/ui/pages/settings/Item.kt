package yos.music.player.ui.pages.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import io.github.alexzhirkevich.cupertino.CupertinoSliderColors
import io.github.alexzhirkevich.cupertino.CupertinoSliderDefaults
import io.github.alexzhirkevich.cupertino.CupertinoSwitch
import io.github.alexzhirkevich.cupertino.CupertinoSwitchDefaults
import yos.music.player.R
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.widgets.basic.LocalPageContainerColor

@Composable
fun SettingsExpandableSection(
    visible: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun SelectItem(
    enabled: Boolean = true,
    title: String,
    desc: String? = null,
    items: List<String>,
    onValueChange: (String) -> Unit,
    value: String
) {
    val available = enabled && items.isNotEmpty()
    var expanded by rememberSaveable(available) { mutableStateOf(false) }
    val shown = available && expanded
    Column(Modifier.fillMaxWidth()) {
        DefaultItem(enabled = available, title = title, desc = desc, onClick = { expanded = !expanded }) {
            val rotation by animateFloatAsState(if (shown) 90f else 0f, label = "settingDisclosure")
            Text(value, fontSize = 15.sp, lineHeight = 20.sp,
                modifier = Modifier.widthIn(max = 138.dp),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (shown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            SettingsChevron(Modifier.graphicsLayer { rotationZ = rotation })
        }
        SettingsExpandableSection(visible = shown) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                items.forEach { choice ->
                    key(choice) {
                        // The options stay composed during the collapse animation.
                        SelectObjectItem(choice, selected = choice == value, enabled = shown) {
                            expanded = false
                            onValueChange(choice)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectObjectItem(content: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .then(if (selected) Modifier.background(palette.primary.copy(alpha = 0.09f)) else Modifier)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp).padding(start = 28.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(content, modifier = Modifier.weight(1f), fontSize = 16.sp, lineHeight = 21.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.primary else palette.onSurface)
        if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(21.dp), tint = palette.primary)
    }
}

@Composable
internal fun SettingsChevron(modifier: Modifier = Modifier) {
    Icon(painterResource(R.drawable.ic_action_next), contentDescription = null,
        modifier = modifier.height(12.dp),
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
}

@Composable
fun LabelItem(
    enabled: Boolean = true,
    title: String,
    desc: String? = null,
    superLink: Boolean = false,
    onClick: (() -> Unit)?
) = DefaultItem(enabled = enabled, title = title, titleHighLight = superLink, desc = desc, onClick = onClick) {
    if (!superLink && onClick != null) SettingsChevron()
}

@Composable
internal fun SettingsSwitch(
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = MaterialTheme.colorScheme
    CupertinoSwitch(
        checked = checked,
        enabled = enabled,
        onCheckedChange = { if (enabled) onCheckedChange(it) },
        modifier = modifier.height(28.dp),
        colors = CupertinoSwitchDefaults.colors(
            checkedTrackColor = palette.primary,
            uncheckedTrackColor = palette.onSurface.copy(alpha = 0.19f)
        )
    )
}

@Composable
internal fun themedCupertinoSliderColors(): CupertinoSliderColors {
    val palette = MaterialTheme.colorScheme
    return CupertinoSliderDefaults.colors(
        thumbColor = Color.White,
        activeTrackColor = palette.primary,
        inactiveTrackColor = palette.onSurface.copy(alpha = 0.16f),
        disabledActiveTrackColor = palette.primary.copy(alpha = 0.38f),
        disabledInactiveTrackColor = palette.onSurface.copy(alpha = 0.08f)
    )
}

@Composable
fun SwitchItem(
    enabled: Boolean = true,
    title: String,
    desc: String? = null,
    onClick: (() -> Unit)?,
    checkedLambda: () -> Boolean
) {
    val context = LocalContext.current
    val checked = checkedLambda()
    val available = enabled && onClick != null
    val toggle: (Boolean) -> Unit = {
        if (available && it != checked) {
            Vibrator.click(context)
            onClick()
        }
    }
    SettingsItemRow(
        modifier = Modifier.toggleable(checked, enabled = available, role = Role.Switch, onValueChange = toggle),
        enabled = available, title = title, desc = desc
    ) {
        // The row exposes a single switch to accessibility and keyboard users.
        SettingsSwitch(checked, Modifier.clearAndSetSemantics {}, enabled = available, onCheckedChange = toggle)
    }
}

@Composable
fun DefaultItem(
    enabled: Boolean = true,
    title: String,
    titleHighLight: Boolean = false,
    desc: String? = null,
    onClick: (() -> Unit)?,
    backIcon: (@Composable () -> Unit)? = null
) {
    SettingsItemRow(
        modifier = if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, onClick = onClick),
        enabled = enabled, title = title, desc = desc, highlighted = titleHighLight,
        trailing = backIcon
    )
}

@Composable
private fun SettingsItemRow(
    modifier: Modifier,
    enabled: Boolean,
    title: String,
    desc: String?,
    highlighted: Boolean = false,
    trailing: (@Composable () -> Unit)?
) {
    val palette = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, lineHeight = 22.sp,
                color = when {
                    !enabled -> palette.onSurface.copy(alpha = 0.45f)
                    highlighted -> palette.primary
                    else -> palette.onSurface
                })
            if (!desc.isNullOrEmpty()) {
                Text(desc, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 3.dp),
                    color = if (enabled) palette.onSurfaceVariant else palette.onSurface.copy(alpha = 0.45f))
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier) = Spacer(
    modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
)

@Composable
fun GroupSpacer(modifier: Modifier = Modifier) = Spacer(modifier.height(22.dp))

@Composable
fun GroupSpacerMedium(modifier: Modifier = Modifier) = Spacer(modifier.height(16.dp))

@Composable
fun ListHeader(content: String) {
    Text(content, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
            .semantics { heading() })
}

@Composable
internal fun ListHint(content: String) {
    Text(content, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 6.dp))
}

@Composable
fun SettingBackground(content: @Composable BoxScope.() -> Unit) {
    val containerColor = MaterialTheme.colorScheme.secondary
    CompositionLocalProvider(LocalPageContainerColor provides containerColor) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(color = containerColor),
            content = content
        )
    }
}

/**
 * 横屏分栏内嵌页面有自定义返回（右栏退栈）时优先调用，
 * 否则按导航栈返回。不能在参数位写 elvis（会推断成 Any 导致编译错）。
 */
fun NavController.backOr(onBack: (() -> Unit)?) {
    if (onBack != null) onBack() else safePopBackStack()
}
