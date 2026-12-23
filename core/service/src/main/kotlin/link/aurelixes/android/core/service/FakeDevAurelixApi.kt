package link.aurelixes.android.core.service

import link.aurelixes.android.core.shared.AccountSummary
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.MembershipSummary
import link.aurelixes.android.core.shared.SubscriptionUserInfo
import link.aurelixes.android.core.shared.TrafficBalance
import link.aurelixes.android.core.shared.UserAccount
import java.time.Instant

/**
 * Offline placeholder implementation of [AurelixApi] for local development and unit tests.
 */
class FakeDevAurelixApi(
    private val clockEpochMs: () -> Long = System::currentTimeMillis,
) : AurelixApi {

    private var currentEmail: String = "dev@aurelixes.link"
    private var refreshCounter: Int = 0
    private val boundDevices = mutableListOf<ClientDeviceInfo>()

    override suspend fun loginWithPassword(
        email: String,
        password: String,
        device: DeviceMetadata,
    ): ServiceResult<AuthTokens> {
        val normalizedEmail = email.trim()
        if (normalizedEmail.isEmpty() || !normalizedEmail.contains("@") || password.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.InvalidCredentials)
        }
        currentEmail = normalizedEmail
        upsertDevice(device, membershipId = DEFAULT_MEMBERSHIP_ID)
        return ServiceResult.Success(issueTokens(device.hwid))
    }

    override suspend fun exchangeOAuthCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
        device: DeviceMetadata,
    ): ServiceResult<AuthTokens> {
        if (code.length < 32 || codeVerifier.length < 43) {
            return ServiceResult.Failure(AurelixServiceError.InvalidOAuthCode)
        }
        currentEmail = "oauth-dev@aurelixes.link"
        upsertDevice(device, membershipId = DEFAULT_MEMBERSHIP_ID)
        return ServiceResult.Success(issueTokens(device.hwid))
    }

    override suspend fun refreshTokens(
        refreshToken: String,
        hwid: String,
    ): ServiceResult<AuthTokens> {
        if (refreshToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.InvalidRefreshToken)
        }
        refreshCounter += 1
        return ServiceResult.Success(issueTokens(hwid))
    }

    override suspend fun logout(
        accessToken: String?,
        refreshToken: String?,
        hwid: String,
    ): ServiceResult<Unit> = ServiceResult.Success(Unit)

    override suspend fun fetchAccount(accessToken: String): ServiceResult<AccountSummary> {
        if (accessToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        }
        val now = clockEpochMs()
        val expiresAt1 = now + 24L * 24 * 60 * 60 * 1000
        val expiresAt2 = now + 180L * 24 * 60 * 60 * 1000
        return ServiceResult.Success(
            AccountSummary(
                user = UserAccount(id = "507f1f77bcf86cd799439011", email = currentEmail, status = "active"),
                memberships = listOf(
                    MembershipSummary(
                        membershipId = DEFAULT_MEMBERSHIP_ID,
                        planName = "Vantage 旗舰月付",
                        planNameEn = "Vantage Pro Monthly",
                        status = "applied",
                        serviceState = "active",
                        startsAtIso = Instant.ofEpochMilli(now - 6L * 86_400_000L).toString(),
                        expiresAtIso = Instant.ofEpochMilli(expiresAt1).toString(),
                        expiresAtEpochMs = expiresAt1,
                        monthlyTrafficBytes = 200_000_000_000L,
                        usedTrafficBytes = 42_800_000_000L,
                        deviceLimit = 5,
                        boundDeviceCount = boundDevices.size.coerceAtLeast(1),
                    ),
                    MembershipSummary(
                        membershipId = SECONDARY_MEMBERSHIP_ID,
                        planName = "Vantage 轻量年付",
                        planNameEn = "Vantage Lite Annual",
                        status = "applied",
                        serviceState = "active",
                        startsAtIso = Instant.ofEpochMilli(now - 30L * 86_400_000L).toString(),
                        expiresAtIso = Instant.ofEpochMilli(expiresAt2).toString(),
                        expiresAtEpochMs = expiresAt2,
                        monthlyTrafficBytes = 100_000_000_000L,
                        usedTrafficBytes = 12_400_000_000L,
                        deviceLimit = 3,
                        boundDeviceCount = 1,
                    ),
                ),
                deviceLimit = 5,
                trafficBalance = TrafficBalance(balanceBytes = 50_000_000_000L, revision = 3, hasMore = false),
            ),
        )
    }

    override suspend fun fetchTraffic(accessToken: String): ServiceResult<TrafficBalance> {
        if (accessToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        }
        return ServiceResult.Success(TrafficBalance(balanceBytes = 50_000_000_000L, revision = 3, hasMore = false))
    }

    override suspend fun listDevices(
        accessToken: String,
        membershipId: String?,
    ): ServiceResult<List<ClientDeviceInfo>> {
        if (accessToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        }
        val filtered = if (membershipId.isNullOrBlank()) {
            boundDevices.toList()
        } else {
            boundDevices.filter { it.membershipId == membershipId }
        }
        return ServiceResult.Success(filtered)
    }

    override suspend fun bindDevice(
        accessToken: String,
        membershipId: String,
        device: DeviceMetadata,
    ): ServiceResult<ClientDeviceInfo> {
        if (accessToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        }
        return ServiceResult.Success(upsertDevice(device, membershipId))
    }

    override suspend fun deleteDevice(
        accessToken: String,
        deviceId: String,
    ): ServiceResult<Unit> {
        if (accessToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        }
        boundDevices.removeAll { it.id == deviceId }
        return ServiceResult.Success(Unit)
    }

    override suspend fun fetchSubscription(
        accessToken: String,
        membershipId: String,
        etag: String?,
    ): ServiceResult<SubscriptionFetchResult> {
        if (accessToken.isBlank()) {
            return ServiceResult.Failure(AurelixServiceError.AuthRequired)
        }
        val currentEtag = "\"dev-etag-$membershipId\""
        val userInfo = SubscriptionUserInfo(
            uploadBytes = 12_800_000_000L,
            downloadBytes = 30_000_000_000L,
            totalBytes = 200_000_000_000L,
            expireEpochSeconds = (clockEpochMs() / 1000L) + 24L * 86_400L,
        )
        if (etag == currentEtag) {
            return ServiceResult.Success(
                SubscriptionFetchResult.NotModified(etag = currentEtag, userInfo = userInfo),
            )
        }
        return ServiceResult.Success(
            SubscriptionFetchResult.Updated(
                rawSingBoxConfigJson = SAMPLE_SING_BOX_CONFIG,
                etag = currentEtag,
                userInfo = userInfo,
            ),
        )
    }

    private fun issueTokens(hwid: String): AuthTokens {
        val now = clockEpochMs()
        val expiresAt = now + 3_600_000L
        return AuthTokens(
            accessToken = "dev-access-${refreshCounter}-${hwid.take(8)}",
            refreshToken = "dev-refresh-${refreshCounter}-${hwid.take(32)}",
            expiresAtEpochMs = expiresAt,
            expiresAtIso = Instant.ofEpochMilli(expiresAt).toString(),
        )
    }

    private fun upsertDevice(device: DeviceMetadata, membershipId: String): ClientDeviceInfo {
        val nowIso = Instant.ofEpochMilli(clockEpochMs()).toString()
        val existingIdx = boundDevices.indexOfFirst { it.hwid == device.hwid }
        val info = ClientDeviceInfo(
            id = "00000000-0000-4000-8000-000000000001",
            membershipId = membershipId,
            hwid = device.hwid,
            platform = device.platform,
            deviceName = device.deviceName,
            osVersion = device.osVersion,
            arch = device.arch,
            appVersion = device.appVersion,
            lastSeenAtIso = nowIso,
            createdAtIso = nowIso,
            isCurrent = true,
        )
        if (existingIdx >= 0) {
            boundDevices[existingIdx] = info
        } else {
            boundDevices.add(info)
        }
        return info
    }

    companion object {
        const val DEFAULT_MEMBERSHIP_ID = "11111111-1111-4111-8111-111111111111"
        const val SECONDARY_MEMBERSHIP_ID = "22222222-2222-4222-8222-222222222222"

        val SAMPLE_SING_BOX_CONFIG = """
            {
              "log": { "level": "info", "timestamp": true },
              "outbounds": [
                {
                  "type": "selector",
                  "tag": "PROXY",
                  "outbounds": ["AUTO", "Tokyo 01", "Hong Kong 01", "Singapore 01", "San Jose 01", "Frankfurt 01", "DIRECT"],
                  "default": "AUTO"
                },
                {
                  "type": "urltest",
                  "tag": "AUTO",
                  "outbounds": ["Tokyo 01", "Hong Kong 01", "Singapore 01", "San Jose 01", "Frankfurt 01"],
                  "url": "https://www.gstatic.com/generate_204",
                  "interval": "5m"
                },
                { "type": "vless", "tag": "Tokyo 01", "server": "jp.example.com", "server_port": 443 },
                { "type": "vless", "tag": "Hong Kong 01", "server": "hk.example.com", "server_port": 443 },
                { "type": "hysteria2", "tag": "Singapore 01", "server": "sg.example.com", "server_port": 443 },
                { "type": "vless", "tag": "San Jose 01", "server": "us.example.com", "server_port": 443 },
                { "type": "trojan", "tag": "Frankfurt 01", "server": "de.example.com", "server_port": 443 },
                { "type": "direct", "tag": "DIRECT" },
                { "type": "block", "tag": "BLOCK" }
              ],
              "route": {
                "auto_detect_interface": true,
                "final": "PROXY",
                "rules": [
                  { "ip_is_private": true, "outbound": "DIRECT" }
                ]
              }
            }
        """.trimIndent()
    }
}
