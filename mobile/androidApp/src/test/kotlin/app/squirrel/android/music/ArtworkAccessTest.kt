package app.squirrel.android.music

import android.app.Application
import android.net.Uri
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.squirrel.shared.music.DownloadState
import androidx.compose.ui.graphics.toArgb
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.After
import org.robolectric.annotation.GraphicsMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Covers are read only by this app and the media controllers connected to the session. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real image decoding: text is no cover
class ArtworkAccessTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val uri = Uri.parse("content://${MusicItems.ARTWORK_AUTHORITY}/t1")
    private val carUid = 10_123
    private val otherUid = 10_456

    @After
    fun tearDown() {
        ShadowBinder.reset()
        ControllerAccess.forgetAll()
    }

    private fun provider(): ArtworkProvider = Robolectric.setupContentProvider(ArtworkProvider::class.java, MusicItems.ARTWORK_AUTHORITY).apply {
        fetch = { "cover-$it".toByteArray() }
    }

    @Test
    fun onlyKnownOrTrustedControllersConnect() {
        assertTrue(ControllerAccess.mayConnect("app.squirrel.android", "app.squirrel.android", trusted = false, verified = false))
        assertTrue(ControllerAccess.mayConnect("com.android.systemui", "app.squirrel.android", trusted = true, verified = true))
        assertTrue(ControllerAccess.mayConnect("com.google.android.projection.gearhead", "app.squirrel.android", trusted = false, verified = true))
        assertFalse(ControllerAccess.mayConnect("com.google.android.projection.gearhead", "app.squirrel.android", trusted = false, verified = false))
        assertFalse(ControllerAccess.mayConnect("com.example.snoop", "app.squirrel.android", trusted = false, verified = true))
    }

    @Test
    fun aConnectedControllerReadsCoversAndOthersAreRefused() {
        shadowOf(context.packageManager).setPackagesForUid(carUid, "com.google.android.projection.gearhead")
        shadowOf(context.packageManager).setPackagesForUid(otherUid, "com.example.snoop")
        val provider = provider()

        ShadowBinder.setCallingUid(carUid)
        assertFailsWith<SecurityException> { provider.openFile(uri, "r") } // not connected yet

        ControllerAccess.connected("com.google.android.projection.gearhead")
        val bytes = provider.openFile(uri, "r").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        assertEquals("cover-t1", String(bytes))

        ShadowBinder.setCallingUid(otherUid)
        assertFailsWith<SecurityException> { provider.openFile(uri, "r") }

        ShadowBinder.setCallingUid(carUid)
        ControllerAccess.disconnected("com.google.android.projection.gearhead")
        assertFailsWith<SecurityException> { provider.openFile(uri, "r") }
    }

    @Test
    fun theAppItselfReadsCoversButNeverWritesThem() {
        ShadowBinder.setCallingUid(Process.myUid())
        val provider = provider()
        provider.openFile(uri, "r").close()
        assertFailsWith<SecurityException> { provider.openFile(uri, "w") }
        assertFailsWith<java.io.FileNotFoundException> { provider.openFile(Uri.parse("content://${MusicItems.ARTWORK_AUTHORITY}/../secret"), "r") }
    }

    @Test
    fun thePlayAndShuffleIconsAreDrawnHereNotFetched() {
        ShadowBinder.setCallingUid(Process.myUid())
        val provider = provider().apply { fetch = { error("an icon is never fetched") } }
        for (name in listOf("play", "shuffle")) {
            val icon = Uri.parse("content://${MusicItems.ARTWORK_AUTHORITY}/icon/$name")
            val bytes = provider.openFile(icon, "r").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
            assertTrue(bytes.isNotEmpty(), name)
            assertEquals("image/png", provider.getType(icon))
        }
        assertFailsWith<java.io.FileNotFoundException> {
            provider.openFile(Uri.parse("content://${MusicItems.ARTWORK_AUTHORITY}/icon/folder"), "r")
        }
    }

    @Test
    fun playIsAnAccentButtonAndShuffleAQuietOne() {
        val play = requireNotNull(CarIcons.of("play"))
        assertEquals(app.squirrel.theme.Tokens.Dark.accent.toArgb(), play.circle)
        assertEquals(app.squirrel.theme.Tokens.Dark.onAccent.toArgb(), play.ink)
        assertTrue(play.solid)
        val shuffle = requireNotNull(CarIcons.of("shuffle"))
        assertEquals(app.squirrel.theme.Tokens.Dark.tintStrong.toArgb(), shuffle.circle)
        assertEquals(app.squirrel.theme.Tokens.Dark.ink.toArgb(), shuffle.ink)
        assertFalse(shuffle.solid)
    }

    @Test
    fun aWideCoverIsCroppedToARoundedSquare() {
        // A YouTube-style cover: a red square artwork on wide blue bands.
        val wide = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
            Canvas(this).drawRect(35f, 0f, 125f, 90f, Paint().apply { color = Color.RED })
        }
        val png = java.io.ByteArrayOutputStream().also { wide.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        ShadowBinder.setCallingUid(Process.myUid())
        val provider = provider().apply { fetch = { png } }

        val bytes = provider.openFile(MusicItems.artworkUri("wide1"), "r")
            .use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        val cover = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        assertEquals(90, cover.width)
        assertEquals(90, cover.height)
        assertEquals(Color.RED, cover.getPixel(45, 45))
        assertEquals(Color.RED, cover.getPixel(2, 45), "the blue bands are cropped away")
        assertEquals(0, Color.alpha(cover.getPixel(0, 0)), "the corners are rounded")
    }

    @Test
    fun downloadStatesAreNamedForTheScreens() {
        assertEquals(DownloadState.Done, MusicDownloader.stateOf(androidx.media3.exoplayer.offline.Download.STATE_COMPLETED, 0))
        assertEquals(DownloadState.WaitingWifi, MusicDownloader.stateOf(androidx.media3.exoplayer.offline.Download.STATE_STOPPED, MusicDownloader.STOP_WAITING_WIFI))
        assertEquals(DownloadState.Failed, MusicDownloader.stateOf(androidx.media3.exoplayer.offline.Download.STATE_FAILED, 0))
    }
}
