package link.aurelixes.android.core.vpn

import android.net.DnsResolver
import android.net.IpPrefix
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.util.Log
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.Func
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object LibboxKernelFactory {
    fun create(): LibboxKernel = RealLibboxKernel()
}

/**
 * Real `sing-box` (`libbox.aar`, v1.14.x) kernel driver compiled when `core/vpn/libs/libbox.aar` exists.
 */
class RealLibboxKernel : LibboxKernel {

    override val isNativeKernelAvailable: Boolean = true

    @Volatile
    private var baseDirFile: File? = null

    private val kernelLock = Any()
    private val commandServerRef = AtomicReference<CommandServer?>(null)
    private val logClientRef = AtomicReference<CommandClient?>(null)
    private val activeTunFdRef = AtomicReference<ParcelFileDescriptor?>(null)

    @Volatile
    private var interfaceListener: InterfaceUpdateListener? = null

    override fun setup(baseDir: File, workingDir: File, tempDir: File) {
        synchronized(kernelLock) {
            baseDir.mkdirs()
            workingDir.mkdirs()
            tempDir.mkdirs()
            baseDirFile = baseDir
            val options = SetupOptions().apply {
                basePath = baseDir.absolutePath
                workingPath = workingDir.absolutePath
                tempPath = tempDir.absolutePath
                fixAndroidStack = true
                logMaxLines = 300
                debug = false
            }
            Libbox.setup(options)
        }
    }

