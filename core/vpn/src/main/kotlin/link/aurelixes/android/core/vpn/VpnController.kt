package link.aurelixes.android.core.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.CustomRule
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.VpnConnectionState
import java.io.File

data class VpnNotificationCopy(
    val title: String,
    val connectedText: String,
    val disconnectText: String,
)

/**
 * UI-facing contract for controlling the VPN tunnel lifecycle, routing mode,
 * hot node switching, and latency (`urlTest`) measurements.
 */
interface VpnController {
    val connectionState: StateFlow<VpnConnectionState>
    val routingMode: StateFlow<RoutingMode>
    val nodeLatencies: StateFlow<Map<String, Int>>
    val isTestingLatency: StateFlow<Boolean>

    suspend fun connect(
        rawConfigJson: String,
        selectedNodeId: String?,
        bypassPackages: Set<String> = emptySet(),
        customRules: List<CustomRule> = emptyList(),
    )
    suspend fun disconnect()
    suspend fun setRoutingMode(mode: RoutingMode)
    suspend fun setBypassPackages(bypassPackages: Set<String>)
    suspend fun setCustomRules(customRules: List<CustomRule>)
    suspend fun selectNode(nodeId: String)
    suspend fun runUrlTest(groupTag: String = SingBoxConfigBuilder.DEFAULT_PROXY_TAG)
    fun readDiagnosticLogs(): List<String> = emptyList()
    fun clearDiagnosticLogs() = Unit
    fun appendDiagnosticLog(tag: String, message: String) = Unit
    fun isDiagnosticLoggingEnabled(): Boolean = false
    fun setDiagnosticLoggingEnabled(enabled: Boolean) = Unit
}

/**
 * Main-process [VpnController] coordinating with the `:bg` [AurelixVpnService] via explicit
 * package-scoped intents and non-exported broadcast state updates (no polling loops).
 */
