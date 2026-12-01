package app.squirrel.ui.music

import io.github.axellaffite.lsdo.Doc
import io.github.axellaffite.lsdo.LsDoScreen
import io.github.axellaffite.lsdo.lsdoSpec
import io.github.axellaffite.lsdo.mapState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ArtistView(
    val id: String,
    val name: String,
    @Doc("By title (music_nav open_album opens one)") val albums: List<AlbumRow> = emptyList(),
    val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

@Serializable
sealed interface ArtistIntent {
    @Serializable @SerialName("refresh") @Doc("Reload the artist's albums")
    data object Refresh : ArtistIntent
}

/** An artist's page as an LS-DO screen ("music_artist"). */
class ArtistLsDo(private val vm: ArtistViewModel) : LsDoScreen<ArtistView, ArtistIntent> {
    override val lsdo = lsdoSpec<ArtistView, ArtistIntent>()
    override val state: StateFlow<ArtistView> = vm.state.mapState { s ->
        ArtistView(vm.id, s.name, s.detail?.albums.orEmpty().map { it.row() }, s.offline, s.loading, s.error)
    }

    override suspend fun perform(intent: ArtistIntent): String? = when (intent) {
        ArtistIntent.Refresh -> null.also { vm.load() }
    }

    override fun isBusy(state: ArtistView): Boolean = state.loading
}
