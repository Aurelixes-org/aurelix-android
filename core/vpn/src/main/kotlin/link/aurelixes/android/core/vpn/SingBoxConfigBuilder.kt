package link.aurelixes.android.core.vpn

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.CustomRule
import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleMatchType
import link.aurelixes.android.core.shared.RoutingMode
import java.net.URI

data class SingBoxLocalOptions(
    val tunStack: String = "gvisor",
    val tunMtu: Int = 9000,
    val enableIpv6: Boolean = false,
    val cacheFilePath: String? = null,
    val localRuleSetPaths: Map<String, String> = emptyMap(),
    val enableInfoLogs: Boolean = false,
)

/**
 * Builds effective Android `sing-box` (v1.14+) JSON configurations from a Control-issued
 * subscription template by injecting local Android TUN `inbounds`, normalizing legacy 1.11
 * DNS/outbound/route syntax to 1.14 schema, injecting `experimental.cache_file`, and applying
 * Aurelix's three routing modes (`RULE` / `GLOBAL` / `DIRECT`).
 */
class SingBoxConfigBuilder(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    },
) {
    fun build(
        rawConfigJson: String,
        routingMode: RoutingMode,
        selectedNodeId: String? = null,
        proxyOutboundTag: String = DEFAULT_PROXY_TAG,
        directOutboundTag: String = DEFAULT_DIRECT_TAG,
        localOptions: SingBoxLocalOptions = SingBoxLocalOptions(),
        customRules: List<CustomRule> = emptyList(),
    ): Result<String> = runCatching {
        require(rawConfigJson.isNotBlank()) { "sing-box config JSON is blank" }
        val rootElement = json.parseToJsonElement(rawConfigJson)
        val rootObject = rootElement.jsonObject
        val rawOutbounds = rootObject["outbounds"]?.jsonArray
        val rawRoute = rootObject["route"]?.jsonObject

        val resolvedDirectTag = resolveDirectOutboundTag(rawOutbounds, directOutboundTag)
        val resolvedProxyTag = resolveProxyOutboundTag(
            rawOutbounds = rawOutbounds,
            rawRoute = rawRoute,
            directTag = resolvedDirectTag,
            fallbackProxyTag = proxyOutboundTag,
        )

        val updatedInbounds = buildTunInbounds(
            existingInbounds = rootObject["inbounds"]?.jsonArray,
            localOptions = localOptions,
        )

        val updatedDns = buildDnsObject(
            existingDns = rootObject["dns"]?.jsonObject,
            routingMode = routingMode,
            proxyOutboundTag = resolvedProxyTag,
            directOutboundTag = resolvedDirectTag,
        )

        val updatedRoute = buildRouteObject(
            existingRoute = rawRoute,
            routingMode = routingMode,
            proxyOutboundTag = resolvedProxyTag,
            directOutboundTag = resolvedDirectTag,
            localRuleSetPaths = localOptions.localRuleSetPaths,
            customRules = customRules,
        )

        val updatedOutbounds = normalizeOutbounds(
            existingOutbounds = rawOutbounds,
            proxyOutboundTag = resolvedProxyTag,
            selectedNodeId = selectedNodeId,
        )

        val updatedExperimental = buildExperimentalObject(
            existingExperimental = rootObject["experimental"]?.jsonObject,
            cacheFilePath = localOptions.cacheFilePath,
        )

        val updatedLog = if (localOptions.enableInfoLogs) {
            buildLogObject(existingLog = rootObject["log"]?.jsonObject)
        } else {
            null
        }

        val merged = buildJsonObject {
            rootObject.forEach { (key, value) ->
                when (key) {
                    "inbounds" -> put(key, updatedInbounds)
                    "dns" -> put(key, updatedDns)
                    "route" -> put(key, updatedRoute)
                    "outbounds" -> put(key, updatedOutbounds ?: value)
                    "experimental" -> put(key, updatedExperimental)
                    "log" -> put(key, updatedLog ?: value)
                    else -> put(key, value)
                }
            }
            if (!rootObject.containsKey("inbounds")) put("inbounds", updatedInbounds)
            if (!rootObject.containsKey("dns")) put("dns", updatedDns)
            if (!rootObject.containsKey("route")) put("route", updatedRoute)
            if (!rootObject.containsKey("experimental")) put("experimental", updatedExperimental)
            if (updatedLog != null && !rootObject.containsKey("log")) put("log", updatedLog)
        }

        json.encodeToString(JsonObject.serializer(), merged)
    }

    private fun buildTunInbounds(
        existingInbounds: JsonArray?,
        localOptions: SingBoxLocalOptions,
    ): JsonArray {
        val nonTunInbounds = existingInbounds
            ?.filterNot { elem ->
                (elem as? JsonObject)?.get("type")?.jsonPrimitive?.content == "tun"
            }
            .orEmpty()

        val tunInbound = buildJsonObject {
            put("type", JsonPrimitive("tun"))
            put("tag", JsonPrimitive(TUN_INBOUND_TAG))
            put(
                "address",
                buildJsonArray {
                    add(JsonPrimitive(TUN_IPV4_CIDR))
                    if (localOptions.enableIpv6) {
                        add(JsonPrimitive(TUN_IPV6_CIDR))
                    }
                },
            )
            put("mtu", JsonPrimitive(localOptions.tunMtu))
            put("auto_route", JsonPrimitive(true))
            put("strict_route", JsonPrimitive(true))
            put("stack", JsonPrimitive(localOptions.tunStack))
        }

        return JsonArray(listOf(tunInbound) + nonTunInbounds)
    }

    private fun buildDnsObject(
        existingDns: JsonObject?,
        routingMode: RoutingMode,
        proxyOutboundTag: String,
        directOutboundTag: String,
    ): JsonObject {
        if (existingDns != null) {
            return buildJsonObject {
                existingDns.forEach { (key, value) ->
                    when (key) {
                        "servers" -> {
                            val servers = (value as? JsonArray)?.map { elem ->
                                val obj = elem as? JsonObject ?: return@map elem
                                normalizeDnsServer(obj, directOutboundTag)
                            }?.toMutableList()
                            if (servers != null) {
                                val hasDirect = servers.any { elem ->
                                    (elem as? JsonObject)?.get("tag")?.jsonPrimitive?.content == DNS_DIRECT_TAG
                                }
                                if (!hasDirect) {
                                    servers.add(buildLocalDirectDnsServer())
                                }
                                put(key, JsonArray(servers))
                            } else {
                                put(key, value)
                            }
                        }
                        "rules" -> {
                            // `outbound` DNS rule item was removed in sing-box 1.12+
                            // (replaced by `route.default_domain_resolver`).
                            val rules = (value as? JsonArray)?.filterNot { elem ->
                                (elem as? JsonObject)?.containsKey("outbound") == true
                            }
                            if (rules != null) put(key, JsonArray(rules)) else put(key, value)
                        }
                        "final" -> {
                            if (routingMode == RoutingMode.DIRECT) {
                                put(key, JsonPrimitive(DNS_DIRECT_TAG))
                            } else {
                                put(key, value)
                            }
                        }
                        else -> put(key, value)
                    }
                }
                if (!existingDns.containsKey("final")) {
                    put(
                        "final",
                        JsonPrimitive(if (routingMode == RoutingMode.DIRECT) DNS_DIRECT_TAG else DNS_REMOTE_TAG),
                    )
                }
            }
        }

        return buildJsonObject {
            put(
                "servers",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", JsonPrimitive("https"))
                            put("tag", JsonPrimitive(DNS_REMOTE_TAG))
                            put("server", JsonPrimitive("1.1.1.1"))
                            put("detour", JsonPrimitive(proxyOutboundTag))
                        },
                    )
                    add(buildLocalDirectDnsServer())
                },
            )
            put(
                "rules",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put(
                                "domain_suffix",
                                buildJsonArray {
                                    DIRECT_DOMAIN_SUFFIXES.forEach { add(JsonPrimitive(it)) }
                                },
                            )
                            put("server", JsonPrimitive(DNS_DIRECT_TAG))
                        },
                    )
                },
            )
            put("final", JsonPrimitive(if (routingMode == RoutingMode.DIRECT) DNS_DIRECT_TAG else DNS_REMOTE_TAG))
            put("strategy", JsonPrimitive("ipv4_only"))
        }
    }

    /**
     * Converts legacy sing-box 1.11 DNS server objects (`address: "https://1.1.1.1/dns-query"`)
     * into sing-box 1.12+/1.14 typed DNS servers (`type: "https"`, `server: "1.1.1.1"`), strips
     * redundant `"detour": "DIRECT"` which sing-box 1.12+ rejects for empty direct outbounds,
     * and maps `dns_direct` to Android's native `local` DNS transport (`DnsResolver`) so proxy
     * node hostnames and domestic domains never stall on blocked/unreachable DoH port 443.
     */
    private fun normalizeDnsServer(
        serverObj: JsonObject,
        directOutboundTag: String,
    ): JsonObject {
        val tag = serverObj["tag"]?.jsonPrimitive?.content
        if (tag == DNS_DIRECT_TAG) {
            return buildLocalDirectDnsServer()
        }

        val hasType = serverObj.containsKey("type")
        val legacyAddress = serverObj["address"]?.jsonPrimitive?.content

        if (hasType || legacyAddress.isNullOrBlank()) {
            return buildJsonObject {
                serverObj.forEach { (k, v) ->
                    val isDirectDetour = k == "detour" &&
                        (v as? JsonPrimitive)?.content.equals(directOutboundTag, ignoreCase = true)
                    if (!isDirectDetour) {
                        put(k, v)
                    }
                }
            }
        }

        val (dnsType, host, path) = parseLegacyDnsAddress(legacyAddress)
        return buildJsonObject {
            put("type", JsonPrimitive(dnsType))
            serverObj["tag"]?.let { put("tag", it) }
            put("server", JsonPrimitive(host))
            if (!path.isNullOrBlank() && path != "/dns-query") {
                put("path", JsonPrimitive(path))
            }
            serverObj.forEach { (k, v) ->
                if (k == "address" || k == "tag" || k == "type" || k == "server") return@forEach
                val isDirectDetour = k == "detour" &&
                    (v as? JsonPrimitive)?.content.equals(directOutboundTag, ignoreCase = true)
                if (!isDirectDetour) {
                    put(k, v)
                }
            }
        }
    }

    private fun buildLocalDirectDnsServer(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("local"))
        put("tag", JsonPrimitive(DNS_DIRECT_TAG))
    }

    private fun buildLogObject(existingLog: JsonObject?): JsonObject = buildJsonObject {
        existingLog?.forEach { (key, value) ->
            if (key != "disabled" && key != "level" && key != "timestamp") {
                put(key, value)
            }
        }
        put("disabled", JsonPrimitive(false))
        put("level", JsonPrimitive("info"))
        put("timestamp", JsonPrimitive(true))
    }

    private fun parseLegacyDnsAddress(address: String): Triple<String, String, String?> {
        val trimmed = address.trim()
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            if (!scheme.isNullOrBlank() && !host.isNullOrBlank()) {
                val type = when (scheme) {
                    "https", "h3", "tls", "quic", "tcp", "udp" -> scheme
                    else -> "udp"
                }
                Triple(type, host, uri.rawPath?.takeIf { it.isNotBlank() && it != "/" })
            } else {
                Triple("udp", trimmed, null)
            }
        }.getOrElse {
            Triple("udp", trimmed, null)
        }
    }

    private fun buildRouteObject(
        existingRoute: JsonObject?,
        routingMode: RoutingMode,
        proxyOutboundTag: String,
        directOutboundTag: String,
        localRuleSetPaths: Map<String, String>,
        customRules: List<CustomRule>,
    ): JsonObject = buildJsonObject {
        existingRoute?.forEach { (key, value) ->
            when (key) {
                "final", "rules", "auto_detect_interface", "default_domain_resolver" -> Unit
                "rule_set" -> {
                    val rewritten = rewriteRuleSets(value as? JsonArray, localRuleSetPaths)
                    if (rewritten != null) put(key, rewritten)
                }
                else -> put(key, value)
            }
        }
        put("auto_detect_interface", JsonPrimitive(true))
        put("default_domain_resolver", JsonPrimitive(DNS_DIRECT_TAG))

        val baseSystemRules = buildJsonArray {
            add(buildJsonObject { put("action", JsonPrimitive("sniff")) })
            add(
                buildJsonObject {
                    put("protocol", JsonPrimitive("dns"))
                    put("action", JsonPrimitive("hijack-dns"))
                },
            )
        }

        when (routingMode) {
            RoutingMode.RULE -> {
                put("final", JsonPrimitive(proxyOutboundTag))
                val normalizedRules = (existingRoute?.get("rules") as? JsonArray)
                    ?.let(::normalizeRouteRules)
                    ?: baseSystemRules
                val withCustomRules = injectCustomRules(
                    baseRules = normalizedRules,
                    customRules = customRules,
                    proxyOutboundTag = proxyOutboundTag,
                    directOutboundTag = directOutboundTag,
                )
                put("rules", withCustomRules)
            }
            RoutingMode.GLOBAL -> {
                put("final", JsonPrimitive(proxyOutboundTag))
                put(
                    "rules",
                    buildJsonArray {
                        baseSystemRules.forEach { add(it) }
                        add(
                            buildJsonObject {
                                put("ip_is_private", JsonPrimitive(true))
                                put("outbound", JsonPrimitive(directOutboundTag))
                            },
                        )
                        add(
                            buildJsonObject {
                                put(
                                    "domain_suffix",
                                    buildJsonArray {
                                        DIRECT_DOMAIN_SUFFIXES.forEach { add(JsonPrimitive(it)) }
                                    },
                                )
                                put("outbound", JsonPrimitive(directOutboundTag))
                            },
                        )
                    },
                )
            }
            RoutingMode.DIRECT -> {
                put("final", JsonPrimitive(directOutboundTag))
                put("rules", baseSystemRules)
            }
        }
    }

    /**
     * Rewrites legacy `outbound: "BLOCK"` route rules into `action: "reject"` for sing-box 1.13+.
     */
    private fun normalizeRouteRules(rules: JsonArray): JsonArray {
        val transformed = rules.map { elem ->
            val obj = elem as? JsonObject ?: return@map elem
            val outbound = (obj["outbound"] as? JsonPrimitive)?.content
            if (outbound.equals("BLOCK", ignoreCase = true)) {
                buildJsonObject {
                    obj.forEach { (k, v) ->
                        if (k != "outbound") put(k, v)
                    }
                    put("action", JsonPrimitive("reject"))
                }
            } else {
                obj
            }
        }
        return JsonArray(transformed)
    }

    private fun resolveDirectOutboundTag(
        rawOutbounds: JsonArray?,
        fallbackDirectTag: String,
    ): String {
        val directObj = rawOutbounds
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull.equals("direct", ignoreCase = true) }
        return directObj?.get("tag")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: fallbackDirectTag
    }

    private fun resolveProxyOutboundTag(
        rawOutbounds: JsonArray?,
        rawRoute: JsonObject?,
        directTag: String,
        fallbackProxyTag: String,
    ): String {
        val routeFinal = rawRoute?.get("final")?.jsonPrimitive?.contentOrNull?.trim()
        if (
            !routeFinal.isNullOrBlank() &&
            !routeFinal.equals(directTag, ignoreCase = true) &&
            !routeFinal.equals("direct", ignoreCase = true) &&
            !routeFinal.equals("block", ignoreCase = true) &&
            !routeFinal.equals("reject", ignoreCase = true)
        ) {
            return routeFinal
        }

        val outboundObjects = rawOutbounds?.mapNotNull { it as? JsonObject }.orEmpty()
        val namedProxy = outboundObjects
            .firstOrNull { it["tag"]?.jsonPrimitive?.contentOrNull.equals("proxy", ignoreCase = true) }
            ?.get("tag")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        if (namedProxy != null) return namedProxy

        val firstSelector = outboundObjects
            .firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull.equals("selector", ignoreCase = true) }
            ?.get("tag")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        if (firstSelector != null) return firstSelector

        return fallbackProxyTag
    }

    /**
     * Injects enabled user [CustomRule]s after leading control rules (`sniff`, `hijack-dns`,
     * `protocol: dns`, `clash_mode`) and before ordinary subscription routing rules.
     */
    private fun injectCustomRules(
        baseRules: JsonArray,
        customRules: List<CustomRule>,
        proxyOutboundTag: String,
        directOutboundTag: String,
    ): JsonArray {
        val enabled = customRules.filter { it.isEnabled }
        if (enabled.isEmpty()) return baseRules

        val customJsonRules = enabled.map { rule ->
            buildSingBoxRule(
                rule = rule,
                proxyOutboundTag = proxyOutboundTag,
                directOutboundTag = directOutboundTag,
            )
        }

        var insertIndex = 0
        while (insertIndex < baseRules.size) {
            val obj = baseRules[insertIndex] as? JsonObject ?: break
            if (!isLeadingControlRule(obj)) break
            insertIndex++
        }

        val merged = ArrayList<JsonElement>(baseRules.size + customJsonRules.size)
        for (i in 0 until insertIndex) {
            merged.add(baseRules[i])
        }
        merged.addAll(customJsonRules)
        for (i in insertIndex until baseRules.size) {
            merged.add(baseRules[i])
        }
        return JsonArray(merged)
    }

    private fun isLeadingControlRule(ruleObj: JsonObject): Boolean {
        val action = (ruleObj["action"] as? JsonPrimitive)?.contentOrNull
        if (action == "sniff" || action == "hijack-dns") return true

        if (ruleObj.containsKey("clash_mode")) return true

        val protocol = ruleObj["protocol"]
        if (protocol is JsonPrimitive && protocol.contentOrNull.equals("dns", ignoreCase = true)) {
            return true
        }
        if (protocol is JsonArray) {
            val hasDns = protocol.any {
                (it as? JsonPrimitive)?.contentOrNull.equals("dns", ignoreCase = true)
            }
            if (hasDns) return true
        }
        return false
    }

    private fun buildSingBoxRule(
        rule: CustomRule,
        proxyOutboundTag: String,
        directOutboundTag: String,
    ): JsonObject = buildJsonObject {
        when (rule.matchType) {
            CustomRuleMatchType.DOMAIN_SUFFIX -> {
                put("domain_suffix", buildJsonArray { add(JsonPrimitive(rule.value)) })
            }
            CustomRuleMatchType.DOMAIN -> {
                put("domain", buildJsonArray { add(JsonPrimitive(rule.value)) })
            }
            CustomRuleMatchType.DOMAIN_KEYWORD -> {
                put("domain_keyword", buildJsonArray { add(JsonPrimitive(rule.value)) })
            }
            CustomRuleMatchType.IP_CIDR,
            CustomRuleMatchType.IP_CIDR6,
            -> {
                put("ip_cidr", buildJsonArray { add(JsonPrimitive(rule.value)) })
            }
        }
        when (rule.action) {
            CustomRuleAction.DIRECT -> put("outbound", JsonPrimitive(directOutboundTag))
            CustomRuleAction.PROXY -> put("outbound", JsonPrimitive(proxyOutboundTag))
            CustomRuleAction.REJECT -> put("action", JsonPrimitive("reject"))
        }
    }

    private fun rewriteRuleSets(
        existingRuleSets: JsonArray?,
        localRuleSetPaths: Map<String, String>,
    ): JsonArray? {
        if (existingRuleSets == null || localRuleSetPaths.isEmpty()) {
            return existingRuleSets
        }
        val transformed = existingRuleSets.map { element ->
            val obj = element as? JsonObject ?: return@map element
            val tag = obj["tag"]?.jsonPrimitive?.content ?: return@map element
            val localPath = localRuleSetPaths[tag] ?: return@map element
            buildJsonObject {
                put("tag", JsonPrimitive(tag))
                put("type", JsonPrimitive("local"))
                put("format", JsonPrimitive("binary"))
                put("path", JsonPrimitive(localPath))
            }
        }
        return JsonArray(transformed)
    }

    private fun buildExperimentalObject(
        existingExperimental: JsonObject?,
        cacheFilePath: String?,
    ): JsonObject = buildJsonObject {
        existingExperimental?.forEach { (key, value) ->
            if (key != "cache_file") {
                put(key, value)
            }
        }
        val existingCacheFile = existingExperimental?.get("cache_file") as? JsonObject
        put(
            "cache_file",
            buildJsonObject {
                existingCacheFile?.forEach { (k, v) ->
                    if (k != "enabled" && k != "path") put(k, v)
                }
                put("enabled", JsonPrimitive(true))
                if (!cacheFilePath.isNullOrBlank()) {
                    put("path", JsonPrimitive(cacheFilePath))
                }
            },
        )
    }

    /**
     * Removes legacy `block` / `dns` outbounds (removed in sing-box 1.13+) and updates the primary
     * selector's `default` tag to the user's chosen node.
     */
    private fun normalizeOutbounds(
        existingOutbounds: JsonArray?,
        proxyOutboundTag: String,
        selectedNodeId: String?,
    ): JsonArray? {
        if (existingOutbounds == null) return null
        val filtered = existingOutbounds.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull element
            val type = obj["type"]?.jsonPrimitive?.content
            if (type == "block" || type == "dns") {
                return@mapNotNull null
            }
            val tag = obj["tag"]?.jsonPrimitive?.content
            val shouldUpdateDefault = type == "selector" &&
                tag == proxyOutboundTag &&
                !selectedNodeId.isNullOrBlank()
            val hasBlockRef = (obj["outbounds"] as? JsonArray)?.any {
                (it as? JsonPrimitive)?.content.equals("BLOCK", ignoreCase = true)
            } == true

            if (!shouldUpdateDefault && !hasBlockRef) {
                return@mapNotNull obj
            }
            buildJsonObject {
                obj.forEach { (key, value) ->
                    when {
                        key == "default" && shouldUpdateDefault -> Unit
                        key == "outbounds" && hasBlockRef -> {
                            val cleaned = (value as JsonArray).filterNot {
                                (it as? JsonPrimitive)?.content.equals("BLOCK", ignoreCase = true)
                            }
                            put(key, JsonArray(cleaned))
                        }
                        else -> put(key, value)
                    }
                }
                if (shouldUpdateDefault) {
                    put("default", JsonPrimitive(selectedNodeId!!))
                }
            }
        }
        return JsonArray(filtered)
    }

    companion object {
        const val DEFAULT_PROXY_TAG = "PROXY"
        const val DEFAULT_DIRECT_TAG = "DIRECT"
        const val DEFAULT_AUTO_TAG = "AUTO"
        const val DNS_REMOTE_TAG = "dns_remote"
        const val DNS_DIRECT_TAG = "dns_direct"
        const val TUN_INBOUND_TAG = "tun-in"
        const val TUN_IPV4_CIDR = "172.19.0.1/30"
        const val TUN_IPV6_CIDR = "fdfe:dcba:9876::1/126"

        val DIRECT_DOMAIN_SUFFIXES = listOf(
            "aurelixes.link",
            "portal.aurelixes.com",
            "releases.aurelixes.com",
            "lan",
            "local",
            "home.arpa",
        )
    }
}
