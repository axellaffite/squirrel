package app.squirrel.android.music

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.PathParser
import app.squirrel.theme.SquirrelIcon
import app.squirrel.theme.Tokens
import java.io.ByteArrayOutputStream

/**
 * The car's Play and Shuffle rows show round buttons drawn here as PNGs (the car only shows
 * images it reads through [ArtworkProvider]): Play is the app's play button (an accent circle,
 * a solid on-accent triangle), Shuffle a quiet tinted circle. Android Auto is always dark, so the
 * colours are the dark scheme's.
 */
object CarIcons {
    /** A round button: [circle] behind [icon] drawn in [ink], filled when [solid]. */
    data class CarIcon(val icon: SquirrelIcon, val circle: Int, val ink: Int, val solid: Boolean)

    private val ICONS = mapOf(
        "play" to CarIcon(SquirrelIcon.Play, Tokens.Dark.accent.toArgb(), Tokens.Dark.onAccent.toArgb(), solid = true),
        "shuffle" to CarIcon(SquirrelIcon.Shuffle, Tokens.Dark.tintStrong.toArgb(), Tokens.Dark.ink.toArgb(), solid = false),
    )
    private const val SIZE_PX = 128
    private const val GRID = 24f
    private const val STROKE = 2f

    /** The glyph takes half the button, like the app's icon buttons. */
    private const val GLYPH = 0.5f

    /** The button served as `icon/<name>`, or null. */
    fun of(name: String): CarIcon? = ICONS[name]

    fun png(button: CarIcon): ByteArray {
        val bitmap = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val half = SIZE_PX / 2f
        canvas.drawCircle(half, half, half, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = button.circle })
        val glyph = SIZE_PX * GLYPH
        canvas.translate((SIZE_PX - glyph) / 2, (SIZE_PX - glyph) / 2)
        canvas.scale(glyph / GRID, glyph / GRID)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = if (button.solid) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            strokeWidth = STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = button.ink
        }
        button.icon.paths.forEach { canvas.drawPath(PathParser.createPathFromPathData(it), paint) }
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }
}
