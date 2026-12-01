package app.squirrel.shared.music

/** A play counts after 30 seconds of listening. */
const val PLAY_COUNTS_AFTER_MS = 30_000L

/** How long [durationMs] must be listened to for a play: 30 s, or half the track if shorter. */
fun playThreshold(durationMs: Long): Long =
    if (durationMs <= 0) PLAY_COUNTS_AFTER_MS else minOf(PLAY_COUNTS_AFTER_MS, durationMs / 2)

/**
 * Counts plays as the server wants them: once per playthrough, after 30 s or half the track of
 * actual listening (time played, not the position: seeking ahead does not count). The player
 * calls [start] when a track starts from its beginning (a new item, or a repeat), and [played]
 * as time passes while it plays.
 */
class PlayCounter {
    private var trackId: String? = null
    private var threshold = PLAY_COUNTS_AFTER_MS
    private var listened = 0L
    private var counted = false

    fun start(trackId: String?, durationMs: Long) {
        this.trackId = trackId
        threshold = playThreshold(durationMs)
        listened = 0
        counted = false
    }

    /** The duration is often known only once the player read the file. */
    fun durationKnown(durationMs: Long) {
        if (!counted && durationMs > 0) threshold = playThreshold(durationMs)
    }

    /** [ms] more of listening; the track id the moment the play counts, else null. */
    fun played(ms: Long): String? {
        val id = trackId ?: return null
        if (counted || ms <= 0) return null
        listened += ms
        if (listened < threshold) return null
        counted = true
        return id
    }
}
