package link.aurelixes.android.core.service

import link.aurelixes.android.core.shared.AurelixEndpoints

import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class OAuthPkceSession(
    val state: String,
    val codeVerifier: String,
    val codeChallenge: String,
    val redirectUri: String = CLIENT_OAUTH_REDIRECT_URI,
) {
    companion object {
        const val CLIENT_OAUTH_REDIRECT_URI = "aurelix://auth/callback"
    }
}

/**
 * Generates OAuth 2.0 PKCE (S256) parameters and validates callback `state` + `code`.
 */
object OAuthPkceHelper {
    private val secureRandom = SecureRandom()

    fun createSession(
        redirectUri: String = OAuthPkceSession.CLIENT_OAUTH_REDIRECT_URI,
    ): OAuthPkceSession {
        val state = randomBase64Url(byteLength = 24)
        val verifier = randomBase64Url(byteLength = 48)
        val challenge = computeS256Challenge(verifier)
        return OAuthPkceSession(
            state = state,
            codeVerifier = verifier,
            codeChallenge = challenge,
            redirectUri = redirectUri,
        )
    }

    fun computeS256Challenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun buildAuthorizeUrl(
        portalBaseUrl: String = DEFAULT_PORTAL_BASE_URL,
        session: OAuthPkceSession,
        provider: String? = null,
    ): String {
        val base = portalBaseUrl.trimEnd('/')
        val params = buildList {
            add("state=${urlEncode(session.state)}")
            add("code_challenge=${urlEncode(session.codeChallenge)}")
            add("code_challenge_method=S256")
            add("redirect_uri=${urlEncode(session.redirectUri)}")
            if (!provider.isNullOrBlank()) {
                add("provider=${urlEncode(provider)}")
            }
        }
        return "$base/auth/desktop?${params.joinToString("&")}"
    }

    fun validateCallback(
        expectedSession: OAuthPkceSession?,
        callbackCode: String?,
        callbackState: String?,
    ): ServiceResult<Pair<String, OAuthPkceSession>> {
        if (expectedSession == null) {
            return ServiceResult.Failure(AurelixServiceError.OAuthStateMismatch)
        }
        if (callbackState.isNullOrBlank() || !constantTimeEquals(expectedSession.state, callbackState)) {
            return ServiceResult.Failure(AurelixServiceError.OAuthStateMismatch)
        }
        val code = callbackCode?.trim().orEmpty()
        if (code.length < 32) {
            return ServiceResult.Failure(AurelixServiceError.InvalidOAuthCode)
        }
        return ServiceResult.Success(code to expectedSession)
    }

    private fun randomBase64Url(byteLength: Int): String {
        val bytes = ByteArray(byteLength)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val aBytes = a.toByteArray(Charsets.UTF_8)
        val bBytes = b.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(aBytes, bBytes)
    }

    const val DEFAULT_PORTAL_BASE_URL = AurelixEndpoints.PORTAL_BASE_URL
    const val DEFAULT_REGISTER_URL = AurelixEndpoints.REGISTER_URL
}
