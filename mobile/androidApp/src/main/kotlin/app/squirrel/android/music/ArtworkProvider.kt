package app.squirrel.android.music

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import app.squirrel.android.SquirrelApp
import app.squirrel.shared.api.SquirrelApi
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException

/**
 * Covers for the car and the system's media surfaces (`content://<app>.artwork/<trackId>`): they
 * cannot send the device's token, so the cover is fetched with the authenticated client and
 * served from the app's private cache. Only this app and the media controllers connected to the
 * music service right now may read it (see [ControllerAccess]); anyone else gets a
 * SecurityException.
 */
class ArtworkProvider : ContentProvider() {
    /** Fetches a missing cover; replaced in tests. */
    internal var fetch: (String) -> ByteArray? = ::fetchCover

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Covers are read-only")
        val context = context ?: throw FileNotFoundException()
        val allowed = ControllerAccess.mayReadArtwork(
            Binder.getCallingUid(),
            Process.myUid(),
            { uid -> context.packageManager.getPackagesForUid(uid) },
            ControllerAccess.connectedPackages(),
        )
        if (!allowed) throw SecurityException("Only media controllers connected to Squirrel read its covers")
        val id = uri.lastPathSegment?.takeIf { uri.pathSegments.size == 1 && ID.matches(it) } ?: throw FileNotFoundException(uri.toString())
        val file = File(dir(context), id)
        if (!file.exists()) {
            val bytes = fetch(id) ?: throw FileNotFoundException("No cover for $id")
            val tmp = File(file.parentFile, "$id.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) tmp.delete()
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun fetchCover(id: String): ByteArray? {
        val app = context?.applicationContext as? SquirrelApp ?: return null
        val api: SquirrelApi = app.graph.api ?: return null
        return runBlocking {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                try {
                    val response = api.httpClient.get(api.coverUrl(id, preview = true))
                    if (response.status.isSuccess()) response.bodyAsBytes() else null
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    override fun getType(uri: Uri): String = "image/webp"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        private val ID = Regex("[A-Za-z0-9-]{1,64}")
        private const val FETCH_TIMEOUT_MS = 15_000L

        /** The covers served so far (private cache; deleted at sign-out). */
        fun dir(context: Context): File = File(context.cacheDir, "music-artwork").apply { mkdirs() }
    }
}
