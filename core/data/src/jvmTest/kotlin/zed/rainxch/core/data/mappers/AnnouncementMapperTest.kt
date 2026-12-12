package zed.rainxch.core.data.mappers

import zed.rainxch.core.data.dto.AnnouncementDto
import zed.rainxch.core.data.dto.AnnouncementLocaleDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AnnouncementMapperTest {
    private val notice =
        AnnouncementDto(
            id = "release-notice",
            publishedAt = "2026-01-01T00:00:00Z",
            severity = "INFO",
            category = "NEWS",
            title = "Right Store update",
            body = "A new version is available.",
        )

    @Test
    fun filtersCampaignsFromDefaultAndLocalizedContent() {
        val variants =
            listOf(
                notice.copy(id = "support-palestine-banner"),
                notice.copy(body = "Free Palestine"),
                notice.copy(ctaUrl = "https://keepandroidopen.org/"),
                notice.copy(i18n = mapOf("ru" to AnnouncementLocaleDto(title = "Свободу Палестине"))),
            )
        variants.forEach { assertNull(it.toDomain("en-US", "en"), it.id) }
    }

    @Test
    fun rejectsInvalidPublicationDate() {
        assertNull(notice.copy(publishedAt = "invalid").toDomain("en-US", "en"))
    }

    @Test
    fun keepsLocalizedSecurityNotice() {
        val security =
            notice.copy(
                category = "SECURITY",
                i18n = mapOf("ru" to AnnouncementLocaleDto(title = "Обновление безопасности")),
            )

        assertEquals("Обновление безопасности", security.toDomain("ru-RU", "ru")?.title)
    }
}
