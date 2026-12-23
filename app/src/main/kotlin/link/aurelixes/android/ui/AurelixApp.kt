package link.aurelixes.android.ui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import link.aurelixes.android.BuildConfig
import link.aurelixes.android.R
import link.aurelixes.android.core.service.AuthSessionState
import link.aurelixes.android.core.service.AvailableUpdate
import link.aurelixes.android.core.shared.AppLanguage
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.AppThemeMode
import link.aurelixes.android.core.shared.ByteFormatter
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.MembershipSummary
import link.aurelixes.android.core.shared.ProxyNode
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.SubscriptionUserInfo
import link.aurelixes.android.core.shared.VpnConnectionState
import link.aurelixes.android.ui.i18n.localizedLabel
import link.aurelixes.android.ui.i18n.localizedMessage
import link.aurelixes.android.ui.i18n.localizedStatus
import link.aurelixes.android.ui.theme.AurelixMetrics
import link.aurelixes.android.ui.theme.AurelixTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private object Routes {
    const val DASHBOARD = "dashboard"
    const val NODES = "nodes"
    const val SETTINGS = "settings"
    const val DEVICES = "devices"
    const val BYPASS = "bypass"
}

@Composable
fun AurelixApp(
    viewModel: AurelixViewModel,
    onRequestToggleVpn: () -> Unit,
    onOpenOAuthBrowser: (String) -> Unit,
    onOpenRegisterPage: () -> Unit,
    onOpenPricingPage: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val darkTheme = when (state.themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }

    LocalizedContextProvider(language = state.language) {
        AurelixTheme(darkTheme = darkTheme) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = AurelixTheme.colors.canvas,
            ) {
                when (state.authState) {
                    AuthSessionState.SignedOut,
                    AuthSessionState.Authenticating,
                    -> {
                        AuthGateScreen(
                            isAuthenticating = state.authState is AuthSessionState.Authenticating,
                            language = state.language,
                            notice = state.activeNotice,
                            onSignIn = viewModel::signIn,
                            onOAuthSignIn = {
                                val url = viewModel.createOAuthAuthorizeUrl()
                                onOpenOAuthBrowser(url)
                            },
                            onOpenRegister = onOpenRegisterPage,
                            onSelectLanguage = viewModel::setLanguage,
                        )
                    }

                    is AuthSessionState.SignedIn -> {
                        val navController = rememberNavController()
                        NavHost(
                            navController = navController,
                            startDestination = Routes.DASHBOARD,
                        ) {
                            composable(Routes.DASHBOARD) {
                                DashboardScreen(
                                    state = state,
                                    onToggleConnect = onRequestToggleVpn,
                                    onSelectRoutingMode = viewModel::setRoutingMode,
                                    onSelectMembership = viewModel::selectMembership,
                                    onOpenNodes = { navController.navigate(Routes.NODES) },
                                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                                    onOpenDevices = {
                                        viewModel.loadDevices()
                                        navController.navigate(Routes.DEVICES)
                                    },
                                    onOpenPricing = onOpenPricingPage,
                                    onDownloadUpdate = onDownloadAndInstallUpdate,
                                    onRefreshProfile = { viewModel.refreshProfile(force = false) },
                                )
                            }
                            composable(Routes.NODES) {
                                NodesScreen(
                                    state = state,
                                    onBack = { navController.popBackStack() },
                                    onRefresh = { viewModel.refreshProfile(force = false) },
                                    onRunLatencyTest = viewModel::runLatencyTest,
                                    onSelectAuto = {
                                        viewModel.selectAutoNode()
                                        navController.popBackStack()
                                    },
                                    onSelectNode = { groupId, nodeId ->
                                        viewModel.selectNode(groupId, nodeId)
                                        navController.popBackStack()
                                    },
                                )
                            }
                            composable(Routes.SETTINGS) {
                                SettingsScreen(
                                    state = state,
                                    onBack = { navController.popBackStack() },
                                    onOpenDevices = {
                                        viewModel.loadDevices()
                                        navController.navigate(Routes.DEVICES)
                                    },
                                    onOpenBypass = { navController.navigate(Routes.BYPASS) },
                                    onCheckUpdates = { viewModel.checkForUpdates(silent = false) },
                                    onDownloadUpdate = onDownloadAndInstallUpdate,
                                    onSelectLanguage = viewModel::setLanguage,
                                    onSelectTheme = viewModel::setThemeMode,
                                    onSignOut = viewModel::signOut,
                                )
                            }
                            composable(Routes.DEVICES) {
                                DevicesScreen(
                                    state = state,
                                    onBack = { navController.popBackStack() },
                                    onRefresh = viewModel::loadDevices,
                                    onUnbindDevice = viewModel::unbindDevice,
                                )
                            }
                            composable(Routes.BYPASS) {
                                BypassAppsScreen(
                                    bypassPackages = state.bypassPackages,
                                    onBack = { navController.popBackStack() },
                                    onTogglePackage = viewModel::toggleBypassPackage,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalizedContextProvider(
    language: AppLanguage,
    content: @Composable () -> Unit,
) {
    val baseContext = LocalContext.current
    val baseConfig = LocalConfiguration.current

    val (localizedContext, localizedConfig) = remember(language, baseConfig) {
        val targetLocale = when (language) {
            AppLanguage.SYSTEM -> null
            AppLanguage.ZH_HANS -> Locale.SIMPLIFIED_CHINESE
            AppLanguage.EN -> Locale.ENGLISH
        }
        if (targetLocale == null) {
            baseContext to baseConfig
        } else {
            val updatedConfig = Configuration(baseConfig).apply {
                setLocale(targetLocale)
            }
            baseContext.createConfigurationContext(updatedConfig) to updatedConfig
        }
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedConfig,
    ) {
        content()
    }
}

@Composable
private fun AuthGateScreen(
    isAuthenticating: Boolean,
    language: AppLanguage,
    notice: AppNotice?,
    onSignIn: (String, String) -> Unit,
    onOAuthSignIn: () -> Unit,
    onOpenRegister: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
) {
    val colors = AurelixTheme.colors
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top language switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(AppLanguage.ZH_HANS, AppLanguage.EN).forEach { option ->
                val selected = language == option ||
                    (language == AppLanguage.SYSTEM && option == AppLanguage.ZH_HANS && Locale.getDefault().language == "zh") ||
                    (language == AppLanguage.SYSTEM && option == AppLanguage.EN && Locale.getDefault().language != "zh")
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .heightIn(min = 36.dp)
                        .clip(CircleShape)
                        .background(if (selected) colors.surfaceElevated else colors.canvas)
                        .border(
                            width = AurelixMetrics.hairline,
                            color = if (selected) colors.accent else colors.rule,
                            shape = CircleShape,
                        )
                        .clickable { onSelectLanguage(option) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = option.localizedLabel(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) colors.accentText else colors.inkSecondary,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Column {
            Image(
                painter = painterResource(R.drawable.ic_aurelix_mark),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp)),
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.auth_title),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.ink,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.auth_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            Spacer(modifier = Modifier.height(24.dp))

            VantagePanel {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.auth_email_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.auth_password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (notice != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    NoticeBanner(notice = notice)
                }

                Spacer(modifier = Modifier.height(18.dp))
                Button(
                    onClick = { onSignIn(email, password) },
                    enabled = !isAuthenticating,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.accentInk,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AurelixMetrics.minTouchTarget),
                ) {
                    Text(
                        text = if (isAuthenticating) {
                            stringResource(R.string.auth_signing_in)
                        } else {
                            stringResource(R.string.auth_sign_in_cta)
                        },
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOAuthSignIn,
                    enabled = !isAuthenticating,
                    shape = CircleShape,
                    border = BorderStroke(AurelixMetrics.hairline, colors.buttonBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AurelixMetrics.minTouchTarget),
                ) {
                    Text(
                        text = stringResource(R.string.auth_oauth_cta),
                        color = colors.ink,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(
                    onClick = onOpenRegister,
                    modifier = Modifier.heightIn(min = AurelixMetrics.minTouchTarget),
                ) {
                    Text(
                        text = stringResource(R.string.auth_register_cta),
                        color = colors.accentText,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardScreen(
    state: AurelixUiState,
    onToggleConnect: () -> Unit,
    onSelectRoutingMode: (RoutingMode) -> Unit,
    onSelectMembership: (String) -> Unit,
    onOpenNodes: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenPricing: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onRefreshProfile: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val signedIn = state.authState as? AuthSessionState.SignedIn
    val memberships = signedIn?.accountSummary?.memberships.orEmpty()
    val selectedMembership = signedIn?.selectedMembership
    val selectedNode = state.profile?.primaryGroup?.selectedNode
    val preferEnglish = LocalConfiguration.current.locales[0]?.language != "zh"

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.dashboard_title),
                        color = colors.ink,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
                actions = {
                    IconButton(onClick = onRefreshProfile, enabled = !state.isRefreshingProfile) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.nodes_refresh),
                            tint = colors.inkSecondary,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.settings_title),
                            tint = colors.inkSecondary,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.availableUpdate != null) {
                UpdateAvailableBanner(
                    update = state.availableUpdate,
                    downloadProgress = state.downloadProgress,
                    onDownloadClick = onDownloadUpdate,
                )
            }

            if (state.activeNotice != null) {
                NoticeBanner(
                    notice = state.activeNotice,
                    actionLabel = if (state.activeNotice == AppNotice.DeviceLimitExceeded) {
                        stringResource(R.string.devices_manage_cta)
                    } else {
                        null
                    },
                    onAction = if (state.activeNotice == AppNotice.DeviceLimitExceeded) onOpenDevices else null,
                )
            }

            // Hero VPN toggle switch placed at the very top
            VantagePanel {
                val connectedState = state.vpnState as? VpnConnectionState.Connected
                var elapsedSec by remember(connectedState?.connectedAtEpochMs) { mutableLongStateOf(0L) }
                LaunchedEffect(connectedState?.connectedAtEpochMs) {
                    val startMs = connectedState?.connectedAtEpochMs ?: return@LaunchedEffect
                    while (true) {
                        elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
                        delay(1000L)
                    }
                }

                val ringColor = when (state.vpnState) {
                    is VpnConnectionState.Connected -> colors.success
                    is VpnConnectionState.Failed -> colors.danger
                    VpnConnectionState.Starting,
                    VpnConnectionState.Reconnecting,
                    VpnConnectionState.Stopping,
                    -> colors.warning
                    VpnConnectionState.Stopped -> colors.buttonBorder
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(116.dp)
                            .clip(CircleShape)
                            .background(if (state.vpnState.isActive) colors.accent else colors.surfaceControl)
                            .border(
                                width = 2.dp,
                                color = if (state.vpnState.isActive) colors.success else ringColor,
                                shape = CircleShape,
                            )
                            .clickable(enabled = !state.vpnState.isTransitioning, onClick = onToggleConnect),
                    ) {
                        Icon(
                            imageVector = Icons.Default.PowerSettingsNew,
                            contentDescription = if (state.vpnState.isActive) {
                                stringResource(R.string.vpn_action_disconnect)
                            } else {
                                stringResource(R.string.vpn_action_connect)
                            },
                            tint = if (state.vpnState.isActive) colors.accentInk else colors.ink,
                            modifier = Modifier.size(44.dp),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(ringColor),
                        )
                        Text(
                            text = state.vpnState.localizedStatus(),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.ink,
                        )
                        if (connectedState != null) {
                            Text(
                                text = "· ${formatDuration(elapsedSec)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accentText,
                            )
                        }
                    }
                }
            }

            // Routing mode selector (Rule / Global / Direct)
            VantagePanel {
                Text(
                    text = stringResource(R.string.routing_mode_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RoutingMode.entries.forEach { mode ->
                        val selected = state.routingMode == mode
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = AurelixMetrics.minTouchTarget)
                                .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
                                .background(if (selected) colors.accent else colors.surfaceControl)
                                .border(
                                    width = AurelixMetrics.hairline,
                                    color = if (selected) colors.accent else colors.rule,
                                    shape = RoundedCornerShape(AurelixMetrics.cardRadius),
                                )
                                .clickable { onSelectRoutingMode(mode) },
                        ) {
                            Text(
                                text = mode.localizedLabel(),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) colors.accentInk else colors.ink,
                            )
                        }
                    }
                }
            }

            // Active node selector entry
            VantagePanel(
                modifier = Modifier.clickable(onClick = onOpenNodes),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AurelixMetrics.minTouchTarget),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.nodes_section_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkMuted,
                        )
                        Text(
                            text = if (state.selectedAutoMode) {
                                stringResource(R.string.nodes_auto_title)
                            } else {
                                selectedNode?.displayName ?: stringResource(R.string.nodes_empty)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!state.selectedAutoMode && selectedNode != null) {
                            val measured = state.nodeLatencies[selectedNode.id] ?: selectedNode.latencyMs
                            Text(
                                text = measured?.let {
                                    if (it < 0) stringResource(R.string.nodes_latency_timeout)
                                    else stringResource(R.string.nodes_latency_ms, it)
                                } ?: selectedNode.protocol.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accentText,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = stringResource(R.string.nodes_screen_title),
                            tint = colors.inkMuted,
                        )
                    }
                }
            }

            // Plan & Traffic summary card
            PlanOverviewPanel(
                memberships = memberships,
                selectedMembership = selectedMembership,
                subscriptionUserInfo = state.profile?.userInfo,
                extraTrafficPackBytes = signedIn?.accountSummary?.trafficBalance?.balanceBytes ?: 0L,
                preferEnglish = preferEnglish,
                isRefreshing = state.isRefreshingProfile,
                onSelectMembership = onSelectMembership,
                onRefreshConfig = onRefreshProfile,
                onOpenPricing = onOpenPricing,
            )
        }
    }
}

@Composable
private fun PlanOverviewPanel(
    memberships: List<MembershipSummary>,
    selectedMembership: MembershipSummary?,
    subscriptionUserInfo: SubscriptionUserInfo?,
    extraTrafficPackBytes: Long,
    preferEnglish: Boolean,
    isRefreshing: Boolean,
    onSelectMembership: (String) -> Unit,
    onRefreshConfig: () -> Unit,
    onOpenPricing: () -> Unit,
) {
    val colors = AurelixTheme.colors
    VantagePanel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.plan_section_title),
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted,
            )
            OutlinedButton(
                onClick = onRefreshConfig,
                enabled = !isRefreshing && selectedMembership != null,
                shape = CircleShape,
                border = BorderStroke(AurelixMetrics.hairline, colors.buttonBorder),
                modifier = Modifier.heightIn(min = 36.dp),
            ) {
                Text(
                    text = if (isRefreshing) {
                        stringResource(R.string.plan_refreshing)
                    } else {
                        stringResource(R.string.plan_refresh_cta)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.ink,
                )
            }
        }

        if (memberships.size > 1) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                memberships.forEach { membership ->
                    val isSelected = membership.membershipId == selectedMembership?.membershipId
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) colors.accent else colors.surfaceControl)
                            .border(
                                width = AurelixMetrics.hairline,
                                color = if (isSelected) colors.accent else colors.rule,
                                shape = CircleShape,
                            )
                            .clickable { onSelectMembership(membership.membershipId) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = membership.localizedPlanName(preferEnglish),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) colors.accentInk else colors.inkSecondary,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (selectedMembership == null) {
            Text(
                text = stringResource(R.string.plan_no_active),
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkSecondary,
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenPricing,
                shape = CircleShape,
                border = BorderStroke(AurelixMetrics.hairline, colors.accent),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Text(
                    text = stringResource(R.string.plan_renew_cta),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentText,
                )
            }
        } else {
            Text(
                text = selectedMembership.localizedPlanName(preferEnglish),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )

            val expireEpochMs = subscriptionUserInfo?.expireEpochSeconds?.times(1000L)
                ?: selectedMembership.expiresAtEpochMs
            if (expireEpochMs != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.plan_expires_label, formatDate(expireEpochMs)),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkSecondary,
                )
            }

            val totalBytes = subscriptionUserInfo?.totalBytes?.takeIf { it > 0L }
                ?: selectedMembership.monthlyTrafficBytes
                ?: 0L
            val usedBytes = subscriptionUserInfo?.usedBytes
                ?: selectedMembership.usedTrafficBytes
                ?: 0L

            Spacer(modifier = Modifier.height(12.dp))
            if (totalBytes > 0L) {
                val progress = (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    color = colors.accent,
                    trackColor = colors.surfaceControl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(
                        R.string.plan_traffic_usage,
                        ByteFormatter.formatDecimalBytes(usedBytes),
                        ByteFormatter.formatDecimalBytes(totalBytes),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkSecondary,
                )
            } else {
                Text(
                    text = stringResource(R.string.plan_traffic_unlimited),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkSecondary,
                )
            }

            if (extraTrafficPackBytes > 0L) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.plan_traffic_pack_balance,
                        ByteFormatter.formatDecimalBytes(extraTrafficPackBytes),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentText,
                )
            }

            val deviceLimit = selectedMembership.deviceLimit
            if (deviceLimit != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.plan_devices_usage,
                        selectedMembership.boundDeviceCount,
                        deviceLimit,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                )
            }

            val expiringSoon = expireEpochMs != null &&
                (expireEpochMs - System.currentTimeMillis()) <= 7L * 24 * 60 * 60 * 1000
            if (expiringSoon || selectedMembership.status == "expired" || selectedMembership.status == "quota-exhausted") {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenPricing,
                    shape = CircleShape,
                    border = BorderStroke(AurelixMetrics.hairline, colors.accent),
                    modifier = Modifier.heightIn(min = 40.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plan_renew_cta),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentText,
                    )
                }
            }
        }
    }
}