class AndroidVpnController(
    context: Context,
    private val configBuilder: SingBoxConfigBuilder = SingBoxConfigBuilder(),
    private val enableDiagnosticLogs: Boolean = false,
    private val notificationCopyProvider: () -> VpnNotificationCopy,
) : VpnController {

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }
    private val diagnosticLogs = VpnDiagnosticLogStore(VpnDiagnosticLogStore.defaultFile(appContext.filesDir))
    private val mainHandler = Handler(Looper.getMainLooper())
    private val resetLatencyRunnable = Runnable { _isTestingLatency.value = false }
    private val startTimeoutRunnable = Runnable {
        if (_connectionState.value is VpnConnectionState.Starting) {
            diagnosticLogs.append("ERR", "VPN start timed out after ${START_TIMEOUT_MS / 1000}s")
            runCatching {
                val stopIntent = Intent(appContext, AurelixVpnService::class.java).apply {
                    action = VpnIpcContract.ACTION_STOP
                }
                appContext.startService(stopIntent)
            }
            _connectionState.value = VpnConnectionState.Failed(
                AppNotice.KernelStartFailed(detailCode = "start_timeout"),
            )
        }
    }

    private val _connectionState = MutableStateFlow<VpnConnectionState>(VpnConnectionState.Stopped)
    override val connectionState: StateFlow<VpnConnectionState> = _connectionState.asStateFlow()

    private val _routingMode = MutableStateFlow(RoutingMode.RULE)
    override val routingMode: StateFlow<RoutingMode> = _routingMode.asStateFlow()

    private val _nodeLatencies = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val nodeLatencies: StateFlow<Map<String, Int>> = _nodeLatencies.asStateFlow()

    private val _isTestingLatency = MutableStateFlow(false)
    override val isTestingLatency: StateFlow<Boolean> = _isTestingLatency.asStateFlow()

    @Volatile
    private var lastRawConfigJson: String? = null

    @Volatile
    private var currentSelectedNodeId: String? = null

    @Volatile
    private var currentBypassPackages: Set<String> = emptySet()

    @Volatile
    private var currentCustomRules: List<CustomRule> = emptyList()

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                VpnIpcContract.ACTION_STATE_CHANGED -> handleStateBroadcast(intent)
                VpnIpcContract.ACTION_LATENCY_RESULT -> handleLatencyBroadcast(intent)
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(VpnIpcContract.ACTION_STATE_CHANGED)
            addAction(VpnIpcContract.ACTION_LATENCY_RESULT)
        }
        ContextCompat.registerReceiver(
            appContext,
            stateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override suspend fun connect(
        rawConfigJson: String,
        selectedNodeId: String?,
        bypassPackages: Set<String>,
        customRules: List<CustomRule>,
    ) {
        lastRawConfigJson = rawConfigJson
        currentSelectedNodeId = selectedNodeId
        currentBypassPackages = bypassPackages
        currentCustomRules = customRules
        val mode = _routingMode.value

        _connectionState.value = VpnConnectionState.Starting
        mainHandler.removeCallbacks(startTimeoutRunnable)
        mainHandler.postDelayed(startTimeoutRunnable, START_TIMEOUT_MS)

        val buildOutcome = try {
            withContext(Dispatchers.IO) {
                val cacheFilePath = File(File(appContext.filesDir, "libbox"), "cache.db").absolutePath
                val localRuleSets = RuleSetAssetExtractor.ensureExtracted(appContext)
                diagnosticLogs.append(
                    "VPN",
                    "connect requested mode=${mode.wireValue} node=${selectedNodeId ?: "AUTO"} bypass=${bypassPackages.size} customRules=${customRules.count { it.isEnabled }} ruleSets=${localRuleSets.keys}",
                )
                val verboseLogs = enableDiagnosticLogs || diagnosticLogs.isVerboseLoggingEnabled
                val builtConfig = configBuilder.build(
                    rawConfigJson = rawConfigJson,
                    routingMode = mode,
                    selectedNodeId = selectedNodeId,
                    localOptions = SingBoxLocalOptions(
                        cacheFilePath = cacheFilePath,
                        localRuleSetPaths = localRuleSets,
                        enableInfoLogs = verboseLogs,
                    ),
                    customRules = customRules,
                )
                builtConfig.map { jsonStr ->
                    val summary = if (verboseLogs) summarizeBuiltConfig(jsonStr) else ""
                    jsonStr to summary
                }
            }
        } catch (e: CancellationException) {
            mainHandler.removeCallbacks(startTimeoutRunnable)
            if (_connectionState.value is VpnConnectionState.Starting) {
                _connectionState.value = VpnConnectionState.Stopped
            }
            throw e
        }

        if (_connectionState.value !is VpnConnectionState.Starting) {
            mainHandler.removeCallbacks(startTimeoutRunnable)
            return
        }

        val (effectiveJson, summary) = buildOutcome.getOrElse { err ->
            mainHandler.removeCallbacks(startTimeoutRunnable)
            diagnosticLogs.append("ERR", "config build failed: ${err.message ?: err.javaClass.simpleName}")
            _connectionState.value = VpnConnectionState.Failed(
                AppNotice.ConfigValidationFailed(reasonCode = "invalid_sing_box_json"),
            )
            return
        }
        diagnosticLogs.append("VPN", "config built (${effectiveJson.length} bytes): $summary")
        diagnosticLogs.append("VPN", "calling startForegroundService(ACTION_START)")

        val copy = notificationCopyProvider()
        val startIntent = Intent(appContext, AurelixVpnService::class.java).apply {
            action = VpnIpcContract.ACTION_START
            putExtra(VpnIpcContract.EXTRA_CONFIG_JSON, effectiveJson)
            putExtra(VpnIpcContract.EXTRA_ROUTING_MODE, mode.wireValue)
            putExtra(VpnIpcContract.EXTRA_SELECTED_NODE, selectedNodeId)
            putStringArrayListExtra(VpnIpcContract.EXTRA_BYPASS_PACKAGES, ArrayList(bypassPackages))
            putExtra(VpnIpcContract.EXTRA_NOTIFICATION_TITLE, copy.title)
            putExtra(VpnIpcContract.EXTRA_NOTIFICATION_CONNECTED_TEXT, copy.connectedText)
            putExtra(VpnIpcContract.EXTRA_NOTIFICATION_DISCONNECT_TEXT, copy.disconnectText)
        }
        ContextCompat.startForegroundService(appContext, startIntent)
    }

    override suspend fun disconnect() {
        diagnosticLogs.append("VPN", "disconnect requested")
        mainHandler.removeCallbacks(startTimeoutRunnable)
        _connectionState.value = VpnConnectionState.Stopping
        val stopIntent = Intent(appContext, AurelixVpnService::class.java).apply {
            action = VpnIpcContract.ACTION_STOP
        }
        appContext.startService(stopIntent)
    }

    override suspend fun setRoutingMode(mode: RoutingMode) {
        _routingMode.value = mode
        val rawConfig = lastRawConfigJson
        if (_connectionState.value.isActive && rawConfig != null) {
            connect(
                rawConfigJson = rawConfig,
                selectedNodeId = currentSelectedNodeId,
                bypassPackages = currentBypassPackages,
                customRules = currentCustomRules,
            )
        }
    }

    override suspend fun setBypassPackages(bypassPackages: Set<String>) {
        currentBypassPackages = bypassPackages
        val rawConfig = lastRawConfigJson
        if (_connectionState.value.isActive && rawConfig != null) {
            connect(
                rawConfigJson = rawConfig,
                selectedNodeId = currentSelectedNodeId,
                bypassPackages = bypassPackages,
                customRules = currentCustomRules,
            )
        }
    }

    override suspend fun setCustomRules(customRules: List<CustomRule>) {
        currentCustomRules = customRules
        val rawConfig = lastRawConfigJson
        if (_connectionState.value.isActive && rawConfig != null) {
            connect(
                rawConfigJson = rawConfig,
                selectedNodeId = currentSelectedNodeId,
                bypassPackages = currentBypassPackages,
                customRules = customRules,
            )
        }
    }

    override suspend fun selectNode(nodeId: String) {
        currentSelectedNodeId = nodeId
        diagnosticLogs.append("VPN", "selectNode($nodeId) active=${_connectionState.value.isActive}")
        if (_connectionState.value.isActive) {
            val selectIntent = Intent(appContext, AurelixVpnService::class.java).apply {
                action = VpnIpcContract.ACTION_SELECT_NODE
                putExtra(VpnIpcContract.EXTRA_GROUP_TAG, SingBoxConfigBuilder.DEFAULT_PROXY_TAG)
                putExtra(VpnIpcContract.EXTRA_SELECTED_NODE, nodeId)
            }
            appContext.startService(selectIntent)
        }
    }

    override suspend fun runUrlTest(groupTag: String) {
        diagnosticLogs.append("VPN", "runUrlTest($groupTag) active=${_connectionState.value.isActive}")
        if (!_connectionState.value.isActive) return
        _isTestingLatency.value = true
        mainHandler.removeCallbacks(resetLatencyRunnable)
        mainHandler.postDelayed(resetLatencyRunnable, URL_TEST_TIMEOUT_MS)
        val intent = Intent(appContext, AurelixVpnService::class.java).apply {
            action = VpnIpcContract.ACTION_URL_TEST
            putExtra(VpnIpcContract.EXTRA_GROUP_TAG, groupTag)
        }
        appContext.startService(intent)
    }

    override fun readDiagnosticLogs(): List<String> = diagnosticLogs.readLines()

    override fun clearDiagnosticLogs() {
        diagnosticLogs.clear()
    }

    override fun appendDiagnosticLog(tag: String, message: String) {
        diagnosticLogs.append(tag, message)
    }

    override fun isDiagnosticLoggingEnabled(): Boolean =
        enableDiagnosticLogs || diagnosticLogs.isVerboseLoggingEnabled

    override fun setDiagnosticLoggingEnabled(enabled: Boolean) {
        diagnosticLogs.setVerboseLoggingEnabled(enabled)
    }

    private fun handleStateBroadcast(intent: Intent) {
        val stateName = intent.getStringExtra(VpnIpcContract.EXTRA_STATE) ?: return
        val mode = RoutingMode.fromWireValue(intent.getStringExtra(VpnIpcContract.EXTRA_ROUTING_MODE))
        val selectedNode = intent.getStringExtra(VpnIpcContract.EXTRA_SELECTED_NODE)
        val connectedAt = intent.getLongExtra(VpnIpcContract.EXTRA_CONNECTED_AT_MS, 0L)
        val errorCode = intent.getStringExtra(VpnIpcContract.EXTRA_ERROR_CODE)
        diagnosticLogs.append(
            "IPC",
            "state=$stateName mode=${mode.wireValue} node=${selectedNode ?: "AUTO"}${if (!errorCode.isNullOrBlank()) " err=$errorCode" else ""}",
        )

        _routingMode.value = mode
        _connectionState.value = when (stateName) {
            VpnIpcContract.STATE_STARTING -> VpnConnectionState.Starting
            VpnIpcContract.STATE_CONNECTED -> VpnConnectionState.Connected(
                activeNodeId = selectedNode,
                routingMode = mode,
                connectedAtEpochMs = connectedAt,
            )
            VpnIpcContract.STATE_RECONNECTING -> VpnConnectionState.Reconnecting
            VpnIpcContract.STATE_STOPPING -> VpnConnectionState.Stopping
            VpnIpcContract.STATE_FAILED -> {
                val notice = when (errorCode) {
                    "libbox_binary_missing" -> AppNotice.KernelBinaryMissing
                    "empty_config" -> AppNotice.SubscriptionEmpty
                    else -> AppNotice.KernelStartFailed(detailCode = errorCode)
                }
                VpnConnectionState.Failed(notice)
            }
            else -> VpnConnectionState.Stopped
        }
        if (stateName != VpnIpcContract.STATE_STARTING) {
            mainHandler.removeCallbacks(startTimeoutRunnable)
        }
        if (stateName == VpnIpcContract.STATE_STOPPED || stateName == VpnIpcContract.STATE_FAILED) {
            mainHandler.removeCallbacks(resetLatencyRunnable)
            _isTestingLatency.value = false
        }
    }

    private fun handleLatencyBroadcast(intent: Intent) {
        mainHandler.removeCallbacks(resetLatencyRunnable)
        _isTestingLatency.value = false
        val rawMap = intent.getStringExtra(VpnIpcContract.EXTRA_LATENCY_MAP_JSON) ?: return
        val parsed = runCatching { json.decodeFromString<Map<String, Int>>(rawMap) }.getOrNull() ?: return
        diagnosticLogs.append("IPC", "latencyResult count=${parsed.size} sample=${parsed.entries.take(5).joinToString { "${it.key}=${it.value}ms" }}")
        _nodeLatencies.value = _nodeLatencies.value + parsed
    }

    private fun summarizeBuiltConfig(configJson: String): String = runCatching {
        val root = json.parseToJsonElement(configJson).jsonObject
        val dnsObj = root["dns"]?.jsonObject
        val dnsServers = dnsObj?.get("servers")?.jsonArray?.mapNotNull { elem ->
            val o = elem as? JsonObject ?: return@mapNotNull null
            val tag = o["tag"]?.jsonPrimitive?.content ?: "?"
            val type = o["type"]?.jsonPrimitive?.content ?: "?"
            val server = o["server"]?.jsonPrimitive?.content
            val detour = o["detour"]?.jsonPrimitive?.content
            buildString {
                append("$tag($type")
                if (!server.isNullOrBlank()) append(":$server")
                if (!detour.isNullOrBlank()) append("->$detour")
                append(")")
            }
        }.orEmpty()
        val dnsFinal = dnsObj?.get("final")?.jsonPrimitive?.content ?: "?"
        val routeObj = root["route"]?.jsonObject
        val resolver = routeObj?.get("default_domain_resolver")?.jsonPrimitive?.content ?: "?"
        val routeFinal = routeObj?.get("final")?.jsonPrimitive?.content ?: "?"
        val ruleCount = routeObj?.get("rules")?.jsonArray?.size ?: 0
        val outbounds = root["outbounds"]?.jsonArray
        val proxyDefault = outbounds?.firstOrNull {
            (it as? JsonObject)?.get("tag")?.jsonPrimitive?.content == SingBoxConfigBuilder.DEFAULT_PROXY_TAG
        }?.jsonObject?.get("default")?.jsonPrimitive?.content ?: "?"
        val logLevel = root["log"]?.jsonObject?.get("level")?.jsonPrimitive?.content ?: "unset"
        "dns=$dnsServers final=$dnsFinal resolver=$resolver routeFinal=$routeFinal rules=$ruleCount outbounds=${outbounds?.size ?: 0} proxyDefault=$proxyDefault log=$logLevel"
    }.getOrElse { "summary_error:${it.message}" }

    private companion object {
        const val START_TIMEOUT_MS = 15_000L
        const val URL_TEST_TIMEOUT_MS = 10_000L
    }
}

