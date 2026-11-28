package app.squirrel.ui.sharing

import app.squirrel.api.models.PublicLinkDto
import app.squirrel.ui.files.shortDate
import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The server's password rules for links (the same as account passwords). */
const val LINK_PASSWORD_MIN = 10
const val LINK_PASSWORD_MAX = 256

/** How long a new link opens for: the sheet's Expires control. */
enum class LinkExpiry(val label: String, val days: Int?) {
    Never("Never", null),
    Week("7 days", 7),
    Month("30 days", 30),
}

/** When a link made [now] with [expiry] stops opening; null for never. */
fun linkExpiresAt(expiry: LinkExpiry, now: Instant): Instant? = expiry.days?.let { now + it.days }

/** Null when [password] is fine for a link (empty means none); the server has the last word. */
fun linkPasswordProblem(password: String): String? {
    if (password.isEmpty()) return null
    val length = password.codePointCount()
    return when {
        length < LINK_PASSWORD_MIN -> "Use at least $LINK_PASSWORD_MIN characters, or leave it empty."
        length > LINK_PASSWORD_MAX -> "Use at most $LINK_PASSWORD_MAX characters."
        else -> null
    }
}

/** Characters as the server counts them: a surrogate pair is one. */
private fun String.codePointCount(): Int = count { !it.isLowSurrogate() }

/** "Made 27 November 2026". */
fun linkTitle(link: PublicLinkDto, zone: TimeZone = TimeZone.currentSystemDefault()): String = "Made ${shortDate(link.createdAt, zone)}"

/** "Expires 4 December 2026 · Password", "Expired", "No expiry". */
fun linkMeta(link: PublicLinkDto, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val expiresAt = link.expiresAt
    val expiry = when {
        link.expired -> "Expired"
        expiresAt != null -> "Expires ${shortDate(expiresAt, zone)}"
        else -> "No expiry"
    }
    return if (link.hasPassword) "$expiry · Password" else expiry
}
