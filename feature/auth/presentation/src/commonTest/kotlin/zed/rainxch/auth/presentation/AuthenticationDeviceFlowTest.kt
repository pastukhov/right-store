package zed.rainxch.auth.presentation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import zed.rainxch.auth.domain.repository.AuthException
import zed.rainxch.auth.domain.repository.AuthPath
import zed.rainxch.auth.domain.repository.AuthenticationRepository
import zed.rainxch.auth.domain.repository.DeviceFlowStart
import zed.rainxch.auth.domain.repository.DevicePollResult
import zed.rainxch.auth.domain.repository.DevicePollResult.RetryReason
import zed.rainxch.auth.domain.repository.PollOutcome
import zed.rainxch.auth.domain.repository.WebAuthRegistration
import zed.rainxch.auth.presentation.model.AuthError
import zed.rainxch.auth.presentation.model.AuthLoginState
import zed.rainxch.core.domain.helpers.BrowserHelper
import zed.rainxch.core.domain.helpers.ClipboardHelper
import zed.rainxch.core.domain.logging.KomiStoreLogger
import zed.rainxch.core.domain.model.account.github.GithubDeviceStart
import zed.rainxch.core.domain.model.account.github.GithubDeviceTokenSuccess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AuthenticationDeviceFlowTest {
    @Test
    fun manual_and_resume_share_one_request_and_respect_the_interval() =
        deviceTest {
            start()
            viewModel.onAction(AuthenticationAction.StartLogin)
            requestPoll()
            advance(4_999)
            assertEquals(0, repository.polls)

            advance(1)
            assertEquals(1, repository.polls)
            requestPoll()
            assertEquals(1, repository.maxInFlight)
            assertEquals(1, repository.starts)
            assertTrue(viewModel.state.value.isPolling)

            respond(DevicePollResult.Pending)
            requestPoll()
            advance(4_999)
            assertEquals(1, repository.polls)
            advance(1)
            assertEquals(2, repository.polls)
        }

    @Test
    fun temporary_failure_preserves_the_code_and_recovery_only_navigates_once() =
        deviceTest {
            start()
            advance(5_000)
            respond(DevicePollResult.Retry(RetryReason.Network))
            val prompt = assertIs<AuthLoginState.DevicePrompt>(viewModel.state.value.loginState)
            assertEquals(START.userCode, prompt.start.userCode)
            assertTrue(savedState.contains("right_store_device_code"))

            requestPoll()
            advance(9_999)
            assertEquals(1, repository.polls)
            advance(1)
            respond(DevicePollResult.Success(TOKEN))

            assertEquals(1, repository.savedTokens)
            assertFalse(savedState.contains("right_store_device_code"))
            assertIs<AuthLoginState.LoggedIn>(viewModel.state.value.loginState)
            assertEquals(listOf<AuthenticationEvents>(AuthenticationEvents.OnNavigateToMain), events)
        }

    @Test
    fun restore_keeps_slow_down_and_retry_after() =
        deviceTest {
            start()
            advance(5_000)
            respond(DevicePollResult.Retry(RetryReason.SlowDown, retryAfterMs = 25_000))
            advance(12_000)
            recreateViewModel()
            requestPoll()
            advance(12_999)
            assertEquals(1, repository.polls)
            advance(1)
            assertEquals(2, repository.polls)
            respond(DevicePollResult.Pending)
            advance(9_999)
            assertEquals(2, repository.polls)
            advance(1)
            assertEquals(3, repository.polls)
        }

    @Test
    fun timeout_cancels_the_in_flight_request_without_saving_a_late_token() =
        deviceTest(expiresIn = 8) {
            start()
            advance(5_000)
            assertEquals(1, repository.inFlight)
            advance(3_000)
            respond(DevicePollResult.Success(TOKEN))

            assertEquals(0, repository.inFlight)
            assertEquals(0, repository.savedTokens)
            assertEquals(AuthLoginState.Error(AuthError.CodeExpired), viewModel.state.value.loginState)
            assertFalse(savedState.contains("right_store_device_code"))
        }

    @Test
    fun a_token_saved_by_another_signin_cannot_be_overwritten_by_the_old_poll() =
        deviceTest {
            start()
            advance(5_000)
            repository.accessTokenFlow.value = "other-fixture-token"
            scope.runCurrent()
            respond(DevicePollResult.Success(TOKEN))
            advance(20_000)

            assertEquals(1, repository.polls)
            assertEquals(0, repository.savedTokens)
            assertEquals("other-fixture-token", repository.accessTokenFlow.value)
            assertEquals(listOf<AuthenticationEvents>(AuthenticationEvents.OnNavigateToMain), events)
        }

    @Test
    fun terminal_denial_ends_polling_and_clears_the_restoration_state() =
        deviceTest {
            start()
            advance(5_000)
            respond(DevicePollResult.Failed(AuthException.Denied()))
            requestPoll()
            advance(30_000)

            assertEquals(1, repository.polls)
            assertEquals(AuthLoginState.Error(AuthError.Denied), viewModel.state.value.loginState)
            assertFalse(savedState.contains("right_store_device_code"))
        }

    @Test
    fun a_missing_browser_leaves_the_code_and_the_verification_address_on_screen() =
        deviceTest {
            start()
            val prompt = assertIs<AuthLoginState.DevicePrompt>(viewModel.state.value.loginState)
            viewModel.onAction(AuthenticationAction.OpenGitHub(prompt.start))
            scope.runCurrent()

            assertEquals(START.verificationUri, browserUrl)
            assertTrue(viewModel.state.value.browserUnavailable)
            assertEquals(prompt, viewModel.state.value.loginState)
        }

    @Test
    fun cancelled_copy_preserves_success_while_a_clipboard_failure_clears_it() =
        deviceTest {
            start()
            val prompt = assertIs<AuthLoginState.DevicePrompt>(viewModel.state.value.loginState)
            val copy = AuthenticationAction.CopyCode(prompt.start)
            viewModel.onAction(copy)
            scope.runCurrent()
            assertTrue(viewModel.state.value.copied)

            copyFailure = CancellationException()
            viewModel.onAction(copy)
            scope.runCurrent()
            assertTrue(viewModel.state.value.copied)

            assertTrue(logger.messages.isEmpty())
            copyFailure = IllegalStateException(START.userCode)
            viewModel.onAction(copy)
            scope.runCurrent()
            assertFalse(viewModel.state.value.copied)
            val diagnostic = logger.messages.single()
            assertTrue("IllegalStateException" in diagnostic)
            assertFalse(START.userCode in diagnostic)
            assertEquals(prompt, viewModel.state.value.loginState)
        }

    private fun deviceTest(
        expiresIn: Int = 90,
        block: Fixture.() -> Unit,
    ) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture(this, expiresIn)
        try {
            fixture.block()
        } finally {
            fixture.viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class Fixture(
        val scope: TestScope,
        expiresIn: Int,
    ) {
        val repository = FakeAuthenticationRepository(START.copy(expiresInSec = expiresIn))
        val savedState = SavedStateHandle()
        var browserUrl: String? = null
        val logger = RecordingLogger()
        var copyFailure: Exception? = null
        private var copiedText: String? = null
        val events = mutableListOf<AuthenticationEvents>()
        var viewModel = newViewModel()
            private set

        private fun newViewModel(): AuthenticationViewModel {
            val model =
                AuthenticationViewModel(
                    authenticationRepository = repository,
                    browserHelper =
                        object : BrowserHelper {
                            override fun openUrl(
                                url: String,
                                onFailure: (String) -> Unit,
                            ) {
                                browserUrl = url
                                onFailure("No browser")
                            }
                        },
                    clipboardHelper =
                        object : ClipboardHelper {
                            override fun copy(
                                label: String,
                                text: String,
                            ) {
                                copyFailure?.let { throw it }
                                copiedText = text
                            }

                            override fun getText(): String? = copiedText
                        },
                    logger = logger,
                    savedStateHandle = savedState,
                    nowMs = { 1_000 + scope.testScheduler.currentTime },
                )
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { model.events.toList(events) }
            return model
        }

        fun recreateViewModel() {
            viewModel.viewModelScope.cancel()
            scope.runCurrent()
            viewModel = newViewModel()
            scope.runCurrent()
        }

        fun start() {
            scope.runCurrent()
            viewModel.onAction(AuthenticationAction.StartLogin)
            scope.runCurrent()
        }

        fun requestPoll() {
            repeat(3) {
                viewModel.onAction(AuthenticationAction.PollNow)
                viewModel.onAction(AuthenticationAction.OnResumed)
            }
            scope.runCurrent()
        }

        fun advance(ms: Long) {
            scope.advanceTimeBy(ms)
            scope.runCurrent()
        }

        fun respond(result: DevicePollResult) {
            check(repository.responses.trySend(result).isSuccess)
            scope.runCurrent()
        }
    }

    private class FakeAuthenticationRepository(
        private val start: GithubDeviceStart,
    ) : AuthenticationRepository {
        override val accessTokenFlow = MutableStateFlow<String?>(null)
        val responses = Channel<DevicePollResult>(Channel.UNLIMITED)
        var starts = 0
        var polls = 0
        var inFlight = 0
        var maxInFlight = 0
        var savedTokens = 0

        override suspend fun startDeviceFlow(): DeviceFlowStart {
            starts++
            return DeviceFlowStart(start, AuthPath.Direct)
        }

        override suspend fun pollDeviceTokenOnce(
            deviceCode: String,
            path: AuthPath,
        ): PollOutcome {
            assertEquals(start.deviceCode, deviceCode)
            polls++
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                return PollOutcome(responses.receive(), path)
            } finally {
                inFlight--
            }
        }

        override suspend fun persistDeviceToken(token: GithubDeviceTokenSuccess) {
            savedTokens++
            accessTokenFlow.value = token.accessToken
            yield()
        }

        override suspend fun signInWithPat(token: String): Result<Unit> = error("Unused")

        override suspend fun registerWebAuth(): Result<WebAuthRegistration> = error("Unused")

        override suspend fun exchangeWebAuthHandoff(handoffId: String): Result<String> = error("Unused")
    }

    private class RecordingLogger : KomiStoreLogger {
        val messages = mutableListOf<String>()

        override fun debug(message: String) {
            messages += message
        }

        override fun info(message: String) = Unit

        override fun warn(message: String) = Unit

        override fun error(
            message: String,
            throwable: Throwable?,
        ) = Unit
    }

    private companion object {
        val START = GithubDeviceStart("fixture-device-code", "TEST-CODE", "https://github.com/login/device", expiresInSec = 90)
        val TOKEN = GithubDeviceTokenSuccess("fixture-token", "bearer")
    }
}
