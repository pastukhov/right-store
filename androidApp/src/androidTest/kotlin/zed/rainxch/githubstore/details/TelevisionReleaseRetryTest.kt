package zed.rainxch.githubstore.details

import android.content.pm.PackageManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zed.rainxch.core.presentation.locals.LocalTelevisionLayout
import zed.rainxch.core.presentation.personality.classicPersonality
import zed.rainxch.core.presentation.personality.utils.PersonalityTheme
import zed.rainxch.details.presentation.components.ReleasesStatus
import zed.rainxch.details.presentation.components.ReleasesStatusCard
import zed.rainxch.githubstore.MainActivity

@RunWith(AndroidJUnit4::class)
class TelevisionReleaseRetryTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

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
