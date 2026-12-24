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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import link.aurelixes.android.AppContainer
import link.aurelixes.android.BuildConfig
import link.aurelixes.android.core.service.AppUpdater
import link.aurelixes.android.core.service.AuthSessionManager
import link.aurelixes.android.core.service.AuthSessionState
import link.aurelixes.android.core.service.AvailableUpdate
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
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.SubscriptionProfile
import link.aurelixes.android.core.shared.VpnConnectionState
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
    val availableUpdate: AvailableUpdate? = null,
    val isCheckingUpdate: Boolean = false,
    val downloadProgress: Float? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val diagnosticLogs: List<String> = emptyList(),
    val activeNotice: AppNotice? = null,
)

class AurelixViewModel(
    private val authSessionManager: AuthSessionManager,
    private val profileManager: ProfileManager,
    private val vpnController: VpnController,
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

    val uiState: StateFlow<AurelixUiState> = combine(
        combine(
            authSessionManager.state,
            profileManager.profile,
            vpnController.connectionState,
            vpnController.routingMode,
        ) { auth, profile, vpn, mode -> Quad(auth, profile, vpn, mode) },
        combine(
            vpnController.nodeLatencies,
            vpnController.isTestingLatency,
            selectedAutoMode,
            isRefreshingProfile,
        ) { latencies, testing, autoMode, refreshing -> Quad(latencies, testing, autoMode, refreshing) },
        combine(
            devices,
            isLoadingDevices,
            bypassPackages,
            availableUpdate,
        ) { devList, devLoading, bypass, update -> Quad(devList, devLoading, bypass, update) },
        combine(
            isCheckingUpdate,
            downloadProgress,
            language,
            themeMode,
        ) { checking, progress, lang, theme -> Quad(checking, progress, lang, theme) },
        combine(
            diagnosticLogs,
            activeNotice,
        ) { logs, notice -> logs to notice },
    ) { core, vpnMeta, m3, prefs, extra ->
        val vpnNotice = (core.third as? VpnConnectionState.Failed)?.notice
        AurelixUiState(
            authState = core.first,
            profile = core.second,
            vpnState = core.third,
            routingMode = core.fourth,
            selectedAutoMode = vpnMeta.third,
            nodeLatencies = vpnMeta.first,
            isTestingLatency = vpnMeta.second,
            isKernelBundled = isKernelBundled,
            isRefreshingProfile = vpnMeta.fourth,
            devices = m3.first,
            isLoadingDevices = m3.second,
            bypassPackages = m3.third,
            availableUpdate = m3.fourth,
            isCheckingUpdate = prefs.first,
            downloadProgress = prefs.second,
            language = prefs.third,
            themeMode = prefs.fourth,
            diagnosticLogs = extra.first,
            activeNotice = extra.second ?: vpnNotice,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
        initialValue = AurelixUiState(
            authState = authSessionManager.state.value,
            isKernelBundled = isKernelBundled,
            bypassPackages = bypassPackages.value,
            language = language.value,
            themeMode = themeMode.value,
        ),
    )

    init {
        vpnController.appendDiagnosticLog(
            "APP",
            "launch v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) api=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()} kernelBundled=$isKernelBundled",
        )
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
                        syncSelectedMembershipProfile(force = false, quiet = true)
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

    fun dismissNotice() {
        noticeDismissJob?.cancel()
        noticeDismissJob = null
        activeNotice.value = null
    }

    private fun showNotice(notice: AppNotice) {
        noticeDismissJob?.cancel()
        activeNotice.value = notice
        val shouldAutoDismiss = when (notice) {
            is AppNotice.ProfileRefreshed,
            AppNotice.ProfileUnchanged,
            AppNotice.SignedInPlaceholder,
            AppNotice.SignedOut,
            AppNotice.DeviceRemoved,
            AppNotice.UpdateUpToDate,
            AppNotice.ConnectRequiredForLatencyTest,
            -> true
            else -> false
        }
        if (shouldAutoDismiss) {
            noticeDismissJob = viewModelScope.launch {
                delay(3_000L)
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
                    syncSelectedMembershipProfile(force = true, quiet = false)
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
                    syncSelectedMembershipProfile(force = true, quiet = false)
                }
                is ServiceResult.Failure -> {
                    vpnController.appendDiagnosticLog("APP", "OAuth callback failed notice=${result.notice}")
                    showNotice(result.notice)
                }
            }
        }
    }

    fun selectMembership(membershipId: String) {
        vpnController.appendDiagnosticLog("UI", "tap selectMembership id=$membershipId")
        authSessionManager.selectMembership(membershipId)
        viewModelScope.launch {
            syncSelectedMembershipProfile(force = false, quiet = false)
        }
    }

    fun refreshProfile(force: Boolean = false) {
        vpnController.appendDiagnosticLog("UI", "tap refreshProfile force=$force")
        viewModelScope.launch {
            authSessionManager.refreshAccount()
            syncSelectedMembershipProfile(force = force, quiet = false)
        }
    }

    fun isVpnActive(): Boolean = vpnController.connectionState.value.isActive

    fun isVpnActiveOrStarting(): Boolean {
        val state = vpnController.connectionState.value
        return state.isActive || state is VpnConnectionState.Starting || state is VpnConnectionState.Reconnecting
    }

    fun disconnectVpn() {
        vpnController.appendDiagnosticLog("UI", "tap disconnectVpn currentState=${vpnController.connectionState.value}")
        viewModelScope.launch {
            activeNotice.value = null
            vpnController.disconnect()
        }
    }

    fun connectVpnAfterPermissionGranted() {
        viewModelScope.launch {
            dismissNotice()
            vpnController.appendDiagnosticLog("APP", "connectVpn tapped (autoMode=${selectedAutoMode.value})")
            val signedIn = authSessionManager.state.value as? AuthSessionState.SignedIn
            val membershipId = signedIn?.selectedMembership?.membershipId
            if (!membershipId.isNullOrBlank()) {
                val bindResult = authSessionManager.bindCurrentDevice(membershipId)
                if (bindResult is ServiceResult.Failure) {
                    vpnController.appendDiagnosticLog("APP", "bindCurrentDevice failed notice=${bindResult.notice}")
                    val isHardBlock = bindResult.notice == AppNotice.DeviceLimitExceeded ||
                        bindResult.notice == AppNotice.MembershipInactive ||
                        bindResult.notice == AppNotice.MembershipNotFound ||
                        bindResult.notice == AppNotice.AccountDisabled
                    if (isHardBlock) {
                        showNotice(bindResult.notice)
                        return@launch
                    }
                } else {
                    vpnController.appendDiagnosticLog("APP", "bindCurrentDevice ok")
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
            )
        }
    }

    fun onVpnPermissionDenied() {
        vpnController.appendDiagnosticLog("WRN", "VPN permission denied by user")
        showNotice(AppNotice.VpnPermissionDenied)
    }

    fun setRoutingMode(mode: RoutingMode) {
        vpnController.appendDiagnosticLog("UI", "tap setRoutingMode mode=${mode.wireValue}")
        tokenStore.saveRoutingModeName(mode.name)
        viewModelScope.launch {
            vpnController.setRoutingMode(mode)
        }
    }

    fun selectAutoNode() {
        vpnController.appendDiagnosticLog("UI", "tap selectAutoNode")
        dismissNotice()
        selectedAutoMode.value = true
        tokenStore.saveSelectedNodeId(null)
        viewModelScope.launch {
            vpnController.selectNode(SingBoxConfigBuilder.DEFAULT_AUTO_TAG)
        }
    }

    fun selectNode(groupId: String, nodeId: String) {
        vpnController.appendDiagnosticLog("UI", "tap selectNode group=$groupId node=$nodeId")
        dismissNotice()
        selectedAutoMode.value = false
        tokenStore.saveSelectedNodeId(nodeId)
        viewModelScope.launch {
            profileManager.selectNode(groupId = groupId, nodeId = nodeId)
            vpnController.selectNode(nodeId)
        }
    }

    fun runLatencyTest() {
        vpnController.appendDiagnosticLog("UI", "tap runLatencyTest vpnActive=${vpnController.connectionState.value.isActive}")
        if (!vpnController.connectionState.value.isActive) {
            showNotice(AppNotice.ConnectRequiredForLatencyTest)
            return
        }
        viewModelScope.launch {
            vpnController.runUrlTest(SingBoxConfigBuilder.DEFAULT_PROXY_TAG)
        }
    }

    fun refreshDiagnosticLogs() {
        diagnosticLogs.value = vpnController.readDiagnosticLogs()
    }

    fun clearDiagnosticLogs() {
        vpnController.clearDiagnosticLogs()
        diagnosticLogs.value = emptyList()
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
        val removedCurrent = devices.value.firstOrNull { it.id == deviceId }?.isCurrent == true
        viewModelScope.launch {
            when (val result = authSessionManager.deleteDevice(deviceId)) {
                is ServiceResult.Success -> {
                    devices.value = devices.value.filterNot { it.id == deviceId }
                    if (removedCurrent && vpnController.connectionState.value.isActive) {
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
        vpnController.appendDiagnosticLog("UI", "tap toggleBypassPackage pkg=$packageName totalBypass=${updated.size}")
        bypassPackages.value = updated
        tokenStore.saveBypassPackages(updated)
        viewModelScope.launch {
            vpnController.setBypassPackages(updated)
        }
    }

    fun checkForUpdates(silent: Boolean) {
        viewModelScope.launch {
            isCheckingUpdate.value = true
            try {
                val result = appUpdater.checkForUpdate(
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    supportedAbis = Build.SUPPORTED_ABIS.toList(),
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
                        onReadyToInstall(result.apkFile)
                    }
                    UpdateDownloadResult.ChecksumMismatch -> {
                        activeNotice.value = AppNotice.UpdateChecksumMismatch
                    }
                    UpdateDownloadResult.Failed -> {
                        activeNotice.value = AppNotice.UpdateFailed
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
        viewModelScope.launch {
            vpnController.disconnect()
            profileManager.clear()
            tokenStore.saveSelectedNodeId(null)
            selectedAutoMode.value = true
            devices.value = emptyList()
            authSessionManager.signOut()
            activeNotice.value = AppNotice.SignedOut
        }
    }

    private suspend fun syncSelectedMembershipProfile(force: Boolean, quiet: Boolean) {
        val signedIn = authSessionManager.state.value as? AuthSessionState.SignedIn ?: return
        val membership = signedIn.selectedMembership ?: run {
            if (!quiet) activeNotice.value = AppNotice.SubscriptionEmpty
            return
        }
        profileManager.loadCached(membership.membershipId, profileName = membership.planName)
        applyPersistedNodeSelection()
        isRefreshingProfile.value = true
        try {
            val bindResult = authSessionManager.bindCurrentDevice(membership.membershipId)
            if (bindResult is ServiceResult.Failure && bindResult.notice == AppNotice.DeviceLimitExceeded) {
                activeNotice.value = bindResult.notice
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
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AurelixViewModel(
                        authSessionManager = container.authSessionManager,
                        profileManager = container.profileManager,
                        vpnController = container.vpnController,
                        tokenStore = container.tokenStore,
                        appUpdater = container.appUpdater,
                        isKernelBundled = container.libboxBridge.isBinaryAvailable,
                    ) as T
                }
            }
    }
}
