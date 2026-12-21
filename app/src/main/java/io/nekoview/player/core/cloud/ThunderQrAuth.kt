package io.nekoview.player.core.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ThunderQrSession(
    val deviceCode: String,
    val userCode: String,
    val qrUrl: String,
    val deviceId: String,
    val clientId: String,
    val intervalSec: Int,
    val expiresAtMs: Long,
)

sealed interface ThunderQrPollResult {
    data object WaitingScan : ThunderQrPollResult
    data object SlowDown : ThunderQrPollResult
    data object Expired : ThunderQrPollResult
    data class Confirmed(val session: ThunderSession) : ThunderQrPollResult
    data class Failed(val message: String) : ThunderQrPollResult
}

/**
 * Native headless Xunlei (Thunder) QR login via standard OAuth 2.0 Device Flow
 * (xluser-ssl.xunlei.com/v1/auth/device/code -> /v1/auth/token).
 *
 * Avoids embedded WebView black screens on pan.xunlei.com / i.xunlei.com and produces
 * a crisp native QR code using the same ZXing helper as QuarkQrAuth.
 */
object ThunderQrAuth {

    private const val DEVICE_CODE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
    private const val OAUTH_SCOPE = "profile offline pan sso user"
    const val QR_AUTHORIZE_PAGE = "https://i.xunlei.com/center/account/personal/qrcode-login"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val JSON = Json { ignoreUnknownKeys = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun requestQrSession(
        clientId: String = ThunderDriveProvider.DEFAULT_WEB_CLIENT_ID,
        deviceId: String = ThunderDriveProvider.generateDeviceId(),
    ): Result<ThunderQrSession> = withContext(Dispatchers.IO) {
        try {
            val payload = buildJsonObject {
                put("client_id", clientId)
                put("scope", OAUTH_SCOPE)
            }.toString()
            val req = Request.Builder()
                .url("${ThunderDriveProvider.XLUSER_API_URL}/auth/device/code")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", ThunderDriveProvider.WEB_USER_AGENT)
                .header("Accept", "application/json;charset=UTF-8")
                .header("Origin", ThunderDriveProvider.THUNDER_WEB_ORIGIN)
                .header("Referer", ThunderDriveProvider.THUNDER_WEB_URL)
                .header("x-device-id", deviceId)
                .header("x-client-id", clientId)
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val apiErr = ThunderDriveProvider.parseApiError(body, resp.code)
                    return@withContext Result.failure(
                        apiErr ?: IOException("请求迅雷二维码失败 (HTTP ${resp.code})"),
                    )
                }
                Result.success(parseDeviceCodeResponse(body, deviceId = deviceId, clientId = clientId))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun pollSession(session: ThunderQrSession): ThunderQrPollResult =
        withContext(Dispatchers.IO) {
            if (System.currentTimeMillis() >= session.expiresAtMs) {
                return@withContext ThunderQrPollResult.Expired
            }
            try {
                val payload = buildJsonObject {
                    put("grant_type", DEVICE_CODE_GRANT)
                    put("device_code", session.deviceCode)
                    put("client_id", session.clientId)
                }.toString()
                val req = Request.Builder()
                    .url("${ThunderDriveProvider.XLUSER_API_URL}/auth/token")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("User-Agent", ThunderDriveProvider.WEB_USER_AGENT)
                    .header("Accept", "application/json;charset=UTF-8")
                    .header("Origin", ThunderDriveProvider.THUNDER_WEB_ORIGIN)
                    .header("Referer", ThunderDriveProvider.THUNDER_WEB_URL)
                    .header("x-device-id", session.deviceId)
                    .header("x-client-id", session.clientId)
                    .build()

                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    parsePollResponse(
                        httpCode = resp.code,
                        body = body,
                        qrSession = session,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                ThunderQrPollResult.Failed(t.message ?: "轮询迅雷扫码状态失败")
            }
        }

    fun buildAuthorizeQrUrl(
        clientId: String,
        userCode: String,
        scope: String = OAUTH_SCOPE,
    ): String {
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        return "$QR_AUTHORIZE_PAGE?client_id=${enc(clientId)}&scope=${enc(scope)}&user_code=${enc(userCode)}"
    }

    fun parseDeviceCodeResponse(
        body: String,
        deviceId: String,
        clientId: String = ThunderDriveProvider.DEFAULT_WEB_CLIENT_ID,
        nowMs: Long = System.currentTimeMillis(),
    ): ThunderQrSession {
        val root = JSON.parseToJsonElement(body).jsonObject
        val deviceCode = root["device_code"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("未返回 device_code")
        val userCode = root["user_code"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("未返回 user_code")
        // Xunlei's legacy xluser-ssl.xunlei.com/__/auth/device/ target now returns nginx 404;
        // build the live i.xunlei.com qrcode-login confirmation URL directly instead.
        val qrUrl = buildAuthorizeQrUrl(clientId = clientId, userCode = userCode, scope = OAUTH_SCOPE)
        val expiresInSec = root["expires_in"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(30L) ?: 120L
        val intervalSec = root["interval"]?.jsonPrimitive?.intOrNull?.coerceIn(2, 10) ?: 2

        return ThunderQrSession(
            deviceCode = deviceCode,
            userCode = userCode,
            qrUrl = qrUrl,
            deviceId = deviceId,
            clientId = clientId,
            intervalSec = intervalSec,
            expiresAtMs = nowMs + expiresInSec * 1000L,
        )
    }

    fun parsePollResponse(
        httpCode: Int,
        body: String,
        qrSession: ThunderQrSession,
        nowMs: Long = System.currentTimeMillis(),
    ): ThunderQrPollResult {
        val root = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull()
        if (httpCode in 200..299 && root != null) {
            val accessToken = root["access_token"]?.jsonPrimitive?.contentOrNull
            if (!accessToken.isNullOrBlank()) {
                val refreshToken = root["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val tokenType = root["token_type"]?.jsonPrimitive?.contentOrNull?.ifBlank { "Bearer" } ?: "Bearer"
                val expiresIn = root["expires_in"]?.jsonPrimitive?.longOrNull ?: 0L
                val userId = root["sub"]?.jsonPrimitive?.contentOrNull
                    ?: root["user_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                return ThunderQrPollResult.Confirmed(
                    ThunderSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken,
                        tokenType = tokenType,
                        clientId = qrSession.clientId,
                        deviceId = qrSession.deviceId,
                        userId = userId,
                        expiresAtMs = if (expiresIn > 0L) nowMs + expiresIn * 1000L else 0L,
                    ),
                )
            }
        }

        val err = root?.get("error")?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
        val code = root?.get("error_code")?.jsonPrimitive?.intOrNull ?: 0
        val desc = root?.get("error_description")?.jsonPrimitive?.contentOrNull.orEmpty()

        return when {
            err == "authorization_pending" || code == 4050 -> ThunderQrPollResult.WaitingScan
            err == "slow_down" -> ThunderQrPollResult.SlowDown
            err == "expired_token" || err == "invalid_grant" || code == 4051 || code == 4052 ->
                ThunderQrPollResult.Expired
            err == "access_denied" -> ThunderQrPollResult.Failed("已在手机上取消授权")
            else -> ThunderQrPollResult.Failed(desc.ifBlank { err.ifBlank { "扫码状态异常 (HTTP $httpCode)" } })
        }
    }
}
