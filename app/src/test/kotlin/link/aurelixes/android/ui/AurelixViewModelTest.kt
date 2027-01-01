package link.aurelixes.android.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import link.aurelixes.android.core.service.AppUpdater
import link.aurelixes.android.core.service.AurelixApi
import link.aurelixes.android.core.service.AurelixServiceError
import link.aurelixes.android.core.service.AuthSessionManager
import link.aurelixes.android.core.service.CustomRuleManager
import link.aurelixes.android.core.service.DeviceMetadata
import link.aurelixes.android.core.service.FakeDevAurelixApi
import link.aurelixes.android.core.service.InMemoryCustomRuleStore
import link.aurelixes.android.core.service.InMemoryProfileCacheStore
import link.aurelixes.android.core.service.InMemoryTokenStore
import link.aurelixes.android.core.service.ProfileManager
import link.aurelixes.android.core.service.ServiceResult
import link.aurelixes.android.core.service.Sha256HwidProvider
import link.aurelixes.android.core.service.SubscriptionFetchResult
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.ProxyNode
import link.aurelixes.android.core.shared.VpnConnectionState
import link.aurelixes.android.core.vpn.NodeLatencyProber
import link.aurelixes.android.core.vpn.SingBoxConfigBuilder
import link.aurelixes.android.core.vpn.StubLibboxBridge
import link.aurelixes.android.core.vpn.StubVpnController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AurelixViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun unbindDeviceIgnoresNonCurrentDevicesAndUnbindsCurrentDeviceWithDisconnect() = runTest(testDispatcher) {
        val currentDevice = ClientDeviceInfo(
            id = "device-current",
            membershipId = FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID,
            hwid = "a".repeat(64),
            platform = "android",
            deviceName = "Pixel 9",
            osVersion = "15",
            arch = "arm64",
            appVersion = "0.1.11",
            lastSeenAtIso = "2026-12-31T00:00:00Z",
            createdAtIso = "2026-12-01T00:00:00Z",
            isCurrent = true,
        )
        val otherDevice = ClientDeviceInfo(
            id = "device-other",
            membershipId = FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID,
            hwid = "b".repeat(64),
            platform = "macos",
            deviceName = "MacBook Pro",
            osVersion = "15.2",
            arch = "arm64",
            appVersion = "0.1.11",
            lastSeenAtIso = "2026-12-30T00:00:00Z",
            createdAtIso = "2026-12-01T00:00:00Z",
            isCurrent = false,
        )

        val deletedDeviceIds = mutableListOf<String>()
        val baseApi = FakeDevAurelixApi(clockEpochMs = { 1_700_000_000_000L })
        val fakeApi = object : AurelixApi by baseApi {
            override suspend fun listDevices(
                accessToken: String,
                membershipId: String?,
            ): ServiceResult<List<ClientDeviceInfo>> = ServiceResult.Success(listOf(currentDevice, otherDevice))

            override suspend fun deleteDevice(
                accessToken: String,
                deviceId: String,
            ): ServiceResult<Unit> {
                deletedDeviceIds.add(deviceId)
                return ServiceResult.Success(Unit)
            }
        }

        val tokenStore = InMemoryTokenStore()
        val hwidProvider = Sha256HwidProvider(
            tokenStore = tokenStore,
            appVersion = "0.1.11",
            uuidGenerator = { "vm-test-uuid" },
            modelProvider = { "Pixel 9" },
            osVersionProvider = { "15" },
            abiProvider = { "arm64-v8a" },
        )
        val authManager = AuthSessionManager(
            api = fakeApi,
            tokenStore = tokenStore,
            hwidProvider = hwidProvider,
            clockEpochMs = { 1_700_000_000_000L },
        )
        val profileManager = ProfileManager(
            api = fakeApi,
            authSessionManager = authManager,
            cacheStore = InMemoryProfileCacheStore(),
        )
        val customRuleManager = CustomRuleManager(store = InMemoryCustomRuleStore())
        val vpnController = StubVpnController(
            configBuilder = SingBoxConfigBuilder(),
            libboxBridge = StubLibboxBridge(),
        )
        val noOpLatencyProber = object : NodeLatencyProber {
            override suspend fun probe(node: ProxyNode, timeoutMs: Int): Int = NodeLatencyProber.TIMEOUT_RESULT
            override suspend fun probeAll(
                nodes: List<ProxyNode>,
                maxConcurrency: Int,
                timeoutMs: Int,
                onNodeResult: (nodeId: String, latencyMs: Int) -> Unit,
            ): Map<String, Int> = emptyMap()
        }

        assertTrue(authManager.signInWithPassword("alice@aurelixes.link", "secret123") is ServiceResult.Success)
        val refresh = profileManager.refreshProfile(FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID)
        assertTrue(refresh is ServiceResult.Success)
        val profile = profileManager.profile.value!!
        vpnController.connect(rawConfigJson = profile.rawSingBoxConfigJson, selectedNodeId = null)
        assertTrue(vpnController.connectionState.value.isActive)

        val viewModel = AurelixViewModel(
            authSessionManager = authManager,
            profileManager = profileManager,
            customRuleManager = customRuleManager,
            vpnController = vpnController,
            latencyProber = noOpLatencyProber,
            tokenStore = tokenStore,
            appUpdater = AppUpdater(),
            isKernelBundled = false,
        )

        val observedNotices = mutableListOf<AppNotice>()
        val collectorJob = backgroundScope.launch {
            viewModel.uiState.collect { state ->
                state.activeNotice?.let { observedNotices.add(it) }
            }
        }

        viewModel.loadDevices()
        runCurrent()
        assertEquals(listOf(currentDevice, otherDevice), viewModel.uiState.value.devices)

        // 1. Attempting to unbind a non-current device is ignored
        viewModel.unbindDevice(otherDevice.id)
        runCurrent()
        assertTrue(deletedDeviceIds.isEmpty())
        assertEquals(listOf(currentDevice, otherDevice), viewModel.uiState.value.devices)
        assertTrue(vpnController.connectionState.value.isActive)
        assertNull(viewModel.uiState.value.activeNotice)

        // 2. Attempting to unbind an unknown device ID is ignored
        viewModel.unbindDevice("device-unknown")
        runCurrent()
        assertTrue(deletedDeviceIds.isEmpty())
        assertEquals(listOf(currentDevice, otherDevice), viewModel.uiState.value.devices)

        // 3. Unbinding the current device succeeds and disconnects active VPN
        viewModel.unbindDevice(currentDevice.id)
        runCurrent()
        assertEquals(listOf(currentDevice.id), deletedDeviceIds)
        assertEquals(listOf(otherDevice), viewModel.uiState.value.devices)
        assertEquals(VpnConnectionState.Stopped, vpnController.connectionState.first())
        assertTrue(observedNotices.contains(AppNotice.DeviceRemoved))

        collectorJob.cancel()
    }

    @Test
    fun noticesAutoDismissAfterTimeoutAndCanBeDismissedManually() = runTest(testDispatcher) {
        val tokenStore = InMemoryTokenStore()
        val api = FakeDevAurelixApi(clockEpochMs = { 1_700_000_000_000L })
        val hwidProvider = Sha256HwidProvider(
            tokenStore = tokenStore,
            appVersion = "0.1.15",
            uuidGenerator = { "notice-test-uuid" },
            modelProvider = { "Pixel 9" },
            osVersionProvider = { "15" },
            abiProvider = { "arm64-v8a" },
        )
        val authManager = AuthSessionManager(
            api = api,
            tokenStore = tokenStore,
            hwidProvider = hwidProvider,
            clockEpochMs = { 1_700_000_000_000L },
        )
        val profileManager = ProfileManager(
            api = api,
            authSessionManager = authManager,
            cacheStore = InMemoryProfileCacheStore(),
        )
        val vpnController = StubVpnController(
            configBuilder = SingBoxConfigBuilder(),
            libboxBridge = StubLibboxBridge(),
        )
        val noOpLatencyProber = object : NodeLatencyProber {
            override suspend fun probe(node: ProxyNode, timeoutMs: Int): Int = NodeLatencyProber.TIMEOUT_RESULT
            override suspend fun probeAll(
                nodes: List<ProxyNode>,
                maxConcurrency: Int,
                timeoutMs: Int,
                onNodeResult: (nodeId: String, latencyMs: Int) -> Unit,
            ): Map<String, Int> = emptyMap()
        }

        val viewModel = AurelixViewModel(
            authSessionManager = authManager,
            profileManager = profileManager,
            customRuleManager = CustomRuleManager(store = InMemoryCustomRuleStore()),
            vpnController = vpnController,
            latencyProber = noOpLatencyProber,
            tokenStore = tokenStore,
            appUpdater = AppUpdater(),
            isKernelBundled = false,
        )

        val collectorJob = backgroundScope.launch {
            viewModel.uiState.collect {}
        }

        // 1. Error notice auto-dismisses after NOTICE_ERROR_AUTO_DISMISS_MS
        viewModel.signIn("invalid-email", "")
        runCurrent()
        assertEquals(AppNotice.InvalidCredentials, viewModel.uiState.value.activeNotice)

        advanceTimeBy(AurelixViewModel.NOTICE_ERROR_AUTO_DISMISS_MS - 100L)
        runCurrent()
        assertEquals(AppNotice.InvalidCredentials, viewModel.uiState.value.activeNotice)

        advanceTimeBy(200L)
        runCurrent()
        assertNull(viewModel.uiState.value.activeNotice)

        // 2. SignedOut notice auto-dismisses after NOTICE_SHORT_AUTO_DISMISS_MS (no longer bypasses showNotice)
        viewModel.signOut()
        runCurrent()
        assertEquals(AppNotice.SignedOut, viewModel.uiState.value.activeNotice)

        advanceTimeBy(AurelixViewModel.NOTICE_SHORT_AUTO_DISMISS_MS + 100L)
        runCurrent()
        assertNull(viewModel.uiState.value.activeNotice)

        // 3. Manual dismissNotice clears immediately
        viewModel.onVpnPermissionDenied()
        runCurrent()
        assertEquals(AppNotice.VpnPermissionDenied, viewModel.uiState.value.activeNotice)
        viewModel.dismissNotice()
        runCurrent()
        assertNull(viewModel.uiState.value.activeNotice)

        collectorJob.cancel()
    }

    @Test
    fun connectWaitsForColdStartProfileSyncAndDoesNotStallOnSlowDeviceBind() = runTest(testDispatcher) {
        val baseApi = FakeDevAurelixApi(clockEpochMs = { 1_700_000_000_000L })
        var bindCalls = 0
        val slowApi = object : AurelixApi by baseApi {
            override suspend fun bindDevice(
                accessToken: String,
                membershipId: String,
                device: DeviceMetadata,
            ): ServiceResult<ClientDeviceInfo> {
                bindCalls++
                if (bindCalls == 1) {
                    // Initial profile sync bind is quick so fetchSubscription runs after 1s
                    delay(100L)
                } else {
                    // Simulate slow post-boot network exceeding DEVICE_BIND_CONNECT_TIMEOUT_MS
                    delay(10_000L)
                }
                return baseApi.bindDevice(accessToken, membershipId, device)
            }

            override suspend fun fetchSubscription(
                accessToken: String,
                membershipId: String,
                etag: String?,
            ): ServiceResult<SubscriptionFetchResult> {
                delay(1_000L)
                return baseApi.fetchSubscription(accessToken, membershipId, etag)
            }
        }

        val tokenStore = InMemoryTokenStore()
        val hwidProvider = Sha256HwidProvider(
            tokenStore = tokenStore,
            appVersion = "0.1.16",
            uuidGenerator = { "cold-start-uuid" },
            modelProvider = { "Pixel 9" },
            osVersionProvider = { "15" },
            abiProvider = { "arm64-v8a" },
        )
        val authManager = AuthSessionManager(
            api = slowApi,
            tokenStore = tokenStore,
            hwidProvider = hwidProvider,
            clockEpochMs = { 1_700_000_000_000L },
        )
        val profileManager = ProfileManager(
            api = slowApi,
            authSessionManager = authManager,
            cacheStore = InMemoryProfileCacheStore(),
        )
        val vpnController = StubVpnController(
            configBuilder = SingBoxConfigBuilder(),
            libboxBridge = StubLibboxBridge(),
        )
        val noOpLatencyProber = object : NodeLatencyProber {
            override suspend fun probe(node: ProxyNode, timeoutMs: Int): Int = NodeLatencyProber.TIMEOUT_RESULT
            override suspend fun probeAll(
                nodes: List<ProxyNode>,
                maxConcurrency: Int,
                timeoutMs: Int,
                onNodeResult: (nodeId: String, latencyMs: Int) -> Unit,
            ): Map<String, Int> = emptyMap()
        }

        // Pre-seed tokens so ViewModel.init runs restoreSession -> launchProfileSync (cold start with empty profile cache)
        assertTrue(authManager.signInWithPassword("alice@aurelixes.link", "secret123") is ServiceResult.Success)
        val viewModel = AurelixViewModel(
            authSessionManager = authManager,
            profileManager = profileManager,
            customRuleManager = CustomRuleManager(store = InMemoryCustomRuleStore()),
            vpnController = vpnController,
            latencyProber = noOpLatencyProber,
            tokenStore = tokenStore,
            appUpdater = AppUpdater(),
            isKernelBundled = false,
        )

        // Advance past restoreSession() but before fetchSubscription() finishes (profile is still null)
        advanceTimeBy(50L)
        runCurrent()
        assertNull(profileManager.profile.value)

        // User taps Connect immediately during cold start
        viewModel.connectVpnAfterPermissionGranted()
        runCurrent()
        assertTrue(viewModel.isVpnActiveOrStarting())

        // Once profile sync completes at ~1.1s, VPN connects cleanly without SubscriptionEmpty or 10s bind stall
        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue(vpnController.connectionState.value is VpnConnectionState.Connected)
    }

    @Test
    fun connectStillBlocksOnHardDeviceLimitExceeded() = runTest(testDispatcher) {
        val baseApi = FakeDevAurelixApi(clockEpochMs = { 1_700_000_000_000L })
        val blockedApi = object : AurelixApi by baseApi {
            override suspend fun bindDevice(
                accessToken: String,
                membershipId: String,
                device: DeviceMetadata,
            ): ServiceResult<ClientDeviceInfo> = ServiceResult.Failure(AurelixServiceError.DeviceLimitExceeded)
        }

        val tokenStore = InMemoryTokenStore()
        val hwidProvider = Sha256HwidProvider(
            tokenStore = tokenStore,
            appVersion = "0.1.16",
            uuidGenerator = { "hard-block-uuid" },
            modelProvider = { "Pixel 9" },
            osVersionProvider = { "15" },
            abiProvider = { "arm64-v8a" },
        )
        val authManager = AuthSessionManager(
            api = blockedApi,
            tokenStore = tokenStore,
            hwidProvider = hwidProvider,
            clockEpochMs = { 1_700_000_000_000L },
        )
        val profileManager = ProfileManager(
            api = blockedApi,
            authSessionManager = authManager,
            cacheStore = InMemoryProfileCacheStore(),
        )
        val vpnController = StubVpnController(
            configBuilder = SingBoxConfigBuilder(),
            libboxBridge = StubLibboxBridge(),
        )
        val noOpLatencyProber = object : NodeLatencyProber {
            override suspend fun probe(node: ProxyNode, timeoutMs: Int): Int = NodeLatencyProber.TIMEOUT_RESULT
            override suspend fun probeAll(
                nodes: List<ProxyNode>,
                maxConcurrency: Int,
                timeoutMs: Int,
                onNodeResult: (nodeId: String, latencyMs: Int) -> Unit,
            ): Map<String, Int> = emptyMap()
        }

        assertTrue(authManager.signInWithPassword("alice@aurelixes.link", "secret123") is ServiceResult.Success)
        assertTrue(profileManager.refreshProfile(FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID) is ServiceResult.Success)

        val viewModel = AurelixViewModel(
            authSessionManager = authManager,
            profileManager = profileManager,
            customRuleManager = CustomRuleManager(store = InMemoryCustomRuleStore()),
            vpnController = vpnController,
            latencyProber = noOpLatencyProber,
            tokenStore = tokenStore,
            appUpdater = AppUpdater(),
            isKernelBundled = false,
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()

        viewModel.connectVpnAfterPermissionGranted()
        runCurrent()

        assertEquals(VpnConnectionState.Stopped, vpnController.connectionState.value)
        assertEquals(AppNotice.DeviceLimitExceeded, viewModel.uiState.value.activeNotice)

        collectorJob.cancel()
    }
}
