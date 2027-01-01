package link.aurelixes.android.ui

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import link.aurelixes.android.AppContainer
import link.aurelixes.android.BuildConfig
import link.aurelixes.android.core.service.AppUpdater
import link.aurelixes.android.core.service.AuthSessionManager
import link.aurelixes.android.core.service.AuthSessionState
import link.aurelixes.android.core.service.AvailableUpdate
import link.aurelixes.android.core.service.CustomRuleManager
import link.aurelixes.android.core.service.EncryptedTokenStore
import link.aurelixes.android.core.service.ProfileManager
import link.aurelixes.android.core.service.ProfileRefreshOutcome
import link.aurelixes.android.core.service.ServiceResult
import link.aurelixes.android.core.service.UpdateCheckResult
import link.aurelixes.android.core.service.UpdateDownloadResult
import link.aurelixes.android.core.shared.AppLanguage
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.AppThemeMode
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.CustomRule
import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleMatchType
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.SubscriptionProfile
import link.aurelixes.android.core.shared.VpnConnectionState
import link.aurelixes.android.core.vpn.NodeLatencyProber
import link.aurelixes.android.core.vpn.SingBoxConfigBuilder
import link.aurelixes.android.core.vpn.VpnController
import java.io.File

data class AurelixUiState(
    val authState: AuthSessionState = AuthSessionState.SignedOut,
    val profile: SubscriptionProfile? = null,
    val vpnState: VpnConnectionState = VpnConnectionState.Stopped,
    val routingMode: RoutingMode = RoutingMode.RULE,
    val selectedAutoMode: Boolean = true,
    val nodeLatencies: Map<String, Int> = emptyMap(),
    val isTestingLatency: Boolean = false,
    val isKernelBundled: Boolean = false,
    val isRefreshingProfile: Boolean = false,
    val devices: List<ClientDeviceInfo> = emptyList(),
    val isLoadingDevices: Boolean = false,
    val bypassPackages: Set<String> = emptySet(),
    val customRules: List<CustomRule> = emptyList(),
    val availableUpdate: AvailableUpdate? = null,
    val isCheckingUpdate: Boolean = false,
    val downloadProgress: Float? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val diagnosticLogs: List<String> = emptyList(),
    val isDiagnosticLoggingEnabled: Boolean = false,
    val activeNotice: AppNotice? = null,
)

