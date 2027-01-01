package link.aurelixes.android.core.vpn

/**
 * Cross-process Intent actions and extras shared between the main UI process
 * and the isolated `:bg` [AurelixVpnService] process.
 */
object VpnIpcContract {
    const val ACTION_START = "link.aurelixes.android.action.VPN_START"
    const val ACTION_RELOAD = "link.aurelixes.android.action.VPN_RELOAD"
    const val ACTION_STOP = "link.aurelixes.android.action.VPN_STOP"
    const val ACTION_SELECT_NODE = "link.aurelixes.android.action.VPN_SELECT_NODE"
    const val ACTION_URL_TEST = "link.aurelixes.android.action.VPN_URL_TEST"
    const val ACTION_QUERY_STATE = "link.aurelixes.android.action.VPN_QUERY_STATE"
    const val ACTION_BIND_MONITOR = "link.aurelixes.android.action.VPN_BIND_MONITOR"

    const val ACTION_STATE_CHANGED = "link.aurelixes.android.broadcast.VPN_STATE_CHANGED"
    const val ACTION_LATENCY_RESULT = "link.aurelixes.android.broadcast.VPN_LATENCY_RESULT"

    const val EXTRA_CONFIG_JSON = "extra_config_json"
    const val EXTRA_CONFIG_PATH = "extra_config_path"
    const val EXTRA_REQUEST_ID = "extra_request_id"
    const val EXTRA_IS_QUERY_REPLY = "extra_is_query_reply"
    const val EXTRA_ROUTING_MODE = "extra_routing_mode"

    const val MSG_QUERY_STATE = 1
    const val EXTRA_SELECTED_NODE = "extra_selected_node"
    const val EXTRA_BYPASS_PACKAGES = "extra_bypass_packages"
    const val EXTRA_GROUP_TAG = "extra_group_tag"
    const val EXTRA_STATE = "extra_state"
    const val EXTRA_CONNECTED_AT_MS = "extra_connected_at_ms"
    const val EXTRA_ERROR_CODE = "extra_error_code"
    const val EXTRA_LATENCY_MAP_JSON = "extra_latency_map_json"

    const val EXTRA_NOTIFICATION_TITLE = "extra_notification_title"
    const val EXTRA_NOTIFICATION_CONNECTED_TEXT = "extra_notification_connected_text"
    const val EXTRA_NOTIFICATION_DISCONNECT_TEXT = "extra_notification_disconnect_text"

    const val STATE_STOPPED = "stopped"
    const val STATE_STARTING = "starting"
    const val STATE_CONNECTED = "connected"
    const val STATE_RECONNECTING = "reconnecting"
    const val STATE_STOPPING = "stopping"
    const val STATE_FAILED = "failed"
}
