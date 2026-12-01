package app.squirrel.android.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import java.io.ByteArrayOutputStream

/**
 * Covers as the car and the system's media surfaces show them: a centred square (many files carry
 * a wide picture with the artwork in the middle, between coloured bands) with rounded corners.
 */
object CarArt {
    /** The corner radius, as a share of the side (about MASTER's card radius on a car cover). */
    private const val RADIUS = 0.06f

    /** [bytes] (any image) as a rounded square PNG; null when they are no image. */
    fun roundedSquare(bytes: ByteArray): ByteArray? {
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val side = minOf(source.width, source.height)
        val left = (source.width - side) / 2f
        val top = (source.height - side) / 2f
        val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(-left, -top) })
        }
        val radius = side * RADIUS
        Canvas(square).drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
        source.recycle()
        return ByteArrayOutputStream().use { out ->
            square.compress(Bitmap.CompressFormat.PNG, 100, out)
            square.recycle()
            out.toByteArray()
        }
    }
}
