package link.aurelixes.android.core.vpn

import android.util.Log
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
    private val flagFile: File = defaultVerboseFlagFile(logFile),
) {
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    val isVerboseLoggingEnabled: Boolean
        get() = flagFile.exists()

    @Synchronized
    fun setVerboseLoggingEnabled(enabled: Boolean) {
        runCatching {
            if (enabled) {
                flagFile.parentFile?.mkdirs()
                if (!flagFile.exists()) {
                    flagFile.writeText("1", Charsets.UTF_8)
                }
            } else {
                if (flagFile.exists()) {
                    flagFile.delete()
                }
            }
        }
    }

    @Synchronized
    fun append(tag: String, message: String) {
        appendAll(tag, listOf(message))
    }

    @Synchronized
    fun appendAll(tag: String, messages: List<String>) {
        if (!isVerboseLoggingEnabled && tag !in ALWAYS_RECORDED_TAGS) return
        val cleaned = messages.mapNotNull { msg -> msg.trim().takeIf { it.isNotEmpty() } }
        if (cleaned.isEmpty()) return
        runCatching {
            logFile.parentFile?.mkdirs()
            val ts = LocalTime.now().format(timeFormatter)
            val payload = buildString {
                cleaned.forEach { clean ->
                    if (isVerboseLoggingEnabled) {
                        runCatching { Log.i("AurelixDiag", "[$tag] $clean") }
                    }
                    append(ts).append(" [").append(tag).append("] ").append(clean).append('\n')
                }
            }
            if (logFile.exists() && logFile.length() > MAX_FILE_BYTES) {
                val tail = logFile.readLines(Charsets.UTF_8).takeLast(MAX_LINES / 2)
                logFile.writeText(tail.joinToString("\n") + "\n", Charsets.UTF_8)
            }
            logFile.appendText(payload, Charsets.UTF_8)
        }
    }

    @Synchronized
    fun readLines(): List<String> = runCatching {
        val baseLines = if (!logFile.exists()) {
            emptyList()
        } else {
            logFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }.takeLast(MAX_LINES)
        }
        val crashLines = readNativeCrashReports()
        if (crashLines.isEmpty()) baseLines else (baseLines + crashLines).takeLast(MAX_LINES)
    }.getOrDefault(emptyList())

    private fun readNativeCrashReports(): List<String> {
        val libboxDir = logFile.parentFile ?: return emptyList()
        val workingDir = File(libboxDir, "working")
        val candidates = mutableListOf<File>()

        workingDir.listFiles()?.filter { it.isFile && it.name.startsWith("CrashReport-") && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.firstOrNull()
            ?.let { candidates.add(it) }

        val crashDir = File(workingDir, "crash_reports")
        crashDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.lastModified() }
            ?.firstOrNull()
            ?.let { latestDir ->
                val goLog = File(latestDir, "go.log")
                if (goLog.isFile && goLog.length() > 0L) {
                    candidates.add(goLog)
                }
            }

        if (candidates.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        candidates.forEach { file ->
            runCatching {
                out.add("00:00:00 [CRASH] === ${file.parentFile?.name}/${file.name} (${file.length()} bytes) ===")
                file.readLines(Charsets.UTF_8)
                    .filter { it.isNotBlank() }
                    .take(120)
                    .forEach { line -> out.add("00:00:00 [CRASH] $line") }
            }
        }
        return out
    }

    @Synchronized
    fun clear() {
        runCatching {
            if (logFile.exists()) logFile.writeText("", Charsets.UTF_8)
        }
    }

    companion object {
        const val MAX_LINES = 2000
        private const val MAX_FILE_BYTES = 512L * 1024L
        private val ALWAYS_RECORDED_TAGS = setOf("ERR", "CRASH")

        fun defaultFile(filesDir: File): File = File(File(filesDir, "libbox"), "diagnostics.log")

        fun defaultVerboseFlagFile(logFile: File): File =
            File(logFile.parentFile ?: File("."), "debug_logging.enabled")
    }
}
