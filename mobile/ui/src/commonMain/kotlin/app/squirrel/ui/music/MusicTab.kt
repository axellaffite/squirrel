package app.squirrel.ui.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.squirrel.shared.music.PinKey
import app.squirrel.shared.music.PinKind
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.IconButton
import app.squirrel.theme.components.TabItem
import app.squirrel.theme.components.Tabs
import app.squirrel.ui.AppGraph
import app.squirrel.ui.OnForeground
import app.squirrel.ui.files.UploadsViewModel
import app.squirrel.ui.shell.Navigator
import app.squirrel.ui.shell.PageHeader
import io.github.axellaffite.lsdo.compose.RegisterLsDo
import kotlinx.coroutines.flow.MutableStateFlow

/** Music: home rows and full lists under one title, album, artist and playlist pages, search. */
@Composable
fun MusicTab(graph: AppGraph) {
    val deps = remember(graph.api) { graph.musicDeps() } ?: return
    val nav = viewModel(key = "nav-music") { Navigator<MusicRoute>(MusicRoute.Home) }
    val stack by nav.stack.collectAsStateWithLifecycle()
    var sectionName by rememberSaveable { mutableStateOf(MusicSection.Home.name) }
    val section = MusicSection.valueOf(sectionName)
    val navLsDo = remember(nav) { MusicNavLsDo(nav, section) { sectionName = it.name } }
    LaunchedEffect(stack, section) { navLsDo.shown(stack.last(), section) }
    RegisterLsDo("music_nav", navLsDo)
    val playback by (graph.music?.playback ?: remember { MutableStateFlow(Playback()) }).collectAsStateWithLifecycle()
    val playingId = playback.current?.id
    val playing = { graph.music?.playback?.value?.current?.id }
    val open = remember(nav) {
        MusicOpen(
            album = { id, title -> nav.push(MusicRoute.Album(id, title)) },
            artist = { id, name -> nav.push(MusicRoute.Artist(id, name)) },
            playlist = { id, name -> nav.push(MusicRoute.Playlist(id, name)) },
        )
    }
    when (val route = stack.last()) {
        MusicRoute.Home -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
            PageHeader("Music", actions = {
                IconButton(SquirrelIcon.Search, label = "Search music", onClick = { nav.push(MusicRoute.Search) })
            })
            // Five tabs are wider than a phone: the row scrolls instead of squeezing the last one,
            // and follows the chosen tab towards whichever end it is nearer.
            val tabsScroll = rememberScrollState()
            LaunchedEffect(section) {
                val last = MusicSection.entries.lastIndex
                tabsScroll.animateScrollTo(tabsScroll.maxValue * section.ordinal / last)
            }
            Tabs(
                MusicSection.entries.map { TabItem(it.label) },
                section.ordinal,
                onSelect = { sectionName = MusicSection.entries[it].name },
                modifier = Modifier.horizontalScroll(tabsScroll),
            )
            val library = section.library
            if (library == null) {
                val vm = viewModel(key = "music-home") { MusicHomeViewModel(deps) }
                OnForeground { vm.refresh() }
                RegisterLsDo("music_home", remember(vm) { MusicHomeLsDo(vm, playing) })
                val api = graph.api
                if (api != null) {
                    val uploads = viewModel(key = "uploads") { UploadsViewModel(api) }
                    MusicHome(vm, playingId, open, uploads)
                } else {
                    MusicHome(vm, playingId, open, uploads = null)
                }
            } else {
                val vm = viewModel(key = "music-library-${library.name}") { LibraryViewModel(deps, library) }
                RegisterLsDo("music_library", remember(vm) { LibraryLsDo(vm, playing) })
                LibraryList(vm, playingId, open)
            }
        }
        is MusicRoute.Album -> Collection(deps, PinKey(PinKind.Album, route.id), route.title, "music_album", playingId, playing, nav, open)
        is MusicRoute.Playlist -> Collection(deps, PinKey(PinKind.Playlist, route.id), route.name, "music_playlist", playingId, playing, nav, open)
        is MusicRoute.Artist -> {
            val vm = viewModel(key = "music-artist-${route.id}") { ArtistViewModel(deps, route.id, route.name) }
            RegisterLsDo("music_artist", remember(vm) { ArtistLsDo(vm) })
            ArtistPage(vm, onBack = { nav.pop() }, open = open)
        }
        MusicRoute.Search -> {
            val vm = viewModel(key = "music-search") { MusicSearchViewModel(deps) }
            RegisterLsDo("music_search", remember(vm) { MusicSearchLsDo(vm, playing) })
            MusicSearchPage(vm, playingId, onBack = { nav.pop() }, open = open)
        }
    }
}

@Composable
private fun Collection(
    deps: MusicDeps,
    key: PinKey,
    title: String,
    screen: String,
    playingId: String?,
    playing: () -> String?,
    nav: Navigator<MusicRoute>,
    open: MusicOpen,
) {
    val vm = viewModel(key = "music-${key.kind.value}-${key.id}") { CollectionViewModel(deps, key, title) }
    RegisterLsDo(screen, remember(vm) { CollectionLsDo(vm, playing) })
    CollectionPage(vm, playingId, onBack = { nav.pop() }, onAlbum = open::trackAlbum, onArtist = open::trackArtist)
}

/**
 * The mini player over the bottom bar and its Now playing sheet, on every tab while the queue is
 * not empty; also the "player" LS-DO screen.
 */
@Composable
fun MusicPlayerHost(player: MusicPlatform, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val lsdo = remember(player) { PlayerLsDo(player, scope) }
    RegisterLsDo("player", lsdo)
    val playback by player.playback.collectAsStateWithLifecycle()
    val sheet by lsdo.sheet.collectAsStateWithLifecycle()
    MiniPlayer(playback, player, onOpen = { lsdo.setSheet(true) }, modifier = modifier)
    if (sheet && playback.current != null) NowPlayingSheet(playback, player, onClose = { lsdo.setSheet(false) })
}
