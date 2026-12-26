package com.example.gateway.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.AloGatewayApp
import com.example.gateway.update.AppUpdateState
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.gateway.calling.ui.CallingScreen
import com.example.gateway.calling.ui.CallingViewModel
import com.example.gateway.service.SmsGatewayService
import com.example.gateway.sms.PermissionManager
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.screens.ApiHubScreen
import com.example.gateway.ui.screens.ApiKeysScreen
import com.example.gateway.ui.screens.BackendEndpointScreen
import com.example.gateway.ui.screens.DispatchConsoleScreen
import com.example.gateway.ui.screens.EnrollmentScreen
import com.example.gateway.ui.screens.OverviewScreen
import com.example.gateway.ui.screens.QueueScreen
import com.example.gateway.ui.screens.SecurityScreen
import com.example.gateway.ui.screens.SimsScreen
import com.example.gateway.ui.screens.WebhookConfigScreen
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.EmeraldSignal

const val ROUTE_OVERVIEW = "overview"
const val ROUTE_CALLS = "calls"
const val ROUTE_QUEUE = "queue"
const val ROUTE_SIMS = "sims"
const val ROUTE_API_HUB = "api_hub"
const val ROUTE_SECURITY = "security"
const val ROUTE_ENROLLMENT = "enrollment"
const val ROUTE_DISPATCH_CONSOLE = "dispatch_console"
const val ROUTE_WEBHOOKS = "webhooks"
const val ROUTE_API_KEYS = "api_keys"
const val ROUTE_BACKEND_ENDPOINT = "backend_endpoint"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String
)

private val BOTTOM_DESTINATIONS = listOf(
    NavDestination(ROUTE_OVERVIEW, R.string.nav_overview, Icons.Default.Dashboard, "nav_overview"),
    NavDestination(ROUTE_CALLS, R.string.nav_calls, Icons.Default.Call, "nav_calls"),
    NavDestination(ROUTE_QUEUE, R.string.nav_queue, Icons.Default.ListAlt, "nav_queue"),
    NavDestination(ROUTE_SIMS, R.string.nav_sims, Icons.Default.SimCard, "nav_sims"),
    NavDestination(ROUTE_API_HUB, R.string.nav_console, Icons.Default.Api, "nav_api_hub")
)

