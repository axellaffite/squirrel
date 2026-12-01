package app.squirrel.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.squirrel.theme.Shapes
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.SquirrelTheme
import app.squirrel.theme.Tokens
import app.squirrel.theme.components.Icon
import app.squirrel.ui.images.Thumbnail

/** A track's cover address (`thumbnail` of its node), from the signed-in server; null signed out. */
val LocalCoverUrl = staticCompositionLocalOf<((trackId: String, preview: Boolean) -> String)?> { null }

/** MASTER.md "Album tile" cover: the track's cover, or `music` on `--tint` when there is none. */
@Composable
fun Cover(trackId: String?, modifier: Modifier = Modifier, preview: Boolean = false, empty: SquirrelIcon = SquirrelIcon.Music) {
    val url = trackId?.let { id -> LocalCoverUrl.current?.invoke(id, preview) }
    if (url == null) {
        Box(modifier.background(SquirrelTheme.scheme.tint), contentAlignment = Alignment.Center) {
            Icon(empty, contentDescription = null, tint = SquirrelTheme.scheme.inkMuted, size = Tokens.space6)
        }
    } else {
        Thumbnail(url, blurhash = null, contentDescription = null, modifier = modifier)
    }
}

/** MASTER.md "Playlist mosaic": up to four covers 2 × 2 in the tile's square (one fills it). */
@Composable
fun Mosaic(coverIds: List<String>, modifier: Modifier = Modifier) {
    val ids = coverIds.distinct().take(MOSAIC)
    if (ids.size < MOSAIC) return Cover(ids.firstOrNull(), modifier, empty = SquirrelIcon.ListMusic)
    Column(modifier) {
        ids.chunked(2).forEach { pair ->
            Row(Modifier.weight(1f).fillMaxWidth()) {
                pair.forEach { Cover(it, Modifier.weight(1f).fillMaxSize()) }
            }
        }
    }
}

private const val MOSAIC = 4

/** One album or playlist tile: the square cover over its title and a muted line. */
@Composable
fun MusicTile(title: String, line: String?, modifier: Modifier = Modifier, onClick: () -> Unit, cover: @Composable (Modifier) -> Unit) {
    Column(
        modifier = modifier.clip(Shapes.tile).clickable(role = Role.Button, onClickLabel = "Open $title", onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(Tokens.space1),
    ) {
        cover(Modifier.fillMaxWidth().aspectRatio(Tokens.musicCoverRatio).clip(Shapes.tile))
        BasicText(title, style = SquirrelTheme.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (line != null) BasicText(line, style = SquirrelTheme.type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A tile for the rows and grids. */
data class Tile(val key: String, val title: String, val line: String?, val coverIds: List<String>, val open: () -> Unit)

/** A home row: its title, then tiles that scroll sideways (`--music-tile-min` wide). */
@Composable
fun TileRow(title: String, tiles: List<Tile>) {
    if (tiles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.space2)) {
        BasicText(title, style = SquirrelTheme.type.cardTitle, modifier = Modifier.semantics { heading() })
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Tokens.space3)) {
            items(tiles, key = { it.key }) { tile ->
                MusicTile(tile.title, tile.line, Modifier.width(Tokens.musicTileMin), onClick = tile.open) { Mosaic(tile.coverIds, it) }
            }
        }
    }
}
