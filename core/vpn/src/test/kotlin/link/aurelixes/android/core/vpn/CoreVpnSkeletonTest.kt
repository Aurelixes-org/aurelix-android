package link.aurelixes.android.core.vpn

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.VpnConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals("debug", logObj["level"]!!.jsonPrimitive.content)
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
}
