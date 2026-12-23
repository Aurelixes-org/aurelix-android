package link.aurelixes.android.core.service

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import link.aurelixes.android.core.shared.AccountSummary
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.MembershipSummary
import link.aurelixes.android.core.shared.TrafficBalance
import link.aurelixes.android.core.shared.UserAccount
import java.time.Instant

@Serializable
internal data class DeviceMetadataDto(
    val hwid: String,
    val platform: String = "android",
    val osVersion: String,
    val arch: String,
    val appVersion: String,
    val deviceName: String,
)

@Serializable
internal data class LoginRequestDto(
    val email: String,
    val password: String,
    val device: DeviceMetadataDto,
)

@Serializable
internal data class OAuthExchangeRequestDto(
    val code: String,
    val codeVerifier: String,
    val redirectUri: String,
    val device: DeviceMetadataDto,
)

@Serializable
internal data class RefreshRequestDto(
    val refreshToken: String,
    val hwid: String,
)

@Serializable
internal data class LogoutRequestDto(
    val refreshToken: String? = null,
    val hwid: String,
)

@Serializable
internal data class AuthTokensDto(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: String,
    val tokenType: String = "Bearer",
)

@Serializable
internal data class ClientErrorResponseDto(
    val code: String? = null,
    val message: String? = null,
    val details: JsonObject? = null,
) {
    val minVersionDetail: String?
        get() = details?.get("minVersion")?.jsonPrimitive?.contentOrNull
}

@Serializable
internal data class ClientUserDto(
    val id: String,
    val email: String,
    val status: String = "active",
)

@Serializable
internal data class MembershipDto(
    val membershipId: String,
    val planName: String,
    val planNameEn: String? = null,
    val status: String,
    val serviceState: String? = null,
    val startsAt: String = "",
    val expiresAt: String = "",
    val monthlyTrafficBytes: String? = null,
    val usedTrafficBytes: String? = null,
    val deviceLimit: Int? = null,
    val boundDeviceCount: Int = 0,
)

@Serializable
internal data class TrafficAccountDto(
    val balanceBytes: String = "0",
    val revision: Int = 0,
    val entries: List<JsonElement> = emptyList(),
    val hasMore: Boolean = false,
)

@Serializable
internal data class ClientAccountSummaryDto(
    val user: ClientUserDto,
    val memberships: List<MembershipDto> = emptyList(),
    val deviceLimit: Int? = null,
    val traffic: TrafficAccountDto? = null,
)

@Serializable
internal data class ClientDeviceDto(
    val id: String,
    val membershipId: String? = null,
    val hwid: String,
    val platform: String,
    val deviceName: String,
    val osVersion: String,
    val arch: String,
    val appVersion: String,
    val lastSeenAt: String,
    val createdAt: String,
    val isCurrent: Boolean = false,
)

@Serializable
internal data class ClientDeviceListDto(
    val devices: List<ClientDeviceDto> = emptyList(),
)

@Serializable
internal data class BindDeviceRequestDto(
    val membershipId: String,
    val device: DeviceMetadataDto,
)

@Serializable
internal data class BindDeviceResponseDto(
    val device: ClientDeviceDto,
)

internal fun DeviceMetadata.toDto(): DeviceMetadataDto = DeviceMetadataDto(
    hwid = hwid,
    platform = platform,
    osVersion = osVersion,
    arch = arch,
    appVersion = appVersion,
    deviceName = deviceName,
)

internal fun AuthTokensDto.toDomain(): AuthTokens = AuthTokens(
    accessToken = accessToken,
    refreshToken = refreshToken,
    expiresAtEpochMs = parseIsoToEpochMs(expiresAt) ?: (System.currentTimeMillis() + 3_600_000L),
    expiresAtIso = expiresAt,
)

internal fun TrafficAccountDto.toDomain(): TrafficBalance = TrafficBalance(
    balanceBytes = balanceBytes.toLongOrNull() ?: 0L,
    revision = revision,
    hasMore = hasMore,
)

internal fun ClientAccountSummaryDto.toDomain(): AccountSummary = AccountSummary(
    user = UserAccount(id = user.id, email = user.email, status = user.status),
    memberships = memberships.map { dto ->
        MembershipSummary(
            membershipId = dto.membershipId,
            planName = dto.planName,
            planNameEn = dto.planNameEn,
            status = dto.status,
            serviceState = dto.serviceState,
            startsAtIso = dto.startsAt,
            expiresAtIso = dto.expiresAt,
            expiresAtEpochMs = parseIsoToEpochMs(dto.expiresAt),
            monthlyTrafficBytes = dto.monthlyTrafficBytes?.toLongOrNull(),
            usedTrafficBytes = dto.usedTrafficBytes?.toLongOrNull(),
            deviceLimit = dto.deviceLimit,
            boundDeviceCount = dto.boundDeviceCount,
        )
    },
    deviceLimit = deviceLimit,
    trafficBalance = traffic?.toDomain(),
)

internal fun ClientDeviceDto.toDomain(): ClientDeviceInfo = ClientDeviceInfo(
    id = id,
    membershipId = membershipId,
    hwid = hwid,
    platform = platform,
    deviceName = deviceName,
    osVersion = osVersion,
    arch = arch,
    appVersion = appVersion,
    lastSeenAtIso = lastSeenAt,
    createdAtIso = createdAt,
    isCurrent = isCurrent,
)

internal fun parseIsoToEpochMs(iso: String?): Long? {
    if (iso.isNullOrBlank()) return null
    return runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
}