private fun formatDate(epochMs: Long): String = runCatching {
    Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(DateTimeFormatter.ISO_LOCAL_DATE)
}.getOrDefault("--")

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodesScreen(
    state: AurelixUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRunLatencyTest: () -> Unit,
    onSelectAuto: () -> Unit,
    onSelectNode: (groupId: String, nodeId: String) -> Unit,
) {
    val colors = AurelixTheme.colors
    val group = state.profile?.primaryGroup

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nodes_screen_title), color = colors.ink) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.ink,
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = onRunLatencyTest,
                        enabled = !state.isTestingLatency && state.vpnState.isActive,
                    ) {
                        Text(
                            text = if (state.isTestingLatency) {
                                stringResource(R.string.nodes_testing_latency)
                            } else {
                                stringResource(R.string.nodes_test_latency)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (state.vpnState.isActive) colors.accentText else colors.inkMuted,
                        )
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.nodes_refresh),
                            tint = colors.inkSecondary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
            )
        },
    ) { innerPadding ->
        if (group == null || group.nodes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.nodes_empty),
                    color = colors.inkMuted,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "AUTO") {
                    AutoSelectRow(
                        selected = state.selectedAutoMode,
                        onClick = onSelectAuto,
                    )
                }
                items(items = group.nodes, key = { it.id }) { node ->
                    val measuredLatency = state.nodeLatencies[node.id] ?: node.latencyMs
                    NodeRow(
                        node = node,
                        latencyMs = measuredLatency,
                        selected = !state.selectedAutoMode && node.id == group.selectedNode?.id,
                        onClick = { onSelectNode(group.id, node.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AutoSelectRow(
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = AurelixTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AurelixMetrics.minTouchTarget)
            .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
            .background(if (selected) colors.surfaceElevated else colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (selected) colors.accent else colors.rule,
                shape = RoundedCornerShape(AurelixMetrics.cardRadius),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.nodes_auto_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Text(
                text = stringResource(R.string.nodes_auto_subtitle),
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = colors.accentText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun NodeRow(
    node: ProxyNode,
    latencyMs: Int?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = AurelixTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AurelixMetrics.minTouchTarget)
            .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
            .background(if (selected) colors.surfaceElevated else colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (selected) colors.accent else colors.rule,
                shape = RoundedCornerShape(AurelixMetrics.cardRadius),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = node.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    node.regionCode.takeIf { it.isNotBlank() },
                    node.protocol.uppercase(),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (latencyMs != null) {
                val (label, badgeColor) = when {
                    latencyMs < 0 -> stringResource(R.string.nodes_latency_timeout) to colors.danger
                    latencyMs < 150 -> stringResource(R.string.nodes_latency_ms, latencyMs) to colors.success
                    latencyMs < 350 -> stringResource(R.string.nodes_latency_ms, latencyMs) to colors.warning
                    else -> stringResource(R.string.nodes_latency_ms, latencyMs) to colors.danger
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = badgeColor,
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = colors.accentText,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    state: AurelixUiState,
    onBack: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenBypass: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onSignOut: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val signedIn = state.authState as? AuthSessionState.SignedIn
    val account = signedIn?.accountSummary?.user

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), color = colors.ink) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.ink,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.activeNotice != null) {
                NoticeBanner(notice = state.activeNotice)
            }

            VantagePanel {
                Text(
                    text = stringResource(R.string.settings_account_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = account?.email.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                )
            }

            VantagePanel(modifier = Modifier.clickable(onClick = onOpenDevices)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AurelixMetrics.minTouchTarget),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_devices_entry),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.ink,
                    )
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = colors.inkMuted,
                    )
                }
            }

            VantagePanel(modifier = Modifier.clickable(onClick = onOpenBypass)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AurelixMetrics.minTouchTarget),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.settings_bypass_entry),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.ink,
                        )
                        Text(
                            text = stringResource(R.string.settings_bypass_count, state.bypassPackages.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkMuted,
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = colors.inkMuted,
                    )
                }
            }

            VantagePanel {
                Text(
                    text = stringResource(R.string.settings_appearance_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_language_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkSecondary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppLanguage.entries.forEach { option ->
                        val selected = state.language == option
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp)
                                .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
                                .background(if (selected) colors.accent else colors.surfaceControl)
                                .border(
                                    width = AurelixMetrics.hairline,
                                    color = if (selected) colors.accent else colors.rule,
                                    shape = RoundedCornerShape(AurelixMetrics.cardRadius),
                                )
                                .clickable { onSelectLanguage(option) },
                        ) {
                            Text(
                                text = option.localizedLabel(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.accentInk else colors.ink,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.settings_theme_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkSecondary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppThemeMode.entries.forEach { option ->
                        val selected = state.themeMode == option
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp)
                                .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
                                .background(if (selected) colors.accent else colors.surfaceControl)
                                .border(
                                    width = AurelixMetrics.hairline,
                                    color = if (selected) colors.accent else colors.rule,
                                    shape = RoundedCornerShape(AurelixMetrics.cardRadius),
                                )
                                .clickable { onSelectTheme(option) },
                        ) {
                            Text(
                                text = option.localizedLabel(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.accentInk else colors.ink,
                            )
                        }
                    }
                }
            }

            VantagePanel {
                Text(
                    text = stringResource(R.string.settings_about_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${stringResource(R.string.settings_version_label)}: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkSecondary,
                    )
                    OutlinedButton(
                        onClick = if (state.availableUpdate != null) onDownloadUpdate else onCheckUpdates,
                        enabled = !state.isCheckingUpdate && state.downloadProgress == null,
                        shape = CircleShape,
                        border = BorderStroke(AurelixMetrics.hairline, colors.buttonBorder),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Text(
                            text = when {
                                state.downloadProgress != null -> stringResource(
                                    R.string.update_downloading,
                                    (state.downloadProgress * 100).toInt(),
                                )
                                state.availableUpdate != null -> stringResource(R.string.update_download_cta)
                                state.isCheckingUpdate -> stringResource(R.string.settings_update_checking)
                                else -> stringResource(R.string.settings_update_check_cta)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.ink,
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = onSignOut,
                shape = CircleShape,
                border = BorderStroke(AurelixMetrics.hairline, colors.danger),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AurelixMetrics.minTouchTarget),
            ) {
                Text(
                    text = stringResource(R.string.settings_sign_out),
                    color = colors.danger,
                )
            }
        }
    }
}

@Composable
private fun VantagePanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = AurelixTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AurelixMetrics.panelRadius))
            .background(colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = colors.rule,
                shape = RoundedCornerShape(AurelixMetrics.panelRadius),
            )
            .padding(18.dp),
    ) {
        content()
    }
}

