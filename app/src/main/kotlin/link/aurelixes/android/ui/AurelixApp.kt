package link.aurelixes.android.ui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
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
    const val RULES = "rules"
    const val SETTINGS = "settings"
    const val DEVICES = "devices"
    const val BYPASS = "bypass"
    const val DIAGNOSTICS = "diagnostics"

    val topLevelTabs = setOf(DASHBOARD, NODES, RULES, SETTINGS)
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
                    AuthSessionState.Restoring -> {
                        RestoringSplashScreen()
                    }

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
                        val navBackStackEntry by navController.currentBackStackEntryAsState()
                        val currentRoute = navBackStackEntry?.destination?.route ?: Routes.DASHBOARD
                        val showBottomBar = currentRoute in Routes.topLevelTabs
                        val colors = AurelixTheme.colors

                        val navigateToTab: (String) -> Unit = { route ->
                            navController.navigate(route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }

                        Scaffold(
                            containerColor = colors.canvas,
                            bottomBar = {
                                if (showBottomBar) {
                                    Column {
                                        HorizontalDivider(
                                            thickness = AurelixMetrics.hairline,
                                            color = colors.rule,
                                        )
                                        NavigationBar(
                                            containerColor = colors.surface,
                                            tonalElevation = 0.dp,
                                        ) {
                                            val itemColors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = colors.accentText,
                                                selectedTextColor = colors.ink,
                                                indicatorColor = colors.accent.copy(alpha = 0.22f),
                                                unselectedIconColor = colors.inkMuted,
                                                unselectedTextColor = colors.inkMuted,
                                            )
                                            NavigationBarItem(
                                                selected = currentRoute == Routes.DASHBOARD,
                                                onClick = { navigateToTab(Routes.DASHBOARD) },
                                                icon = { Icon(Icons.Default.Bolt, contentDescription = null) },
                                                label = { Text(stringResource(R.string.nav_connect)) },
                                                colors = itemColors,
                                            )
                                            NavigationBarItem(
                                                selected = currentRoute == Routes.NODES,
                                                onClick = { navigateToTab(Routes.NODES) },
                                                icon = { Icon(Icons.Default.Public, contentDescription = null) },
                                                label = { Text(stringResource(R.string.nav_nodes)) },
                                                colors = itemColors,
                                            )
                                            NavigationBarItem(
                                                selected = currentRoute == Routes.RULES,
                                                onClick = { navigateToTab(Routes.RULES) },
                                                icon = { Icon(Icons.AutoMirrored.Filled.AltRoute, contentDescription = null) },
                                                label = { Text(stringResource(R.string.nav_rules)) },
                                                colors = itemColors,
                                            )
                                            NavigationBarItem(
                                                selected = currentRoute == Routes.SETTINGS,
                                                onClick = { navigateToTab(Routes.SETTINGS) },
                                                icon = { Icon(Icons.Default.Person, contentDescription = null) },
                                                label = { Text(stringResource(R.string.nav_me)) },
                                                colors = itemColors,
                                            )
                                        }
                                    }
                                }
                            },
                        ) { outerPadding ->
                            NavHost(
                                navController = navController,
                                startDestination = Routes.DASHBOARD,
                                modifier = Modifier.padding(bottom = outerPadding.calculateBottomPadding()),
                            ) {
                                composable(Routes.DASHBOARD) {
                                    DashboardScreen(
                                        state = state,
                                        onToggleConnect = onRequestToggleVpn,
                                        onSelectRoutingMode = viewModel::setRoutingMode,
                                        onSelectMembership = viewModel::selectMembership,
                                        onOpenNodes = { navigateToTab(Routes.NODES) },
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
                                        onRefresh = { viewModel.refreshProfile(force = false) },
                                        onRunLatencyTest = viewModel::runLatencyTest,
                                        onSelectAuto = {
                                            viewModel.selectAutoNode()
                                            navigateToTab(Routes.DASHBOARD)
                                        },
                                        onSelectNode = { groupId, nodeId ->
                                            viewModel.selectNode(groupId, nodeId)
                                            navigateToTab(Routes.DASHBOARD)
                                        },
                                    )
                                }
                                composable(Routes.RULES) {
                                    RulesScreen(
                                        rules = state.customRules,
                                        activeNotice = state.activeNotice,
                                        onAddRule = viewModel::addCustomRule,
                                        onToggleRule = viewModel::toggleCustomRule,
                                        onUpdateRuleAction = viewModel::updateCustomRuleAction,
                                        onDeleteRule = viewModel::deleteCustomRule,
                                        onClearAll = viewModel::clearCustomRules,
                                        onDismissNotice = viewModel::dismissNotice,
                                    )
                                }
                                composable(Routes.SETTINGS) {
                                    SettingsScreen(
                                        state = state,
                                        onOpenDevices = {
                                            viewModel.loadDevices()
                                            navController.navigate(Routes.DEVICES)
                                        },
                                        onOpenBypass = { navController.navigate(Routes.BYPASS) },
                                        onOpenDiagnostics = {
                                            viewModel.refreshDiagnosticLogs()
                                            navController.navigate(Routes.DIAGNOSTICS)
                                        },
                                        onCheckUpdates = { viewModel.checkForUpdates(silent = false) },
                                        onDownloadUpdate = onDownloadAndInstallUpdate,
                                        onSelectLanguage = viewModel::setLanguage,
                                        onSelectTheme = viewModel::setThemeMode,
                                        onSetDiagnosticLoggingEnabled = viewModel::setDiagnosticLoggingEnabled,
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
                                composable(Routes.DIAGNOSTICS) {
                                    DiagnosticsLogScreen(
                                        logs = state.diagnosticLogs,
                                        onBack = { navController.popBackStack() },
                                        onRefresh = viewModel::refreshDiagnosticLogs,
                                        onClear = viewModel::clearDiagnosticLogs,
                                        onDisableDiagnostics = {
                                            viewModel.setDiagnosticLoggingEnabled(false)
                                            navController.popBackStack()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RestoringSplashScreen() {
    val colors = AurelixTheme.colors
    val pulseTransition = rememberInfiniteTransition(label = "splashPulse")
    val haloScale by pulseTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.14f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "splashHaloScale",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .graphicsLayer {
                            scaleX = haloScale
                            scaleY = haloScale
                        }
                        .clip(RoundedCornerShape(26.dp))
                        .border(
                            width = 1.5.dp,
                            color = colors.accent.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(26.dp),
                        ),
                )
                Image(
                    painter = painterResource(R.drawable.ic_aurelix_mark),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp)),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.splash_restoring),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted,
                )
            }

            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = colors.accent,
                trackColor = colors.rule,
                modifier = Modifier.size(24.dp),
            )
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
        // Subtle, low-contrast language toggle in top-right corner
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isCurrentlyZh = language == AppLanguage.ZH_HANS ||
                (language == AppLanguage.SYSTEM && Locale.getDefault().language == "zh")
            val nextLanguage = if (isCurrentlyZh) AppLanguage.EN else AppLanguage.ZH_HANS
            TextButton(
                onClick = { onSelectLanguage(nextLanguage) },
                modifier = Modifier.heightIn(min = 36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = stringResource(R.string.settings_language_label),
                    tint = colors.inkMuted,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = nextLanguage.localizedLabel(),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                )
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

            VantagePanel(padding = 16.dp) {
                VantageTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = stringResource(R.string.auth_email_label),
                )
                Spacer(modifier = Modifier.height(12.dp))
                VantageTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = stringResource(R.string.auth_password_label),
                    visualTransformation = PasswordVisualTransformation(),
                )

                if (notice != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    NoticeBanner(notice = notice)
                }

                Spacer(modifier = Modifier.height(16.dp))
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
                        fontWeight = FontWeight.SemiBold,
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_aurelix_mark),
                            contentDescription = null,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(7.dp)),
                        )
                        Text(
                            text = stringResource(R.string.dashboard_title),
                            color = colors.ink,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
                actions = {
                    val refreshSpin = rememberInfiniteTransition(label = "topBarRefreshSpin")
                    val refreshAngle by refreshSpin.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 850, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "topBarRefreshAngle",
                    )
                    CircularIconAction(
                        onClick = onRefreshProfile,
                        enabled = !state.isRefreshingProfile,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.nodes_refresh),
                            tint = if (state.isRefreshingProfile) colors.accentText else colors.inkSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer {
                                    rotationZ = if (state.isRefreshingProfile) refreshAngle else 0f
                                },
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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

            // Hero VPN toggle switch with bottom-to-top bubble rise & status pill
            HeroConnectionPanel(
                vpnState = state.vpnState,
                onToggleConnect = onToggleConnect,
            )

            // Integrated Segmented Routing Mode control (Rule / Global / Direct)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceControl)
                    .border(
                        width = AurelixMetrics.hairline,
                        color = colors.rule,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RoutingMode.entries.forEach { mode ->
                    val selected = state.routingMode == mode
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) colors.accent else Color.Transparent)
                            .clickable { onSelectRoutingMode(mode) },
                    ) {
                        Text(
                            text = mode.localizedLabel(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) colors.accentInk else colors.inkSecondary,
                        )
                    }
                }
            }

            // Compact active node selector card with latency + protocol chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(AurelixMetrics.panelRadius))
                    .background(colors.surface)
                    .border(
                        width = AurelixMetrics.hairline,
                        color = colors.rule,
                        shape = RoundedCornerShape(AurelixMetrics.panelRadius),
                    )
                    .clickable(onClick = onOpenNodes)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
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
                        if (measured != null) {
                            LatencyChip(latencyMs = measured)
                        }
                        VantageChip(
                            text = selectedNode.protocol.uppercase(),
                            textColor = colors.inkSecondary,
                            containerColor = colors.surfaceControl,
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = stringResource(R.string.nodes_screen_title),
                        tint = colors.inkMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Compact 3-row Plan & Traffic summary card
            PlanOverviewPanel(
                memberships = memberships,
                selectedMembership = selectedMembership,
                subscriptionUserInfo = state.profile?.userInfo,
                extraTrafficPackBytes = signedIn?.accountSummary?.trafficBalance?.balanceBytes ?: 0L,
                preferEnglish = preferEnglish,
                onSelectMembership = onSelectMembership,
                onOpenPricing = onOpenPricing,
            )
        }
    }
}

