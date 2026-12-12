package zed.rainxch.githubstore.usecases

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.firstOrNull
import zed.rainxch.core.domain.logging.KomiStoreLogger
import zed.rainxch.core.domain.model.account.UserProfile
import zed.rainxch.core.domain.model.error.RateLimitException
import zed.rainxch.core.domain.model.repository.FavoriteRepo
import zed.rainxch.core.domain.repository.FavouritesRepository
import zed.rainxch.core.domain.repository.UserSessionRepository
import zed.rainxch.devprofile.domain.repository.DeveloperProfileRepository
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class AddOwnRepositoriesToFavouritesUseCase(
    private val userSessionRepository: UserSessionRepository,
    private val developerProfileRepository: DeveloperProfileRepository,
    private val favouritesRepository: FavouritesRepository,
    private val logger: KomiStoreLogger,
) {
    suspend operator fun invoke() {
        userSessionRepository.isUserLoggedIn().collectLatest { isLoggedIn ->
            if (!isLoggedIn) return@collectLatest
            try {
                userSessionRepository.getUser().firstOrNull()?.let { addRepositories(it) }
            } catch (e: RateLimitException) {
                logFailure(e)
            } catch (e: IOException) {
                logFailure(e)
            } catch (e: SQLiteException) {
                logFailure(e)
            }
        }
    }

    private fun logFailure(error: Exception) {
        logger.warn("Failed to add own repositories to favourites: ${error::class.simpleName}")
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun addRepositories(profile: UserProfile) {
        val repositories =
            developerProfileRepository.getDeveloperRepositories(profile.username, includeForks = true).getOrElse { error ->
                if (error is CancellationException || error !is Exception) throw error
                logFailure(error)
                return
            }
        val now = Clock.System.now().toEpochMilliseconds()

        for (repo in repositories.filter { it.hasInstallableAssets && !it.isFavorite }) {
            currentCoroutineContext().ensureActive()
            favouritesRepository.addFavorite(
                FavoriteRepo(
                    repoId = repo.id,
                    repoName = repo.name,
                    repoOwner = repo.fullName.substringBefore('/'),
                    repoOwnerAvatarUrl = profile.imageUrl,
                    repoDescription = repo.description,
                    primaryLanguage = repo.language,
                    repoUrl = repo.htmlUrl,
                    latestVersion = repo.latestVersion,
                    latestReleaseUrl = null,
                    addedAt = now,
                    lastSyncedAt = now,
                ),
            )
        }
    }
}