    override fun start(configJson: String, tunHost: VpnTunHost): Result<Unit> = synchronized(kernelLock) {
        runCatching {
            stopLocked()

            // Remove stale command.sock if a previous :bg process was killed unexpectedly.
            baseDirFile?.let { dir ->
                runCatching { File(dir, VpnRuntimeStorage.COMMAND_SOCK_FILE_NAME).delete() }
            }

            val platformInterface = LibboxPlatformInterfaceImpl(
                tunHost = tunHost,
                onTunEstablished = { pfd ->
                    activeTunFdRef.getAndSet(pfd)?.let { old -> runCatching { old.close() } }
                },
                onListenerChanged = { listener -> interfaceListener = listener },
            )

            val serverHandler = object : CommandServerHandler {
                override fun serviceStop() = Unit
                override fun serviceReload() = Unit
                override fun getSystemProxyStatus(): SystemProxyStatus? = null
                override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit
                override fun triggerNativeCrash() = Unit
                override fun connectSSHAgent(): Int = -1
                override fun writeDebugMessage(message: String?) {
                    if (!tunHost.isVerboseLoggingEnabled) return
                    val text = message?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        Log.d("sing-box", text)
                        tunHost.recordDiagnosticLog("BOX", text)
                    }
                }
            }

            val server = Libbox.newCommandServer(serverHandler, platformInterface)
            server.start()
            commandServerRef.set(server)
            tunHost.recordDiagnosticLog("BOX", "CommandServer started, invoking startOrReloadService (config=${configJson.length} bytes)")

            server.startOrReloadService(configJson, OverrideOptions())
            tunHost.recordDiagnosticLog("BOX", "startOrReloadService succeeded")
            if (tunHost.isVerboseLoggingEnabled) {
                startLogSubscription(tunHost)
            }
        }.onFailure { err ->
            tunHost.recordDiagnosticLog("ERR", "kernel.start failed: ${err.javaClass.simpleName}: ${err.message}")
            stopLocked()
        }
    }

    override fun stop() {
        synchronized(kernelLock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        logClientRef.getAndSet(null)?.let { client ->
            runCatching { client.disconnect() }
        }
        commandServerRef.getAndSet(null)?.let { server ->
            runCatching { server.closeService() }
            runCatching { server.close() }
        }
        activeTunFdRef.getAndSet(null)?.let { pfd ->
            runCatching { pfd.close() }
        }
        interfaceListener = null
    }

    private fun startLogSubscription(tunHost: VpnTunHost) {
        runCatching {
            val options = CommandClientOptions().apply {
                addCommand(Libbox.CommandLog)
                statusInterval = 1_000_000_000L
            }
            val handler = object : CommandClientHandler {
                override fun connected() {
                    tunHost.recordDiagnosticLog("BOX", "CommandLog stream connected")
                }
                override fun disconnected(message: String?) {
                    if (!message.isNullOrBlank()) {
                        tunHost.recordDiagnosticLog("BOX", "CommandLog disconnected: $message")
                    }
                }
                override fun setDefaultLogLevel(level: Int) = Unit
                override fun clearLogs() = Unit
                override fun writeStatus(message: StatusMessage?) = Unit
                override fun writeGroups(message: OutboundGroupIterator?) = Unit
                override fun writeOutbounds(message: OutboundGroupItemIterator?) = Unit
                override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) = Unit
                override fun updateClashMode(newMode: String?) = Unit
                override fun writeConnectionEvents(events: ConnectionEvents?) = Unit

                override fun writeLogs(messageList: LogIterator?) {
                    if (messageList == null) return
                    val batch = ArrayList<String>()
                    while (messageList.hasNext()) {
                        val entry = messageList.next()
                        val msg = entry?.message?.trim().orEmpty()
                        if (msg.isNotEmpty()) {
                            Log.d("sing-box", msg)
                            batch.add(msg)
                        }
                    }
                    if (batch.isNotEmpty()) {
                        tunHost.recordDiagnosticLogs("BOX", batch)
                    }
                }
            }
            val client = Libbox.newCommandClient(handler, options)
            logClientRef.getAndSet(client)?.let { old -> runCatching { old.disconnect() } }
            client.connect()
        }.onFailure { err ->
            Log.w("RealLibboxKernel", "Failed to subscribe sing-box logs", err)
        }
    }

    override fun selectOutbound(groupTag: String, outboundTag: String): Result<Unit> = runCatching {
        Libbox.newStandaloneCommandClient().selectOutbound(groupTag, outboundTag)
    }

    override fun urlTest(groupTag: String): Result<Map<String, Int>> = runCatching {
        Libbox.newStandaloneCommandClient().urlTest(groupTag)

        // Read tested delays back from CommandServer via CommandClient(CommandGroup).
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<Map<String, Int>>(emptyMap())
        val options = CommandClientOptions().apply {
            addCommand(Libbox.CommandGroup)
            statusInterval = 1_000_000_000L
        }
        val handler = object : CommandClientHandler {
            override fun connected() = Unit
            override fun disconnected(message: String?) {
                latch.countDown()
            }

            override fun setDefaultLogLevel(level: Int) = Unit
            override fun clearLogs() = Unit
            override fun writeLogs(messageList: LogIterator?) = Unit
            override fun writeStatus(message: StatusMessage?) = Unit
            override fun writeOutbounds(message: OutboundGroupItemIterator?) = Unit
            override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) = Unit
            override fun updateClashMode(newMode: String?) = Unit
            override fun writeConnectionEvents(events: ConnectionEvents?) = Unit

            override fun writeGroups(message: OutboundGroupIterator?) {
                if (message == null) return
                val delays = LinkedHashMap<String, Int>()
                while (message.hasNext()) {
                    val group = message.next()
                    val items = group.items
                    while (items.hasNext()) {
                        val item = items.next()
                        val delay = item.urlTestDelay
                        if (delay > 0) {
                            delays[item.tag] = delay
                        } else if (item.urlTestTime > 0L) {
                            delays[item.tag] = -1
                        }
                    }
                }
                resultRef.set(delays)
                latch.countDown()
            }
        }
        val client = Libbox.newCommandClient(handler, options)
        try {
            client.connect()
            latch.await(8, TimeUnit.SECONDS)
        } finally {
            runCatching { client.disconnect() }
        }
        resultRef.get()
    }

    override fun onDefaultNetworkChanged(
        interfaceName: String,
        interfaceIndex: Int,
        isExpensive: Boolean,
        isConstrained: Boolean,
    ): Boolean {
        val listener = interfaceListener ?: return false
        return runCatching {
            listener.updateDefaultInterface(
                interfaceName,
                interfaceIndex,
                isExpensive,
                isConstrained,
            )
            true
        }.getOrDefault(false)
    }
}