private data class BubbleSpec(
    val xFraction: Float,
    val radiusDp: Float,
    val speedMultiplier: Float,
    val phaseOffset: Float,
)

private val HERO_BUBBLES = listOf(
    BubbleSpec(0.10f, 5f, 1.0f, 0.00f),
    BubbleSpec(0.22f, 8f, 0.85f, 0.25f),
    BubbleSpec(0.35f, 4f, 1.15f, 0.55f),
    BubbleSpec(0.48f, 7f, 0.90f, 0.15f),
    BubbleSpec(0.62f, 6f, 1.05f, 0.72f),
    BubbleSpec(0.76f, 9f, 0.80f, 0.40f),
    BubbleSpec(0.88f, 5f, 1.20f, 0.85f),
    BubbleSpec(0.28f, 6f, 0.95f, 0.65f),
    BubbleSpec(0.70f, 4f, 1.10f, 0.10f),
)

@Composable
private fun HeroConnectionPanel(
    vpnState: VpnConnectionState,
    onToggleConnect: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val connectedState = vpnState as? VpnConnectionState.Connected
    var elapsedSec by remember(connectedState?.connectedAtEpochMs) { mutableLongStateOf(0L) }
    LaunchedEffect(connectedState?.connectedAtEpochMs) {
        val startMs = connectedState?.connectedAtEpochMs ?: return@LaunchedEffect
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    val targetFill = when (vpnState) {
        is VpnConnectionState.Connected -> 1f
        VpnConnectionState.Starting,
        VpnConnectionState.Reconnecting,
        -> 0.65f
        VpnConnectionState.Stopping -> 0.25f
        VpnConnectionState.Stopped,
        is VpnConnectionState.Failed,
        -> 0f
    }
    val fillLevel by animateFloatAsState(
        targetValue = targetFill,
        animationSpec = tween(durationMillis = 650),
        label = "heroFillLevel",
    )

    val buttonScale by animateFloatAsState(
        targetValue = when (vpnState) {
            VpnConnectionState.Starting,
            VpnConnectionState.Reconnecting,
            -> 0.94f
            is VpnConnectionState.Connected -> 1.03f
            else -> 1.0f
        },
        animationSpec = tween(durationMillis = 320),
        label = "heroButtonScale",
    )

    val buttonContainerColor by animateColorAsState(
        targetValue = when {
            vpnState.isActive -> colors.accent
            vpnState is VpnConnectionState.Starting -> colors.surfaceElevated
            else -> colors.surfaceControl
        },
        animationSpec = tween(durationMillis = 360),
        label = "heroButtonBg",
    )

    val ringColor by animateColorAsState(
        targetValue = when (vpnState) {
            is VpnConnectionState.Connected -> colors.success
            is VpnConnectionState.Failed -> colors.danger
            VpnConnectionState.Starting,
            VpnConnectionState.Reconnecting,
            VpnConnectionState.Stopping,
            -> colors.warning
            VpnConnectionState.Stopped -> colors.buttonBorder
        },
        animationSpec = tween(durationMillis = 360),
        label = "heroRingColor",
    )

    val infiniteTransition = rememberInfiniteTransition(label = "heroBubbleLoop")
    val bubblePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "heroBubblePhase",
    )
    val pulseHalo by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heroPulseHalo",
    )

    val bubbleTint = if (vpnState.isActive) colors.accent else colors.warning
    val shape = RoundedCornerShape(AurelixMetrics.panelRadius)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (vpnState.isActive) colors.accent.copy(alpha = 0.55f) else colors.rule,
                shape = shape,
            ),
    ) {
        // Bottom-to-top animated glow + rising bubbles across the entire hero card
        if (fillLevel > 0.01f) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val fillTopY = size.height * (1f - fillLevel)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            bubbleTint.copy(alpha = 0.10f * fillLevel),
                            bubbleTint.copy(alpha = 0.22f * fillLevel),
                        ),
                        startY = fillTopY,
                        endY = size.height,
                    ),
                )
                HERO_BUBBLES.forEach { b ->
                    val progress = (bubblePhase * b.speedMultiplier + b.phaseOffset) % 1f
                    val y = size.height - (progress * size.height * fillLevel)
                    val alpha = (1f - progress) * (if (vpnState.isTransitioning) 0.42f else 0.24f) * fillLevel
                    if (alpha > 0.01f) {
                        drawCircle(
                            color = bubbleTint.copy(alpha = alpha),
                            radius = b.radiusDp.dp.toPx(),
                            center = Offset(x = size.width * b.xFraction, y = y),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (vpnState.isTransitioning || vpnState.isActive) {
                    Box(
                        modifier = Modifier
                            .size(116.dp)
                            .graphicsLayer {
                                val s = if (vpnState.isTransitioning) pulseHalo else 1.09f
                                scaleX = s
                                scaleY = s
                            }
                            .clip(CircleShape)
                            .background(bubbleTint.copy(alpha = if (vpnState.isTransitioning) 0.16f else 0.10f)),
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(116.dp)
                        .graphicsLayer {
                            scaleX = buttonScale
                            scaleY = buttonScale
                        }
                        .clip(CircleShape)
                        .background(buttonContainerColor)
                        .border(
                            width = 2.dp,
                            color = ringColor,
                            shape = CircleShape,
                        )
                        .clickable(enabled = !vpnState.isTransitioning, onClick = onToggleConnect),
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = if (vpnState.isActive) {
                            stringResource(R.string.vpn_action_disconnect)
                        } else {
                            stringResource(R.string.vpn_action_connect)
                        },
                        tint = if (vpnState.isActive) colors.accentInk else colors.ink,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceElevated)
                    .border(AurelixMetrics.hairline, colors.rule, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(ringColor),
                )
                Text(
                    text = vpnState.localizedStatus(),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.ink,
                )
            }

            if (connectedState != null) {
                Text(
                    text = formatDuration(elapsedSec),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFeatureSettings = "tnum",
                        letterSpacing = 1.sp,
                    ),
                    color = colors.accentText,
                )
            }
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
    onSelectMembership: (String) -> Unit,
    onOpenPricing: () -> Unit,
) {
    val colors = AurelixTheme.colors
    VantagePanel(padding = 14.dp) {
        if (memberships.size > 1) {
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
                            .heightIn(min = 32.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) colors.accent else colors.surfaceControl)
                            .border(
                                width = AurelixMetrics.hairline,
                                color = if (isSelected) colors.accent else colors.rule,
                                shape = CircleShape,
                            )
                            .clickable { onSelectMembership(membership.membershipId) }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = membership.localizedPlanName(preferEnglish),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) colors.accentInk else colors.inkSecondary,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        if (selectedMembership == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.plan_no_active),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkSecondary,
                )
                OutlinedButton(
                    onClick = onOpenPricing,
                    shape = CircleShape,
                    border = BorderStroke(AurelixMetrics.hairline, colors.accent),
                    modifier = Modifier.heightIn(min = 36.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plan_renew_cta),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentText,
                    )
                }
            }
        } else {
            val totalBytes = subscriptionUserInfo?.totalBytes?.takeIf { it > 0L }
                ?: selectedMembership.monthlyTrafficBytes
                ?: 0L
            val usedBytes = subscriptionUserInfo?.usedBytes
                ?: selectedMembership.usedTrafficBytes
                ?: 0L
            val expireEpochMs = subscriptionUserInfo?.expireEpochSeconds?.times(1000L)
                ?: selectedMembership.expiresAtEpochMs

            // Row 1: Plan name + traffic summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = selectedMembership.localizedPlanName(preferEnglish),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = if (totalBytes > 0L) {
                        stringResource(
                            R.string.plan_traffic_usage,
                            ByteFormatter.formatDecimalBytes(usedBytes),
                            ByteFormatter.formatDecimalBytes(totalBytes),
                        )
                    } else {
                        stringResource(R.string.plan_traffic_unlimited)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // Row 2: Progress bar
            if (totalBytes > 0L) {
                val progress = (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    color = colors.accent,
                    trackColor = colors.surfaceControl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                )
            }

            // Row 3: Expiry (left) + Device usage (right)
            val deviceLimit = selectedMembership.deviceLimit
            if (expireEpochMs != null || deviceLimit != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = expireEpochMs?.let {
                            stringResource(R.string.plan_expires_short, formatDate(it))
                        }.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkMuted,
                    )
                    if (deviceLimit != null) {
                        Text(
                            text = stringResource(
                                R.string.plan_devices_short,
                                selectedMembership.boundDeviceCount,
                                deviceLimit,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkMuted,
                        )
                    }
                }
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

            val expiringSoon = expireEpochMs != null &&
                (expireEpochMs - System.currentTimeMillis()) <= 7L * 24 * 60 * 60 * 1000
            if (expiringSoon || selectedMembership.status == "expired" || selectedMembership.status == "quota-exhausted") {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenPricing,
                    shape = CircleShape,
                    border = BorderStroke(AurelixMetrics.hairline, colors.accent),
                    modifier = Modifier.heightIn(min = 38.dp),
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
                actions = {
                    val canTestLatency = !state.isTestingLatency && !group?.nodes.isNullOrEmpty()
                    TextButton(
                        onClick = onRunLatencyTest,
                        enabled = canTestLatency,
                    ) {
                        Text(
                            text = if (state.isTestingLatency) {
                                stringResource(R.string.nodes_testing_latency)
                            } else {
                                stringResource(R.string.nodes_test_latency)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (canTestLatency) colors.accentText else colors.inkSecondary,
                        )
                    }
                    CircularIconAction(
                        onClick = onRefresh,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.nodes_refresh),
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(18.dp),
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.activeNotice != null) {
                    item(key = "NOTICE") {
                        NoticeBanner(notice = state.activeNotice)
                    }
                }
                item(key = "AUTO") {
                    AutoSelectRow(
                        selected = state.selectedAutoMode,
                        onClick = onSelectAuto,
                    )
                }
                item(key = "GROUP_HEADER") {
                    Text(
                        text = stringResource(R.string.nodes_group_header, group.name, group.nodes.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkMuted,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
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
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.surfaceElevated else colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (selected) colors.accent else colors.rule,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = colors.accentText,
                modifier = Modifier.size(18.dp),
            )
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
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.surfaceElevated else colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (selected) colors.accent else colors.rule,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                LatencyChip(latencyMs = latencyMs)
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
    onOpenDevices: () -> Unit,
    onOpenBypass: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onSetDiagnosticLoggingEnabled: (Boolean) -> Unit,
    onSignOut: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val signedIn = state.authState as? AuthSessionState.SignedIn
    val account = signedIn?.accountSummary?.user
    val selectedMembership = signedIn?.selectedMembership
    val preferEnglish = LocalConfiguration.current.locales[0]?.language != "zh"
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var versionTapCount by remember { mutableIntStateOf(0) }
    var lastVersionTapMs by remember { mutableLongStateOf(0L) }

    if (showLanguageDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.settings_language_label),
            options = AppLanguage.entries.map { it to it.localizedLabel() },
            selected = state.language,
            onSelect = {
                onSelectLanguage(it)
                showLanguageDialog = false
            },
            onDismiss = { showLanguageDialog = false },
        )
    }

    if (showThemeDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.settings_theme_label),
            options = AppThemeMode.entries.map { it to it.localizedLabel() },
            selected = state.themeMode,
            onSelect = {
                onSelectTheme(it)
                showThemeDialog = false
            },
            onDismiss = { showThemeDialog = false },
        )
    }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_me), color = colors.ink) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.activeNotice != null) {
                NoticeBanner(notice = state.activeNotice)
            }

            // Account + active plan summary card
            VantagePanel(padding = 14.dp) {
                Text(
                    text = account?.email.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selectedMembership != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = selectedMembership.localizedPlanName(preferEnglish),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val expireMs = state.profile?.userInfo?.expireEpochSeconds?.times(1000L)
                            ?: selectedMembership.expiresAtEpochMs
                        if (expireMs != null) {
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                text = stringResource(R.string.plan_expires_short, formatDate(expireMs)),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkMuted,
                            )
                        }
                    }
                }
            }

            // Main grouped settings list
            VantageGroupedCard {
                val deviceSummary = selectedMembership?.deviceLimit?.let { limit ->
                    stringResource(
                        R.string.settings_devices_summary,
                        selectedMembership.boundDeviceCount,
                        limit,
                    )
                }
                SettingsListRow(
                    title = stringResource(R.string.settings_devices_entry),
                    trailingText = deviceSummary,
                    onClick = onOpenDevices,
                )
                HorizontalDivider(thickness = AurelixMetrics.hairline, color = colors.rule)

                SettingsListRow(
                    title = stringResource(R.string.settings_bypass_entry),
                    trailingText = stringResource(R.string.settings_bypass_summary, state.bypassPackages.size),
                    onClick = onOpenBypass,
                )
                HorizontalDivider(thickness = AurelixMetrics.hairline, color = colors.rule)

                SettingsListRow(
                    title = stringResource(R.string.settings_language_label),
                    trailingText = state.language.localizedLabel(),
                    onClick = { showLanguageDialog = true },
                )
                HorizontalDivider(thickness = AurelixMetrics.hairline, color = colors.rule)

                SettingsListRow(
                    title = stringResource(R.string.settings_theme_label),
                    trailingText = state.themeMode.localizedLabel(),
                    onClick = { showThemeDialog = true },
                )

                if (state.isDiagnosticLoggingEnabled) {
                    HorizontalDivider(thickness = AurelixMetrics.hairline, color = colors.rule)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AurelixMetrics.minTouchTarget)
                            .background(colors.warning.copy(alpha = 0.08f))
                            .clickable(onClick = onOpenDiagnostics)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.BugReport,
                                contentDescription = null,
                                tint = colors.warning,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.diagnostics_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.ink,
                            )
                            VantageChip(
                                text = stringResource(R.string.diagnostics_debug_badge),
                                textColor = colors.warning,
                                containerColor = colors.warning.copy(alpha = 0.16f),
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_view_action),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkMuted,
                            )
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = colors.inkMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Version & update grouped row (tap 5 times to unlock diagnostic logs)
            VantageGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AurelixMetrics.minTouchTarget)
                        .clickable {
                            val now = System.currentTimeMillis()
                            val nextCount = if (now - lastVersionTapMs <= 1_500L) versionTapCount + 1 else 1
                            lastVersionTapMs = now
                            if (!state.isDiagnosticLoggingEnabled && nextCount >= 5) {
                                versionTapCount = 0
                                onSetDiagnosticLoggingEnabled(true)
                            } else {
                                versionTapCount = nextCount
                                if (nextCount == 1 && !state.isCheckingUpdate && state.downloadProgress == null) {
                                    if (state.availableUpdate != null) onDownloadUpdate() else onCheckUpdates()
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_version_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.ink,
                        )
                        Text(
                            text = BuildConfig.VERSION_NAME,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkMuted,
                        )
                    }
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
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentText,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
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
    padding: androidx.compose.ui.unit.Dp = 16.dp,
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
            .padding(padding),
    ) {
        content()
    }
}

