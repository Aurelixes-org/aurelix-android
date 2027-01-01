package link.aurelixes.android.core.vpn

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Extracts bundled binary `.srs` rule-sets from `assets/rulesets/` into `filesDir/rulesets/`
 * so `sing-box` loads `geosite-cn` and `geoip-cn` locally with zero external GitHub fetches.
 *
 * Uses atomic writes (`.tmp` + `renameTo`), tracks the installed APK `versionCode`, verifies
 * SHA-256 content hashes on refresh, and removes stale `.srs` files left by older releases.
 */
object RuleSetAssetExtractor {
    private const val VERSION_MARKER_FILE = ".version_code"

    private val bundledRuleSets = mapOf(
        "geosite-cn" to "rulesets/geosite-cn.srs",
        "geoip-cn" to "rulesets/geoip-cn.srs",
    )

    @Volatile
    private var cachedVersionCode: Long = -1L

    @Volatile
    private var cachedPaths: Map<String, String>? = null

    @Synchronized
    fun ensureExtracted(
        context: Context,
        forceRefresh: Boolean = false,
    ): Map<String, String> {
        val currentVersionCode = VpnRuntimeStorage.resolveCurrentVersionCode(context)
        if (!forceRefresh && cachedVersionCode == currentVersionCode) {
            cachedPaths?.let { cached ->
                if (
                    cached.size == bundledRuleSets.size &&
                    cached.values.all { path -> File(path).let { it.exists() && it.length() > 0L } }
                ) {
                    return cached
                }
            }
        }

        val targetDir = File(context.filesDir, "rulesets").apply { mkdirs() }
        val markerFile = File(targetDir, VERSION_MARKER_FILE)
        val storedVersionCode = runCatching {
            if (markerFile.exists()) markerFile.readText(Charsets.UTF_8).trim().toLongOrNull() else null
        }.getOrNull()
        val needsFullVerify = forceRefresh ||
            (currentVersionCode > 0L && storedVersionCode != currentVersionCode)

        val expectedFileNames = bundledRuleSets.keys.mapTo(HashSet()) { "$it.srs" }
        if (needsFullVerify) {
            targetDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".srs") && file.name !in expectedFileNames) {
                    runCatching { file.delete() }
                }
            }
        }

        val resolved = LinkedHashMap<String, String>()
        for ((tag, assetPath) in bundledRuleSets) {
            val outFile = File(targetDir, "$tag.srs")
            val ready = if (!needsFullVerify && outFile.isFile && outFile.length() > 0L) {
                true
            } else {
                extractAssetAtomically(context = context, assetPath = assetPath, outFile = outFile)
            }
            if (ready) {
                resolved[tag] = outFile.absolutePath
            }
        }

        if (resolved.size == bundledRuleSets.size) {
            if (currentVersionCode > 0L && storedVersionCode != currentVersionCode) {
                runCatching {
                    VpnRuntimeStorage.writeTextAtomically(markerFile, currentVersionCode.toString())
                }
            }
            cachedVersionCode = currentVersionCode
            cachedPaths = resolved
        } else {
            cachedPaths = null
        }
        return resolved
    }

    private fun extractAssetAtomically(
        context: Context,
        assetPath: String,
        outFile: File,
    ): Boolean = runCatching {
        val assetBytes = context.assets.open(assetPath).use { it.readBytes() }
        val shouldWrite = if (!outFile.isFile || outFile.length() != assetBytes.size.toLong()) {
            true
        } else {
            val existingHash = sha256(outFile.readBytes())
            val assetHash = sha256(assetBytes)
            !existingHash.contentEquals(assetHash)
        }
        if (shouldWrite) {
            VpnRuntimeStorage.writeBytesAtomically(outFile, assetBytes)
        }
        outFile.isFile && outFile.length() > 0L
    }.getOrDefault(false)

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)
}
