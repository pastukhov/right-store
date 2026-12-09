package zed.rainxch.auth.data.network

import io.ktor.client.plugins.HttpRequestTimeoutException
import zed.rainxch.auth.data.repository.toDevicePollFailure
import zed.rainxch.auth.domain.repository.AuthException
import zed.rainxch.auth.domain.repository.DevicePollResult
import zed.rainxch.auth.domain.repository.DevicePollResult.RetryReason
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class DeviceFlowResponseTest {
    @Test
    fun decodes_github_protocol_results_across_http_statuses() {
        assertEquals(DevicePollResult.Pending, decodeDevicePoll(200, null, """{"error":"authorization_pending"}"""))
        assertEquals(
            DevicePollResult.Retry(RetryReason.SlowDown, 10_000),
            decodeDevicePoll(400, "10", """{"error":"slow_down"}"""),
        )
        assertIs<AuthException.Denied>(
            assertIs<DevicePollResult.Failed>(decodeDevicePoll(403, null, """{"error":"access_denied"}""")).error,
        )
        assertIs<AuthException.CodeExpired>(
            assertIs<DevicePollResult.Failed>(decodeDevicePoll(400, null, """{"error":"expired_token"}""")).error,
        )
    }

    @Test
    fun rate_limits_and_outages_can_return_non_json() {
        assertEquals(
            DevicePollResult.Retry(RetryReason.RateLimited, 30_000),
            decodeDevicePoll(429, "Thu, 01 Jan 1970 00:00:30 GMT", "<html>retry</html>", nowMs = 0),
        )
        for (status in listOf(408, 500, 502, 503)) {
            assertEquals(DevicePollResult.Retry(RetryReason.Server), decodeDevicePoll(status, null, "unavailable"))
        }
        assertEquals(DevicePollResult.Retry(RetryReason.Network), UnknownHostException().toDevicePollFailure())
        assertEquals(
            DevicePollResult.Retry(RetryReason.Network),
            HttpRequestTimeoutException("https://github.com/", 10_000).toDevicePollFailure(),
        )
    }

    @Test
    fun success_requires_a_nonempty_token() {
        val payload = """{"access_token":"fixture","token_type":"bearer"}"""
        val result = assertIs<DevicePollResult.Success>(decodeDevicePoll(200, null, payload))
        assertEquals("fixture", result.token.accessToken)
        assertIs<DevicePollResult.Failed>(decodeDevicePoll(200, null, """{"access_token":"","token_type":"bearer"}"""))
        assertIs<DevicePollResult.Failed>(decodeDevicePoll(200, null, "not json"))
    }

    @Test
    fun issued_code_has_default_interval_and_a_valid_verification_url() {
        val response =
            """
            {
                "device_code":"test","user_code":"TEST-1234",
                "verification_uri":"https://github.com/login/device","expires_in":900
            }
            """.trimIndent()
        val code = decodeDeviceStart(200, response)
        assertEquals(5, code.intervalSec)
        assertEquals(900, code.expiresInSec)
        assertFailsWith<AuthException> { decodeDeviceStart(200, response.replace("github.com", "example.com")) }
        assertFailsWith<AuthException> { decodeDeviceStart(200, response.replace("900", "0")) }
    }
}
