package app.squirrel.ui.sharing

import app.squirrel.api.models.PublicLinkDto
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class PublicLinksLogicTest {
    private val made = Instant.parse("2026-11-27T10:00:00Z")

    private fun link(expiresAt: Instant? = null, expired: Boolean = false, hasPassword: Boolean = false) =
        PublicLinkDto(createdAt = made, expired = expired, hasPassword = hasPassword, id = "l1", expiresAt = expiresAt)

    @Test
    fun aLinkExpiresAfterTheDaysChosenOrNever() {
        assertNull(linkExpiresAt(LinkExpiry.Never, made))
        assertEquals(made + 7.days, linkExpiresAt(LinkExpiry.Week, made))
        assertEquals(made + 30.days, linkExpiresAt(LinkExpiry.Month, made))
    }

    @Test
    fun aPasswordIsOptionalButNeverShort() {
        assertNull(linkPasswordProblem(""))
        assertNull(linkPasswordProblem("0123456789"))
        assertEquals("Use at least 10 characters, or leave it empty.", linkPasswordProblem("123456789"))
        assertEquals("Use at most 256 characters.", linkPasswordProblem("x".repeat(257)))
        // Five emoji are five characters, not ten.
        assertEquals("Use at least 10 characters, or leave it empty.", linkPasswordProblem("😀".repeat(5)))
    }

    @Test
    fun aLinkSaysWhenItWasMadeAndWhatProtectsIt() {
        val utc = TimeZone.UTC
        assertEquals("Made 27 November 2026", linkTitle(link(), utc))
        assertEquals("No expiry", linkMeta(link(), utc))
        assertEquals("Expires 4 December 2026 · Password", linkMeta(link(expiresAt = made + 7.days, hasPassword = true), utc))
        assertEquals("Expired", linkMeta(link(expiresAt = made - 1.days, expired = true), utc))
    }
}
