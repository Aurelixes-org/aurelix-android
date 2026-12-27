package link.aurelixes.android.core.shared

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class CustomRuleMatchType(val wireLabel: String) {
    DOMAIN_SUFFIX("DOMAIN-SUFFIX"),
    DOMAIN("DOMAIN"),
    DOMAIN_KEYWORD("DOMAIN-KEYWORD"),
    IP_CIDR("IP-CIDR"),
    IP_CIDR6("IP-CIDR6"),
}

enum class CustomRuleMatchMode {
    AUTO,
    DOMAIN_SUFFIX,
    DOMAIN,
    DOMAIN_KEYWORD,
    IP_CIDR,
}

@Serializable
enum class CustomRuleAction {
    DIRECT,
    PROXY,
    REJECT,
}

@Serializable
data class CustomRule(
    val id: String,
    val matchType: CustomRuleMatchType,
    val value: String,
    val action: CustomRuleAction,
    val isEnabled: Boolean = true,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun dedupKey(): Pair<CustomRuleMatchType, String> {
        val normalized = when (matchType) {
            CustomRuleMatchType.DOMAIN_SUFFIX,
            CustomRuleMatchType.DOMAIN,
            CustomRuleMatchType.DOMAIN_KEYWORD,
            -> value.lowercase(Locale.ROOT)
            CustomRuleMatchType.IP_CIDR,
            CustomRuleMatchType.IP_CIDR6,
            -> value.lowercase(Locale.ROOT)
        }
        return matchType to normalized
    }
}

enum class CustomRuleParseError {
    EMPTY,
    FORBIDDEN_CHARACTERS,
    INVALID_DOMAIN,
    INVALID_IP_OR_CIDR,
    INVALID_KEYWORD,
}

sealed interface CustomRuleParseResult {
    data class Success(
        val matchType: CustomRuleMatchType,
        val value: String,
    ) : CustomRuleParseResult

    data class Failure(
        val error: CustomRuleParseError,
    ) : CustomRuleParseResult
}

/**
 * Pure Kotlin smart input parser and validator for Quick Rules (no Android Context dependency).
 */
object CustomRuleInputParser {

