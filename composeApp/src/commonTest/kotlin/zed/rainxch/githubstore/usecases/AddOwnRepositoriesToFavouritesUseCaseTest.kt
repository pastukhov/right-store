package zed.rainxch.githubstore.usecases

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import zed.rainxch.core.domain.logging.KomiStoreLogger
import zed.rainxch.core.domain.model.account.UserProfile
import zed.rainxch.core.domain.model.error.RateLimitException
import zed.rainxch.core.domain.model.error.RateLimitInfo
import zed.rainxch.core.domain.model.repository.FavoriteRepo
import zed.rainxch.core.domain.repository.FavouritesRepository
import zed.rainxch.core.domain.repository.UserSessionRepository
import zed.rainxch.devprofile.domain.model.DeveloperRepository
import zed.rainxch.devprofile.domain.repository.DeveloperProfileRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AddOwnRepositoriesToFavouritesUseCaseTest {
    private val session = Session()
    private val favourites = Favourites()
    private val logger = Logger()
    private val repo =
        DeveloperRepository(
            id = 1L,
            name = "app",
            fullName = "owner/app",
            description = null,
            htmlUrl = "https://github.com/owner/app",
            stargazersCount = 0,
            forksCount = 0,
            openIssuesCount = 0,
            language = "Kotlin",
            hasReleases = true,
            hasInstallableAssets = true,
            latestVersion = "v1",
            updatedAt = "",
        )

    @Test
    fun only_adds_installable_repositories_missing_from_favourites() =
        runTest {
            session.logins = flowOf(false, true)
            runImport { username ->
                assertEquals("owner", username)
                Result.success(listOf(repo, repo.copy(id = 2L, isFavorite = true), repo.copy(id = 3L, hasInstallableAssets = false)))
            }
            val added = favourites.added.single()
            assertEquals(repo.id, added.repoId)
            assertEquals("owner", added.repoOwner)
            assertEquals("avatar", added.repoOwnerAvatarUrl)
            assertEquals(repo.latestVersion, added.latestVersion)
            assertEquals(repo.htmlUrl, added.repoUrl)
        }

    @Test
    fun missing_profile_skips_the_lookup() =
        runTest {
            session.profile = null
            runImport { throw AssertionError("Unexpected repository lookup") }
            assertTrue(favourites.added.isEmpty())
            assertTrue(logger.warnings.isEmpty())
        }

    @Test
    fun failed_lookup_does_not_stop_the_next_login() =
        runTest {
            session.logins = flowOf(true, false, true, false, true)
            var calls = 0
            runImport {
                when (++calls) {
                    1 -> Result.failure(IllegalStateException("offline"))
                    2 -> throw RateLimitException(RateLimitInfo(limit = 1, remaining = 0, resetTimestamp = 0L))
                    else -> Result.success(listOf(repo))
                }
            }
            assertEquals(2, logger.warnings.size)
            assertEquals(repo.id, favourites.added.single().repoId)
        }

    @Test
    fun storage_failure_does_not_stop_the_next_login() =
        runTest {
            session.logins = flowOf(true, false, true)
            favourites.failNextWrite = true
            runImport { Result.success(listOf(repo)) }
            assertEquals(1, logger.warnings.size)
            assertEquals(repo.id, favourites.added.single().repoId)
        }

    @Test
    fun cancellation_inside_a_result_is_not_reported_as_a_failure() =
        runTest {
            runImport { Result.failure(CancellationException()) }
            assertTrue(logger.warnings.isEmpty())
            assertTrue(favourites.added.isEmpty())
        }

    @Test
    fun logout_cancels_the_lookup_without_writing_or_logging() =
        runTest {
            session.logins = flowOf(true, false)
            var cancelled = false
            runImport {
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
            assertTrue(cancelled)
            assertTrue(logger.warnings.isEmpty())
            assertTrue(favourites.added.isEmpty())
        }

    private suspend fun runImport(load: suspend (String) -> Result<List<DeveloperRepository>>) {
        val profiles =
            object : DeveloperProfileRepository {
                override suspend fun getDeveloperRepositories(
                    username: String,
                    includeForks: Boolean,
                ): Result<List<DeveloperRepository>> {
                    assertTrue(includeForks)
                    return load(username)
                }

                override suspend fun getDeveloperProfile(username: String) = error("Unused")

                override suspend fun getContributionCalendar(username: String) = error("Unused")
            }
        AddOwnRepositoriesToFavouritesUseCase(session, profiles, favourites, logger)()
    }

    private class Session : UserSessionRepository {
        var logins: Flow<Boolean> = flowOf(true)
        var profile: UserProfile? = UserProfile(1, "avatar", "Owner", "owner", null, 1, 0, 0)

        override fun isUserLoggedIn() = logins

        override fun getUser() = flowOf(profile)

        override val lastKnownSession = null
        override val sessionExpiredEvent = MutableSharedFlow<Unit>()

        override suspend fun isCurrentlyUserLoggedIn() = error("Unused")

        override suspend fun primeSession() = error("Unused")

        override fun clearLastKnownSession() = error("Unused")

        override suspend fun notifySessionExpired(tokenKey: String?) = error("Unused")

        override suspend fun notifyRequestSucceeded(tokenKey: String?) = error("Unused")

        override suspend fun logout() = error("Unused")
    }

    private class Favourites : FavouritesRepository {
        val added = mutableListOf<FavoriteRepo>()
        var failNextWrite = false

        override suspend fun addFavorite(repo: FavoriteRepo) {
            if (failNextWrite) {
                failNextWrite = false
                throw SQLiteException("Database busy")
            }
            added += repo
        }

        override fun getAllFavorites() = error("Unused")

        override fun isFavorite(repoId: Long) = error("Unused")

        override suspend fun isFavoriteSync(repoId: Long) = error("Unused")

        override suspend fun toggleFavorite(repo: FavoriteRepo) = error("Unused")

        override suspend fun updateFavoriteInstallStatus(
            repoId: Long,
            installed: Boolean,
            packageName: String?,
        ) = error("Unused")
    }

    private class Logger : KomiStoreLogger {
        val warnings = mutableListOf<String>()

        override fun warn(message: String) {
            warnings += message
        }

        override fun debug(message: String) = Unit

        override fun info(message: String) = Unit

        override fun error(
            message: String,
            throwable: Throwable?,
        ) = Unit
    }
}
