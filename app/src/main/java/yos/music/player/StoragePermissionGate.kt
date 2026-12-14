package yos.music.player

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import uk.akane.libphonograph.hasScopedStorageWithMediaTypes
import yos.music.player.ui.widgets.basic.YosWrapper

@Composable
internal fun StoragePermissionGate(
    onLoadMusic: (Context, Boolean) -> Unit
) {
    val context = LocalContext.current
    val requestPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val audioPerm = if (hasScopedStorageWithMediaTypes()) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val audioGranted = permissions[audioPerm] == true ||
            ContextCompat.checkSelfPermission(context, audioPerm) == PackageManager.PERMISSION_GRANTED
        if (audioGranted) {
            onLoadMusic(context, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            permissions[Manifest.permission.BLUETOOTH_CONNECT] == true
        ) {
            context.sendBroadcast(Intent("yos.music.player.BLUETOOTH_STATUS_REFRESH"))
        }
    }

    YosWrapper {
        LaunchedEffect(Unit) {
            var permissions = emptyArray<String>()

            if (hasScopedStorageWithMediaTypes()) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    permissions += Manifest.permission.READ_MEDIA_AUDIO
                }
            } else {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    permissions += Manifest.permission.READ_EXTERNAL_STORAGE
                }
            }

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                permissions += Manifest.permission.BLUETOOTH_CONNECT
            }

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissions += Manifest.permission.POST_NOTIFICATIONS
            }

            if (permissions.isNotEmpty()) {
                requestPermissionLauncher.launch(permissions)
            } else {
                onLoadMusic(context, false)
            }
        }
    }
}
