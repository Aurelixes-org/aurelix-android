package link.aurelixes.android.core.service

import link.aurelixes.android.core.shared.AccountSummary
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.SubscriptionUserInfo
import link.aurelixes.android.core.shared.TrafficBalance

data class DeviceMetadata(
    val hwid: String,
    val platform: String = "android",
    val osVersion: String,
    val arch: String,
    val appVersion: String,
    val deviceName: String,
)

data class AuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
    val expiresAtIso: String = "",
)

sealed interface SubscriptionFetchResult {
    data class Updated(
        val rawSingBoxConfigJson: String,
        val etag: String?,
        val userInfo: SubscriptionUserInfo?,
    ) : SubscriptionFetchResult

    data class NotModified(
        val etag: String?,
        val userInfo: SubscriptionUserInfo?,
    ) : SubscriptionFetchResult
}

sealed interface ServiceResult<out T> {
    data class Success<T>(val value: T) : ServiceResult<T>
    data class Failure(
        val error: AurelixServiceError,
        val notice: AppNotice = error.toAppNotice(),
    ) : ServiceResult<Nothing>
}

/**
 * Domain-level Control API contract, intentionally decoupled from raw wire DTOs
 * so live HTTP and offline fake implementations remain interchangeable and testable.
 */
interface AurelixApi {
    suspend fun loginWithPassword(
        email: String,
        password: String,
        device: DeviceMetadata,
    ): ServiceResult<AuthTokens>

    suspend fun exchangeOAuthCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
        device: DeviceMetadata,
    ): ServiceResult<AuthTokens>

    suspend fun refreshTokens(
        refreshToken: String,
        hwid: String,
    ): ServiceResult<AuthTokens>

    suspend fun logout(
        accessToken: String?,
        refreshToken: String?,
        hwid: String,
    ): ServiceResult<Unit>

    suspend fun fetchAccount(accessToken: String): ServiceResult<AccountSummary>

    suspend fun fetchTraffic(accessToken: String): ServiceResult<TrafficBalance>

    suspend fun listDevices(
        accessToken: String,
        membershipId: String? = null,
    ): ServiceResult<List<ClientDeviceInfo>>

    suspend fun bindDevice(
        accessToken: String,
        membershipId: String,
        device: DeviceMetadata,
    ): ServiceResult<ClientDeviceInfo>

    suspend fun deleteDevice(
        accessToken: String,
        deviceId: String,
    ): ServiceResult<Unit>

    suspend fun fetchSubscription(
        accessToken: String,
        membershipId: String,
        etag: String? = null,
    ): ServiceResult<SubscriptionFetchResult>
}
