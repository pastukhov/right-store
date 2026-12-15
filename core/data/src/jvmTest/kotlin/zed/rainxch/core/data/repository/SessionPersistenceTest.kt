package zed.rainxch.core.data.repository

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import zed.rainxch.core.data.cache.CacheManager
import zed.rainxch.core.data.cache.CacheManagerTest.FakeCacheDao
import zed.rainxch.core.data.data_source.TokenStore
import zed.rainxch.core.data.dto.GithubDeviceTokenSuccessDto
import zed.rainxch.core.data.network.interceptor.UnauthorizedInterceptor
import zed.rainxch.core.domain.logging.KomiStoreLogger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class SessionPersistenceTest {
    private val saved = Clock.System.now() - 1.days
    private val store = SessionTokens(GithubDeviceTokenSuccessDto("fixture", "bearer", savedAtEpochMillis = saved.toEpochMilliseconds()))
    private var status = HttpStatusCode.OK
    private var confirmations = 0
    private var message = "Bad credentials"
    private val session: UserSessionRepositoryImpl by lazy {
        UserSessionRepositoryImpl(store, CacheManager(FakeCacheDao()), { client }, SilentLogger)
    }
    private val client: HttpClient =
        HttpClient(
            MockEngine { request ->
                if (request.attributes.contains(UnauthorizedInterceptor.confirmation)) {
                    confirmations++
                    respond("""{"message":"$message"}""", status, headersOf("X-GitHub-Request-Id", "test"))
                } else {
                    respond("Unauthorized", HttpStatusCode.Unauthorized)
                }
            },
        ) {
            defaultRequest { header(HttpHeaders.Authorization, "Bearer fixture") }
            install(UnauthorizedInterceptor) { userSessionRepository = session }
        }

    @AfterTest
    fun closeClient() = client.close()

    @Test
    fun onlyConfirmedBadCredentialsClearToken() =
        runBlocking {
            status = HttpStatusCode.Unauthorized
            message = "Temporary gateway error"
            repeat(2) { session.notifySessionExpired("fixture") }
            assertTrue(session.isUserLoggedIn().first())
            message = "Bad credentials"
            repeat(2) { session.notifySessionExpired("fixture") }
            assertFalse(session.isUserLoggedIn().first())
        }

    @Test
    fun simultaneousProfileFailuresAfterOvernightRestartKeepSession() =
        runBlocking {
            session.primeSession()
            assertTrue(session.isUserLoggedIn().first())
            List(3) { async { client.get("https://api.github.com/user") } }.awaitAll()
            assertEquals(1, confirmations)
            assertTrue(session.isUserLoggedIn().first())
            assertTrue(session.lastKnownSession?.isLoggedIn == true)
            session.logout()
            assertFalse(session.isUserLoggedIn().first())
        }

    private class SessionTokens(
        initial: GithubDeviceTokenSuccessDto,
    ) : TokenStore {
        private val token = MutableStateFlow<GithubDeviceTokenSuccessDto?>(initial)

        override fun tokenFlow() = token

        override suspend fun currentToken() = token.value

        override fun blockingCurrentToken() = token.value

        override suspend fun save(token: GithubDeviceTokenSuccessDto) {
            this.token.value = token
        }

        override suspend fun clear() {
            token.value = null
        }

        override suspend fun isTokenExpired() = token.value == null
    }

    private object SilentLogger : KomiStoreLogger {
        override fun debug(message: String) = Unit

        override fun info(message: String) = Unit

        override fun warn(message: String) = Unit

        override fun error(
            message: String,
            throwable: Throwable?,
        ) = Unit
    }
}
