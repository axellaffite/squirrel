package app.squirrel.ui

import app.squirrel.ui.backup.AlbumPickerIntent
import app.squirrel.ui.backup.AlbumPickerView
import app.squirrel.ui.backup.BackupIntent
import app.squirrel.ui.backup.BackupSettingsIntent
import app.squirrel.ui.backup.BackupSettingsView
import app.squirrel.ui.backup.BackupView
import app.squirrel.ui.explore.ExploreIntent
import app.squirrel.ui.explore.ExploreView
import app.squirrel.ui.files.FilesIntent
import app.squirrel.ui.files.FilesNavIntent
import app.squirrel.ui.files.FilesNavState
import app.squirrel.ui.files.FilesState
import app.squirrel.ui.files.UploadsIntent
import app.squirrel.ui.files.UploadsState
import app.squirrel.ui.music.ArtistIntent
import app.squirrel.ui.music.ArtistView
import app.squirrel.ui.music.CollectionIntent
import app.squirrel.ui.music.CollectionView
import app.squirrel.ui.music.LibraryIntent
import app.squirrel.ui.music.LibraryView
import app.squirrel.ui.music.MusicHomeIntent
import app.squirrel.ui.music.MusicHomeView
import app.squirrel.ui.music.MusicNavIntent
import app.squirrel.ui.music.MusicNavState
import app.squirrel.ui.music.MusicSearchIntent
import app.squirrel.ui.music.MusicSearchView
import app.squirrel.ui.music.PlayerIntent
import app.squirrel.ui.music.PlayerView
import app.squirrel.ui.notifications.NotificationsIntent
import app.squirrel.ui.notifications.NotificationsView
import app.squirrel.ui.photos.AlbumIntent
import app.squirrel.ui.photos.AlbumListView
import app.squirrel.ui.photos.AlbumRulesIntent
import app.squirrel.ui.photos.AlbumRulesView
import app.squirrel.ui.photos.AlbumView
import app.squirrel.ui.photos.AlbumsIntent
import app.squirrel.ui.photos.BlurFilterIntent
import app.squirrel.ui.photos.BlurFilterView
import app.squirrel.ui.photos.BlurredIntent
import app.squirrel.ui.photos.BlurredView
import app.squirrel.ui.photos.PhotosIntent
import app.squirrel.ui.photos.PhotosView
import app.squirrel.ui.photos.TimelineIntent
import app.squirrel.ui.photos.TimelineView
import app.squirrel.ui.search.DocumentSearchIntent
import app.squirrel.ui.search.DocumentSearchLsDoState
import app.squirrel.ui.search.PhotoSearchIntent
import app.squirrel.ui.search.PhotoSearchView
import app.squirrel.ui.friends.FriendsIntent
import app.squirrel.ui.friends.FriendsView
import app.squirrel.ui.sharing.PublicLinksIntent
import app.squirrel.ui.sharing.PublicLinksView
import app.squirrel.ui.sharing.ShareIntent
import app.squirrel.ui.sharing.ShareView
import app.squirrel.ui.sharing.SharedListIntent
import app.squirrel.ui.sharing.SharedListState
import app.squirrel.ui.sharing.SharedNavIntent
import app.squirrel.ui.sharing.SharedNavState
import app.squirrel.ui.shell.AppIntent
import app.squirrel.ui.shell.AppState
import app.squirrel.ui.signin.SignInIntent
import app.squirrel.ui.signin.SignInView
import io.github.axellaffite.lsdo.LsDoEntry
import io.github.axellaffite.lsdo.LsDoSpec
import io.github.axellaffite.lsdo.lsdoSpec

/**
 * Every LS-DO screen of the app, shown or not: the catalog (`scripts/lsdo catalog`,
 * `mobile/lsdo-catalog.json`). A screen added to LS-DO is added here, with how to reach it.
 */
private fun entry(name: String, description: String, spec: LsDoSpec<*, *>) = LsDoEntry(name, description, spec)

