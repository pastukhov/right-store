package zed.rainxch.core.domain.model.appearance

import kotlin.test.Test
import kotlin.test.assertEquals

class AppPersonalityTest {
    @Test
    fun classicIsUsedWhenThereIsNoRecognizedPreference() {
        for (stored in listOf(null, "", "unknown")) {
            assertEquals(AppPersonality.CLASSIC, AppPersonality.fromName(stored))
        }
    }

    @Test
    fun explicitPreferencesSurviveUpdates() {
        assertEquals(AppPersonality.MANGA, AppPersonality.fromName("MANGA"))
        assertEquals(AppPersonality.CLASSIC, AppPersonality.fromName("CLASSIC"))
    }
}
