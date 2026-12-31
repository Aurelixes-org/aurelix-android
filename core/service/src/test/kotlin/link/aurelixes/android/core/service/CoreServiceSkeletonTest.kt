package link.aurelixes.android.core.service

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import link.aurelixes.android.core.shared.AppNotice
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class CoreServiceSkeletonTest {

    @Test
    fun sha256HwidProviderReturnsStableHexAndMapsDeviceMetadata() {
        val store = InMemoryTokenStore()
        var generatedCount = 0
        val provider = Sha256HwidProvider(
            tokenStore = store,
            appVersion = "0.2.0",
            uuidGenerator = {
                generatedCount += 1
                "fixed-uuid-1234"
            },
            modelProvider = { "Pixel 9" },
            osVersionProvider = { "15" },
            abiProvider = { "arm64-v8a" },
        )

        val first = provider.getOrCreateHwid()
        val second = provider.getOrCreateHwid()

        assertEquals(64, first.length)
        assertTrue(first.matches(Regex("^[a-f0-9]{64}$")))
        assertEquals(first, second)
        assertEquals(1, generatedCount)
        assertEquals("fixed-uuid-1234", store.readPersistedDeviceId())

        val meta = provider.deviceMetadata()
        assertEquals("android", meta.platform)
        assertEquals("arm64", meta.arch)
        assertEquals("Pixel 9", meta.deviceName)
        assertEquals("15", meta.osVersion)
        assertEquals("0.2.0", meta.appVersion)
        assertEquals("armv7", Sha256HwidProvider.mapAbiToContractArch("armeabi-v7a"))
        assertEquals("x86_64", Sha256HwidProvider.mapAbiToContractArch("x86_64"))
    }

    @Test
    fun oauthPkceGeneratesRfc7636ChallengeAndValidatesState() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, OAuthPkceHelper.computeS256Challenge(verifier))

        val session = OAuthPkceHelper.createSession()
        assertTrue(session.codeVerifier.length in 43..128)
        val url = OAuthPkceHelper.buildAuthorizeUrl(session = session)
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("redirect_uri=aurelix%3A%2F%2Fauth%2Fcallback"))

        val wrongState = OAuthPkceHelper.validateCallback(
            expectedSession = session,
            callbackCode = "a".repeat(40),
            callbackState = "wrong-state",
        )
        assertEquals(AurelixServiceError.OAuthStateMismatch, (wrongState as ServiceResult.Failure).error)

        val valid = OAuthPkceHelper.validateCallback(
            expectedSession = session,
            callbackCode = "a".repeat(40),
            callbackState = session.state,
        )
        assertTrue(valid is ServiceResult.Success)
    }

    @Test
    fun authSessionManagerSerializesConcurrentRefreshes() = runTest {
        val store = InMemoryTokenStore()
        val now = 1_700_000_000_000L
        store.saveTokens(
            AuthTokens(
                accessToken = "expired-access",
                refreshToken = "refresh-token-v1-00000000000000000000",
                expiresAtEpochMs = now - 10_000L,
            ),
        )
        val refreshCalls = AtomicInteger(0)
        val fakeApi = object : AurelixApi by FakeDevAurelixApi(clockEpochMs = { now }) {
            override suspend fun refreshTokens(refreshToken: String, hwid: String): ServiceResult<AuthTokens> {
                refreshCalls.incrementAndGet()
                delay(40)
                return ServiceResult.Success(
                    AuthTokens(
                        accessToken = "fresh-access-v2",
                        refreshToken = "refresh-token-v2-00000000000000000000",
                        expiresAtEpochMs = now + 3_600_000L,
                    ),
                )
            }
        }
        val hwidProvider = Sha256HwidProvider(store, uuidGenerator = { "dev-uuid" })
        val authManager = AuthSessionManager(fakeApi, store, hwidProvider, clockEpochMs = { now })

        val results = (1..8).map {
            async {
                authManager.withAuthenticatedToken { token -> ServiceResult.Success(token) }
            }
        }.awaitAll()

        assertEquals(1, refreshCalls.get())
        results.forEach { res ->
            assertEquals(ServiceResult.Success("fresh-access-v2"), res)
        }
    }

    @Test
    fun tokenReuseDetectedClearsTokensAndSignsOut() = runTest {
        val store = InMemoryTokenStore()
        val now = 1_700_000_000_000L
        store.saveTokens(
            AuthTokens(
                accessToken = "expired-access",
                refreshToken = "reused-refresh-0000000000000000000000",
                expiresAtEpochMs = now - 5_000L,
            ),
        )
        val fakeApi = object : AurelixApi by FakeDevAurelixApi(clockEpochMs = { now }) {
            override suspend fun refreshTokens(refreshToken: String, hwid: String): ServiceResult<AuthTokens> =
                ServiceResult.Failure(AurelixServiceError.TokenReuseDetected)
        }
        val hwidProvider = Sha256HwidProvider(store, uuidGenerator = { "dev-uuid" })
        val authManager = AuthSessionManager(fakeApi, store, hwidProvider, clockEpochMs = { now })

        val result = authManager.refreshTokensSerialized()
        assertTrue(result is ServiceResult.Failure)
        assertEquals(AppNotice.TokenReuseDetected, (result as ServiceResult.Failure).notice)
        assertNull(store.readTokens())
        assertEquals(AuthSessionState.SignedOut, authManager.state.value)
    }

    @Test
    fun liveAurelixApiMapsErrorsAndHandlesSingBoxSubscriptionAnd304Etag() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val api = LiveAurelixApi(
                baseUrl = server.url("/").toString(),
                appVersion = "0.1.0",
            )

            // 1. Subscription 200 with ETag + Subscription-Userinfo
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json; charset=utf-8")
                    .addHeader("ETag", "\"etag-v1\"")
                    .addHeader("Subscription-Userinfo", "upload=100; download=400; total=1000; expire=1800000000")
                    .setBody(FakeDevAurelixApi.SAMPLE_SING_BOX_CONFIG),
            )
            val sub200 = api.fetchSubscription(
                accessToken = "tok",
                membershipId = FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID,
                etag = null,
            )
            assertTrue(sub200 is ServiceResult.Success)
            val updated = (sub200 as ServiceResult.Success).value as SubscriptionFetchResult.Updated
            assertEquals("\"etag-v1\"", updated.etag)
            assertEquals(500L, updated.userInfo?.usedBytes)
            assertEquals(1000L, updated.userInfo?.totalBytes)

            val recordedSub = server.takeRequest()
            assertEquals(
                "/v1/client/subscriptions/${FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID}?client=sing-box",
                recordedSub.path,
            )
            assertEquals("android", recordedSub.getHeader("X-Client-Platform"))
            assertEquals("Aurelix-Android/0.1.0", recordedSub.getHeader("User-Agent"))

            // 2. Subscription 304 Not Modified with If-None-Match
            server.enqueue(
                MockResponse()
                    .setResponseCode(304)
                    .addHeader("ETag", "\"etag-v1\"")
                    .addHeader("Subscription-Userinfo", "upload=120; download=480; total=1000; expire=1800000000"),
            )
            val sub304 = api.fetchSubscription(
                accessToken = "tok",
                membershipId = FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID,
                etag = "\"etag-v1\"",
            )
            assertTrue(sub304 is ServiceResult.Success)
            val notModified = (sub304 as ServiceResult.Success).value as SubscriptionFetchResult.NotModified
            assertEquals(600L, notModified.userInfo?.usedBytes)
            assertEquals("\"etag-v1\"", server.takeRequest().getHeader("If-None-Match"))

            // 3. Error code mapping (CLIENT_UPGRADE_REQUIRED with minVersion detail)
            server.enqueue(
                MockResponse()
                    .setResponseCode(426)
                    .setBody("""{"code":"CLIENT_UPGRADE_REQUIRED","message":"upgrade","details":{"minVersion":"0.3.0"}}"""),
            )
            val upgradeErr = api.fetchAccount("tok") as ServiceResult.Failure
            assertEquals(AppNotice.ClientUpgradeRequired("0.3.0"), upgradeErr.notice)

            // 4. Error code mapping (DEVICE_LIMIT_EXCEEDED)
            server.enqueue(
                MockResponse()
                    .setResponseCode(409)
                    .setBody("""{"code":"DEVICE_LIMIT_EXCEEDED","message":"limit"}"""),
            )
            val limitErr = api.fetchAccount("tok") as ServiceResult.Failure
            assertEquals(AppNotice.DeviceLimitExceeded, limitErr.notice)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun profileManagerCachesSingBoxConfigToFilesDirAndParsesNodes() = runTest {
        val tempDir = Files.createTempDirectory("aurelix-profile-cache").toFile()
        try {
            val store = InMemoryTokenStore()
            val hwidProvider = Sha256HwidProvider(store, uuidGenerator = { "dev-uuid" })
            val api = FakeDevAurelixApi(clockEpochMs = { 1_700_000_000_000L })
            val authManager = AuthSessionManager(api, store, hwidProvider)
            val cacheStore = FileProfileCacheStore(tempDir)
            val profileManager = ProfileManager(api, authManager, cacheStore)

            val login = authManager.signInWithPassword("alice@aurelixes.link", "secret123")
            assertTrue(login is ServiceResult.Success)

            val firstRefresh = profileManager.refreshProfile(FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID)
            assertTrue(firstRefresh is ServiceResult.Success)
            val updated = (firstRefresh as ServiceResult.Success).value as ProfileRefreshOutcome.Updated
            assertEquals(5, updated.profile.totalNodeCount)
            assertEquals("JP", updated.profile.primaryGroup?.nodes?.first()?.regionCode)

            // Second refresh hits 304 NotModified via cached ETag
            val secondRefresh = profileManager.refreshProfile(FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID)
            assertTrue(secondRefresh is ServiceResult.Success)
            assertTrue((secondRefresh as ServiceResult.Success).value is ProfileRefreshOutcome.NotModified)

            // Reload from disk cache
            val freshManager = ProfileManager(api, authManager, FileProfileCacheStore(tempDir))
            val cached = freshManager.loadCached(FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID)
            assertNotNull(cached)
            assertEquals(5, cached?.totalNodeCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun appUpdaterSelectsAbiAndEnforcesSha256Verification() = runTest {
        val server = MockWebServer()
        server.start()
        val cacheDir = Files.createTempDirectory("aurelix-updater-test").toFile()
        try {
            val apkBytes = "aurelix-signed-apk-content".toByteArray()
            val validSha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(apkBytes)
                .joinToString("") { "%02x".format(it) }
            val apkUrl = server.url("/android/v0.2.0/Aurelix-0.2.0-arm64-v8a.apk").toString()

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "version": "0.2.0",
                          "build": 2,
                          "publishedAt": "2026-12-23T00:00:00Z",
                          "notes": "M3 update",
                          "artifacts": {
                            "arm64-v8a": { "url": "$apkUrl", "sha256": "$validSha256", "size": ${apkBytes.size} },
                            "universal": { "url": "$apkUrl", "sha256": "$validSha256", "size": ${apkBytes.size} }
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            val updater = AppUpdater(latestJsonUrl = server.url("/android/latest.json").toString())
            val check = updater.checkForUpdate(currentVersionCode = 1, supportedAbis = listOf("arm64-v8a", "armeabi-v7a"))
            assertTrue(check is UpdateCheckResult.UpdateAvailable)
            val available = (check as UpdateCheckResult.UpdateAvailable).update
            assertEquals("arm64-v8a", available.abi)
            assertEquals("0.2.0", available.version)

            // Valid SHA-256 succeeds
            server.enqueue(MockResponse().setResponseCode(200).setBody(String(apkBytes)))
            val downloadOk = updater.downloadAndVerify(available, cacheDir)
            assertTrue(downloadOk is UpdateDownloadResult.ReadyToInstall)
            assertTrue((downloadOk as UpdateDownloadResult.ReadyToInstall).apkFile.exists())

            // Corrupted payload triggers ChecksumMismatch and deletes file
            server.enqueue(MockResponse().setResponseCode(200).setBody("tampered-apk-bytes"))
            val downloadBad = updater.downloadAndVerify(available, cacheDir)
            assertEquals(UpdateDownloadResult.ChecksumMismatch, downloadBad)
        } finally {
            server.shutdown()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun oauthSessionSurvivesProcessRestartAndRestoresOfflineFromCache() = runTest {
        val store = InMemoryTokenStore()
        val hwidProvider = Sha256HwidProvider(store, uuidGenerator = { "oauth-dev-uuid" })
        val liveApi = FakeDevAurelixApi(clockEpochMs = { 1_700_000_000_000L })

        // Process 1 starts OAuth (persists PKCE session to store)
        val firstManager = AuthSessionManager(liveApi, store, hwidProvider, clockEpochMs = { 1_700_000_000_000L })
        val authorizeUrl = firstManager.startOAuthSession()
        val stateParam = authorizeUrl.substringAfter("state=").substringBefore("&")

        // Process 2 (fresh AuthSessionManager after process death) completes callback using persisted PKCE session
        val secondManager = AuthSessionManager(liveApi, store, hwidProvider, clockEpochMs = { 1_700_000_000_000L })
        val callbackResult = secondManager.completeOAuthCallback(
            code = "a".repeat(40),
            state = stateParam,
        )
        assertTrue(callbackResult is ServiceResult.Success)
        assertNotNull(store.readTokens())
        assertNotNull(store.readCachedAccountSummary())
        assertEquals(null, store.readPendingOAuthSession())

        // Process 3 cold-starts while network is unavailable: stays SignedIn via cached AccountSummary
        val offlineApi = object : AurelixApi by liveApi {
            override suspend fun fetchAccount(accessToken: String) =
                ServiceResult.Failure(AurelixServiceError.NetworkUnavailable)
        }
        val offlineManager = AuthSessionManager(offlineApi, store, hwidProvider, clockEpochMs = { 1_700_000_000_000L })
        val restored = offlineManager.restoreSession()
        assertTrue(restored is ServiceResult.Success)
        assertTrue(offlineManager.state.value is AuthSessionState.SignedIn)
        assertNotNull(store.readTokens())
    }

    @Test
    fun singBoxProfileParserExtractsServerAndPortIncludingPortHoppingRange() {
        val rawJson = """
            {
              "outbounds": [
                { "type": "selector", "tag": "PROXY", "outbounds": ["AUTO", "jp-vless", "sg-hy2"] },
                { "type": "vless", "tag": "jp-vless", "server": "jp.example.com", "server_port": 443 },
                { "type": "hysteria2", "tag": "sg-hy2", "server": "sg.example.com", "server_ports": "20000:30000" }
              ]
            }
        """.trimIndent()

        val profile = SingBoxProfileParser.parse(
            membershipId = "m1",
            profileName = "Pro",
            rawSingBoxConfigJson = rawJson,
            etag = null,
            userInfo = null,
            updatedAtEpochMs = 1_700_000_000_000L,
        )

        val nodes = profile.primaryGroup!!.nodes
        assertEquals(2, nodes.size)
        assertEquals("jp.example.com", nodes[0].server)
        assertEquals(443, nodes[0].serverPort)
        assertEquals("sg.example.com", nodes[1].server)
        assertEquals(20000, nodes[1].serverPort)
    }

    @Test
    fun authSessionManagerDeleteDeviceGuardsAgainstNonCurrentDevices() = runTest {
        val store = InMemoryTokenStore()
        val now = 1_700_000_000_000L
        val deletedIds = mutableListOf<String>()
        val baseApi = FakeDevAurelixApi(clockEpochMs = { now })
        val fakeApi = object : AurelixApi by baseApi {
            override suspend fun deleteDevice(accessToken: String, deviceId: String): ServiceResult<Unit> {
                deletedIds.add(deviceId)
                return ServiceResult.Success(Unit)
            }
        }
        val hwidProvider = Sha256HwidProvider(store, uuidGenerator = { "dev-uuid" })
        val authManager = AuthSessionManager(fakeApi, store, hwidProvider, clockEpochMs = { now })
        assertTrue(authManager.signInWithPassword("alice@aurelixes.link", "secret123") is ServiceResult.Success)

        val otherDevice = link.aurelixes.android.core.shared.ClientDeviceInfo(
            id = "device-other",
            membershipId = FakeDevAurelixApi.DEFAULT_MEMBERSHIP_ID,
            hwid = "b".repeat(64),
            platform = "macos",
            deviceName = "MacBook Pro",
            osVersion = "15.2",
            arch = "arm64",
            appVersion = "0.1.11",
            lastSeenAtIso = "2026-12-30T00:00:00Z",
            createdAtIso = "2026-12-01T00:00:00Z",
            isCurrent = false,
        )
        val currentDevice = otherDevice.copy(id = "device-current", isCurrent = true)

        assertTrue(authManager.deleteDevice(otherDevice) is ServiceResult.Success)
        assertTrue(deletedIds.isEmpty())

        assertTrue(authManager.deleteDevice(currentDevice) is ServiceResult.Success)
        assertEquals(listOf("device-current"), deletedIds)
    }
}
