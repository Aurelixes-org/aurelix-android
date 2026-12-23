package link.aurelixes.android.core.service

import link.aurelixes.android.core.shared.AppNotice

/**
 * Typed service-layer errors mapped from Control API error codes and transport failures.
 */
sealed interface AurelixServiceError {
    data object AuthRequired : AurelixServiceError
    data object InvalidCredentials : AurelixServiceError
    data object InvalidOAuthCode : AurelixServiceError
    data object PkceVerificationFailed : AurelixServiceError
    data object OAuthStateMismatch : AurelixServiceError
    data object DeviceLimitExceeded : AurelixServiceError
    data object TokenReuseDetected : AurelixServiceError
    data class ClientUpgradeRequired(val minVersion: String? = null) : AurelixServiceError
    data object InvalidRefreshToken : AurelixServiceError
    data object DeviceNotFound : AurelixServiceError
    data object MembershipNotFound : AurelixServiceError
    data object MembershipInactive : AurelixServiceError
    data object SubscriptionNotFound : AurelixServiceError
    data object SubscriptionNoReadyNodes : AurelixServiceError
    data object InvalidRequest : AurelixServiceError
    data object RateLimited : AurelixServiceError
    data object AccountDisabled : AurelixServiceError
    data object NetworkUnavailable : AurelixServiceError
    data class HttpError(val statusCode: Int) : AurelixServiceError
    data object InvalidResponse : AurelixServiceError

    fun toAppNotice(): AppNotice = when (this) {
        AuthRequired -> AppNotice.AuthRequired
        InvalidCredentials -> AppNotice.InvalidCredentials
        InvalidOAuthCode -> AppNotice.InvalidOAuthCode
        PkceVerificationFailed -> AppNotice.PkceVerificationFailed
        OAuthStateMismatch -> AppNotice.OAuthStateMismatch
        DeviceLimitExceeded -> AppNotice.DeviceLimitExceeded
        TokenReuseDetected -> AppNotice.TokenReuseDetected
        is ClientUpgradeRequired -> AppNotice.ClientUpgradeRequired(minVersion)
        InvalidRefreshToken -> AppNotice.InvalidRefreshToken
        DeviceNotFound -> AppNotice.DeviceNotFound
        MembershipNotFound -> AppNotice.MembershipNotFound
        MembershipInactive -> AppNotice.MembershipInactive
        SubscriptionNotFound -> AppNotice.SubscriptionNotFound
        SubscriptionNoReadyNodes -> AppNotice.SubscriptionNoReadyNodes
        InvalidRequest -> AppNotice.InvalidRequest
        RateLimited -> AppNotice.RateLimited
        AccountDisabled -> AppNotice.AccountDisabled
        NetworkUnavailable -> AppNotice.NetworkUnavailable
        is HttpError -> AppNotice.ServerError(statusCode)
        InvalidResponse -> AppNotice.ServerError(httpStatus = 502)
    }

    companion object {
        fun fromWireCode(
            httpStatus: Int,
            wireCode: String?,
            minVersion: String? = null,
        ): AurelixServiceError = when (wireCode) {
            "INVALID_CREDENTIALS" -> InvalidCredentials
            "INVALID_OAUTH_CODE" -> InvalidOAuthCode
            "PKCE_VERIFICATION_FAILED" -> PkceVerificationFailed
            "DEVICE_LIMIT_EXCEEDED" -> DeviceLimitExceeded
            "TOKEN_REUSE_DETECTED" -> TokenReuseDetected
            "CLIENT_UPGRADE_REQUIRED" -> ClientUpgradeRequired(minVersion)
            "AUTH_REQUIRED" -> AuthRequired
            "INVALID_REFRESH_TOKEN" -> InvalidRefreshToken
            "DEVICE_NOT_FOUND" -> DeviceNotFound
            "MEMBERSHIP_NOT_FOUND" -> MembershipNotFound
            "MEMBERSHIP_INACTIVE" -> MembershipInactive
            "SUBSCRIPTION_NOT_FOUND" -> SubscriptionNotFound
            "SUBSCRIPTION_NO_READY_NODES" -> SubscriptionNoReadyNodes
            "INVALID_REQUEST" -> InvalidRequest
            "RATE_LIMITED" -> RateLimited
            "ACCOUNT_DISABLED" -> AccountDisabled
            else -> when (httpStatus) {
                401 -> AuthRequired
                403 -> AccountDisabled
                426 -> ClientUpgradeRequired(minVersion)
                429 -> RateLimited
                else -> HttpError(httpStatus)
            }
        }
    }
}
