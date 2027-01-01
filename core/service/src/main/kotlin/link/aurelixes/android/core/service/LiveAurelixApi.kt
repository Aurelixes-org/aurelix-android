package link.aurelixes.android.core.service

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import link.aurelixes.android.core.shared.AurelixEndpoints
import link.aurelixes.android.core.shared.AccountSummary
import link.aurelixes.android.core.shared.ClientDeviceInfo
import link.aurelixes.android.core.shared.SubscriptionUserInfoParser
import link.aurelixes.android.core.shared.TrafficBalance
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Production OkHttp + kotlinx.serialization implementation of [AurelixApi] targeting Aurelix Control.
 */
class LiveAurelixApi(
    private val baseUrl: String = DEFAULT_API_BASE_URL,
    private val appVersion: String = "0.1.0",
    private val client: OkHttpClient = defaultOkHttpClient(),
    private val json: Json = defaultJson(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AurelixApi {

    override suspend fun loginWithPassword(
        email: String,
        password: String,
        device: DeviceMetadata,
    ): ServiceResult<AuthTokens> {
        val body = json.encodeToString(
            LoginRequestDto.serializer(),
            LoginRequestDto(email = email.trim(), password = password, device = device.toDto()),
        )
        return executeJson(
            request = newRequestBuilder("/v1/client/auth/login")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            serializer = AuthTokensDto.serializer(),
            mapper = AuthTokensDto::toDomain,
        )
    }

    override suspend fun exchangeOAuthCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
        device: DeviceMetadata,
    ): ServiceResult<AuthTokens> {
        val body = json.encodeToString(
            OAuthExchangeRequestDto.serializer(),
            OAuthExchangeRequestDto(
                code = code.trim(),
                codeVerifier = codeVerifier,
                redirectUri = redirectUri,
                device = device.toDto(),
            ),
        )
        return executeJson(
            request = newRequestBuilder("/v1/client/auth/oauth/exchange")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            serializer = AuthTokensDto.serializer(),
            mapper = AuthTokensDto::toDomain,
        )
    }

    override suspend fun refreshTokens(
        refreshToken: String,
        hwid: String,
    ): ServiceResult<AuthTokens> {
        val body = json.encodeToString(
            RefreshRequestDto.serializer(),
            RefreshRequestDto(refreshToken = refreshToken, hwid = hwid),
        )
        return executeJson(
            request = newRequestBuilder("/v1/client/auth/refresh")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            serializer = AuthTokensDto.serializer(),
            mapper = AuthTokensDto::toDomain,
        )
    }

    override suspend fun logout(
        accessToken: String?,
        refreshToken: String?,
        hwid: String,
    ): ServiceResult<Unit> {
        val body = json.encodeToString(
            LogoutRequestDto.serializer(),
            LogoutRequestDto(refreshToken = refreshToken, hwid = hwid),
        )
        val builder = newRequestBuilder("/v1/client/auth/logout")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        if (!accessToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $accessToken")
        }
        return executeNoContent(builder.build())
    }

    override suspend fun fetchAccount(accessToken: String): ServiceResult<AccountSummary> =
        executeJson(
            request = newRequestBuilder("/v1/client/account")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build(),
            serializer = ClientAccountSummaryDto.serializer(),
            mapper = ClientAccountSummaryDto::toDomain,
        )

    override suspend fun fetchTraffic(accessToken: String): ServiceResult<TrafficBalance> =
        executeJson(
            request = newRequestBuilder("/v1/client/traffic")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build(),
            serializer = TrafficAccountDto.serializer(),
            mapper = TrafficAccountDto::toDomain,
        )

    override suspend fun listDevices(
        accessToken: String,
        membershipId: String?,
    ): ServiceResult<List<ClientDeviceInfo>> {
        val urlBuilder = baseUrl.trimEnd('/').toHttpUrl().newBuilder()
            .addPathSegments("v1/client/devices")
        if (!membershipId.isNullOrBlank()) {
            urlBuilder.addQueryParameter("membershipId", membershipId)
        }
        val request = applyDefaultHeaders(Request.Builder().url(urlBuilder.build()))
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return executeJson(
            request = request,
            serializer = ClientDeviceListDto.serializer(),
            mapper = { listDto -> listDto.devices.map(ClientDeviceDto::toDomain) },
        )
    }

    override suspend fun bindDevice(
        accessToken: String,
        membershipId: String,
        device: DeviceMetadata,
    ): ServiceResult<ClientDeviceInfo> {
        val body = json.encodeToString(
            BindDeviceRequestDto.serializer(),
            BindDeviceRequestDto(membershipId = membershipId, device = device.toDto()),
        )
        return executeJson(
            request = newRequestBuilder("/v1/client/devices")
                .header("Authorization", "Bearer $accessToken")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            serializer = BindDeviceResponseDto.serializer(),
            mapper = { it.device.toDomain() },
        )
    }

    override suspend fun deleteDevice(
        accessToken: String,
        deviceId: String,
    ): ServiceResult<Unit> = executeNoContent(
        request = newRequestBuilder("/v1/client/devices/$deviceId")
            .header("Authorization", "Bearer $accessToken")
            .delete()
            .build(),
    )

    override suspend fun fetchSubscription(
        accessToken: String,
        membershipId: String,
        etag: String?,
    ): ServiceResult<SubscriptionFetchResult> = withContext(ioDispatcher) {
        val url = baseUrl.trimEnd('/').toHttpUrl().newBuilder()
            .addPathSegments("v1/client/subscriptions/$membershipId")
            .addQueryParameter("client", "sing-box")
            .build()
        val requestBuilder = applyDefaultHeaders(Request.Builder().url(url))
            .header("Authorization", "Bearer $accessToken")
            .get()
        if (!etag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", etag)
        }

        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val responseEtag = response.header("ETag") ?: etag
                val userInfo = SubscriptionUserInfoParser.parse(response.header("Subscription-Userinfo"))
                when {
                    response.code == 304 -> {
                        ServiceResult.Success(
                            SubscriptionFetchResult.NotModified(
                                etag = responseEtag,
                                userInfo = userInfo,
                            ),
                        )
                    }
                    response.isSuccessful -> {
                        val rawBody = response.body?.string().orEmpty()
                        if (rawBody.isBlank()) {
                            ServiceResult.Failure(AurelixServiceError.InvalidResponse)
                        } else {
                            ServiceResult.Success(
                                SubscriptionFetchResult.Updated(
                                    rawSingBoxConfigJson = rawBody,
                                    etag = responseEtag,
                                    userInfo = userInfo,
                                ),
                            )
                        }
                    }
                    else -> {
                        ServiceResult.Failure(parseError(response.code, response.body?.string()))
                    }
                }
            }
        } catch (_: IOException) {
            ServiceResult.Failure(AurelixServiceError.NetworkUnavailable)
        }
    }

    private suspend fun <Wire, Domain> executeJson(
        request: Request,
        serializer: KSerializer<Wire>,
        mapper: (Wire) -> Domain,
    ): ServiceResult<Domain> = withContext(ioDispatcher) {
        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string()
                if (!response.isSuccessful) {
                    return@withContext ServiceResult.Failure(parseError(response.code, rawBody))
                }
                if (rawBody.isNullOrBlank()) {
                    return@withContext ServiceResult.Failure(AurelixServiceError.InvalidResponse)
                }
                val parsed = runCatching { json.decodeFromString(serializer, rawBody) }
                    .getOrElse { return@withContext ServiceResult.Failure(AurelixServiceError.InvalidResponse) }
                ServiceResult.Success(mapper(parsed))
            }
        } catch (_: IOException) {
            ServiceResult.Failure(AurelixServiceError.NetworkUnavailable)
        }
    }

    private suspend fun executeNoContent(request: Request): ServiceResult<Unit> = withContext(ioDispatcher) {
        try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    ServiceResult.Success(Unit)
                } else {
                    ServiceResult.Failure(parseError(response.code, response.body?.string()))
                }
            }
        } catch (_: IOException) {
            ServiceResult.Failure(AurelixServiceError.NetworkUnavailable)
        }
    }

    private fun parseError(httpStatus: Int, rawBody: String?): AurelixServiceError {
        val dto = rawBody?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString(ClientErrorResponseDto.serializer(), it) }.getOrNull()
        }
        return AurelixServiceError.fromWireCode(
            httpStatus = httpStatus,
            wireCode = dto?.code,
            minVersion = dto?.minVersionDetail,
        )
    }

    private fun newRequestBuilder(path: String): Request.Builder {
        val normalizedBase = baseUrl.trimEnd('/')
        val normalizedPath = if (path.startsWith('/')) path else "/$path"
        return applyDefaultHeaders(Request.Builder().url("$normalizedBase$normalizedPath"))
    }

    private fun applyDefaultHeaders(builder: Request.Builder): Request.Builder = builder
        .header("User-Agent", "Aurelix-Android/$appVersion")
        .header("X-Client-Platform", "android")
        .header("X-Client-Version", appVersion)
        .header("Accept", "application/json")

    companion object {
        const val DEFAULT_API_BASE_URL = AurelixEndpoints.API_BASE_URL
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }
    }
}
