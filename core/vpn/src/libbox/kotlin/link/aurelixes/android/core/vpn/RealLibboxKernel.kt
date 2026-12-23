package link.aurelixes.android.core.vpn

import android.os.ParcelFileDescriptor
import io.nekohasekai.libbox.BoxService
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.io.File

object LibboxKernelFactory {
    fun create(): LibboxKernel = RealLibboxKernel()
}

/**
 * Real `sing-box` (`libbox.aar`) kernel driver compiled when `core/vpn/libs/libbox.aar` exists.
 */
class RealLibboxKernel : LibboxKernel {

    override val isNativeKernelAvailable: Boolean = true

    @Volatile
    private var boxService: BoxService? = null

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var activeTunFd: ParcelFileDescriptor? = null

    @Volatile
    private var interfaceListener: InterfaceUpdateListener? = null

    override fun setup(baseDir: File, workingDir: File, tempDir: File) {
        baseDir.mkdirs()
        workingDir.mkdirs()
        tempDir.mkdirs()
        val options = SetupOptions().apply {
            basePath = baseDir.absolutePath
            workingPath = workingDir.absolutePath
            tempPath = tempDir.absolutePath
            fixAndroidStack = true
        }
        Libbox.setup(options)
    }

    @Synchronized
    override fun start(configJson: String, tunHost: VpnTunHost): Result<Unit> = runCatching {
        stop()

        val server = CommandServer(
            object : CommandServerHandler {
                override fun serviceReload() = Unit
                override fun postServiceClose() = Unit
                override fun getSystemProxyStatus() = null
                override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit
            },
            300,
        )
        server.start()
        commandServer = server

        val platformInterface = LibboxPlatformInterfaceImpl(
            tunHost = tunHost,
            onTunEstablished = { pfd -> activeTunFd = pfd },
            onListenerChanged = { listener -> interfaceListener = listener },
        )

        val service = Libbox.newService(configJson, platformInterface)
        service.start()
        server.setService(service)
        boxService = service
    }.onFailure {
        stop()
    }

    @Synchronized
    override fun stop() {
        runCatching { commandServer?.setService(null) }
        runCatching { boxService?.close() }
        boxService = null

        runCatching { commandServer?.close() }
        commandServer = null

        runCatching { activeTunFd?.close() }
        activeTunFd = null

        interfaceListener = null
    }

    override fun selectOutbound(groupTag: String, outboundTag: String): Result<Unit> = runCatching {
        Libbox.newStandaloneCommandClient().selectOutbound(groupTag, outboundTag)
    }

    override fun urlTest(groupTag: String): Result<Map<String, Int>> = runCatching {
        Libbox.newStandaloneCommandClient().urlTest(groupTag)
        emptyMap()
    }

    override fun onDefaultNetworkChanged(
        interfaceName: String,
        interfaceIndex: Int,
        isExpensive: Boolean,
        isConstrained: Boolean,
    ) {
        runCatching {
            interfaceListener?.updateDefaultInterface(
                interfaceName,
                interfaceIndex,
                isExpensive,
                isConstrained,
            )
        }
    }
}

private class LibboxPlatformInterfaceImpl(
    private val tunHost: VpnTunHost,
    private val onTunEstablished: (ParcelFileDescriptor) -> Unit,
    private val onListenerChanged: (InterfaceUpdateListener?) -> Unit,
) : PlatformInterface {

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        tunHost.protectSocket(fd)
    }

    override fun openTun(options: TunOptions): Int {
        val builder = tunHost.createVpnBuilder()
            .setSession("Aurelix")
            .setMtu(options.mtu)

        val inet4Addr = options.inet4Address
        while (inet4Addr.hasNext()) {
            val prefix = inet4Addr.next()
            builder.addAddress(prefix.address(), prefix.prefix())
        }

        val inet6Addr = options.inet6Address
        while (inet6Addr.hasNext()) {
            val prefix = inet6Addr.next()
            builder.addAddress(prefix.address(), prefix.prefix())
        }

        if (options.autoRoute) {
            val dnsAddr = runCatching { options.dnsServerAddress.value }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "172.19.0.2"
            builder.addDnsServer(dnsAddr)
            val inet4Route = options.inet4RouteAddress
            if (inet4Route.hasNext()) {
                while (inet4Route.hasNext()) {
                    val prefix = inet4Route.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
                }
            } else {
                builder.addRoute("0.0.0.0", 0)
            }
            val inet6Route = options.inet6RouteAddress
            if (inet6Route.hasNext()) {
                while (inet6Route.hasNext()) {
                    val prefix = inet6Route.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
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

        val pfd = builder.establish() ?: error("VpnService.Builder.establish() returned null")
        onTunEstablished(pfd)
        return pfd.fd
    }

    override fun writeLog(message: String) = Unit

    override fun useProcFS(): Boolean = false

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): Int = -1

    override fun packageNameByUid(uid: Int): String = tunHost.findPackageByUid(uid)

    override fun uidByPackageName(packageName: String): Int = tunHost.findUidByPackage(packageName)

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        onListenerChanged(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        onListenerChanged(null)
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val list = tunHost.listNetworkInterfaces().map { hostIface ->
            NetworkInterface().apply {
                index = hostIface.index
                mtu = hostIface.mtu
                name = hostIface.name
                addresses = SimpleStringIterator(hostIface.addresses)
                flags = hostIface.flags
                type = hostIface.type
                dnsServer = SimpleStringIterator(hostIface.dnsServers)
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

    override fun includeAllNetworks(): Boolean = false

    override fun readWIFIState(): WIFIState? = null

    override fun clearDNSCache() = Unit

    override fun sendNotification(notification: Notification) = Unit
}

private class SimpleStringIterator(items: List<String>) : StringIterator {
    private val list = items
    private var cursor = 0

    override fun len(): Int = list.size
    override fun hasNext(): Boolean = cursor < list.size
    override fun next(): String = list[cursor++]
}
