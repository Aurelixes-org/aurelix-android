package link.aurelixes.android.core.vpn

/**
 * Abstraction over the native sing-box `libbox.aar` runtime.
 *
 * Kept behind an interface so the project compiles and unit tests run even when
 * `core/vpn/libs/libbox.aar` has not yet been built locally.
 */
interface LibboxBridge {
    val isBinaryAvailable: Boolean

    suspend fun start(configJson: String): Result<Unit>
    suspend fun stop(): Result<Unit>
    suspend fun selectOutbound(groupTag: String, outboundTag: String): Result<Unit>
}

/**
 * Placeholder bridge used before the native `libbox.aar` TUN/PlatformInterface wiring is connected.
 */
class StubLibboxBridge(
    override val isBinaryAvailable: Boolean = BuildConfig.HAS_LIBBOX_AAR,
) : LibboxBridge {
    @Volatile
    var lastStartedConfigJson: String? = null
        private set

    @Volatile
    var lastSelectedOutbound: Pair<String, String>? = null
        private set

    override suspend fun start(configJson: String): Result<Unit> {
        lastStartedConfigJson = configJson
        return Result.success(Unit)
    }

    override suspend fun stop(): Result<Unit> {
        lastStartedConfigJson = null
        return Result.success(Unit)
    }

    override suspend fun selectOutbound(groupTag: String, outboundTag: String): Result<Unit> {
        lastSelectedOutbound = groupTag to outboundTag
        return Result.success(Unit)
    }
}
