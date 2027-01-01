package link.aurelixes.android.core.vpn

import java.io.File

object LibboxKernelFactory {
    fun create(): LibboxKernel = FallbackLibboxKernel()
}

/**
 * Compile-safe fallback used when `core/vpn/libs/libbox.aar` has not yet been built locally.
 *
 * Keeps the multi-module project, unit tests, and debug APK buildable without requiring
 * Android NDK/gomobile upfront; once `scripts/build-libbox.sh` produces `libs/libbox.aar`,
 * Gradle automatically switches to `RealLibboxKernel`.
 */
class FallbackLibboxKernel : LibboxKernel {
    override val isNativeKernelAvailable: Boolean = false

    override fun setup(baseDir: File, workingDir: File, tempDir: File) {
        baseDir.mkdirs()
        workingDir.mkdirs()
        tempDir.mkdirs()
    }

    override fun start(configJson: String, tunHost: VpnTunHost): Result<Unit> =
        Result.failure(IllegalStateException("libbox_binary_missing"))

    override fun stop() = Unit

    override fun selectOutbound(groupTag: String, outboundTag: String): Result<Unit> =
        Result.failure(IllegalStateException("libbox_binary_missing"))

    override fun urlTest(groupTag: String): Result<Map<String, Int>> =
        Result.failure(IllegalStateException("libbox_binary_missing"))

    override fun onDefaultNetworkChanged(
        interfaceName: String,
        interfaceIndex: Int,
        isExpensive: Boolean,
        isConstrained: Boolean,
    ): Boolean = false
}
