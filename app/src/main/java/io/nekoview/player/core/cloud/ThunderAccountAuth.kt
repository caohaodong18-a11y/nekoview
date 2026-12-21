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
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface ThunderLoginResult {
    data class Success(val session: ThunderSession) : ThunderLoginResult
    data class NeedVerify(
        val creditKey: String,
        val rawReviewUrl: String,
        val deviceSign: String,
        val message: String,
    ) : ThunderLoginResult
    data class Failed(val message: String) : ThunderLoginResult
}

/**
 * Direct Xunlei (Thunder) Android-client authentication mirroring OpenList's mature Thunder driver:
 * 1) POST /xluser.core.login/v3/login -> sessionID (or review_panel with creditkey + reviewurl)
 * 2) POST /v1/shield/captcha/init (MD5 chain captcha_sign) -> captcha_token
 * 3) POST /v1/auth/signin/token -> OAuth access_token + refresh_token
 *
 * Eliminates embedded WebView black screens, expired QR pages, and mobile app-download redirects.
 */
object ThunderAccountAuth {

    const val ANDROID_CLIENT_ID = "Xp6vsxz_7IYVw2BB"
    const val ANDROID_CLIENT_SECRET = "Xp6vsy4tN9toTVdMSpomVdXpRmES"
    const val ANDROID_CLIENT_VERSION = "8.31.0.9726"
    const val ANDROID_PACKAGE_NAME = "com.xunlei.downloadprovider"
    const val ANDROID_USER_AGENT =
        "ANDROID-com.xunlei.downloadprovider/8.31.0.9726 netWorkType/5G appid/40 deviceName/Xiaomi_M2004j7ac deviceModel/M2004J7AC OSVersion/12 protocolVersion/301 platformVersion/10 sdkVersion/512000 Oauth2Client/0.9 (Linux 4_14_186-perf-gddfs8vbb238b) (JAVA 0)"
    const val ANDROID_DOWNLOAD_USER_AGENT =
        "Dalvik/2.1.0 (Linux; U; Android 12; M2004J7AC Build/SP1A.210812.016)"
    private const val CORE_LOGIN_USER_AGENT =
        "android-ok-http-client/xl-acc-sdk/version-5.0.12.512000"
    private const val SIGN_PROVIDER = "access_end_point_token"
    private const val APP_ID = "40"
    private const val APP_KEY = "34a062aaa22f906fca4fefe9fb3a3021"
    private const val REDIRECT_URI = "xlaccsdk01://xunlei.com/callback?state=harbor"

