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
import yos.music.player.ui.pages.settings.ListHint
import yos.music.player.ui.pages.settings.SelectItem
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.pages.settings.SwitchItem
import yos.music.player.ui.pages.settings.backOr
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

@Composable
fun UserInterfaceSetting(navController: NavController, onBack: (() -> Unit)? = null) =
    SettingBackground {
        val showCornerSetDialog =
            remember("UserInterfaceSetting_showCornerSetDialog") {
                mutableStateOf(false)
            }

        if (showCornerSetDialog.value) {
            ScreenCornerSetDialog {
                showCornerSetDialog.value = false
            }
        }

        Title(title = stringResource(id = R.string.settings_performance_ui_title),
            onBack = {
                navController.backOr(onBack)
            },
            content = {
                item("ui_theme_glass") {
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

                        val standardLabel = stringResource(id = R.string.settings_performance_ui_glass_mode_standard)
                        val enhancedLabel = stringResource(id = R.string.settings_performance_ui_glass_mode_ultra)
                        SelectItem(
                            title = stringResource(id = R.string.settings_performance_ui_glass_effect_title),
                            items = listOf(standardLabel, enhancedLabel),
                            value = if (SettingsLibrary.liquidGlassRenderMode == LiquidGlassRenderMode.GLASS_ULTRA)
                                enhancedLabel else standardLabel,
                            onValueChange = { selectedLabel ->
                                SettingsLibrary.setLiquidGlassRenderMode(
                                    if (selectedLabel == enhancedLabel) LiquidGlassRenderMode.GLASS_ULTRA
                                    else LiquidGlassRenderMode.GLASS_STANDARD
                                )
                            }
                        )
                    }
                    ListHint(content = stringResource(id = R.string.settings_performance_ui_glass_effect_desc))
                    GroupSpacerMedium()
                }

                item("ui_tab_transition") {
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
                    ListHint(content = stringResource(id = R.string.settings_performance_ui_tab_transition_desc))
                    GroupSpacerMedium()
                }

                item("ui_tab_collapse_on_scroll") {
                    RoundColumn {
                        SwitchItem(
                            title = stringResource(R.string.settings_performance_ui_tab_collapse_on_scroll),
                            onClick = {
                                SettingsLibrary.CollapseTabBarOnScroll = !SettingsLibrary.CollapseTabBarOnScroll
                            },
                            checkedLambda = { SettingsLibrary.CollapseTabBarOnScroll }
                        )
                    }
                    ListHint(content = stringResource(R.string.settings_performance_ui_tab_collapse_on_scroll_desc))
                    GroupSpacerMedium()
                }

                item("ui_screen_corner") {
                    RoundColumn {
                        LabelItem(
                            title = stringResource(id = R.string.settings_performance_ui_screen_corner_title),
                            superLink = true
                        ) {
                            showCornerSetDialog.value = true
                        }
                    }
                    ListHint(content = stringResource(id = R.string.settings_performance_ui_screen_corner_desc))
                    GroupSpacerMedium()
                }

                item("ui_volume_bar") {
                    RoundColumn {
                        SwitchItem(
                            title = stringResource(id = R.string.settings_performance_ui_nowplaying_show_volume_bar),
                            onClick = {
                                SettingsLibrary.NowPlayingShowVolumeBar =
                                    !SettingsLibrary.NowPlayingShowVolumeBar
                            },
                            checkedLambda = { SettingsLibrary.NowPlayingShowVolumeBar }
                        )
                    }
                    ListHint(content = stringResource(id = R.string.settings_performance_ui_nowplaying_show_volume_bar_desc))
                    GroupSpacerMedium()
                }

                item("ui_bg_effect") {
                    RoundColumn {
                        SwitchItem(
                            title = stringResource(id = R.string.settings_performance_ui_nowplaying_background_effect),
                            onClick = {
                                SettingsLibrary.NowplayingBackgroundEffect =
                                    !SettingsLibrary.NowplayingBackgroundEffect
                            },
                            checkedLambda = { SettingsLibrary.NowplayingBackgroundEffect }
                        )
                    }
                    ListHint(content = stringResource(id = R.string.settings_performance_ui_nowplaying_background_effect_desc))
                    GroupSpacerMedium()
                }

                item("ui_hide_controls") {
                    RoundColumn {
                        SwitchItem(
                            title = "歌词页自动隐藏控制按钮",
                            onClick = {
                                SettingsLibrary.LyricsHideControls = !SettingsLibrary.LyricsHideControls
                            },
                            checkedLambda = { SettingsLibrary.LyricsHideControls }
                        )
                    }
                    ListHint(content = "开启后，在歌词页面几秒无操作后自动隐藏播放控制按钮")
                    GroupSpacer()
                    GroupSpacer()
                }
            }
        )
    }
