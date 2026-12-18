package yos.music.player.ui.pages.settings.performance.userinterface

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.player.R
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.TabTransitionMode
import yos.music.player.ui.pages.settings.Divider
import yos.music.player.ui.pages.settings.GroupSpacer
import yos.music.player.ui.pages.settings.GroupSpacerMedium
import yos.music.player.ui.pages.settings.LabelItem
import yos.music.player.ui.pages.settings.ListHeader
import yos.music.player.ui.pages.settings.SelectItem
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.pages.settings.SwitchItem
import yos.music.player.ui.pages.settings.backOr
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

@Composable
fun UserInterfaceSetting(navController: NavController, onBack: (() -> Unit)? = null) =
    SettingBackground {
        Title(title = stringResource(id = R.string.settings_performance_ui_title),
            onBack = {
                navController.backOr(onBack)
            },
            content = {
                item("settings") {
                    Column(Modifier.fillMaxSize()) {
                        // ListHeader(content = stringResource(id = R.string.settings_performance_ui_basic))

                        RoundColumn {
                            SelectItem(
                                title = stringResource(id = R.string.settings_performance_ui_theme),
                                items = listOf(
                                    "Auto",
                                    "Dark",
                                    "Light"
                                ),
                                value = SettingsLibrary.CustomTheme,
                                onValueChange = {
                                    SettingsLibrary.CustomTheme = it
                                }
                            )

                            Divider()

                            val ultraLabel = stringResource(id = R.string.settings_performance_ui_glass_mode_ultra)
                            val standardLabel = stringResource(id = R.string.settings_performance_ui_glass_mode_standard)
                            val blurLabel = stringResource(id = R.string.settings_performance_ui_glass_mode_blur)
                            val offLabel = stringResource(id = R.string.settings_performance_ui_glass_mode_off)
                            val modeOptions = remember(ultraLabel, standardLabel, blurLabel, offLabel) {
                                listOf(
                                    LiquidGlassRenderMode.GLASS_ULTRA to ultraLabel,
                                    LiquidGlassRenderMode.GLASS_STANDARD to standardLabel,
                                    LiquidGlassRenderMode.LEGACY_BLUR to blurLabel,
                                    LiquidGlassRenderMode.OFF to offLabel
                                )
                            }
                            val currentMode = SettingsLibrary.liquidGlassRenderMode
                            val currentLabel = modeOptions.firstOrNull { it.first == currentMode }?.second ?: ultraLabel

                            SelectItem(
                                title = stringResource(id = R.string.settings_performance_ui_glass_effect_title),
                                items = modeOptions.map { it.second },
                                value = currentLabel,
                                onValueChange = { selectedLabel ->
                                    val selectedMode = modeOptions.firstOrNull { it.second == selectedLabel }?.first
                                        ?: LiquidGlassRenderMode.GLASS_ULTRA
                                    SettingsLibrary.setLiquidGlassRenderMode(selectedMode)
                                }
                            )
                        }
                        ListHeader(content = stringResource(id = R.string.settings_performance_ui_glass_effect_desc))

                        GroupSpacerMedium()

                        RoundColumn {
                            val tabFadeLabel = stringResource(id = R.string.settings_performance_ui_tab_transition_fade)
                            val tabSlideLabel = stringResource(id = R.string.settings_performance_ui_tab_transition_slide)
                            val tabTransitionOptions = remember(tabFadeLabel, tabSlideLabel) {
                                listOf(
                                    TabTransitionMode.FADE to tabFadeLabel,
                                    TabTransitionMode.SLIDE to tabSlideLabel
                                )
                            }
                            val currentTabMode = SettingsLibrary.tabTransitionMode
                            val currentTabLabel = tabTransitionOptions.firstOrNull { it.first == currentTabMode }?.second
                                ?: tabFadeLabel

                            SelectItem(
                                title = stringResource(id = R.string.settings_performance_ui_tab_transition_title),
                                items = tabTransitionOptions.map { it.second },
                                value = currentTabLabel,
                                onValueChange = { selectedLabel ->
                                    val selectedMode = tabTransitionOptions.firstOrNull { it.second == selectedLabel }?.first
                                        ?: TabTransitionMode.FADE
                                    SettingsLibrary.setTabTransitionMode(selectedMode)
                                }
                            )
                        }
                        ListHeader(content = stringResource(id = R.string.settings_performance_ui_tab_transition_desc))

                        GroupSpacerMedium()

                        val showCornerSetDialog =
                        remember("UserInterfaceSetting_showCornerSetDialog") {
                            mutableStateOf(false)
                        }

                        RoundColumn {
                            LabelItem(
                                title = stringResource(id = R.string.settings_performance_ui_screen_corner_title),
                                // desc = stringResource(id = R.string.settings_performance_ui_screen_corner_desc),
                                superLink = true
                            ) {
                                showCornerSetDialog.value = true
                            }
                        }
                        ListHeader(content = stringResource(id = R.string.settings_performance_ui_screen_corner_desc))

                        if (showCornerSetDialog.value) {
                            ScreenCornerSetDialog {
                                showCornerSetDialog.value = false
                            }
                        }

                        GroupSpacerMedium()

                        RoundColumn {
                            SwitchItem(
                                title = stringResource(id = R.string.settings_performance_ui_nowplaying_show_volume_bar),
                                // desc = stringResource(id = R.string.settings_performance_ui_nowplaying_show_volume_bar_desc),
                                onClick = {
                                    SettingsLibrary.NowPlayingShowVolumeBar =
                                        !SettingsLibrary.NowPlayingShowVolumeBar
                                },
                                checkedLambda = { SettingsLibrary.NowPlayingShowVolumeBar }
                            )
                        }

                        ListHeader(content = stringResource(id = R.string.settings_performance_ui_nowplaying_show_volume_bar_desc))
                        GroupSpacerMedium()

                        RoundColumn {
                            SwitchItem(
                                title = stringResource(id = R.string.settings_performance_ui_nowplaying_background_effect),
                                // desc = stringResource(id = R.string.settings_performance_ui_nowplaying_background_effect_desc),
                                onClick = {
                                    SettingsLibrary.NowplayingBackgroundEffect =
                                        !SettingsLibrary.NowplayingBackgroundEffect
                                },
                                checkedLambda = { SettingsLibrary.NowplayingBackgroundEffect }
                            )
                        }

                        ListHeader(content = stringResource(id = R.string.settings_performance_ui_nowplaying_background_effect_desc))
                        GroupSpacerMedium()

                        RoundColumn {
                            SwitchItem(
                                title = "歌词页自动隐藏控制按钮",
                                onClick = {
                                    SettingsLibrary.LyricsHideControls = !SettingsLibrary.LyricsHideControls
                                },
                                checkedLambda = { SettingsLibrary.LyricsHideControls }
                            )
                        }
                        ListHeader(content = "开启后，在歌词页面几秒无操作后自动隐藏播放控制按钮")

                        GroupSpacer()

                        GroupSpacer()
                    }
                }
            }
        )
    }