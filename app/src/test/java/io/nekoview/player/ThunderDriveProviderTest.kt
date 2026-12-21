package io.nekoview.player

import io.nekoview.player.core.cloud.ThunderDriveProvider
import io.nekoview.player.core.cloud.ThunderQrAuth
import io.nekoview.player.core.cloud.ThunderQrPollResult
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
    fun parsesLiveDeviceCodeAndPollingResponses() {
        val deviceBody = """
            {
              "device_code": "AWsoqIWuYqYJ6qzZ22ljUGPXeZ6SCzYyegCk-jcscd1BN0k4DA",
              "user_code": "AWsoqIVYNVtYJckOcA",
              "expires_in": 120,
              "interval": 2,
              "verification_uri_complete": "https://xluser-ssl.xunlei.com/__/auth/device/?user_code=AWsoqIVYNVtYJckOcA",
              "short_uri_complete": "https://xluser-ssl.xunlei.com/api/v1/reurl?action=scan&code=jRrKy"
            }
        """.trimIndent()
        val qr = ThunderQrAuth.parseDeviceCodeResponse(deviceBody, deviceId = "dev_abc", nowMs = 1_000L)
        assertEquals(
            "https://i.xunlei.com/center/account/personal/qrcode-login?client_id=Xqp0kJBXWhwaTpB6&scope=profile%20offline%20pan%20sso%20user&user_code=AWsoqIVYNVtYJckOcA",
            qr.qrUrl,
        )
        assertEquals("dev_abc", qr.deviceId)
        assertEquals(2, qr.intervalSec)
        assertEquals(121_000L, qr.expiresAtMs)

        val pending = ThunderQrAuth.parsePollResponse(
            httpCode = 400,
            body = """{"error":"authorization_pending","error_code":4050,"error_description":"Precondition Required"}""",
            qrSession = qr,
        )
        assertEquals(ThunderQrPollResult.WaitingScan, pending)

        val confirmed = ThunderQrAuth.parsePollResponse(
            httpCode = 200,
            body = """{"token_type":"Bearer","access_token":"acc_ok","refresh_token":"ref_ok","expires_in":7200,"sub":"u_99"}""",
            qrSession = qr,
            nowMs = 2_000L,
        )
        assertTrue(confirmed is ThunderQrPollResult.Confirmed)
        val sess = (confirmed as ThunderQrPollResult.Confirmed).session
        assertEquals("acc_ok", sess.accessToken)
        assertEquals("ref_ok", sess.refreshToken)
        assertEquals("dev_abc", sess.deviceId)
        assertEquals("u_99", sess.userId)
        assertEquals(7_202_000L, sess.expiresAtMs)
    }
}
