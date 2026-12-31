package yos.music.player.ui.pages.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import yos.music.player.data.backup.BackupWebDavClient
import yos.music.player.data.backup.BackupWebDavConfig
import yos.music.player.data.backup.BackupWebDavStore
import yos.music.player.data.backup.normalizeBackupRemotePath
import yos.music.player.data.backup.normalizeBackupWebDavUrl
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.DialogDismissAction
import yos.music.player.ui.widgets.basic.DialogHeaderButton
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.OptionDialogPage
import yos.music.player.ui.widgets.basic.YosDialogFieldPosition
import yos.music.player.ui.widgets.basic.YosDialogTextField

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupWebDavConfigDialog(
    initial: BackupWebDavConfig,
    onDismiss: () -> Unit,
    onSaved: (BackupWebDavConfig) -> Unit,
    onCleared: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focus = LocalFocusManager.current

    var url by remember(initial) { mutableStateOf(initial.url) }
    var path by remember(initial) { mutableStateOf(initial.remotePath) }
    var username by remember(initial) { mutableStateOf(initial.username) }
    var password by remember(initial) { mutableStateOf("") }
    var skipSsl by remember(initial) { mutableStateOf(initial.skipSslVerify) }
    var loading by remember(initial) { mutableStateOf(initial.isConfigured) }
    var busyWorking by remember { mutableStateOf(false) }

    LaunchedEffect(initial) {
        if (!initial.isConfigured) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching { BackupWebDavStore.getPassword(context) }
        }
        if (loaded.isFailure) {
            Toast.makeText(context, "读取备份 WebDAV 凭据失败", Toast.LENGTH_LONG).show()
        } else {
            password = loaded.getOrNull().orEmpty()
        }
        loading = false
    }

    fun submit(dismiss: DialogDismissAction) {
        if (busyWorking || loading) return
        val config = try {
            val normalizedUrl = normalizeBackupWebDavUrl(url)
            val normalizedPath = normalizeBackupRemotePath(path)
            val cleanUser = username.trim()
            if (password.isNotEmpty() && cleanUser.isEmpty()) {
                Toast.makeText(context, "使用密码时请填写账号", Toast.LENGTH_SHORT).show()
                return
            }
            BackupWebDavConfig(
                url = normalizedUrl,
                username = cleanUser,
                remotePath = normalizedPath,
                skipSslVerify = skipSsl
            )
        } catch (e: IllegalArgumentException) {
            Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
            return
        }
        val credential = password
        focus.clearFocus()
        busyWorking = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val message = BackupWebDavClient.testConnection(config, credential)
                ensureActive()
                if (!message.startsWith("连接成功")) {
                    return@withContext Result.failure(IllegalStateException(message))
                }
                runCatching { BackupWebDavStore.saveConfig(context, config, credential) }
            }
            result.onSuccess { saved ->
                dismiss.after { onSaved(saved) }
            }.onFailure {
                busyWorking = false
                Toast.makeText(context, it.message ?: "保存失败，请重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    val busy = loading || busyWorking
    OptionDialog(
        page = OptionDialogPage(
            key = "backup_webdav_config",
            title = "备份 WebDAV 设置",
            headerAction = { dismiss ->
                DialogHeaderButton(onClick = { submit(dismiss) }, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp).semantics {
                                contentDescription = if (loading) "读取中" else "连接中"
                            },
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Rounded.Check, "测试并保存", Modifier.size(22.dp))
                    }
                }
            },
            content = {
                val next = KeyboardOptions(imeAction = ImeAction.Next)
                Column(Modifier.fillMaxWidth()) {
                    YosDialogTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = "WebDAV URL",
                        hint = "https://dav.jianguoyun.com/dav",
                        modifier = Modifier.onFocusChanged {
                            if (!it.isFocused && url.endsWith('/') && !url.endsWith("://")) {
                                url = url.trimEnd('/')
                            }
                        },
                        position = YosDialogFieldPosition.First,
                        enabled = !busy,
                        keyboardOptions = next.copy(keyboardType = KeyboardType.Uri)
                    )
                    YosDialogTextField(
                        value = path,
                        onValueChange = { path = it },
                        label = "备份路径",
                        hint = "/flamingo_backup.json",
                        position = YosDialogFieldPosition.Last,
                        enabled = !busy,
                        keyboardOptions = next
                    )
                    Text(
                        text = "独立用于数据备份与恢复，与音乐来源中的 WebDAV 服务器互不影响。",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    YosDialogTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = "账号",
                        hint = "可选",
                        position = YosDialogFieldPosition.First,
                        enabled = !busy,
                        keyboardOptions = next
                    )
                    BackupWebDavPasswordField(password = password, onChange = { password = it }, enabled = !busy)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White withNight Color(0xFF2C2C30))
                    ) {
                        SwitchItem(
                            enabled = !busy,
                            title = "跳过 SSL 证书验证",
                            desc = "仅用于信任的自签名服务器",
                            onClick = { skipSsl = !skipSsl },
                            checkedLambda = { skipSsl }
                        )
                    }
                    if (initial.isConfigured) {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                focus.clearFocus()
                                busyWorking = true
                                scope.launch {
                                    withContext(Dispatchers.IO) { BackupWebDavStore.clearConfig(context) }
                                    Toast.makeText(context, "已清除备份 WebDAV 配置", Toast.LENGTH_SHORT).show()
                                    onCleared()
                                }
                            },
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)
                        ) {
                            Text(
                                text = "清除备份 WebDAV 配置",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        ),
        onDismissRequest = onDismiss
    )
}

@Composable
private fun BackupWebDavPasswordField(
    password: String,
    onChange: (String) -> Unit,
    enabled: Boolean
) {
    var visible by remember { mutableStateOf(false) }
    YosDialogTextField(
        value = password,
        onValueChange = onChange,
        label = "密码",
        hint = "可选",
        enabled = enabled,
        position = YosDialogFieldPosition.Last,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        trailingIcon = {
            IconButton(enabled = enabled, onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    if (visible) "隐藏密码" else "显示密码",
                    Modifier.size(21.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}
