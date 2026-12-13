package zed.rainxch.core.data.network.interceptor

import io.ktor.http.HttpMethod
import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnauthorizedInterceptorTest {
    @Test
    fun onlyGitHubProfileReadsCanExpireTheSession() {
        val profile = Url("https://api.github.com/user")
        assertTrue(UnauthorizedInterceptor.isSessionCheck(HttpMethod.Get, profile))
        assertFalse(UnauthorizedInterceptor.isSessionCheck(HttpMethod.Patch, profile))
        listOf(
            "https://api.github.com/repos/example/app/releases",
            "https://api.github.com/user/repos",
            "https://github.com/example/app/releases/download/v1/app.apk",
            "https://example.org/user",
            "http://api.github.com/user",
        ).forEach { url ->
            assertFalse(UnauthorizedInterceptor.isSessionCheck(HttpMethod.Get, Url(url)), url)
        }
    }
}