private class LibboxPlatformInterfaceImpl(
    private val tunHost: VpnTunHost,
    private val onTunEstablished: (ParcelFileDescriptor) -> Unit,
    private val onListenerChanged: (InterfaceUpdateListener?) -> Unit,
) : PlatformInterface {

    private val localDns = AndroidLocalDNSTransport(tunHost)

    override fun localDNSTransport(): LocalDNSTransport = localDns

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        val ok = tunHost.protectSocket(fd)
        if (!ok) {
            tunHost.recordDiagnosticLog("WRN", "protectSocket(fd=$fd) returned false")
        }
    }

    override fun openTun(options: TunOptions): Int {
        val permissionReady = VpnTunRetryPolicy.retryUntilNonNull(
            onRetry = { attempt, delayMs ->
                tunHost.recordDiagnosticLog("WRN", "openTun: VPN permission not ready yet, retry #$attempt in ${delayMs}ms")
            },
        ) {
            if (tunHost.hasVpnPermission()) true else null
        }
        if (permissionReady != true) {
            error("android: missing vpn permission")
        }

        val addrsLog = mutableListOf<String>()
        var hasInet4 = false
        val inet4Prefixes = mutableListOf<Pair<String, Int>>()
        val inet4Addr = options.inet4Address
        while (inet4Addr.hasNext()) {
            val prefix = inet4Addr.next()
            inet4Prefixes.add(prefix.address() to prefix.prefix())
            addrsLog.add("${prefix.address()}/${prefix.prefix()}")
            hasInet4 = true
        }

        var hasInet6 = false
        val inet6Prefixes = mutableListOf<Pair<String, Int>>()
        val inet6Addr = options.inet6Address
        while (inet6Addr.hasNext()) {
            val prefix = inet6Addr.next()
            inet6Prefixes.add(prefix.address() to prefix.prefix())
            addrsLog.add("${prefix.address()}/${prefix.prefix()}")
            hasInet6 = true
        }

        val dnsServers = mutableListOf<String>()
        val inet4Routes = mutableListOf<Pair<String, Int>>()
        val inet6Routes = mutableListOf<Pair<String, Int>>()
        val inet4Excludes = mutableListOf<Pair<String, Int>>()
        val inet6Excludes = mutableListOf<Pair<String, Int>>()
        val inet4LegacyRanges = mutableListOf<Pair<String, Int>>()
        val inet6LegacyRanges = mutableListOf<Pair<String, Int>>()

        if (options.autoRoute) {
            val dnsIter = runCatching { options.dnsServerAddress }.getOrNull()
            if (dnsIter != null) {
                while (dnsIter.hasNext()) {
                    val dnsAddr = dnsIter.next()
                    if (dnsAddr.isNotBlank()) {
                        dnsServers.add(dnsAddr)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val inet4Route = options.inet4RouteAddress
                while (inet4Route.hasNext()) {
                    val prefix = inet4Route.next()
                    inet4Routes.add(prefix.address() to prefix.prefix())
                }
                val inet6Route = options.inet6RouteAddress
                while (inet6Route.hasNext()) {
                    val prefix = inet6Route.next()
                    inet6Routes.add(prefix.address() to prefix.prefix())
                }
                val inet4Exclude = options.inet4RouteExcludeAddress
                while (inet4Exclude.hasNext()) {
                    val prefix = inet4Exclude.next()
                    inet4Excludes.add(prefix.address() to prefix.prefix())
                }
                val inet6Exclude = options.inet6RouteExcludeAddress
                while (inet6Exclude.hasNext()) {
                    val prefix = inet6Exclude.next()
                    inet6Excludes.add(prefix.address() to prefix.prefix())
                }
            } else {
                val inet4Range = options.inet4RouteRange
                while (inet4Range.hasNext()) {
                    val prefix = inet4Range.next()
                    inet4LegacyRanges.add(prefix.address() to prefix.prefix())
                }
                val inet6Range = options.inet6RouteRange
                while (inet6Range.hasNext()) {
                    val prefix = inet6Range.next()
                    inet6LegacyRanges.add(prefix.address() to prefix.prefix())
                }
            }
        }

        val dnsLog = mutableListOf<String>()
        var routeCount = 0
        var excludeCount = 0

        fun buildAndEstablish(): ParcelFileDescriptor? {
            dnsLog.clear()
            routeCount = 0
            excludeCount = 0

            val builder = tunHost.createVpnBuilder()
                .setSession("Aurelix")
                .setMtu(options.mtu)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            inet4Prefixes.forEach { (addr, prefix) -> builder.addAddress(addr, prefix) }
            inet6Prefixes.forEach { (addr, prefix) -> builder.addAddress(addr, prefix) }

            if (options.autoRoute) {
                if (dnsServers.isNotEmpty()) {
                    dnsServers.forEach { dnsAddr ->
                        builder.addDnsServer(dnsAddr)
                        dnsLog.add(dnsAddr)
                    }
                } else {
                    builder.addDnsServer("172.19.0.2")
                    dnsLog.add("172.19.0.2(fallback)")
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (inet4Routes.isNotEmpty()) {
                        inet4Routes.forEach { (addr, prefix) ->
                            builder.addRoute(IpPrefix(InetAddress.getByName(addr), prefix))
                            routeCount++
                        }
                    } else if (hasInet4) {
                        builder.addRoute("0.0.0.0", 0)
                        routeCount++
                    }

                    if (inet6Routes.isNotEmpty()) {
                        inet6Routes.forEach { (addr, prefix) ->
                            builder.addRoute(IpPrefix(InetAddress.getByName(addr), prefix))
                            routeCount++
                        }
                    } else if (hasInet6) {
                        builder.addRoute("::", 0)
                        routeCount++
                    }

                    inet4Excludes.forEach { (addr, prefix) ->
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(addr), prefix))
                        excludeCount++
                    }
                    inet6Excludes.forEach { (addr, prefix) ->
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(addr), prefix))
                        excludeCount++
                    }
                } else {
                    if (inet4LegacyRanges.isNotEmpty()) {
                        inet4LegacyRanges.forEach { (addr, prefix) ->
                            builder.addRoute(addr, prefix)
                            routeCount++
                        }
                    } else if (hasInet4) {
                        builder.addRoute("0.0.0.0", 0)
                        routeCount++
                    }

                    inet6LegacyRanges.forEach { (addr, prefix) ->
                        builder.addRoute(addr, prefix)
                        routeCount++
                    }
                }
            }

            // Mandatory loop prevention + user-selected per-app bypass.
            runCatching { builder.addDisallowedApplication(tunHost.hostPackageName) }
            tunHost.bypassPackages.forEach { pkg ->
                if (pkg.isNotBlank() && pkg != tunHost.hostPackageName) {
                    runCatching { builder.addDisallowedApplication(pkg) }
                }
            }

            return builder.establish()
        }

        val pfd = VpnTunRetryPolicy.retryUntilNonNull(
            onRetry = { attempt, delayMs ->
                tunHost.recordDiagnosticLog("WRN", "openTun: Builder.establish() returned null, retry #$attempt in ${delayMs}ms")
            },
        ) {
            buildAndEstablish()
        } ?: error("VpnService.Builder.establish() returned null")

        onTunEstablished(pfd)
        tunHost.recordDiagnosticLog(
            "TUN",
            "openTun fd=${pfd.fd} mtu=${options.mtu} addr=$addrsLog dns=$dnsLog routes=$routeCount excludes=$excludeCount autoRoute=${options.autoRoute} strict=${options.strictRoute}",
        )
        return pfd.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String?,
        sourcePort: Int,
        destinationAddress: String?,
        destinationPort: Int,
    ): ConnectionOwner {
        val src = sourceAddress ?: error("android: missing source address")
        val dst = destinationAddress ?: error("android: missing destination address")
        val owner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uid = tunHost.findConnectionOwnerUid(
                ipProtocol = ipProtocol,
                sourceAddress = src,
                sourcePort = sourcePort,
                destinationAddress = dst,
                destinationPort = destinationPort,
            )
            if (uid < 0) error("android: connection owner not found")
            ConnectionOwner().also { it.userId = uid }
        } else {
            Libbox.findConnectionOwner(ipProtocol, src, sourcePort, dst, destinationPort)
                ?: error("android: connection owner not found")
        }
        val packages = tunHost.findPackagesByUid(owner.userId)
        owner.userName = packages.firstOrNull().orEmpty()
        owner.setAndroidPackageNames(SimpleStringIterator(packages))
        return owner
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        onListenerChanged(listener)
        val snapshot = tunHost.currentDefaultNetwork()
        if (snapshot != null) {
            tunHost.recordDiagnosticLog("NET", "initial default iface=${snapshot.interfaceName} idx=${snapshot.interfaceIndex}")
            listener.updateDefaultInterface(
                snapshot.interfaceName,
                snapshot.interfaceIndex,
                snapshot.isExpensive,
                snapshot.isConstrained,
            )
        } else {
            tunHost.recordDiagnosticLog("WRN", "initial default network is null")
        }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        onListenerChanged(null)
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val raw = tunHost.listNetworkInterfaces()
        tunHost.recordDiagnosticLog(
            "NET",
            "getInterfaces count=${raw.size} ifaces=${raw.joinToString { "${it.name}(idx=${it.index},flags=${it.flags},gw=${it.gateways},dns=${it.dnsServers})" }}",
        )
        val list = raw.map { hostIface ->
            NetworkInterface().apply {
                index = hostIface.index
                mtu = hostIface.mtu
                name = hostIface.name
                addresses = SimpleStringIterator(hostIface.addresses)
                flags = hostIface.flags
                type = hostIface.type
                dnsServer = SimpleStringIterator(hostIface.dnsServers)
                gateway = SimpleStringIterator(hostIface.gateways)
                metered = hostIface.metered
            }
        }
        val iter = list.iterator()
        return object : NetworkInterfaceIterator {
            override fun hasNext(): Boolean = iter.hasNext()
            override fun next(): NetworkInterface = iter.next()
        }
    }

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun readWIFIState(): WIFIState? = null

    override fun clearDNSCache() = Unit

    override fun sendNotification(notification: Notification) = Unit

    override fun cancelNotification(identifier: String?, typeID: Int) = Unit

    override fun startNeighborMonitor(listener: NeighborUpdateListener?) = Unit

    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) = Unit

    override fun registerMyInterface(name: String?) = Unit

    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() = Unit

    override fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environ: StringIterator?,
        term: String?,
        rows: Int,
        cols: Int,
    ): ShellSession? = null

    override fun lookupUser(username: String?): PlatformUser? = null

    override fun lookupSFTPServer(): String = ""

    override fun readSystemSSHHostKey(): String = ""

    override fun tailscaleHostname(): String = ""

    override fun usePlatformBridge(): Boolean = false

    override fun createBridge(options: BridgeOptions?): BridgeSession? = null
}

