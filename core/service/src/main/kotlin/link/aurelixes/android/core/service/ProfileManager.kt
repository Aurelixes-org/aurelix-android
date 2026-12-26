package link.aurelixes.android.core.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.ProxyGroup
import link.aurelixes.android.core.shared.ProxyNode
import link.aurelixes.android.core.shared.ProxyRegionFlag
import link.aurelixes.android.core.shared.SubscriptionProfile
import link.aurelixes.android.core.shared.SubscriptionUserInfo
import java.io.File

@Serializable
data class CachedProfileSnapshot(
    val membershipId: String,
    val rawSingBoxConfigJson: String,
    val etag: String? = null,
    val userInfo: SubscriptionUserInfo? = null,
    val updatedAtEpochMs: Long,
)

interface ProfileCacheStore {
    fun read(membershipId: String): CachedProfileSnapshot?
    fun write(snapshot: CachedProfileSnapshot)
    fun clearAll()
}

/**
 * Persists cached `sing-box` JSON configurations and ETag metadata under `context.filesDir/profiles/`.
 */
class FileProfileCacheStore(
    private val rootDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : ProfileCacheStore {

    private fun profilesDir(): File = File(rootDir, "profiles").apply { mkdirs() }

    private fun safeId(membershipId: String): String =
        membershipId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    override fun read(membershipId: String): CachedProfileSnapshot? {
        val dir = profilesDir()
        val id = safeId(membershipId)
        val configFile = File(dir, "$id.singbox.json")
        val metaFile = File(dir, "$id.meta.json")
        if (!configFile.exists() || !metaFile.exists()) return null
        return runCatching {
            val rawConfig = configFile.readText(Charsets.UTF_8)
            val meta = json.decodeFromString(MetaPayload.serializer(), metaFile.readText(Charsets.UTF_8))
            CachedProfileSnapshot(
                membershipId = membershipId,
                rawSingBoxConfigJson = rawConfig,
                etag = meta.etag,
                userInfo = meta.userInfo,
                updatedAtEpochMs = meta.updatedAtEpochMs,
            )
        }.getOrNull()
    }

    override fun write(snapshot: CachedProfileSnapshot) {
        val dir = profilesDir()
        val id = safeId(snapshot.membershipId)
        File(dir, "$id.singbox.json").writeText(snapshot.rawSingBoxConfigJson, Charsets.UTF_8)
        val meta = MetaPayload(
            etag = snapshot.etag,
            userInfo = snapshot.userInfo,
            updatedAtEpochMs = snapshot.updatedAtEpochMs,
        )
        File(dir, "$id.meta.json").writeText(
            json.encodeToString(MetaPayload.serializer(), meta),
            Charsets.UTF_8,
        )
    }

    override fun clearAll() {
        profilesDir().listFiles()?.forEach { it.delete() }
    }

    @Serializable
    private data class MetaPayload(
        val etag: String? = null,
        val userInfo: SubscriptionUserInfo? = null,
        val updatedAtEpochMs: Long,
    )
}

class InMemoryProfileCacheStore : ProfileCacheStore {
    private val map = mutableMapOf<String, CachedProfileSnapshot>()

    override fun read(membershipId: String): CachedProfileSnapshot? = map[membershipId]

    override fun write(snapshot: CachedProfileSnapshot) {
        map[snapshot.membershipId] = snapshot
    }

    override fun clearAll() {
        map.clear()
    }
}

sealed interface ProfileRefreshOutcome {
    data class Updated(val profile: SubscriptionProfile) : ProfileRefreshOutcome
    data class NotModified(val profile: SubscriptionProfile) : ProfileRefreshOutcome
}

/**
 * Extracts [ProxyGroup] and [ProxyNode] lists from a Control-generated `sing-box` JSON config.
 */
object SingBoxProfileParser {
    private val nonNodeTypes = setOf("selector", "urltest", "direct", "block", "dns")
    private val ignoredNodeTags = setOf("AUTO", "DIRECT", "BLOCK", "PROXY")
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(
        membershipId: String,
        profileName: String,
        rawSingBoxConfigJson: String,
        etag: String?,
        userInfo: SubscriptionUserInfo?,
        updatedAtEpochMs: Long,
    ): SubscriptionProfile {
        val root = runCatching { json.parseToJsonElement(rawSingBoxConfigJson).jsonObject }.getOrNull()
        val outbounds = root?.get("outbounds")?.jsonArray.orEmpty()

        val nodeByTag = LinkedHashMap<String, ProxyNode>()
        val selectorObjects = mutableListOf<JsonObject>()

        outbounds.forEach { elem ->
            val obj = elem as? JsonObject ?: return@forEach
            val type = obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val tag = obj["tag"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (tag.isEmpty()) return@forEach

            if (type == "selector") {
                selectorObjects.add(obj)
            } else if (type !in nonNodeTypes) {
                val server = obj["server"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val serverPort = obj["server_port"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?.takeIf { it in 1..65535 }
                    ?: parseFirstPortFromRange(obj["server_ports"])
                nodeByTag[tag] = ProxyNode(
                    id = tag,
                    name = tag,
                    regionCode = ProxyRegionFlag.isoCode(tag).orEmpty(),
                    protocol = type,
                    latencyMs = null,
                    server = server,
                    serverPort = serverPort,
                )
            }
        }

        val groups = selectorObjects.mapNotNull { selector ->
            val groupTag = selector["tag"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val memberTags = selector["outbounds"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            val nodes = memberTags.mapNotNull { tag ->
                if (tag.uppercase() in ignoredNodeTags) null else nodeByTag[tag]
            }
            val defaultTag = selector["default"]?.jsonPrimitive?.contentOrNull
            val selectedId = if (defaultTag != null && nodes.any { it.id == defaultTag }) {
                defaultTag
            } else {
                nodes.firstOrNull()?.id
            }
            ProxyGroup(
                id = groupTag,
                name = groupTag,
                selectedNodeId = selectedId,
                nodes = nodes,
            )
        }

        val finalGroups = if (groups.isNotEmpty()) {
            groups
        } else if (nodeByTag.isNotEmpty()) {
            val allNodes = nodeByTag.values.toList()
            listOf(
                ProxyGroup(
                    id = "PROXY",
                    name = "PROXY",
                    selectedNodeId = allNodes.firstOrNull()?.id,
                    nodes = allNodes,
                ),
            )
        } else {
            emptyList()
        }

        return SubscriptionProfile(
            id = membershipId,
            name = profileName,
            rawSingBoxConfigJson = rawSingBoxConfigJson,
            groups = finalGroups,
            updatedAtEpochMs = updatedAtEpochMs,
            etag = etag,
            userInfo = userInfo,
        )
    }

    private fun parseFirstPortFromRange(element: JsonElement?): Int? {
        val raw = when (element) {
            is JsonPrimitive -> element.contentOrNull
            is JsonArray -> (element.firstOrNull() as? JsonPrimitive)?.contentOrNull
            else -> null
        } ?: return null
        val firstToken = raw.trim().substringBefore(':').substringBefore('-')
        return firstToken.toIntOrNull()?.takeIf { it in 1..65535 }
    }
}

/**
 * Manages subscription profile caching (filesDir + ETag), refreshing via `sing-box` endpoint,
 * and active proxy node selection.
 */
class ProfileManager(
    private val api: AurelixApi,
    private val authSessionManager: AuthSessionManager,
    private val cacheStore: ProfileCacheStore = InMemoryProfileCacheStore(),
    private val clockEpochMs: () -> Long = System::currentTimeMillis,
) {
    private val _profile = MutableStateFlow<SubscriptionProfile?>(null)
    val profile: StateFlow<SubscriptionProfile?> = _profile.asStateFlow()

    fun loadCached(membershipId: String, profileName: String = "Aurelix"): SubscriptionProfile? {
        val snapshot = cacheStore.read(membershipId) ?: return null
        val parsed = SingBoxProfileParser.parse(
            membershipId = snapshot.membershipId,
            profileName = profileName,
            rawSingBoxConfigJson = snapshot.rawSingBoxConfigJson,
            etag = snapshot.etag,
            userInfo = snapshot.userInfo,
            updatedAtEpochMs = snapshot.updatedAtEpochMs,
        )
        _profile.value = parsed
        return parsed
    }

    suspend fun refreshProfile(
        membershipId: String,
        profileName: String = "Aurelix",
        force: Boolean = false,
    ): ServiceResult<ProfileRefreshOutcome> {
        val cached = cacheStore.read(membershipId)
        val requestEtag = if (force) null else cached?.etag

        val fetchResult = authSessionManager.withAuthenticatedToken { token ->
            api.fetchSubscription(
                accessToken = token,
                membershipId = membershipId,
                etag = requestEtag,
            )
        }

        return when (fetchResult) {
            is ServiceResult.Failure -> fetchResult
            is ServiceResult.Success -> {
                val now = clockEpochMs()
                when (val payload = fetchResult.value) {
                    is SubscriptionFetchResult.Updated -> {
                        val snapshot = CachedProfileSnapshot(
                            membershipId = membershipId,
                            rawSingBoxConfigJson = payload.rawSingBoxConfigJson,
                            etag = payload.etag,
                            userInfo = payload.userInfo,
                            updatedAtEpochMs = now,
                        )
                        cacheStore.write(snapshot)
                        val parsed = SingBoxProfileParser.parse(
                            membershipId = membershipId,
                            profileName = profileName,
                            rawSingBoxConfigJson = payload.rawSingBoxConfigJson,
                            etag = payload.etag,
                            userInfo = payload.userInfo,
                            updatedAtEpochMs = now,
                        )
                        _profile.value = parsed
                        ServiceResult.Success(ProfileRefreshOutcome.Updated(parsed))
                    }
                    is SubscriptionFetchResult.NotModified -> {
                        if (cached == null) {
                            return refreshProfile(membershipId, profileName, force = true)
                        }
                        val updatedSnapshot = cached.copy(
                            etag = payload.etag ?: cached.etag,
                            userInfo = payload.userInfo ?: cached.userInfo,
                            updatedAtEpochMs = now,
                        )
                        cacheStore.write(updatedSnapshot)
                        val parsed = SingBoxProfileParser.parse(
                            membershipId = membershipId,
                            profileName = profileName,
                            rawSingBoxConfigJson = updatedSnapshot.rawSingBoxConfigJson,
                            etag = updatedSnapshot.etag,
                            userInfo = updatedSnapshot.userInfo,
                            updatedAtEpochMs = now,
                        )
                        _profile.value = parsed
                        ServiceResult.Success(ProfileRefreshOutcome.NotModified(parsed))
                    }
                }
            }
        }
    }

    fun selectNode(groupId: String, nodeId: String) {
        val current = _profile.value ?: return
        val updatedGroups = current.groups.map { group ->
            if (group.id == groupId && group.nodes.any { it.id == nodeId }) {
                group.copy(selectedNodeId = nodeId)
            } else {
                group
            }
        }
        _profile.value = current.copy(groups = updatedGroups)
    }

    fun clear() {
        _profile.value = null
        cacheStore.clearAll()
    }
}
