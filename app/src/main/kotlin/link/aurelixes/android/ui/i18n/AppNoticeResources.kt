package link.aurelixes.android.ui.i18n

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import link.aurelixes.android.R
import link.aurelixes.android.core.shared.AppLanguage
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.AppThemeMode
import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleMatchMode
import link.aurelixes.android.core.shared.CustomRuleParseError
import link.aurelixes.android.core.shared.RoutingMode
import link.aurelixes.android.core.shared.VpnConnectionState

@Composable
fun AppNotice.localizedMessage(): String = when (this) {
    AppNotice.AuthRequired -> stringResource(R.string.notice_auth_required)
    AppNotice.InvalidCredentials -> stringResource(R.string.notice_invalid_credentials)
    AppNotice.InvalidOAuthCode -> stringResource(R.string.notice_invalid_oauth_code)
    AppNotice.PkceVerificationFailed -> stringResource(R.string.notice_pkce_failed)
    AppNotice.OAuthStateMismatch -> stringResource(R.string.notice_oauth_state_mismatch)
    AppNotice.InvalidRefreshToken -> stringResource(R.string.notice_invalid_refresh_token)
    AppNotice.TokenReuseDetected -> stringResource(R.string.notice_token_reuse_detected)
    AppNotice.AccountDisabled -> stringResource(R.string.notice_account_disabled)
    is AppNotice.ClientUpgradeRequired -> {
        val version = minVersion
        if (!version.isNullOrBlank()) {
            stringResource(R.string.notice_client_upgrade_required, version)
        } else {
            stringResource(R.string.notice_client_upgrade_required_generic)
        }
    }
    AppNotice.DeviceLimitExceeded -> stringResource(R.string.notice_device_limit_exceeded)
    AppNotice.DeviceNotFound -> stringResource(R.string.notice_device_not_found)
    AppNotice.MembershipNotFound -> stringResource(R.string.notice_membership_not_found)
    AppNotice.MembershipInactive -> stringResource(R.string.notice_membership_inactive)
    AppNotice.SubscriptionNotFound -> stringResource(R.string.notice_subscription_not_found)
    AppNotice.SubscriptionNoReadyNodes -> stringResource(R.string.notice_subscription_no_ready_nodes)
    AppNotice.SubscriptionEmpty -> stringResource(R.string.notice_subscription_empty)
    AppNotice.InvalidRequest -> stringResource(R.string.notice_invalid_request)
    AppNotice.RateLimited -> stringResource(R.string.notice_rate_limited)
    AppNotice.NetworkUnavailable -> stringResource(R.string.notice_network_unavailable)
    is AppNotice.ServerError -> stringResource(R.string.notice_server_error, httpStatus)
    AppNotice.VpnPermissionDenied -> stringResource(R.string.notice_vpn_permission_denied)
    AppNotice.KernelBinaryMissing -> stringResource(R.string.notice_kernel_binary_missing)
    is AppNotice.KernelStartFailed -> {
        val code = detailCode
        if (!code.isNullOrBlank()) {
            stringResource(R.string.notice_kernel_start_failed_detail, code)
        } else {
            stringResource(R.string.notice_kernel_start_failed)
        }
    }
    is AppNotice.ConfigValidationFailed -> stringResource(R.string.notice_config_validation_failed)
    AppNotice.ConnectRequiredForLatencyTest -> stringResource(R.string.notice_connect_required_for_latency)
    is AppNotice.ProfileRefreshed -> stringResource(R.string.notice_profile_refreshed, nodeCount)
    AppNotice.ProfileUnchanged -> stringResource(R.string.notice_profile_unchanged)
    AppNotice.SignedInPlaceholder -> stringResource(R.string.notice_signed_in_placeholder)
    AppNotice.SignedOut -> stringResource(R.string.notice_signed_out)
    AppNotice.DeviceRemoved -> stringResource(R.string.notice_device_removed)
    is AppNotice.UpdateAvailable -> stringResource(R.string.notice_update_available, version)
    AppNotice.UpdateUpToDate -> stringResource(R.string.notice_update_up_to_date)
    AppNotice.UpdateChecksumMismatch -> stringResource(R.string.notice_update_checksum_mismatch)
    AppNotice.UpdateFailed -> stringResource(R.string.notice_update_failed)
    is AppNotice.CustomRuleApplied -> stringResource(
        R.string.notice_custom_rule_applied,
        value,
        action.localizedLabel(),
    )
    AppNotice.CustomRulesCleared -> stringResource(R.string.notice_custom_rules_cleared)
}

@Composable
fun CustomRuleAction.localizedLabel(): String = when (this) {
    CustomRuleAction.DIRECT -> stringResource(R.string.rules_action_direct)
    CustomRuleAction.PROXY -> stringResource(R.string.rules_action_proxy)
    CustomRuleAction.REJECT -> stringResource(R.string.rules_action_reject)
}

@Composable
fun CustomRuleMatchMode.localizedLabel(): String = when (this) {
    CustomRuleMatchMode.AUTO -> stringResource(R.string.rules_mode_auto)
    CustomRuleMatchMode.DOMAIN_SUFFIX -> stringResource(R.string.rules_mode_domain_suffix)
    CustomRuleMatchMode.DOMAIN -> stringResource(R.string.rules_mode_domain)
    CustomRuleMatchMode.DOMAIN_KEYWORD -> stringResource(R.string.rules_mode_domain_keyword)
    CustomRuleMatchMode.IP_CIDR -> stringResource(R.string.rules_mode_ip_cidr)
}

@Composable
fun CustomRuleParseError.localizedMessage(): String = when (this) {
    CustomRuleParseError.EMPTY -> stringResource(R.string.rules_error_empty)
    CustomRuleParseError.FORBIDDEN_CHARACTERS -> stringResource(R.string.rules_error_forbidden_chars)
    CustomRuleParseError.INVALID_DOMAIN -> stringResource(R.string.rules_error_invalid_domain)
    CustomRuleParseError.INVALID_IP_OR_CIDR -> stringResource(R.string.rules_error_invalid_ip_cidr)
    CustomRuleParseError.INVALID_KEYWORD -> stringResource(R.string.rules_error_invalid_keyword)
}

@Composable
fun RoutingMode.localizedLabel(): String = when (this) {
    RoutingMode.RULE -> stringResource(R.string.routing_mode_rule)
    RoutingMode.GLOBAL -> stringResource(R.string.routing_mode_global)
    RoutingMode.DIRECT -> stringResource(R.string.routing_mode_direct)
}

@Composable
fun VpnConnectionState.localizedStatus(): String = when (this) {
    VpnConnectionState.Stopped -> stringResource(R.string.vpn_state_stopped)
    VpnConnectionState.Starting -> stringResource(R.string.vpn_state_starting)
    is VpnConnectionState.Connected -> stringResource(R.string.vpn_state_connected)
    VpnConnectionState.Reconnecting -> stringResource(R.string.vpn_state_reconnecting)
    VpnConnectionState.Stopping -> stringResource(R.string.vpn_state_stopping)
    is VpnConnectionState.Failed -> stringResource(R.string.vpn_state_failed)
}

@Composable
fun AppLanguage.localizedLabel(): String = when (this) {
    AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system)
    AppLanguage.ZH_HANS -> stringResource(R.string.settings_language_zh)
    AppLanguage.EN -> stringResource(R.string.settings_language_en)
}

@Composable
fun AppThemeMode.localizedLabel(): String = when (this) {
    AppThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
    AppThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
    AppThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
}
