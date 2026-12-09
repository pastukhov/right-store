package zed.rainxch.auth.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import zed.rainxch.auth.data.crypto.PkceGenerator
import zed.rainxch.auth.data.network.GitHubAuthApi
import zed.rainxch.auth.data.network.PatValidation
import zed.rainxch.auth.data.network.WebAuthApi
import zed.rainxch.auth.domain.repository.AuthException
import zed.rainxch.auth.domain.repository.AuthPath
import zed.rainxch.auth.domain.repository.AuthenticationRepository
import zed.rainxch.auth.domain.repository.DeviceFlowStart
import zed.rainxch.auth.domain.repository.PatRejectedException
import zed.rainxch.auth.domain.repository.PollOutcome
import zed.rainxch.auth.domain.repository.WebAuthRegistration
import zed.rainxch.core.data.data_source.TokenStore
import zed.rainxch.core.data.dto.GithubDeviceTokenSuccessDto
import zed.rainxch.core.data.mappers.toData
import zed.rainxch.core.data.mappers.toDomain
import zed.rainxch.core.domain.logging.KomiStoreLogger
import zed.rainxch.core.domain.model.account.github.GithubDeviceTokenSuccess
import zed.rainxch.feature.auth.data.BuildKonfig

class AuthenticationRepositoryImpl(
    private val tokenStore: TokenStore,
    private val logger: KomiStoreLogger,
    private val gitHubAuthApi: GitHubAuthApi,
    private val webAuthApi: WebAuthApi,
) : AuthenticationRepository {
    override val accessTokenFlow: Flow<String?>
        get() = tokenStore.tokenFlow().map { it?.accessToken }

    override suspend fun startDeviceFlow(): DeviceFlowStart =
        withContext(Dispatchers.IO) {
            val clientId = BuildKonfig.GITHUB_CLIENT_ID
            require(clientId.isNotBlank()) {
                "Missing GitHub CLIENT_ID. Add GITHUB_CLIENT_ID to local.properties."
            }

            try {
                val dto = gitHubAuthApi.startDeviceFlowDirect(clientId)
                DeviceFlowStart(dto.toDomain(), AuthPath.Direct)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw e.toAuthException()
            }
        }

    override suspend fun persistDeviceToken(token: GithubDeviceTokenSuccess) {
        withContext(Dispatchers.IO) { saveTokenWithVerification(token) }
    }

    private suspend fun saveTokenWithVerification(token: GithubDeviceTokenSuccess) {
        repeat(5) { attempt ->
            try {
                tokenStore.save(token.toData())

                delay(100)
                val saved = tokenStore.currentToken()

                if (saved?.accessToken == token.accessToken) {
                    return
                } else {
                    logger.debug("⚠️ Token verification failed (attempt ${attempt + 1}/5)")
                    if (attempt == 4) {
                        throw Exception("Token was not persisted correctly after 5 attempts")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.debug("Token save failed (attempt ${attempt + 1}/5)")
                if (attempt == 4) {
                    throw IllegalStateException("Failed to save authentication token", e)
                }
                delay(500L * (attempt + 1))
            }
        }
    }

    override suspend fun pollDeviceTokenOnce(
        deviceCode: String,
        path: AuthPath,
    ): PollOutcome =
        withContext(Dispatchers.IO) {
            val clientId = BuildKonfig.GITHUB_CLIENT_ID

            require(path == AuthPath.Direct)
            PollOutcome(gitHubAuthApi.pollDeviceTokenDirect(clientId, deviceCode), path)
        }

    override suspend fun registerWebAuth(): Result<WebAuthRegistration> =
        withContext(Dispatchers.IO) {
            val pkce = PkceGenerator.generate()
            try {
                val authUrl =
                    webAuthApi.register(
                        state = pkce.state,
                        codeChallenge = pkce.codeChallenge,
                        codeVerifier = pkce.codeVerifier,
                    )
                Result.success(WebAuthRegistration(state = pkce.state, authUrl = authUrl))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e.toAuthException())
            }
        }

    override suspend fun exchangeWebAuthHandoff(handoffId: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val accessToken = webAuthApi.consumeHandoff(handoffId)
                val dto =
                    GithubDeviceTokenSuccessDto(
                        accessToken = accessToken,
                        tokenType = "Bearer",
                        expiresIn = null,
                        scope = null,
                        refreshToken = null,
                        refreshTokenExpiresIn = null,
                        savedAtEpochMillis = System.currentTimeMillis(),
                    )
                saveTokenWithVerification(dto.toDomain())
                Result.success(accessToken)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e.toAuthException())
            }
        }

    override suspend fun signInWithPat(token: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val trimmed = token.trim()

            if (!looksLikePat(trimmed)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Token format not recognized"),
                )
            }

            when (val validation = gitHubAuthApi.validatePersonalAccessToken(trimmed)) {
                is PatValidation.Valid -> {
                    logger.debug("PAT network-validated against GitHub /user")
                }

                is PatValidation.Rejected -> {
                    logger.warn("PAT rejected by GitHub: ${validation.kind}")
                    return@withContext Result.failure(
                        PatRejectedException(validation.kind),
                    )
                }

                is PatValidation.Unreachable -> {
                    logger.debug(
                        "PAT validation unreachable (${validation.reason}), saving optimistically",
                    )
                }
            }

            val dto =
                GithubDeviceTokenSuccessDto(
                    accessToken = trimmed,
                    tokenType = "Bearer",
                    expiresIn = null,
                    scope = null,
                    refreshToken = null,
                    refreshTokenExpiresIn = null,
                    savedAtEpochMillis = System.currentTimeMillis(),
                )

            try {
                saveTokenWithVerification(dto.toDomain())
                logger.debug("✅ PAT saved")
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.warn("PAT save failed")
                Result.failure(e)
            }
        }

    private fun looksLikePat(token: String): Boolean {
        if (token.length < 20) return false
        if (token.any { it.isWhitespace() }) return false
        return token.startsWith("ghp_") || token.startsWith("github_pat_")
    }
}