private class AndroidLocalDNSTransport(
    private val tunHost: VpnTunHost,
) : LocalDNSTransport {

    private val dnsExecutor = Executors.newCachedThreadPool()

    override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    override fun exchange(ctx: ExchangeContext, message: ByteArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            error("raw DNS exchange requires Android 10+")
        }
        val network = tunHost.activePhysicalNetwork()
        if (network == null) {
            tunHost.recordDiagnosticLog("DNS", "rawQuery failed: activePhysicalNetwork is null")
            error("missing default interface")
        }
        val signal = CancellationSignal()
        val latch = CountDownLatch(1)
        val errorRef = AtomicReference<Throwable?>(null)
        ctx.onCancel(
            Func {
                signal.cancel()
                latch.countDown()
            },
        )

        DnsResolver.getInstance().rawQuery(
            network,
            message,
            DnsResolver.FLAG_NO_RETRY,
            dnsExecutor,
            signal,
            object : DnsResolver.Callback<ByteArray> {
                override fun onAnswer(answer: ByteArray, rcode: Int) {
                    if (rcode == 0) {
                        ctx.rawSuccess(answer)
                    } else {
                        tunHost.recordDiagnosticLog("DNS", "rawQuery rcode=$rcode")
                        ctx.errorCode(rcode)
                    }
                    latch.countDown()
                }

                override fun onError(error: DnsResolver.DnsException) {
                    val cause = error.cause
                    tunHost.recordDiagnosticLog("DNS", "rawQuery error=${error.message ?: cause?.message ?: error.javaClass.simpleName}")
                    if (cause is ErrnoException) {
                        ctx.errnoCode(cause.errno)
                    } else {
                        errorRef.set(error)
                    }
                    latch.countDown()
                }
            },
        )

        if (!latch.await(10, TimeUnit.SECONDS)) {
            signal.cancel()
            tunHost.recordDiagnosticLog("DNS", "rawQuery timed out (10s)")
            error("local DNS query timed out")
        }
        errorRef.get()?.let { throw it }
    }

    override fun lookup(ctx: ExchangeContext, network: String, domain: String) {
        val cleanDomain = domain.trimEnd('.')
        val physicalNetwork = tunHost.activePhysicalNetwork()
        val addresses = try {
            if (physicalNetwork != null) {
                physicalNetwork.getAllByName(cleanDomain)
            } else {
                InetAddress.getAllByName(cleanDomain)
            }
        } catch (err: Exception) {
            tunHost.recordDiagnosticLog("DNS", "lookup($cleanDomain, $network) failed: ${err.message}")
            throw err
        }
        val filtered = when (network) {
            "ip4" -> addresses.filterIsInstance<Inet4Address>()
            "ip6" -> addresses.filterIsInstance<Inet6Address>()
            else -> addresses.toList()
        }
        val resolved = filtered.mapNotNull { it.hostAddress }
        tunHost.recordDiagnosticLog("DNS", "lookup($cleanDomain, $network) -> $resolved")
        ctx.success(resolved.joinToString("\n"))
    }
}

private class SimpleStringIterator(items: List<String>) : StringIterator {
    private val list = items
    private var cursor = 0

    override fun len(): Int = list.size
    override fun hasNext(): Boolean = cursor < list.size
    override fun next(): String = list[cursor++]
}