private val RAIL_DESTINATIONS = BOTTOM_DESTINATIONS +
    listOf(
        NavDestination(ROUTE_DISPATCH_CONSOLE, R.string.nav_dispatch_console, Icons.AutoMirrored.Filled.Send, "nav_dispatch_console"),
        NavDestination(ROUTE_WEBHOOKS, R.string.nav_webhooks, Icons.Default.Webhook, "nav_webhooks"),
        NavDestination(ROUTE_API_KEYS, R.string.nav_api_keys, Icons.Default.Key, "nav_api_keys"),
        NavDestination(ROUTE_BACKEND_ENDPOINT, R.string.nav_backend_endpoint, Icons.Default.CloudSync, "nav_backend_endpoint"),
        NavDestination(ROUTE_SECURITY, R.string.nav_settings, Icons.Default.Security, "nav_security")
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AloGatewayRoot(
    viewModel: GatewayViewModel,
    callingViewModel: CallingViewModel,
    incomingProvisioningUri: String? = null,
    onConsumeProvisioningUri: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val callingState by callingViewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_OVERVIEW
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val app = context.applicationContext as? AloGatewayApp
    val appUpdateManager = app?.container?.appUpdateManager
    val prefsStore = app?.container?.prefsStore
    val updateScope = rememberCoroutineScope()
    val updateState by (appUpdateManager?.state?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<AppUpdateState>(AppUpdateState.Idle) })
    var didRunAutoUpdateCheck by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, appUpdateManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appUpdateManager?.recheckInstallPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.config.serverBaseUrl, state.config.customUpdateUrl, state.config.autoCheckUpdates) {
        if (!didRunAutoUpdateCheck && state.config.autoCheckUpdates && appUpdateManager != null &&
            (state.config.serverBaseUrl.isNotBlank() || state.config.customUpdateUrl.isNotBlank())
        ) {
            didRunAutoUpdateCheck = true
            prefsStore?.recordUpdateCheckTimestamp()
            appUpdateManager.checkForUpdates(
                serverBaseUrl = state.config.serverBaseUrl,
                customUpdateUrl = state.config.customUpdateUrl,
                silentIfUnconfigured = true
            )
        }
    }

    LaunchedEffect(updateState) {
        val available = updateState as? AppUpdateState.UpdateAvailable ?: return@LaunchedEffect
        val res = snackbarHostState.showSnackbar(
            message = "Update v${available.release.versionName} is ready for in-place upgrade.",
            actionLabel = "Update",
            duration = SnackbarDuration.Long
        )
        if (res == SnackbarResult.ActionPerformed) {
            navController.navigate(ROUTE_SECURITY) { launchSingleTop = true }
        }
    }

    val permissionManager = remember(context) { PermissionManager(context) }
    val requiredPermissions = remember {
        PermissionManager.requiredGatewayPermissions()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionManager.handlePermissionResult(results)
        viewModel.refreshTelemetry()
    }

    LaunchedEffect(state.bannerMessage) {
        val msg = state.bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissBanner()
    }

    LaunchedEffect(callingState.bannerMessage) {
        val msg = callingState.bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        callingViewModel.dismissBanner()
    }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(incomingProvisioningUri) {
        val uri = incomingProvisioningUri ?: return@LaunchedEffect
        if (viewModel.handleIncomingProvisioningUri(uri)) {
            navigateTo(ROUTE_ENROLLMENT)
        }
        onConsumeProvisioningUri()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = stringResource(R.string.gateway_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        StatusPill(
                            label = if (state.config.isGatewayRunning) "ONLINE" else "PRIVATE",
                            toneColor = if (state.config.isGatewayRunning) EmeraldSignal else AmberTelemetry
                        )
                        IconButton(
                            onClick = { navigateTo(ROUTE_SECURITY) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("nav_security")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = stringResource(R.string.nav_settings)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar {
                        BOTTOM_DESTINATIONS.forEach { dest ->
                            NavigationBarItem(
                                selected = currentRoute == dest.route,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = dest.icon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        RAIL_DESTINATIONS.forEach { dest ->
                            NavigationRailItem(
                                selected = currentRoute == dest.route,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = dest.icon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_OVERVIEW,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)
                    ) {
                        composable(ROUTE_OVERVIEW) {
                            OverviewScreen(
                                state = state,
                                onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                                onToggleGateway = {
                                    if (state.config.isGatewayRunning) {
                                        SmsGatewayService.stop(context)
                                    } else {
                                        SmsGatewayService.start(context)
                                    }
                                },
                                onPollNow = viewModel::pollJobsNow,
                                onSendHeartbeat = viewModel::sendHeartbeatNow,
                                onRegisterNode = viewModel::registerGatewayNode,
                                onEnrollDevice = viewModel::enrollDevice,
                                onDismissRevealedNodeSecret = viewModel::clearRevealedNodeCredentials,
                                onOpenEnrollment = { navigateTo(ROUTE_ENROLLMENT) },
                                onOpenDispatchConsole = { navigateTo(ROUTE_DISPATCH_CONSOLE) },
                                onOpenDeliveryReports = { navigateTo(ROUTE_QUEUE) },
                                onOpenWebhooks = { navigateTo(ROUTE_WEBHOOKS) },
                                onOpenApiKeys = { navigateTo(ROUTE_API_KEYS) },
                                onOpenBackendEndpoint = { navigateTo(ROUTE_BACKEND_ENDPOINT) },
                                onRefreshHealth = viewModel::refreshSystemHealth,
                                onPushTelemetryNow = viewModel::pushSimTelemetryNow
                            )
                        }
                        composable(ROUTE_CALLS) {
                            CallingScreen(
                                viewModel = callingViewModel,
                                onNavigateToFallbackChat = { navigateTo(ROUTE_QUEUE) }
                            )
                        }
                        composable(ROUTE_QUEUE) {
                            QueueScreen(
                                state = state,
                                onSendTestSms = viewModel::sendLocalTestSms,
                                onQueueDbTask = viewModel::enqueuePendingSmsTask,
                                onRetryJob = viewModel::retrySmsJob,
                                onRetryAllFailed = viewModel::retryAllFailedJobs,
                                onOpenDispatchConsole = { navigateTo(ROUTE_DISPATCH_CONSOLE) }
                            )
                        }
                        composable(ROUTE_SIMS) {
                            SimsScreen(
                                state = state,
                                onRefreshSims = viewModel::refreshTelemetry,
                                onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                                onToggleSim = viewModel::toggleSimEnabled,
                                onUpdateLimit = viewModel::updateSimLimit,
                                onSelectPreferredSim = viewModel::setPreferredSim,
                                onOpenWebhooks = { navigateTo(ROUTE_WEBHOOKS) },
                                onPushTelemetryNow = viewModel::pushSimTelemetryNow,
                                onSaveManualSimNumber = viewModel::saveManualSimNumber
                            )
                        }
                        composable(ROUTE_API_HUB) {
                            ApiHubScreen(
                                state = state,
                                callingState = callingState,
                                callingViewModel = callingViewModel,
                                onAddSenderChannel = viewModel::addSenderChannel,
                                onToggleSenderChannel = viewModel::toggleSenderChannel,
                                onDeleteSenderChannel = viewModel::deleteSenderChannel,
                                onDispatchFreeOtp = viewModel::dispatchFreeStudentOtp,
                                onVerifyFreeOtp = viewModel::verifyFreeStudentOtp,
                                onToggleLocalServer = viewModel::toggleLocalHttpServer,
                                onRotateLocalApiKey = viewModel::rotateLocalApiKey,
                                onToggleRevealLocalKey = viewModel::toggleRevealLocalApiKey,
                                onAddWebhook = viewModel::addWebhookEndpoint,
                                onToggleWebhook = viewModel::toggleWebhookEndpoint,
                                onDeleteWebhook = viewModel::deleteWebhookEndpoint,
                                onTestWebhook = viewModel::testWebhookEndpoint,
                                onSaveE2ee = viewModel::saveE2eeConfig,
                                onSaveApiKey = viewModel::savePublicApiKey,
                                onCheckHealth = viewModel::checkPublicHealth,
                                onFetchUsage = viewModel::fetchPublicUsage,
                                onSendSms = viewModel::sendPublicApiSms,
                                onSendEmail = viewModel::sendPublicApiEmail,
                                onSendOtp = viewModel::sendPublicApiOtp,
                                onVerifyOtp = viewModel::verifyPublicApiOtp,
                                onRunAloReAnalysis = viewModel::runAloReAnalysis,
                                onDeleteBlueprint = viewModel::deleteAloReBlueprint,
                                onAddAiGateway = viewModel::addAiGateway,
                                onToggleAiGateway = viewModel::toggleAiGateway,
                                onProbeAiGateway = viewModel::probeAiGateway,
                                onDeleteAiGateway = viewModel::deleteAiGateway,
                                onRunAiPrompt = viewModel::runAiCodingPrompt
                            )
                        }
                        composable(ROUTE_SECURITY) {
                            SecurityScreen(
                                state = state,
                                onRotateToken = viewModel::rotateDeviceToken,
                                onRevokeDevice = viewModel::revokeDevice,
                                onToggleRevealNodeCredentials = viewModel::toggleRevealNodeCredentials,
                                onRegenerateNodeSecret = {
                                    viewModel.registerGatewayNode(
                                        serverUrl = state.config.serverBaseUrl,
                                        deviceName = state.config.deviceName,
                                        organizationId = state.config.organizationId.ifBlank { "ALO_CRM" },
                                        regenerateDeviceId = false
                                    )
                                },
                                onSaveSettings = viewModel::saveServerSettings,
                                onOpenEnrollment = { navigateTo(ROUTE_ENROLLMENT) },
                                onOpenApiKeys = { navigateTo(ROUTE_API_KEYS) },
                                onOpenBackendEndpoint = { navigateTo(ROUTE_BACKEND_ENDPOINT) },
                                updateState = updateState,
                                onCheckForUpdates = {
                                    updateScope.launch {
                                        prefsStore?.recordUpdateCheckTimestamp()
                                        appUpdateManager?.checkForUpdates(
                                            serverBaseUrl = state.config.serverBaseUrl,
                                            customUpdateUrl = state.config.customUpdateUrl,
                                            silentIfUnconfigured = false
                                        )
                                    }
                                },
                                onDownloadUpdate = { release ->
                                    updateScope.launch {
                                        appUpdateManager?.downloadAndVerifyUpdate(release)
                                    }
                                },
                                onOpenInstallPermission = {
                                    appUpdateManager?.openInstallUnknownAppsSettings()
                                },
                                onInstallUpdate = { release, apkPath ->
                                    updateScope.launch {
                                        appUpdateManager?.installVerifiedUpdate(release, apkPath)
                                    }
                                },
                                onSaveUpdateSettings = { autoCheck, customUrl ->
                                    updateScope.launch {
                                        prefsStore?.saveUpdateSettings(autoCheck, customUrl)
                                        snackbarHostState.showSnackbar("Update settings saved.")
                                    }
                                }
                            )
                        }
                        composable(ROUTE_ENROLLMENT) {
                            EnrollmentScreen(
                                state = state,
                                onBack = {
                                    if (!navController.popBackStack()) {
                                        navigateTo(ROUTE_OVERVIEW)
                                    }
                                },
                                onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                                onEnrollDevice = viewModel::enrollDevice,
                                onRegisterNode = viewModel::registerGatewayNode,
                                onToggleRevealNodeCredentials = viewModel::toggleRevealNodeCredentials,
                                onClearPendingPayload = viewModel::clearPendingProvisioningPayload,
                                onClaimPlatformPairing = viewModel::claimPlatformPairingSession,
                                onOpenBackendEndpoint = { navigateTo(ROUTE_BACKEND_ENDPOINT) }
                            )
                        }
                        composable(ROUTE_DISPATCH_CONSOLE) {
                            DispatchConsoleScreen(
                                state = state,
                                onBack = {
                                    if (!navController.popBackStack()) {
                                        navigateTo(ROUTE_OVERVIEW)
                                    }
                                },
                                onDispatchBatch = viewModel::dispatchBatchSms,
                                onProcessQueueNow = viewModel::pollJobsNow,
                                onDispatchQueuedJobNow = viewModel::dispatchQueuedJobNow,
                                onPrioritizeJob = viewModel::prioritizeQueuedJob,
                                onCancelQueuedJob = viewModel::cancelQueuedJob,
                                onRetryJob = viewModel::retrySmsJob,
                                onRetryAllFailed = viewModel::retryAllFailedJobs,
                                onClearPendingQueue = viewModel::clearPendingBatchQueue,
                                onOpenDeliveryReports = { navigateTo(ROUTE_QUEUE) }
                            )
                        }
                        composable(ROUTE_WEBHOOKS) {
                            WebhookConfigScreen(
                                state = state,
                                onBack = {
                                    if (!navController.popBackStack()) {
                                        navigateTo(ROUTE_OVERVIEW)
                                    }
                                },
                                onAddWebhook = viewModel::addWebhookEndpoint,
                                onUpdateWebhookEvents = viewModel::updateWebhookEndpointEvents,
                                onToggleWebhook = viewModel::toggleWebhookEndpoint,
                                onDeleteWebhook = viewModel::deleteWebhookEndpoint,
                                onTestWebhook = viewModel::testWebhookEndpoint,
                                onSaveMqttConfig = viewModel::saveMqttConfig,
                                onTestMqttPublish = viewModel::testMqttPublish,
                                onPushSimTelemetryNow = viewModel::pushSimTelemetryNow
                            )
                        }
                        composable(ROUTE_API_KEYS) {
                            ApiKeysScreen(
                                state = state,
                                onBack = {
                                    if (!navController.popBackStack()) {
                                        navigateTo(ROUTE_OVERVIEW)
                                    }
                                },
                                onSaveBackendAuth = viewModel::saveBackendAuthConfig,
                                onGenerateBackendToken = viewModel::generateBackendApiToken,
                                onToggleRevealTokens = viewModel::toggleRevealApiAuthTokens,
                                onVerifyAuth = viewModel::verifyBackendApiAuth,
                                onClearTokens = viewModel::clearAllApiAuthTokens,
                                onRotateDeviceToken = viewModel::rotateDeviceToken,
                                onRotateLocalApiKey = viewModel::rotateLocalApiKey,
                                onToggleRevealLocalApiKey = viewModel::toggleRevealLocalApiKey
                            )
                        }
                        composable(ROUTE_BACKEND_ENDPOINT) {
                            BackendEndpointScreen(
                                state = state,
                                onBack = {
                                    if (!navController.popBackStack()) {
                                        navigateTo(ROUTE_OVERVIEW)
                                    }
                                },
                                onSaveEndpoint = viewModel::saveBackendEndpointConfig,
                                onProbeEndpoint = viewModel::probeBackendEndpoint,
                                onOpenQrPairing = { navigateTo(ROUTE_ENROLLMENT) },
                                onOpenApiKeys = { navigateTo(ROUTE_API_KEYS) }
                            )
                        }
                    }
                }
            }
        }
    }
}
