package link.aurelixes.android.core.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import link.aurelixes.android.core.shared.RoutingMode
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground Android [VpnService] running in the isolated `:bg` process.
 *
 * Owns the `libbox` kernel lifecycle, `ConnectivityManager.NetworkCallback` default-interface
 * handoff, `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` persistent notification, and guaranteed clean
 * teardown on stop/revoke/error.
 */
class AurelixVpnService : VpnService(), VpnTunHost {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val kernelMutex = Mutex()
    private val kernel: LibboxKernel = LibboxKernelFactory.create()
    private val diagnosticLogs: VpnDiagnosticLogStore by lazy {
        VpnDiagnosticLogStore(VpnDiagnosticLogStore.defaultFile(filesDir))
    }

    @Volatile
    private var isKernelSetupDone: Boolean = false

    @Volatile
    private var activeRequestId: Long = 0L

    @Volatile
    private var currentState: String = VpnIpcContract.STATE_STOPPED

    @Volatile
    private var currentRoutingMode: RoutingMode = RoutingMode.RULE

    @Volatile
    private var currentNodeId: String? = null

    @Volatile
    private var currentBypassPackages: Set<String> = emptySet()

    @Volatile
    private var connectedAtEpochMs: Long = 0L

    @Volatile
    private var notificationTitle: String = "Aurelix"

    @Volatile
    private var notificationConnectedText: String = "Connected"

    @Volatile
    private var notificationDisconnectText: String = "Disconnect"

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val operationGeneration = AtomicLong(0L)

    @Volatile
    private var startJob: Job? = null

    @Volatile
    private var currentPhysicalNetwork: Network? = null

    @Volatile
    private var latestObservedNetwork: DefaultNetworkSnapshot? = null

    @Volatile
    private var lastNotifiedNetwork: DefaultNetworkSnapshot? = null