/**
 * Pure Kotlin offline [VpnController] used for JVM unit tests and previews.
 */
class StubVpnController(
    private val configBuilder: SingBoxConfigBuilder = SingBoxConfigBuilder(),
    private val libboxBridge: LibboxBridge = StubLibboxBridge(),
    private val clockEpochMs: () -> Long = System::currentTimeMillis,
) : VpnController {

    private val _connectionState = MutableStateFlow<VpnConnectionState>(VpnConnectionState.Stopped)
    override val connectionState: StateFlow<VpnConnectionState> = _connectionState.asStateFlow()

    private val _routingMode = MutableStateFlow(RoutingMode.RULE)
    override val routingMode: StateFlow<RoutingMode> = _routingMode.asStateFlow()

    private val _nodeLatencies = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val nodeLatencies: StateFlow<Map<String, Int>> = _nodeLatencies.asStateFlow()

    private val _isTestingLatency = MutableStateFlow(false)
    override val isTestingLatency: StateFlow<Boolean> = _isTestingLatency.asStateFlow()

    @Volatile
    private var lastRawConfigJson: String? = null

    @Volatile
    private var currentSelectedNodeId: String? = null

    @Volatile
    private var currentCustomRules: List<CustomRule> = emptyList()

    override suspend fun connect(
        rawConfigJson: String,
        selectedNodeId: String?,
        bypassPackages: Set<String>,
        customRules: List<CustomRule>,
    ) {
        _connectionState.value = VpnConnectionState.Starting
        lastRawConfigJson = rawConfigJson
        currentSelectedNodeId = selectedNodeId
        currentCustomRules = customRules

        val mode = _routingMode.value
        val builtConfig = configBuilder.build(
            rawConfigJson = rawConfigJson,
            routingMode = mode,
            selectedNodeId = selectedNodeId,
            customRules = customRules,
        )
        val effectiveJson = builtConfig.getOrElse {
            _connectionState.value = VpnConnectionState.Failed(
                AppNotice.ConfigValidationFailed(reasonCode = "invalid_sing_box_json"),
            )
            return
        }

        val startResult = libboxBridge.start(effectiveJson)
        if (startResult.isFailure) {
            _connectionState.value = VpnConnectionState.Failed(
                AppNotice.KernelStartFailed(detailCode = "bridge_start_failed"),
            )
            return
        }

        _connectionState.value = VpnConnectionState.Connected(
            activeNodeId = selectedNodeId,
            routingMode = mode,
            connectedAtEpochMs = clockEpochMs(),
        )
    }

    override suspend fun disconnect() {
        _connectionState.value = VpnConnectionState.Stopping
        libboxBridge.stop()
        _connectionState.value = VpnConnectionState.Stopped
    }

    override suspend fun setRoutingMode(mode: RoutingMode) {
        _routingMode.value = mode
        val state = _connectionState.value
        val rawConfig = lastRawConfigJson
        if (state is VpnConnectionState.Connected && rawConfig != null) {
            connect(
                rawConfigJson = rawConfig,
                selectedNodeId = currentSelectedNodeId,
                customRules = currentCustomRules,
            )
        }
    }

    override suspend fun setBypassPackages(bypassPackages: Set<String>) = Unit

    override suspend fun setCustomRules(customRules: List<CustomRule>) {
        currentCustomRules = customRules
        val state = _connectionState.value
        val rawConfig = lastRawConfigJson
        if (state is VpnConnectionState.Connected && rawConfig != null) {
            connect(
                rawConfigJson = rawConfig,
                selectedNodeId = currentSelectedNodeId,
                customRules = customRules,
            )
        }
    }

    override suspend fun selectNode(nodeId: String) {
        currentSelectedNodeId = nodeId
        val state = _connectionState.value
        if (state is VpnConnectionState.Connected) {
            libboxBridge.selectOutbound(
                groupTag = SingBoxConfigBuilder.DEFAULT_PROXY_TAG,
                outboundTag = nodeId,
            )
            _connectionState.value = state.copy(activeNodeId = nodeId)
        }
    }

    override suspend fun runUrlTest(groupTag: String) {
        _isTestingLatency.value = true
        _isTestingLatency.value = false
    }
}
