package yos.music.player.ui.pages.settings.remote

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.ServerConfig
import yos.music.player.data.remote.ServerType
import yos.music.player.data.remote.displayLabel
import yos.music.player.ui.pages.settings.SwitchItem
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.DialogDismissAction
import yos.music.player.ui.widgets.basic.DialogHeaderButton
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.OptionDialogPage
import yos.music.player.ui.widgets.basic.YosDialogFieldPosition
import yos.music.player.ui.widgets.basic.YosDialogTextField

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerDialog(
    type: ServerType,
    initial: ServerConfig? = null,
    onDismiss: () -> Unit,
    onSaved: (ServerConfig) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var form by remember(type, initial) { mutableStateOf(ServerForm.from(initial)) }
    var password by remember(initial) { mutableStateOf("") }
    var loading by remember(initial) { mutableStateOf(initial != null) }
    var connecting by remember { mutableStateOf(false) }

    LaunchedEffect(initial) {
        if (initial == null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { runCatching { RemoteServerManager.getPassword(initial.id) } }
        if (loaded.isFailure) {
            Toast.makeText(context, "读取服务器凭据失败", Toast.LENGTH_LONG).show()
            onDismiss()
        } else {
            password = loaded.getOrNull().orEmpty()
            loading = false
        }
    }

    fun submit(dismiss: DialogDismissAction) {
        if (connecting || loading) return
        val config = try {
            form.config(type, initial)
        } catch (e: IllegalArgumentException) {
            Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
            return
        }
        if (password.isNotEmpty() && !config.authRequired) {
            Toast.makeText(context, "使用密码时请填写账号", Toast.LENGTH_SHORT).show()
            return
        }
        // null asks the transports to reuse the stored credential. An explicit empty password clears it.
        val credential = password
        focus.clearFocus()
        connecting = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val message = RemoteServerManager.testConnection(config, credential)
                ensureActive()
                if (!message.startsWith("连接成功")) return@withContext Result.failure(IllegalStateException(message))
                runCatching {
                    if (initial == null) RemoteServerManager.addServer(config, credential)
                    else config.also { RemoteServerManager.updateServer(it, credential) }
                }
            }
            result.onSuccess { saved ->
                dismiss.after { onSaved(saved) }
            }.onFailure {
                connecting = false
                Toast.makeText(context, it.message ?: "服务器保存失败，请重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    val busy = loading || connecting
    OptionDialog(
        page = OptionDialogPage(
            key = type,
            title = (if (initial == null) "添加 " else "编辑 ") + type.displayLabel() + " 服务器",
            headerAction = { dismiss ->
                DialogHeaderButton(onClick = { submit(dismiss) }, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp).semantics { contentDescription = if (loading) "读取中" else "连接中" },
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Rounded.Check, "连接并保存", Modifier.size(22.dp))
                    }
                }
            },
            content = {
                ServerFields(
                    form, { form = it }, type, password, { password = it }, enabled = !busy
                )
            }
        ),
        onDismissRequest = onDismiss
    )
}

@Composable
private fun ServerFields(
    form: ServerForm,
    onChange: (ServerForm) -> Unit,
    type: ServerType,
    password: String,
    onPasswordChange: (String) -> Unit,
    enabled: Boolean
) {
    val isSmb = type == ServerType.SMB
    val isAlist = type == ServerType.ALIST
    val next = KeyboardOptions(imeAction = ImeAction.Next)
    Column(Modifier.fillMaxWidth()) {
        YosDialogTextField(
            form.label, { onChange(form.copy(label = it)) }, label = "连接名", hint = "可选",
            position = YosDialogFieldPosition.First, enabled = enabled, keyboardOptions = next
        )
        YosDialogTextField(
            form.server, { onChange(form.copy(server = it)) },
            label = if (isSmb) "服务器" else "URL",
            hint = when {
                isSmb -> "IP 或主机名"
                isAlist -> "https://alist.example.com"
                else -> "https://nas.example.com"
            },
            modifier = Modifier.onFocusChanged {
                if (!it.isFocused && form.server.endsWith('/') && !form.server.endsWith("://")) {
                    onChange(form.copy(server = form.server.trimEnd('/')))
                }
            },
            position = YosDialogFieldPosition.Middle, enabled = enabled,
            keyboardOptions = next.copy(keyboardType = KeyboardType.Uri)
        )
        if (isSmb) {
            YosDialogTextField(
                form.port, { onChange(form.copy(port = it)) }, label = "端口", hint = "默认 445",
                position = YosDialogFieldPosition.Last, enabled = enabled,
                keyboardOptions = next.copy(keyboardType = KeyboardType.Number)
            )
        } else {
            YosDialogTextField(
                form.path, { onChange(form.copy(path = it)) }, label = "地址", hint = "可选，如 /音乐",
                modifier = Modifier.onFocusChanged {
                    if (!it.isFocused && form.path.endsWith('/')) onChange(form.copy(path = form.path.trimEnd('/')))
                },
                position = YosDialogFieldPosition.Last, enabled = enabled, keyboardOptions = next
            )
        }
        Text(
            when {
                isSmb -> "可填写 smb://主机/共享名，或连接后选择共享文件夹。"
                isAlist -> "URL 填写 AList / OpenList 站点根地址（无需 /dav）。地址留空时从根目录浏览。"
                else -> "URL 填写实际服务入口，如有 /dav 请保留。地址留空时从根目录浏览。"
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp
        )
        if (isSmb) {
            YosDialogTextField(
                form.domain, { onChange(form.copy(domain = it)) }, label = "域", hint = "可选",
                position = YosDialogFieldPosition.First, enabled = enabled, keyboardOptions = next
            )
        }
        YosDialogTextField(
            form.username, { onChange(form.copy(username = it)) }, label = "账号", hint = "可选",
            position = if (isSmb) YosDialogFieldPosition.Middle else YosDialogFieldPosition.First,
            enabled = enabled, keyboardOptions = next
        )
        ServerPassword(password, onPasswordChange, enabled)
        if (!isSmb) {
            Column(Modifier.fillMaxWidth().padding(top = 12.dp)
                .background(Color.White withNight Color(0xFF2C2C30), YosRoundedCornerShape(18.dp))) {
                SwitchItem(
                    enabled = enabled, title = "跳过 SSL 证书验证", desc = "仅用于信任的自签名服务器",
                    onClick = { onChange(form.copy(skipSsl = !form.skipSsl)) }, checkedLambda = { form.skipSsl }
                )
            }
        }
    }
}

@Composable
private fun ServerPassword(value: String, onChange: (String) -> Unit, enabled: Boolean) {
    var visible by remember { mutableStateOf(false) }
    YosDialogTextField(
        value, onChange, label = "密码", hint = "可选", enabled = enabled,
        position = YosDialogFieldPosition.Last,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        trailingIcon = {
            IconButton(enabled = enabled, onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    if (visible) "隐藏密码" else "显示密码", Modifier.size(21.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}
