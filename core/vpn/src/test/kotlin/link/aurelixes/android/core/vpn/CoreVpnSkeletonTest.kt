package link.aurelixes.android.core.vpn

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.CustomRule
import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleMatchType
import link.aurelixes.android.core.shared.ProxyNode
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.VpnConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class CoreVpnSkeletonTest {

    private val sampleConfig = """
        {
          "dns": {
            "servers": [
              { "tag": "dns_remote", "address": "https://1.1.1.1/dns-query", "detour": "PROXY" },
              { "tag": "dns_direct", "address": "https://223.5.5.5/dns-query", "detour": "DIRECT" }
            ],
            "rules": [
              { "outbound": "any", "server": "dns_direct" },
              { "rule_set": ["geosite-cn"], "server": "dns_direct" }
            ],
            "final": "dns_remote",
            "strategy": "ipv4_only"
          },
          "inbounds": [],
          "outbounds": [
            { "type": "direct", "tag": "DIRECT" },
            { "type": "block", "tag": "BLOCK" },
            { "type": "selector", "tag": "PROXY", "outbounds": ["AUTO", "jp-1", "sg-1", "DIRECT"] }
          ],
          "route": {
            "final": "PROXY",
            "rules": [
              { "action": "sniff" },
              { "protocol": "dns", "action": "hijack-dns" },
              { "port": [25], "outbound": "BLOCK" },
              { "ip_is_private": true, "outbound": "DIRECT" },
              { "rule_set": ["geosite-cn", "geoip-cn"], "outbound": "DIRECT" }
            ],
            "rule_set": [
              {
                "tag": "geosite-cn",
                "type": "remote",
                "format": "binary",
                "url": "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-cn.srs",
                "download_detour": "PROXY"
              },
              {
                "tag": "geoip-cn",
                "type": "remote",
                "format": "binary",
                "url": "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-cn.srs",
                "download_detour": "PROXY"
              }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun configBuilderInjectsTunDnsCacheFileAndAppliesRoutingModes() {
        val builder = SingBoxConfigBuilder()
        val options = SingBoxLocalOptions(
            tunStack = "gvisor",
            tunMtu = 9000,
            cacheFilePath = "/data/user/0/link.aurelixes.android/files/libbox/cache.db",
            localRuleSetPaths = mapOf(
                "geosite-cn" to "/data/user/0/link.aurelixes.android/files/rulesets/geosite-cn.srs",
                "geoip-cn" to "/data/user/0/link.aurelixes.android/files/rulesets/geoip-cn.srs",
            ),
            enableInfoLogs = true,
        )

        // RULE mode preserves Control rules + injects TUN, DNS, cache_file, local rule_sets, and selector default
        val ruleJson = builder.build(
            rawConfigJson = sampleConfig,
            routingMode = RoutingMode.RULE,
            selectedNodeId = "sg-1",
            localOptions = options,
        ).getOrThrow()
        val ruleRoot = Json.parseToJsonElement(ruleJson).jsonObject

        val ruleSets = ruleRoot["route"]!!.jsonObject["rule_set"]!!.jsonArray
        assertEquals(2, ruleSets.size)
        val geoSite = ruleSets[0].jsonObject
        assertEquals("local", geoSite["type"]!!.jsonPrimitive.content)
        assertEquals(
            "/data/user/0/link.aurelixes.android/files/rulesets/geosite-cn.srs",
            geoSite["path"]!!.jsonPrimitive.content,
        )
        assertEquals(null, geoSite["url"])

        val tun = ruleRoot["inbounds"]!!.jsonArray.first().jsonObject
        assertEquals("tun", tun["type"]!!.jsonPrimitive.content)
        assertTrue(tun["auto_route"]!!.jsonPrimitive.boolean)
        assertTrue(tun["strict_route"]!!.jsonPrimitive.boolean)
        assertEquals("gvisor", tun["stack"]!!.jsonPrimitive.content)

        val dns = ruleRoot["dns"]!!.jsonObject
        assertEquals("dns_remote", dns["final"]!!.jsonPrimitive.content)
        val dnsServers = dns["servers"]!!.jsonArray
        assertEquals("https", dnsServers[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("1.1.1.1", dnsServers[0].jsonObject["server"]!!.jsonPrimitive.content)
        assertEquals("PROXY", dnsServers[0].jsonObject["detour"]!!.jsonPrimitive.content)
        assertEquals("local", dnsServers[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("dns_direct", dnsServers[1].jsonObject["tag"]!!.jsonPrimitive.content)
        assertEquals(null, dnsServers[1].jsonObject["server"])
        assertEquals(null, dnsServers[1].jsonObject["detour"])
        // Legacy `outbound: "any"` DNS rule must be stripped for sing-box 1.12+/1.14
        val dnsRules = dns["rules"]!!.jsonArray
        assertEquals(1, dnsRules.size)
        assertEquals(null, dnsRules[0].jsonObject["outbound"])

        val logObj = ruleRoot["log"]!!.jsonObject
        assertEquals("info", logObj["level"]!!.jsonPrimitive.content)
        assertTrue(logObj["timestamp"]!!.jsonPrimitive.boolean)

        val cacheFile = ruleRoot["experimental"]!!.jsonObject["cache_file"]!!.jsonObject
        assertTrue(cacheFile["enabled"]!!.jsonPrimitive.boolean)
        assertEquals(options.cacheFilePath, cacheFile["path"]!!.jsonPrimitive.content)

        val route = ruleRoot["route"]!!.jsonObject
        assertEquals("PROXY", route["final"]!!.jsonPrimitive.content)
        assertEquals("dns_direct", route["default_domain_resolver"]!!.jsonPrimitive.content)
        assertEquals(5, route["rules"]!!.jsonArray.size)
        // Legacy `outbound: "BLOCK"` rule must be rewritten to `action: "reject"`
        val port25Rule = route["rules"]!!.jsonArray[2].jsonObject
        assertEquals("reject", port25Rule["action"]!!.jsonPrimitive.content)
        assertEquals(null, port25Rule["outbound"])
        // Legacy `type: "block"` outbound must be removed
        val outbounds = ruleRoot["outbounds"]!!.jsonArray
        assertEquals(2, outbounds.size)
        val selector = outbounds[1].jsonObject
        assertEquals("sg-1", selector["default"]!!.jsonPrimitive.content)

        // GLOBAL mode keeps sniff + dns hijack + private IP + control-plane direct rules, final = PROXY
        val globalJson = builder.build(sampleConfig, RoutingMode.GLOBAL, localOptions = options).getOrThrow()
        val globalRoot = Json.parseToJsonElement(globalJson).jsonObject
        assertEquals("PROXY", globalRoot["route"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        assertEquals(4, globalRoot["route"]!!.jsonObject["rules"]!!.jsonArray.size)

        // DIRECT mode sets route.final = DIRECT and dns.final = dns_direct
        val directJson = builder.build(sampleConfig, RoutingMode.DIRECT, localOptions = options).getOrThrow()
        val directRoot = Json.parseToJsonElement(directJson).jsonObject
        assertEquals("DIRECT", directRoot["route"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        assertEquals("dns_direct", directRoot["dns"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        assertEquals(2, directRoot["route"]!!.jsonObject["rules"]!!.jsonArray.size)

        // Malformed & blank JSON return failure safely
        assertTrue(builder.build("{not-valid-json", RoutingMode.RULE).isFailure)
        assertTrue(builder.build("   ", RoutingMode.RULE).isFailure)
    }

    @Test
    fun stubVpnControllerTransitionsStateAndUpdatesNode() = runTest {
        val bridge = StubLibboxBridge(isBinaryAvailable = false)
        val controller = StubVpnController(
            libboxBridge = bridge,
            clockEpochMs = { 1_700_000_000_000L },
        )

        controller.connect(rawConfigJson = sampleConfig, selectedNodeId = "jp-1")
        val connected = controller.connectionState.value as VpnConnectionState.Connected
        assertEquals("jp-1", connected.activeNodeId)
        assertEquals(RoutingMode.RULE, connected.routingMode)

        controller.selectNode("sg-1")
        assertEquals("sg-1", (controller.connectionState.value as VpnConnectionState.Connected).activeNodeId)
        assertEquals("PROXY" to "sg-1", bridge.lastSelectedOutbound)

        controller.setRoutingMode(RoutingMode.DIRECT)
        assertEquals(RoutingMode.DIRECT, (controller.connectionState.value as VpnConnectionState.Connected).routingMode)

        controller.disconnect()
        assertEquals(VpnConnectionState.Stopped, controller.connectionState.value)

        controller.connect(rawConfigJson = "invalid", selectedNodeId = null)
        assertTrue(controller.connectionState.value is VpnConnectionState.Failed)
        val failed = controller.connectionState.value as VpnConnectionState.Failed
        assertTrue(failed.notice is AppNotice.ConfigValidationFailed)
    }

    @Test
    fun directNodeLatencyProberMeasuresLoopbackTcpAndQuicUdpAndDetectsFakeIp() = runTest {
        val packet = AndroidDirectNodeLatencyProber.makeQuicVersionNegotiationProbePacket()
        assertEquals(1200, packet.size)
        assertEquals(0xC0.toByte(), packet[0])
        assertEquals(0x0A.toByte(), packet[1])
        assertEquals(0x0A.toByte(), packet[2])
        assertEquals(0x0A.toByte(), packet[3])
        assertEquals(0x0A.toByte(), packet[4])
        assertEquals(8.toByte(), packet[5])
        assertEquals(8.toByte(), packet[14])

        assertTrue(AndroidDirectNodeLatencyProber.isFakeIpAddress(InetAddress.getByName("198.18.0.1")))
        assertTrue(AndroidDirectNodeLatencyProber.isFakeIpAddress(InetAddress.getByName("198.19.255.254")))
        assertFalse(AndroidDirectNodeLatencyProber.isFakeIpAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(AndroidDirectNodeLatencyProber.isQuicProtocol("hysteria2"))
        assertTrue(AndroidDirectNodeLatencyProber.isQuicProtocol("TUIC"))
        assertFalse(AndroidDirectNodeLatencyProber.isQuicProtocol("vless"))

        val prober = AndroidDirectNodeLatencyProber(context = null)
        val tcpServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val udpServer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        udpServer.soTimeout = 3_000

        val tcpAcceptThread = thread(isDaemon = true) {
            runCatching { tcpServer.accept().use { } }
        }
        val udpEchoThread = thread(isDaemon = true) {
            runCatching {
                val buf = ByteArray(2048)
                val incoming = DatagramPacket(buf, buf.size)
                udpServer.receive(incoming)
                val reply = byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x00, 0x00)
                udpServer.send(DatagramPacket(reply, reply.size, incoming.address, incoming.port))
            }
        }

        try {
            val nodes = listOf(
                ProxyNode(
                    id = "tcp-node",
                    name = "TCP Node",
                    regionCode = "JP",
                    protocol = "vless",
                    server = "127.0.0.1",
                    serverPort = tcpServer.localPort,
                ),
                ProxyNode(
                    id = "quic-node",
                    name = "QUIC Node",
                    regionCode = "SG",
                    protocol = "hysteria2",
                    server = "127.0.0.1",
                    serverPort = udpServer.localPort,
                ),
                ProxyNode(
                    id = "missing-endpoint",
                    name = "Missing",
                    regionCode = "US",
                    protocol = "vless",
                ),
            )

            val streamed = mutableMapOf<String, Int>()
            val results = prober.probeAll(nodes = nodes, timeoutMs = 1_500) { id, rtt ->
                synchronized(streamed) { streamed[id] = rtt }
            }

            assertTrue((results["tcp-node"] ?: -1) > 0)
            assertTrue((results["quic-node"] ?: -1) > 0)
            assertEquals(NodeLatencyProber.TIMEOUT_RESULT, results["missing-endpoint"])
            assertEquals(results, streamed)
        } finally {
            runCatching { tcpServer.close() }
            runCatching { udpServer.close() }
            tcpAcceptThread.join(1_000)
            udpEchoThread.join(1_000)
        }
    }

    @Test
    fun diagnosticLogStoreSuppressesVerboseLogsByDefaultAndRecordsWhenEnabled() {
        val tempDir = java.nio.file.Files.createTempDirectory("aurelix-diag-test").toFile()
        try {
            val logFile = VpnDiagnosticLogStore.defaultFile(tempDir)
            val store = VpnDiagnosticLogStore(logFile)

            // Default off: verbose logs are suppressed, only ERR/CRASH are kept
            assertFalse(store.isVerboseLoggingEnabled)
            store.append("APP", "launch info")
            store.append("BOX", "noisy sing-box info")
            assertTrue(store.readLines().isEmpty())

            store.append("ERR", "fatal start error")
            assertEquals(1, store.readLines().size)
            assertTrue(store.readLines().first().contains("[ERR] fatal start error"))

            // Turning on persists via cross-process flag file and captures verbose logs
            store.setVerboseLoggingEnabled(true)
            assertTrue(store.isVerboseLoggingEnabled)
            val otherProcessStore = VpnDiagnosticLogStore(logFile)
            assertTrue(otherProcessStore.isVerboseLoggingEnabled)

            otherProcessStore.append("VPN", "connected")
            assertEquals(2, store.readLines().size)
            assertTrue(store.readLines().last().contains("[VPN] connected"))

            // Turning off stops verbose logs again
            store.setVerboseLoggingEnabled(false)
            assertFalse(otherProcessStore.isVerboseLoggingEnabled)
            store.clear()
            otherProcessStore.append("NET", "iface changed")
            assertTrue(store.readLines().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun configBuilderInjectsCustomRulesAfterLeadingControlRulesAndResolvesOutbounds() {
        val builder = SingBoxConfigBuilder()
        val configWithControlRules = """
            {
              "outbounds": [
                { "type": "direct", "tag": "MyDirect" },
                { "type": "selector", "tag": "MyProxy", "outbounds": ["jp-1", "MyDirect"] }
              ],
              "route": {
                "final": "MyProxy",
                "rules": [
                  { "action": "sniff" },
                  { "protocol": ["dns"], "action": "hijack-dns" },
                  { "clash_mode": "global", "outbound": "MyProxy" },
                  { "clash_mode": "direct", "outbound": "MyDirect" },
                  { "ip_is_private": true, "outbound": "MyDirect" },
                  { "rule_set": ["geosite-cn"], "outbound": "MyDirect" }
                ]
              }
            }
        """.trimIndent()

        val customRules = listOf(
            CustomRule(
                id = "r1",
                matchType = CustomRuleMatchType.DOMAIN_SUFFIX,
                value = "example.com",
                action = CustomRuleAction.DIRECT,
                isEnabled = true,
            ),
            CustomRule(
                id = "r2",
                matchType = CustomRuleMatchType.DOMAIN,
                value = "api.openai.com",
                action = CustomRuleAction.PROXY,
                isEnabled = true,
            ),
            CustomRule(
                id = "r3",
                matchType = CustomRuleMatchType.DOMAIN_KEYWORD,
                value = "tracker",
                action = CustomRuleAction.REJECT,
                isEnabled = true,
            ),
            CustomRule(
                id = "r4",
                matchType = CustomRuleMatchType.IP_CIDR6,
                value = "2001:db8::/32",
                action = CustomRuleAction.DIRECT,
                isEnabled = true,
            ),
            CustomRule(
                id = "r5",
                matchType = CustomRuleMatchType.IP_CIDR,
                value = "1.2.3.4/32",
                action = CustomRuleAction.REJECT,
                isEnabled = false,
            ),
        )

        val builtJson = builder.build(
            rawConfigJson = configWithControlRules,
            routingMode = RoutingMode.RULE,
            customRules = customRules,
        ).getOrThrow()

        val rules = Json.parseToJsonElement(builtJson).jsonObject["route"]!!.jsonObject["rules"]!!.jsonArray
        // 4 leading control rules + 4 enabled custom rules + 2 subscription rules = 10
        assertEquals(10, rules.size)
        // Leading control rules stay at indices 0..3
        assertEquals("sniff", rules[0].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("hijack-dns", rules[1].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("global", rules[2].jsonObject["clash_mode"]!!.jsonPrimitive.content)
        assertEquals("direct", rules[3].jsonObject["clash_mode"]!!.jsonPrimitive.content)

        // Custom rules injected at indices 4..7 with dynamically resolved outbound tags & reject action
        assertEquals("example.com", rules[4].jsonObject["domain_suffix"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("MyDirect", rules[4].jsonObject["outbound"]!!.jsonPrimitive.content)

        assertEquals("api.openai.com", rules[5].jsonObject["domain"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("MyProxy", rules[5].jsonObject["outbound"]!!.jsonPrimitive.content)

        assertEquals("tracker", rules[6].jsonObject["domain_keyword"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("reject", rules[6].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals(null, rules[6].jsonObject["outbound"])

        assertEquals("2001:db8::/32", rules[7].jsonObject["ip_cidr"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("MyDirect", rules[7].jsonObject["outbound"]!!.jsonPrimitive.content)

        // Subscription rules follow at indices 8..9
        assertTrue(rules[8].jsonObject["ip_is_private"]!!.jsonPrimitive.boolean)
        assertEquals("geosite-cn", rules[9].jsonObject["rule_set"]!!.jsonArray[0].jsonPrimitive.content)
    }

    @Test
    fun configBuilderCreatesRouteRulesWhenMissingAndInjectsCustomRules() {
        val builder = SingBoxConfigBuilder()
        val minimalConfig = """
            {
              "outbounds": [
                { "type": "direct", "tag": "DIRECT" },
                { "type": "selector", "tag": "PROXY", "outbounds": ["DIRECT"] }
              ]
            }
        """.trimIndent()

        val builtJson = builder.build(
            rawConfigJson = minimalConfig,
            routingMode = RoutingMode.RULE,
            customRules = listOf(
                CustomRule(
                    id = "r1",
                    matchType = CustomRuleMatchType.IP_CIDR,
                    value = "8.8.8.8/32",
                    action = CustomRuleAction.PROXY,
                ),
            ),
        ).getOrThrow()

        val rules = Json.parseToJsonElement(builtJson).jsonObject["route"]!!.jsonObject["rules"]!!.jsonArray
        assertEquals(3, rules.size)
        assertEquals("sniff", rules[0].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("hijack-dns", rules[1].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("8.8.8.8/32", rules[2].jsonObject["ip_cidr"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("PROXY", rules[2].jsonObject["outbound"]!!.jsonPrimitive.content)
    }

    @Test
    fun stubVpnControllerReloadsConfigWhenCustomRulesChange() = runTest {
        val bridge = StubLibboxBridge(isBinaryAvailable = false)
        val controller = StubVpnController(
            libboxBridge = bridge,
            clockEpochMs = { 1_700_000_000_000L },
        )

        controller.connect(rawConfigJson = sampleConfig, selectedNodeId = "jp-1")
        val initialJson = bridge.lastStartedConfigJson!!
        assertFalse(initialJson.contains("custom-test.example"))

        controller.setCustomRules(
            listOf(
                CustomRule(
                    id = "r1",
                    matchType = CustomRuleMatchType.DOMAIN_SUFFIX,
                    value = "custom-test.example",
                    action = CustomRuleAction.REJECT,
                ),
            ),
        )

        val reloadedJson = bridge.lastStartedConfigJson!!
        assertTrue(reloadedJson.contains("custom-test.example"))
        assertTrue(controller.connectionState.value is VpnConnectionState.Connected)
    }

    @Test
    fun runtimeStorageMigratesOnVersionChangeAndWritesActiveConfigAtomically() {
        val rootDir = java.nio.file.Files.createTempDirectory("aurelix-runtime-test").toFile()
        val filesDir = java.io.File(rootDir, "files").apply { mkdirs() }
        val cacheDir = java.io.File(rootDir, "cache").apply { mkdirs() }
        try {
            val libboxDir = VpnRuntimeStorage.libboxDir(filesDir).apply { mkdirs() }
            val cacheDb = VpnRuntimeStorage.cacheDbFile(filesDir).apply { writeText("stale-bbolt") }
            val cacheDbLock = java.io.File(libboxDir, "cache.db.lock").apply { writeText("lock") }
            val sock = VpnRuntimeStorage.commandSocketFile(filesDir).apply { writeText("sock") }
            val diagLog = VpnDiagnosticLogStore.defaultFile(filesDir).apply { writeText("keep-me") }
            val tmpDir = VpnRuntimeStorage.tempDir(cacheDir).apply { mkdirs() }
            val tmpJunk = java.io.File(tmpDir, "old.tmp").apply { writeText("junk") }

            // First migration cleans stale runtime files and writes version marker, keeping diagnostics log
            assertTrue(VpnRuntimeStorage.migrateIfAppVersionChanged(filesDir, cacheDir, 17L))
            assertFalse(cacheDb.exists())
            assertFalse(cacheDbLock.exists())
            assertFalse(sock.exists())
            assertFalse(tmpJunk.exists())
            assertTrue(diagLog.exists())
            assertEquals("17", VpnRuntimeStorage.versionMarkerFile(filesDir).readText().trim())

            // Re-running with the same version code is a no-op and preserves new cache.db
            cacheDb.writeText("fresh-bbolt")
            assertFalse(VpnRuntimeStorage.migrateIfAppVersionChanged(filesDir, cacheDir, 17L))
            assertTrue(cacheDb.exists())

            // Upgrading to version 18 triggers cleanup again
            assertTrue(VpnRuntimeStorage.migrateIfAppVersionChanged(filesDir, cacheDir, 18L))
            assertFalse(cacheDb.exists())
            assertEquals("18", VpnRuntimeStorage.versionMarkerFile(filesDir).readText().trim())

            // Atomic active config write/read
            val written = VpnRuntimeStorage.writeActiveConfig(filesDir, sampleConfig)
            assertEquals(sampleConfig, VpnRuntimeStorage.readActiveConfig(written.absolutePath))

            // Explicit cache.db recovery delete
            cacheDb.writeText("corrupt-bbolt")
            assertTrue(VpnRuntimeStorage.deleteCacheDb(filesDir))
            assertFalse(cacheDb.exists())
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun vpnTunRetryPolicyRetriesTransientNullsWithBackoff() {
        val observedDelays = mutableListOf<Long>()
        var attempts = 0
        val result = VpnTunRetryPolicy.retryUntilNonNull(
            retryDelaysMs = longArrayOf(100L, 200L, 400L),
            sleep = { observedDelays.add(it) },
        ) {
            attempts++
            if (attempts == 3) "tun-fd-42" else null
        }
        assertEquals("tun-fd-42", result)
        assertEquals(3, attempts)
        assertEquals(listOf(100L, 200L), observedDelays)

        val exhausted = VpnTunRetryPolicy.retryUntilNonNull<String>(
            retryDelaysMs = longArrayOf(10L, 20L),
            sleep = {},
        ) { null }
        assertEquals(null, exhausted)
    }

    @Test
    fun vpnStateBroadcastFilterRejectsStaleIdsAndTileQueryRepliesDuringStart() {
        // Stale older request ID must be ignored while waiting on request #2
        assertFalse(
            VpnStateBroadcastFilter.shouldAccept(
                pendingStartRequestId = 2L,
                incomingRequestId = 1L,
                incomingState = VpnIpcContract.STATE_STOPPED,
                isQueryReply = false,
            ),
        )
        // Quick Settings Tile ACTION_QUERY_STATE STOPPED reply must not clobber pending request #2
        assertFalse(
            VpnStateBroadcastFilter.shouldAccept(
                pendingStartRequestId = 2L,
                incomingRequestId = 0L,
                incomingState = VpnIpcContract.STATE_STOPPED,
                isQueryReply = true,
            ),
        )
        // Matching request #2 transitions are accepted
        assertTrue(
            VpnStateBroadcastFilter.shouldAccept(
                pendingStartRequestId = 2L,
                incomingRequestId = 2L,
                incomingState = VpnIpcContract.STATE_STARTING,
                isQueryReply = false,
            ),
        )
        assertTrue(
            VpnStateBroadcastFilter.shouldAccept(
                pendingStartRequestId = 2L,
                incomingRequestId = 2L,
                incomingState = VpnIpcContract.STATE_CONNECTED,
                isQueryReply = false,
            ),
        )
        // When idle (pendingStartRequestId == 0), query replies sync state cleanly
        assertTrue(
            VpnStateBroadcastFilter.shouldAccept(
                pendingStartRequestId = 0L,
                incomingRequestId = 5L,
                incomingState = VpnIpcContract.STATE_CONNECTED,
                isQueryReply = true,
            ),
        )
    }
}
