package link.aurelixes.android.core.vpn

import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Lightweight, bounded file-backed diagnostic log store shared between the `:bg`
 * [AurelixVpnService] process and the main UI process.
 *
 * Keeps at most [MAX_LINES] recent entries on disk (no live streaming or polling).
 */
class VpnDiagnosticLogStore(
    private val logFile: File,
) {
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    @Synchronized
    fun append(tag: String, message: String) {
        appendAll(tag, listOf(message))
    }

    @Synchronized
    fun appendAll(tag: String, messages: List<String>) {
        val cleaned = messages.mapNotNull { msg -> msg.trim().takeIf { it.isNotEmpty() } }
        if (cleaned.isEmpty()) return
        runCatching {
            logFile.parentFile?.mkdirs()
            val ts = LocalTime.now().format(timeFormatter)
            val lines = if (logFile.exists()) {
                logFile.readLines(Charsets.UTF_8).toMutableList()
            } else {
                mutableListOf()
            }
            cleaned.forEach { clean ->
                lines.add("$ts [$tag] $clean")
            }
            val trimmed = if (lines.size > MAX_LINES) {
                lines.takeLast(MAX_LINES)
            } else {
                lines
            }
            logFile.writeText(trimmed.joinToString("\n") + "\n", Charsets.UTF_8)
        }
    }

    @Synchronized
    fun readLines(): List<String> = runCatching {
        if (!logFile.exists()) emptyList()
        else logFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    @Synchronized
    fun clear() {
        runCatching {
            if (logFile.exists()) logFile.writeText("", Charsets.UTF_8)
        }
    }

    companion object {
        const val MAX_LINES = 200

        fun defaultFile(filesDir: File): File = File(File(filesDir, "libbox"), "diagnostics.log")
    }
}
