package roro.stellar.manager.ui.features.manager

import com.itos.coui.icons.CouiIcons
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import roro.stellar.manager.compat.BuildUtils.atLeast28
import roro.stellar.manager.compat.BuildUtils.atLeast30
import roro.stellar.manager.compat.BuildUtils.atLeast33
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.itos.coui.layout.Scaffold
import com.itos.coui.button.Button as CouiButton
import com.itos.coui.button.CouiButtonStyle
import roro.stellar.manager.ui.components.SettingsCard
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import roro.stellar.Stellar
import roro.stellar.manager.R
import roro.stellar.manager.adb.AdbAuthRequiredException
import roro.stellar.manager.adb.AdbConnectGuard
import roro.stellar.manager.adb.AdbMdns
import roro.stellar.manager.adb.AdbPairingService
import roro.stellar.manager.adb.AdbWirelessHelper
import roro.stellar.manager.AppConstants
import roro.stellar.manager.compat.LocalNetwork
import roro.stellar.manager.startup.command.Starter
import roro.stellar.manager.StellarSettings
import roro.stellar.manager.ui.navigation.components.FixedTopAppBar
import roro.stellar.manager.ui.theme.AppShape
import roro.stellar.manager.ui.theme.AppSpacing
import roro.stellar.manager.util.AdbPortPersistence
import roro.stellar.manager.util.DeveloperOptions
import roro.stellar.manager.util.EnvironmentUtils
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlin.time.Duration.Companion.milliseconds

private class NotRootedException : Exception("没有 Root 权限")

enum class StepStatus { PENDING, RUNNING, COMPLETED, ERROR, WARNING }

data class StepData(
    val title: String,
    val icon: ImageVector,
    val status: StepStatus = StepStatus.PENDING,
    val description: String = "",
    val needsUserAction: Boolean = false,
    val isOptional: Boolean = false
)

