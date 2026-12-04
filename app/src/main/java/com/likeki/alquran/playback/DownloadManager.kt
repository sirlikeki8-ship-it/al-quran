package com.likeki.alquran.playback

import android.content.Context
import com.likeki.alquran.AlQuranApp
import com.likeki.alquran.data.Track
import com.likeki.alquran.util.FileResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

class DownloadManager(private val context: Context) {
    @Volatile private var cancelRequested = false
    fun cancel() { cancelRequested = true }
    fun resetCancel() { cancelRequested = false }
    private val app = context.applicationContext as AlQuranApp

    suspend fun download(track: Track, baseUrl: String, onProgress: (Float) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            val target = FileResolver.localFile(app.audioDir, track.number, track.filename)
            if (target.exists() && target.length() > 0) {
                onProgress(1f)
                return@withContext Result.success(target)
            }
            val partial = File(target.parentFile, target.name + ".part")
            var lastError: Exception? = null
            repeat(5) { attempt ->
                try {
                    val result = attemptDownload(track, baseUrl, partial, target, onProgress)
                    if (result.isSuccess) return@withContext result
                    lastError = result.exceptionOrNull() as? Exception
                } catch (e: Exception) {
                    lastError = e
                }
                if (cancelRequested) return@withContext Result.failure(Exception("Cancelled"))
                Thread.sleep(2000L * (attempt + 1))
            }
            Result.failure(lastError ?: Exception("Download failed"))
        }

    private fun attemptDownload(track: Track, baseUrl: String, partial: File, target: File, onProgress: (Float) -> Unit): Result<File> {
        val existing = if (partial.exists()) partial.length() else 0L
        val url = URL(FileResolver.remoteUrl(baseUrl, track.filename))
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 30000
            conn.readTimeout = 120000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "AlQuranApp/1.2.0 (Android)")
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "identity")
            if (existing > 0) {
                conn.setRequestProperty("Range", "bytes=$existing-")
            }
            conn.connect()

            val code = conn.responseCode
            if (code !in 200..299 && code != 416) {
                return Result.failure(Exception("HTTP $code for ${track.filename}"))
            }
            val isResume = code == 206
            if (code == 416) {
                partial.delete()
                return Result.failure(Exception("Range not satisfiable, restarting"))
            }

            val total = if (isResume) existing + conn.contentLengthLong else conn.contentLengthLong
            val startPos = if (isResume) existing else 0L
            if (!isResume && existing > 0) {
                partial.delete()
            }
            val raf = RandomAccessFile(partial, "rw")
            try {
                raf.seek(startPos)
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    var done = startPos
                    while (input.read(buf).also { read = it } > 0) {
                        if (cancelRequested) {
                            return Result.failure(Exception("Cancelled"))
                        }
                        raf.write(buf, 0, read)
                        done += read
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            } finally {
                raf.close()
            }
            if (partial.length() == 0L) {
                partial.delete()
                return Result.failure(Exception("Empty file"))
            }
            if (partial.renameTo(target)) {
                onProgress(1f)
                return Result.success(target)
            } else {
                return Result.failure(Exception("Could not finalize file"))
            }
        } finally {
            conn.disconnect()
        }
    }
}
