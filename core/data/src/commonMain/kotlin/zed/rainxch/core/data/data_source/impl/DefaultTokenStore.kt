package zed.rainxch.core.data.data_source.impl

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import eu.anifantakis.lib.ksafe.KSafe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import zed.rainxch.core.data.data_source.TokenStore
import zed.rainxch.core.data.dto.GithubDeviceTokenSuccessDto
import zed.rainxch.core.data.secure.safeDelete
import zed.rainxch.core.data.secure.safeGet
import zed.rainxch.core.data.secure.safePut
import kotlin.time.Clock

class DefaultTokenStore(
    private val ksafe: KSafe,
    private val legacyDataStore: DataStore<Preferences>,
) : TokenStore {
    private val tokenKey = TOKEN_KEY_NAME
    private val legacyKey = stringPreferencesKey("token")
    private val json = Json { ignoreUnknownKeys = true }

    private val writeLock = Mutex()
    private val migrationDeferred = CompletableDeferred<Unit>()
    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        migrationScope.launch {
            runCatching { migrateIfNeeded() }
            migrationDeferred.complete(Unit)
        }
    }

    override suspend fun save(token: GithubDeviceTokenSuccessDto) {
        migrationDeferred.await()
        val stamped =
            token.copy(
                savedAtEpochMillis = token.savedAtEpochMillis ?: Clock.System.now().toEpochMilliseconds(),
            )
        writeLock.withLock { ksafe.safePut(tokenKey, stamped) }
    }

    override fun tokenFlow(): Flow<GithubDeviceTokenSuccessDto?> =
        flow {
            migrationDeferred.await()
            // A failed read is not a deletion. Keep observing until storage reports a value.
            emitAll(ksafe.getFlow<GithubDeviceTokenSuccessDto?>(tokenKey, null))
        }.retryWhen { cause, _ ->
            if (cause !is Exception || cause is kotlinx.coroutines.CancellationException) return@retryWhen false
            delay(READ_RETRY_MS)
            true
        }

    override suspend fun currentToken(): GithubDeviceTokenSuccessDto? {
        migrationDeferred.await()
        return runCatching {
            ksafe.safeGet<GithubDeviceTokenSuccessDto?>(tokenKey, null)
        }.getOrNull()
    }

    override fun blockingCurrentToken(): GithubDeviceTokenSuccessDto? = runBlocking { currentToken() }

    override suspend fun clear() {
        migrationDeferred.await()

        writeLock.withLock { deleteToken() }
    }

    override suspend fun clearIfCurrent(accessToken: String): Boolean {
        migrationDeferred.await()
        return writeLock.withLock {
            currentToken()?.accessToken == accessToken && deleteToken()
        }
    }

    private suspend fun deleteToken(): Boolean {
        val deleted = ksafe.safeDelete(tokenKey)
        try {
            legacyDataStore.edit { it.remove(legacyKey) }
        } catch (e: java.io.IOException) {
            co.touchlab.kermit.Logger
                .w { "Legacy token cleanup failed: ${e::class.simpleName}" }
        }
        return deleted
    }

    override suspend fun isTokenExpired(): Boolean {
        val token = currentToken() ?: return true
        val savedAt = token.savedAtEpochMillis ?: return false
        val expiresIn = token.expiresIn ?: return false
        val expiresAtMillis = savedAt + (expiresIn * 1000L)
        return Clock.System.now().toEpochMilliseconds() > expiresAtMillis
    }

    private suspend fun migrateIfNeeded() =
        writeLock.withLock {
            val existing =
                runCatching {
                    ksafe.safeGet<GithubDeviceTokenSuccessDto?>(tokenKey, null)
                }.getOrNull()
            if (existing != null) return@withLock

            val legacyRaw =
                runCatching {
                    legacyDataStore.data.first()[legacyKey]
                }.getOrNull() ?: return@withLock

            val parsed =
                runCatching {
                    json.decodeFromString(GithubDeviceTokenSuccessDto.serializer(), legacyRaw)
                }.getOrNull() ?: run {
                    return@withLock
                }

            val putOk = ksafe.safePut(tokenKey, parsed)
            if (!putOk) {
                return@withLock
            }
            runCatching { legacyDataStore.edit { it.remove(legacyKey) } }
        }

    private companion object {
        const val READ_RETRY_MS = 5_000L
        const val TOKEN_KEY_NAME = "github_token"
    }
}
