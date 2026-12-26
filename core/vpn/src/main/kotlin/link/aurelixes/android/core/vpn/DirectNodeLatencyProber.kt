package link.aurelixes.android.core.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import link.aurelixes.android.core.shared.ProxyNode
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Direct local-to-node 1-RTT latency prober aligned with Aurelix macOS/Desktop:
 * - TCP protocols (VLESS / VMess / Trojan / Shadowsocks / AnyTLS / etc.): TCP connect RTT.
 * - QUIC/UDP protocols (Hysteria2 / TUIC): RFC 9000 QUIC Version Negotiation UDP probe,
 *   with graceful TCP fallback on the same endpoint.
 * - Binds directly to the active physical Android [Network] (bypassing active VPN TUN and Fake-IP).
 */
interface NodeLatencyProber {
    suspend fun probe(
        node: ProxyNode,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): Int

    suspend fun probeAll(
        nodes: List<ProxyNode>,
        maxConcurrency: Int = DEFAULT_MAX_CONCURRENCY,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        onNodeResult: (nodeId: String, latencyMs: Int) -> Unit = { _, _ -> },
    ): Map<String, Int>

    companion object {
        const val TIMEOUT_RESULT = -1
        const val DEFAULT_TIMEOUT_MS = 3_000
        const val DEFAULT_MAX_CONCURRENCY = 6
    }
}