@Composable
private fun VantageGroupedCard(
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
            ),
    ) {
        content()
    }
}

@Composable
private fun SettingsListRow(
    title: String,
    trailingText: String?,
    onClick: () -> Unit,
) {
    val colors = AurelixTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AurelixMetrics.minTouchTarget)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!trailingText.isNullOrBlank()) {
                Text(
                    text = trailingText,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted,
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = colors.inkMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CircularIconAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = AurelixTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(AurelixMetrics.hairline, colors.rule, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        content()
    }
}

@Composable
private fun VantageChip(
    text: String,
    textColor: Color,
    containerColor: Color,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 11.sp,
            color = textColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun LatencyChip(latencyMs: Int) {
    val colors = AurelixTheme.colors
    val (label, tint) = when {
        latencyMs < 0 -> stringResource(R.string.nodes_latency_timeout) to colors.danger
        latencyMs < 150 -> stringResource(R.string.nodes_latency_ms, latencyMs) to colors.success
        latencyMs < 350 -> stringResource(R.string.nodes_latency_ms, latencyMs) to colors.warning
        else -> stringResource(R.string.nodes_latency_ms, latencyMs) to colors.danger
    }
    VantageChip(
        text = label,
        textColor = tint,
        containerColor = tint.copy(alpha = 0.14f),
    )
}

@Composable
private fun VantageTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val colors = AurelixTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkMuted,
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = visualTransformation,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.ink),
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { innerTextField ->
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceElevated)
                        .border(AurelixMetrics.hairline, colors.rule, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    innerTextField()
                }
            },
        )
    }
}