@Composable
private fun UpdateAvailableBanner(
    update: AvailableUpdate,
    downloadProgress: Float?,
    onDownloadClick: () -> Unit,
) {
    val colors = AurelixTheme.colors
    VantagePanel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.update_banner_title, update.version),
                style = MaterialTheme.typography.titleMedium,
                color = colors.accentText,
            )
            OutlinedButton(
                onClick = onDownloadClick,
                enabled = downloadProgress == null,
                shape = CircleShape,
                border = BorderStroke(AurelixMetrics.hairline, colors.accent),
                modifier = Modifier.heightIn(min = 36.dp),
            ) {
                Text(
                    text = if (downloadProgress != null) {
                        stringResource(R.string.update_downloading, (downloadProgress * 100).toInt())
                    } else {
                        stringResource(R.string.update_download_cta)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentText,
                )
            }
        }
        if (downloadProgress != null) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { downloadProgress },
                color = colors.accent,
                trackColor = colors.surfaceControl,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DevicesScreen(
    state: AurelixUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onUnbindDevice: (String) -> Unit,
) {
    val colors = AurelixTheme.colors

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.devices_title), color = colors.ink) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.ink,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !state.isLoadingDevices) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.nodes_refresh),
                            tint = colors.inkSecondary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.activeNotice != null) {
                NoticeBanner(notice = state.activeNotice)
            }
            if (state.devices.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = stringResource(R.string.devices_empty), color = colors.inkMuted)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(items = state.devices, key = { it.id }) { device ->
                        DeviceRow(device = device, onUnbind = { onUnbindDevice(device.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(
    device: ClientDeviceInfo,
    onUnbind: () -> Unit,
) {
    val colors = AurelixTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
            .background(colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (device.isCurrent) colors.accent else colors.rule,
                shape = RoundedCornerShape(AurelixMetrics.cardRadius),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = device.deviceName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                )
                if (device.isCurrent) {
                    Text(
                        text = stringResource(R.string.devices_current_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentText,
                    )
                }
            }
            Text(
                text = "${device.platform.uppercase()} ${device.osVersion} · v${device.appVersion}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted,
            )
        }
        if (!device.isCurrent) {
            TextButton(onClick = onUnbind) {
                Text(
                    text = stringResource(R.string.devices_unbind_cta),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.danger,
                )
            }
        }
    }
}

private data class InstalledAppItem(
    val packageName: String,
    val label: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BypassAppsScreen(
    bypassPackages: Set<String>,
    onBack: () -> Unit,
    onTogglePackage: (String) -> Unit,
) {
    val colors = AurelixTheme.colors
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }

    val installedApps = remember(context) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        runCatching {
            pm.getInstalledApplications(0)
                .filter { app ->
                    app.packageName != selfPkg &&
                        (app.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                }
                .map { app ->
                    InstalledAppItem(
                        packageName = app.packageName,
                        label = pm.getApplicationLabel(app)?.toString()?.takeIf { it.isNotBlank() }
                            ?: app.packageName,
                    )
                }
                .sortedBy { it.label.lowercase(Locale.ROOT) }
        }.getOrDefault(emptyList())
    }

    val filtered = remember(installedApps, query) {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) {
            installedApps
        } else {
            installedApps.filter {
                it.label.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }
        }
    }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bypass_title), color = colors.ink) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.ink,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.bypass_search_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = stringResource(R.string.bypass_empty), color = colors.inkMuted)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items = filtered, key = { it.packageName }) { app ->
                        val checked = app.packageName in bypassPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = AurelixMetrics.minTouchTarget)
                                .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
                                .background(colors.surface)
                                .border(
                                    width = AurelixMetrics.hairline,
                                    color = if (checked) colors.accent else colors.rule,
                                    shape = RoundedCornerShape(AurelixMetrics.cardRadius),
                                )
                                .clickable { onTogglePackage(app.packageName) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.ink,
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.inkMuted,
                                )
                            }
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onTogglePackage(app.packageName) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeBanner(
    notice: AppNotice,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = AurelixTheme.colors
    val isPositive = when (notice) {
        is AppNotice.ProfileRefreshed,
        AppNotice.ProfileUnchanged,
        AppNotice.SignedInPlaceholder,
        AppNotice.SignedOut,
        AppNotice.DeviceRemoved,
        is AppNotice.UpdateAvailable,
        AppNotice.UpdateUpToDate,
        -> true
        else -> false
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
            .background(if (isPositive) colors.infoBg else colors.dangerBg)
            .border(
                width = AurelixMetrics.hairline,
                color = if (isPositive) colors.info else colors.danger,
                shape = RoundedCornerShape(AurelixMetrics.cardRadius),
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = notice.localizedMessage(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (isPositive) colors.info else colors.danger,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentText,
                )
            }
        }
    }
}
