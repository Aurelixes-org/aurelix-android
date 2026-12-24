package link.aurelixes.android.core.vpn

import android.content.Context
import java.io.File

/**
 * Extracts bundled binary `.srs` rule-sets from `assets/rulesets/` into `filesDir/rulesets/`
 * so `sing-box` loads `geosite-cn` and `geoip-cn` locally with zero external GitHub fetches.
 */
object RuleSetAssetExtractor {
    private val bundledRuleSets = mapOf(
        "geosite-cn" to "rulesets/geosite-cn.srs",
        "geoip-cn" to "rulesets/geoip-cn.srs",
    )

    fun ensureExtracted(context: Context): Map<String, String> {
        val targetDir = File(context.filesDir, "rulesets").apply { mkdirs() }
        val resolved = LinkedHashMap<String, String>()
        for ((tag, assetPath) in bundledRuleSets) {
            val outFile = File(targetDir, "$tag.srs")
            val copied = runCatching {
                context.assets.open(assetPath).use { input ->
                    val bytes = input.readBytes()
                    if (!outFile.exists() || outFile.length() != bytes.size.toLong()) {
                        outFile.writeBytes(bytes)
                    }
                }
                outFile.exists() && outFile.length() > 0L
            }.getOrDefault(false)
            if (copied) {
                resolved[tag] = outFile.absolutePath
            }
        }
        return resolved
    }
}
