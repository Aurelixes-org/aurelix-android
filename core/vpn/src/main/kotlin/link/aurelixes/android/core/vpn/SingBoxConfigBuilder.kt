package link.aurelixes.android.core.vpn

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.RoutingMode

data class SingBoxLocalOptions(
    val tunStack: String = "gvisor",
    val tunMtu: Int = 9000,
    val enableIpv6: Boolean = false,
    val cacheFilePath: String? = null,
    val localRuleSetPaths: Map<String, String> = emptyMap(),
)

/**
 * Builds effective Android `sing-box` JSON configurations from a Control-issued subscription
 * template by injecting local Android TUN `inbounds`, leak-free `dns`, `experimental.cache_file`,
 * and applying Aurelix's three routing modes (`RULE` / `GLOBAL` / `DIRECT`).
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
    ): Result<String> = runCatching {
        require(rawConfigJson.isNotBlank()) { "sing-box config JSON is blank" }
        val rootElement = json.parseToJsonElement(rawConfigJson)
        val rootObject = rootElement.jsonObject

        val updatedInbounds = buildTunInbounds(
            existingInbounds = rootObject["inbounds"]?.jsonArray,
            localOptions = localOptions,
        )

        val updatedDns = buildDnsObject(
            existingDns = rootObject["dns"]?.jsonObject,
            routingMode = routingMode,
            proxyOutboundTag = proxyOutboundTag,
            directOutboundTag = directOutboundTag,
        )

        val updatedRoute = buildRouteObject(
            existingRoute = rootObject["route"]?.jsonObject,
            routingMode = routingMode,
            proxyOutboundTag = proxyOutboundTag,
            directOutboundTag = directOutboundTag,
            localRuleSetPaths = localOptions.localRuleSetPaths,
        )

        val updatedOutbounds = updateSelectorDefault(
            existingOutbounds = rootObject["outbounds"]?.jsonArray,
            proxyOutboundTag = proxyOutboundTag,
            selectedNodeId = selectedNodeId,
        )

        val updatedExperimental = buildExperimentalObject(
            existingExperimental = rootObject["experimental"]?.jsonObject,
            cacheFilePath = localOptions.cacheFilePath,
        )

        val merged = buildJsonObject {
            rootObject.forEach { (key, value) ->
                when (key) {
                    "inbounds" -> put(key, updatedInbounds)
                    "dns" -> put(key, updatedDns)
                    "route" -> put(key, updatedRoute)
                    "outbounds" -> put(key, updatedOutbounds ?: value)
                    "experimental" -> put(key, updatedExperimental)
                    else -> put(key, value)
                }
            }
            if (!rootObject.containsKey("inbounds")) put("inbounds", updatedInbounds)
            if (!rootObject.containsKey("dns")) put("dns", updatedDns)
            if (!rootObject.containsKey("route")) put("route", updatedRoute)
            if (!rootObject.containsKey("experimental")) put("experimental", updatedExperimental)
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
                    if (key == "final" && routingMode == RoutingMode.DIRECT) {
                        put(key, JsonPrimitive("dns_direct"))
                    } else {
                        put(key, value)
                    }
                }
                if (!existingDns.containsKey("final")) {
                    put(
                        "final",
                        JsonPrimitive(if (routingMode == RoutingMode.DIRECT) "dns_direct" else "dns_remote"),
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
                            put("tag", JsonPrimitive("dns_remote"))
                            put("address", JsonPrimitive("https://1.1.1.1/dns-query"))
                            put("detour", JsonPrimitive(proxyOutboundTag))
                        },
                    )
                    add(
                        buildJsonObject {
                            put("tag", JsonPrimitive("dns_direct"))
                            put("address", JsonPrimitive("https://223.5.5.5/dns-query"))
                            put("detour", JsonPrimitive(directOutboundTag))
                        },
                    )
                },
            )
            put(
                "rules",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("outbound", JsonPrimitive("any"))
                            put("server", JsonPrimitive("dns_direct"))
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
                            put("server", JsonPrimitive("dns_direct"))
                        },
                    )
                },
            )
            put("final", JsonPrimitive(if (routingMode == RoutingMode.DIRECT) "dns_direct" else "dns_remote"))
            put("strategy", JsonPrimitive("ipv4_only"))
        }
    }

    private fun buildRouteObject(
        existingRoute: JsonObject?,
        routingMode: RoutingMode,
        proxyOutboundTag: String,
        directOutboundTag: String,
        localRuleSetPaths: Map<String, String>,
    ): JsonObject = buildJsonObject {
        existingRoute?.forEach { (key, value) ->
            when (key) {
                "final", "rules", "auto_detect_interface" -> Unit
                "rule_set" -> {
                    val rewritten = rewriteRuleSets(value as? JsonArray, localRuleSetPaths)
                    if (rewritten != null) put(key, rewritten)
                }
                else -> put(key, value)
            }
        }
        put("auto_detect_interface", JsonPrimitive(true))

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
                put("rules", existingRoute?.get("rules") ?: baseSystemRules)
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

    private fun updateSelectorDefault(
        existingOutbounds: JsonArray?,
        proxyOutboundTag: String,
        selectedNodeId: String?,
    ): JsonArray? {
        if (existingOutbounds == null || selectedNodeId.isNullOrBlank()) {
            return existingOutbounds
        }
        val transformed = existingOutbounds.map { element ->
            val obj = element as? JsonObject ?: return@map element
            val type = obj["type"]?.jsonPrimitive?.content
            val tag = obj["tag"]?.jsonPrimitive?.content
            if (type == "selector" && tag == proxyOutboundTag) {
                buildJsonObject {
                    obj.forEach { (key, value) ->
                        if (key != "default") {
                            put(key, value)
                        }
                    }
                    put("default", JsonPrimitive(selectedNodeId))
                }
            } else {
                element
            }
        }
        return JsonArray(transformed)
    }

    companion object {
        const val DEFAULT_PROXY_TAG = "PROXY"
        const val DEFAULT_DIRECT_TAG = "DIRECT"
        const val DEFAULT_AUTO_TAG = "AUTO"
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
