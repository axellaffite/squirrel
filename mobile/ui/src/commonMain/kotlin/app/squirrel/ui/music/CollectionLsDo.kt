package app.squirrel.ui.music

import app.squirrel.shared.music.PinKind
import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import io.github.axellaffite.lsdo.mapState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DownloadView(
    @Doc("Downloads only on Wi-Fi") val wifiOnly: Boolean,
    @Doc("Tracks on the phone") val done: Int,
    @Doc("Tracks it keeps") val tracks: Int,
    @Doc("Bytes on the phone so far") val bytes: Long,
    @Doc("Bytes in all") val size: Long,
)

@Serializable
data class CollectionView(
    @Doc("album or playlist") val kind: String,
    val id: String,
    val title: String,
    @Doc("The album's artist, or who shared the playlist") val subtitle: String? = null,
    val year: Int? = null,
    @Doc("In order; null until loaded") val tracks: List<TrackRow>? = null,
    @Doc("Album: you liked it") val favourite: Boolean = false,
    @Doc("Yours (false: shared with you, read-only: no rename, delete or remove)") val mine: Boolean = true,
    @Doc("Kept on this phone for offline listening, with its progress; null when not") val download: DownloadView? = null,
    @Doc("The server is out of reach: the tracks are those downloaded") val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    @Doc("What the last action said") val notice: String? = null,
)

@Serializable
sealed interface CollectionIntent {
    @Serializable @SerialName("refresh") @Doc("Reload the page")
    data object Refresh : CollectionIntent

    @Serializable @SerialName("play") @Doc("Play from the track at index (0 = the first), as tapping a row does; shuffle shuffles the rest")
    data class Play(val index: Int = 0, val shuffle: Boolean = false) : CollectionIntent

    @Serializable @SerialName("like") @Doc("Album only: like or unlike it (on)")
    data class Like(val on: Boolean) : CollectionIntent

    @Serializable @SerialName("like_track") @Doc("Like or unlike one of its tracks")
    data class LikeTrack(val id: String, val on: Boolean) : CollectionIntent

    @Serializable @SerialName("play_next") @Doc("Queue a track right after the one playing")
    data class PlayNext(val id: String) : CollectionIntent

    @Serializable @SerialName("add_to_queue") @Doc("Queue a track at the end")
    data class AddToQueue(val id: String) : CollectionIntent

    @Serializable @SerialName("add_to_playlist") @Doc("Add a track to one of your playlists (playlist id), or to a new one named new_name")
    data class AddToPlaylist(val id: String, val playlist: String? = null, val newName: String? = null) : CollectionIntent

    @Serializable @SerialName("download") @Doc("Keep it on this phone for offline listening (wifi_only: only on Wi-Fi); again changes wifi_only")
    data class Download(val wifiOnly: Boolean = true) : CollectionIntent

    @Serializable @SerialName("remove_download") @Doc("Delete it from this phone (tracks another download keeps stay)")
    data object RemoveDownload : CollectionIntent

    @Serializable @SerialName("rename") @Doc("Your playlist only: rename it")
    data class Rename(val name: String) : CollectionIntent

    @Serializable @SerialName("delete") @Doc("Your playlist only: delete it (the tracks stay in your library); the page closes")
    data object Delete : CollectionIntent

    @Serializable @SerialName("remove") @Doc("Your playlist only: take one item out (item_id of the row)")
    data class Remove(val itemId: String) : CollectionIntent
}

internal fun collectionView(vm: CollectionViewModel, state: CollectionState, playingId: String?) = CollectionView(
    kind = vm.key.kind.value,
    id = vm.key.id,
    title = state.title,
    subtitle = state.subtitle,
    year = state.year,
    tracks = state.tracks?.map { it.track.row(playingId, it.itemId) },
    favourite = state.favourite,
    mine = state.mine,
    download = state.pin?.let { DownloadView(it.wifiOnly, it.done, it.tracks, it.bytes, it.size) },
    offline = state.offline,
    loading = state.loading,
    error = state.error,
    notice = state.notice,
)

