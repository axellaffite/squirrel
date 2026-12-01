package app.squirrel.ui.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.components.MenuAction
import app.squirrel.ui.AppGraph
import app.squirrel.ui.files.LocalFilePicker
import app.squirrel.ui.files.PickKind
import app.squirrel.ui.files.UploadsViewModel
import app.squirrel.ui.photos.UNREACHABLE
import kotlinx.coroutines.launch

/** Extensions of the audio files the server reads (it refuses other names in Music). */
private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "aif", "aiff")

/** Whether [name] is an audio file the library takes, by its extension. */
fun isAudioName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

/** What adding music says about files left out; null when every file was audio. */
fun refusedNotice(names: List<String>): String? = when (names.size) {
    0 -> null
    1 -> "${names[0]} isn't audio, so it was not added."
    else -> "${names.size} files aren't audio, so they were not added."
}

/**
 * The bottom bar's + on the Music tab: "Add music" picks audio files and uploads them into the
 * hidden Music folder; they join the library once the server has read their tags. It shares the
 * session's upload queue ([UploadsViewModel], key "uploads") and the Music home's view model,
 * which shows the uploads and refreshes until the new tracks are read.
 */
@Composable
fun musicAddMenu(graph: AppGraph, showMusic: () -> Unit): List<MenuAction> {
    val api = graph.api ?: return emptyList()
    val deps = remember(graph.api) { graph.musicDeps() } ?: return emptyList()
    val picker = LocalFilePicker.current ?: return emptyList()
    val uploads = viewModel(key = "uploads") { UploadsViewModel(api) }
    val home = viewModel(key = "music-home") { MusicHomeViewModel(deps) }
    val scope = rememberCoroutineScope()
    return listOf(
        MenuAction("Add music", SquirrelIcon.Music) {
            scope.launch {
                val folder = home.uploadFolder()
                if (folder == null) {
                    home.tell(UNREACHABLE)
                    showMusic()
                    return@launch
                }
                val picked = picker.pick(PickKind.Audio)
                if (picked.isEmpty()) return@launch
                val (audio, other) = picked.partition { isAudioName(it.name) }
                other.forEach { it.release() }
                home.tell(refusedNotice(other.map { it.name }))
                if (audio.isNotEmpty()) uploads.enqueue(audio, folder)
                showMusic()
            }
        },
    )
}
