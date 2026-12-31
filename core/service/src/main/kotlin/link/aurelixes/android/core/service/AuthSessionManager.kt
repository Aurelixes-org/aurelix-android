package link.aurelixes.android.core.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import link.aurelixes.android.core.shared.AccountSummary
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.MembershipSummary
import link.aurelixes.android.core.shared.TrafficBalance

sealed interface AuthSessionState {
    data object Restoring : AuthSessionState
    data object SignedOut : AuthSessionState
    data object Authenticating : AuthSessionState
    data class SignedIn(
        val accountSummary: AccountSummary,
        val selectedMembershipId: String?,
        val accessToken: String,
    ) : AuthSessionState {
        val selectedMembership: MembershipSummary?
            get() = accountSummary.memberships.firstOrNull { it.membershipId == selectedMembershipId }
                ?: accountSummary.memberships.firstOrNull()
    }
}

/**
 * Coordinates authentication state transitions, OAuth PKCE sessions, encrypted token persistence,
 * and serialized token refresh (preventing concurrent refresh storms from triggering
 * `TOKEN_REUSE_DETECTED`).
 */
class AuthSessionManager(
    private val api: AurelixApi,
    private val tokenStore: EncryptedTokenStore,
    private val hwidProvider: HwidProvider,
    private val clockEpochMs: () -> Long = System::currentTimeMillis,
) {
    private val refreshMutex = Mutex()

    @Volatile
    private var pendingOAuthSession: OAuthPkceSession? = null

    private val _state = MutableStateFlow<AuthSessionState>(
        if (tokenStore.readTokens() != null) AuthSessionState.Restoring else AuthSessionState.SignedOut,
    )
    val state: StateFlow<AuthSessionState> = _state.asStateFlow()

    suspend fun restoreSession(): ServiceResult<AccountSummary?> {
        val existing = tokenStore.readTokens() ?: run {
            _state.value = AuthSessionState.SignedOut
            return ServiceResult.Success(null)
        }
        _state.value = AuthSessionState.Restoring
        return loadAccountIntoState(existing)
    }

    suspend fun signInWithPassword(email: String, password: String): ServiceResult<AccountSummary> {
        _state.value = AuthSessionState.Authenticating
        val device = hwidProvider.deviceMetadata()
        return when (val loginResult = api.loginWithPassword(email = email, password = password, device = device)) {
            is ServiceResult.Success -> {
                tokenStore.saveTokens(loginResult.value)
                loadAccountIntoState(loginResult.value)
            }
            is ServiceResult.Failure -> {
                _state.value = AuthSessionState.SignedOut
                loginResult
            }
        }
    }

    fun startOAuthSession(
        portalBaseUrl: String = OAuthPkceHelper.DEFAULT_PORTAL_BASE_URL,
        provider: String? = null,
    ): String {
        val session = OAuthPkceHelper.createSession()
        pendingOAuthSession = session
        tokenStore.savePendingOAuthSession(session)
        return OAuthPkceHelper.buildAuthorizeUrl(
            portalBaseUrl = portalBaseUrl,
            session = session,
            provider = provider,
        )
    }

    suspend fun completeOAuthCallback(
        code: String?,
        state: String?,
    ): ServiceResult<AccountSummary> {
        val expected = pendingOAuthSession ?: tokenStore.readPendingOAuthSession()
        pendingOAuthSession = null
        tokenStore.savePendingOAuthSession(null)
        val validated = when (val result = OAuthPkceHelper.validateCallback(expected, code, state)) {
            is ServiceResult.Success -> result.value
            is ServiceResult.Failure -> return result
        }
        val (validCode, session) = validated
        _state.value = AuthSessionState.Authenticating
        val device = hwidProvider.deviceMetadata()
        return when (
            val exchangeResult = api.exchangeOAuthCode(
                code = validCode,
                codeVerifier = session.codeVerifier,
                redirectUri = session.redirectUri,
                device = device,
            )
        ) {
            is ServiceResult.Success -> {
                tokenStore.saveTokens(exchangeResult.value)
                loadAccountIntoState(exchangeResult.value)
            }
            is ServiceResult.Failure -> {
                _state.value = AuthSessionState.SignedOut
                exchangeResult
            }
        }
    }

    suspend fun refreshAccount(): ServiceResult<AccountSummary> {
        return withAuthenticatedToken { token ->
            api.fetchAccount(token)
        }.also { result ->
            if (result is ServiceResult.Success) {
                val activeToken = tokenStore.readTokens()?.accessToken.orEmpty()
                val membershipId = resolveSelectedMembershipId(result.value)
                _state.value = AuthSessionState.SignedIn(
                    accountSummary = result.value,
                    selectedMembershipId = membershipId,
                    accessToken = activeToken,
                )
            }
        }
    }

    suspend fun fetchTraffic(): ServiceResult<TrafficBalance> =
        withAuthenticatedToken { token -> api.fetchTraffic(token) }

    suspend fun listDevices(membershipId: String? = null): ServiceResult<List<ClientDeviceInfo>> =
        withAuthenticatedToken { token -> api.listDevices(token, membershipId) }

    suspend fun bindCurrentDevice(membershipId: String): ServiceResult<ClientDeviceInfo> =
        withAuthenticatedToken { token ->
            api.bindDevice(token, membershipId, hwidProvider.deviceMetadata())
        }

    suspend fun deleteDevice(device: ClientDeviceInfo): ServiceResult<Unit> {
        if (!device.isCurrent) {
            return ServiceResult.Success(Unit)
        }
        return deleteDevice(device.id)
    }

    suspend fun deleteDevice(deviceId: String): ServiceResult<Unit> =
        withAuthenticatedToken { token -> api.deleteDevice(token, deviceId) }

    fun selectMembership(membershipId: String) {
        val current = _state.value as? AuthSessionState.SignedIn ?: return
        if (current.accountSummary.memberships.none { it.membershipId == membershipId }) return
        tokenStore.saveSelectedMembershipId(membershipId)
        _state.value = current.copy(selectedMembershipId = membershipId)
    }

    /**
     * Executes an authenticated API operation with proactive refresh and single-flight
     * serialized retry on `401 AUTH_REQUIRED`.
     */
    suspend fun <T> withAuthenticatedToken(
        block: suspend (accessToken: String) -> ServiceResult<T>,
    ): ServiceResult<T> {
        val currentTokens = tokenStore.readTokens()
            ?: return ServiceResult.Failure(AurelixServiceError.AuthRequired)

        val tokenToUse = if (isExpiringSoon(currentTokens)) {
            when (val refreshed = refreshTokensSerialized(staleRefreshToken = currentTokens.refreshToken)) {
                is ServiceResult.Success -> refreshed.value.accessToken
                is ServiceResult.Failure -> return refreshed
            }
        } else {
            currentTokens.accessToken
        }

        val firstAttempt = block(tokenToUse)
        if (firstAttempt !is ServiceResult.Failure || firstAttempt.error != AurelixServiceError.AuthRequired) {
            return firstAttempt
        }

        // Single-flight refresh & retry once
        val latestStored = tokenStore.readTokens()
            ?: return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        val refreshed = when (val res = refreshTokensSerialized(staleRefreshToken = latestStored.refreshToken)) {
            is ServiceResult.Success -> res.value
            is ServiceResult.Failure -> return res
        }
        return block(refreshed.accessToken)
    }

    /**
     * Serializes token refresh behind [refreshMutex]. If another caller already rotated
     * `staleRefreshToken`, returns the newly persisted tokens without calling `/refresh` again.
     */
    suspend fun refreshTokensSerialized(staleRefreshToken: String? = null): ServiceResult<AuthTokens> =
        refreshMutex.withLock {
            val latest = tokenStore.readTokens()
                ?: return@withLock ServiceResult.Failure(AurelixServiceError.AuthRequired)

            if (staleRefreshToken != null && latest.refreshToken != staleRefreshToken) {
                return@withLock ServiceResult.Success(latest)
            }

            when (val result = api.refreshTokens(latest.refreshToken, hwidProvider.getOrCreateHwid())) {
                is ServiceResult.Success -> {
                    tokenStore.saveTokens(result.value)
                    val currentState = _state.value
                    if (currentState is AuthSessionState.SignedIn) {
                        _state.value = currentState.copy(accessToken = result.value.accessToken)
                    }
                    result
                }
                is ServiceResult.Failure -> {
                    if (result.error == AurelixServiceError.TokenReuseDetected ||
                        result.error == AurelixServiceError.InvalidRefreshToken ||
                        result.error == AurelixServiceError.AuthRequired
                    ) {
                        tokenStore.clearTokens()
                        _state.value = AuthSessionState.SignedOut
                    }
                    result
                }
            }
        }

    suspend fun signOut(): ServiceResult<Unit> {
        val tokens = tokenStore.readTokens()
        if (tokens != null) {
            api.logout(
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken,
                hwid = hwidProvider.getOrCreateHwid(),
            )
        }
        tokenStore.clearTokens()
        _state.value = AuthSessionState.SignedOut
        return ServiceResult.Success(Unit)
    }

    private suspend fun loadAccountIntoState(tokens: AuthTokens): ServiceResult<AccountSummary> {
        return when (val accountResult = withAuthenticatedToken { token -> api.fetchAccount(token) }) {
            is ServiceResult.Success -> {
                tokenStore.saveCachedAccountSummary(accountResult.value)
                val selectedId = resolveSelectedMembershipId(accountResult.value)
                val latestAccessToken = tokenStore.readTokens()?.accessToken ?: tokens.accessToken
                _state.value = AuthSessionState.SignedIn(
                    accountSummary = accountResult.value,
                    selectedMembershipId = selectedId,
                    accessToken = latestAccessToken,
                )
                accountResult
            }
            is ServiceResult.Failure -> {
                val isAuthInvalid = accountResult.error == AurelixServiceError.AuthRequired ||
                    accountResult.error == AurelixServiceError.InvalidRefreshToken ||
                    accountResult.error == AurelixServiceError.TokenReuseDetected ||
                    accountResult.error == AurelixServiceError.AccountDisabled
                if (isAuthInvalid) {
                    tokenStore.clearTokens()
                    _state.value = AuthSessionState.SignedOut
                    return accountResult
                }

                // Transient failure (network unavailable / 5xx / rate-limit): keep the user signed in
                // using the cached account summary if available so closing/reopening offline never forces re-login.
                val cachedSummary = tokenStore.readCachedAccountSummary()
                if (cachedSummary != null) {
                    val selectedId = resolveSelectedMembershipId(cachedSummary)
                    val latestAccessToken = tokenStore.readTokens()?.accessToken ?: tokens.accessToken
                    _state.value = AuthSessionState.SignedIn(
                        accountSummary = cachedSummary,
                        selectedMembershipId = selectedId,
                        accessToken = latestAccessToken,
                    )
                    ServiceResult.Success(cachedSummary)
                } else {
                    _state.value = AuthSessionState.SignedOut
                    accountResult
                }
            }
        }
    }

    private fun resolveSelectedMembershipId(summary: AccountSummary): String? {
        val persisted = tokenStore.readSelectedMembershipId()
        val resolved = summary.memberships.firstOrNull { it.membershipId == persisted }?.membershipId
            ?: summary.memberships.firstOrNull { it.serviceState == "active" || it.status == "applied" }?.membershipId
            ?: summary.memberships.firstOrNull()?.membershipId
        tokenStore.saveSelectedMembershipId(resolved)
        return resolved
    }

    private fun isExpiringSoon(tokens: AuthTokens): Boolean =
        tokens.expiresAtEpochMs <= clockEpochMs() + REFRESH_SKEW_MS

    companion object {
        private const val REFRESH_SKEW_MS = 60_000L
    }
}
