package zed.rainxch.githubstore.auth

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import zed.rainxch.auth.data.network.GitHubAuthApi
import zed.rainxch.core.data.data_source.TokenStore
import zed.rainxch.core.data.repository.UserSessionRepositoryImpl
import zed.rainxch.core.domain.model.settings.ProxyConfig
import zed.rainxch.core.domain.repository.UserSessionRepository
import zed.rainxch.core.presentation.testing.KomiTestTags
import zed.rainxch.githubstore.MainActivity
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class TelevisionDeviceSignInTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun approval_finishes_with_the_tv_in_foreground_without_manual_polling() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK))
        val tokenStore = GlobalContext.get().get<TokenStore>()
        assumeTrue("Requires an emulator signed out of Right Store", runBlocking { tokenStore.currentToken() == null })

        val polls = AtomicInteger()
        val fakeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val overrides =
            module {
                single {
                    GitHubAuthApi(MutableStateFlow(ProxyConfig.None), fakeScope) {
                        fixtureClient(polls)
                    }
                }
                single<UserSessionRepository> {
                    val client = fixtureClient(polls)
                    UserSessionRepositoryImpl(
                        tokenStore = get(),
                        cacheManager = get(),
                        httpClientProvider = { client },
                        logger = get(),
                    )
                }
            }

        loadKoinModules(overrides)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("Profile")
                dismissBlockingOverlays()
                compose.onNodeWithText("Profile").performClick()
                waitForText("Login")
                compose.onNodeWithText("Login").performClick()
                waitForText("Sign in with GitHub")
                compose.onNodeWithText("Sign in with GitHub").performClick()

                waitForText(USER_CODE)
                waitForText("Open https://github.com/login/device on this device or another device.")

                // The second response represents approval on the phone. The TV remains in place.
                compose.waitUntil(30_000) {
                    !hasText(USER_CODE) && hasText("Profile") && hasText("Library")
                }
                assertTrue(polls.get() == 2)
                assertTrue(runBlocking { tokenStore.currentToken()?.accessToken == SYNTHETIC_TOKEN })
                compose.onNodeWithText("Profile").performClick()
                waitForText("Fixture Television Account")
            }
        } finally {
            fakeScope.cancel()
            unloadKoinModules(overrides)
            runBlocking {
                if (tokenStore.currentToken()?.accessToken == SYNTHETIC_TOKEN) tokenStore.clear()
            }
        }
    }

    private fun fixtureClient(polls: AtomicInteger): HttpClient =
        HttpClient(
            MockEngine { request ->
                val body =
                    when (request.url.encodedPath) {
                        "/login/device/code" -> {
                            """
                            {
                                "device_code":"test-device","user_code":"$USER_CODE",
                                "verification_uri":"https://github.com/login/device","interval":2,"expires_in":55
                            }
                            """.trimIndent()
                        }

                        "/login/oauth/access_token" -> {
                            if (polls.incrementAndGet() == 1) {
                                """{"error":"authorization_pending"}"""
                            } else {
                                """{"access_token":"$SYNTHETIC_TOKEN","token_type":"bearer"}"""
                            }
                        }

                        "/user" -> {
                            """
                            {
                                "id":28,"login":"fixture-tv","name":"Fixture Television Account",
                                "avatar_url":"","html_url":"","followers":0,"following":0,"public_repos":0
                            }
                            """.trimIndent()
                        }

                        else -> {
                            error("Unexpected fixture request path: ${request.url.encodedPath}")
                        }
                    }
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ) {
            defaultRequest { url("https://api.github.com") }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }

    private fun hasText(value: String): Boolean =
        compose.onAllNodesWithText(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitForText(value: String) {
        compose.waitUntil(30_000) { hasText(value) }
    }

    private fun dismissBlockingOverlays() {
        for (tag in listOf(KomiTestTags.WHATS_NEW_DISMISS, KomiTestTags.RATE_LIMIT_DISMISS)) {
            if (compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag(tag, useUnmergedTree = true).performClick()
            }
        }
    }

    private companion object {
        const val USER_CODE = "TEST-CODE"
        const val SYNTHETIC_TOKEN = "fixture-device-login-token"
    }
}