/** An album's ("music_album") or a playlist's ("music_playlist") page as an LS-DO screen. */
class CollectionLsDo(
    private val vm: CollectionViewModel,
    private val playingId: () -> String? = { null },
    private val onDeleted: () -> Unit = {},
) : LsDoScreen<CollectionView, CollectionIntent> {
    override val lsdo = lsdoSpec<CollectionView, CollectionIntent>()
    override val state: StateFlow<CollectionView> = vm.state.mapState { collectionView(vm, it, playingId()) }

    private fun track(id: String) = vm.tracks().firstOrNull { it.id == id }

    override suspend fun perform(intent: CollectionIntent): String? {
        val album = vm.key.kind == PinKind.Album
        val own = !album && vm.state.value.mine && !vm.state.value.offline
        return when (intent) {
            CollectionIntent.Refresh -> null.also { vm.load() }
            is CollectionIntent.Play -> if (vm.tracks().isEmpty()) "Nothing to play." else null.also { vm.play(intent.index, intent.shuffle) }
            is CollectionIntent.Like -> if (!album) "Only albums are liked; like tracks with like_track." else vm.like(intent.on)
            is CollectionIntent.LikeTrack -> if (track(intent.id) == null) noTrack(intent.id) else vm.likeTrack(intent.id, intent.on)
            is CollectionIntent.PlayNext -> track(intent.id)?.let { vm.actions.playNext(it); null } ?: noTrack(intent.id)
            is CollectionIntent.AddToQueue -> track(intent.id)?.let { vm.actions.addToQueue(it); null } ?: noTrack(intent.id)
            is CollectionIntent.AddToPlaylist -> addToPlaylist(intent)
            is CollectionIntent.Download -> null.also { vm.pin(intent.wifiOnly) }
            CollectionIntent.RemoveDownload -> if (vm.state.value.pin == null) "It is not downloaded." else null.also { vm.unpin() }
            is CollectionIntent.Rename -> if (!own) notYours() else playlistNameProblem(intent.name) ?: vm.rename(intent.name)
            CollectionIntent.Delete -> if (!own) notYours() else vm.delete().also { if (it == null) onDeleted() }
            is CollectionIntent.Remove -> when {
                !own -> notYours()
                vm.state.value.tracks.orEmpty().none { it.itemId == intent.itemId } -> "\"${intent.itemId}\" is not an item of this playlist."
                else -> vm.remove(intent.itemId)
            }
        }
    }

    private suspend fun addToPlaylist(intent: CollectionIntent.AddToPlaylist): String? {
        val track = track(intent.id) ?: return noTrack(intent.id)
        intent.newName?.let { name -> return playlistNameProblem(name) ?: vm.actions.addToNewPlaylist(listOf(track), name) }
        val id = intent.playlist ?: return "Give a playlist id or a new_name."
        val playlist = vm.actions.ownPlaylists()?.firstOrNull { it.id == id } ?: return "\"$id\" is not one of your playlists."
        return vm.actions.addToPlaylist(listOf(track), playlist.id, playlist.name)
    }

    private fun noTrack(id: String) = "\"$id\" is not a track of this page."

    private fun notYours() = "Only your own playlists can be changed."

    override fun availableIntents(state: CollectionView): Set<String> = buildSet {
        add("refresh")
        if (!state.tracks.isNullOrEmpty()) addAll(listOf("play", "play_next", "add_to_queue"))
        if (!state.offline && !state.tracks.isNullOrEmpty()) addAll(listOf("like_track", "add_to_playlist"))
        if (state.kind == "album" && !state.offline) add("like")
        if (!state.offline || state.download != null) add("download")
        if (state.download != null) add("remove_download")
        if (state.kind == "playlist" && state.mine && !state.offline) {
            addAll(listOf("rename", "delete"))
            if (!state.tracks.isNullOrEmpty()) add("remove")
        }
    }

    override fun isBusy(state: CollectionView): Boolean = state.loading
}