    private val monitorMessenger: Messenger by lazy {
        Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    if (msg.what == VpnIpcContract.MSG_QUERY_STATE) {
                        broadcastState(isQueryReply = true)
                    }
                }
            },
        )
    }

    override val hostPackageName: String
        get() = packageName

    override val bypassPackages: Set<String>
        get() = currentBypassPackages

    override val isVerboseLoggingEnabled: Boolean
        get() = diagnosticLogs.isVerboseLoggingEnabled

    override fun hasVpnPermission(): Boolean = prepare(this) == null

    override fun createVpnBuilder(): Builder = Builder()

    override fun protectSocket(fd: Int): Boolean = protect(fd)

    override fun findUidByPackage(packageName: String): Int =
        runCatching { packageManager.getApplicationInfo(packageName, 0).uid }.getOrDefault(-1)

    override fun findPackageByUid(uid: Int): String =
        runCatching { packageManager.getPackagesForUid(uid)?.firstOrNull().orEmpty() }.getOrDefault("")

    override fun findPackagesByUid(uid: Int): List<String> =
        runCatching { packageManager.getPackagesForUid(uid)?.toList().orEmpty() }.getOrDefault(emptyList())

    override fun findConnectionOwnerUid(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Process.INVALID_UID
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Process.INVALID_UID
        return runCatching {
            cm.getConnectionOwnerUid(
                ipProtocol,
                InetSocketAddress(sourceAddress, sourcePort),
                InetSocketAddress(destinationAddress, destinationPort),
            )
        }.getOrDefault(Process.INVALID_UID)
    }

    override fun recordDiagnosticLog(tag: String, message: String) {
        diagnosticLogs.append(tag, message)
    }

    override fun recordDiagnosticLogs(tag: String, messages: List<String>) {
        diagnosticLogs.appendAll(tag, messages)
    }

    override fun activePhysicalNetwork(): Network? {
        currentPhysicalNetwork?.let { return it }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val candidates = buildList {
            cm.activeNetwork?.let { add(it) }
            @Suppress("DEPRECATION")
            cm.allNetworks.forEach { if (it !in this) add(it) }
        }
        return candidates.firstOrNull { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    override fun currentDefaultNetwork(): DefaultNetworkSnapshot? {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val candidateNetworks = buildList {
            cm.activeNetwork?.let { add(it) }
            @Suppress("DEPRECATION")
            cm.allNetworks.forEach { if (it !in this) add(it) }
        }
        val sysIfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())

        for (network in candidateNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val lp = cm.getLinkProperties(network) ?: continue
            val ifaceName = lp.interfaceName?.takeIf { it.isNotBlank() } ?: continue
            val index = sysIfaces.firstOrNull { it.name == ifaceName }?.index
                ?: runCatching { NetworkInterface.getByName(ifaceName)?.index }.getOrNull()
                ?: continue
            return DefaultNetworkSnapshot(
                interfaceName = ifaceName,
                interfaceIndex = index,
                isExpensive = false,
                isConstrained = false,
            )
        }
        return latestObservedNetwork
    }

    override fun listNetworkInterfaces(): List<HostNetworkInterface> {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return emptyList()
        val result = mutableListOf<HostNetworkInterface>()
        val seenNames = mutableSetOf<String>()
        val sysIfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
        @Suppress("DEPRECATION")
        val networks = cm.allNetworks
        for (network in networks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val lp = cm.getLinkProperties(network) ?: continue
            val ifaceName = lp.interfaceName?.takeIf { it.isNotBlank() } ?: continue
            if (!seenNames.add(ifaceName)) continue

            val netIface = sysIfaces.firstOrNull { it.name == ifaceName }
                ?: runCatching { NetworkInterface.getByName(ifaceName) }.getOrNull()
                ?: continue
            val index = netIface.index
            val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && lp.mtu > 0) {
                lp.mtu
            } else {
                runCatching { netIface.mtu }.getOrDefault(1500)
            }
            val addresses = lp.linkAddresses.mapNotNull { la ->
                val hostAddr = la.address?.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                "$hostAddr/${la.prefixLength}"
            }
            val dnsServers = lp.dnsServers.mapNotNull { it.hostAddress?.substringBefore('%') }
            val gateways = lp.routes
                .filter { it.destination.prefixLength == 0 }
                .mapNotNull { it.gateway }
                .filterNot { it.isAnyLocalAddress }
                .mapNotNull { it.hostAddress?.substringBefore('%') }
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
                else -> 3
            }
            val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            var flags = 0
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            } else if (runCatching { netIface.isUp }.getOrDefault(false)) {
                flags = flags or OsConstants.IFF_UP
            }
            if (runCatching { netIface.isLoopback }.getOrDefault(false)) flags = flags or OsConstants.IFF_LOOPBACK
            if (runCatching { netIface.isPointToPoint }.getOrDefault(false)) flags = flags or OsConstants.IFF_POINTOPOINT
            if (runCatching { netIface.supportsMulticast() }.getOrDefault(false)) flags = flags or OsConstants.IFF_MULTICAST

            result.add(
                HostNetworkInterface(
                    index = index,
                    mtu = mtu,
                    name = ifaceName,
                    addresses = addresses,
                    flags = flags,
                    type = type,
                    dnsServers = dnsServers,
                    gateways = gateways,
                    metered = metered,
                ),
            )
        }
        return result
    }

    override fun onCreate() {
        super.onCreate()
        // Keep onCreate lightweight on the :bg main thread so startForeground() in onStartCommand()
        // never stalls behind cold JNI/Go library loading or disk I/O (5s FGS deadline).
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action == VpnIpcContract.ACTION_BIND_MONITOR) {
            return monitorMessenger.binder
        }
        return super.onBind(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            if (currentState == VpnIpcContract.STATE_STOPPED || currentState == VpnIpcContract.STATE_FAILED) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        intent.getStringExtra(VpnIpcContract.EXTRA_NOTIFICATION_TITLE)?.let { notificationTitle = it }
        intent.getStringExtra(VpnIpcContract.EXTRA_NOTIFICATION_CONNECTED_TEXT)?.let {
            notificationConnectedText = it
        }
        intent.getStringExtra(VpnIpcContract.EXTRA_NOTIFICATION_DISCONNECT_TEXT)?.let {
            notificationDisconnectText = it
        }

        val action = intent.action
        when (action) {
            VpnIpcContract.ACTION_START,
            VpnIpcContract.ACTION_RELOAD,
            -> {
                val mode = RoutingMode.fromWireValue(intent.getStringExtra(VpnIpcContract.EXTRA_ROUTING_MODE))
                val selectedNode = intent.getStringExtra(VpnIpcContract.EXTRA_SELECTED_NODE)
                // Enter foreground immediately before any disk I/O or JNI work to satisfy Android's 5s FGS limit.
                startForegroundWithNotification(selectedNode)

                val requestId = intent.getLongExtra(VpnIpcContract.EXTRA_REQUEST_ID, 0L)
                val configPath = intent.getStringExtra(VpnIpcContract.EXTRA_CONFIG_PATH)
                val inlineConfigJson = intent.getStringExtra(VpnIpcContract.EXTRA_CONFIG_JSON)
                currentBypassPackages = intent.getStringArrayListExtra(VpnIpcContract.EXTRA_BYPASS_PACKAGES)
                    ?.toSet()
                    .orEmpty()
                startOrReloadTunnel(
                    requestId = requestId,
                    configPath = configPath,
                    inlineConfigJson = inlineConfigJson,
                    mode = mode,
                    selectedNode = selectedNode,
                )
            }

            VpnIpcContract.ACTION_STOP -> {
                val requestId = intent.getLongExtra(VpnIpcContract.EXTRA_REQUEST_ID, 0L)
                stopTunnelAndService(requestId = requestId)
                return START_NOT_STICKY
            }

            VpnIpcContract.ACTION_SELECT_NODE -> {
                val groupTag = intent.getStringExtra(VpnIpcContract.EXTRA_GROUP_TAG)
                    ?: SingBoxConfigBuilder.DEFAULT_PROXY_TAG
                val nodeId = intent.getStringExtra(VpnIpcContract.EXTRA_SELECTED_NODE).orEmpty()
                if (nodeId.isNotBlank()) {
                    serviceScope.launch {
                        val res = kernel.selectOutbound(groupTag, nodeId)
                        diagnosticLogs.append("SVC", "selectOutbound($groupTag -> $nodeId) ok=${res.isSuccess}${res.exceptionOrNull()?.let { " err=${it.message}" } ?: ""}")
                        currentNodeId = nodeId
                        if (currentState == VpnIpcContract.STATE_CONNECTED) {
                            updateForegroundNotification(nodeId)
                            broadcastState()
                        }
                    }
                }
            }

            VpnIpcContract.ACTION_URL_TEST -> {
                val groupTag = intent.getStringExtra(VpnIpcContract.EXTRA_GROUP_TAG)
                    ?: SingBoxConfigBuilder.DEFAULT_PROXY_TAG
                serviceScope.launch {
                    diagnosticLogs.append("SVC", "urlTest($groupTag) started")
                    val result = kernel.urlTest(groupTag)
                        .onFailure { err ->
                            diagnosticLogs.append("WRN", "urlTest($groupTag) failed: ${err.message ?: err.javaClass.simpleName}")
                        }
                        .getOrDefault(emptyMap())
                    diagnosticLogs.append("SVC", "urlTest($groupTag) finished count=${result.size}")
                    broadcastLatencyResult(result)
                }
            }

            VpnIpcContract.ACTION_QUERY_STATE -> {
                broadcastState(isQueryReply = true)
                if (currentState == VpnIpcContract.STATE_STOPPED || currentState == VpnIpcContract.STATE_FAILED) {
                    stopSelf(startId)
                }
            }

            else -> {
                if (currentState == VpnIpcContract.STATE_STOPPED || currentState == VpnIpcContract.STATE_FAILED) {
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        diagnosticLogs.append("SVC", "onRevoke called by Android system")
        stopTunnelAndService()
        super.onRevoke()
    }

    override fun onDestroy() {
        diagnosticLogs.append("SVC", "onDestroy")
        teardownTunnel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startOrReloadTunnel(
        requestId: Long,
        configPath: String?,
        inlineConfigJson: String?,
        mode: RoutingMode,
        selectedNode: String?,
    ) {
        val generation = operationGeneration.incrementAndGet()
        if (requestId > 0L) {
            activeRequestId = requestId
        }
        val effectiveRequestId = if (requestId > 0L) requestId else activeRequestId

        currentRoutingMode = mode
        currentNodeId = selectedNode
        currentState = VpnIpcContract.STATE_STARTING
        broadcastState(requestId = effectiveRequestId)

        startJob = serviceScope.launch {
            kernelMutex.withLock {
                if (operationGeneration.get() != generation) {
                    return@withLock
                }

                ensureKernelSetupLocked()

                val configJson = VpnRuntimeStorage.readActiveConfig(configPath)
                    ?: inlineConfigJson.orEmpty()
                if (configJson.isBlank()) {
                    diagnosticLogs.append("ERR", "startOrReloadTunnel aborted: empty config")
                    teardownTunnel()
                    if (operationGeneration.get() == generation) {
                        connectedAtEpochMs = 0L
                        currentState = VpnIpcContract.STATE_FAILED
                        broadcastState(errorCode = "empty_config", requestId = effectiveRequestId)
                        stopSelf()
                    }
                    return@withLock
                }

                diagnosticLogs.append(
                    "VPN",
                    "start reqId=$effectiveRequestId mode=${mode.wireValue} node=${selectedNode ?: "AUTO"} bypass=${currentBypassPackages.size} bytes=${configJson.length}",
                )
                bindActivePhysicalUnderlyingNetwork()
                registerDefaultNetworkCallback()

                if (operationGeneration.get() != generation) {
                    teardownTunnel()
                    return@withLock
                }

                val startResult = startKernelWithCacheRecoveryLocked(
                    configJson = configJson,
                    generation = generation,
                )

                if (operationGeneration.get() != generation) {
                    teardownTunnel()
                    return@withLock
                }

                if (startResult.isSuccess) {
                    connectedAtEpochMs = System.currentTimeMillis()
                    currentState = VpnIpcContract.STATE_CONNECTED
                    diagnosticLogs.append("VPN", "connected reqId=$effectiveRequestId")
                    updateForegroundNotification(selectedNode)
                    broadcastState(requestId = effectiveRequestId)
                } else {
                    val err = startResult.exceptionOrNull()
                    Log.e("AurelixVpnService", "Failed to start sing-box kernel", err)
                    val reason = err?.message?.take(160) ?: "kernel_start_failed"
                    diagnosticLogs.append("ERR", reason)
                    teardownTunnel()
                    if (operationGeneration.get() == generation) {
                        connectedAtEpochMs = 0L
                        currentState = VpnIpcContract.STATE_FAILED
                        broadcastState(errorCode = reason, requestId = effectiveRequestId)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun ensureKernelSetupLocked() {
        if (isKernelSetupDone) return
        val versionCode = VpnRuntimeStorage.resolveCurrentVersionCode(this)
        val migrated = VpnRuntimeStorage.migrateIfAppVersionChanged(
            filesDir = filesDir,
            cacheDir = cacheDir,
            currentVersionCode = versionCode,
        )
        diagnosticLogs.append(
            "SVC",
            "kernel.setup kernelAvailable=${kernel.isNativeKernelAvailable} migrated=$migrated versionCode=$versionCode",
        )
        kernel.setup(
            baseDir = VpnRuntimeStorage.libboxDir(filesDir),
            workingDir = VpnRuntimeStorage.workingDir(filesDir),
            tempDir = VpnRuntimeStorage.tempDir(cacheDir),
        )
        isKernelSetupDone = true
    }

    private fun startKernelWithCacheRecoveryLocked(
        configJson: String,
        generation: Long,
    ): Result<Unit> {
        val firstAttempt = kernel.start(configJson = configJson, tunHost = this)
        if (firstAttempt.isSuccess) return firstAttempt

        val errMsg = firstAttempt.exceptionOrNull()?.message.orEmpty()
        val isNonCacheError = errMsg.contains("libbox_binary_missing", ignoreCase = true) ||
            errMsg.contains("missing vpn permission", ignoreCase = true) ||
            errMsg.contains("establish() returned null", ignoreCase = true)
        if (isNonCacheError || operationGeneration.get() != generation) {
            return firstAttempt
        }

        if (!VpnRuntimeStorage.cacheDbFile(filesDir).exists()) {
            return firstAttempt
        }

        diagnosticLogs.append(
            "WRN",
            "kernel.start failed ($errMsg); deleting stale/corrupt cache.db and retrying once",
        )
        runCatching { kernel.stop() }
        lastNotifiedNetwork = null
        VpnRuntimeStorage.deleteCacheDb(filesDir)
        return kernel.start(configJson = configJson, tunHost = this)
    }

    private fun stopTunnelAndService(
        errorCode: String? = null,
        requestId: Long = 0L,
    ) {
        val generation = operationGeneration.incrementAndGet()
        val effectiveRequestId = if (requestId > 0L) requestId else activeRequestId

        currentState = VpnIpcContract.STATE_STOPPING
        broadcastState(requestId = effectiveRequestId)

        serviceScope.launch {
            kernelMutex.withLock {
                diagnosticLogs.append("VPN", "stopping reqId=$effectiveRequestId")
                teardownTunnel()
                if (operationGeneration.get() == generation) {
                    connectedAtEpochMs = 0L
                    currentState = if (errorCode != null) {
                        VpnIpcContract.STATE_FAILED
                    } else {
                        VpnIpcContract.STATE_STOPPED
                    }
                    broadcastState(errorCode = errorCode, requestId = effectiveRequestId)
                    stopSelf()
                }
            }
        }
    }

    private fun teardownTunnel() {
        diagnosticLogs.append("SVC", "teardownTunnel start")
        unregisterDefaultNetworkCallback()
        lastNotifiedNetwork = null
        latestObservedNetwork = null
        currentPhysicalNetwork = null
        runCatching { kernel.stop() }
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        diagnosticLogs.append("SVC", "teardownTunnel done")
    }

    private fun registerDefaultNetworkCallback() {
        unregisterDefaultNetworkCallback()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                notifyInterfaceChanged(cm, network)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                notifyInterfaceChanged(cm, network, linkProperties)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                notifyInterfaceChanged(cm, network, capabilities = capabilities)
            }

            override fun onLost(network: Network) {
                if (currentPhysicalNetwork == network) {
                    currentPhysicalNetwork = null
                    latestObservedNetwork = null
                }
                val fallback = currentDefaultNetwork()
                if (fallback != null) {
                    latestObservedNetwork = fallback
                    if (fallback != lastNotifiedNetwork) {
                        val delivered = kernel.onDefaultNetworkChanged(
                            fallback.interfaceName,
                            fallback.interfaceIndex,
                            fallback.isExpensive,
                            fallback.isConstrained,
                        )
                        if (delivered) {
                            lastNotifiedNetwork = fallback
                        }
                    }
                } else {
                    lastNotifiedNetwork = null
                    kernel.onDefaultNetworkChanged("", -1, isExpensive = false, isConstrained = false)
                }
            }
        }
        networkCallback = callback
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                cm.registerBestMatchingNetworkCallback(
                    request,
                    callback,
                    Handler(Looper.getMainLooper()),
                )
            } else {
                cm.requestNetwork(request, callback)
            }
        }.onFailure {
            runCatching { cm.registerNetworkCallback(request, callback) }
        }
    }

    private fun notifyInterfaceChanged(
        cm: ConnectivityManager,
        network: Network,
        linkProperties: LinkProperties? = cm.getLinkProperties(network),
        capabilities: NetworkCapabilities? = cm.getNetworkCapabilities(network),
    ) {
        // Never feed our own VPN TUN interface back to sing-box as the default outbound interface.
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
        val interfaceName = linkProperties?.interfaceName?.takeIf { it.isNotBlank() } ?: return
        if (interfaceName.startsWith("tun")) return

        val sysIfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
        val interfaceIndex = sysIfaces.firstOrNull { it.name == interfaceName }?.index
            ?: runCatching { NetworkInterface.getByName(interfaceName)?.index }.getOrNull()
            ?: return
        if (interfaceIndex <= 0) return

        val snapshot = DefaultNetworkSnapshot(
            interfaceName = interfaceName,
            interfaceIndex = interfaceIndex,
            isExpensive = false,
            isConstrained = false,
        )
        currentPhysicalNetwork = network
        latestObservedNetwork = snapshot
        if (snapshot == lastNotifiedNetwork) {
            return
        }

        val delivered = kernel.onDefaultNetworkChanged(
            interfaceName = interfaceName,
            interfaceIndex = interfaceIndex,
            isExpensive = false,
            isConstrained = false,
        )
        if (delivered) {
            lastNotifiedNetwork = snapshot
            val dns = linkProperties?.dnsServers?.mapNotNull { it.hostAddress?.substringBefore('%') }.orEmpty()
            diagnosticLogs.append("NET", "default iface=$interfaceName idx=$interfaceIndex dns=$dns")
        }
    }

    private fun bindActivePhysicalUnderlyingNetwork() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val physical = activePhysicalNetwork()
        if (physical != null) {
            currentPhysicalNetwork = physical
            val lp = cm.getLinkProperties(physical)
            val iface = lp?.interfaceName.orEmpty()
            val dns = lp?.dnsServers?.mapNotNull { it.hostAddress?.substringBefore('%') }.orEmpty()
            diagnosticLogs.append("NET", "physical network iface=$iface dns=$dns")
        } else {
            diagnosticLogs.append("WRN", "no active physical network found before kernel.start")
        }
    }

    private fun unregisterDefaultNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            notificationTitle,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundWithNotification(activeNode: String?) {
        val notification = buildNotification(activeNode)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateForegroundNotification(activeNode: String?) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(activeNode))
    }

    private fun buildNotification(activeNode: String?): Notification {
        val stopIntent = Intent(this, AurelixVpnService::class.java).apply {
            action = VpnIpcContract.ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val contentText = if (!activeNode.isNullOrBlank()) {
            "$notificationConnectedText · $activeNode"
        } else {
            notificationConnectedText
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(notificationTitle)
            .setContentText(contentText)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                notificationDisconnectText,
                stopPendingIntent,
            )
            .build()
    }

    private fun broadcastState(
        errorCode: String? = null,
        requestId: Long = activeRequestId,
        isQueryReply: Boolean = false,
    ) {
        val intent = Intent(VpnIpcContract.ACTION_STATE_CHANGED).apply {
            setPackage(packageName)
            putExtra(VpnIpcContract.EXTRA_STATE, currentState)
            putExtra(VpnIpcContract.EXTRA_ROUTING_MODE, currentRoutingMode.wireValue)
            putExtra(VpnIpcContract.EXTRA_SELECTED_NODE, currentNodeId)
            putExtra(VpnIpcContract.EXTRA_CONNECTED_AT_MS, connectedAtEpochMs)
            putExtra(VpnIpcContract.EXTRA_REQUEST_ID, requestId)
            putExtra(VpnIpcContract.EXTRA_IS_QUERY_REPLY, isQueryReply)
            if (!errorCode.isNullOrBlank()) {
                putExtra(VpnIpcContract.EXTRA_ERROR_CODE, errorCode)
            }
        }
        sendBroadcast(intent)
    }

    private fun broadcastLatencyResult(latencies: Map<String, Int>) {
        val intent = Intent(VpnIpcContract.ACTION_LATENCY_RESULT).apply {
            setPackage(packageName)
            putExtra(VpnIpcContract.EXTRA_LATENCY_MAP_JSON, Json.encodeToString(latencies))
        }
        sendBroadcast(intent)
    }

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "aurelix_vpn_status"
        private const val NOTIFICATION_ID = 1001
    }
}
