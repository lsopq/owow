package com.example.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import java.io.File

object WidgetBitmapHelper {

    private val memoryCache = object : LruCache<String, Bitmap>(8) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun isAllowedAlbumArtFile(context: Context, path: String?): File? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val allowedDir = File(context.filesDir, "album_art").canonicalFile
            val file = File(path).canonicalFile
            if (file.path.startsWith(allowedDir.path + File.separator) && file.isFile) file else null
        }.getOrNull()
    }

    fun resolveAllowedBackgroundUri(context: Context, uriString: String?): Uri? {
        if (uriString.isNullOrBlank()) return null
        return runCatching {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                "file" -> {
                    val filePath = uri.path ?: return@runCatching null
                    val allowedDir = File(context.filesDir, "widget_bg").canonicalFile
                    val target = File(filePath).canonicalFile
                    if (target.path.startsWith(allowedDir.path + File.separator) && target.isFile) uri else null
                }
                "content" -> uri
                else -> null
            }
        }.getOrNull()
    }

    fun loadAlbumArt(context: Context, path: String?, cornerPx: Float = 16f): Bitmap? {
        if (path.isNullOrBlank()) return null
        val key = "art:$path"
        memoryCache.get(key)?.let { if (!it.isRecycled) return it }

        val file = isAllowedAlbumArtFile(context, path) ?: return null

        return runCatching {
            val raw = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val rounded = roundCorners(raw, cornerPx)
            memoryCache.put(key, rounded)
            rounded
        }.getOrNull()
    }

    fun loadBackgroundBitmap(
        context: Context,
        uriString: String?,
        maxWidth: Int = 480,
        maxHeight: Int = 360
    ): Bitmap? {
        if (uriString.isNullOrBlank()) return null
        val key = "bg:$uriString"
        memoryCache.get(key)?.let { if (!it.isRecycled) return it }

        return runCatching {
            val uri = resolveAllowedBackgroundUri(context, uriString) ?: return null

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }

            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

            var inSampleSize = 1
            while (boundsOpts.outWidth / inSampleSize > maxWidth ||
                boundsOpts.outHeight / inSampleSize > maxHeight
            ) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            memoryCache.put(key, decoded)
            decoded
        }.getOrNull()
    }

    fun clearBackgroundCache(uriString: String?) {
        if (!uriString.isNullOrBlank()) {
            memoryCache.remove("bg:$uriString")
        }
    }

    private fun roundCorners(src: Bitmap, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }
}
