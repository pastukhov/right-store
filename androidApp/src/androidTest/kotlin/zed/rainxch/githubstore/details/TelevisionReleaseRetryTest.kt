package zed.rainxch.githubstore.details

import android.content.pm.PackageManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zed.rainxch.core.domain.model.account.github.GithubRelease
import zed.rainxch.core.presentation.components.overlays.KomiToastState
import zed.rainxch.core.presentation.locals.LocalTelevisionLayout
import zed.rainxch.core.presentation.personality.classicPersonality
import zed.rainxch.core.presentation.personality.utils.PersonalityTheme
import zed.rainxch.details.presentation.DetailsAction
import zed.rainxch.details.presentation.DetailsScreen
import zed.rainxch.details.presentation.DetailsState
import zed.rainxch.details.presentation.components.ReleasesStatus
import zed.rainxch.details.presentation.components.ReleasesStatusCard
import zed.rainxch.githubstore.MainActivity

@RunWith(AndroidJUnit4::class)
class TelevisionReleaseRetryTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun downFromBackReturnsToReleaseControls() {
        assumeTrue(rule.activity.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK))
        val release = GithubRelease(1L, "v1", null, null, "", null, emptyList(), "", "", "")
        val state = DetailsState(isLoading = false, allReleases = persistentListOf(release))
        val actions = mutableListOf<DetailsAction>()
        val toast = KomiToastState()
        rule.runOnUiThread {
            rule.activity.setContent {
                CompositionLocalProvider(LocalTelevisionLayout provides true) {
                    PersonalityTheme(classicPersonality()) {
                        DetailsScreen(state, { actions.add(it) }, toast)
                    }
                }
            }
        }

        val focused = rule.onNode(isFocused())
        focused.performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNode(isFocused() and hasClickAction()).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.runOnIdle { assertTrue(actions.single() == DetailsAction.OnNavigateBackClick) }
        focused.performKeyInput { pressKey(Key.DirectionDown) }
        focused.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionCenter)
        }
        rule.runOnIdle { assertTrue(actions.last() is DetailsAction.SelectReleaseCategory) }
    }

    @Test
    fun retryReceivesFocusAndAcceptsDpadCenterAfterEachFailure() {
        assumeTrue(rule.activity.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK))
        val status = mutableStateOf(ReleasesStatus.RETRYING)
        rule.runOnUiThread {
            rule.activity.setContent {
                CompositionLocalProvider(LocalTelevisionLayout provides true) {
                    PersonalityTheme(classicPersonality()) {
                        ReleasesStatusCard(
                            status = status.value,
                            onRetry = { status.value = ReleasesStatus.RETRYING },
                        )
                    }
                }
            }
        }

        val retry = rule.onNode(hasClickAction())
        repeat(2) {
            retry.assertDoesNotExist()
            rule.runOnIdle { status.value = ReleasesStatus.FAILED }
            retry.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        }
        retry.assertDoesNotExist()
    }
}
