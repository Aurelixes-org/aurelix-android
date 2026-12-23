package link.aurelixes.android.core.shared

/**
 * Lifecycle state machine for the sing-box VpnService tunnel.
 *
 * ```
 * stopped -> starting -> connected -> stopping -> stopped
 *               |            |
 *               v            v
 *            failed <--- reconnecting
 * ```
 */
sealed interface VpnConnectionState {
    data object Stopped : VpnConnectionState
    data object Starting : VpnConnectionState
    data class Connected(
        val activeNodeId: String?,
        val routingMode: RoutingMode,
        val connectedAtEpochMs: Long,
    ) : VpnConnectionState

    data object Reconnecting : VpnConnectionState
    data object Stopping : VpnConnectionState
    data class Failed(val notice: AppNotice) : VpnConnectionState

    val isActive: Boolean
        get() = this is Connected || this is Reconnecting

    val isTransitioning: Boolean
        get() = this is Starting || this is Stopping || this is Reconnecting
}
