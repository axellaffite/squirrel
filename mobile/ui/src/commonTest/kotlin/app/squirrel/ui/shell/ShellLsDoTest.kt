package app.squirrel.ui.shell

import io.github.axellaffite.lsdo.runtime.LsDoRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

class ShellLsDoTest {
    @Test
    fun goToSelectsTheTabTheWayTheBottomBarDoes() = runTest {
        val selected = mutableListOf<AppTab>()
        lateinit var shell: ShellLsDo
        shell = ShellLsDo(AppTab.Photos) { tab -> selected += tab; shell.shown(tab) }
        val registry = LsDoRegistry(settle = 10.milliseconds)
        registry.register("app", shell)

        val done = registry.perform("app", Json.parseToJsonElement("""{"type":"go_to","tab":"files"}"""))

        assertEquals(listOf(AppTab.Files), selected)
        val app = done.screens.getValue("screens").jsonArray.single().jsonObject
        assertEquals("files", app.getValue("state").jsonObject.getValue("tab").jsonPrimitive.content)
    }

    @Test
    fun theTabParameterListsEverySection() {
        val registry = LsDoRegistry()
        registry.register("app", ShellLsDo(AppTab.Photos) {})

        val goTo = requireNotNull(registry.ls("app")).getValue("actions").jsonArray.single().jsonObject
        val tabs = goTo.getValue("params").jsonObject.getValue("properties").jsonObject.getValue("tab").jsonObject.getValue("enum").jsonArray

        assertEquals(listOf("photos", "files", "shared", "backup", "music"), tabs.map { it.jsonPrimitive.content })
    }

    @Test
    fun withMusicBackupLeavesTheBarButStaysReachable() = runTest {
        val selected = mutableListOf<AppTab>()
        val shell = ShellLsDo(AppTab.Photos, listOf(AppTab.Photos, AppTab.Files, AppTab.Shared, AppTab.Music)) { selected += it }
        val registry = LsDoRegistry(settle = 10.milliseconds)
        registry.register("app", shell)
        assertEquals(listOf(AppTab.Photos, AppTab.Files, AppTab.Shared, AppTab.Music), shell.state.value.tabs)
        registry.perform("app", Json.parseToJsonElement("""{"type":"go_to","tab":"backup"}"""))
        assertEquals(listOf(AppTab.Backup), selected)
    }

    @Test
    fun withoutMusicThereIsNoMusicSection() = runTest {
        val registry = LsDoRegistry(settle = 10.milliseconds)
        registry.register("app", ShellLsDo(AppTab.Photos) {})
        val refused = registry.perform("app", Json.parseToJsonElement("""{"type":"go_to","tab":"music"}"""))
        assertEquals("There is no Music section on this phone.", refused.message)
    }
}
