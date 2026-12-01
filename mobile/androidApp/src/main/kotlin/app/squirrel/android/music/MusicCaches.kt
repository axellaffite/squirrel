package app.squirrel.android.music

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.squirrel.shared.api.SquirrelApi
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Streamed music kept for replay: at most this much, least recently used out first. */
const val STREAM_CACHE_BYTES = 512L * 1024 * 1024

/**
 * The player's two caches, one per process (a SimpleCache locks its folder): the stream cache
 * (`cacheDir`, 512 MB LRU) and the downloads (`filesDir`, never evicted). Both are keyed by the
 * track's content version, so a changed file is fetched again and an unchanged one never is.
 */
@OptIn(UnstableApi::class)
class MusicCaches(context: Context) {
    val database = StandaloneDatabaseProvider(context)
    val stream: Cache = SimpleCache(File(context.cacheDir, "music-stream"), LeastRecentlyUsedCacheEvictor(STREAM_CACHE_BYTES), database)
    val downloads: Cache = SimpleCache(File(context.filesDir, "music-downloads"), NoOpCacheEvictor(), database)

    /** Signed out: every cached and downloaded byte goes (the instances stay usable). */
    fun clear() {
        listOf(stream, downloads).forEach { cache -> cache.keys.toList().forEach(cache::removeResource) }
    }
}

/**
 * The device's bearer token on requests to its own server only ([SquirrelApi.isOwnUrl]); a 401
 * gets a new token through the session's single-flight refresh, and the request is sent again.
 */
class BearerInterceptor(private val api: () -> SquirrelApi?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val api = api() ?: return chain.proceed(request)
        if (!api.isOwnUrl(request.url.toString())) return chain.proceed(request)
        val token = runBlocking { api.accessToken() }
        val response = chain.proceed(request.bearer(token))
        if (response.code != UNAUTHORIZED) return response
        response.close()
        val fresh = try {
            runBlocking { api.refreshAccessToken(token) }
        } catch (e: Exception) {
            throw IOException("The token could not be refreshed", e)
        } ?: throw IOException("Signed out")
        return chain.proceed(request.bearer(fresh))
    }

    private fun Request.bearer(token: String?): Request =
        if (token == null) this else newBuilder().header("Authorization", "Bearer $token").build()

    private companion object {
        const val UNAUTHORIZED = 401
    }
}

/** HTTP for the player and the downloader: OkHttp with the token, no redirects (the token stays home). */
@OptIn(UnstableApi::class)
object MusicHttp {
    private const val TIMEOUT_S = 30L

    fun client(api: () -> SquirrelApi?): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(BearerInterceptor(api))
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    fun upstream(client: OkHttpClient): DataSource.Factory = OkHttpDataSource.Factory(client)

    /**
     * Playback reads the downloaded copy first (read-only), then the stream cache, then the
     * network (written to the stream cache).
     */
    fun playback(caches: MusicCaches, client: OkHttpClient): DataSource.Factory {
        val streamed = CacheDataSource.Factory()
            .setCache(caches.stream)
            .setUpstreamDataSourceFactory(upstream(client))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return CacheDataSource.Factory()
            .setCache(caches.downloads)
            .setUpstreamDataSourceFactory(streamed)
            .setCacheWriteDataSinkFactory(null)
    }
}
