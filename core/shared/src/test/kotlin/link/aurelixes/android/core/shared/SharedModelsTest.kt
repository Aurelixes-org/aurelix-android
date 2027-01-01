package link.aurelixes.android.core.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedModelsTest {

    @Test
    fun routingModeParsesWireValuesAndFallsBackToRule() {
        assertEquals(RoutingMode.RULE, RoutingMode.fromWireValue("rule"))
        assertEquals(RoutingMode.GLOBAL, RoutingMode.fromWireValue("GLOBAL"))
        assertEquals(RoutingMode.DIRECT, RoutingMode.fromWireValue("direct"))
        assertEquals(RoutingMode.RULE, RoutingMode.fromWireValue("unknown"))
        assertEquals(RoutingMode.RULE, RoutingMode.fromWireValue(null))
    }

    @Test
    fun vpnConnectionStateFlagsReflectLifecycle() {
        assertFalse(VpnConnectionState.Stopped.isActive)
        assertFalse(VpnConnectionState.Stopped.isTransitioning)

        assertFalse(VpnConnectionState.Starting.isActive)
        assertTrue(VpnConnectionState.Starting.isTransitioning)

        val connected = VpnConnectionState.Connected(
            activeNodeId = "node-jp-1",
            routingMode = RoutingMode.RULE,
            connectedAtEpochMs = 1_700_000_000_000L,
        )
        assertTrue(connected.isActive)
        assertFalse(connected.isTransitioning)

        assertTrue(VpnConnectionState.Reconnecting.isActive)
        assertTrue(VpnConnectionState.Reconnecting.isTransitioning)
    }

    @Test
    fun proxyRegionFlagResolvesKeywordsIsoTokensAndIgnoresControlGroups() {
        assertEquals("HK", ProxyRegionFlag.isoCode("中国香港 01"))
        assertEquals("TW", ProxyRegionFlag.isoCode("中国台湾 台北"))
        assertEquals("JP", ProxyRegionFlag.isoCode("Tokyo 01"))
        assertEquals("GB", ProxyRegionFlag.isoCode("Node-UK-02"))
        assertNull(ProxyRegionFlag.isoCode("AUTO"))
        assertNull(ProxyRegionFlag.isoCode("DIRECT"))

        val jpDisplay = ProxyRegionFlag.displayName("Tokyo 01")
        assertTrue(ProxyRegionFlag.containsFlagEmoji(jpDisplay))
        assertEquals(jpDisplay, ProxyRegionFlag.displayName(jpDisplay))
    }

    @Test
    fun subscriptionUserInfoParserParsesHeadersAndFormatsBytes() {
        val parsed = SubscriptionUserInfoParser.parse(
            "upload=1500000000; download=3500000000; total=100000000000; expire=1767225600",
        )
        assertNotNull(parsed)
        assertEquals(1_500_000_000L, parsed!!.uploadBytes)
        assertEquals(3_500_000_000L, parsed.downloadBytes)
        assertEquals(5_000_000_000L, parsed.usedBytes)
        assertEquals(100_000_000_000L, parsed.totalBytes)
        assertEquals(1_767_225_600L, parsed.expireEpochSeconds)
        assertEquals(0.05f, parsed.usageFraction, 0.0001f)

        assertNull(SubscriptionUserInfoParser.parse(null))
        assertNull(SubscriptionUserInfoParser.parse("invalid-header"))
        assertEquals("5.00 GB", ByteFormatter.formatDecimalBytes(5_000_000_000L))
    }

    @Test
    fun generatedEndpointsMatchConfiguredHttpsUrlsAndDirectSuffixes() {
        assertTrue(AurelixEndpoints.API_BASE_URL.startsWith("https://"))
        assertTrue(AurelixEndpoints.PORTAL_BASE_URL.startsWith("https://"))
        assertTrue(AurelixEndpoints.REGISTER_URL.startsWith("https://"))
        assertTrue(AurelixEndpoints.PRICING_URL.startsWith("https://"))
        assertTrue(AurelixEndpoints.UPDATE_MANIFEST_URL.startsWith("https://"))
        assertTrue(AurelixEndpoints.DIRECT_DOMAIN_SUFFIXES.isNotEmpty())
        assertTrue(AurelixEndpoints.DIRECT_DOMAIN_SUFFIXES.all { it.isNotBlank() })
    }
}
