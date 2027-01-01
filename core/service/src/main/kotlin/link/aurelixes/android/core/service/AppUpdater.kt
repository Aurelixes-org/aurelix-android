package link.aurelixes.android.core.service

import link.aurelixes.android.core.shared.AurelixEndpoints

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@Serializable
data class ReleaseArtifactInfo(
    val url: String,
    val sha256: String,
    val size: Long = 0L,
)

@Serializable
data class ReleaseManifest(
    val version: String,
    val build: Int,
    val publishedAt: String = "",
    val notes: String = "",
    val artifacts: Map<String, ReleaseArtifactInfo> = emptyMap(),
)

data class AvailableUpdate(
    val version: String,
    val build: Int,
    val notes: String,
    val abi: String,
    val artifact: ReleaseArtifactInfo,
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val update: AvailableUpdate) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data object Failed : UpdateCheckResult
}

sealed interface UpdateDownloadResult {
    data class ReadyToInstall(val apkFile: File) : UpdateDownloadResult
    data object ChecksumMismatch : UpdateDownloadResult
    data object Failed : UpdateDownloadResult
}

/**
 * Checks `https://releases.aurelixes.com/android/latest.json`, selects the matching ABI
 * (`arm64-v8a` preferred, `universal` fallback), downloads the APK into `cacheDir/updates/`,
 * and strictly verifies its SHA-256 digest before returning the file for installation.
 */
class AppUpdater(
    private val latestJsonUrl: String = DEFAULT_LATEST_JSON_URL,
    private val client: OkHttpClient = LiveAurelixApi.defaultOkHttpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun checkForUpdate(
        currentVersionCode: Int,
        supportedAbis: List<String>,
    ): UpdateCheckResult = withContext(ioDispatcher) {
        try {
            val request = Request.Builder().url(latestJsonUrl).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext UpdateCheckResult.Failed
                val raw = response.body?.string()?.takeIf { it.isNotBlank() }
                    ?: return@withContext UpdateCheckResult.Failed
                val manifest = runCatching {
                    json.decodeFromString(ReleaseManifest.serializer(), raw)
                }.getOrNull() ?: return@withContext UpdateCheckResult.Failed

                val selected = selectUpdate(manifest, currentVersionCode, supportedAbis)
                if (selected != null) {
                    UpdateCheckResult.UpdateAvailable(selected)
                } else {
                    UpdateCheckResult.UpToDate
                }
            }
        } catch (_: IOException) {
            UpdateCheckResult.Failed
        }
    }

    suspend fun downloadAndVerify(
        update: AvailableUpdate,
        cacheDir: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): UpdateDownloadResult = withContext(ioDispatcher) {
        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "Aurelix-${update.version}-${update.abi}.apk")
        val tempFile = File(updatesDir, "${targetFile.name}.part")

        try {
            val request = Request.Builder().url(update.artifact.url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext UpdateDownloadResult.Failed
                val body = response.body ?: return@withContext UpdateDownloadResult.Failed
                val contentLength = body.contentLength().takeIf { it > 0L } ?: update.artifact.size
                val digest = MessageDigest.getInstance("SHA-256")

                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var totalRead = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            totalRead += read
                            onProgress(totalRead, contentLength)
                        }
                    }
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha256 = update.artifact.sha256.trim().lowercase()
                if (expectedSha256.length != 64 || actualSha256 != expectedSha256) {
                    tempFile.delete()
                    targetFile.delete()
                    return@withContext UpdateDownloadResult.ChecksumMismatch
                }

                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                UpdateDownloadResult.ReadyToInstall(targetFile)
            }
        } catch (_: IOException) {
            tempFile.delete()
            UpdateDownloadResult.Failed
        }
    }

    companion object {
        const val DEFAULT_LATEST_JSON_URL = AurelixEndpoints.UPDATE_MANIFEST_URL

        fun selectUpdate(
            manifest: ReleaseManifest,
            currentVersionCode: Int,
            supportedAbis: List<String>,
        ): AvailableUpdate? {
            if (manifest.build <= currentVersionCode) return null
            val preferredAbi = supportedAbis.firstOrNull { abi ->
                abi == "arm64-v8a" && manifest.artifacts.containsKey("arm64-v8a")
            } ?: if (manifest.artifacts.containsKey("universal")) {
                "universal"
            } else {
                manifest.artifacts.keys.firstOrNull()
            } ?: return null

            val artifact = manifest.artifacts[preferredAbi] ?: return null
            return AvailableUpdate(
                version = manifest.version,
                build = manifest.build,
                notes = manifest.notes,
                abi = preferredAbi,
                artifact = artifact,
            )
        }
    }
}
