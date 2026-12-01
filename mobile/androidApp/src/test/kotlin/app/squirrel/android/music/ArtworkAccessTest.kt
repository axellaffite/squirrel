package app.squirrel.android.music

import android.app.Application
import android.net.Uri
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.squirrel.shared.music.DownloadState
import org.junit.After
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
    fun downloadStatesAreNamedForTheScreens() {
        assertEquals(DownloadState.Done, MusicDownloader.stateOf(androidx.media3.exoplayer.offline.Download.STATE_COMPLETED, 0))
        assertEquals(DownloadState.WaitingWifi, MusicDownloader.stateOf(androidx.media3.exoplayer.offline.Download.STATE_STOPPED, MusicDownloader.STOP_WAITING_WIFI))
        assertEquals(DownloadState.Failed, MusicDownloader.stateOf(androidx.media3.exoplayer.offline.Download.STATE_FAILED, 0))
    }
}
