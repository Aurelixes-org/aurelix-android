package link.aurelixes.android.core.shared

import kotlinx.serialization.Serializable

@Serializable
data class ProxyNode(
    val id: String,
    val name: String,
    val regionCode: String,
    val protocol: String,
    val latencyMs: Int? = null,
    val server: String? = null,
    val serverPort: Int? = null,
) {
    val displayName: String
        get() = ProxyRegionFlag.displayName(name)
}

@Serializable
data class ProxyGroup(
    val id: String,
    val name: String,
    val selectedNodeId: String?,
    val nodes: List<ProxyNode>,
) {
    val selectedNode: ProxyNode?
        get() = nodes.firstOrNull { it.id == selectedNodeId } ?: nodes.firstOrNull()
}

@Serializable
data class UserAccount(
    val id: String,
    val email: String,
    val status: String = "active",
)

@Serializable
data class MembershipSummary(
    val membershipId: String,
    val planName: String,
    val planNameEn: String? = null,
    val status: String,
    val serviceState: String? = null,
    val startsAtIso: String,
    val expiresAtIso: String,
    val expiresAtEpochMs: Long? = null,
    val monthlyTrafficBytes: Long? = null,
    val usedTrafficBytes: Long? = null,
    val deviceLimit: Int? = null,
    val boundDeviceCount: Int = 0,
) {
    fun localizedPlanName(preferEnglish: Boolean): String =
        if (preferEnglish && !planNameEn.isNullOrBlank()) planNameEn else planName
}

@Serializable
data class TrafficBalance(
    val balanceBytes: Long,
    val revision: Int,
    val hasMore: Boolean = false,
)

@Serializable
data class AccountSummary(
    val user: UserAccount,
    val memberships: List<MembershipSummary>,
    val deviceLimit: Int? = null,
    val trafficBalance: TrafficBalance? = null,
)

@Serializable
data class ClientDeviceInfo(
    val id: String,
    val membershipId: String? = null,
    val hwid: String,
    val platform: String,
    val deviceName: String,
    val osVersion: String,
    val arch: String,
    val appVersion: String,
    val lastSeenAtIso: String,
    val createdAtIso: String,
    val isCurrent: Boolean,
)

@Serializable
data class SubscriptionUserInfo(
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireEpochSeconds: Long? = null,
) {
    val usedBytes: Long
        get() = (uploadBytes + downloadBytes).coerceAtLeast(0L)

    val remainingBytes: Long
        get() = (totalBytes - usedBytes).coerceAtLeast(0L)

    val usageFraction: Float
        get() = if (totalBytes > 0L) {
            (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
}

@Serializable
data class SubscriptionProfile(
    val id: String,
    val name: String,
    val rawSingBoxConfigJson: String,
    val groups: List<ProxyGroup>,
    val updatedAtEpochMs: Long,
    val etag: String? = null,
    val userInfo: SubscriptionUserInfo? = null,
) {
    val primaryGroup: ProxyGroup?
        get() = groups.firstOrNull()

    val totalNodeCount: Int
        get() = groups.sumOf { it.nodes.size }
}

enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ZH_HANS("zh-Hans"),
    EN("en"),
}

enum class AppThemeMode {
    SYSTEM,
    DARK,
    LIGHT,
}
