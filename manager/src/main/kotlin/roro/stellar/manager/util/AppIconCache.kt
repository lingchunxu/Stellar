package roro.stellar.manager.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap

/**
 * In-memory LRU cache for app icons rendered off the main thread at a fixed
 * size (40dp in the apps list). Loading an icon used to decode the full-size
 * launcher bitmap on the main thread for every card, which caused visible
 * stutter while scrolling and searching the apps list.
 */
object AppIconCache {

    private val maxBytes: Int =
        (Runtime.getRuntime().maxMemory() / 16).toInt().coerceIn(2 * 1024 * 1024, 12 * 1024 * 1024)

    private val cache = object : LruCache<String, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    fun key(packageName: String, userId: Int, sizePx: Int): String =
        "$packageName#$userId#$sizePx"

    fun peek(key: String): ImageBitmap? = cache.get(key)

    /**
     * Must be called off the main thread. Returns a cached icon when present,
     * otherwise loads, scales and caches it.
     */
    fun load(
        context: Context,
        appInfo: ApplicationInfo,
        key: String,
        sizePx: Int
    ): ImageBitmap? {
        cache.get(key)?.let { return it }

        val bitmap = try {
            val drawable = appInfo.loadIcon(context.packageManager)
            render(drawable, sizePx)
        } catch (_: Throwable) {
            null
        } ?: return null

        val image = bitmap.asImageBitmap()
        cache.put(key, image)
        return image
    }

    private fun render(drawable: Drawable, sizePx: Int): Bitmap {
        val size = sizePx.coerceIn(16, 256)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}
