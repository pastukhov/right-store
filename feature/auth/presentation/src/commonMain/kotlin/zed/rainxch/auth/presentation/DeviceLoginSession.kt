package zed.rainxch.auth.presentation

import androidx.lifecycle.SavedStateHandle
import zed.rainxch.auth.domain.repository.AuthPath
import zed.rainxch.auth.domain.repository.DevicePollResult
import zed.rainxch.auth.domain.repository.DevicePollResult.RetryReason
import zed.rainxch.auth.presentation.model.GithubDeviceStartUi
import kotlin.time.Duration.Companion.seconds

internal class DeviceLoginSession private constructor(
    val prompt: GithubDeviceStartUi,
    private val issuedAtMs: Long,
    private var intervalMs: Long,
    private var nextPollAtMs: Long,
) {
    val expiresAtMs = issuedAtMs + prompt.expiresInSec.seconds.inWholeMilliseconds
    var retryReason: RetryReason? = null
        private set
    private var backoffMs = 0L

    constructor(prompt: GithubDeviceStartUi, nowMs: Long) : this(
        prompt = prompt,
        issuedAtMs = nowMs,
        intervalMs = baseIntervalMs(prompt.intervalSec),
        nextPollAtMs = nowMs + baseIntervalMs(prompt.intervalSec),
    )

    fun remainingMs(nowMs: Long): Long = if (nowMs < issuedAtMs) 0 else (expiresAtMs - nowMs).coerceAtLeast(0)

    fun waitMs(nowMs: Long): Long = (nextPollAtMs - nowMs).coerceIn(0, remainingMs(nowMs))

    fun pollStarted(nowMs: Long) {
        nextPollAtMs = minOf(nowMs + intervalMs, expiresAtMs)
    }

    fun pending() {
        retryReason = null
        backoffMs = 0
    }

    fun retry(
        result: DevicePollResult.Retry,
        nowMs: Long,
    ) {
        retryReason = result.reason
        if (result.reason == RetryReason.SlowDown) {
            intervalMs += SLOW_DOWN_STEP_MS
            backoffMs = 0
        } else {
            backoffMs = maxOf(intervalMs, backoffMs).coerceAtMost(MAX_BACKOFF_MS / 2) * 2
        }
        val wait = maxOf(intervalMs, backoffMs, result.retryAfterMs ?: 0).coerceAtMost(remainingMs(nowMs))
        nextPollAtMs = nowMs + wait
    }

    fun save(state: SavedStateHandle) {
        state[DEVICE] = prompt.deviceCode
        state[USER] = prompt.userCode
        state[URI] = prompt.verificationUri
        state[URI_COMPLETE] = prompt.verificationUriComplete
        state[INTERVAL] = prompt.intervalSec
        state[EXPIRY] = prompt.expiresInSec
        state[ISSUED] = issuedAtMs
        state[PATH] = AuthPath.Direct.name
        saveSchedule(state)
    }

    fun saveSchedule(state: SavedStateHandle) {
        state[POLL_INTERVAL] = intervalMs
        state[NEXT_POLL] = nextPollAtMs
        state[BACKOFF] = backoffMs
        state[RETRY_REASON] = retryReason?.name
    }

    companion object {
        private const val DEVICE = "right_store_device_code"
        private const val USER = "auth_user_code"
        private const val URI = "auth_verification_uri"
        private const val URI_COMPLETE = "auth_verification_uri_complete"
        private const val INTERVAL = "auth_interval_sec"
        private const val EXPIRY = "auth_expires_in_sec"
        private const val ISSUED = "auth_start_time_millis"
        private const val PATH = "auth_path"
        private const val POLL_INTERVAL = "auth_poll_interval_ms"
        private const val NEXT_POLL = "auth_next_poll_millis"
        private const val BACKOFF = "auth_poll_backoff_ms"
        private const val RETRY_REASON = "auth_poll_retry_reason"

        private val keys =
            listOf(
                DEVICE,
                USER,
                URI,
                URI_COMPLETE,
                INTERVAL,
                EXPIRY,
                ISSUED,
                PATH,
                POLL_INTERVAL,
                NEXT_POLL,
                BACKOFF,
                RETRY_REASON,
                "auth_web_state",
            )

        fun restore(
            state: SavedStateHandle,
            nowMs: Long,
        ): DeviceLoginSession? {
            val issuedAt = state.get<Long>(ISSUED)
            val prompt = state.readPrompt()
            return if (issuedAt != null && prompt != null && state.get<String>(PATH) == AuthPath.Direct.name) {
                val interval = maxOf(baseIntervalMs(prompt.intervalSec), state.get<Long>(POLL_INTERVAL) ?: 0)
                // Older versions saved the code without its last request time.
                val nextPoll = state.get<Long>(NEXT_POLL) ?: (nowMs + interval)
                DeviceLoginSession(prompt, issuedAt, interval, nextPoll).apply {
                    backoffMs = state.get<Long>(BACKOFF) ?: 0
                    retryReason = RetryReason.entries.firstOrNull { it.name == state.get<String>(RETRY_REASON) }
                }
            } else {
                null
            }
        }

        fun clear(state: SavedStateHandle) {
            keys.forEach { state.remove<Any>(it) }
        }

        private fun SavedStateHandle.readPrompt(): GithubDeviceStartUi? {
            val device = get<String>(DEVICE).orEmpty()
            val user = get<String>(USER).orEmpty()
            val uri = get<String>(URI).orEmpty()
            val expiry = get<Int>(EXPIRY) ?: 0
            val hasCode = device.isNotBlank() && user.isNotBlank()
            return if (hasCode && uri.isNotBlank() && expiry > 0) {
                GithubDeviceStartUi(device, user, uri, get<String>(URI_COMPLETE), get<Int>(INTERVAL) ?: DEFAULT_INTERVAL_SEC, expiry)
            } else {
                null
            }
        }

        private fun baseIntervalMs(seconds: Int): Long = (seconds.takeIf { it > 0 } ?: DEFAULT_INTERVAL_SEC).seconds.inWholeMilliseconds

        private const val DEFAULT_INTERVAL_SEC = 5
        private const val SLOW_DOWN_STEP_MS = 5_000L
        private const val MAX_BACKOFF_MS = 60_000L
    }
}
