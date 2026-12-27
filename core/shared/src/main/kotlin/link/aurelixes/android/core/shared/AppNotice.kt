package link.aurelixes.android.core.shared

/**
 * Typed domain notices and errors.
 *
 * All user-facing copy MUST be resolved in the presentation layer via Android string
 * resources (`values/strings.xml` and `values-zh-rCN/strings.xml`), never hardcoded here.
 */
sealed interface AppNotice {
    // Authentication & OAuth
    data object AuthRequired : AppNotice
    data object InvalidCredentials : AppNotice
    data object InvalidOAuthCode : AppNotice
    data object PkceVerificationFailed : AppNotice
    data object OAuthStateMismatch : AppNotice
    data object InvalidRefreshToken : AppNotice
    data object TokenReuseDetected : AppNotice
    data object AccountDisabled : AppNotice
    data class ClientUpgradeRequired(val minVersion: String? = null) : AppNotice

    // Devices & Memberships & Subscriptions
    data object DeviceLimitExceeded : AppNotice
    data object DeviceNotFound : AppNotice
    data object MembershipNotFound : AppNotice
    data object MembershipInactive : AppNotice
    data object SubscriptionNotFound : AppNotice
    data object SubscriptionNoReadyNodes : AppNotice
    data object SubscriptionEmpty : AppNotice

    // Transport & General
    data object InvalidRequest : AppNotice
    data object RateLimited : AppNotice
    data object NetworkUnavailable : AppNotice
    data class ServerError(val httpStatus: Int) : AppNotice

    // VPN Engine
    data object VpnPermissionDenied : AppNotice
    data object KernelBinaryMissing : AppNotice
    data class KernelStartFailed(val detailCode: String? = null) : AppNotice
    data class ConfigValidationFailed(val reasonCode: String) : AppNotice
    data object ConnectRequiredForLatencyTest : AppNotice

    // Positive feedback & Updates
    data class ProfileRefreshed(val nodeCount: Int) : AppNotice
    data object ProfileUnchanged : AppNotice
    data object SignedInPlaceholder : AppNotice
    data object SignedOut : AppNotice
    data object DeviceRemoved : AppNotice
    data class UpdateAvailable(val version: String) : AppNotice
    data object UpdateUpToDate : AppNotice
    data object UpdateChecksumMismatch : AppNotice
    data object UpdateFailed : AppNotice

    // Quick Rules
    data class CustomRuleApplied(
        val value: String,
        val action: CustomRuleAction,
    ) : AppNotice
    data object CustomRulesCleared : AppNotice
}
