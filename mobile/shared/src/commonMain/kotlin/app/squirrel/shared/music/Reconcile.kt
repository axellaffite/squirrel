package app.squirrel.shared.music

/** What can be kept on the phone. */
enum class PinKind(val value: String) {
    Album("album"),
    Playlist("playlist"),
    ;

    companion object {
        fun of(value: String): PinKind? = entries.firstOrNull { it.value == value }
    }
}

data class PinKey(val kind: PinKind, val id: String)

/** A pin and the tracks it keeps now (its album or playlist, in order). */
data class PinnedTracks(val key: PinKey, val wifiOnly: Boolean, val tracks: List<MusicTrack>)

/** A download the phone has (or is getting). */
data class Held(val nodeId: String, val contentVersion: String, val wifiOnly: Boolean, val failed: Boolean = false)

/** One download to start: [wifiOnly] only when every pin keeping the track says so. */
data class Wanted(val track: MusicTrack, val wifiOnly: Boolean)

/**
 * What to change so the downloads match the pins: [remove] first (a new content version is
 * removed, then added again), then [add]; [restart] are kept downloads whose network condition
 * changed or that failed, started again with it.
 */
data class DownloadPlan(
    val add: List<Wanted> = emptyList(),
    val remove: List<String> = emptyList(),
    val restart: List<Wanted> = emptyList(),
) {
    val isEmpty: Boolean get() = add.isEmpty() && remove.isEmpty() && restart.isEmpty()
}

/**
 * Pure: the downloads [pins] need against those [held]. A track two pins keep is wanted once,
 * Wi-Fi only unless one of them allows mobile data; a track no pin keeps any more goes.
 */
fun planDownloads(pins: List<PinnedTracks>, held: List<Held>): DownloadPlan {
    val wanted = LinkedHashMap<String, Wanted>()
    pins.forEach { pin ->
        pin.tracks.forEach { track ->
            val before = wanted[track.id]
            wanted[track.id] = Wanted(track, (before?.wifiOnly ?: true) && pin.wifiOnly)
        }
    }
    val byId = held.associateBy { it.nodeId }
    val add = mutableListOf<Wanted>()
    val remove = mutableListOf<String>()
    val restart = mutableListOf<Wanted>()
    wanted.values.forEach { want ->
        val have = byId[want.track.id]
        when {
            have == null -> add += want
            have.contentVersion != want.track.contentVersion -> {
                remove += have.nodeId
                add += want
            }
            have.wifiOnly != want.wifiOnly || have.failed -> restart += want
        }
    }
    held.filter { it.nodeId !in wanted }.forEach { remove += it.nodeId }
    return DownloadPlan(add = add, remove = remove.distinct(), restart = restart)
}
