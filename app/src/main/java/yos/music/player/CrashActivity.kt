package yos.music.player

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.WindowCompat
import yos.music.player.ui.theme.YosMusicTheme
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.Title
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CrashActivity : ComponentActivity() {
    companion object {
        private const val CRASH_INFO_KEY = "CRASH_INFO_KEY"

        fun startActivity(context: Context, log: String) {
            runCatching {
                context.startActivity(Intent(context, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra(CRASH_INFO_KEY, log.take(64_000))
                })
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        //WindowCompat.setDecorFitsSystemWindows(window, false)
        //enableEdgeToEdge()
        val crashInfo = getCrashInfo(true, intent)
        setContent {
            YosMusicTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color.White withNight Color.Black,
                    contentColor = Color.Black withNight Color.White
                ) {
                    val isNight = isFlamingoInDarkMode()
                    val view = LocalView.current
                    DisposableEffect(view, isNight) {
                        val window = (view.context as? Activity)?.window
                        if (window != null) {
                            window.statusBarColor = android.graphics.Color.TRANSPARENT
                            window.navigationBarColor = android.graphics.Color.TRANSPARENT
                            WindowCompat.getInsetsController(window, view).apply {
                                isAppearanceLightStatusBars = !isNight
                                isAppearanceLightNavigationBars = !isNight
                            }
                        }
                        onDispose { }
                    }

                    CrashUI(context = this@CrashActivity, crashInfo = crashInfo) {
                        val intent = Intent(this@CrashActivity, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        }
                        startActivity(intent)
                        finish()
                    }
                }
            }
        }
    }

        @Composable
    fun CrashUI(context: Activity, crashInfo: String, onRestart: () -> Unit) {
        val toast = stringResource(R.string.tip_copied)
        //val result = BarUtils.getStatusBarHeight()
        Column(Modifier.fillMaxSize()) {
            //Spacer(modifier = Modifier.height((result / context.resources.displayMetrics.density + 0.5f).dp))
            Column(
                Modifier
                    .fillMaxSize()
                    .weight(1f)
            ) {
                Title(
                    title = stringResource(R.string.crash_title),
                    subTitle = "Σ(っ °Д °;)っ " + stringResource(R.string.crash_subtitle),
                    onBack = {
                        //返回，也就是退出整个软件
                        context.finish()
                    },
                    bottomPadding = 0.dp
                ) {
                    item("CrashUI") {
                        Column(Modifier.fillMaxSize()) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 10.dp), tonalElevation = 7.dp
                            ) {
                                Column(
                                    Modifier
                                        .padding(horizontal = 20.dp)
                                        .padding(vertical = 25.dp)
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = crashInfo.trim(),
                                            Modifier.alpha(0.8f),
                                            fontSize = 16.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max)
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val shape = YosRoundedCornerShape(12.dp)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp)
                        .height(45.dp)
                        .background(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFFFF203C),
                                    Color(0xFFFF546A)
                                )
                            ),
                            shape = shape
                        )
                        .clip(shape)
                        .clickable(onClick = {
                            // 复制详细信息
                            copyToClipboard(context, getCrashInfo(true, intent))
                            Toast
                                .makeText(
                                    context,
                                    toast,
                                    Toast.LENGTH_SHORT
                                )
                                .show()
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.crash_copy_details),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 15.dp)
                        .height(45.dp)
                        .background(
                            color = (Color.LightGray withNight Color.DarkGray).copy(
                                alpha = 0.25f
                            ),
                            shape = shape
                        )
                        .clip(shape)
                        .clickable(onClick = {
                            // 复制简略信息
                            copyToClipboard(context, getCrashInfo(false, intent))
                            Toast
                                .makeText(
                                    context,
                                    toast,
                                    Toast.LENGTH_SHORT
                                )
                                .show()
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.crash_copy_brief),
                        style = TextStyle(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFFFF203C),
                                    Color(0xFFFF546A)
                                )
                            )
                        ),
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 15.dp, bottom = 20.dp)
                        .height(45.dp)
                        .background(
                            color = (Color.LightGray withNight Color.DarkGray).copy(
                                alpha = 0.25f
                            ),
                            shape = shape
                        )
                        .clip(shape)
                        .clickable(onClick = onRestart),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.crash_restart_app),
                        style = TextStyle(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFFFF203C),
                                    Color(0xFFFF546A)
                                )
                            )
                        ),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }


    private fun getCrashInfo(details: Boolean, intent: Intent): String {
        val currentDate = Date()
        val dateFormat: DateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val versionName = appVersionName()
        val versionCode = runCatching {
            PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0)).toString()
        }.getOrDefault("")
        val isTablet = resources.configuration.smallestScreenWidthDp >= 600
        var errorDetails: String? = ""
        errorDetails += "Application Config: \n"
        errorDetails += "- Build Version: $versionName \n"
        errorDetails += "- Build Code: $versionCode \n"
        errorDetails += "- Current Date: ${dateFormat.format(currentDate)} \n"
        errorDetails += "\nDevice Config: \n"
        errorDetails += "- Model: ${Build.MODEL} \n"
        errorDetails += "- Manufacturer: ${Build.MANUFACTURER} \n"
        errorDetails += "- SDK: ${Build.VERSION.SDK_INT} \n"
        errorDetails += "- ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")} \n"
        errorDetails += "- Tablet: $isTablet \n"

        val tracks = intent.extras?.getString(CRASH_INFO_KEY)

        if (details) {
            errorDetails += "\nStack Trace: \n"
            errorDetails += tracks?.trim()
        } else {
            val trace = tracks?.subStringX(null, " at ")
            val cause =
                tracks?.subStringX("Caused by:", " at ")
            if (trace != null) {
                errorDetails += "\nStack Trace: \n"
                errorDetails += trace.trim()
            }
            if (cause != null) {
                errorDetails += "\nCaused by: "
                errorDetails += cause.trim()
            }
        }
        return errorDetails ?: "Get crash info failed!"
    }

    private fun copyToClipboard(context: Context, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("crash_log", text))
    }

    private fun String.subStringX(beforeString: String?, afterString: String?): String? {
        val startIndex = beforeString?.let { indexOf(it) }?.takeIf { it != -1 }?.plus(beforeString.length) ?: 0
        val endIndex = afterString?.let { indexOf(it, startIndex) }?.takeIf { it != -1 } ?: length
        return if (startIndex <= endIndex) substring(startIndex, endIndex) else null
    }
}