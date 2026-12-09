package zed.rainxch.auth.data.network

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import zed.rainxch.auth.data.repository.toAuthException
import zed.rainxch.auth.domain.repository.AuthException
import zed.rainxch.auth.domain.repository.DevicePollResult
import zed.rainxch.auth.domain.repository.DevicePollResult.RetryReason
import zed.rainxch.core.data.dto.GithubDeviceStartDto
import zed.rainxch.core.data.dto.GithubDeviceTokenSuccessDto
import zed.rainxch.core.data.mappers.toDomain
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.time.Duration.Companion.seconds

private val successfulStatuses = HttpStatusCode.OK.value until HttpStatusCode.MultipleChoices.value
private val serverErrors = 500..599
private val deviceJson = Json { ignoreUnknownKeys = true }

internal fun decodeDeviceStart(
    status: Int,
    body: String,
): GithubDeviceStartDto {
    if (status !in successfulStatuses) throw BackendHttpException(status, "GitHub device/code returned HTTP $status").toAuthException()
    val start = decodeJson<GithubDeviceStartDto>(body)?.takeIf(::isValidDeviceStart) ?: throw invalidDeviceResponse()
    return start.copy(verificationUriComplete = start.verificationUriComplete?.takeIf(::isGitHubVerificationUri))
}

private fun isValidDeviceStart(start: GithubDeviceStartDto): Boolean =
    start.deviceCode.isNotBlank() && start.userCode.isNotBlank() &&
        start.expiresInSec > 0 && isGitHubVerificationUri(start.verificationUri)

internal fun decodeDevicePoll(
    status: Int,
    retryAfter: String?,
    body: String,
    nowMs: Long = System.currentTimeMillis(),
): DevicePollResult {
    val retryAfterMs = retryAfterMillis(retryAfter, nowMs)
    return when (status) {
        HttpStatusCode.TooManyRequests.value -> {
            DevicePollResult.Retry(RetryReason.RateLimited, retryAfterMs)
        }

        HttpStatusCode.RequestTimeout.value, in serverErrors -> {
            DevicePollResult.Retry(RetryReason.Server, retryAfterMs)
        }

        else -> {
            decodeDevicePollBody(status, retryAfterMs, body)
        }
    }
}

private fun decodeDevicePollBody(
    status: Int,
    retryAfterMs: Long?,
    body: String,
): DevicePollResult {
    val payload = decodeJson<JsonObject>(body) ?: return DevicePollResult.Failed(invalidDeviceResponse())
    val error = (payload["error"] as? JsonPrimitive)?.contentOrNull
    return when {
        error != null -> deviceError(error, retryAfterMs)
        status in successfulStatuses -> decodeDeviceToken(payload)
        else -> DevicePollResult.Failed(invalidDeviceResponse())
    }
}

private fun decodeDeviceToken(payload: JsonObject): DevicePollResult {
    val token =
        try {
            deviceJson.decodeFromJsonElement<GithubDeviceTokenSuccessDto>(payload)
        } catch (_: SerializationException) {
            null
        }
    return if (token != null && token.accessToken.isNotBlank()) {
        DevicePollResult.Success(token.toDomain())
    } else {
        DevicePollResult.Failed(invalidDeviceResponse())
    }
}

private inline fun <reified T> decodeJson(body: String): T? =
    try {
        deviceJson.decodeFromString<T>(body)
    } catch (_: SerializationException) {
        null
    }


private fun deviceError(
    error: String,
    retryAfterMs: Long?,
): DevicePollResult =
    when (error) {
        "authorization_pending" -> {
            DevicePollResult.Pending
        }

        "slow_down" -> {
            DevicePollResult.Retry(RetryReason.SlowDown, retryAfterMs)
        }

        "access_denied" -> {
            DevicePollResult.Failed(AuthException.Denied())
        }

        "expired_token", "expired_device_code", "token_expired", "incorrect_device_code", "bad_verification_code" -> {
            DevicePollResult.Failed(AuthException.CodeExpired())
        }

        else -> {
            DevicePollResult.Failed(invalidDeviceResponse())
        }
    }

private fun retryAfterMillis(
    retryAfter: String?,
    nowMs: Long,
): Long? {
    val value = retryAfter?.trim() ?: return null
    return value
        .toLongOrNull()
        ?.coerceAtLeast(0)
        ?.seconds
        ?.inWholeMilliseconds ?: try {
        (ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowMs).coerceAtLeast(0)
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun isGitHubVerificationUri(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.host.equals("github.com", ignoreCase = true) && uri.rawUserInfo == null
}

private fun invalidDeviceResponse(): AuthException = AuthException.Failed(IllegalStateException("Invalid GitHub Device Flow response"))
