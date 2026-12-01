package app.squirrel.ui.music

import app.squirrel.shared.music.MusicTrack
import app.squirrel.shared.sync.BackupStatus
import app.squirrel.shared.sync.PauseReason
import app.squirrel.shared.sync.SyncState
import app.squirrel.ui.backup.backupLine
import app.squirrel.ui.shell.Navigator
import io.github.axellaffite.lsdo.runtime.LsDoRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class PlayerAndNavLsDoTest {
    private fun track(id: String) = MusicTrack(id, "v", "Song $id", "Artist", "ar", "Album", "al", "Artist", 200_000)

    private fun intent(text: String) = Json.parseToJsonElement(text)

    @Test
    fun thePlayerIsDrivenLikeTheMiniPlayerAndNowPlaying() = runTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val player = FakeMusicPlatform()
        val lsdo = PlayerLsDo(player, scope)
        val registry = LsDoRegistry(settle = 10.milliseconds).apply { register("player", lsdo) }
        assertFalse(registry.perform("player", intent("""{"type":"toggle"}""")).ok)

        player.play(listOf(track("a"), track("b")), 0)
        assertTrue(registry.perform("player", intent("""{"type":"open"}""")).ok)
        assertTrue(lsdo.sheet.value)
        registry.perform("player", intent("""{"type":"next"}"""))
        registry.perform("player", intent("""{"type":"repeat","mode":"one"}"""))
        val done = registry.perform("player", intent("""{"type":"toggle"}"""))
        val state = done.screens.getValue("screens").jsonArray.single().jsonObject.getValue("state").jsonObject
        assertEquals("b", state.getValue("track").jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals("one", state.getValue("repeat").jsonPrimitive.content)
        assertEquals("false", state.getValue("playing").jsonPrimitive.content)
        assertFalse(registry.perform("player", intent("""{"type":"skip_to","index":7}""")).ok)

        registry.perform("player", intent("""{"type":"clear"}"""))
        assertEquals(null, player.playback.value.current)
        assertFalse(lsdo.sheet.value)
        scope.cancel()
    }

    @Test
    fun theMusicTabsPagesAreOpenedAndLeft() = runTest {
        val nav = Navigator<MusicRoute>(MusicRoute.Home)
        var section = MusicSection.Home
        val lsdo = MusicNavLsDo(nav, section) { section = it }
        val registry = LsDoRegistry(settle = 10.milliseconds).apply { register("music_nav", lsdo) }
        assertTrue(registry.perform("music_nav", intent("""{"type":"show","section":"albums"}""")).ok)
        assertEquals(MusicSection.Albums, section)
        registry.perform("music_nav", intent("""{"type":"open_album","id":"al1","title":"Discovery"}"""))
        assertEquals(MusicRoute.Album("al1", "Discovery"), nav.top)
        assertFalse(registry.perform("music_nav", intent("""{"type":"show","section":"home"}""")).ok)
        assertTrue(registry.perform("music_nav", intent("""{"type":"back"}""")).ok)
        assertFalse(registry.perform("music_nav", intent("""{"type":"back"}""")).ok)
    }

    @Test
    fun photosSaysHowBackupIsDoingInOneLine() {
        assertEquals("Everything is backed up", backupLine(BackupStatus(total = 3, backedUp = 3, lastRun = 1)))
        assertEquals("Backup paused: waiting for Wi-Fi", backupLine(BackupStatus(total = 3, left = 2, state = SyncState.Paused(PauseReason.WifiRequired))))
        assertEquals("Backing up · 2 left", backupLine(BackupStatus(total = 3, left = 2, state = SyncState.Scanning)))
    }

    @Test
    fun playlistNamesAreChecked() {
        assertEquals("Enter a name.", playlistNameProblem("  "))
        assertEquals(null, playlistNameProblem("Road"))
        assertEquals("2 tracks · 7 min", tracksSummary(2, 400_000))
    }
}
