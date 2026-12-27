package link.aurelixes.android

import android.content.Context
import link.aurelixes.android.core.service.AppUpdater
import link.aurelixes.android.core.service.AurelixApi
import link.aurelixes.android.core.service.AuthSessionManager
import link.aurelixes.android.core.service.CustomRuleManager
import link.aurelixes.android.core.service.CustomRuleStore
import link.aurelixes.android.core.service.EncryptedTokenStore
import link.aurelixes.android.core.service.FakeDevAurelixApi
import link.aurelixes.android.core.service.FileCustomRuleStore
import link.aurelixes.android.core.service.FileProfileCacheStore
import link.aurelixes.android.core.service.HwidProvider
import link.aurelixes.android.core.service.InMemoryCustomRuleStore
import link.aurelixes.android.core.service.InMemoryProfileCacheStore
import link.aurelixes.android.core.service.InMemoryTokenStore
import link.aurelixes.android.core.service.LiveAurelixApi
import link.aurelixes.android.core.service.ProfileCacheStore
import link.aurelixes.android.core.service.ProfileManager
import link.aurelixes.android.core.service.Sha256HwidProvider
import link.aurelixes.android.core.service.TinkEncryptedTokenStore
import link.aurelixes.android.core.vpn.AndroidDirectNodeLatencyProber
import link.aurelixes.android.core.vpn.AndroidVpnController
import link.aurelixes.android.core.vpn.LibboxBridge
import link.aurelixes.android.core.vpn.NodeLatencyProber
import link.aurelixes.android.core.vpn.SingBoxConfigBuilder
import link.aurelixes.android.core.vpn.StubLibboxBridge
import link.aurelixes.android.core.vpn.StubVpnController
import link.aurelixes.android.core.vpn.VpnController
import link.aurelixes.android.core.vpn.VpnNotificationCopy

/**
 * Pure manual constructor-injection container for Aurelix for Android (no Hilt/Dagger).
 */
class AppContainer(
    val api: AurelixApi = FakeDevAurelixApi(),
    val tokenStore: EncryptedTokenStore = InMemoryTokenStore(),
    val profileCacheStore: ProfileCacheStore = InMemoryProfileCacheStore(),
    val customRuleStore: CustomRuleStore = InMemoryCustomRuleStore(),
    val hwidProvider: HwidProvider = Sha256HwidProvider(
        tokenStore = tokenStore,
        appVersion = BuildConfig.VERSION_NAME,
    ),
    val libboxBridge: LibboxBridge = StubLibboxBridge(),
    val configBuilder: SingBoxConfigBuilder = SingBoxConfigBuilder(),
    val appUpdater: AppUpdater = AppUpdater(),
    val vpnController: VpnController = StubVpnController(
        configBuilder = configBuilder,
        libboxBridge = libboxBridge,
    ),
    val latencyProber: NodeLatencyProber = AndroidDirectNodeLatencyProber(),
) {
    val authSessionManager: AuthSessionManager = AuthSessionManager(
        api = api,
        tokenStore = tokenStore,
        hwidProvider = hwidProvider,
    )

    val profileManager: ProfileManager = ProfileManager(
        api = api,
        authSessionManager = authSessionManager,
        cacheStore = profileCacheStore,
    )

    val customRuleManager: CustomRuleManager = CustomRuleManager(
        store = customRuleStore,
    )

    companion object {
        fun createLive(context: Context): AppContainer {
            val appContext = context.applicationContext
            val tokenStore = TinkEncryptedTokenStore(appContext)
            val cacheStore = FileProfileCacheStore(appContext.filesDir)
            val customRuleStore = FileCustomRuleStore(appContext.filesDir)
            val hwidProvider = Sha256HwidProvider(
                tokenStore = tokenStore,
                appVersion = BuildConfig.VERSION_NAME,
            )
            val liveApi = LiveAurelixApi(
                baseUrl = LiveAurelixApi.DEFAULT_API_BASE_URL,
                appVersion = BuildConfig.VERSION_NAME,
            )
            val configBuilder = SingBoxConfigBuilder()
            val vpnController = AndroidVpnController(
                context = appContext,
                configBuilder = configBuilder,
                enableDiagnosticLogs = BuildConfig.ENABLE_DIAGNOSTIC_LOGS,
                notificationCopyProvider = {
                    VpnNotificationCopy(
                        title = appContext.getString(R.string.app_name),
                        connectedText = appContext.getString(R.string.vpn_state_connected),
                        disconnectText = appContext.getString(R.string.vpn_action_disconnect),
                    )
                },
            )
            val latencyProber = AndroidDirectNodeLatencyProber(context = appContext)
            return AppContainer(
                api = liveApi,
                tokenStore = tokenStore,
                profileCacheStore = cacheStore,
                customRuleStore = customRuleStore,
                hwidProvider = hwidProvider,
                configBuilder = configBuilder,
                vpnController = vpnController,
                latencyProber = latencyProber,
            )
        }
    }
}
