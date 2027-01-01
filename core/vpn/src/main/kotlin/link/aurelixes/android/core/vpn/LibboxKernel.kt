package link.aurelixes.android.core.vpn

import android.net.Network
import android.net.VpnService
import java.io.File

data class HostNetworkInterface(
    val index: Int,
    val mtu: Int,
    val name: String,
    val addresses: List<String>,
    val flags: Int,
    val type: Int,
    val dnsServers: List<String>,
    val gateways: List<String> = emptyList(),
    val metered: Boolean,
)

data class DefaultNetworkSnapshot(
    val interfaceName: String,
    val interfaceIndex: Int,
    val isExpensive: Boolean,
    val isConstrained: Boolean,
)

/**
 * Host callbacks exposed by [AurelixVpnService] to the `libbox` platform bridge.
 */
interface VpnTunHost {
    val hostPackageName: String
    val bypassPackages: Set<String>
    val isVerboseLoggingEnabled: Boolean
        get() = false
    fun hasVpnPermission(): Boolean
    fun createVpnBuilder(): VpnService.Builder
    fun protectSocket(fd: Int): Boolean
    fun findUidByPackage(packageName: String): Int
    fun findPackageByUid(uid: Int): String
    fun findPackagesByUid(uid: Int): List<String>
    fun findConnectionOwnerUid(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): Int
    fun currentDefaultNetwork(): DefaultNetworkSnapshot?
    fun activePhysicalNetwork(): Network?
    fun listNetworkInterfaces(): List<HostNetworkInterface>
    fun recordDiagnosticLog(tag: String, message: String)
    fun recordDiagnosticLogs(tag: String, messages: List<String>) {
        messages.forEach { recordDiagnosticLog(tag, it) }
    }
}

/**
 * Internal kernel abstraction implemented by `RealLibboxKernel` (when `libs/libbox.aar`
 * is present) and `FallbackLibboxKernel` (when building without native `.aar`).
 */
interface LibboxKernel {
    val isNativeKernelAvailable: Boolean

    fun setup(baseDir: File, workingDir: File, tempDir: File)
    fun start(configJson: String, tunHost: VpnTunHost): Result<Unit>
    fun stop()
    fun selectOutbound(groupTag: String, outboundTag: String): Result<Unit>
    fun urlTest(groupTag: String): Result<Map<String, Int>>
    fun onDefaultNetworkChanged(
        interfaceName: String,
        interfaceIndex: Int,
        isExpensive: Boolean,
        isConstrained: Boolean,
    ): Boolean
}
