package link.aurelixes.android.core.shared

import java.util.Locale

/**
 * Parses standard `Subscription-Userinfo` headers:
 * e.g. `upload=1234; download=5678; total=100000000000; expire=1767225600`
 */
object SubscriptionUserInfoParser {
    fun parse(headerValue: String?): SubscriptionUserInfo? {
        if (headerValue.isNullOrBlank()) return null
        var upload = 0L
        var download = 0L
        var total = 0L
        var expire: Long? = null
        var matchedAny = false

        headerValue.split(';').forEach { segment ->
            val parts = segment.trim().split('=', limit = 2)
            if (parts.size != 2) return@forEach
            val key = parts[0].trim().lowercase(Locale.US)
            val value = parts[1].trim().toLongOrNull() ?: return@forEach
            when (key) {
                "upload" -> {
                    upload = value.coerceAtLeast(0L)
                    matchedAny = true
                }
                "download" -> {
                    download = value.coerceAtLeast(0L)
                    matchedAny = true
                }
                "total" -> {
                    total = value.coerceAtLeast(0L)
                    matchedAny = true
                }
                "expire" -> {
                    expire = if (value > 0L) value else null
                    matchedAny = true
                }
            }
        }
        return if (matchedAny) {
            SubscriptionUserInfo(
                uploadBytes = upload,
                downloadBytes = download,
                totalBytes = total,
                expireEpochSeconds = expire,
            )
        } else {
            null
        }
    }
}

object ByteFormatter {
    private const val KB = 1_000.0
    private const val MB = 1_000_000.0
    private const val GB = 1_000_000_000.0
    private const val TB = 1_000_000_000_000.0

    fun formatDecimalBytes(bytes: Long): String {
        val value = bytes.coerceAtLeast(0L).toDouble()
        return when {
            value >= TB -> String.format(Locale.US, "%.2f TB", value / TB)
            value >= GB -> String.format(Locale.US, "%.2f GB", value / GB)
            value >= MB -> String.format(Locale.US, "%.1f MB", value / MB)
            value >= KB -> String.format(Locale.US, "%.0f KB", value / KB)
            else -> "$bytes B"
        }
    }
}
