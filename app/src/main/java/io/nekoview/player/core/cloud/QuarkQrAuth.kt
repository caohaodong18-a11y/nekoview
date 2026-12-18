package io.nekoview.player.core.cloud

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

data class QuarkQrSession(
    val token: String,
    val requestId: String,
    val qrUrl: String,
)

sealed interface QuarkQrPollResult {
    data object WaitingScan : QuarkQrPollResult
    data object ScannedWaitingConfirm : QuarkQrPollResult
    data object Expired : QuarkQrPollResult
    data class Confirmed(val cookie: String) : QuarkQrPollResult
    data class Failed(val message: String) : QuarkQrPollResult
}

/**
 * Native headless Quark Cloud Drive QR login client (via uop.quark.cn CAS API).
 * Eliminates fragile WebView rendering quirks and produces a crisp native QR code.
 */
object QuarkQrAuth {

    private const val CLIENT_ID = "532"
    private const val API_VERSION = "1.2"
    private const val CAS_BASE = "https://uop.quark.cn/cas/ajax"
    const val MODERN_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun requestQrSession(): Result<QuarkQrSession> = withContext(Dispatchers.IO) {
        runCatching {
            val requestId = UUID.randomUUID().toString()
            val url = "$CAS_BASE/getTokenForQrcodeLogin?client_id=$CLIENT_ID&v=$API_VERSION&request_id=$requestId"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", MODERN_CHROME_UA)
                .header("Referer", "https://pan.quark.cn/")
                .header("Accept", "application/json, text/plain, */*")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("请求夸克二维码失败 (HTTP ${resp.code})")
                }
                val root = json.parseToJsonElement(body).jsonObject
                val status = root["status"]?.jsonPrimitive?.intOrNull ?: -1
                val token = root["data"]?.jsonObject
                    ?.get("members")?.jsonObject
                    ?.get("token")?.jsonPrimitive?.contentOrNull
                if (status != 2000000 || token.isNullOrBlank()) {
                    val msg = root["message"]?.jsonPrimitive?.contentOrNull ?: "未获取到登录 Token ($status)"
                    throw IOException(msg)
                }
                val qrUrl = "https://su.quark.cn/4_eMHBJ?token=$token&client_id=$CLIENT_ID"
                QuarkQrSession(token = token, requestId = requestId, qrUrl = qrUrl)
            }
        }
    }

    suspend fun pollSession(session: QuarkQrSession): QuarkQrPollResult = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$CAS_BASE/getServiceTicketByQrcodeToken?client_id=$CLIENT_ID&v=$API_VERSION&token=${session.token}&request_id=${session.requestId}"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", MODERN_CHROME_UA)
                .header("Referer", "https://pan.quark.cn/")
                .header("Accept", "application/json, text/plain, */*")
                .build()

            val (status, message, ticket) = client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext QuarkQrPollResult.Failed("轮询扫码状态失败 (HTTP ${resp.code})")
                }
                val root = json.parseToJsonElement(body).jsonObject
                Triple(
                    root["status"]?.jsonPrimitive?.intOrNull ?: -1,
                    root["message"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    root["data"]?.jsonObject
                        ?.get("members")?.jsonObject
                        ?.get("service_ticket")?.jsonPrimitive?.contentOrNull,
                )
            }

            when (status) {
                50004001 -> QuarkQrPollResult.WaitingScan
                50004003 -> QuarkQrPollResult.ScannedWaitingConfirm
                50004002 -> QuarkQrPollResult.Expired
                2000000 -> {
                    if (ticket.isNullOrBlank()) {
                        QuarkQrPollResult.Failed("已确认登录但未返回 service_ticket")
                    } else {
                        exchangeTicketForCookie(ticket)
                    }
                }
                else -> QuarkQrPollResult.Failed(message.ifBlank { "扫码状态异常 ($status)" })
            }
        }.getOrElse { err ->
            QuarkQrPollResult.Failed(err.message ?: "网络异常")
        }
    }

    private fun exchangeTicketForCookie(serviceTicket: String): QuarkQrPollResult {
        val cookieMap = linkedMapOf<String, String>()
        val collectCookies = { headers: List<String> ->
            headers.forEach { raw ->
                val pair = raw.substringBefore(';').trim()
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val key = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (value.isNotEmpty() && !value.equals("deleted", ignoreCase = true)) {
                        cookieMap[key] = value
                    }
                }
            }
        }

        // Step 1: Exchange service ticket on pan.quark.cn/account/info
        val accountReq = Request.Builder()
            .url("https://pan.quark.cn/account/info?st=$serviceTicket&lw=scan")
            .get()
            .header("User-Agent", MODERN_CHROME_UA)
            .header("Referer", "https://pan.quark.cn/")
            .build()

        client.newCall(accountReq).execute().use { resp ->
            collectCookies(resp.headers("Set-Cookie"))
        }

        // Step 2: Touch drive-pc endpoint to harvest __puus if issued separately
        val initialCookie = cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
        if (initialCookie.isNotBlank()) {
            val touchReq = Request.Builder()
                .url("${QuarkDriveProvider.API_BASE}/config?pr=ucpro&fr=pc")
                .get()
                .header("User-Agent", QuarkDriveProvider.QUARK_USER_AGENT)
                .header("Referer", QuarkDriveProvider.QUARK_REFERER)
                .header("Cookie", initialCookie)
                .build()
            runCatching {
                client.newCall(touchReq).execute().use { resp ->
                    collectCookies(resp.headers("Set-Cookie"))
                }
            }
        }

        val finalCookie = cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
        return if (finalCookie.isNotBlank()) {
            QuarkQrPollResult.Confirmed(finalCookie)
        } else {
            QuarkQrPollResult.Failed("换取夸克登录 Cookie 失败，请改用网页登录或粘贴 Cookie")
        }
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val rowOffset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }
}
