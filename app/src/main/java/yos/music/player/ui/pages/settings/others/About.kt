package yos.music.player.ui.pages.settings.others

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import yos.music.player.R
import yos.music.player.appVersionName
import yos.music.player.peekAppVersionName
import yos.music.player.ui.pages.settings.DefaultItem
import yos.music.player.ui.pages.settings.GroupSpacer
import yos.music.player.ui.pages.settings.LabelItem
import yos.music.player.ui.pages.settings.ListHeader
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.pages.settings.backOr
import yos.music.player.ui.pages.settings.startWeb
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

@Composable
fun About(navController: NavController, onBack: (() -> Unit)? = null) =
    SettingBackground {
        Title(title = stringResource(id = R.string.settings_others_about),
            onBack = {
                navController.backOr(onBack)
            },
            content = {
                item("settings") {
                    Column(Modifier.fillMaxSize()) {
                        val context = LocalContext.current

                        ListHeader(content = stringResource(id = R.string.settings_others_about_info))
                        val cachedVersion = remember { peekAppVersionName() }
                        val appVersion = produceState(initialValue = cachedVersion.orEmpty()) {
                            if (cachedVersion == null) {
                                value = withContext(Dispatchers.IO) {
                                    context.appVersionName()
                                }
                            }
                        }

                        RoundColumn {
                            DefaultItem(
                                title = stringResource(id = R.string.app_name),
                                onClick = null,
                                desc = appVersion.value
                            )
                        }

                        GroupSpacer()

                        ListHeader(content = stringResource(id = R.string.settings_others_about_developers))
                        RoundColumn {
                            LabelItem(
                                title = "DrZhang1208",
                                desc = stringResource(id = R.string.settings_others_about_developers_yos_x)
                            ) {
                                startWeb(
                                    url = "https://github.com/DrZhang1208",
                                    context
                                )
                            }
                        }
                    }
                }
            }
        )
    }
