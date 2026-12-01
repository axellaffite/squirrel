package app.squirrel.ui.music

import app.squirrel.shared.api.ApiError
import app.squirrel.shared.music.MusicDownloads
import app.squirrel.shared.music.MusicRepository
import app.squirrel.shared.music.MusicStore
import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.music.PinKey
import app.squirrel.shared.music.isOffline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** What the music screens work with: the server, what the phone keeps, and the player. */
class MusicDeps(
    val repo: MusicRepository,
    val store: MusicStore,
    val downloads: MusicDownloads?,
    val player: MusicPlatform?,
    val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun <T> local(block: MusicStore.() -> T): T = withContext(io) { store.block() }

    /** Pins [key] for download; its tracks are read afresh when the server answers. */
    suspend fun pin(key: PinKey, wifiOnly: Boolean, title: String, subtitle: String?, coverIds: List<String>, tracks: List<MusicTrack>) {
        downloads?.pin(key, wifiOnly, app.squirrel.shared.music.PinContent(title, subtitle, coverIds, tracks), repo::pinContent)
    }

    suspend fun unpin(key: PinKey) {
        downloads?.unpin(key)
    }
}

/** A screen's load: the value, the server out of reach (offline), or its refusal in words. */
sealed interface Loaded<out T> {
    data class Ok<T>(val value: T) : Loaded<T>
    data object Offline : Loaded<Nothing>
    data class Failed(val message: String) : Loaded<Nothing>
}

const val OFFLINE_TEXT = "Offline: only the music downloaded to this phone plays."
private const val UNREACHABLE_TEXT = "Your Squirrel could not be reached. Try again."

/** Runs [block]; a network failure is [Loaded.Offline], the server's refusal its message. */
suspend fun <T> loadMusic(block: suspend () -> T): Loaded<T> = try {
    Loaded.Ok(block())
} catch (e: CancellationException) {
    if (!currentCoroutineContext().isActive) throw e
    Loaded.Offline
} catch (e: Exception) {
    when {
        e.isOffline() -> Loaded.Offline
        else -> Loaded.Failed((e as? ApiError)?.message ?: UNREACHABLE_TEXT)
    }
}

/** A call made for an action (like, rename…): null when it worked, else what to tell the user. */
suspend fun musicAction(block: suspend () -> Unit): String? = when (val result = loadMusic(block)) {
    is Loaded.Ok -> null
    Loaded.Offline -> UNREACHABLE_TEXT
    is Loaded.Failed -> result.message
}