class AndroidDirectNodeLatencyProber(
    context: Context? = null,
) : NodeLatencyProber {

    private val appContext = context?.applicationContext

    override suspend fun probe(
        node: ProxyNode,
        timeoutMs: Int,
    ): Int = withContext(Dispatchers.IO) {
        val host = node.server?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@withContext NodeLatencyProber.TIMEOUT_RESULT
        val port = node.serverPort?.takeIf { it in 1..65535 }
            ?: return@withContext NodeLatencyProber.TIMEOUT_RESULT

        probeEndpoint(
            host = host,
            port = port,
            protocol = node.protocol,
            timeoutMs = timeoutMs,
        )
    }

    override suspend fun probeAll(
        nodes: List<ProxyNode>,
        maxConcurrency: Int,
        timeoutMs: Int,
        onNodeResult: (nodeId: String, latencyMs: Int) -> Unit,
    ): Map<String, Int> = coroutineScope {
        if (nodes.isEmpty()) return@coroutineScope emptyMap()
        val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
        val results = ConcurrentHashMap<String, Int>(nodes.size)
        val physicalNetwork = activePhysicalNetwork()

        nodes.map { node ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val host = node.server?.trim()?.takeIf { it.isNotEmpty() }
                    val port = node.serverPort?.takeIf { it in 1..65535 }
                    val rtt = if (host != null && port != null) {
                        probeEndpoint(
                            host = host,
                            port = port,
                            protocol = node.protocol,
                            timeoutMs = timeoutMs,
                            physicalNetwork = physicalNetwork,
                        )
                    } else {
                        NodeLatencyProber.TIMEOUT_RESULT
                    }
                    results[node.id] = rtt
                    onNodeResult(node.id, rtt)
                }
            }
        }.awaitAll()

        results.toMap()
    }

    internal fun probeEndpoint(
        host: String,
        port: Int,
        protocol: String,
        timeoutMs: Int = NodeLatencyProber.DEFAULT_TIMEOUT_MS,
        physicalNetwork: Network? = activePhysicalNetwork(),
    ): Int {
        val effectiveTimeout = timeoutMs.coerceAtLeast(300)
        val targetAddress = resolveRealAddress(host = host, physicalNetwork = physicalNetwork)
            ?: return NodeLatencyProber.TIMEOUT_RESULT
        val bindNetwork = if (targetAddress.isLoopbackAddress) null else physicalNetwork

        if (isQuicProtocol(protocol)) {
            val quicRtt = probeQuicUdp(
                address = targetAddress,
                port = port,
                timeoutMs = effectiveTimeout,
                physicalNetwork = bindNetwork,
            )
            if (quicRtt > 0) {
                return quicRtt
            }
            // Graceful fallback if a QUIC server drops Version Negotiation datagrams.
            return probeTcp(
                address = targetAddress,
                port = port,
                timeoutMs = minOf(effectiveTimeout, 2_000),
                physicalNetwork = bindNetwork,
            )
        }

        return probeTcp(
            address = targetAddress,
            port = port,
            timeoutMs = effectiveTimeout,
            physicalNetwork = bindNetwork,
        )
    }

    private fun activePhysicalNetwork(): Network? {
        val cm = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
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

    private fun resolveRealAddress(
        host: String,
        physicalNetwork: Network?,
    ): InetAddress? {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return null

        val candidates = runCatching {
            if (physicalNetwork != null && !isLoopbackLiteral(trimmed)) {
                physicalNetwork.getAllByName(trimmed).toList()
            } else {
                InetAddress.getAllByName(trimmed).toList()
            }
        }.getOrElse {
            runCatching { InetAddress.getAllByName(trimmed).toList() }.getOrDefault(emptyList())
        }.filterNot(::isFakeIpAddress)

        return candidates.firstOrNull { it is Inet4Address } ?: candidates.firstOrNull()
    }

    private fun probeTcp(
        address: InetAddress,
        port: Int,
        timeoutMs: Int,
        physicalNetwork: Network?,
    ): Int {
        val socket = runCatching {
            physicalNetwork?.socketFactory?.createSocket() ?: Socket()
        }.getOrElse {
            Socket()
        }
        return try {
            val startNs = System.nanoTime()
            socket.connect(InetSocketAddress(address, port), timeoutMs)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt()
            elapsedMs.coerceAtLeast(1)
        } catch (_: Exception) {
            NodeLatencyProber.TIMEOUT_RESULT
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun probeQuicUdp(
        address: InetAddress,
        port: Int,
        timeoutMs: Int,
        physicalNetwork: Network?,
    ): Int {
        val socket = DatagramSocket()
        return try {
            if (physicalNetwork != null) {
                runCatching { physicalNetwork.bindSocket(socket) }
            }
            socket.soTimeout = timeoutMs
            socket.connect(address, port)
            val probeBytes = makeQuicVersionNegotiationProbePacket()
            val sendPacket = DatagramPacket(probeBytes, probeBytes.size)
            val recvBuf = ByteArray(2048)
            val recvPacket = DatagramPacket(recvBuf, recvBuf.size)

            val startNs = System.nanoTime()
            socket.send(sendPacket)
            socket.receive(recvPacket)
            if (recvPacket.length <= 0) {
                return NodeLatencyProber.TIMEOUT_RESULT
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt()
            elapsedMs.coerceAtLeast(1)
        } catch (_: Exception) {
            NodeLatencyProber.TIMEOUT_RESULT
        } finally {
            runCatching { socket.close() }
        }
    }

    companion object {
        private val QUIC_PROTOCOLS = setOf("hysteria2", "hy2", "tuic")

        fun isQuicProtocol(protocol: String): Boolean =
            protocol.trim().lowercase() in QUIC_PROTOCOLS

        fun isFakeIpAddress(address: InetAddress): Boolean {
            if (address !is Inet4Address) return false
            val bytes = address.address
            if (bytes.size != 4) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return b0 == 198 && (b1 == 18 || b1 == 19)
        }

        private fun isLoopbackLiteral(host: String): Boolean {
            val lower = host.lowercase()
            return lower == "127.0.0.1" || lower == "::1" || lower == "localhost"
        }

        /**
         * Builds a 1200-byte RFC 9000 QUIC Long Header packet with a reserved GREASE version
         * (`0x0A0A0A0A`) to elicit an immediate 1-RTT Version Negotiation response from any
         * QUIC/Hysteria2/TUIC listener.
         */
        fun makeQuicVersionNegotiationProbePacket(random: Random = Random.Default): ByteArray {
            val bytes = ByteArray(1200)
            bytes[0] = 0xC0.toByte()
            bytes[1] = 0x0A
            bytes[2] = 0x0A
            bytes[3] = 0x0A
            bytes[4] = 0x0A
            bytes[5] = 8
            for (i in 0 until 8) {
                bytes[6 + i] = random.nextInt(1, 255).toByte()
            }
            bytes[14] = 8
            for (i in 0 until 8) {
                bytes[15 + i] = random.nextInt(1, 255).toByte()
            }
            return bytes
        }
    }
}