    private val ALGORITHMS = listOf(
        "9uJNVj/wLmdwKrJaVj/omlQ",
        "Oz64Lp0GigmChHMf/6TNfxx7O9PyopcczMsnf",
        "Eb+L7Ce+Ej48u",
        "jKY0",
        "ASr0zCl6v8W4aidjPK5KHd1Lq3t+vBFf41dqv5+fnOd",
        "wQlozdg6r1qxh0eRmt3QgNXOvSZO6q/GXK",
        "gmirk+ciAvIgA/cxUUCema47jr/YToixTT+Q6O",
        "5IiCoM9B1/788ntB",
        "P07JH0h6qoM6TSUAK2aL9T5s2QBVeY9JWvalf",
        "+oK0AN",
    )

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val EMAIL_REGEX = Regex("""\w+([-+.]\w+)*@\w+([-.]\w+)*\.\w+([-.]\w+)*""")
    private val JSON = Json { ignoreUnknownKeys = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun login(
        username: String,
        password: String,
        creditKey: String = "",
        deviceId: String = stableDeviceIdFor(username, password),
    ): ThunderLoginResult = withContext(Dispatchers.IO) {
        val rawUser = username.trim()
        if (rawUser.isEmpty() || password.isEmpty()) {
            return@withContext ThunderLoginResult.Failed("请输入迅雷账号和密码")
        }

        // OpenList Thunder docs: bare 11-digit phone triggers review_panel;
        // retrying with a verified creditkey requires +86 prefix (with bare fallback if needed).
        val candidateUsers = buildLoginUsernameCandidates(rawUser, hasCreditKey = creditKey.isNotBlank())

        try {
            val deviceSign = generateDeviceSign(deviceId, ANDROID_PACKAGE_NAME)
            var lastOutcome: CoreLoginOutcome = CoreLoginOutcome.Error("迅雷登录返回为空")
            var chosenUser = candidateUsers.first()

            for (user in candidateUsers) {
                chosenUser = user
                val coreOutcome = performCoreLogin(
                    user = user,
                    password = password,
                    creditKey = creditKey,
                    deviceId = deviceId,
                    deviceSign = deviceSign,
                )
                lastOutcome = coreOutcome
                if (coreOutcome is CoreLoginOutcome.Ok) break
                // Only fall back to the next username format when retrying with a creditKey.
                if (creditKey.isBlank()) break
            }

            if (lastOutcome !is CoreLoginOutcome.Ok) {
                return@withContext when (lastOutcome) {
                    is CoreLoginOutcome.NeedVerify -> ThunderLoginResult.NeedVerify(
                        creditKey = lastOutcome.creditKey,
                        rawReviewUrl = lastOutcome.rawReviewUrl,
                        deviceSign = lastOutcome.deviceSign,
                        message = if (creditKey.isNotBlank()) {
                            "服务端仍要求安全验证（请确认手机收到并提交最新短信验证码）"
                        } else {
                            "新设备需要完成一次短信安全验证，验证通过后将自动登录"
                        },
                    )
                    is CoreLoginOutcome.Error -> ThunderLoginResult.Failed(lastOutcome.message)
                    is CoreLoginOutcome.Ok -> error("unreachable")
                }
            }

            // Step 2: Obtain captcha_token using Android MD5-chain signature.
            val captchaToken = requestAndroidCaptchaToken(
                action = "POST:/v1/auth/signin/token",
                deviceId = deviceId,
                existingCaptcha = "",
                userId = lastOutcome.userId,
                loginAccount = chosenUser,
            ).getOrElse { err ->
                return@withContext ThunderLoginResult.Failed(err.message ?: "获取迅雷校验凭证失败")
            }

            // Step 3: Exchange sessionID for OAuth2 access_token + refresh_token.
            val signinPayload = buildJsonObject {
                put("client_id", ANDROID_CLIENT_ID)
                put("client_secret", ANDROID_CLIENT_SECRET)
                put("provider", SIGN_PROVIDER)
                put("signin_token", lastOutcome.sessionId)
            }.toString()

            val signinReq = Request.Builder()
                .url("${ThunderDriveProvider.XLUSER_API_URL}/auth/signin/token")
                .post(signinPayload.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", ANDROID_USER_AGENT)
                .header("Accept", "application/json;charset=UTF-8")
                .header("x-device-id", deviceId)
                .header("x-client-id", ANDROID_CLIENT_ID)
                .header("x-client-version", ANDROID_CLIENT_VERSION)
                .header("x-captcha-token", captchaToken)
                .build()

            val (signinCode, signinBody) = client.newCall(signinReq).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
            val signinErr = ThunderDriveProvider.parseApiError(signinBody, signinCode)
            if (signinErr != null || signinCode !in 200..299) {
                return@withContext ThunderLoginResult.Failed(
                    signinErr?.message ?: "换取迅雷令牌失败 (HTTP $signinCode)",
                )
            }

            val root = JSON.parseToJsonElement(signinBody).jsonObject
            val accessToken = root["access_token"]?.jsonPrimitive?.contentOrNull
                ?: return@withContext ThunderLoginResult.Failed("登录响应缺少 access_token")
            val refreshToken = root["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val tokenType = root["token_type"]?.jsonPrimitive?.contentOrNull?.ifBlank { "Bearer" } ?: "Bearer"
            val expiresIn = root["expires_in"]?.jsonPrimitive?.longOrNull ?: 0L
            val userId = root["sub"]?.jsonPrimitive?.contentOrNull
                ?: root["user_id"]?.jsonPrimitive?.contentOrNull
                ?: lastOutcome.userId

            ThunderLoginResult.Success(
                ThunderSession(
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    tokenType = tokenType,
                    clientId = ANDROID_CLIENT_ID,
                    clientSecret = ANDROID_CLIENT_SECRET,
                    deviceId = deviceId,
                    captchaToken = captchaToken,
                    userId = userId,
                    expiresAtMs = if (expiresIn > 0L) System.currentTimeMillis() + expiresIn * 1000L else 0L,
                    clientVersion = ANDROID_CLIENT_VERSION,
                    packageName = ANDROID_PACKAGE_NAME,
                    userAgent = ANDROID_USER_AGENT,
                    downloadUserAgent = ANDROID_DOWNLOAD_USER_AGENT,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            ThunderLoginResult.Failed(t.message ?: "迅雷登录失败，请检查网络")
        }
    }

    private fun performCoreLogin(
        user: String,
        password: String,
        creditKey: String,
        deviceId: String,
        deviceSign: String,
    ): CoreLoginOutcome {
        val corePayload = buildJsonObject {
            put("protocolVersion", "301")
            put("sequenceNo", "1000012")
            put("platformVersion", "10")
            put("isCompressed", "0")
            put("appid", APP_ID)
            put("clientVersion", ANDROID_CLIENT_VERSION)
            put("peerID", "00000000000000000000000000000000")
            put("appName", "ANDROID-$ANDROID_PACKAGE_NAME")
            put("sdkVersion", "512000")
            put("devicesign", deviceSign)
            put("netWorkType", "WIFI")
            put("providerName", "NONE")
            put("deviceModel", "M2004J7AC")
            put("deviceName", "Xiaomi_M2004j7ac")
            put("OSVersion", "12")
            put("creditkey", creditKey)
            put("hl", "zh-CN")
            put("userName", user)
            put("passWord", password)
            put("verifyKey", "")
            put("verifyCode", "")
            put("isMd5Pwd", "0")
        }.toString()

        val coreReq = Request.Builder()
            .url("${ThunderDriveProvider.XLUSER_API_BASE_URL}/xluser.core.login/v3/login")
            .post(corePayload.toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", CORE_LOGIN_USER_AGENT)
            .header("Accept", "application/json;charset=UTF-8")
            .header("x-device-id", deviceId)
            .header("x-client-id", ANDROID_CLIENT_ID)
            .header("x-client-version", ANDROID_CLIENT_VERSION)
            .build()

        val coreBody = client.newCall(coreReq).execute().use { resp ->
            resp.body?.string().orEmpty()
        }
        return parseCoreLoginResponse(coreBody, deviceSign)
    }

    fun buildLoginUsernameCandidates(rawUsername: String, hasCreditKey: Boolean): List<String> {
        val trimmed = rawUsername.trim()
        val bare = trimmed.removePrefix("+86")
        val isCnMobile = bare.length == 11 && bare.all { it.isDigit() }
        if (!isCnMobile) return listOf(trimmed)
        return if (hasCreditKey) {
            listOf("+86$bare", bare)
        } else {
            listOf(bare)
        }
    }

    fun requestAndroidCaptchaToken(
        action: String,
        deviceId: String,
        existingCaptcha: String = "",
        userId: String = "",
        loginAccount: String = "",
    ): Result<String> = runCatching {
        val (timestamp, captchaSign) = computeCaptchaSign(
            clientId = ANDROID_CLIENT_ID,
            clientVersion = ANDROID_CLIENT_VERSION,
            packageName = ANDROID_PACKAGE_NAME,
            deviceId = deviceId,
        )
        val payload = buildJsonObject {
            put("action", action)
            put("captcha_token", existingCaptcha)
            put("client_id", ANDROID_CLIENT_ID)
            put("device_id", deviceId)
            put("meta", buildJsonObject {
                put("client_version", ANDROID_CLIENT_VERSION)
                put("package_name", ANDROID_PACKAGE_NAME)
                put("timestamp", timestamp)
                put("captcha_sign", captchaSign)
                if (userId.isNotBlank()) put("user_id", userId)
                if (loginAccount.isNotBlank()) {
                    when {
                        EMAIL_REGEX.matches(loginAccount) -> put("email", loginAccount)
                        loginAccount.length in 11..18 && loginAccount.all { it.isDigit() || it == '+' } ->
                            put("phone_number", loginAccount)
                        else -> put("username", loginAccount)
                    }
                }
            })
            put("redirect_uri", REDIRECT_URI)
        }.toString()

        val req = Request.Builder()
            .url("${ThunderDriveProvider.XLUSER_API_URL}/shield/captcha/init")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", ANDROID_USER_AGENT)
            .header("Accept", "application/json;charset=UTF-8")
            .header("x-device-id", deviceId)
            .header("x-client-id", ANDROID_CLIENT_ID)
            .header("x-client-version", ANDROID_CLIENT_VERSION)
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("获取迅雷校验凭证失败 (HTTP ${resp.code})")
            }
            val root = JSON.parseToJsonElement(body).jsonObject
            val verifyUrl = root["url"]?.jsonPrimitive?.contentOrNull
            if (!verifyUrl.isNullOrBlank()) {
                throw IOException("迅雷要求完成图形验证，请稍后重试或改用导入凭证")
            }
            root["captcha_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw IOException("迅雷未返回 captcha_token")
        }
    }

    sealed interface CoreLoginOutcome {
        data class Ok(val sessionId: String, val userId: String) : CoreLoginOutcome
        data class NeedVerify(
            val creditKey: String,
            val rawReviewUrl: String,
            val deviceSign: String,
        ) : CoreLoginOutcome
        data class Error(val message: String) : CoreLoginOutcome
    }

    fun parseCoreLoginResponse(body: String, deviceSign: String): CoreLoginOutcome {
        if (body.isBlank()) return CoreLoginOutcome.Error("迅雷登录返回为空")
        val root = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return CoreLoginOutcome.Error("迅雷登录响应解析失败")

        val error = root["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val errorDesc = root["errorDesc"]?.jsonPrimitive?.contentOrNull
            ?: root["error_description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val errorCode = root["errorCode"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            ?: root["error_code"]?.jsonPrimitive?.intOrNull ?: 0

        if (error == "review_panel") {
            val creditKey = root["creditkey"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val rawUrl = root["reviewurl"]?.jsonPrimitive?.contentOrNull.orEmpty()
            return CoreLoginOutcome.NeedVerify(
                creditKey = creditKey,
                rawReviewUrl = rawUrl,
                deviceSign = deviceSign,
            )
        }

        if ((error.isNotEmpty() && !error.equals("success", ignoreCase = true)) || errorCode != 0) {
            return CoreLoginOutcome.Error(errorDesc.ifBlank { "$error ($errorCode)" })
        }

        val sessionId = root["sessionID"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (sessionId.isBlank()) {
            return CoreLoginOutcome.Error("登录成功但未返回 sessionID")
        }
        val userId = root["userID"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return CoreLoginOutcome.Ok(sessionId = sessionId, userId = userId)
    }

    const val REVIEW_CONTAINER_URL = "https://i.xunlei.com/xlcaptcha/android.html"

    fun buildReviewBridgePayloadJson(
        creditKey: String,
        rawReviewUrl: String,
        deviceSign: String,
    ): String = buildJsonObject {
        put("creditkey", creditKey)
        put("reviewurl", rawReviewUrl)
        put("deviceid", deviceSign)
        put("devicesign", deviceSign)
    }.toString()

    fun parseReviewOperationResultCreditKey(rawJson: String): String? {
        val root = runCatching { JSON.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val errCode = root["roErrorCode"]?.jsonPrimitive?.contentOrNull ?: return null
        if (errCode != "0") return null
        return root["roData"]?.jsonObject?.get("creditkey")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    fun stableDeviceIdFor(username: String, password: String): String =
        md5Hex(username.trim().removePrefix("+86") + password)

    fun generateDeviceSign(deviceId: String, packageName: String): String {
        val sha1 = sha1Hex("$deviceId$packageName$APP_ID$APP_KEY")
        val md5 = md5Hex(sha1)
        return "div101.$deviceId$md5"
    }

    fun computeCaptchaSign(
        clientId: String,
        clientVersion: String,
        packageName: String,
        deviceId: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): Pair<String, String> {
        val timestamp = timestampMs.toString()
        var acc = "$clientId$clientVersion$packageName$deviceId$timestamp"
        for (alg in ALGORITHMS) {
            acc = md5Hex(acc + alg)
        }
        return timestamp to "1.$acc"
    }

    private fun md5Hex(input: String): String =
        MessageDigest.getInstance("MD5").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun sha1Hex(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
