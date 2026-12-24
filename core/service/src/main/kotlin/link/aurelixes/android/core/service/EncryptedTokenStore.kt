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
import link.aurelixes.android.core.shared.AccountSummary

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

    fun readCachedAccountSummary(): AccountSummary? = null
    fun saveCachedAccountSummary(summary: AccountSummary?) = Unit

    fun readPendingOAuthSession(): OAuthPkceSession? = null
    fun savePendingOAuthSession(session: OAuthPkceSession?) = Unit

    fun readPersistedDeviceId(): String?
    fun savePersistedDeviceId(deviceId: String)

    fun readSelectedMembershipId(): String?
    fun saveSelectedMembershipId(membershipId: String?)

    fun readSelectedNodeId(): String? = null
    fun saveSelectedNodeId(nodeId: String?) = Unit

    fun readRoutingModeName(): String? = null
    fun saveRoutingModeName(modeName: String?) = Unit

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

@Serializable
private data class StoredOAuthSessionPayload(
    val state: String,
    val codeVerifier: String,
    val codeChallenge: String,
    val redirectUri: String,
)

/**
 * Android Keystore + Tink AES-256-GCM backed [EncryptedTokenStore].
 *
 * Uses synchronous `.commit()` for auth credentials, pending OAuth PKCE sessions, and device IDs
 * so swiping the app away immediately after login never drops unflushed writes.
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
        writeEncrypted(KEY_TOKENS, serialized, sync = true)
    }

    override fun clearTokens() {
        prefs.edit()
            .remove(KEY_TOKENS)
            .remove(KEY_CACHED_ACCOUNT)
            .commit()
    }

    override fun readCachedAccountSummary(): AccountSummary? {
        val raw = readEncrypted(KEY_CACHED_ACCOUNT) ?: return null
        return runCatching {
            json.decodeFromString(AccountSummary.serializer(), raw)
        }.getOrNull()
    }

    override fun saveCachedAccountSummary(summary: AccountSummary?) {
        if (summary == null) {
            prefs.edit().remove(KEY_CACHED_ACCOUNT).commit()
        } else {
            val serialized = json.encodeToString(AccountSummary.serializer(), summary)
            writeEncrypted(KEY_CACHED_ACCOUNT, serialized, sync = true)
        }
    }

    override fun readPendingOAuthSession(): OAuthPkceSession? {
        val raw = readEncrypted(KEY_PENDING_OAUTH) ?: return null
        val payload = runCatching {
            json.decodeFromString(StoredOAuthSessionPayload.serializer(), raw)
        }.getOrNull() ?: return null
        return OAuthPkceSession(
            state = payload.state,
            codeVerifier = payload.codeVerifier,
            codeChallenge = payload.codeChallenge,
            redirectUri = payload.redirectUri,
        )
    }

    override fun savePendingOAuthSession(session: OAuthPkceSession?) {
        if (session == null) {
            prefs.edit().remove(KEY_PENDING_OAUTH).commit()
        } else {
            val serialized = json.encodeToString(
                StoredOAuthSessionPayload.serializer(),
                StoredOAuthSessionPayload(
                    state = session.state,
                    codeVerifier = session.codeVerifier,
                    codeChallenge = session.codeChallenge,
                    redirectUri = session.redirectUri,
                ),
            )
            writeEncrypted(KEY_PENDING_OAUTH, serialized, sync = true)
        }
    }

    override fun readPersistedDeviceId(): String? = readEncrypted(KEY_DEVICE_ID)

    override fun savePersistedDeviceId(deviceId: String) {
        writeEncrypted(KEY_DEVICE_ID, deviceId, sync = true)
    }

    override fun readSelectedMembershipId(): String? = readEncrypted(KEY_MEMBERSHIP_ID)

    override fun saveSelectedMembershipId(membershipId: String?) {
        if (membershipId.isNullOrBlank()) {
            prefs.edit().remove(KEY_MEMBERSHIP_ID).apply()
        } else {
            writeEncrypted(KEY_MEMBERSHIP_ID, membershipId, sync = false)
        }
    }

    override fun readSelectedNodeId(): String? = prefs.getString(KEY_SELECTED_NODE_ID, null)

    override fun saveSelectedNodeId(nodeId: String?) {
        prefs.edit().apply {
            if (nodeId.isNullOrBlank()) remove(KEY_SELECTED_NODE_ID) else putString(KEY_SELECTED_NODE_ID, nodeId)
        }.commit()
    }

    override fun readRoutingModeName(): String? = prefs.getString(KEY_ROUTING_MODE, null)

    override fun saveRoutingModeName(modeName: String?) {
        prefs.edit().apply {
            if (modeName.isNullOrBlank()) remove(KEY_ROUTING_MODE) else putString(KEY_ROUTING_MODE, modeName)
        }.commit()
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

    private fun writeEncrypted(key: String, plaintext: String, sync: Boolean = false) {
        val ciphertext = aead.encrypt(
            plaintext.toByteArray(Charsets.UTF_8),
            key.toByteArray(Charsets.UTF_8),
        )
        val encoded = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        val editor = prefs.edit().putString(key, encoded)
        if (sync) editor.commit() else editor.apply()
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
        const val KEY_CACHED_ACCOUNT = "cached_account_summary"
        const val KEY_PENDING_OAUTH = "pending_oauth_session"
        const val KEY_DEVICE_ID = "persisted_device_uuid"
        const val KEY_MEMBERSHIP_ID = "selected_membership_id"
        const val KEY_SELECTED_NODE_ID = "selected_node_id"
        const val KEY_ROUTING_MODE = "routing_mode"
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
    private var cachedAccountSummary: AccountSummary? = null

    @Volatile
    private var pendingOAuthSession: OAuthPkceSession? = null

    @Volatile
    private var deviceId: String? = null

    @Volatile
    private var selectedMembershipId: String? = null

    @Volatile
    private var selectedNodeId: String? = null

    @Volatile
    private var routingModeName: String? = null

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
        cachedAccountSummary = null
    }

    override fun readCachedAccountSummary(): AccountSummary? = cachedAccountSummary

    override fun saveCachedAccountSummary(summary: AccountSummary?) {
        cachedAccountSummary = summary
    }

    override fun readPendingOAuthSession(): OAuthPkceSession? = pendingOAuthSession

    override fun savePendingOAuthSession(session: OAuthPkceSession?) {
        pendingOAuthSession = session
    }

    override fun readPersistedDeviceId(): String? = deviceId

    override fun savePersistedDeviceId(deviceId: String) {
        this.deviceId = deviceId
    }

    override fun readSelectedMembershipId(): String? = selectedMembershipId

    override fun saveSelectedMembershipId(membershipId: String?) {
        selectedMembershipId = membershipId
    }

    override fun readSelectedNodeId(): String? = selectedNodeId

    override fun saveSelectedNodeId(nodeId: String?) {
        selectedNodeId = nodeId
    }

    override fun readRoutingModeName(): String? = routingModeName

    override fun saveRoutingModeName(modeName: String?) {
        routingModeName = modeName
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
