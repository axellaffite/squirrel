package app.squirrel.ui.music

import app.squirrel.ui.shell.Navigator
import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The Music tab's pages. */
sealed interface MusicRoute {
    data object Home : MusicRoute
    data class Album(val id: String, val title: String) : MusicRoute
    data class Artist(val id: String, val name: String) : MusicRoute
    data class Playlist(val id: String, val name: String) : MusicRoute
    data object Search : MusicRoute
}

/** What the home page shows under its title: the home rows, or one full list. */
@Serializable
enum class MusicSection(val label: String) {
    @SerialName("home") Home("Home"),
    @SerialName("albums") Albums("Albums"),
    @SerialName("artists") Artists("Artists"),
    @SerialName("tracks") Tracks("Tracks"),
    @SerialName("playlists") Playlists("Playlists"),
    ;

    val library: LibrarySection? get() = when (this) {
        Home -> null
        Albums -> LibrarySection.Albums
        Artists -> LibrarySection.Artists
        Tracks -> LibrarySection.Tracks
        Playlists -> LibrarySection.Playlists
    }
}

@Serializable
enum class MusicPage {
    @SerialName("home") Home,
    @SerialName("album") Album,
    @SerialName("artist") Artist,
    @SerialName("playlist") Playlist,
    @SerialName("search") Search,
}

@Serializable
data class MusicNavState(
    @Doc("The page shown: home (screen music_home or music_library), an album (music_album), an artist (music_artist), a playlist (music_playlist), search (music_search)") val page: MusicPage,
    @Doc("On the home page: the rows (home) or one full list (screen music_library)") val section: MusicSection = MusicSection.Home,
    @Doc("The album, artist or playlist open") val id: String? = null,
    val name: String? = null,
)

/** Moving between the Music tab's pages (LS-DO). */
@Serializable
sealed interface MusicNavIntent {
    @Serializable @SerialName("show") @Doc("On the home page, show the rows or a full list, as its tabs do")
    data class Show(val section: MusicSection) : MusicNavIntent

    @Serializable @SerialName("open_album") @Doc("Open an album's page by id (from any music screen's rows)")
    data class OpenAlbum(val id: String, val title: String = "") : MusicNavIntent

    @Serializable @SerialName("open_artist") @Doc("Open an artist's page by id")
    data class OpenArtist(val id: String, val name: String = "") : MusicNavIntent

    @Serializable @SerialName("open_playlist") @Doc("Open a playlist's page by id")
    data class OpenPlaylist(val id: String, val name: String = "") : MusicNavIntent

    @Serializable @SerialName("search") @Doc("Open music search (screen music_search), as the header's search button does")
    data object Search : MusicNavIntent

    @Serializable @SerialName("back") @Doc("Back one page. Not on the home page")
    data object Back : MusicNavIntent
}

internal fun musicNavState(route: MusicRoute, section: MusicSection): MusicNavState = when (route) {
    MusicRoute.Home -> MusicNavState(MusicPage.Home, section)
    is MusicRoute.Album -> MusicNavState(MusicPage.Album, section, route.id, route.title)
    is MusicRoute.Artist -> MusicNavState(MusicPage.Artist, section, route.id, route.name)
    is MusicRoute.Playlist -> MusicNavState(MusicPage.Playlist, section, route.id, route.name)
    MusicRoute.Search -> MusicNavState(MusicPage.Search, section)
}

/** The Music tab's pages as an LS-DO screen ("music_nav"); the stack stays the tab's [Navigator]. */
class MusicNavLsDo(
    private val nav: Navigator<MusicRoute>,
    initial: MusicSection,
    private val select: (MusicSection) -> Unit,
) : LsDoScreen<MusicNavState, MusicNavIntent> {
    override val lsdo = lsdoSpec<MusicNavState, MusicNavIntent>()

    private var section = initial
    private val _state = MutableStateFlow(musicNavState(nav.top, initial))
    override val state: StateFlow<MusicNavState> = _state.asStateFlow()

    override suspend fun perform(intent: MusicNavIntent): String? {
        when (intent) {
            is MusicNavIntent.Show -> {
                if (nav.top != MusicRoute.Home) return "Sections are on the Music home page: go back first."
                select(intent.section)
                section = intent.section
            }
            is MusicNavIntent.OpenAlbum -> nav.push(MusicRoute.Album(intent.id, intent.title))
            is MusicNavIntent.OpenArtist -> nav.push(MusicRoute.Artist(intent.id, intent.name))
            is MusicNavIntent.OpenPlaylist -> nav.push(MusicRoute.Playlist(intent.id, intent.name))
            MusicNavIntent.Search -> nav.push(MusicRoute.Search)
            MusicNavIntent.Back -> if (!nav.pop()) return "Already on the Music home page."
        }
        shown(nav.top, section)
        return null
    }

    override fun availableIntents(state: MusicNavState): Set<String> = buildSet {
        addAll(listOf("open_album", "open_artist", "open_playlist"))
        if (state.page == MusicPage.Home) addAll(listOf("show", "search")) else add("back")
    }

    /** The tab recomposed with [route] on top and [section] on the home page. */
    fun shown(route: MusicRoute, section: MusicSection) {
        this.section = section
        _state.value = musicNavState(route, section)
    }
}
