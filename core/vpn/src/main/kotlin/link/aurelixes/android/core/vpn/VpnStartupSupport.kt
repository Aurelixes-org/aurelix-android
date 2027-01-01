package link.aurelixes.android.core.vpn

/**
 * Pure-Kotlin retry helper for transient cold-boot / post-permission-grant `openTun` failures
 * (e.g., `VpnService.prepare()` or `Builder.establish()` returning null briefly right after boot
 * or right after user consent on some Android OEM ROMs).
 */
object VpnTunRetryPolicy {
    val DEFAULT_RETRY_DELAYS_MS: LongArray = longArrayOf(150L, 350L, 700L)

    inline fun <T> retryUntilNonNull(
        retryDelaysMs: LongArray = DEFAULT_RETRY_DELAYS_MS,
        sleep: (Long) -> Unit = Thread::sleep,
        onRetry: (attempt: Int, delayMs: Long) -> Unit = { _, _ -> },
        attemptBlock: (attempt: Int) -> T?,
    ): T? {
        attemptBlock(0)?.let { return it }
        for (i in retryDelaysMs.indices) {
            val delayMs = retryDelaysMs[i]
            val nextAttempt = i + 1
            onRetry(nextAttempt, delayMs)
            sleep(delayMs)
            attemptBlock(nextAttempt)?.let { return it }
        }
        return null
    }
}

/**
 * Pure-Kotlin broadcast acceptance filter correlating `ACTION_STATE_CHANGED` broadcasts with
 * the main process's pending connect request ID so stale `STOPPED`/`FAILED` or `ACTION_QUERY_STATE`
 * broadcasts never clobber a newly initiated VPN connection.
 */
object VpnStateBroadcastFilter {

    fun shouldAccept(
        pendingStartRequestId: Long,
        incomingRequestId: Long,
        incomingState: String,
        isQueryReply: Boolean,
    ): Boolean {
        if (pendingStartRequestId <= 0L) {
            return true
        }
        // Ignore stale query replies (e.g., from Quick Settings Tile) reporting STOPPED/FAILED
        // while the main UI is actively waiting for a newer start request.
        if (isQueryReply &&
            incomingRequestId != pendingStartRequestId &&
            (incomingState == VpnIpcContract.STATE_STOPPED || incomingState == VpnIpcContract.STATE_FAILED)
        ) {
            return false
        }
        // Ignore broadcasts explicitly tagged with an older request ID.
        if (incomingRequestId > 0L && incomingRequestId < pendingStartRequestId) {
            return false
        }
        return true
    }
}
