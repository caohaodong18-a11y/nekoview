package io.nekoview.player

import io.nekoview.player.core.cloud.ThunderAccountAuth
import io.nekoview.player.core.cloud.ThunderDriveProvider
import io.nekoview.player.core.cloud.ThunderSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThunderDriveProviderTest {

    @Test
    fun parsesWebViewLocalStorageBundleWithStringifiedCredentials() {
        val raw = """
            {
              "client_id": "Xqp0kJBXWhwaTpB6",
              "device_id": "wdi10.0123456789abcdef0123456789abcdef9999",
              "credentials": "{\"token_type\":\"Bearer\",\"access_token\":\"acc_123\",\"refresh_token\":\"ref_456\",\"expires_in\":7200,\"sub\":\"uid_789\"}",
              "captcha": "{\"token\":\"ck_abc\",\"expires_in\":300}"
            }
        """.trimIndent()

        val now = 1_700_000_000_000L
        val session = ThunderDriveProvider.parseLoginPayload(raw, nowMs = now).getOrThrow()

        assertEquals("Xqp0kJBXWhwaTpB6", session.clientId)
        assertEquals("0123456789abcdef0123456789abcdef", session.deviceId)
        assertEquals("Bearer", session.tokenType)
        assertEquals("acc_123", session.accessToken)
        assertEquals("ref_456", session.refreshToken)
        assertEquals("ck_abc", session.captchaToken)
        assertEquals("uid_789", session.userId)
        assertEquals(now + 7_200_000L, session.expiresAtMs)
        assertEquals("Bearer acc_123", session.authorizationHeader)
    }

    @Test
    fun parsesDirectCredentialsJsonAndBareRefreshToken() {
        val jsonRaw = """{"access_token":"only_acc","refresh_token":"only_ref"}"""
        val s1 = ThunderDriveProvider.parseLoginPayload(jsonRaw).getOrThrow()
        assertEquals("only_acc", s1.accessToken)
        assertEquals("only_ref", s1.refreshToken)
        assertEquals(ThunderDriveProvider.DEFAULT_WEB_CLIENT_ID, s1.clientId)
        assertTrue(s1.deviceId.length == 32)

        val s2 = ThunderDriveProvider.parseLoginPayload("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.refresh").getOrThrow()
        assertEquals("", s2.accessToken)
        assertEquals("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.refresh", s2.refreshToken)
        assertTrue(s2.isUsable)

        assertTrue(ThunderDriveProvider.parseLoginPayload("   ").isFailure)
        assertTrue(ThunderDriveProvider.parseLoginPayload("{}").isFailure)
        assertTrue(ThunderDriveProvider.parseLoginPayload("short").isFailure)
    }

    @Test
    fun normalizesDeviceIdVariants() {
        assertEquals(
            "abcdef0123456789abcdef0123456789",
            ThunderDriveProvider.normalizeDeviceId("wdi10.ABCDEF0123456789ABCDEF0123456789extrasuffix"),
        )
        assertEquals(
            "custom_id",
            ThunderDriveProvider.normalizeDeviceId("WDI10.custom_id.part2"),
        )
        assertEquals("", ThunderDriveProvider.normalizeDeviceId("   "))
    }

    @Test
    fun parsesFileListSortingFoldersFirstAndStringSizes() {
        val body = """
            {
              "kind": "drive#fileList",
              "next_page_token": "tok_page_2",
              "files": [
                {
                  "kind": "drive#file",
                  "id": "f2",
                  "name": "B_Episode_02.mkv",
                  "size": "2147483648",
                  "modified_time": "2026-12-01T10:00:00Z",
                  "thumbnail_link": "https://thumb.example/ep2.jpg"
                },
                {
                  "kind": "drive#folder",
                  "id": "d1",
                  "name": "Season 01",
                  "size": "0",
                  "modified_time": "2026-12-02T10:00:00Z"
                },
                {
                  "kind": "drive#file",
                  "id": "f1",
                  "name": "a_episode_01.mkv",
                  "size": "1048576",
                  "thumbnail_link": ""
                }
              ]
            }
        """.trimIndent()

        val (entries, nextToken) = ThunderDriveProvider.parseFileListResponse(body, displayParentId = "root_x")
        assertEquals("tok_page_2", nextToken)
        assertEquals(3, entries.size)
        assertTrue(entries[0].isDirectory)
        assertEquals("Season 01", entries[0].name)
        assertEquals("root_x", entries[0].parentId)

        assertFalse(entries[1].isDirectory)
        assertEquals("a_episode_01.mkv", entries[1].name)
        assertEquals(1048576L, entries[1].sizeBytes)
        assertNull(entries[1].thumbnailUrl)

        assertFalse(entries[2].isDirectory)
        assertEquals("B_Episode_02.mkv", entries[2].name)
        assertEquals(2147483648L, entries[2].sizeBytes)
        assertEquals("https://thumb.example/ep2.jpg", entries[2].thumbnailUrl)
        assertTrue(entries[2].updatedAtMs > 0L)
    }

    @Test
    fun resolvesOriginalWebContentLinkAndFallsBackToOriginMedia() {
        val now = 1_700_000_000_000L
        val futureSec = (now / 1000L) + 3600L

        val withWebLink = """
            {
              "web_content_link": "https://cdn.xunlei.com/raw.mkv?e=$futureSec",
              "medias": [
                { "is_origin": false, "link": { "url": "https://cdn.xunlei.com/transcode.mp4" } }
              ]
            }
        """.trimIndent()
        val s1 = ThunderDriveProvider.parsePlaybackStream(withWebLink, "UA/1.0", nowMs = now)
        assertEquals("https://cdn.xunlei.com/raw.mkv?e=$futureSec", s1.url)
        assertEquals("UA/1.0", s1.userAgent)
        assertEquals(futureSec * 1000L, s1.expiresAtMs)

        val fallbackToOrigin = """
            {
              "web_content_link": "",
              "medias": [
                { "is_origin": false, "link": { "url": "https://cdn.xunlei.com/720p.mp4" } },
                { "is_origin": true, "link": { "url": "https://cdn.xunlei.com/origin.mkv", "expire": "2026-12-31T00:00:00Z" } }
              ]
            }
        """.trimIndent()
        val s2 = ThunderDriveProvider.parsePlaybackStream(fallbackToOrigin, "UA/2.0", nowMs = now)
        assertEquals("https://cdn.xunlei.com/origin.mkv", s2.url)
        assertEquals(ThunderDriveProvider.THUNDER_WEB_URL, s2.headers["Referer"])
        assertEquals("thunder", s2.providerId)

        // Android client sessions omit Web Referer and preserve origin media links as fallback URLs.
        val withOriginFallback = """
            {
              "size": "4294967296",
              "web_content_link": "https://dl.xunlei.com/raw.mkv?e=$futureSec",
              "medias": [
                { "is_origin": true, "link": { "url": "https://cdn-media.xunlei.com/origin.mkv" } },
                { "is_origin": false, "link": { "url": "https://cdn-media.xunlei.com/720p.mp4" } }
              ]
            }
        """.trimIndent()
        val s3 = ThunderDriveProvider.parsePlaybackStream(
            body = withOriginFallback,
            userAgent = ThunderAccountAuth.ANDROID_DOWNLOAD_USER_AGENT,
            nowMs = now,
            includeWebReferer = false,
        )
        assertEquals("https://dl.xunlei.com/raw.mkv?e=$futureSec", s3.url)
        assertEquals(listOf("https://cdn-media.xunlei.com/origin.mkv"), s3.fallbackUrls)
        assertTrue(s3.headers.isEmpty())
        assertEquals(4294967296L, s3.knownSizeBytes)
        assertEquals("thunder", s3.providerId)

        // Regression: Thunder commonly returns `"link": null` inside medias[] or `"medias": null` (JsonNull).
        val withNullMediaLink = """
            {
              "size": "1073741824",
              "web_content_link": "https://dl.xunlei.com/raw-null-safe.mkv?e=$futureSec",
              "medias": [
                { "is_origin": false, "link": null },
                null,
                { "is_origin": true, "link": { "url": "https://cdn-media.xunlei.com/origin2.mkv", "expire": null } }
              ]
            }
        """.trimIndent()
        val s4 = ThunderDriveProvider.parsePlaybackStream(withNullMediaLink, "UA/3.0", nowMs = now, includeWebReferer = false)
        assertEquals("https://dl.xunlei.com/raw-null-safe.mkv?e=$futureSec", s4.url)
        assertEquals(listOf("https://cdn-media.xunlei.com/origin2.mkv"), s4.fallbackUrls)

        val withNullMediasField = """
            {
              "web_content_link": "https://dl.xunlei.com/only-web.mkv",
              "medias": null
            }
        """.trimIndent()
        val s5 = ThunderDriveProvider.parsePlaybackStream(withNullMediasField, "UA/3.0", nowMs = now)
        assertEquals("https://dl.xunlei.com/only-web.mkv", s5.url)
        assertTrue(s5.fallbackUrls.isEmpty())

        // High-speed VIP VOD mode prefers the highest-quality "原始画质" media stream (0 HTTP 503 ~10 MB/s)
        // and never mixes incompatible-size web_content_link into fallbacks; falls back cleanly if medias is empty.
        val withVodOptions = """
            {
              "size": "28842310000",
              "web_content_link": "https://dl.xunlei.com/27gb-remux.mkv?e=$futureSec",
              "medias": [
                { "is_origin": false, "media_name": "高清 720P", "video": { "bit_rate": 680000 }, "link": { "url": "https://vod.xunlei.com/720p.mp4" } },
                { "is_origin": false, "media_name": "原始画质", "video": { "bit_rate": 4233599 }, "link": { "url": "https://vod.xunlei.com/raw-vod.mp4" } },
                { "is_origin": false, "media_name": "超清 1080P", "video": { "bit_rate": 1135380 }, "link": { "url": "https://vod.xunlei.com/1080p.mp4" } }
              ]
            }
        """.trimIndent()
        val vodStream = ThunderDriveProvider.parsePlaybackStream(
            body = withVodOptions,
            userAgent = ThunderAccountAuth.ANDROID_DOWNLOAD_USER_AGENT,
            nowMs = now,
            includeWebReferer = false,
            preferVodStream = true,
        )
        assertEquals("https://vod.xunlei.com/raw-vod.mp4", vodStream.url)
        assertEquals("thunder_vod", vodStream.providerId)
        assertTrue(vodStream.fallbackUrls.isEmpty())
        assertEquals(-1L, vodStream.knownSizeBytes)

        val vodFallbackToOriginal = ThunderDriveProvider.parsePlaybackStream(
            body = withNullMediasField,
            userAgent = "UA/3.0",
            nowMs = now,
            preferVodStream = true,
        )
        assertEquals("https://dl.xunlei.com/only-web.mkv", vodFallbackToOriginal.url)
        assertEquals("thunder", vodFallbackToOriginal.providerId)
    }

    @Test
    fun parsesApiErrorsAndTokenRefreshResponse() {
        assertNull(ThunderDriveProvider.parseApiError("""{"files":[]}""", 200))
        assertNull(ThunderDriveProvider.parseApiError("""{"error":"success","error_code":0}""", 200))

        val err = ThunderDriveProvider.parseApiError(
            """{"error_code":9,"error":"captcha_invalid","error_description":"验证码已过期"}""",
            400,
        )
        assertNotNull(err)
        assertEquals(9, err?.errorCode)
        assertTrue(err?.message?.contains("验证码已过期") == true)

        val prev = ThunderSession(
            accessToken = "old_acc",
            refreshToken = "old_ref",
            deviceId = "dev1",
            userId = "u1",
        )
        val updated = ThunderDriveProvider.parseTokenRefreshResponse(
            body = """{"access_token":"new_acc","token_type":"Bearer","expires_in":3600}""",
            previous = prev,
            nowMs = 1_000L,
        )
        assertEquals("new_acc", updated.accessToken)
        assertEquals("old_ref", updated.refreshToken)
        assertEquals("dev1", updated.deviceId)
        assertEquals("u1", updated.userId)
        assertEquals(3_601_000L, updated.expiresAtMs)

        assertEquals(
            "GET:/drive/v1/files/abc123",
            ThunderDriveProvider.buildCaptchaAction("get", "https://api-pan.xunlei.com/drive/v1/files/abc123?space="),
        )
    }

    @Test
    fun parsesCoreLoginOutcomesAndComputesDeviceAndCaptchaSigns() {
        val devId = ThunderAccountAuth.stableDeviceIdFor("13800000000", "secret")
        assertEquals(devId, ThunderAccountAuth.stableDeviceIdFor("+8613800000000", "secret"))
        assertEquals(32, devId.length)
        assertEquals(
            listOf("13800000000"),
            ThunderAccountAuth.buildLoginUsernameCandidates("13800000000", hasCreditKey = false),
        )
        assertEquals(
            listOf("+8613800000000", "13800000000"),
            ThunderAccountAuth.buildLoginUsernameCandidates("13800000000", hasCreditKey = true),
        )
        assertEquals(
            listOf("user@example.com"),
            ThunderAccountAuth.buildLoginUsernameCandidates("user@example.com", hasCreditKey = true),
        )
        val devSign = ThunderAccountAuth.generateDeviceSign(devId, ThunderAccountAuth.ANDROID_PACKAGE_NAME)
        assertTrue(devSign.startsWith("div101.$devId"))
        assertEquals("div101.".length + 32 + 32, devSign.length)

        val (ts, capSign) = ThunderAccountAuth.computeCaptchaSign(
            clientId = ThunderAccountAuth.ANDROID_CLIENT_ID,
            clientVersion = ThunderAccountAuth.ANDROID_CLIENT_VERSION,
            packageName = ThunderAccountAuth.ANDROID_PACKAGE_NAME,
            deviceId = devId,
            timestampMs = 1_700_000_000_000L,
        )
        assertEquals("1700000000000", ts)
        assertTrue(capSign.startsWith("1."))
        assertEquals(34, capSign.length)

        val wrongPwd = ThunderAccountAuth.parseCoreLoginResponse(
            """{"creditkey":"ck0.abc","error":"password_wrong","errorCode":"3","errorDesc":"帐号或密码错误，请重新输入[3]"}""",
            deviceSign = devSign,
        )
        assertTrue(wrongPwd is ThunderAccountAuth.CoreLoginOutcome.Error)
        assertTrue((wrongPwd as ThunderAccountAuth.CoreLoginOutcome.Error).message.contains("帐号或密码错误"))

        val review = ThunderAccountAuth.parseCoreLoginResponse(
            """{"error":"review_panel","creditkey":"ck0.xyz","reviewurl":"https://xluser-ssl.xunlei.com/verify?t=1"}""",
            deviceSign = devSign,
        )
        assertTrue(review is ThunderAccountAuth.CoreLoginOutcome.NeedVerify)
        val nv = review as ThunderAccountAuth.CoreLoginOutcome.NeedVerify
        assertEquals("ck0.xyz", nv.creditKey)
        assertEquals("https://xluser-ssl.xunlei.com/verify?t=1", nv.rawReviewUrl)
        assertEquals(devSign, nv.deviceSign)

        val bridgePayload = ThunderAccountAuth.buildReviewBridgePayloadJson(
            creditKey = nv.creditKey,
            rawReviewUrl = nv.rawReviewUrl,
            deviceSign = nv.deviceSign,
        )
        assertTrue(bridgePayload.contains("\"creditkey\":\"ck0.xyz\""))
        assertTrue(bridgePayload.contains("\"devicesign\":\"$devSign\""))

        assertEquals(
            "ck0.new_verified",
            ThunderAccountAuth.parseReviewOperationResultCreditKey(
                """{"roCommand":"android_review","roErrorCode":"0","roData":{"creditkey":"ck0.new_verified"}}""",
            ),
        )
        assertNull(
            ThunderAccountAuth.parseReviewOperationResultCreditKey(
                """{"roCommand":"android_review","roErrorCode":"30001"}""",
            ),
        )

        val ok = ThunderAccountAuth.parseCoreLoginResponse(
            """{"sessionID":"sid_ok","userID":"123456","errorCode":"0"}""",
            deviceSign = devSign,
        )
        assertEquals(ThunderAccountAuth.CoreLoginOutcome.Ok("sid_ok", "123456"), ok)
    }
}
