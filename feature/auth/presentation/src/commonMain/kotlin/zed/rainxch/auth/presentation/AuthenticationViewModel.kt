package zed.rainxch.auth.presentation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import zed.rainxch.auth.domain.repository.AuthPath
import zed.rainxch.auth.domain.repository.AuthenticationRepository
import zed.rainxch.auth.domain.repository.DevicePollResult
import zed.rainxch.auth.presentation.mapper.toAuthError
import zed.rainxch.auth.presentation.mapper.toPatError
import zed.rainxch.auth.presentation.mapper.toUi
import zed.rainxch.auth.presentation.model.AuthError
import zed.rainxch.auth.presentation.model.AuthLoginState
import zed.rainxch.auth.presentation.model.GithubDeviceStartUi
import zed.rainxch.auth.presentation.model.PatError
import zed.rainxch.core.domain.helpers.BrowserHelper
import zed.rainxch.core.domain.helpers.ClipboardHelper
import zed.rainxch.core.domain.logging.KomiStoreLogger
import kotlin.time.Duration.Companion.seconds

class AuthenticationViewModel internal constructor(
    private val authenticationRepository: AuthenticationRepository,
    private val browserHelper: BrowserHelper,
    private val clipboardHelper: ClipboardHelper,
    private val logger: KomiStoreLogger,
    private val savedStateHandle: SavedStateHandle,
    private val nowMs: () -> Long,
) : ViewModel() {
    constructor(
        authenticationRepository: AuthenticationRepository,
        browserHelper: BrowserHelper,
        clipboardHelper: ClipboardHelper,
        logger: KomiStoreLogger,
        savedStateHandle: SavedStateHandle,
    ) : this(authenticationRepository, browserHelper, clipboardHelper, logger, savedStateHandle, System::currentTimeMillis)

    private var startJob: Job? = null
    private var pollingJob: Job? = null
    private var patSubmissionJob: Job? = null
    private var deviceSession: DeviceLoginSession? = null
    private var navigationEmitted = false

    private val _state = MutableStateFlow(AuthenticationState())
    val state = _state.asStateFlow()

    private val _events = Channel<AuthenticationEvents>(capacity = Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            var initial = true
            authenticationRepository.accessTokenFlow.collect { token ->
                if (!token.isNullOrBlank()) {
                    completeLogin()
                } else if (initial && _state.value.loginState == AuthLoginState.LoggedOut) {
                    restoreDeviceSession()
                }
                initial = false
            }
        }
    }

    fun onAction(action: AuthenticationAction) {
        when (action) {
            AuthenticationAction.StartLogin -> {
                startLogin()
            }

            is AuthenticationAction.CopyCode -> {
                copyCode(action.start)
            }

            is AuthenticationAction.OpenGitHub -> {
                openGitHub(action.start)
            }

            AuthenticationAction.SkipLogin -> {
                skipLogin()
            }

            AuthenticationAction.PollNow, AuthenticationAction.OnResumed -> {
                deviceSession?.let(::updateDevicePrompt)
                startPollingIfNeeded()
            }

            AuthenticationAction.OpenPatSheet -> {
                _state.update { it.copy(isPatSheetVisible = true, patInput = "", patError = null) }
            }

            AuthenticationAction.DismissPatSheet -> {
                dismissPatSheet()
            }

            is AuthenticationAction.OnPatInputChanged -> {
                _state.update { it.copy(patInput = action.input, patError = null) }
            }

            AuthenticationAction.SubmitPat -> {
                submitPat()
            }

            AuthenticationAction.OpenPatSettingsPage -> {
                browserHelper.openUrl(PAT_SETTINGS_URL)
            }

            AuthenticationAction.OpenAdvancedAuth -> {
                _state.update { it.copy(isAdvancedAuthVisible = true) }
            }

            AuthenticationAction.DismissAdvancedAuth -> {
                _state.update { it.copy(isAdvancedAuthVisible = false) }
            }
        }
    }

    private fun startLogin() {
        if (navigationEmitted || startJob?.isActive == true || deviceSession != null) return
        _state.update { it.copy(loginState = AuthLoginState.Pending, copied = false, browserUnavailable = false) }
        startJob =
            viewModelScope.launch {
                try {
                    val start = authenticationRepository.startDeviceFlow().start.toUi()
                    val session = DeviceLoginSession(start, nowMs())
                    deviceSession = session
                    session.save(savedStateHandle)
                    updateDevicePrompt(session)
                    startPollingIfNeeded()
                    copyCode(start)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("Could not begin GitHub Device Flow")
                    finishDeviceSession(AuthLoginState.Error(e.toAuthError()))
                }
            }
    }

    private fun restoreDeviceSession() {
        val session = DeviceLoginSession.restore(savedStateHandle, nowMs())
        if (session == null) {
            DeviceLoginSession.clear(savedStateHandle)
        } else {
            deviceSession = session
            updateDevicePrompt(session)
            startPollingIfNeeded()
        }
    }

    private fun startPollingIfNeeded() {
        val session = deviceSession ?: return
        if (navigationEmitted || pollingJob?.isActive == true || _state.value.isPatSubmitting) return
        pollingJob = viewModelScope.launch { pollDeviceSession(session) }
    }

    private suspend fun pollDeviceSession(session: DeviceLoginSession): Unit =
        coroutineScope {
            val countdown =
                launch {
                    while (isActive) {
                        updateDevicePrompt(session)
                        delay(1.seconds)
                    }
                }
            try {
                while (deviceSession === session) {
                    waitForNextPoll(session)
                    if (deviceSession !== session) return@coroutineScope

                    val requestTime = nowMs()
                    val result =
                        withTimeoutOrNull(session.remainingMs(requestTime)) {
                            session.pollStarted(requestTime)
                            session.saveSchedule(savedStateHandle)
                            _state.update { it.copy(isPolling = true) }
                            authenticationRepository.pollDeviceTokenOnce(session.prompt.deviceCode, AuthPath.Direct).result
                        }
                    if (deviceSession !== session) return@coroutineScope
                    if (session.remainingMs(nowMs()) == 0L || result == null) {
                        expireDeviceCode()
                        break
                    }

                    applyDevicePollResult(session, result)
                }
            } finally {
                countdown.cancel()
                _state.update { it.copy(isPolling = false) }
            }
        }

    private suspend fun waitForNextPoll(session: DeviceLoginSession) {
        var wait = session.waitMs(nowMs())
        while (wait > 0) {
            delay(wait)
            wait = session.waitMs(nowMs())
        }
    }

    private suspend fun applyDevicePollResult(
        session: DeviceLoginSession,
        result: DevicePollResult,
    ) {
        when (result) {
            is DevicePollResult.Success -> {
                try {
                    authenticationRepository.persistDeviceToken(result.token)
                    completeLogin()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("Could not save the GitHub session")
                    finishDeviceSession(AuthLoginState.Error(e.toAuthError()))
                }
            }

            is DevicePollResult.Failed -> {
                finishDeviceSession(AuthLoginState.Error(result.error.toAuthError()))
            }

            DevicePollResult.Pending -> {
                session.pending()
            }

            is DevicePollResult.Retry -> {
                session.retry(result, nowMs())
            }
        }
        if (deviceSession === session) {
            session.saveSchedule(savedStateHandle)
            _state.update { it.copy(isPolling = false) }
            updateDevicePrompt(session)
        }
    }

    private fun expireDeviceCode() = finishDeviceSession(AuthLoginState.Error(AuthError.CodeExpired))

    private fun finishDeviceSession(loginState: AuthLoginState) {
        deviceSession = null
        DeviceLoginSession.clear(savedStateHandle)
        _state.update { it.copy(loginState = loginState, isPolling = false, pollIntervalSec = 0, retryReason = null) }
    }

    private fun updateDevicePrompt(session: DeviceLoginSession) {
        if (deviceSession !== session) return
        val now = nowMs()
        val remaining = remainingSeconds(session.remainingMs(now))
        _state.update {
            it.copy(
                loginState =
                    AuthLoginState.DevicePrompt(
                        start = session.prompt,
                        remainingSeconds = remaining,
                        progressFraction = remaining.toFloat() / session.prompt.expiresInSec,
                        formattedTimer = "%02d:%02d".format(remaining / SECONDS_PER_MINUTE, remaining % SECONDS_PER_MINUTE),
                        isUrgent = remaining in 1 until SECONDS_PER_MINUTE,
                    ),
                pollIntervalSec = remainingSeconds(session.waitMs(now)),
                retryReason = session.retryReason,
            )
        }
    }

    private fun completeLogin() {
        if (navigationEmitted) return
        finishDeviceSession(AuthLoginState.LoggedIn)
        _state.update { it.copy(isPatSheetVisible = false, patInput = "", isPatSubmitting = false) }
        navigateHome()
        startJob?.cancel()
    }

    private fun skipLogin() {
        startJob?.cancel()
        pollingJob?.cancel()
        patSubmissionJob?.cancel()
        finishDeviceSession(AuthLoginState.LoggedOut)
        navigateHome()
    }

    private fun navigateHome() {
        if (navigationEmitted) return
        navigationEmitted = true
        _events.trySend(AuthenticationEvents.OnNavigateToMain)
    }

    private fun submitPat() {
        if (_state.value.isPatSubmitting || navigationEmitted) return
        val input = _state.value.patInput.trim()
        if (input.isEmpty()) {
            _state.update { it.copy(patError = PatError.Empty) }
            return
        }
        _state.update { it.copy(isPatSubmitting = true, patError = null) }
        patSubmissionJob =
            viewModelScope.launch {
                try {
                    pollingJob?.cancelAndJoin()
                    if (navigationEmitted) return@launch
                    authenticationRepository
                        .signInWithPat(input)
                        .onSuccess { completeLogin() }
                        .onFailure { error ->
                            logger.debug("PAT sign-in failed")
                            _state.update { it.copy(patError = error.toPatError()) }
                        }
                } finally {
                    _state.update { it.copy(isPatSubmitting = false) }
                    startPollingIfNeeded()
                }
            }
    }

    private fun dismissPatSheet() {
        patSubmissionJob?.cancel()
        _state.update { it.copy(isPatSheetVisible = false, patInput = "", patError = null) }
    }

    private fun openGitHub(start: GithubDeviceStartUi) {
        if (deviceSession?.prompt != start) return
        _state.update { it.copy(browserUnavailable = false) }
        browserHelper.openUrl(start.verificationUriComplete ?: start.verificationUri) {
            viewModelScope.launch {
                if (deviceSession?.prompt == start) _state.update { it.copy(browserUnavailable = true) }
            }
        }
    }

    private fun copyCode(start: GithubDeviceStartUi) {
        viewModelScope.launch {
            if (deviceSession?.prompt != start) return@launch
            val copied =
                try {
                    clipboardHelper.copy(label = start.verificationUri, text = start.userCode.filter(Char::isLetterOrDigit))
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.debug("Could not copy the GitHub verification code: ${e::class.simpleName}")
                    false
                }
            if (deviceSession?.prompt == start) _state.update { it.copy(copied = copied) }
        }
    }

    private fun remainingSeconds(millis: Long): Int = ((millis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND).toInt()

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val SECONDS_PER_MINUTE = 60
        const val PAT_SETTINGS_URL = "https://github.com/settings/tokens/new"
    }
}
