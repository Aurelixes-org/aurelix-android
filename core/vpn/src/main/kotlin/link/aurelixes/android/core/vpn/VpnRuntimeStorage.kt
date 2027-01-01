package link.aurelixes.android.core.vpn

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages disk-backed runtime artifacts shared between the main process and the `:bg`
 * [AurelixVpnService] process (`cache.db`, `command.sock`, `active_config.json`, version marker).
 *
 * All writes are atomic (`.tmp` + `flush` + `fd.sync` + `renameTo`) so unexpected process kills
 * or in-place APK upgrades never leave truncated configs or corrupt markers behind.
 */
object VpnRuntimeStorage {
    const val LIBBOX_DIR_NAME = "libbox"
    const val WORKING_DIR_NAME = "working"
    const val TEMP_DIR_NAME = "libbox-tmp"
    const val CACHE_DB_FILE_NAME = "cache.db"
    const val COMMAND_SOCK_FILE_NAME = "command.sock"
    const val ACTIVE_CONFIG_FILE_NAME = "active_config.json"
    const val VERSION_MARKER_FILE_NAME = "app_version_code"

    private val tempFileCounter = AtomicLong(0L)

    fun libboxDir(filesDir: File): File = File(filesDir, LIBBOX_DIR_NAME)

    fun workingDir(filesDir: File): File = File(libboxDir(filesDir), WORKING_DIR_NAME)

    fun tempDir(cacheDir: File): File = File(cacheDir, TEMP_DIR_NAME)

    fun cacheDbFile(filesDir: File): File = File(libboxDir(filesDir), CACHE_DB_FILE_NAME)

    fun commandSocketFile(filesDir: File): File = File(libboxDir(filesDir), COMMAND_SOCK_FILE_NAME)

    fun activeConfigFile(filesDir: File): File = File(libboxDir(filesDir), ACTIVE_CONFIG_FILE_NAME)

    fun versionMarkerFile(filesDir: File): File = File(libboxDir(filesDir), VERSION_MARKER_FILE_NAME)

    /**
     * Resolves the installed APK's `versionCode` without depending on `:app`'s `BuildConfig`.
     */
    fun resolveCurrentVersionCode(context: Context): Long = runCatching {
        val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
    }.getOrDefault(0L)

    /**
     * Detects cross-version in-place APK upgrades and cleans potentially incompatible runtime
     * artifacts (`cache.db`, `command.sock`, `active_config.json`, `libbox-tmp/`) while leaving
     * user credentials, cached subscription profiles, and custom rules untouched.
     *
     * @return `true` if a version upgrade / first migration ran and stale artifacts were cleaned.
     */
    @Synchronized
    fun migrateIfAppVersionChanged(
        filesDir: File,
        cacheDir: File,
        currentVersionCode: Long,
    ): Boolean {
        if (currentVersionCode <= 0L) return false
        val baseDir = libboxDir(filesDir).apply { mkdirs() }
        val marker = File(baseDir, VERSION_MARKER_FILE_NAME)
        val storedVersion = runCatching {
            if (marker.exists()) marker.readText(Charsets.UTF_8).trim().toLongOrNull() else null
        }.getOrNull()

        if (storedVersion == currentVersionCode) {
            return false
        }

        deleteCacheDb(filesDir)
        runCatching { commandSocketFile(filesDir).delete() }
        runCatching { activeConfigFile(filesDir).delete() }
        runCatching {
            val tmp = tempDir(cacheDir)
            if (tmp.exists()) {
                tmp.listFiles()?.forEach { it.deleteRecursively() }
            }
        }
        runCatching {
            writeTextAtomically(marker, currentVersionCode.toString())
        }
        return true
    }

    /**
     * Removes `cache.db` (and any sidecar files) for upgrade cleanup or corrupted-cache recovery.
     */
    @Synchronized
    fun deleteCacheDb(filesDir: File): Boolean {
        val baseDir = libboxDir(filesDir)
        if (!baseDir.exists()) return false
        var deletedAny = false
        baseDir.listFiles()?.forEach { file ->
            if (file.name == CACHE_DB_FILE_NAME || file.name.startsWith("$CACHE_DB_FILE_NAME.")) {
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    deletedAny = true
                }
            }
        }
        return deletedAny
    }

    /**
     * Atomically writes the effective sing-box JSON to disk so cross-process `ACTION_START`
     * intents only transfer a compact file path instead of a potentially large Binder extra.
     */
    fun writeActiveConfig(filesDir: File, configJson: String): File {
        val target = activeConfigFile(filesDir)
        writeTextAtomically(target, configJson)
        return target
    }

    fun readActiveConfig(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun writeTextAtomically(target: File, content: String) {
        writeBytesAtomically(target, content.toByteArray(Charsets.UTF_8))
    }

    fun writeBytesAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        parent?.mkdirs()
        val tmp = File(parent ?: File("."), "${target.name}.tmp.${tempFileCounter.incrementAndGet()}")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                if (target.exists()) {
                    target.delete()
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (err: Throwable) {
            runCatching { tmp.delete() }
            throw err
        }
    }
}
