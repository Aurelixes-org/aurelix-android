package link.aurelixes.android.core.service

import android.os.Build
import java.security.MessageDigest
import java.util.UUID

/**
 * Supplies the stable device-slot identifier (HWID) and device metadata sent to Control APIs.
 * Never used as a standalone authentication secret.
 */
interface HwidProvider {
    fun getOrCreateHwid(): String
    fun deviceMetadata(): DeviceMetadata
}

/**
 * Computes `SHA-256(persistedDeviceUUID + ":link.aurelixes.android.hwid.v1")` and persists
 * the UUID via [EncryptedTokenStore].
 */
class Sha256HwidProvider(
    private val tokenStore: EncryptedTokenStore,
    private val appVersion: String = "0.1.0",
    private val appSalt: String = DEFAULT_APP_SALT,
    private val uuidGenerator: () -> String = { UUID.randomUUID().toString() },
    private val modelProvider: () -> String = { Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android" },
    private val osVersionProvider: () -> String = { Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "unknown" },
    private val abiProvider: () -> String = { Build.SUPPORTED_ABIS?.firstOrNull().orEmpty() },
) : HwidProvider {

    @Synchronized
    override fun getOrCreateHwid(): String {
        val persistedUuid = tokenStore.readPersistedDeviceId() ?: uuidGenerator().also {
            tokenStore.savePersistedDeviceId(it)
        }
        val payload = "$persistedUuid:$appSalt"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    override fun deviceMetadata(): DeviceMetadata = DeviceMetadata(
        hwid = getOrCreateHwid(),
        platform = "android",
        osVersion = osVersionProvider().trim().take(64).ifBlank { "unknown" },
        arch = mapAbiToContractArch(abiProvider()),
        appVersion = appVersion.trim().take(64).ifBlank { "0.1.0" },
        deviceName = modelProvider().trim().take(128).ifBlank { "Android" },
    )

    companion object {
        const val DEFAULT_APP_SALT = "link.aurelixes.android.hwid.v1"

        fun mapAbiToContractArch(abi: String?): String = when (abi?.trim()?.lowercase()) {
            "arm64-v8a", "arm64" -> "arm64"
            "armeabi-v7a", "armeabi", "armv7" -> "armv7"
            "x86_64", "x86" -> "x86_64"
            else -> "arm64"
        }
    }
}