@RequiresApi(Build.VERSION_CODES.O)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StarterScreen(
    isRoot: Boolean,
    host: String?,
    port: Int,
    hasSecureSettings: Boolean = false,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: StarterViewModel = viewModel(
        key = "starter_${isRoot}_${host}_${port}_$hasSecureSettings",
        factory = StarterViewModelFactory(context, isRoot, host, port, hasSecureSettings)
    )
    val steps by viewModel.steps.collectAsState()
    val currentStepIndex by viewModel.currentStepIndex.collectAsState()
    val isCompleted by viewModel.isCompleted.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val outputLines by viewModel.outputLines.collectAsState()
    val command by viewModel.command.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val scrollState = rememberScrollState()

    val horizontalPadding = if (isLandscape) 48.dp else AppSpacing.screenHorizontalPadding

    val hasLocalNetworkPermission by viewModel.hasLocalNetworkPermission.collectAsState()
    val requestLocalNetworkPermission by viewModel.localNetworkPermissionRequest.collectAsState()

    // Android 17 (API 37) blocks local network access - and therefore all mDNS
    // discovery used for wireless ADB - until ACCESS_LOCAL_NETWORK is granted.
    // Only ask when mDNS discovery is actually needed; a fixed ADB port
    // (127.0.0.1:1988 on this device) works without the permission.
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.setLocalNetworkPermission(granted)
        if (!granted) {
            Toast.makeText(
                context,
                context.getString(R.string.need_local_network_permission),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(requestLocalNetworkPermission) {
        if (requestLocalNetworkPermission) {
            viewModel.onLocalNetworkPermissionRequestHandled()
            localNetworkPermissionLauncher.launch(LocalNetwork.PERMISSION)
        }
    }

    LaunchedEffect(currentStepIndex, steps) {
        if (currentStepIndex > 0) {
            val targetScroll = (currentStepIndex * 140).coerceAtMost(scrollState.maxValue)
            scrollState.animateScrollTo(
                targetScroll,
                animationSpec = tween(durationMillis = 500, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            )
        }
    }

    LaunchedEffect(isCompleted, steps) {
        if (isCompleted && steps.none { it.status == StepStatus.ERROR } && errorMessage == null) {
            delay(3000.milliseconds)
            onClose()
        }
    }

    Scaffold(
        windowInsets = WindowInsets(0),
        topBar = {
            FixedTopAppBar(
                title = if (isRoot) stringResource(R.string.root_start_title) else stringResource(R.string.wireless_debugging_start),
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(CouiIcons.Filled.Back, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(scrollState)
                .padding(paddingValues)
                .padding(
                    horizontal = horizontalPadding,
                    vertical = AppSpacing.topBarContentSpacing
                )
                .padding(bottom = AppSpacing.screenBottomPadding)
        ) {
            steps.forEachIndexed { index, step ->
                // 跳过不需要的可选步骤
                if (step.isOptional && step.status == StepStatus.PENDING && index < currentStepIndex) {
                    return@forEachIndexed
                }

                var visible by remember { mutableStateOf(false) }
                LaunchedEffect(index) {
                    delay((index * 100L).milliseconds)
                    visible = true
                }

                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { -24 }
                ) {
                    val animatedAlpha by animateFloatAsState(
                        targetValue = if (step.status == StepStatus.PENDING) 0.7f else 1f,
                        animationSpec = tween(300),
                        label = "alpha"
                    )

                    Box(modifier = Modifier.graphicsLayer { alpha = animatedAlpha }) {
                        TimelineStep(
                            isFirst = index == 0,
                            isLast = index == steps.lastIndex && errorMessage == null,
                            title = step.title,
                            icon = step.icon,
                            status = step.status,
                            description = step.description,
                            action = if (step.needsUserAction &&
                                (step.status == StepStatus.RUNNING || step.status == StepStatus.WARNING)
                            ) {
                                { StepActionContent(step, viewModel, context) }
                            } else null
                        )
                    }
                }
            }

            if (errorMessage != null) {
                var logVisible by remember { mutableStateOf(false) }
                LaunchedEffect(errorMessage) {
                    delay((steps.size * 100L + 200L).milliseconds)
                    logVisible = true
                    delay(300.milliseconds)
                    scrollState.animateScrollTo(
                        scrollState.maxValue,
                        animationSpec = tween(500, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                    )
                }

                AnimatedVisibility(
                    visible = logVisible,
                    enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { -24 }
                ) {
                    Column {
                        if (outputLines.isNotEmpty()) {
                            TimelineLogCard(
                                isLast = false,
                                title = stringResource(R.string.error_report),
                                icon = Icons.Filled.Description,
                                command = command,
                                outputLines = outputLines,
                                context = context,
                                isSuccess = false,
                                errorMessage = errorMessage
                            )
                        }

                        TimelineActionStep(
                            isLast = false,
                            title = stringResource(R.string.retry),
                            icon = Icons.Filled.Refresh,
                            onClick = { viewModel.retry() }
                        )

                        TimelineActionStep(
                            isLast = true,
                            title = stringResource(R.string.back),
                            icon = CouiIcons.Filled.Back,
                            onClick = onClose
                        )
                    }
                }
            }

            if (isCompleted && outputLines.isNotEmpty()) {
                var logVisible by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay((steps.size * 100L + 200L).milliseconds)
                    logVisible = true
                    delay(300.milliseconds)
                    scrollState.animateScrollTo(
                        scrollState.maxValue,
                        animationSpec = tween(500, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                    )
                }

                AnimatedVisibility(
                    visible = logVisible,
                    enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { -24 }
                ) {
                    TimelineLogCard(
                        isLast = true,
                        title = stringResource(R.string.startup_log),
                        icon = Icons.Filled.Description,
                        command = command,
                        outputLines = outputLines,
                        context = context,
                        isSuccess = true
                    )
                }
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.O)
@Composable
private fun StepActionContent(
    step: StepData,
    viewModel: StarterViewModel,
    context: Context
) {
    val hasNotificationPermission by viewModel.hasNotificationPermission.collectAsState()
    val hasLocalNetworkPermission by viewModel.hasLocalNetworkPermission.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.setNotificationPermission(isGranted)
        if (!isGranted) {
            Toast.makeText(context, context.getString(R.string.need_notification_permission), Toast.LENGTH_LONG).show()
        }
    }

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.setLocalNetworkPermission(granted)
        if (!granted) {
            Toast.makeText(context, context.getString(R.string.need_local_network_permission), Toast.LENGTH_LONG).show()
        }
    }

    Column {
        Spacer(Modifier.height(12.dp))

        // Android 17 needs the local network grant before any mDNS discovery can
        // succeed, so offer a way back if the user dismissed or denied it.
        // 只在「端口检测」或「配对」步骤里显示：本机固定端口启动成功时
        // 完全不需要该权限，不应在任何步骤都显示权限提示。
        val detectPortTitle = stringResource(R.string.detect_adb_port)
        val pairingTitle = stringResource(R.string.wireless_debugging_pairing)
        val showLocalNetworkAction = !hasLocalNetworkPermission && !viewModel.isRootMode() &&
            (step.title == detectPortTitle || step.title == pairingTitle)
        if (showLocalNetworkAction) {
            Text(
                text = stringResource(R.string.need_local_network_permission),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(8.dp))
            CouiButton(
                onClick = { localNetworkPermissionLauncher.launch(LocalNetwork.PERMISSION) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.grant_permission), Modifier.padding(vertical = 4.dp))
            }
            Spacer(Modifier.height(12.dp))
        }

        when (step.title) {
            stringResource(R.string.enable_wireless_debugging) -> {
                if (viewModel.canEnableWirelessDebuggingDirectly()) {
                    CouiButton(
                        onClick = { viewModel.enableWirelessDebugging() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Wifi, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.enable_wireless_debugging), Modifier.padding(vertical = 4.dp))
                    }
                } else {
                    CouiButton(
                        onClick = { DeveloperOptions.open(context) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.open_dev_options), Modifier.padding(vertical = 4.dp))
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                CouiButton(style = CouiButtonStyle.Secondary, 
                    onClick = { viewModel.continueAfterSetup() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.already_enabled_continue), Modifier.padding(vertical = 4.dp))
                }
            }

            stringResource(R.string.grant_notification_permission) -> {
                if (!hasNotificationPermission) {
                    CouiButton(
                        onClick = {
                            if (atLeast33) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                try {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    Toast.makeText(context, context.getString(R.string.cannot_open_notification_settings), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.grant_permission), Modifier.padding(vertical = 4.dp))
                    }
                }
            }

            stringResource(R.string.wireless_debugging_pairing) -> {
                val isMiuiOrHyperOs = remember {
                    android.os.SystemProperties.get("ro.miui.ui.version.name").isNotEmpty() ||
                    android.os.SystemProperties.get("ro.mi.os.version.name").isNotEmpty()
                }
                if (isMiuiOrHyperOs) {
                    SettingsCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    stringResource(R.string.miui_pairing_warning_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    stringResource(R.string.miui_pairing_warning_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
                CouiButton(
                    onClick = { DeveloperOptions.open(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.open_wireless_debugging_settings), Modifier.padding(vertical = 4.dp))
                }

                Spacer(modifier = Modifier.height(12.dp))

                CouiButton(style = CouiButtonStyle.Secondary, 
                    onClick = { viewModel.continueAfterSetup() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.pairing_done_continue), Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun TimelineStep(
    isFirst: Boolean,
    isLast: Boolean,
    title: String,
    icon: ImageVector,
    status: StepStatus,
    description: String,
    action: (@Composable ColumnScope.() -> Unit)? = null
) {
    val isCompleted = status == StepStatus.COMPLETED
    val isRunning = status == StepStatus.RUNNING
    val isPending = status == StepStatus.PENDING
    val isError = status == StepStatus.ERROR
    val isWarning = status == StepStatus.WARNING

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(36.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        when {
                            isCompleted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                            isWarning -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f)
                            isRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.1f)
                        },
                        CircleShape
                    )
                    .padding(6.dp)
                    .background(
                        when {
                            isCompleted -> MaterialTheme.colorScheme.primary
                            isError -> MaterialTheme.colorScheme.error
                            isWarning -> MaterialTheme.colorScheme.tertiary
                            isRunning -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        },
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isCompleted -> Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    isError -> Icon(
                        imageVector = CouiIcons.Filled.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.size(16.dp)
                    )
                    isWarning -> Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                    isRunning -> CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
            if (!isLast) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(
                            when {
                                isCompleted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                                isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.3f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
                            }
                        )
                )
            }
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = 12.dp),
            shape = AppShape.shapes.cardLarge,
            color = when {
                isCompleted -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                isError -> MaterialTheme.colorScheme.errorContainer
                isWarning -> MaterialTheme.colorScheme.tertiaryContainer
                isRunning -> MaterialTheme.colorScheme.surfaceContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                when {
                                    isCompleted -> MaterialTheme.colorScheme.primaryContainer
                                    isError -> MaterialTheme.colorScheme.errorContainer
                                    isWarning -> MaterialTheme.colorScheme.tertiaryContainer
                                    isRunning -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                },
                                AppShape.shapes.iconSmall
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = when {
                                isCompleted -> MaterialTheme.colorScheme.primary
                                isError -> MaterialTheme.colorScheme.error
                                isWarning -> MaterialTheme.colorScheme.tertiary
                                isRunning -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        color = when {
                            isPending -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            isError -> MaterialTheme.colorScheme.onErrorContainer
                            isWarning -> MaterialTheme.colorScheme.onTertiaryContainer
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        isPending -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        isError -> MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                        isWarning -> MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                action?.invoke(this)
            }
        }
    }
}

@SuppressLint("StringFormatInvalid")
@Composable
private fun TimelineLogCard(
    isLast: Boolean,
    title: String,
    icon: ImageVector,
    command: String,
    outputLines: List<String>,
    context: Context,
    isSuccess: Boolean,
    errorMessage: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(36.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        if (isSuccess) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                        else MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                        CircleShape
                    )
                    .padding(6.dp)
                    .background(
                        if (isSuccess) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isSuccess) Icons.Default.Check else CouiIcons.Filled.Close,
                    contentDescription = null,
                    tint = if (isSuccess) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError,
                    modifier = Modifier.size(16.dp)
                )
            }
            if (!isLast) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(
                            if (isSuccess) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                            else MaterialTheme.colorScheme.error.copy(alpha = 0.3f)
                        )
                )
            }
        }
        Surface(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = 12.dp),
            shape = AppShape.shapes.cardLarge,
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                if (isSuccess) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.errorContainer,
                                AppShape.shapes.iconSmall
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isSuccess) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    CouiButton(style = CouiButtonStyle.Secondary, 
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            val packageInfo = try {
                                context.packageManager.getPackageInfo(context.packageName, 0)
                            } catch (_: Exception) { null }
                            val unknownStr = context.getString(R.string.unknown)
                            val versionName = packageInfo?.versionName ?: unknownStr
                            val versionCode = if (atLeast28) {
                                packageInfo?.longVersionCode?.toString() ?: unknownStr
                            } else {
                                @Suppress("DEPRECATION")
                                packageInfo?.versionCode?.toString() ?: unknownStr
                            }
                            val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                            val currentTime = dateFormat.format(java.util.Date())

                            val logText = buildString {
                                appendLine("=== Stellar ${if (isSuccess) context.getString(R.string.startup_log) else context.getString(R.string.error_report)} ===")
                                appendLine()
                                appendLine(context.getString(R.string.device_info))
                                appendLine(context.getString(R.string.device_model, "${Build.MANUFACTURER} ${Build.MODEL}"))
                                appendLine(context.getString(R.string.android_version, "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"))
                                appendLine(context.getString(R.string.app_version, "$versionName ($versionCode)"))
                                appendLine(context.getString(R.string.time_label, currentTime))
                                appendLine()
                                appendLine(context.getString(R.string.executed_command))
                                appendLine(command)
                                appendLine()
                                appendLine(context.getString(R.string.command_output))
                                outputLines.forEach { appendLine(it) }
                                if (!isSuccess && !errorMessage.isNullOrBlank()) {
                                    appendLine()
                                    appendLine(context.getString(R.string.error_info))
                                    appendLine(errorMessage)
                                }
                            }
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Stellar Log", logText))
                            Toast.makeText(context, context.getString(R.string.log_copied), Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.copy), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineActionStep(
    isLast: Boolean,
    title: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(36.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        CircleShape
                    )
                    .padding(6.dp)
                    .background(
                        MaterialTheme.colorScheme.primary,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
            if (!isLast) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                )
            }
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = 12.dp),
            shape = AppShape.shapes.cardLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            onClick = onClick
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            AppShape.shapes.iconSmall
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

internal class StarterViewModel(
    private val context: Context,
    private val isRoot: Boolean,
    private val host: String?,
    private val port: Int,
    private val hasSecureSettings: Boolean = false
) : ViewModel() {

    val canWriteSecureSettings: Boolean =
        hasSecureSettings ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED

    fun canEnableWirelessDebuggingDirectly(): Boolean {
        if (!canWriteSecureSettings) return false
        if (isWifiConnected()) return true
        // 之前开启过无线调试或保存过端口时，直接在当前流程内开启/继续，
        // 不跳转到系统开发者选项页面（端口可达性在 IO 线程中再判断）。
        if (Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1) return true
        return StellarSettings.getWirelessEndpoint() != null
    }

    private fun isWifiConnected(): Boolean {
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            ?: return false

        return try {
            val active = connectivityManager.activeNetwork
            if (active != null &&
                connectivityManager.getNetworkCapabilities(active)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            ) {
                return true
            }
            connectivityManager.allNetworks.any { network ->
                connectivityManager.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private val _steps = MutableStateFlow<List<StepData>>(emptyList())
    val steps: StateFlow<List<StepData>> = _steps.asStateFlow()

    private val _currentStepIndex = MutableStateFlow(0)
    val currentStepIndex: StateFlow<Int> = _currentStepIndex.asStateFlow()

    private val _isCompleted = MutableStateFlow(false)
    val isCompleted: StateFlow<Boolean> = _isCompleted.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _command = MutableStateFlow(if (isRoot) Starter.internalCommand else "adb shell ${Starter.userCommand}")
    val command: StateFlow<String> = _command.asStateFlow()

    private val _hasNotificationPermission = MutableStateFlow(
        if (atLeast33) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        }
    )
    val hasNotificationPermission: StateFlow<Boolean> = _hasNotificationPermission.asStateFlow()

    /**
     * Android 17 gates mDNS discovery behind ACCESS_LOCAL_NETWORK. Without it
     * wireless ADB discovery silently returns nothing, so the whole wireless
     * flow has to wait for the grant instead of retrying blindly.
     */
    private val _hasLocalNetworkPermission = MutableStateFlow(LocalNetwork.hasAccess(context))
    val hasLocalNetworkPermission: StateFlow<Boolean> = _hasLocalNetworkPermission.asStateFlow()

    /**
     * 仅在确实需要 mDNS 发现、且尚未向系统请求过权限时置为 true，
     * 由界面层弹出一次 ACCESS_LOCAL_NETWORK 授权框。
     */
    private val _localNetworkPermissionRequest = MutableStateFlow(false)
    val localNetworkPermissionRequest: StateFlow<Boolean> =
        _localNetworkPermissionRequest.asStateFlow()

    fun onLocalNetworkPermissionRequestHandled() {
        _localNetworkPermissionRequest.value = false
    }

    private val _outputLines = MutableStateFlow<List<String>>(emptyList())
    val outputLines: StateFlow<List<String>> = _outputLines.asStateFlow()

    private val adbWirelessHelper = AdbWirelessHelper()
    private var adbMdns: AdbMdns? = null
    private var detectedHost: String = host ?: "127.0.0.1"
    private var detectedPort: Int = 0
    /** 服务启动成功后在后台切换到的固定端口，-1 表示不切换。 */
    private var pendingPortSwitch: Int = -1
    /** 当前无线调试启动流程的标识，用于丢弃旧流程迟到的回调。 */
    private var adbAttemptToken: Int = 0
    private var binderWaitJob: Job? = null
    private var binderWaitToken: Int = 0
    private var binderAutoRetryCount: Int = 0

    override fun onCleared() {
        AdbConnectGuard.clearForegroundBusy()
        // 离开启动页时若仍在配对阶段，停止配对服务，避免它在后台继续 mDNS 搜索。
        if (pairingPhase == PairingPhase.PAIRING) {
            try {
                context.stopService(Intent(context, AdbPairingService::class.java))
            } catch (_: Throwable) {
            }
        }
        super.onCleared()
    }

    private companion object {
        const val BINDER_WAIT_TIMEOUT_MS = 6_000L
        const val MAX_BINDER_AUTO_RETRIES = 1
    }

    private enum class PairingPhase { NONE, ENABLE_WIRELESS, PAIRING }
    private var pairingPhase = PairingPhase.NONE

    /** True once the flow has been deferred waiting for the local network grant. */
    private var waitingForLocalNetwork = false

    init {
        initializeSteps()
        // 先尝试固定的本机 ADB 端口（本机 service.adb.tcp.port / 用户端口 /
        // 上次成功端口）。这些走 127.0.0.1，不需要 ACCESS_LOCAL_NETWORK，
        // 也不应该因为权限未授予而阻止启动。
        startProcess()
    }

    fun needsLocalNetworkPermission(): Boolean = !isRoot && !LocalNetwork.hasAccess(context)

    fun isRootMode(): Boolean = isRoot

    fun setLocalNetworkPermission(granted: Boolean) {
        _hasLocalNetworkPermission.value = granted
        if (granted) {
            if (waitingForLocalNetwork) {
                waitingForLocalNetwork = false
                _errorMessage.value = null
                _outputLines.value = emptyList()
                _isCompleted.value = false
                initializeSteps()
                startProcess()
            } else if (pairingPhase == PairingPhase.PAIRING) {
                // 配对服务同样依赖 mDNS；授权完成后立即开始搜索配对端口。
                if (atLeast30) startPairingService()
            }
            return
        }

        // Denied: stop here with an actionable message rather than looping.
        waitingForLocalNetwork = false
        viewModelScope.launch {
            val message = context.getString(R.string.need_local_network_permission)
            updateStep(0, StepStatus.WARNING, message, needsUserAction = true)
            _errorMessage.value = null
        }
    }

    private fun initializeSteps() {
        _currentStepIndex.value = 0
        _steps.value = if (isRoot) {
            listOf(
                StepData(context.getString(R.string.check_root_permission), Icons.Filled.Security, StepStatus.PENDING, context.getString(R.string.waiting_check)),
                StepData(context.getString(R.string.check_existing_service), Icons.Filled.Search, StepStatus.PENDING, context.getString(R.string.waiting_execute)),
                StepData(context.getString(R.string.start_service_process), Icons.Filled.RocketLaunch, StepStatus.PENDING, context.getString(R.string.waiting_execute)),
                StepData(context.getString(R.string.wait_binder_response), Icons.Filled.Sync, StepStatus.PENDING, context.getString(R.string.waiting_execute)),
                StepData(context.getString(R.string.start_complete), Icons.Filled.CheckCircle, StepStatus.PENDING, context.getString(R.string.waiting_complete))
            )
        } else {
            listOf(
                StepData(context.getString(R.string.detect_adb_port), Icons.Filled.Wifi, StepStatus.PENDING, context.getString(R.string.waiting_detect)),
                StepData(context.getString(R.string.detect_pairing_status), Icons.Filled.VpnKey, StepStatus.PENDING, context.getString(R.string.waiting_detect)),
                StepData(context.getString(R.string.connect_adb_service), Icons.Filled.Cable, StepStatus.PENDING, context.getString(R.string.waiting_connect)),
                StepData(context.getString(R.string.verify_connection), Icons.Filled.VerifiedUser, StepStatus.PENDING, context.getString(R.string.waiting_verify)),
                StepData(context.getString(R.string.check_existing_service), Icons.Filled.Search, StepStatus.PENDING, context.getString(R.string.waiting_execute)),
                StepData(context.getString(R.string.start_service_process), Icons.Filled.RocketLaunch, StepStatus.PENDING, context.getString(R.string.waiting_execute)),
                StepData(context.getString(R.string.wait_binder_response), Icons.Filled.Sync, StepStatus.PENDING, context.getString(R.string.waiting_execute)),
                StepData(context.getString(R.string.start_complete), Icons.Filled.CheckCircle, StepStatus.PENDING, context.getString(R.string.waiting_complete))
            )
        }
    }

    private fun updateStep(index: Int, status: StepStatus, description: String, needsUserAction: Boolean = false) {
        viewModelScope.launch {
            // State changes are applied immediately; Compose animations handle
            // the visual transition, so no artificial delay is needed here.
            val currentSteps = _steps.value.toMutableList()
            if (index in currentSteps.indices) {
                currentSteps[index] = currentSteps[index].copy(
                    status = status,
                    description = description,
                    needsUserAction = needsUserAction
                )
                _steps.value = currentSteps
                if (status == StepStatus.RUNNING) {
                    _currentStepIndex.value = index
                }
            }
        }
    }

    private fun insertStep(afterIndex: Int, step: StepData) {
        val currentSteps = _steps.value.toMutableList()
        if (afterIndex in -1 until currentSteps.size) {
            currentSteps.add(afterIndex + 1, step)
            _steps.value = currentSteps
        }
    }

    private fun addOutputLine(line: String) {
        viewModelScope.launch { _outputLines.value += line }
    }

    fun setNotificationPermission(granted: Boolean) {
        _hasNotificationPermission.value = granted
        if (granted) {
            val currentSteps = _steps.value
            val notificationStepIndex = currentSteps.indexOfFirst { it.title == context.getString(R.string.grant_notification_permission) }
            if (notificationStepIndex >= 0) {
                updateStep(notificationStepIndex, StepStatus.COMPLETED, context.getString(R.string.notification_permission_granted))
                val nextIndex = notificationStepIndex + 1
                if (nextIndex < currentSteps.size) {
                    updateStep(nextIndex, StepStatus.RUNNING, currentSteps[nextIndex].description, true)
                }
            }
            if (atLeast30 && !needsLocalNetworkPermission()) startPairingService()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun startPairingService() {
        val intent = AdbPairingService.startIntent(context)
        try {
            context.startForegroundService(intent)
        } catch (e: Throwable) {
            Log.e(AppConstants.TAG, "启动前台服务失败", e)
        }
    }

    fun enableWirelessDebugging() {
        viewModelScope.launch(Dispatchers.IO) {
            val stepIndex = _steps.value.indexOfFirst {
                it.title == context.getString(R.string.enable_wireless_debugging)
            }.let { if (it >= 0) it else _currentStepIndex.value }

            try {
                val cr = context.contentResolver
                val saved = StellarSettings.getWirelessEndpoint()
                val savedReachable = saved != null &&
                    adbWirelessHelper.isPortReachable(saved.first, saved.second)
                val systemPort = EnvironmentUtils.getAdbTcpPort()
                val systemReachable = systemPort in 1..65535 &&
                    adbWirelessHelper.isPortReachable("127.0.0.1", systemPort)
                val hasReachablePort = savedReachable || systemReachable

                // 已有可用端口（如之前切到的 1988 端口）时直接复用，
                // 不需要连接 Wi-Fi，也不改写无线调试开关，避免 adbd 重启换端口。
                if (!hasReachablePort) {
                    if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) != 1) {
                        Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1)
                    }
                    if (Settings.Global.getLong(cr, "adb_allowed_connection_time", 0L) != 0L) {
                        Settings.Global.putLong(cr, "adb_allowed_connection_time", 0L)
                    }
                    // 已开启时不要重复写入，避免 adbd 重启换端口。
                    if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) {
                        Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
                    }
                }

                val persistPort = when {
                    savedReachable -> saved!!.second
                    systemReachable -> systemPort
                    else -> StellarSettings.getPreferences()
                        .getString(StellarSettings.TCPIP_PORT, "")?.toIntOrNull()
                }
                if (persistPort != null && persistPort in 1..65535) {
                    launch(Dispatchers.IO) { AdbPortPersistence.persistIfNeeded(persistPort) }
                }
                launch(Dispatchers.Main) {
                    updateStep(stepIndex, StepStatus.COMPLETED, context.getString(R.string.already_enabled_continue))
                    // 已有可用端口时无需等待 adbd 重启，直接继续连接。
                    delay(if (hasReachablePort) 150L.milliseconds else 1000L.milliseconds)
                    continueAfterSetup()
                }
            } catch (e: Throwable) {
                Log.e(AppConstants.TAG, "Enable wireless debugging failed", e)
                launch(Dispatchers.Main) {
                    setError(e, stepIndex)
                }
            }
        }
    }

    fun continueAfterSetup() {
        viewModelScope.launch {
            when (pairingPhase) {
                PairingPhase.ENABLE_WIRELESS -> {
                    _outputLines.value = emptyList()
                    _errorMessage.value = null
                    pairingPhase = PairingPhase.NONE
                    initializeSteps()
                    delay(300.milliseconds)
                    startProcess()
                }
                PairingPhase.PAIRING -> {
                    // 配对完成后重新探测端口：启用无线调试后 adbd 会换到新的 TLS 端口，
                    // 不能复用进入配对前检测到的旧端口（可能是已失效的固定 TCP/IP 端口）。
                    _outputLines.value = emptyList()
                    _errorMessage.value = null
                    pairingPhase = PairingPhase.NONE
                    initializeSteps()
                    delay(300.milliseconds)
                    startProcess()
                }
                PairingPhase.NONE -> {
                    _outputLines.value = emptyList()
                    _errorMessage.value = null
                    initializeSteps()
                    delay(300.milliseconds)
                    startProcess()
                }
            }
        }
    }

    fun retry() {
        viewModelScope.launch {
            adbAttemptToken++
            binderWaitToken++
            binderWaitJob?.cancel()
            binderWaitJob = null
            binderAutoRetryCount = 0
            _outputLines.value = emptyList()
            _errorMessage.value = null
            _isCompleted.value = false
            initializeSteps()
            delay(500.milliseconds)
            startProcess()
        }
    }

    private fun startProcess() {
        AdbConnectGuard.markForegroundBusy()
        if (isRoot) {
            startRoot()
        } else {
            startDetection()
        }
    }

    @SuppressLint("StringFormatInvalid")
    private fun setSuccess() {
        viewModelScope.launch {
            binderAutoRetryCount = 0
            switchPortInBackground()
            StellarSettings.setLastLaunchMethod(
                if (isRoot) StellarSettings.LaunchMethod.ROOT
                else StellarSettings.LaunchMethod.ADB
            )
            val steps = _steps.value
            val lastIndex = steps.lastIndex
            steps.forEachIndexed { index, step ->
                if (step.status != StepStatus.COMPLETED && step.status != StepStatus.WARNING) {
                    updateStep(index, StepStatus.COMPLETED, if (index == lastIndex) context.getString(R.string.service_started_successfully) else context.getString(R.string.completed))
                }
            }
            AdbConnectGuard.clearForegroundBusy()
            _isCompleted.value = true
        }
    }

    private fun setError(error: Throwable, stepIndex: Int) {
        viewModelScope.launch {
            updateStep(stepIndex, StepStatus.ERROR, error.message ?: context.getString(R.string.execution_failed))
            _errorMessage.value = error.message ?: context.getString(R.string.unknown_error)
        }
    }

    @SuppressLint("StringFormatInvalid")
    private fun startDetection() {
        viewModelScope.launch(Dispatchers.IO) {
            launch(Dispatchers.Main) {
                updateStep(0, StepStatus.RUNNING, context.getString(R.string.detecting_adb_port))
            }

            val preferences = StellarSettings.getPreferences()
            val tcpipPortEnabled = preferences.getBoolean(StellarSettings.TCPIP_PORT_ENABLED, true)
            val customPort = preferences.getString(StellarSettings.TCPIP_PORT, "")?.toIntOrNull()
            val systemPort = EnvironmentUtils.getAdbTcpPort()
            val targetHost = host ?: "127.0.0.1"
            val trusted = StellarSettings.isWirelessTrusted()

            // 只做普通 TCP 连通性探测。不要用 hasAdbPermission() 做试探握手：
            // 它会在每个未授权的候选端口上触发一次系统「允许无线调试」弹窗。
            val candidates = LinkedHashSet<Pair<String, Int>>().apply {
                if (port in 1..65535) add(targetHost to port)
                StellarSettings.getWirelessEndpoint()?.let { (savedHost, savedPort) ->
                    if (savedPort in 1..65535) add(savedHost to savedPort)
                }
                if (tcpipPortEnabled) {
                    customPort?.takeIf { it in 1..65535 }?.let { add(targetHost to it) }
                }
                if (systemPort in 1..65535) {
                    add(targetHost to systemPort)
                }
            }

            val detected = candidates.firstOrNull { (candidateHost, candidatePort) ->
                adbWirelessHelper.isPortReachable(candidateHost, candidatePort)
            }
            if (detected != null) {
                detectedHost = detected.first
                detectedPort = detected.second
                // 记住该端口，确保重启后 adbd 也能直接监听它，无需先连 Wi-Fi。
                launch(Dispatchers.IO) { AdbPortPersistence.persistIfNeeded(detected.second) }
                launch(Dispatchers.Main) {
                    updateStep(0, StepStatus.COMPLETED, context.getString(R.string.port_available, detected.second))
                    if (trusted) {
                        updateStep(1, StepStatus.COMPLETED, context.getString(R.string.already_paired))
                    } else {
                        // 尚未记录配对状态时，直接用现有密钥尝试连接一次：
                        // 已授权过就静默成功；未授权时系统只会弹一次授权框，
                        // 失败后再进入配对流程。
                        updateStep(1, StepStatus.RUNNING, context.getString(R.string.waiting_connect))
                    }
                    delay(300.milliseconds)
                    startAdbSteps()
                }
                return@launch
            }

            if (atLeast30) {
                // 无线调试的 mDNS 发现依赖本地网络：Wi-Fi 未连接且没有本地网络
                // 权限时既搜不到服务，也不应为此弹出 Android 17 的权限框
                // （固定端口不受影响）。已获得权限时即使 Wi-Fi 检测失败也继续
                // 尝试发现，避免个别机型误判 Wi-Fi 状态后直接提示“未开启无线调试”。
                if (!isWifiConnected() && !LocalNetwork.hasAccess(context)) {
                    Log.i(AppConstants.TAG, "Wi-Fi 未连接，跳过 mDNS 端口发现")
                    launch(Dispatchers.Main) {
                        updateStep(0, StepStatus.WARNING, context.getString(R.string.no_port_detected))
                        showEnableWirelessAdbStep()
                    }
                    return@launch
                }

                // 上次端口都失效时，如已获得 WRITE_SECURE_SETTINGS，直接自动开启
                // 无线调试，再交给 mDNS 找到新端口；无需用户手动去设置页。
                if (ensureWirelessDebuggingEnabled()) {
                    Log.i(AppConstants.TAG, "检测到无线调试关闭，已自动开启")
                    delay(1500.milliseconds)
                }
                launch(Dispatchers.Main) {
                    startMdnsDetection()
                }
            } else {
                launch(Dispatchers.Main) {
                    updateStep(0, StepStatus.WARNING, context.getString(R.string.no_port_detected))
                    showEnableWirelessAdbStep()
                }
            }
        }
    }

    private fun ensureWirelessDebuggingEnabled(): Boolean {
        if (!canWriteSecureSettings || !isWifiConnected()) return false
        val cr = context.contentResolver
        if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1) return false
        return try {
            Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
            true
        } catch (e: Throwable) {
            Log.w(AppConstants.TAG, "自动开启无线调试失败", e)
            false
        }
    }

    @SuppressLint("StringFormatInvalid")
    @RequiresApi(Build.VERSION_CODES.R)
    private fun startMdnsDetection() {
        var handled = false
        val portObserver = Observer<Int> { discoveredPort ->
            if (discoveredPort in 1..65535 && !handled) {
                handled = true
                adbMdns?.stop()
                adbMdns = null

                viewModelScope.launch(Dispatchers.Main) {
                    val trusted = StellarSettings.isWirelessTrusted()
                    detectedHost = host ?: "127.0.0.1"
                    detectedPort = discoveredPort
                    updateStep(0, StepStatus.COMPLETED, context.getString(R.string.port_available, discoveredPort))

                    if (trusted) {
                        updateStep(1, StepStatus.COMPLETED, context.getString(R.string.already_paired))
                    } else {
                        updateStep(1, StepStatus.RUNNING, context.getString(R.string.waiting_connect))
                    }
                    delay(300.milliseconds)
                    startAdbSteps()
                }
            }
        }

        adbMdns = AdbMdns(
            context = context,
            serviceType = AdbMdns.TLS_CONNECT,
            observer = portObserver,
            onMaxRefresh = {
                if (!handled) {
                    handled = true
                    updateStep(0, StepStatus.WARNING, context.getString(R.string.no_port_detected))
                    showEnableWirelessAdbStep()
                }
            },
            maxRefreshCount = 2,
            totalTimeoutMillis = 6_000L,
            onPermissionRequired = {
                if (!handled) {
                    handled = true
                    _hasLocalNetworkPermission.value = false
                    // 用户在界面点「授予权限」后会重新开始检测。
                    waitingForLocalNetwork = true
                    updateStep(
                        0,
                        StepStatus.WARNING,
                        context.getString(R.string.need_local_network_permission),
                        needsUserAction = true
                    )
                    // Android 17 首次真正需要 mDNS 时才自动申请一次权限；
                    // 本机固定端口可达时根本走不到这里，因此不会再反复弹窗。
                    if (!StellarSettings.wasLocalNetworkPermissionRequested()) {
                        StellarSettings.markLocalNetworkPermissionRequested()
                        _localNetworkPermissionRequest.value = true
                    }
                }
            }
        ).apply { start() }
    }

    private fun showEnableWirelessAdbStep() {
        pairingPhase = PairingPhase.ENABLE_WIRELESS
        insertStep(0, StepData(
            title = context.getString(R.string.enable_wireless_debugging),
            icon = Icons.Filled.WifiOff,
            status = StepStatus.RUNNING,
            description = context.getString(R.string.enable_wireless_debugging_hint),
            needsUserAction = true
        ))
        _currentStepIndex.value = 1
    }

    /**
     * 确保配对服务已启动；Android 17 缺少 ACCESS_LOCAL_NETWORK 时 mDNS 会被系统静默拦截，
     * 此时自动请求一次权限，授权回调里会重新启动配对服务。
     */
    private fun ensurePairingServiceStarted() {
        if (!atLeast30) return
        if (_hasNotificationPermission.value && !needsLocalNetworkPermission()) {
            startPairingService()
            return
        }
        if (!LocalNetwork.hasAccess(context) && LocalNetwork.isRequired() &&
            !StellarSettings.wasLocalNetworkPermissionRequested()
        ) {
            StellarSettings.markLocalNetworkPermissionRequested()
            _localNetworkPermissionRequest.value = true
        }
    }

    private fun showPairingSteps() {
        AdbConnectGuard.markForegroundBusy()
        pairingPhase = PairingPhase.PAIRING
        val hasPermission = _hasNotificationPermission.value

        insertStep(1, StepData(
            title = context.getString(R.string.grant_notification_permission),
            icon = Icons.Filled.Notifications,
            status = if (hasPermission) StepStatus.COMPLETED else StepStatus.RUNNING,
            description = if (hasPermission) context.getString(R.string.notification_permission_granted) else context.getString(R.string.notification_permission_required),
            needsUserAction = !hasPermission
        ))

        insertStep(2, StepData(
            title = context.getString(R.string.wireless_debugging_pairing),
            icon = Icons.Filled.QrCode,
            status = if (hasPermission) StepStatus.RUNNING else StepStatus.PENDING,
            description = context.getString(R.string.pairing_instruction),
            needsUserAction = hasPermission
        ))

        _currentStepIndex.value = if (hasPermission) 2 else 1

        // The pairing service also relies on mDNS, so it needs the local
        // network grant as well.
        ensurePairingServiceStarted()
    }

    /**
     * 密钥被设备拒绝时回到配对流程。
     *
     * 只在真正收到 TLS 鉴权失败时调用，不会自动重试连接，
     * 避免系统授权弹窗连续出现。
     */
    private fun handlePairingRequired() {
        StellarSettings.markWirelessAuthFailed()
        viewModelScope.launch(Dispatchers.Main) {
            val pairingStepIndex = _steps.value.indexOfFirst {
                it.title == context.getString(R.string.wireless_debugging_pairing)
            }
            if (pairingStepIndex >= 0) {
                pairingPhase = PairingPhase.PAIRING
                updateStep(
                    pairingStepIndex,
                    StepStatus.ERROR,
                    context.getString(R.string.pairing_failed_retry),
                    needsUserAction = true
                )
                _errorMessage.value = null // 不显示错误卡片，让用户重试配对
                ensurePairingServiceStarted()
            } else {
                initializeSteps()
                if (detectedPort > 0) {
                    updateStep(
                        0,
                        StepStatus.COMPLETED,
                        context.getString(R.string.port_available, detectedPort)
                    )
                }
                updateStep(1, StepStatus.WARNING, context.getString(R.string.need_pairing))
                // updateStep 内部会异步写入 COMPLETED 状态，等它落盘后再插入配对步骤。
                delay(400.milliseconds)
                showPairingSteps()
            }
        }
    }

    private fun startAdbSteps() {
        adbAttemptToken++
        val attemptToken = adbAttemptToken
        val connectIndex = _steps.value.indexOfFirst { it.title == context.getString(R.string.connect_adb_service) }
        if (connectIndex >= 0) {
            updateStep(connectIndex, StepStatus.RUNNING, context.getString(R.string.connecting_ellipsis))
        }

        val targetHost = detectedHost
        val (shouldChange, newPort) = adbWirelessHelper.shouldChangePort(detectedPort)
        // 先直接在当前端口启动服务，端口切换放到启动成功后后台进行，
        // 避免 adbd 重启等待拖慢启动甚至卡住流程。
        pendingPortSwitch = if (!isRoot && shouldChange && newPort > 0 &&
            StellarSettings.isWirelessTrusted()
        ) newPort else -1

        viewModelScope.launch(Dispatchers.IO) {
            // 现有服务可能由 Root 或降权方式启动（SELinux 域不同），
            // ADB shell 无法直接 kill 它；先通过 Binder 让旧服务自行退出。
            if (!isRoot && Stellar.pingBinder()) {
                Log.i(AppConstants.TAG, "检测到现有 Stellar 服务，先通过 Binder 停止")
                addOutputLine("检测到现有 Stellar 服务，正在停止...")
                try {
                    Stellar.exit()
                } catch (e: Throwable) {
                    Log.w(AppConstants.TAG, "通过 Binder 停止现有服务失败", e)
                }
                var waited = 0L
                while (waited < 3000L && Stellar.pingBinder()) {
                    delay(100.milliseconds)
                    waited += 100L
                }
            }
            withContext(Dispatchers.Main) {
                if (attemptToken != adbAttemptToken) return@withContext
                startAdbConnection(targetHost, detectedPort, attemptToken)
            }
        }
    }

    private fun switchPortInBackground() {
        val newPort = pendingPortSwitch
        pendingPortSwitch = -1
        val host = detectedHost
        val oldPort = detectedPort
        if (newPort <= 0 || newPort == oldPort || isRoot) return
        Log.i(AppConstants.TAG, "服务已启动，后台切换 ADB 端口: $oldPort -> $newPort")
        adbWirelessHelper.changeTcpipPortAfterStart(
            host = host,
            port = oldPort,
            newPort = newPort,
            coroutineScope = viewModelScope,
            onOutput = { output -> addOutputLine(output) },
            onError = { error ->
                // 后台切换失败不影响已启动的服务，下次启动仍使用当前端口。
                Log.w(AppConstants.TAG, "后台端口切换失败，保留端口 $oldPort", error)
            },
            onSuccess = {
                Log.i(AppConstants.TAG, "端口已在后台切换到 $newPort")
                detectedPort = newPort
                StellarSettings.setWirelessEndpoint(host, newPort)
                viewModelScope.launch(Dispatchers.IO) { AdbPortPersistence.persistIfNeeded(newPort) }
            }
        )
    }

    private fun startAdbConnection(host: String, port: Int, attemptToken: Int) {
        addOutputLine("Connecting to $host:$port...")
        adbWirelessHelper.startStellarViaAdb(
            host = host, port = port, coroutineScope = viewModelScope,
            onOutput = { output ->
                if (attemptToken != adbAttemptToken) return@startStellarViaAdb
                addOutputLine(output)
                viewModelScope.launch(Dispatchers.Main) {
                    if (attemptToken != adbAttemptToken) return@launch
                    val steps = _steps.value
                    val connectIndex = steps.indexOfFirst { it.title == context.getString(R.string.connect_adb_service) }
                    val verifyIndex = steps.indexOfFirst { it.title == context.getString(R.string.verify_connection) }
                    val checkIndex = steps.indexOfFirst { it.title == context.getString(R.string.check_existing_service) }
                    val startIndex = steps.indexOfFirst { it.title == context.getString(R.string.start_service_process) }
                    val binderIndex = steps.indexOfFirst { it.title == context.getString(R.string.wait_binder_response) }

                    when {
                        output.contains("connected") -> {
                            if (connectIndex >= 0) updateStep(connectIndex, StepStatus.COMPLETED, context.getString(R.string.connection_success))
                            if (verifyIndex >= 0) updateStep(verifyIndex, StepStatus.COMPLETED, context.getString(R.string.verification_passed))
                        }
                        output.contains("检查现有服务") || output.contains("终止现有服务") -> {
                            if (connectIndex >= 0 && steps[connectIndex].status != StepStatus.COMPLETED) {
                                updateStep(connectIndex, StepStatus.COMPLETED, context.getString(R.string.connection_success))
                            }
                            if (verifyIndex >= 0 && steps[verifyIndex].status != StepStatus.COMPLETED) {
                                updateStep(verifyIndex, StepStatus.COMPLETED, context.getString(R.string.verification_passed))
                            }
                            if (checkIndex >= 0) updateStep(checkIndex, StepStatus.RUNNING, context.getString(R.string.checking_ellipsis))
                        }
                        output.contains("启动服务进程") -> {
                            if (checkIndex >= 0) updateStep(checkIndex, StepStatus.COMPLETED, context.getString(R.string.completed))
                            if (startIndex >= 0) updateStep(startIndex, StepStatus.RUNNING, context.getString(R.string.starting_ellipsis))
                            // 启动超时检查，2秒后如果还没开始等待 Binder，就自动开始
                            launch {
                                delay(2000.milliseconds)
                                if (attemptToken != adbAttemptToken) return@launch
                                val currentSteps = _steps.value
                                val currentBinderIndex = currentSteps.indexOfFirst { it.title == context.getString(R.string.wait_binder_response) }
                                if (currentBinderIndex >= 0 &&
                                    currentSteps[currentBinderIndex].status != StepStatus.RUNNING &&
                                    currentSteps[currentBinderIndex].status != StepStatus.COMPLETED) {
                                    val currentStartIndex = currentSteps.indexOfFirst { it.title == context.getString(R.string.start_service_process) }
                                    if (currentStartIndex >= 0) updateStep(currentStartIndex, StepStatus.COMPLETED, context.getString(R.string.completed))
                                    updateStep(currentBinderIndex, StepStatus.RUNNING, context.getString(R.string.waiting_response))
                                    waitForService()
                                }
                            }
                        }
                        // 服务进程已 fork，开始等待 Binder
                        output.contains("stellar_server 进程号为") || output.contains("stellar_starter 正常退出") -> {
                            if (startIndex >= 0) updateStep(startIndex, StepStatus.COMPLETED, context.getString(R.string.completed))
                            if (binderIndex >= 0 && steps[binderIndex].status != StepStatus.RUNNING &&
                                steps[binderIndex].status != StepStatus.COMPLETED) {
                                updateStep(binderIndex, StepStatus.RUNNING, context.getString(R.string.waiting_response))
                                waitForService()
                            }
                        }
                    }

                    output.lines().forEach { line ->
                        val trimmedLine = line.trim()
                        if (trimmedLine.startsWith("错误：")) {
                            setError(Exception(trimmedLine.substringAfter("错误：").trim()), _currentStepIndex.value)
                        }
                    }
                }
            },
            onError = { error ->
                if (attemptToken != adbAttemptToken) return@startStellarViaAdb
                if (_isCompleted.value) return@startStellarViaAdb
                addOutputLine("错误：${error.message}")
                // 只有 TLS 密钥被拒绝才需要重新配对。连接超时/断开不是
                // 未授权，不能把用户反复丢回配对流程或自动重试。
                if (error is SSLException || error is SocketTimeoutException ||
                    error is AdbAuthRequiredException) {
                    handlePairingRequired()
                } else {
                    viewModelScope.launch(Dispatchers.Main) {
                        val connectIndex = _steps.value.indexOfFirst { it.title == context.getString(R.string.connect_adb_service) }
                        setError(error, if (connectIndex >= 0) connectIndex else _currentStepIndex.value)
                    }
                }
            },
            onSuccess = {
                if (attemptToken != adbAttemptToken) return@startStellarViaAdb
                viewModelScope.launch(Dispatchers.Main) {
                    if (attemptToken != adbAttemptToken) return@launch
                    val steps = _steps.value
                    val binderIndex = steps.indexOfFirst { it.title == context.getString(R.string.wait_binder_response) }
                    if (binderIndex >= 0 && steps[binderIndex].status != StepStatus.RUNNING &&
                        steps[binderIndex].status != StepStatus.COMPLETED) {
                        val connectIndex = steps.indexOfFirst { it.title == context.getString(R.string.connect_adb_service) }
                        val verifyIndex = steps.indexOfFirst { it.title == context.getString(R.string.verify_connection) }
                        val checkIndex = steps.indexOfFirst { it.title == context.getString(R.string.check_existing_service) }
                        val startIndex = steps.indexOfFirst { it.title == context.getString(R.string.start_service_process) }

                        if (connectIndex >= 0) updateStep(connectIndex, StepStatus.COMPLETED, context.getString(R.string.connection_success))
                        if (verifyIndex >= 0) updateStep(verifyIndex, StepStatus.COMPLETED, context.getString(R.string.verification_passed))
                        if (checkIndex >= 0) updateStep(checkIndex, StepStatus.COMPLETED, context.getString(R.string.completed))
                        if (startIndex >= 0) updateStep(startIndex, StepStatus.COMPLETED, context.getString(R.string.completed))
                        updateStep(binderIndex, StepStatus.RUNNING, context.getString(R.string.waiting_response))
                        waitForService()
                    }
                }
            }
        )
    }

    private fun startRoot() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                launch(Dispatchers.Main) {
                    updateStep(0, StepStatus.RUNNING, context.getString(R.string.checking_root_permission))
                }

                if (!Shell.getShell().isRoot) {
                    Shell.getCachedShell()?.close()
                    if (!Shell.getShell().isRoot) {
                        launch(Dispatchers.Main) {
                            setError(NotRootedException(), 0)
                        }
                        return@launch
                    }
                }

                launch(Dispatchers.Main) {
                    updateStep(0, StepStatus.COMPLETED, context.getString(R.string.root_permission_acquired))
                    updateStep(1, StepStatus.RUNNING, context.getString(R.string.checking_ellipsis))
                }

                addOutputLine("$ ${Starter.internalCommand}")
                Shell.cmd(Starter.internalCommand).to(object : CallbackList<String?>() {
                    override fun onAddElement(line: String?) {
                        line?.let {
                            addOutputLine(it)
                            viewModelScope.launch(Dispatchers.Main) {
                                when {
                                    it.contains("检查现有服务") || it.contains("终止现有服务") -> {
                                        updateStep(1, StepStatus.RUNNING, context.getString(R.string.checking_ellipsis))
                                    }
                                    it.contains("启动服务进程") -> {
                                        updateStep(1, StepStatus.COMPLETED, context.getString(R.string.completed))
                                        updateStep(2, StepStatus.RUNNING, context.getString(R.string.starting_ellipsis))
                                    }
                                    it.contains("stellar_starter 正常退出") -> {
                                        updateStep(2, StepStatus.COMPLETED, context.getString(R.string.completed))
                                        updateStep(3, StepStatus.RUNNING, context.getString(R.string.waiting_response))
                                        waitForService()
                                    }
                                }
                            }
                        }
                    }
                }).submit { result ->
                    if (result.code != 0) {
                        val errorMsg = getErrorMessage(result.code)
                        addOutputLine("错误：$errorMsg")
                        viewModelScope.launch(Dispatchers.Main) {
                            setError(Exception(errorMsg), 2)
                        }
                    }
                }
            } catch (e: Exception) {
                addOutputLine("Error: ${e.message}")
                launch(Dispatchers.Main) {
                    setError(e, 0)
                }
            }
        }
    }

    @SuppressLint("StringFormatInvalid")
    private fun getErrorMessage(code: Int): String = when (code) {
        9 -> context.getString(R.string.error_cannot_kill_process)
        3 -> context.getString(R.string.error_cannot_set_classpath)
        4 -> context.getString(R.string.error_cannot_create_process)
        5 -> context.getString(R.string.error_app_process_failed)
        6 -> context.getString(R.string.error_permission_insufficient)
        7 -> context.getString(R.string.error_cannot_get_app_path)
        10 -> context.getString(R.string.error_selinux_blocked)
        else -> context.getString(R.string.error_start_failed_exit_code, code)
    }

    private fun waitForService() {
        binderWaitJob?.cancel()
        val waitToken = ++binderWaitToken
        binderWaitJob = viewModelScope.launch {
            var binderReceived = false
            val listener = object : Stellar.OnBinderReceivedListener {
                override fun onBinderReceived() {
                    if (!binderReceived && waitToken == binderWaitToken) {
                        binderReceived = true
                        Stellar.removeBinderReceivedListener(this)
                        setSuccess()
                    }
                }
            }
            Stellar.addBinderReceivedListener(listener)

            if (Stellar.pingBinder()) {
                binderReceived = true
                Stellar.removeBinderReceivedListener(listener)
                setSuccess()
                return@launch
            }

            // 系统繁忙时服务进程可能较慢才投递 Binder，留足等待时间。
            val maxWaitTime = 30000L
            val checkInterval = 300L
            var elapsed = 0L
            var autoRetried = false

            while (elapsed < maxWaitTime && !binderReceived) {
                delay(checkInterval.milliseconds)
                if (waitToken != binderWaitToken) {
                    Stellar.removeBinderReceivedListener(listener)
                    return@launch
                }
                elapsed += checkInterval

                if (!binderReceived && Stellar.pingBinder()) {
                    binderReceived = true
                    Stellar.removeBinderReceivedListener(listener)
                    setSuccess()
                    return@launch
                }

                if (hasErrorInOutput()) {
                    Stellar.removeBinderReceivedListener(listener)
                    setError(Exception(getLastErrorMessage()), if (isRoot) 3 else 6)
                    return@launch
                }

                // 开机后首次启动时服务初始化可能较慢；等待 6 秒仍没有 Binder
                // 就自动重新运行一次无线调试启动流程，而不是一直等到 30 秒超时。
                if (!isRoot && !autoRetried && elapsed >= BINDER_WAIT_TIMEOUT_MS &&
                    binderAutoRetryCount < MAX_BINDER_AUTO_RETRIES
                ) {
                    autoRetried = true
                    Stellar.removeBinderReceivedListener(listener)
                    binderAutoRetryCount++
                    Log.i(AppConstants.TAG, "等待 Binder 响应超时 6 秒，自动重新运行无线调试（第 $binderAutoRetryCount 次）")
                    addOutputLine("等待 Binder 响应超时 6 秒，自动重新运行无线调试（第 $binderAutoRetryCount 次）")
                    restartWirelessDebuggingAfterBinderTimeout()
                    return@launch
                }
            }

            if (!binderReceived) {
                Stellar.removeBinderReceivedListener(listener)
                setError(Exception(context.getString(R.string.error_wait_service_timeout)), if (isRoot) 3 else 6)
            }
        }
    }

    /**
     * 「等待 Binder 响应」超过 6 秒时自动重新走一遍无线调试启动流程。
     * 手动重试会清零自动重试计数，避免反复杀死正在初始化的服务进程。
     */
    private fun restartWirelessDebuggingAfterBinderTimeout() {
        binderWaitToken++
        adbAttemptToken++
        binderWaitJob = null
        _errorMessage.value = null
        _isCompleted.value = false
        viewModelScope.launch {
            initializeSteps()
            delay(300.milliseconds)
            startProcess()
        }
    }

    private fun hasErrorInOutput(): Boolean = _outputLines.value.any {
        it.contains("错误：") || it.contains("Error:") ||
        it.contains("Exception") || it.contains("FATAL")
    }

    private fun getLastErrorMessage(): String {
        val errorLines = _outputLines.value.filter {
            it.contains("错误：") || it.contains("Error:")
        }
        return if (errorLines.isNotEmpty()) {
            errorLines.last().substringAfter("错误：").substringAfter("Error:").trim()
        } else context.getString(R.string.error_start_failed_check_logs)
    }
}

internal class StarterViewModelFactory(
    private val context: Context,
    private val isRoot: Boolean,
    private val host: String?,
    private val port: Int,
    private val hasSecureSettings: Boolean = false
) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return StarterViewModel(context, isRoot, host, port, hasSecureSettings) as T
    }
}
