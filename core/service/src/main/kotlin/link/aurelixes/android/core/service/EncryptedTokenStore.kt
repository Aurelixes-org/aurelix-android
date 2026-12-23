package link.aurelixes.android.core.service

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Abstraction for storing sensitive credentials, persisted device identifiers,
 * and lightweight client preferences.
 *
 * Production implementations MUST back sensitive fields with Android Keystore
 * (Tink AES-256-GCM), never plaintext SharedPreferences.
 */
interface EncryptedTokenStore {
    fun readTokens(): AuthTokens?
    fun saveTokens(tokens: AuthTokens)
    fun clearTokens()

    fun readPersistedDeviceId(): String?
    fun savePersistedDeviceId(deviceId: String)

    fun readSelectedMembershipId(): String?
    fun saveSelectedMembershipId(membershipId: String?)

    fun readPreferredLanguageTag(): String?
    fun savePreferredLanguageTag(tag: String?)

    fun readThemeModeName(): String?
    fun saveThemeModeName(modeName: String?)

    fun readBypassPackages(): Set<String>
    fun saveBypassPackages(packages: Set<String>)
}

@Serializable
private data class StoredTokensPayload(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
    val expiresAtIso: String = "",
)

/**
 * Android Keystore + Tink AES-256-GCM backed [EncryptedTokenStore].
 */
class TinkEncryptedTokenStore(
    context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : EncryptedTokenStore {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_DATA_FILE, Context.MODE_PRIVATE)

    private val aead: Aead by lazy {
        AeadConfig.register()
        val keysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, KEYSET_NAME, PREFS_KEYSET_FILE)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
        keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun readTokens(): AuthTokens? {
        val raw = readEncrypted(KEY_TOKENS) ?: return null
        val payload = runCatching {
            json.decodeFromString(StoredTokensPayload.serializer(), raw)
        }.getOrNull() ?: return null
        return AuthTokens(
            accessToken = payload.accessToken,
            refreshToken = payload.refreshToken,
            expiresAtEpochMs = payload.expiresAtEpochMs,
            expiresAtIso = payload.expiresAtIso,
        )
    }

    override fun saveTokens(tokens: AuthTokens) {
        val serialized = json.encodeToString(
            StoredTokensPayload.serializer(),
            StoredTokensPayload(
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken,
                expiresAtEpochMs = tokens.expiresAtEpochMs,
                expiresAtIso = tokens.expiresAtIso,
            ),
        )
        writeEncrypted(KEY_TOKENS, serialized)
    }

    override fun clearTokens() {
        prefs.edit().remove(KEY_TOKENS).apply()
    }

    override fun readPersistedDeviceId(): String? = readEncrypted(KEY_DEVICE_ID)

    override fun savePersistedDeviceId(deviceId: String) {
        writeEncrypted(KEY_DEVICE_ID, deviceId)
    }

    override fun readSelectedMembershipId(): String? = readEncrypted(KEY_MEMBERSHIP_ID)

    override fun saveSelectedMembershipId(membershipId: String?) {
        if (membershipId.isNullOrBlank()) {
            prefs.edit().remove(KEY_MEMBERSHIP_ID).apply()
        } else {
            writeEncrypted(KEY_MEMBERSHIP_ID, membershipId)
        }
    }

    override fun readPreferredLanguageTag(): String? = prefs.getString(KEY_LANGUAGE_TAG, null)

    override fun savePreferredLanguageTag(tag: String?) {
        prefs.edit().apply {
            if (tag.isNullOrBlank()) remove(KEY_LANGUAGE_TAG) else putString(KEY_LANGUAGE_TAG, tag)
        }.apply()
    }

    override fun readThemeModeName(): String? = prefs.getString(KEY_THEME_MODE, null)

    override fun saveThemeModeName(modeName: String?) {
        prefs.edit().apply {
            if (modeName.isNullOrBlank()) remove(KEY_THEME_MODE) else putString(KEY_THEME_MODE, modeName)
        }.apply()
    }

    override fun readBypassPackages(): Set<String> =
        prefs.getStringSet(KEY_BYPASS_PACKAGES, emptySet())?.toSet().orEmpty()

    override fun saveBypassPackages(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_BYPASS_PACKAGES, packages.toSet()).apply()
    }

    private fun writeEncrypted(key: String, plaintext: String) {
        val ciphertext = aead.encrypt(
            plaintext.toByteArray(Charsets.UTF_8),
            key.toByteArray(Charsets.UTF_8),
        )
        val encoded = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        prefs.edit().putString(key, encoded).apply()
    }

    private fun readEncrypted(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return runCatching {
            val ciphertext = Base64.decode(encoded, Base64.NO_WRAP)
            val plaintext = aead.decrypt(ciphertext, key.toByteArray(Charsets.UTF_8))
            String(plaintext, Charsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        const val KEYSET_NAME = "aurelix_tink_keyset"
        const val PREFS_KEYSET_FILE = "aurelix_tink_keyset_prefs"
        const val PREFS_DATA_FILE = "aurelix_secure_store"
        const val MASTER_KEY_URI = "android-keystore://aurelix_android_master_key"

        const val KEY_TOKENS = "auth_tokens"
        const val KEY_DEVICE_ID = "persisted_device_uuid"
        const val KEY_MEMBERSHIP_ID = "selected_membership_id"
        const val KEY_LANGUAGE_TAG = "preferred_language_tag"
        const val KEY_THEME_MODE = "preferred_theme_mode"
        const val KEY_BYPASS_PACKAGES = "bypass_packages"
    }
}

/**
 * Ephemeral in-memory implementation used for unit tests and offline previews.
 */
class InMemoryTokenStore : EncryptedTokenStore {
    @Volatile
    private var tokens: AuthTokens? = null

    @Volatile
    private var deviceId: String? = null

    @Volatile
    private var selectedMembershipId: String? = null

    @Volatile
    private var preferredLanguageTag: String? = null

    @Volatile
    private var themeModeName: String? = null

    @Volatile
    private var bypassPackages: Set<String> = emptySet()

    override fun readTokens(): AuthTokens? = tokens

    override fun saveTokens(tokens: AuthTokens) {
        this.tokens = tokens
    }

    override fun clearTokens() {
        tokens = null
    }

    override fun readPersistedDeviceId(): String? = deviceId

    override fun savePersistedDeviceId(deviceId: String) {
        this.deviceId = deviceId
    }

    override fun readSelectedMembershipId(): String? = selectedMembershipId

    override fun saveSelectedMembershipId(membershipId: String?) {
        selectedMembershipId = membershipId
    }

    override fun readPreferredLanguageTag(): String? = preferredLanguageTag

    override fun savePreferredLanguageTag(tag: String?) {
        preferredLanguageTag = tag
    }

    override fun readThemeModeName(): String? = themeModeName

    override fun saveThemeModeName(modeName: String?) {
        themeModeName = modeName
    }

    override fun readBypassPackages(): Set<String> = bypassPackages

    override fun saveBypassPackages(packages: Set<String>) {
        bypassPackages = packages.toSet()
    }
}
