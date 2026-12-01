package app.squirrel.android.music

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession

/**
 * Who may connect to the music service, and who may then read covers: the app itself, the
 * system's trusted controllers (notification, lock screen, Bluetooth), and the car and
 * assistant apps. Anything else is refused: an installed app must not read the music library.
 * The packages accepted are remembered while they are connected, for [ArtworkProvider].
 */
@OptIn(UnstableApi::class)
object ControllerAccess {
    /** Android Auto, its car apps, the Assistant, Wear OS (package names verified by the system). */
    val KNOWN = setOf(
        "com.google.android.projection.gearhead",
        "com.google.android.carassistant",
        "com.google.android.googlequicksearchbox",
        "com.google.android.wearable.app",
        "com.google.android.apps.wearables.maestro.companion",
    )

    private val connected = mutableMapOf<String, Int>()

    /** Pure: whether a controller may connect. */
    fun mayConnect(packageName: String, ownPackage: String, trusted: Boolean, verified: Boolean): Boolean = when {
        packageName == ownPackage -> true
        trusted -> true
        packageName in KNOWN -> verified
        else -> false
    }

    fun mayConnect(controller: MediaSession.ControllerInfo, ownPackage: String): Boolean =
        mayConnect(controller.packageName, ownPackage, controller.isTrusted, controller.isPackageNameVerified)

    @Synchronized
    fun connected(packageName: String) {
        connected[packageName] = (connected[packageName] ?: 0) + 1
    }

    @Synchronized
    fun disconnected(packageName: String) {
        val left = (connected[packageName] ?: 0) - 1
        if (left <= 0) connected.remove(packageName) else connected[packageName] = left
    }

    @Synchronized
    fun connectedPackages(): Set<String> = connected.keys.toSet()

    @Synchronized
    fun forgetAll() = connected.clear()

    /**
     * Pure: whether a caller ([callingUid], whose packages [packagesOf] gives) may read a cover:
     * this app, or an app with a media controller connected right now.
     */
    fun mayReadArtwork(callingUid: Int, myUid: Int, packagesOf: (Int) -> Array<String>?, allowed: Set<String>): Boolean =
        callingUid == myUid || packagesOf(callingUid).orEmpty().any { it in allowed }
}