    private val forbiddenCharsRegex = Regex("""[\s,"'`\\]""")
    private val domainLabelRegex = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$""")
    private val ipv4SegmentRegex = Regex("""^\d{1,3}$""")

    fun parse(
        rawInput: String,
        mode: CustomRuleMatchMode = CustomRuleMatchMode.AUTO,
    ): CustomRuleParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.EMPTY)
        }
        if (forbiddenCharsRegex.containsMatchIn(trimmed)) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.FORBIDDEN_CHARACTERS)
        }

        if (mode == CustomRuleMatchMode.DOMAIN_KEYWORD) {
            val cleaned = stripUrlEnvelope(trimmed, preserveCidr = false)
                .trimStart('*')
                .trim('.')
                .lowercase(Locale.ROOT)
            if (cleaned.isEmpty() || forbiddenCharsRegex.containsMatchIn(cleaned) || cleaned.contains('/')) {
                return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_KEYWORD)
            }
            return CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_KEYWORD, cleaned)
        }

        val candidate = stripUrlEnvelope(trimmed, preserveCidr = true)
        if (candidate.isEmpty() || forbiddenCharsRegex.containsMatchIn(candidate)) {
            return CustomRuleParseResult.Failure(
                if (mode == CustomRuleMatchMode.IP_CIDR) {
                    CustomRuleParseError.INVALID_IP_OR_CIDR
                } else {
                    CustomRuleParseError.INVALID_DOMAIN
                },
            )
        }

        return when (mode) {
            CustomRuleMatchMode.AUTO -> parseAuto(candidate)
            CustomRuleMatchMode.IP_CIDR -> parseIpOrCidr(candidate)
                ?: CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_IP_OR_CIDR)
            CustomRuleMatchMode.DOMAIN_SUFFIX -> parseDomain(candidate, CustomRuleMatchType.DOMAIN_SUFFIX)
            CustomRuleMatchMode.DOMAIN -> parseDomain(candidate, CustomRuleMatchType.DOMAIN)
            CustomRuleMatchMode.DOMAIN_KEYWORD -> error("Handled above")
        }
    }

    private fun parseAuto(candidate: String): CustomRuleParseResult {
        parseIpOrCidr(candidate)?.let { return it }
        // If it looks like an IP/CIDR attempt (contains '/' or ':'), fail with IP error rather than domain
        if (candidate.contains('/') || candidate.contains(':')) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_IP_OR_CIDR)
        }
        return parseDomain(candidate, CustomRuleMatchType.DOMAIN_SUFFIX)
    }

    private fun stripUrlEnvelope(input: String, preserveCidr: Boolean): String {
        var s = input.trim()
        // Strip scheme if present (e.g. http://, https://, socks5://)
        val schemeIdx = s.indexOf("://")
        if (schemeIdx > 0) {
            val schemePart = s.substring(0, schemeIdx)
            if (schemePart.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
                s = s.substring(schemeIdx + 3)
            }
        }
        // Strip userinfo (user:pass@host)
        val atIdx = s.indexOf('@')
        val slashBeforeAt = s.indexOf('/')
        if (atIdx >= 0 && (slashBeforeAt < 0 || atIdx < slashBeforeAt)) {
            s = s.substring(atIdx + 1)
        }
        // Strip query and fragment
        val qIdx = s.indexOfAny(charArrayOf('?', '#'))
        if (qIdx >= 0) {
            s = s.substring(0, qIdx)
        }

        // Handle bracketed IPv6 like [2001:db8::1]:443 or [2001:db8::1]/64
        if (s.startsWith("[")) {
            val closeBracket = s.indexOf(']')
            if (closeBracket > 1) {
                val ipv6Host = s.substring(1, closeBracket)
                val remainder = s.substring(closeBracket + 1)
                return if (preserveCidr && remainder.startsWith("/")) {
                    val prefixToken = remainder.substring(1).substringBefore('/')
                    if (prefixToken.all { it.isDigit() } && prefixToken.isNotEmpty()) {
                        "$ipv6Host/$prefixToken"
                    } else {
                        ipv6Host
                    }
                } else {
                    ipv6Host
                }
            }
        }

        // Handle path vs CIDR /prefix
        val slashIdx = s.indexOf('/')
        if (slashIdx >= 0) {
            val hostPart = s.substring(0, slashIdx)
            val afterSlash = s.substring(slashIdx + 1)
            val isCidrSuffix = preserveCidr &&
                afterSlash.isNotEmpty() &&
                !afterSlash.contains('/') &&
                afterSlash.all { it.isDigit() } &&
                (isValidIpv4(hostPart) || isValidIpv6(hostPart))
            s = if (isCidrSuffix) {
                "$hostPart/$afterSlash"
            } else {
                hostPart
            }
        }

        // Strip :port for IPv4 or domain (single colon only; IPv6 has >= 2 colons)
        val firstColon = s.indexOf(':')
        val lastColon = s.lastIndexOf(':')
        if (firstColon > 0 && firstColon == lastColon) {
            val portPart = s.substring(firstColon + 1)
            if (portPart.isEmpty() || portPart.all { it.isDigit() }) {
                s = s.substring(0, firstColon)
            }
        }

        return s
    }

    private fun parseIpOrCidr(candidate: String): CustomRuleParseResult.Success? {
        val slashIdx = candidate.indexOf('/')
        if (slashIdx >= 0) {
            if (candidate.indexOf('/', slashIdx + 1) >= 0) return null
            val ipPart = candidate.substring(0, slashIdx)
            val prefixStr = candidate.substring(slashIdx + 1)
            val prefix = prefixStr.toIntOrNull() ?: return null
            return when {
                isValidIpv4(ipPart) && prefix in 0..32 -> {
                    val normalizedIp = normalizeIpv4(ipPart) ?: return null
                    CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR, "$normalizedIp/$prefix")
                }
                isValidIpv6(ipPart) && prefix in 0..128 -> {
                    CustomRuleParseResult.Success(
                        CustomRuleMatchType.IP_CIDR6,
                        "${ipPart.lowercase(Locale.ROOT)}/$prefix",
                    )
                }
                else -> null
            }
        }

        if (isValidIpv4(candidate)) {
            val normalizedIp = normalizeIpv4(candidate) ?: return null
            return CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR, "$normalizedIp/32")
        }
        if (isValidIpv6(candidate)) {
            return CustomRuleParseResult.Success(
                CustomRuleMatchType.IP_CIDR6,
                "${candidate.lowercase(Locale.ROOT)}/128",
            )
        }
        return null
    }

    private fun parseDomain(
        candidate: String,
        targetType: CustomRuleMatchType,
    ): CustomRuleParseResult {
        var normalized = candidate.lowercase(Locale.ROOT)
        if (normalized.startsWith("*.")) {
            normalized = normalized.removePrefix("*.")
        }
        normalized = normalized.trim('.')

        if (normalized.isEmpty() || normalized.length > 253 || !normalized.contains('.')) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_DOMAIN)
        }
        if (normalized.contains('*') || normalized.contains('/') || normalized.contains(':')) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_DOMAIN)
        }

        val labels = normalized.split('.')
        if (labels.size < 2) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_DOMAIN)
        }
        if (labels.any { !domainLabelRegex.matches(it) }) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_DOMAIN)
        }
        // TLD cannot be all-numeric (prevents misclassifying e.g. 999.1.1.1 as a domain)
        val tld = labels.last()
        if (tld.length < 2 || tld.all { it.isDigit() }) {
            return CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_DOMAIN)
        }

        return CustomRuleParseResult.Success(targetType, normalized)
    }

    private fun isValidIpv4(value: String): Boolean = normalizeIpv4(value) != null

    private fun normalizeIpv4(value: String): String? {
        val parts = value.split('.')
        if (parts.size != 4) return null
        val nums = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (!ipv4SegmentRegex.matches(part)) return null
            val n = part.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            nums[i] = n
        }
        return nums.joinToString(".")
    }

    /**
     * Pure-Kotlin RFC 4291 IPv6 address validator (supports compressed `::` and embedded IPv4).
     */
    private fun isValidIpv6(value: String): Boolean {
        if (!value.contains(':') || value.length > 45) return false
        if (value.contains(":::")) return false

        val doubleColonParts = value.split("::")
        if (doubleColonParts.size > 2) return false

        val hasCompression = doubleColonParts.size == 2
        if (!hasCompression && value.contains('.')) {
            val allGroups = value.split(':')
            var count = 0
            for ((index, g) in allGroups.withIndex()) {
                if (index == allGroups.lastIndex) {
                    if (!isValidIpv4(g)) return false
                    count += 2
                } else {
                    if (!isHexGroup(g)) return false
                    count++
                }
            }
            return count == 8
        }

        val leftGroups = if (doubleColonParts[0].isEmpty()) emptyList() else doubleColonParts[0].split(':')
        val rightRaw = if (hasCompression && doubleColonParts[1].isNotEmpty()) {
            doubleColonParts[1].split(':')
        } else {
            emptyList()
        }

        var groupCount = 0
        for (g in leftGroups) {
            if (!isHexGroup(g)) return false
            groupCount++
        }

        for ((index, g) in rightRaw.withIndex()) {
            val isLast = index == rightRaw.lastIndex
            if (isLast && g.contains('.')) {
                if (!isValidIpv4(g)) return false
                groupCount += 2
            } else {
                if (!isHexGroup(g)) return false
                groupCount++
            }
        }

        return if (hasCompression) {
            groupCount < 8
        } else {
            groupCount == 8
        }
    }

    private fun isHexGroup(group: String): Boolean {
        if (group.isEmpty() || group.length > 4) return false
        return group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }
}