val LsDoScreens: List<LsDoEntry> = listOf(
    LsDoEntry(
        "app",
        "The shell once signed in: the bottom bar's sections (photos, files, shared, and music where the phone plays music, else backup; backup then opens from the account menu, and go_to backup still shows it). Always shown after sign-in.",
        lsdoSpec<AppState, AppIntent>(),
    ),
    LsDoEntry(
        "files",
        "Your own folders, in the Files section. Reached by: app go_to files (it starts at the top level).",
        lsdoSpec<FilesState, FilesIntent>(),
    ),
    LsDoEntry(
        "shared",
        "A folder someone shared with you, in the same browser as files; its top is the shared folder. Reached by: app go_to shared, then shared_list open <share id of a folder>.",
        lsdoSpec<FilesState, FilesIntent>(),
    ),
    entry("notifications", "The bell in the top row (unread count) and its sheet: open, page, mark read, open an item (its subject in the Shared section: shared_nav, shared_list). Always shown after sign-in.", lsdoSpec<NotificationsView, NotificationsIntent>()),
    entry("signin", "The sign-in flow: the server address, then username and password (step: server / credentials / signed_in). The password is never in the state (passwordSet only). Reached by: a fresh install or after sign-out.", lsdoSpec<SignInView, SignInIntent>()),
    entry("files_nav", "The Files section's pages (browse, search): search opens document search, back closes it. Reached by: app go_to files.", lsdoSpec<FilesNavState, FilesNavIntent>()),
    entry("document_search", "Search of file names and PDF/text contents; snippets mark matches with **...**. Reached by: app go_to files, then files_nav search.", lsdoSpec<DocumentSearchLsDoState, DocumentSearchIntent>()),
    entry("uploads", "Uploads from this phone with their progress and errors (a do never waits for them: ls again). Reached by: any folder page (files or shared).", lsdoSpec<UploadsState, UploadsIntent>()),
    entry("shared_nav", "The Shared section's pages (list, folder, album, photo, friends): friends opens Friends from the list, back returns to the list. Reached by: app go_to shared.", lsdoSpec<SharedNavState, SharedNavIntent>()),
    entry("shared_list", "What others shared with you (open a folder, which shows the shared browser, an album or a photo; leave a share), and what you shared with others (open_mine; manage opens its Share sheet). Reached by: app go_to shared.", lsdoSpec<SharedListState, SharedListIntent>()),
    entry("friends", "Your friends (a one-way list: they are not told): add by username or from suggestions (people you share with), remove. Friends without access show as one-tap picks in the Share sheet. Reached by: app go_to shared, then shared_nav friends.", lsdoSpec<FriendsView, FriendsIntent>()),
    entry("share", "The Share sheet of a folder, file, album or photo you own: share by username or with a friend's pick (share_with), change or stop a share, close. Reached by: tapping Share on something you own (a folder page's header or a row's actions, an album's header, the photo viewer); no LS-DO action opens it yet (scripts/lsdo ui shows the button).", lsdoSpec<ShareView, ShareIntent>()),
    entry("public_links", "The Share sheet's Public link part, for a folder, file or album you own: make a link anyone opens without an account (optional expiry and password; its address is in newUrl once, then gone), revoke the links made so far. Off when the server has no public address (enabled false). Reached by: opening a Share sheet (see share).", lsdoSpec<PublicLinksView, PublicLinksIntent>()),
    entry("photos", "The Photos section's navigation: show timeline / albums / explore, open search, open the blur filter, back. Reached by: app go_to photos.", lsdoSpec<PhotosView, PhotosIntent>()),
    entry("timeline", "Photos by month: page, open a photo, add photos to an album; also the filtered timeline opened from explore. Reached by: app go_to photos (the default), or explore open <id>.", lsdoSpec<TimelineView, TimelineIntent>()),
    entry("albums", "The album list: open, create, new_dynamic (a dynamic album, from rules). Reached by: app go_to photos, then photos show albums.", lsdoSpec<AlbumListView, AlbumsIntent>()),
    entry("album", "One album's page: its photos, rename, cover and removal (owner or write access; never for a dynamic album, whose owner edits its rules instead). Reached by: albums open <id> or albums create <name>.", lsdoSpec<AlbumView, AlbumIntent>()),
    entry("album_rules", "The rule editor of a dynamic album: people and tags (any or all), place, camera, kind, capture days, with a live count of the photos they match; save creates the album or saves its rules. Reached by: albums new_dynamic, or album edit_rules on your own dynamic album. The blur filter's page edits its rules through it too (save saves the filter).", lsdoSpec<AlbumRulesView, AlbumRulesIntent>()),
    entry("blur_filter", "The blur filter's settings: Blur matching photos (on/off), save the rules (edited through album_rules, with the live count), remove the filter. Reached by: app go_to photos, then photos blur_filter (or the account menu's Blur filter).", lsdoSpec<BlurFilterView, BlurFilterIntent>()),
    entry("blurred", "Your photos the blur filter hides (shown blurred everywhere, never loaded): show them all or blur them again (the timeline's Show blurred / Blur again), show one (the viewer's Show), refresh. Always shown after sign-in.", lsdoSpec<BlurredView, BlurredIntent>()),
    entry("explore", "People, places, tags and cameras: open a card (a filtered timeline), see all of a section. Reached by: app go_to photos, then photos show explore.", lsdoSpec<ExploreView, ExploreIntent>()),
    entry("photo_search", "Photo search: text, filter, order, open a result. Reached by: app go_to photos, then photos search.", lsdoSpec<PhotoSearchView, PhotoSearchIntent>()),
    entry("backup", "Backup status, progress, counts and failures: back up now, retry failures, open settings. Needs photo access (else only refresh). Reached by: app go_to backup (the account menu's Backup where the bar has Music).", lsdoSpec<BackupView, BackupIntent>()),
    entry("backup_settings", "Backup settings: the four toggles and this phone's name; back returns to backup. Reached by: backup open_settings.", lsdoSpec<BackupSettingsView, BackupSettingsIntent>()),
    entry("music_nav", "The Music section's pages: the home page (its rows, or a full list: show albums/artists/tracks/playlists), an album, artist or playlist (open_* by id), search, back. Android only. Reached by: app go_to music.", lsdoSpec<MusicNavState, MusicNavIntent>()),
    entry("music_home", "Music home rows: recently played and added, favourites, shared with you, playlists, downloaded; liked tracks to play. Offline (server out of reach): only what is downloaded. Reached by: app go_to music (section home).", lsdoSpec<MusicHomeView, MusicHomeIntent>()),
    entry("music_library", "One full list of the music library (albums, artists, tracks or playlists): page, sort, play a track, new playlist. Offline: the downloads. Reached by: app go_to music, then music_nav show <section>.", lsdoSpec<LibraryView, LibraryIntent>()),
    entry("music_album", "A music album's page: play or shuffle, like, track actions (play next, queue, add to playlist, like), download for offline (Wi-Fi only or not) with progress. Reached by: music_nav open_album <id>.", lsdoSpec<CollectionView, CollectionIntent>()),
    entry("music_playlist", "A playlist's page: as an album, plus rename, delete and remove an item when it is yours (shared playlists are read-only). Reached by: music_nav open_playlist <id>.", lsdoSpec<CollectionView, CollectionIntent>()),
    entry("music_artist", "An artist's albums (open one with music_nav open_album). Reached by: music_nav open_artist <id>.", lsdoSpec<ArtistView, ArtistIntent>()),
    entry("music_search", "Music search (artists, albums, tracks; downloads only offline): search, play a track found. Reached by: app go_to music, then music_nav search.", lsdoSpec<MusicSearchView, MusicSearchIntent>()),
    entry("player", "The music player: the mini player above the bottom bar and its Now playing sheet (open/close), play/pause, next, previous, seek, shuffle, repeat, the queue. Its actions apply once something plays. Always shown after sign-in on Android.", lsdoSpec<PlayerView, PlayerIntent>()),
    entry("album_picker", "Which albums (iOS) or folders (Android) are backed up: open the sheet, toggle, select all. Reached by: app go_to backup (also on backup_settings).", lsdoSpec<AlbumPickerView, AlbumPickerIntent>()),
)
