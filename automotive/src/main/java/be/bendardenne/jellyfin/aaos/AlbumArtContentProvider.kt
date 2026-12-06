package be.bendardenne.jellyfin.aaos

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.sink
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit


/**
 * ContentProvider for album arts.
 */
class AlbumArtContentProvider : ContentProvider() {

    // Lazy: providers are created before Application.onCreate, where Telemetry starts.
    // Connect/read timeouts must stay below the per-call timeout in download(). After a network
    // change (e.g. the car's carrier IP changes) the pooled HTTP/2 connection can go silently
    // dead. OkHttp only detects that when a *read* timeout fires (it then pings the connection
    // and stops reusing it if the ping goes unanswered). A call timeout that fires first just
    // cancels the call and leaves the dead connection in the pool, so every later download
    // would hang on it.
    private val client by lazy {
        Telemetry.instrument(OkHttpClient.Builder())
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    companion object {
        private val uriMap = ConcurrentHashMap<Uri, Uri>()
        private val inProgress = HashMap<Uri, CountDownLatch>()

        fun mapUri(uri: Uri): Uri {
            val path = uri.encodedPath?.substring(1)?.replace('/', ':') ?: return Uri.EMPTY
            val contentUri = Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(BuildConfig.APPLICATION_ID)
                .path(path)
                .build()
            uriMap[contentUri] = uri
            return contentUri
        }
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val context = this.context ?: return null
        // The provider is exported: only serve files directly inside the art cache, never a
        // path that escapes it (e.g. "..%2Fshared_prefs%2F...").
        val file = File(context.cacheDir, uri.lastPathSegment ?: throw FileNotFoundException())
        if (file.canonicalFile.parentFile != context.cacheDir.canonicalFile) {
            throw FileNotFoundException(uri.path)
        }

        // Already cached: serve it, even if this process hasn't built the item yet (the host may
        // ask for the now-playing art right after the app restarted).
        if (file.exists()) {
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val remoteUri = uriMap[uri] ?: throw FileNotFoundException(uri.path)

        // Several threads may request the same image (typical when listing an album).
        // The first one downloads it; the others wait for it, without holding the lock.
        val (latch, downloader) = synchronized(inProgress) {
            val existing = inProgress[remoteUri]
            if (existing != null) existing to false
            else CountDownLatch(1).also { inProgress[remoteUri] = it } to true
        }

        if (downloader) {
            try {
                download(remoteUri, file, context.cacheDir)
            } finally {
                // Always release waiters, or a failed download blocks this image until restart.
                synchronized(inProgress) { inProgress.remove(remoteUri) }
                latch.countDown()
            }
        } else {
            Log.d(LOG_MARKER, "Waiting for image download in separate thread... $remoteUri")
            latch.await(15, TimeUnit.SECONDS)
        }

        if (!file.exists()) throw FileNotFoundException(uri.path)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** Downloads [remoteUri] into [file], retrying once if the connection fails. */
    private fun download(remoteUri: Uri, file: File, dir: File) {
        val request = Request.Builder().url(remoteUri.toString()).build()
        for (attempt in 1..2) {
            val tmpFile = File.createTempFile("sharkmarmalade-albumart", ".png", dir)
            try {
                Log.d(LOG_MARKER, "Downloading $remoteUri ...")
                // Bounded, so both attempts fit within the 15 s that waiting requests allow.
                client.newCall(request).apply { timeout().timeout(6, TimeUnit.SECONDS) }.execute().use {
                    if (it.code != 200) {
                        Log.w(LOG_MARKER, "Failed to download $remoteUri: ${it.code}")
                        return
                    }
                    tmpFile.sink().buffer().use { sink -> sink.writeAll(it.body.source()) }
                }
                tmpFile.renameTo(file)
                Log.d(LOG_MARKER, "Downloaded $remoteUri")
                return
            } catch (e: IOException) {
                Log.w(LOG_MARKER, "Download of $remoteUri failed (attempt $attempt): ${e.message}")
                if (attempt == 1) {
                    // Wait out OkHttp's 1 s ping deadline so a dead connection is flagged
                    // unhealthy. Then drop idle pooled connections so the retry opens a fresh one.
                    Thread.sleep(1000)
                    client.connectionPool.evictAll()
                }
            } finally {
                tmpFile.delete()
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?
    ) = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0

    override fun getType(uri: Uri): String? = null
}