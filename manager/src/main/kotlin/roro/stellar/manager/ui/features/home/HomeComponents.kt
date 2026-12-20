package roro.stellar.manager.ui.features.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Adb
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.icon.Icon as CouiIcon
import com.itos.coui.layout.CouiPageColors
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.R
import roro.stellar.manager.model.FeatureAvailability
import roro.stellar.manager.model.RestrictedFeature

@Composable
private fun pageColors(): CouiPageColors {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    return CouiPageDefaults.themeColors(dark)
}

@Composable
fun ServerStatusCard(
    isRunning: Boolean,
    isRoot: Boolean,
    apiVersion: Int,
    onStopClick: () -> Unit
) {
    val user = if (isRoot) "Root" else "ADB"
    val colors = pageColors()
    val errorColor = MaterialTheme.colorScheme.error

    Group(colors = colors) {
        Item(
            icon = {
                CouiIcon(
                    modifier = Modifier.size(24.dp),
                    imageVector = if (isRunning) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = null,
                    tint = if (isRunning) colors.accent else errorColor
                )
            },
            title = {
                CouiText(text = stringResource(R.string.service_status), kind = CouiTextKind.ItemTitle)
            },
            summary = {
                CouiText(
                    text = if (isRunning) stringResource(R.string.service_running)
                    else stringResource(R.string.service_not_running),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
            },
            trailing = {
                if (isRunning) {
                    Button(
                        onClick = onStopClick,
                        style = CouiButtonStyle.Transparent,
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        CouiIcon(
                            modifier = Modifier.size(20.dp),
                            imageVector = Icons.Default.PowerSettingsNew,
                            contentDescription = stringResource(R.string.stop_service),
                            tint = errorColor
                        )
                    }
                }
            }
        )

        AnimatedVisibility(
            visible = isRunning,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Divider()
                Item(
                    title = {
                        CouiText(text = stringResource(R.string.version), kind = CouiTextKind.ItemTitle)
                    },
                    trailing = {
                        CouiText(
                            text = "${apiVersion / 100}.${(apiVersion % 100) / 10}.${apiVersion % 10}",
                            kind = CouiTextKind.ItemValue,
                            color = colors.summary
                        )
                    }
                )
                Divider()
                Item(
                    title = {
                        CouiText(text = stringResource(R.string.run_mode), kind = CouiTextKind.ItemTitle)
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CouiIcon(
                                modifier = Modifier.size(16.dp),
                                imageVector = if (isRoot) Icons.Default.Security else Icons.Default.Adb,
                                contentDescription = null,
                                tint = colors.summary
                            )
                            CouiText(
                                modifier = Modifier.padding(start = 4.dp),
                                text = user,
                                kind = CouiTextKind.ItemValue,
                                color = colors.summary
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun AdbRestrictedHintCard(
    onViewClick: () -> Unit
) {
    val colors = pageColors()
    Group(colors = colors) {
        Item(
            icon = {
                CouiIcon(
                    modifier = Modifier.size(24.dp),
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = {
                CouiText(text = stringResource(R.string.adb_restricted_hint_title), kind = CouiTextKind.ItemTitle)
            },
            summary = {
                CouiText(
                    text = stringResource(R.string.adb_restricted_hint_message),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
            },
            trailing = {
                Button(onClick = onViewClick, style = CouiButtonStyle.Secondary) {
                    CouiText(text = stringResource(R.string.view), kind = CouiTextKind.Button)
                }
            }
        )
    }
}

@Composable
fun RestrictedFeatureList(
    features: List<FeatureAvailability>
) {
    val colors = pageColors()
    if (features.isEmpty()) {
        CouiText(
            modifier = Modifier.padding(horizontal = 16.dp),
            text = stringResource(R.string.no_restricted_features),
            kind = CouiTextKind.ItemSummary,
            color = colors.summary
        )
    } else {
        Group(colors = colors) {
            features.forEachIndexed { index, feature ->
                RestrictedFeatureRow(feature, colors)
                if (index != features.lastIndex) Divider()
            }
        }
    }
}

@Composable
private fun RestrictedFeatureRow(
    feature: FeatureAvailability,
    colors: CouiPageColors
) {
    var expanded by remember { mutableStateOf(false) }
    val expandable = !feature.available && feature.children.isNotEmpty()
    val statusColor = if (feature.available) colors.accent else MaterialTheme.colorScheme.error
    val statusText = if (feature.available) {
        stringResource(R.string.feature_status_available)
    } else {
        stringResource(R.string.feature_status_restricted)
    }
    val errorColor = MaterialTheme.colorScheme.error

    Column(modifier = Modifier.fillMaxWidth()) {
        Item(
            icon = {
                CouiIcon(
                    modifier = Modifier.size(20.dp),
                    imageVector = if (feature.available) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = null,
                    tint = statusColor
                )
            },
            title = {
                CouiText(text = stringResource(feature.feature.titleRes()), kind = CouiTextKind.ItemTitle)
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CouiText(
                        text = statusText,
                        kind = CouiTextKind.ItemValue,
                        color = statusColor
                    )
                    if (expandable) {
                        CouiIcon(
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(20.dp),
                            imageVector = if (expanded) Icons.Default.KeyboardArrowDown
                            else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.summary
                        )
                    }
                }
            },
            onClick = if (expandable) ({ expanded = !expanded }) else null
        )

        AnimatedVisibility(
            visible = expanded && expandable,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 44.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                feature.children.forEach { child ->
                    RestrictedFeatureChildRow(child, colors)
                }
            }
        }
    }
}

@Composable
private fun RestrictedFeatureChildRow(
    feature: FeatureAvailability,
    colors: CouiPageColors
) {
    val errorColor = MaterialTheme.colorScheme.error
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CouiIcon(
            modifier = Modifier.size(16.dp),
            imageVector = Icons.Default.Error,
            contentDescription = null,
            tint = errorColor
        )
        CouiText(
            modifier = Modifier.weight(1f),
            text = stringResource(feature.feature.titleRes()),
            kind = CouiTextKind.ItemSummary
        )
        CouiText(
            text = stringResource(R.string.feature_status_restricted),
            kind = CouiTextKind.ItemValue,
            color = errorColor
        )
    }
}

private fun RestrictedFeature.titleRes(): Int = when (this) {
    RestrictedFeature.TERMINAL_COMMAND -> R.string.feature_terminal_command
    RestrictedFeature.SHELL_ID_COMMAND -> R.string.feature_shell_id_command
    RestrictedFeature.PROPERTY_READ_COMMAND -> R.string.feature_property_read_command
    RestrictedFeature.SETTINGS_READ_COMMAND -> R.string.feature_settings_read_command
    RestrictedFeature.PACKAGE_LIST_COMMAND -> R.string.feature_package_list_command
    RestrictedFeature.SERVICE_LIST_COMMAND -> R.string.feature_service_list_command
    RestrictedFeature.PROCESS_LIST_COMMAND -> R.string.feature_process_list_command
    RestrictedFeature.FILESYSTEM_READ_COMMAND -> R.string.feature_filesystem_read_command
    RestrictedFeature.SELINUX_STATUS_COMMAND -> R.string.feature_selinux_status_command
    RestrictedFeature.APPOPS_MANAGE -> R.string.feature_appops_manage
    RestrictedFeature.RUNTIME_PERMISSION_MANAGE -> R.string.feature_runtime_permission_manage
    RestrictedFeature.SECURE_SETTINGS_WRITE -> R.string.feature_secure_settings_write
    RestrictedFeature.BOOT_ADB_START -> R.string.feature_boot_adb_start
}

@Composable
fun StartRootCard(
    isRestart: Boolean,
    onStartClick: () -> Unit = {}
) {
    val colors = pageColors()
    Group(colors = colors) {
        Item(
            icon = {
                CouiIcon(
                    modifier = Modifier.size(24.dp),
                    imageVector = Icons.Default.Tag,
                    contentDescription = null,
                    tint = colors.accent
                )
            },
            title = {
                CouiText(
                    text = if (isRestart) stringResource(R.string.root_restart)
                    else stringResource(R.string.root_start),
                    kind = CouiTextKind.ItemTitle
                )
            },
            summary = {
                CouiText(
                    text = stringResource(R.string.root_start_subtitle),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
            },
            trailing = {
                Button(onClick = onStartClick, style = CouiButtonStyle.Primary) {
                    CouiText(
                        text = if (isRestart) stringResource(R.string.restart)
                        else stringResource(R.string.start),
                        kind = CouiTextKind.Button
                    )
                }
            }
        )
    }
}

@Composable
fun StartWirelessAdbCard(
    onStartClick: () -> Unit
) {
    val colors = pageColors()
    Group(colors = colors) {
        Item(
            icon = {
                CouiIcon(
                    modifier = Modifier.size(24.dp),
                    imageVector = Icons.Default.Wifi,
                    contentDescription = null,
                    tint = colors.accent
                )
            },
            title = {
                CouiText(text = stringResource(R.string.wireless_debugging), kind = CouiTextKind.ItemTitle)
            },
            summary = {
                CouiText(
                    text = stringResource(R.string.wireless_debugging_subtitle),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
            },
            trailing = {
                Button(onClick = onStartClick, style = CouiButtonStyle.Primary) {
                    CouiText(text = stringResource(R.string.start), kind = CouiTextKind.Button)
                }
            }
        )
    }
}

@Composable
fun StartWiredAdbCard(
    onButtonClick: () -> Unit
) {
    val colors = pageColors()
    Group(colors = colors) {
        Item(
            icon = {
                CouiIcon(
                    modifier = Modifier.size(24.dp),
                    imageVector = Icons.Default.Cable,
                    contentDescription = null,
                    tint = colors.accent
                )
            },
            title = {
                CouiText(text = stringResource(R.string.wired_adb), kind = CouiTextKind.ItemTitle)
            },
            summary = {
                CouiText(
                    text = stringResource(R.string.wired_adb_subtitle),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary
                )
            },
            trailing = {
                Button(onClick = onButtonClick, style = CouiButtonStyle.Secondary) {
                    CouiText(text = stringResource(R.string.view), kind = CouiTextKind.Button)
                }
            }
        )
    }
}
