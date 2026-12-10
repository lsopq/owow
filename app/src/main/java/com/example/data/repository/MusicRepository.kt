package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.example.data.local.MusicStateDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.model.MusicTrackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class MusicRepository(
    private val context: Context,
    private val musicStateDao: MusicStateDao
) {
    private val artDir: File by lazy {
        File(context.filesDir, "album_art").apply { mkdirs() }
    }

    fun observeMusicState(): Flow<MusicTrackState> =
        musicStateDao.observe().map { it?.toDomain() ?: MusicTrackState() }

    suspend fun getMusicState(): MusicTrackState =
        musicStateDao.get()?.toDomain() ?: MusicTrackState()

    suspend fun updateTrack(
        isPlaying: Boolean,
        hasActiveSession: Boolean,
        title: String,
        artist: String,
        packageName: String?,
        artBitmap: Bitmap?
    ): Boolean = withContext(Dispatchers.IO) {
        val previous = getMusicState()

        var newHash: String? = previous.artHash
        var newPath: String? = previous.artCachePath

        if (!hasActiveSession) {
            newHash = null
            newPath = null
            cleanOldCacheFiles(keepFileName = null)
        } else if (artBitmap != null) {
            val scaled = downscaleIfNeeded(artBitmap, 192)
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
                out.toByteArray()
            }
            val hash = sha256Hex(bytes)
            val targetFile = File(artDir, "$hash.png")
            if (hash != previous.artHash || !targetFile.exists()) {
                FileOutputStream(targetFile).use { fos ->
                    fos.write(bytes)
                }
                cleanOldCacheFiles(keepFileName = targetFile.name)
            }
            newHash = hash
            newPath = targetFile.absolutePath
        } else if (title != previous.title || artist != previous.artist) {
            // Track changed and has no artwork; don't retain stale artwork from previous song
            newHash = null
            newPath = null
        }

        val unchanged = previous.isPlaying == isPlaying &&
            previous.hasActiveSession == hasActiveSession &&
            previous.title == title &&
            previous.artist == artist &&
            previous.packageName == packageName &&
            previous.artHash == newHash

        if (unchanged) {
            return@withContext false
        }

        val next = MusicTrackState(
            isPlaying = isPlaying,
            hasActiveSession = hasActiveSession,
            title = title,
            artist = artist,
            packageName = packageName,
            artHash = newHash,
            artCachePath = newPath,
            updatedAtMillis = System.currentTimeMillis()
        )
        musicStateDao.upsert(next.toEntity())
        true
    }

    private fun downscaleIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun cleanOldCacheFiles(keepFileName: String?) {
        artDir.listFiles()?.forEach { file ->
            if (file.name != keepFileName && file.isFile) {
                file.delete()
            }
        }
    }
}