class AurelixViewModel(
    private val authSessionManager: AuthSessionManager,
    private val profileManager: ProfileManager,
    private val customRuleManager: CustomRuleManager,
    private val vpnController: VpnController,
    private val latencyProber: NodeLatencyProber,
    private val tokenStore: EncryptedTokenStore,
    private val appUpdater: AppUpdater,
    private val isKernelBundled: Boolean,
) : ViewModel() {

    private val activeNotice = MutableStateFlow<AppNotice?>(null)
    private var noticeDismissJob: Job? = null
    private val isRefreshingProfile = MutableStateFlow(false)
    private val selectedAutoMode = MutableStateFlow(tokenStore.readSelectedNodeId().isNullOrBlank())
    private val devices = MutableStateFlow<List<ClientDeviceInfo>>(emptyList())
    private val isLoadingDevices = MutableStateFlow(false)
    private val bypassPackages = MutableStateFlow(tokenStore.readBypassPackages())
    private val availableUpdate = MutableStateFlow<AvailableUpdate?>(null)
    private val isCheckingUpdate = MutableStateFlow(false)
    private val downloadProgress = MutableStateFlow<Float?>(null)
    private val language = MutableStateFlow(loadStoredLanguage())
    private val themeMode = MutableStateFlow(loadStoredThemeMode())
    private val diagnosticLogs = MutableStateFlow<List<String>>(emptyList())
    private val isDiagnosticLoggingEnabled = MutableStateFlow(vpnController.isDiagnosticLoggingEnabled())

    private val isPreparingConnect = MutableStateFlow(false)
    private var connectJob: Job? = null
    private var profileSyncJob: Job? = null

    @Volatile
    private var lastBoundMembershipId: String? = null

    private val directNodeLatencies = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val isTestingDirectLatency = MutableStateFlow(false)
    private var latencyTestJob: Job? = null

    val uiState: StateFlow<AurelixUiState> = combine(
        combine(
            authSessionManager.state,
            profileManager.profile,
            vpnController.connectionState,
            vpnController.routingMode,
        ) { auth, profile, vpn, mode -> Quad(auth, profile, vpn, mode) },
        combine(
            combine(vpnController.nodeLatencies, directNodeLatencies) { vpn, direct -> vpn + direct },
            combine(vpnController.isTestingLatency, isTestingDirectLatency) { vpn, direct -> vpn || direct },
            selectedAutoMode,
            isRefreshingProfile,
        ) { latencies, testing, autoMode, refreshing -> Quad(latencies, testing, autoMode, refreshing) },
        combine(
            devices,
            isLoadingDevices,
            bypassPackages,
            combine(availableUpdate, customRuleManager.rules) { update, rules -> update to rules },
        ) { devList, devLoading, bypass, updateAndRules -> Quad(devList, devLoading, bypass, updateAndRules) },
        combine(
            isCheckingUpdate,
            downloadProgress,
            language,
            themeMode,
        ) { checking, progress, lang, theme -> Quad(checking, progress, lang, theme) },
        combine(
            diagnosticLogs,
            activeNotice,
            isPreparingConnect,
            isDiagnosticLoggingEnabled,
        ) { logs, notice, preparing, diagEnabled -> Quad(logs, notice, preparing, diagEnabled) },
    ) { core, vpnMeta, m3, prefs, extra ->
        val rawVpnState = core.third
        val effectiveVpnState = if (
            extra.third && (rawVpnState is VpnConnectionState.Stopped || rawVpnState is VpnConnectionState.Failed)
        ) {
            VpnConnectionState.Starting
        } else {
            rawVpnState
        }
        AurelixUiState(
            authState = core.first,
            profile = core.second,
            vpnState = effectiveVpnState,
            routingMode = core.fourth,
            selectedAutoMode = vpnMeta.third,
            nodeLatencies = vpnMeta.first,
            isTestingLatency = vpnMeta.second,
            isKernelBundled = isKernelBundled,
            isRefreshingProfile = vpnMeta.fourth,
            devices = m3.first,
            isLoadingDevices = m3.second,
            bypassPackages = m3.third,
            customRules = m3.fourth.second,
            availableUpdate = m3.fourth.first,
            isCheckingUpdate = prefs.first,
            downloadProgress = prefs.second,
            language = prefs.third,
            themeMode = prefs.fourth,
            diagnosticLogs = extra.first,
            isDiagnosticLoggingEnabled = extra.fourth,
            activeNotice = extra.second,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
        initialValue = AurelixUiState(
            authState = authSessionManager.state.value,
            isKernelBundled = isKernelBundled,
            bypassPackages = bypassPackages.value,
            customRules = customRuleManager.rules.value,
            language = language.value,
            themeMode = themeMode.value,
            isDiagnosticLoggingEnabled = isDiagnosticLoggingEnabled.value,
        ),
    )

    init {
        vpnController.appendDiagnosticLog(
            "APP",
            "launch v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) api=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS?.firstOrNull().orEmpty()} kernelBundled=$isKernelBundled",
        )
        viewModelScope.launch {
            var lastFailedNotice: AppNotice? = null
            vpnController.connectionState.collect { vpnState ->
                val failedNotice = (vpnState as? VpnConnectionState.Failed)?.notice
                if (failedNotice != null && failedNotice != lastFailedNotice) {
                    showNotice(failedNotice)
                }
                lastFailedNotice = failedNotice
            }
        }
        viewModelScope.launch {
            loadStoredRoutingMode()?.let { storedMode ->
                vpnController.setRoutingMode(storedMode)
            }
            val restored = authSessionManager.restoreSession()
            when (restored) {
                is ServiceResult.Success -> {
                    val account = restored.value
                    vpnController.appendDiagnosticLog("APP", "restoreSession ok signedIn=${account != null}")
                    if (account != null) {
                        launchProfileSync(force = false, quiet = true)
                    }
                }
                is ServiceResult.Failure -> {
                    vpnController.appendDiagnosticLog("APP", "restoreSession failed notice=${restored.notice}")
                }
            }
        }
        checkForUpdates(silent = true)
    }

    fun logUiEvent(message: String) {
        vpnController.appendDiagnosticLog("UI", message)
    }

    fun syncVpnState() {
        vpnController.syncState()
    }

    fun dismissNotice() {
        noticeDismissJob?.cancel()
        noticeDismissJob = null
        activeNotice.value = null
    }

    private fun showNotice(notice: AppNotice) {
        noticeDismissJob?.cancel()
        activeNotice.value = notice
        val autoDismissMs = when (notice) {
            is AppNotice.ClientUpgradeRequired -> null
            is AppNotice.ProfileRefreshed,
            AppNotice.ProfileUnchanged,
            AppNotice.SignedInPlaceholder,
            AppNotice.SignedOut,
            AppNotice.DeviceRemoved,
            AppNotice.UpdateUpToDate,
            AppNotice.ConnectRequiredForLatencyTest,
            is AppNotice.CustomRuleApplied,
            AppNotice.CustomRulesCleared,
            -> NOTICE_SHORT_AUTO_DISMISS_MS
            else -> NOTICE_ERROR_AUTO_DISMISS_MS
        }
        if (autoDismissMs != null) {
            noticeDismissJob = viewModelScope.launch {
                delay(autoDismissMs)
                if (activeNotice.value == notice) {
                    activeNotice.value = null
                }
            }
        }
    }

    fun signIn(email: String, password: String) {
        viewModelScope.launch {
            dismissNotice()
            vpnController.appendDiagnosticLog("APP", "signInWithPassword start")
            when (val result = authSessionManager.signInWithPassword(email, password)) {
                is ServiceResult.Success -> {
                    vpnController.appendDiagnosticLog("APP", "signInWithPassword ok")
                    showNotice(AppNotice.SignedInPlaceholder)
                    launchProfileSync(force = true, quiet = false)
                }
                is ServiceResult.Failure -> {
                    vpnController.appendDiagnosticLog("APP", "signInWithPassword failed notice=${result.notice}")
                    showNotice(result.notice)
                }
            }
        }
    }

    fun createOAuthAuthorizeUrl(provider: String? = null): String {
        vpnController.appendDiagnosticLog("UI", "tap OAuth signIn provider=${provider ?: "default"}")
        return authSessionManager.startOAuthSession(provider = provider)
    }

    fun handleOAuthCallback(code: String?, state: String?) {
        vpnController.appendDiagnosticLog("UI", "OAuth callback received hasCode=${!code.isNullOrBlank()} hasState=${!state.isNullOrBlank()}")
        viewModelScope.launch {
            dismissNotice()
            when (val result = authSessionManager.completeOAuthCallback(code = code, state = state)) {
                is ServiceResult.Success -> {
                    vpnController.appendDiagnosticLog("APP", "OAuth callback exchange ok")
                    showNotice(AppNotice.SignedInPlaceholder)
                    launchProfileSync(force = true, quiet = false)
                }
                is ServiceResult.Failure -> {
                    vpnController.appendDiagnosticLog("APP", "OAuth callback failed notice=${result.notice}")
                    showNotice(result.notice)
                }
            }
        }
    }

    fun selectMembership(membershipId: String) {
        authSessionManager.selectMembership(membershipId)
        launchProfileSync(force = false, quiet = false)
    }

    fun refreshProfile(force: Boolean = false) {
        viewModelScope.launch {
            authSessionManager.refreshAccount()
            launchProfileSync(force = force, quiet = false)
        }
    }

    fun isVpnActive(): Boolean = vpnController.connectionState.value.isActive

    fun isVpnActiveOrStarting(): Boolean {
        val state = vpnController.connectionState.value
        return isPreparingConnect.value || state.isActive || state is VpnConnectionState.Starting || state is VpnConnectionState.Reconnecting
    }

    fun disconnectVpn() {
        val wasPreparing = isPreparingConnect.value
        connectJob?.cancel()
        connectJob = null
        isPreparingConnect.value = false
        vpnController.appendDiagnosticLog("UI", "disconnectVpn state=${vpnController.connectionState.value} wasPreparing=$wasPreparing")
        viewModelScope.launch {
            activeNotice.value = null
            if (!wasPreparing || vpnController.connectionState.value !is VpnConnectionState.Stopped) {
                vpnController.disconnect()
            }
        }
    }

    fun connectVpnAfterPermissionGranted() {
        if (isPreparingConnect.value || vpnController.connectionState.value is VpnConnectionState.Starting) return
        isPreparingConnect.value = true
        dismissNotice()
        connectJob = viewModelScope.launch {
            try {
                vpnController.appendDiagnosticLog("APP", "connectVpn start (autoMode=${selectedAutoMode.value})")
                val signedIn = authSessionManager.state.value as? AuthSessionState.SignedIn
                val membershipId = signedIn?.selectedMembership?.membershipId

                // If cold-start profile sync is still in flight and we have no cached profile yet,
                // wait briefly for it to complete instead of immediately failing with SubscriptionEmpty.
                if (profileManager.profile.value == null && profileSyncJob?.isActive == true) {
                    vpnController.appendDiagnosticLog("APP", "waiting for in-flight cold-start profile sync before connect")
                    withTimeoutOrNull(PROFILE_SYNC_WAIT_MS) {
                        profileSyncJob?.join()
                    }
                }

                if (!membershipId.isNullOrBlank()) {
                    if (lastBoundMembershipId == membershipId) {
                        verifyDeviceBindingInBackground(membershipId)
                    } else {
                        val bindResult = withTimeoutOrNull(DEVICE_BIND_CONNECT_TIMEOUT_MS) {
                            authSessionManager.bindCurrentDevice(membershipId)
                        }
                        when (bindResult) {
                            null -> {
                                vpnController.appendDiagnosticLog("WRN", "bindCurrentDevice timed out (${DEVICE_BIND_CONNECT_TIMEOUT_MS}ms); continuing connect")
                                verifyDeviceBindingInBackground(membershipId)
                            }
                            is ServiceResult.Success -> {
                                lastBoundMembershipId = membershipId
                            }
                            is ServiceResult.Failure -> {
                                vpnController.appendDiagnosticLog("APP", "bindCurrentDevice failed notice=${bindResult.notice}")
                                if (isHardBindBlock(bindResult.notice)) {
                                    showNotice(bindResult.notice)
                                    return@launch
                                }
                            }
                        }
                    }
                }

                val currentProfile = profileManager.profile.value
                if (currentProfile == null) {
                    vpnController.appendDiagnosticLog("ERR", "connect aborted: subscription profile is null")
                    showNotice(AppNotice.SubscriptionEmpty)
                    return@launch
                }
                val targetNodeId = if (selectedAutoMode.value) {
                    SingBoxConfigBuilder.DEFAULT_AUTO_TAG
                } else {
                    currentProfile.primaryGroup?.selectedNode?.id ?: SingBoxConfigBuilder.DEFAULT_AUTO_TAG
                }
                vpnController.connect(
                    rawConfigJson = currentProfile.rawSingBoxConfigJson,
                    selectedNodeId = targetNodeId,
                    bypassPackages = bypassPackages.value,
                    customRules = customRuleManager.rules.value,
                )
            } finally {
                isPreparingConnect.value = false
                connectJob = null
            }
        }
    }

    private fun isHardBindBlock(notice: AppNotice): Boolean =
        notice == AppNotice.DeviceLimitExceeded ||
            notice == AppNotice.MembershipInactive ||
            notice == AppNotice.MembershipNotFound ||
            notice == AppNotice.AccountDisabled

    private fun verifyDeviceBindingInBackground(membershipId: String) {
        viewModelScope.launch {
            when (val result = authSessionManager.bindCurrentDevice(membershipId)) {
                is ServiceResult.Success -> {
                    lastBoundMembershipId = membershipId
                }
                is ServiceResult.Failure -> {
                    vpnController.appendDiagnosticLog("APP", "background bindCurrentDevice failed notice=${result.notice}")
                    if (isHardBindBlock(result.notice)) {
                        lastBoundMembershipId = null
                        if (isVpnActiveOrStarting()) {
                            vpnController.disconnect()
                        }
                        showNotice(result.notice)
                    }
                }
            }
        }
    }

    fun onVpnPermissionDenied() {
        vpnController.appendDiagnosticLog("WRN", "VPN permission denied by user")
        showNotice(AppNotice.VpnPermissionDenied)
    }

    fun setRoutingMode(mode: RoutingMode) {
        tokenStore.saveRoutingModeName(mode.name)
        viewModelScope.launch {
            vpnController.setRoutingMode(mode)
        }
    }

    fun selectAutoNode() {
        dismissNotice()
        selectedAutoMode.value = true
        tokenStore.saveSelectedNodeId(null)
        viewModelScope.launch {
            vpnController.selectNode(SingBoxConfigBuilder.DEFAULT_AUTO_TAG)
        }
    }

    fun selectNode(groupId: String, nodeId: String) {
        dismissNotice()
        selectedAutoMode.value = false
        tokenStore.saveSelectedNodeId(nodeId)
        viewModelScope.launch {
            profileManager.selectNode(groupId = groupId, nodeId = nodeId)
            vpnController.selectNode(nodeId)
        }
    }

    fun runLatencyTest() {
        val nodes = profileManager.profile.value?.primaryGroup?.nodes.orEmpty()
        if (nodes.isEmpty()) {
            showNotice(AppNotice.SubscriptionEmpty)
            return
        }
        if (isTestingDirectLatency.value) return
        dismissNotice()
        latencyTestJob?.cancel()
        isTestingDirectLatency.value = true
        latencyTestJob = viewModelScope.launch {
            vpnController.appendDiagnosticLog("PROBE", "direct latency test started nodes=${nodes.size}")
            try {
                val results = latencyProber.probeAll(
                    nodes = nodes,
                    onNodeResult = { nodeId, latencyMs ->
                        directNodeLatencies.update { current -> current + (nodeId to latencyMs) }
                    },
                )
                val reachable = results.values.count { it > 0 }
                vpnController.appendDiagnosticLog(
                    "PROBE",
                    "direct latency test finished reachable=$reachable/${results.size}",
                )
            } finally {
                isTestingDirectLatency.value = false
                latencyTestJob = null
            }
        }
    }

    fun refreshDiagnosticLogs() {
        diagnosticLogs.value = vpnController.readDiagnosticLogs()
    }

    fun clearDiagnosticLogs() {
        vpnController.clearDiagnosticLogs()
        diagnosticLogs.value = emptyList()
    }

    fun setDiagnosticLoggingEnabled(enabled: Boolean) {
        vpnController.setDiagnosticLoggingEnabled(enabled)
        isDiagnosticLoggingEnabled.value = enabled
        if (enabled) {
            vpnController.appendDiagnosticLog(
                "APP",
                "diagnostic logging enabled v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) api=${Build.VERSION.SDK_INT}",
            )
            diagnosticLogs.value = vpnController.readDiagnosticLogs()
        } else {
            vpnController.clearDiagnosticLogs()
            diagnosticLogs.value = emptyList()
        }
    }

    fun loadDevices() {
        viewModelScope.launch {
            isLoadingDevices.value = true
            try {
                when (val result = authSessionManager.listDevices(membershipId = null)) {
                    is ServiceResult.Success -> devices.value = result.value
                    is ServiceResult.Failure -> showNotice(result.notice)
                }
            } finally {
                isLoadingDevices.value = false
            }
        }
    }

    fun unbindDevice(deviceId: String) {
        val targetDevice = devices.value.firstOrNull { it.id == deviceId } ?: return
        if (!targetDevice.isCurrent) return
        viewModelScope.launch {
            when (val result = authSessionManager.deleteDevice(targetDevice)) {
                is ServiceResult.Success -> {
                    lastBoundMembershipId = null
                    devices.value = devices.value.filterNot { it.id == deviceId }
                    if (vpnController.connectionState.value.isActive) {
                        vpnController.disconnect()
                    }
                    showNotice(AppNotice.DeviceRemoved)
                    authSessionManager.refreshAccount()
                }
                is ServiceResult.Failure -> {
                    showNotice(result.notice)
                }
            }
        }
    }

    fun toggleBypassPackage(packageName: String) {
        val updated = bypassPackages.value.toMutableSet().apply {
            if (!add(packageName)) remove(packageName)
        }.toSet()
        bypassPackages.value = updated
        tokenStore.saveBypassPackages(updated)
        viewModelScope.launch {
            vpnController.setBypassPackages(updated)
        }
    }

    fun addCustomRule(
        matchType: CustomRuleMatchType,
        value: String,
        action: CustomRuleAction,
    ) {
        val updated = customRuleManager.upsert(
            matchType = matchType,
            value = value,
            action = action,
        )
        vpnController.appendDiagnosticLog("RULES", "upsert ${matchType.wireLabel}:$value -> $action total=${updated.size}")
        showNotice(AppNotice.CustomRuleApplied(value = value, action = action))
        viewModelScope.launch {
            vpnController.setCustomRules(updated)
        }
    }

    fun toggleCustomRule(ruleId: String) {
        val updated = customRuleManager.toggleEnabled(ruleId)
        vpnController.appendDiagnosticLog("RULES", "toggle id=$ruleId enabled=${updated.count { it.isEnabled }}/${updated.size}")
        viewModelScope.launch {
            vpnController.setCustomRules(updated)
        }
    }

    fun updateCustomRuleAction(ruleId: String, action: CustomRuleAction) {
        val updated = customRuleManager.updateAction(ruleId, action)
        val rule = updated.firstOrNull { it.id == ruleId }
        vpnController.appendDiagnosticLog("RULES", "updateAction id=$ruleId -> $action")
        if (rule != null) {
            showNotice(AppNotice.CustomRuleApplied(value = rule.value, action = action))
        }
        viewModelScope.launch {
            vpnController.setCustomRules(updated)
        }
    }

    fun deleteCustomRule(ruleId: String) {
        val updated = customRuleManager.delete(ruleId)
        vpnController.appendDiagnosticLog("RULES", "delete id=$ruleId remaining=${updated.size}")
        viewModelScope.launch {
            vpnController.setCustomRules(updated)
        }
    }

    fun clearCustomRules() {
        val updated = customRuleManager.clearAll()
        vpnController.appendDiagnosticLog("RULES", "clearAll")
        showNotice(AppNotice.CustomRulesCleared)
        viewModelScope.launch {
            vpnController.setCustomRules(updated)
        }
    }

    fun checkForUpdates(silent: Boolean) {
        viewModelScope.launch {
            isCheckingUpdate.value = true
            try {
                val result = appUpdater.checkForUpdate(
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
                )
                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        availableUpdate.value = result.update
                        if (!silent) {
                            showNotice(AppNotice.UpdateAvailable(result.update.version))
                        }
                    }
                    UpdateCheckResult.UpToDate -> {
                        availableUpdate.value = null
                        if (!silent) {
                            showNotice(AppNotice.UpdateUpToDate)
                        }
                    }
                    UpdateCheckResult.Failed -> {
                        if (!silent) {
                            showNotice(AppNotice.UpdateFailed)
                        }
                    }
                }
            } finally {
                isCheckingUpdate.value = false
            }
        }
    }

    fun downloadAndInstallUpdate(
        cacheDir: File,
        onReadyToInstall: (File) -> Unit,
    ) {
        val update = availableUpdate.value ?: return
        if (downloadProgress.value != null) return
        viewModelScope.launch {
            downloadProgress.value = 0f
            try {
                val result = appUpdater.downloadAndVerify(
                    update = update,
                    cacheDir = cacheDir,
                    onProgress = { downloaded, total ->
                        downloadProgress.value = if (total > 0L) {
                            (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                )
                when (result) {
                    is UpdateDownloadResult.ReadyToInstall -> {
                        // Cleanly tear down an active VPN tunnel before invoking the APK installer
                        // so :bg flushes/closes cache.db cleanly before PackageManager kills processes.
                        if (isVpnActiveOrStarting()) {
                            vpnController.appendDiagnosticLog("APP", "disconnecting VPN before in-app APK install")
                            vpnController.disconnect()
                            withTimeoutOrNull(PRE_INSTALL_DISCONNECT_WAIT_MS) {
                                vpnController.connectionState.first {
                                    it is VpnConnectionState.Stopped || it is VpnConnectionState.Failed
                                }
                            }
                        }
                        onReadyToInstall(result.apkFile)
                    }
                    UpdateDownloadResult.ChecksumMismatch -> {
                        showNotice(AppNotice.UpdateChecksumMismatch)
                    }
                    UpdateDownloadResult.Failed -> {
                        showNotice(AppNotice.UpdateFailed)
                    }
                }
            } finally {
                downloadProgress.value = null
            }
        }
    }

    fun setLanguage(newLanguage: AppLanguage) {
        language.value = newLanguage
        tokenStore.savePreferredLanguageTag(newLanguage.tag)
    }

    fun setThemeMode(newThemeMode: AppThemeMode) {
        themeMode.value = newThemeMode
        tokenStore.saveThemeModeName(newThemeMode.name)
    }

    fun signOut() {
        connectJob?.cancel()
        connectJob = null
        profileSyncJob?.cancel()
        profileSyncJob = null
        lastBoundMembershipId = null
        isPreparingConnect.value = false
        latencyTestJob?.cancel()
        latencyTestJob = null
        isTestingDirectLatency.value = false
        directNodeLatencies.value = emptyMap()
        viewModelScope.launch {
            vpnController.disconnect()
            profileManager.clear()
            tokenStore.saveSelectedNodeId(null)
            selectedAutoMode.value = true
            devices.value = emptyList()
            authSessionManager.signOut()
            showNotice(AppNotice.SignedOut)
        }
    }

    private fun launchProfileSync(force: Boolean, quiet: Boolean) {
        profileSyncJob?.cancel()
        profileSyncJob = viewModelScope.launch {
            syncSelectedMembershipProfile(force = force, quiet = quiet)
        }
    }

    private suspend fun syncSelectedMembershipProfile(force: Boolean, quiet: Boolean) {
        val signedIn = authSessionManager.state.value as? AuthSessionState.SignedIn ?: return
        val membership = signedIn.selectedMembership ?: run {
            if (!quiet) showNotice(AppNotice.SubscriptionEmpty)
            return
        }
        profileManager.loadCached(membership.membershipId, profileName = membership.planName)
        applyPersistedNodeSelection()
        isRefreshingProfile.value = true
        try {
            val bindResult = authSessionManager.bindCurrentDevice(membership.membershipId)
            when (bindResult) {
                is ServiceResult.Success -> {
                    lastBoundMembershipId = membership.membershipId
                }
                is ServiceResult.Failure -> {
                    if (bindResult.notice == AppNotice.DeviceLimitExceeded) {
                        showNotice(bindResult.notice)
                    }
                }
            }
            when (
                val result = profileManager.refreshProfile(
                    membershipId = membership.membershipId,
                    profileName = membership.planName,
                    force = force,
                )
            ) {
                is ServiceResult.Success -> {
                    applyPersistedNodeSelection()
                    val outcome = result.value
                    when (outcome) {
                        is ProfileRefreshOutcome.Updated ->
                            vpnController.appendDiagnosticLog("APP", "profile updated nodes=${outcome.profile.totalNodeCount}")
                        is ProfileRefreshOutcome.NotModified ->
                            vpnController.appendDiagnosticLog("APP", "profile unchanged (304)")
                    }
                    if (!quiet) {
                        when (outcome) {
                            is ProfileRefreshOutcome.Updated ->
                                showNotice(AppNotice.ProfileRefreshed(outcome.profile.totalNodeCount))
                            is ProfileRefreshOutcome.NotModified ->
                                showNotice(AppNotice.ProfileUnchanged)
                        }
                    }
                }
                is ServiceResult.Failure -> {
                    vpnController.appendDiagnosticLog("APP", "profile refresh failed notice=${result.notice}")
                    if (!quiet) showNotice(result.notice)
                }
            }
        } finally {
            isRefreshingProfile.value = false
        }
    }

    private fun applyPersistedNodeSelection() {
        val persistedNodeId = tokenStore.readSelectedNodeId()
        if (persistedNodeId.isNullOrBlank()) {
            selectedAutoMode.value = true
            return
        }
        val group = profileManager.profile.value?.primaryGroup ?: return
        if (group.nodes.any { it.id == persistedNodeId }) {
            profileManager.selectNode(groupId = group.id, nodeId = persistedNodeId)
            selectedAutoMode.value = false
        } else if (group.nodes.isNotEmpty()) {
            tokenStore.saveSelectedNodeId(null)
            selectedAutoMode.value = true
        }
    }

    private fun loadStoredRoutingMode(): RoutingMode? {
        val stored = tokenStore.readRoutingModeName() ?: return null
        return RoutingMode.entries.firstOrNull { it.name == stored }
    }

    private fun loadStoredLanguage(): AppLanguage {
        val stored = tokenStore.readPreferredLanguageTag()
        return AppLanguage.entries.firstOrNull { it.tag == stored } ?: AppLanguage.SYSTEM
    }

    private fun loadStoredThemeMode(): AppThemeMode {
        val stored = tokenStore.readThemeModeName()
        return AppThemeMode.entries.firstOrNull { it.name == stored } ?: AppThemeMode.SYSTEM
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        const val NOTICE_SHORT_AUTO_DISMISS_MS = 3_000L
        const val NOTICE_ERROR_AUTO_DISMISS_MS = 5_000L
        const val PROFILE_SYNC_WAIT_MS = 8_000L
        const val DEVICE_BIND_CONNECT_TIMEOUT_MS = 4_000L
        const val PRE_INSTALL_DISCONNECT_WAIT_MS = 1_500L

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AurelixViewModel(
                        authSessionManager = container.authSessionManager,
                        profileManager = container.profileManager,
                        customRuleManager = container.customRuleManager,
                        vpnController = container.vpnController,
                        latencyProber = container.latencyProber,
                        tokenStore = container.tokenStore,
                        appUpdater = container.appUpdater,
                        isKernelBundled = container.libboxBridge.isBinaryAvailable,
                    ) as T
                }
            }
    }
}
