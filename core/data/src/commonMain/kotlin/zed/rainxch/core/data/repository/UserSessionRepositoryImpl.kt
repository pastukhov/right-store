package zed.rainxch.core.data.repository

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import zed.rainxch.core.data.cache.CacheManager
import zed.rainxch.core.data.cache.CacheManager.CacheTtl.USER_PROFILE
import zed.rainxch.core.data.data_source.TokenStore
import zed.rainxch.core.data.dto.GithubDeviceTokenSuccessDto
import zed.rainxch.core.data.dto.UserProfileNetwork
import zed.rainxch.core.data.mappers.toUserProfile
import zed.rainxch.core.data.network.executeRequest
import zed.rainxch.core.data.network.interceptor.UnauthorizedInterceptor
import zed.rainxch.core.domain.logging.KomiStoreLogger
import zed.rainxch.core.domain.model.account.SessionSnapshot
import zed.rainxch.core.domain.model.account.UserProfile
import zed.rainxch.core.domain.repository.UserSessionRepository
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class UserSessionRepositoryImpl(
    private val tokenStore: TokenStore,
    private val cacheManager: CacheManager,
    private val httpClientProvider: () -> HttpClient,
    private val logger: KomiStoreLogger,
) : UserSessionRepository {
    private val httpClient: HttpClient get() = httpClientProvider()

    private val _sessionExpiredEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val sessionExpiredEvent: SharedFlow<Unit> = _sessionExpiredEvent.asSharedFlow()

    private val sessionExpiredMutex = Mutex()

    private var failingTokenSnapshot: String? = null
    private var firstFailureAtMillis: Long = 0L
    private var pendingConfirmation: Any? = null

    override fun isUserLoggedIn(): Flow<Boolean> =
        tokenStore
            .tokenFlow()
            .map { it != null }

    override suspend fun isCurrentlyUserLoggedIn(): Boolean = tokenStore.currentToken() != null

    @Volatile
    private var _lastKnownSession: SessionSnapshot? = null

    override val lastKnownSession: SessionSnapshot? get() = _lastKnownSession

    private fun recordSession(
        isLoggedIn: Boolean,
        profile: UserProfile?,
    ) {
        _lastKnownSession = SessionSnapshot(isLoggedIn, profile)
    }

    override fun clearLastKnownSession() {
        recordSession(isLoggedIn = false, profile = null)
    }

    private suspend fun ownedCachedProfile(
        token: GithubDeviceTokenSuccessDto,
        allowStale: Boolean,
    ): UserProfile? {
        val stored =
            cacheManager.get<String>(CACHE_OWNER_KEY)
                ?: if (allowStale) cacheManager.getStale<String>(CACHE_OWNER_KEY) else null
        val current = ownershipStamp(token)
        if (stored != null && current != null && stored != current) return null
        return cacheManager.get<UserProfile>(CACHE_KEY)
            ?: if (allowStale) cacheManager.getStale<UserProfile>(CACHE_KEY) else null
    }

    private fun ownershipStamp(token: GithubDeviceTokenSuccessDto): String? = token.savedAtEpochMillis?.toString()

    private suspend fun isCurrentToken(token: GithubDeviceTokenSuccessDto): Boolean =
        tokenStore.currentToken()?.accessToken == token.accessToken

    override suspend fun primeSession() {
        val token = tokenStore.currentToken()
        val profile = token?.let { ownedCachedProfile(it, allowStale = true) }
        recordSession(token != null, profile)
    }

    override fun getUser(): Flow<UserProfile?> =
        flow {
            val token = tokenStore.currentToken()
            if (token == null) {
                cacheManager.invalidate(CACHE_KEY)
                recordSession(isLoggedIn = false, profile = null)
                emit(null)
                return@flow
            }

            val cached = ownedCachedProfile(token, allowStale = false)
            if (cached != null) {
                logger.debug("Profile cache hit")
                if (isCurrentToken(token)) {
                    recordSession(isLoggedIn = true, profile = cached)
                    emit(cached)
                } else {
                    emit(null)
                }
                return@flow
            }

            try {
                val networkProfile =
                    httpClient
                        .executeRequest<UserProfileNetwork> {
                            get("/user") {
                                header(HttpHeaders.Accept, "application/vnd.github+json")
                            }
                        }.getOrThrow()

                val userProfile = networkProfile.toUserProfile()
                cacheManager.put(CACHE_KEY, userProfile, USER_PROFILE)
                ownershipStamp(token)?.let { cacheManager.put(CACHE_OWNER_KEY, it, USER_PROFILE) }
                logger.debug("Fetched and cached user profile: ${userProfile.username}")
                if (isCurrentToken(token)) {
                    recordSession(isLoggedIn = true, profile = userProfile)
                    emit(userProfile)
                } else {
                    emit(null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Failed to fetch user profile: ${e.message}")

                val fallback = ownedCachedProfile(token, allowStale = true)
                if (fallback != null) {
                    logger.debug("Using cached profile as fallback")
                    if (isCurrentToken(token)) {
                        recordSession(isLoggedIn = true, profile = fallback)
                        emit(fallback)
                    } else {
                        emit(null)
                    }
                } else {
                    if (isCurrentToken(token)) {
                        val previous = _lastKnownSession?.takeIf { it.isLoggedIn }?.profile
                        if (previous != null) {
                            recordSession(isLoggedIn = true, profile = previous)
                        }
                    }
                    emit(null)
                }
            }
        }.flowOn(Dispatchers.IO)

    override suspend fun notifySessionExpired(tokenKey: String?) {
        if (tokenKey.isNullOrEmpty()) return
        val attempt = beginConfirmation(tokenKey) ?: return
        // Startup can issue several /user requests for the same expired cache entry.
        // A successful profile read during confirmation supersedes the whole burst.
        try {
            delay(CONFIRMATION_DELAY_MS)
            val pending = sessionExpiredMutex.withLock { pendingConfirmation === attempt }
            if (pending && githubRejectedToken(tokenKey)) {
                expireIfCurrent(attempt, tokenKey)
            }
        } finally {
            withContext(NonCancellable) {
                sessionExpiredMutex.withLock {
                    if (pendingConfirmation === attempt) resetCounter()
                }
            }
        }
    }

    private suspend fun beginConfirmation(tokenKey: String): Any? =
        sessionExpiredMutex.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            when {
                tokenStore.currentToken()?.accessToken != tokenKey -> {
                    null
                }

                tokenKey != failingTokenSnapshot || now - firstFailureAtMillis > FAILURE_WINDOW_MS -> {
                    failingTokenSnapshot = tokenKey
                    firstFailureAtMillis = now
                    pendingConfirmation = null
                    null
                }

                pendingConfirmation != null -> {
                    null
                }

                else -> {
                    Any().also { pendingConfirmation = it }
                }
            }
        }

    private suspend fun expireIfCurrent(
        attempt: Any,
        tokenKey: String,
    ) {
        sessionExpiredMutex.withLock {
            if (pendingConfirmation !== attempt || !tokenStore.clearIfCurrent(tokenKey)) return
            cacheManager.invalidate(CACHE_KEY)
            cacheManager.invalidate(CACHE_OWNER_KEY)
            recordSession(isLoggedIn = false, profile = null)
            resetCounter()
            _sessionExpiredEvent.emit(Unit)
        }
    }

    private suspend fun githubRejectedToken(tokenKey: String): Boolean =
        try {
            withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) {
                val response =
                    httpClient.get("https://api.github.com/user") {
                        attributes.put(UnauthorizedInterceptor.confirmation, Unit)
                        header(HttpHeaders.CacheControl, "no-cache")
                    }
                val request = response.call.request
                val matchingToken = request.headers[HttpHeaders.Authorization] == "Bearer $tokenKey"
                val githubResponse =
                    UnauthorizedInterceptor.isSessionCheck(request.method, request.url) &&
                        !response.headers["X-GitHub-Request-Id"].isNullOrBlank()
                val rejected = githubResponse && response.status == HttpStatusCode.Unauthorized
                matchingToken && rejected &&
                    (Json.parseToJsonElement(response.bodyAsText()) as? JsonObject)?.get("message") == JsonPrimitive("Bad credentials")
            } == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("GitHub session confirmation unavailable: ${e::class.simpleName}")
            false
        }

    override suspend fun notifyRequestSucceeded(tokenKey: String?) {
        if (tokenKey.isNullOrEmpty()) return
        sessionExpiredMutex.withLock {
            if (tokenKey == failingTokenSnapshot) {
                resetCounter()
            }
        }
    }

    private fun resetCounter() {
        failingTokenSnapshot = null
        firstFailureAtMillis = 0L
        pendingConfirmation = null
    }

    override suspend fun logout() {
        tokenStore.clear()
        cacheManager.clearAll()
        recordSession(isLoggedIn = false, profile = null)
    }

    private companion object {
        const val CONFIRMATION_DELAY_MS = 2_000L
        const val CONFIRMATION_TIMEOUT_MS = 10_000L
        const val FAILURE_WINDOW_MS = 60_000L
        private const val CACHE_KEY = "profile:me"
        private const val CACHE_OWNER_KEY = "profile:me:owner"
    }
}
