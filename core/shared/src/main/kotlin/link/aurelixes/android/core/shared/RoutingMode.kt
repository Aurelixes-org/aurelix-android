package link.aurelixes.android.core.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * High-level traffic routing modes supported by Aurelix for Android.
 */
@Serializable
enum class RoutingMode(val wireValue: String) {
    @SerialName("rule")
    RULE("rule"),

    @SerialName("global")
    GLOBAL("global"),

    @SerialName("direct")
    DIRECT("direct"),
    ;

    companion object {
        fun fromWireValue(value: String?): RoutingMode =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: RULE
    }
}
