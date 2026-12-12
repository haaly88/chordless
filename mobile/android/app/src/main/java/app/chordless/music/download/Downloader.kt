package app.chordless.music.download

import android.content.Context
import app.chordless.music.data.Streams
import app.chordless.music.data.Track
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Offline downloads.
 *
 * Resolves the audio stream through the same NewPipe pipeline the player uses,
 * then writes it to the app-private `downloads` folder. Progress is exposed as
 * a [StateFlow] so the UI can surface it.
 */
object Downloader {

    enum class Status { PENDING, DOWNLOADING, COMPLETED, FAILED }

    data class State(
        val trackId: String,
        val status: Status,
        val progress: Float = 0f,
        val file: File? = null,
        val error: String? = null,
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states = _states.asStateFlow()

    fun stateOf(trackId: String): State? = _states.value[trackId]

    /** Download [track]; returns the resulting state. */
    suspend fun download(context: Context, track: Track): State = withContext(Dispatchers.IO) {
        publish(track.id, State(track.id, Status.PENDING))
        val dir = File(context.filesDir, "downloads").apply { mkdirs() }

        // Try every resolved candidate: the best audio URL is often the one
        // YouTube refuses (403 without a proof-of-origin token).
        val candidates = try {
            Streams.resolveCandidates(track.id, max = 6)
        } catch (e: Exception) {
            val failed = State(track.id, Status.FAILED, error = e.message ?: "Download failed")
            publish(track.id, failed)
            return@withContext failed
        }

        var lastError: String? = null
        for (resolved in candidates) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val target = File(dir, fileName(track, resolved.mime))
            // Download to a temp file first: a failed attempt must never
            // truncate a previously downloaded, working copy.
            val temp = File(dir, target.name + ".part-" + java.util.UUID.randomUUID().toString().take(8))
            try {
                val request = Request.Builder().url(resolved.url)
                    .header("User-Agent", "Chordless Android")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    val body = response.body ?: throw IllegalStateException("Empty response")
                    val total = body.contentLength()
                    val output = FileOutputStream(temp)
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    try {
                        while (true) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            written += read
                            val fraction = if (total > 0) (written.toFloat() / total).coerceIn(0f, 1f) else 0f
                            publish(track.id, State(track.id, Status.DOWNLOADING, fraction, temp))
                        }
                    } finally {
                        runCatching { output.close() }
                        runCatching { input.close() }
                    }
                    if (written <= 0L) throw IllegalStateException("Empty download")
                    if (total > 0 && written != total) {
                        throw IllegalStateException("Truncated download ($written of $total bytes)")
                    }
                }

                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                writeMeta(target, track)
                val done = State(track.id, Status.COMPLETED, 1f, target)
                publish(track.id, done)
                return@withContext done
            } catch (e: Exception) {
                lastError = e.message
                runCatching { if (temp.exists()) temp.delete() }
                // try the next stream candidate
            }
        }

        val failed = State(track.id, Status.FAILED, error = lastError ?: "Download failed")
        publish(track.id, failed)
        failed
    }

    private fun publish(trackId: String, state: State) {
        _states.value = _states.value.toMutableMap().apply { put(trackId, state) }
    }

    /** Sidecar with the track metadata so the offline library can rebuild it. */
    private fun writeMeta(file: File, track: Track) {
        runCatching {
            val json = org.json.JSONObject()
                .put("id", track.id)
                .put("title", track.title)
                .put("artist", track.artist)
                .put("album", track.album ?: "")
                .put("kind", track.kind)
                .put("duration", track.duration)
                .put("thumbnail", track.thumbnail)
                .put("browseId", track.browseId ?: "")
            File(file.parentFile, file.name + ".meta").writeText(json.toString())
        }
    }

    /** Metadata for a downloaded file, when available (JSON, with legacy fallback). */
    fun metaFor(file: File): Track? = runCatching {
        val sidecar = File(file.parentFile, file.name + ".meta")
        if (!sidecar.exists()) return null
        val text = sidecar.readText()
        try {
            val o = org.json.JSONObject(text)
            Track(
                id = o.optString("id"),
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album").ifBlank { null },
                kind = o.optString("kind", "track"),
                duration = o.optLong("duration"),
                thumbnail = o.optString("thumbnail"),
                browseId = o.optString("browseId").ifBlank { null },
            ).takeIf { it.id.isNotBlank() }
        } catch (e: Exception) {
            // Legacy newline format: id / title / artist / duration
            val parts = text.split("\n")
            if (parts.size < 4) null
            else Track(
                id = parts[0],
                title = parts[1],
                artist = parts[2],
                duration = parts[3].toLongOrNull() ?: 0L,
                thumbnail = "",
            )
        }
    }.getOrNull()

    /**
     * The downloaded file for a track, if it exists.
     *
     * Playback prefers this file so a saved track keeps playing without a
     * network connection.
     */
    fun localFileFor(context: Context, trackId: String): File? {
        if (trackId.isBlank()) return null
        val dir = File(context.filesDir, "downloads")
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".meta") && !it.name.contains(".part-") } ?: return null
        for (file in files) {
            val meta = metaFor(file) ?: continue
            if (meta.id == trackId) return file
        }
        return null
    }

    /** All downloaded tracks (metadata only). */
    fun downloadedTracks(context: Context): List<Pair<Track, File>> {
        val dir = File(context.filesDir, "downloads")
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".meta") && !it.name.contains(".part-") } ?: return emptyList()
        return files.mapNotNull { file -> metaFor(file)?.let { it to file } }
    }

    /** Removes a downloaded file together with its metadata sidecar. */
    fun delete(file: File) {
        runCatching { File(file.parentFile, file.name + ".meta").delete() }
        runCatching { file.delete() }
    }

    private fun fileName(track: Track, mime: String): String {
        val base = "${track.artist} - ${track.title}".replace(Regex("[^\\p{L}\\p{N}\\-_ ]"), "").trim()
            .replace(Regex("\\s+"), "_")
            .ifBlank { track.id }
        return base.take(80) + "." + extensionFor(mime)
    }

    private fun extensionFor(mime: String): String = when {
        mime.contains("mp4") -> "m4a"
        mime.contains("webm") -> "webm"
        mime.contains("mpeg") -> "mp3"
        mime.contains("ogg") -> "ogg"
        else -> "m4a"
    }
}
