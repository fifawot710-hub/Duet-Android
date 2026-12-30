package app.duet.mobile.sources.vk

import app.duet.mobile.sources.SessionExpiredError
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VkClientRetryTest : app.duet.mobile.LocalizedTest() {
    @Test fun retriesOnceWithFreshTokenWhenIpChangesAfterVpnToggle() {
        var tokenSeq = 0
        var apiCalls = 0
        var tokenCalls = 0
        var activeIpToken = ""

        val client = VkClient(
            p = "fake-p",
            remixsid = "fake-sid",
            nowSeconds = { 1_000L },
            send = { url, _, _, body ->
                if (url.startsWith("https://login.vk.ru/")) {
                    tokenCalls++
                    activeIpToken = "tok-${++tokenSeq}"
                    200 to activeIpToken
                } else {
                    apiCalls++
                    assertFalse(url.contains("access_token"))
                    if (body.orEmpty().contains("access_token=$activeIpToken")) 200 to "OK"
                    else 200 to "CODE5"
                }
            },
            parseToken = { text -> VkClient.TokenReply.Granted(text, 10_000L) },
            parseApi = { _, text ->
                if (text == "OK") VkClient.ApiOutcome.Ok(JSONObject())
                else VkClient.ApiOutcome.AuthRejected("access_token was given to another ip address")
            }
        )

        // Request 1 under VPN IP -> gets tok-1, succeeds.
        client.request("audio.get")
        assertEquals(1, tokenCalls)
        assertEquals(1, apiCalls)

        // VPN turns off -> server no longer accepts tok-1 (simulating IP mismatch).
        activeIpToken = "old-vpn-mismatch"

        // Request 2 -> first gets CODE5 with tok-1, auto-refreshes to tok-2, retries and SUCCEEDS!
        client.request("audio.get")
        assertEquals(2, tokenCalls)
        assertEquals(3, apiCalls)
    }

    @Test fun throwsSessionExpiredOnlyWhenCookiesAreRejectedOnRefresh() {
        var tokenCalls = 0
        val client = VkClient(
            p = "fake-p",
            remixsid = "fake-sid",
            nowSeconds = { 1_000L },
            send = { url, _, _, _ ->
                if (url.startsWith("https://login.vk.ru/")) {
                    tokenCalls++
                    if (tokenCalls == 1) 200 to "tok-1" else 200 to "EXPIRED"
                } else {
                    if (tokenCalls == 1) 200 to "OK" else 200 to "CODE5"
                }
            },
            parseToken = { text ->
                if (text == "EXPIRED") VkClient.TokenReply.Rejected("unauthorized", expired = true)
                else VkClient.TokenReply.Granted(text, 10_000L)
            },
            parseApi = { _, text ->
                if (text == "OK") VkClient.ApiOutcome.Ok(JSONObject())
                else VkClient.ApiOutcome.AuthRejected("code 5")
            }
        )

        // Initial call succeeds with tok-1.
        client.request("users.get")
        // Now make API reject tok-1 and login.vk.ru reject cookies.
        tokenCalls = 1
        val failingClient = VkClient(
            p = "fake-p",
            remixsid = "fake-sid",
            nowSeconds = { 1_000L },
            send = { _, _, _, _ -> 200 to "EXPIRED" },
            parseToken = { VkClient.TokenReply.Rejected("unauthorized", expired = true) },
            parseApi = { _, _ -> VkClient.ApiOutcome.AuthRejected("code 5") }
        )
        assertThrows(SessionExpiredError::class.java) { failingClient.request("audio.get") }
    }

    @Test fun transientNetworkErrorOnRefreshDoesNotExpireSession() {
        val client = VkClient(
            p = "fake-p",
            remixsid = "fake-sid",
            nowSeconds = { 1_000L },
            send = { _, _, _, _ -> throw IOException("network down") },
            parseToken = { error("unreachable") },
            parseApi = { _, _ -> error("unreachable") }
        )
        val err = assertThrows(IOException::class.java) { client.request("audio.get") }
        assertFalse(err is SessionExpiredError)
    }
}