@Composable
private fun <T> OptionPickerDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = AurelixTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                options.forEach { (option, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(option) }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(
                            selected = option == selected,
                            onClick = { onSelect(option) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = colors.accent,
                                unselectedColor = colors.inkMuted,
                            ),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.ink,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel), color = colors.inkSecondary)
            }
        },
    )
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
            if (state.isLoadingDevices && state.devices.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = colors.accent,
                        trackColor = colors.rule,
                        modifier = Modifier.size(28.dp),
                    )
                }
            } else if (state.devices.isEmpty()) {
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
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = device.deviceName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (device.isCurrent) {
                    Text(
                        text = stringResource(R.string.devices_current_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentText,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Text(
                text = "${device.platform.uppercase()} ${device.osVersion} · v${device.appVersion}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (device.isCurrent) {
            TextButton(onClick = onUnbind) {
                Text(
                    text = stringResource(R.string.devices_unbind_cta),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.danger,
                    maxLines = 1,
                    softWrap = false,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiagnosticsLogScreen(
    logs: List<String>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onDisableDiagnostics: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        onRefresh()
    }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.diagnostics_title), color = colors.ink) },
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
                        onClick = { clipboard.setText(AnnotatedString(logs.joinToString("\n"))) },
                        enabled = logs.isNotEmpty(),
                    ) {
                        Text(
                            text = stringResource(R.string.diagnostics_copy),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (logs.isNotEmpty()) colors.accentText else colors.inkMuted,
                        )
                    }
                    CircularIconAction(
                        onClick = onRefresh,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.nodes_refresh),
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(18.dp),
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
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top diagnostic status summary bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(AurelixMetrics.hairline, colors.rule, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_lines_count, logs.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkMuted,
                    )
                    VantageChip(
                        text = stringResource(R.string.diagnostics_stack_badge),
                        textColor = colors.success,
                        containerColor = colors.success.copy(alpha = 0.14f),
                    )
                }
                TextButton(
                    onClick = onDisableDiagnostics,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 32.dp),
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_disable),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.danger,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.paper)
                    .border(
                        width = AurelixMetrics.hairline,
                        color = colors.rule,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp),
            ) {
                if (logs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.diagnostics_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkMuted,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        items(logs.size) { index ->
                            val line = logs[index]
                            val styled = remember(line, colors) {
                                buildAnnotatedString {
                                    val firstSpace = line.indexOf(' ')
                                    if (firstSpace > 0 && line.length > firstSpace + 1) {
                                        val timePart = line.substring(0, firstSpace)
                                        val rest = line.substring(firstSpace + 1)
                                        withStyle(SpanStyle(color = colors.inkMuted)) {
                                            append(timePart)
                                            append(' ')
                                        }
                                        val tagEnd = if (rest.startsWith("[")) rest.indexOf(']') else -1
                                        if (tagEnd > 0) {
                                            val tagPart = rest.substring(0, tagEnd + 1)
                                            val msgPart = rest.substring(tagEnd + 1)
                                            val tagColor = when {
                                                tagPart == "[ERR]" -> colors.danger
                                                tagPart == "[WRN]" -> colors.warning
                                                tagPart == "[NET]" || tagPart == "[TUN]" -> colors.success
                                                else -> colors.info
                                            }
                                            withStyle(SpanStyle(color = tagColor, fontWeight = FontWeight.Medium)) {
                                                append(tagPart)
                                            }
                                            val bodyColor = when {
                                                tagPart == "[ERR]" || msgPart.contains("failed", ignoreCase = true) -> colors.danger
                                                tagPart == "[WRN]" -> colors.warning
                                                else -> colors.inkSecondary
                                            }
                                            withStyle(SpanStyle(color = bodyColor)) {
                                                append(msgPart)
                                            }
                                        } else {
                                            withStyle(SpanStyle(color = colors.inkSecondary)) {
                                                append(rest)
                                            }
                                        }
                                    } else {
                                        withStyle(SpanStyle(color = colors.inkSecondary)) {
                                            append(line)
                                        }
                                    }
                                }
                            }
                            Text(
                                text = styled,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onClear,
                    enabled = logs.isNotEmpty(),
                    shape = CircleShape,
                    border = BorderStroke(AurelixMetrics.hairline, colors.buttonBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_clear),
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = { clipboard.setText(AnnotatedString(logs.joinToString("\n"))) },
                    enabled = logs.isNotEmpty(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.accentInk,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_copy_all),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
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
    onDismiss: (() -> Unit)? = null,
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
        AppNotice.ConnectRequiredForLatencyTest,
        is AppNotice.CustomRuleApplied,
        AppNotice.CustomRulesCleared,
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
        if (onDismiss != null) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_dismiss),
                    tint = if (isPositive) colors.info else colors.danger,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
