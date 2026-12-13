package kz.uralsk.citymap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kz.uralsk.citymap.security.SecurityVault

/**
 * Лёгкий кэширующий загрузчик фотографий заведений с серверов 2ГИС:
 * - Не хранит фото в APK (0 байт лишнего веса и не требует собственного сервера);
 * - Кэширует декодированные изображения в RAM (LruCache) и на диске (cacheDir/wayly_photos)
 *   для мгновенного повторного открытия и работы в офлайне.
 */
internal object RemotePhotoCache {
    private const val MAX_DISK_FILES = 140
    private val memoryCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    suspend fun load(context: Context, url: String, maxWidthPx: Int = 720): ImageBitmap? {
        if (!SecurityVault.isSafeExternalUrl(url)) return null
        val cacheKey = "${maxWidthPx}_$url"
        memoryCache.get(cacheKey)?.let { return it.asImageBitmap() }

        return withContext(Dispatchers.IO) {
            memoryCache.get(cacheKey)?.let { return@withContext it.asImageBitmap() }
            val dir = File(context.cacheDir, "wayly_photos").apply { mkdirs() }
            val diskFile = File(dir, hashKey(cacheKey) + ".jpg")

            val bitmap = if (diskFile.exists() && diskFile.length() > 0L) {
                decodeSampled(diskFile.readBytes(), maxWidthPx)
            } else {
                val bytes = downloadBytes(url) ?: return@withContext null
                try {
                    diskFile.writeBytes(bytes)
                    trimDiskCache(dir)
                } catch (_: Exception) {
                    // Игнорируем ошибку записи на диск
                }
                decodeSampled(bytes, maxWidthPx)
            }

            if (bitmap != null) {
                memoryCache.put(cacheKey, bitmap)
                bitmap.asImageBitmap()
            } else {
                null
            }
        }
    }

    private fun downloadBytes(url: String): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Wayly/1.0")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size in 256..(6 * 1024 * 1024)) bytes else null
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun decodeSampled(bytes: ByteArray, maxWidthPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxWidthPx * 2) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun trimDiskCache(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_DISK_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_DISK_FILES)
            .forEach { it.delete() }
    }

    private fun hashKey(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}

@Composable
internal fun RemotePlacePhoto(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxWidthPx: Int = 720,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    var image by remember(url, maxWidthPx) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(url, maxWidthPx) { mutableStateOf(true) }

    LaunchedEffect(url, maxWidthPx) {
        loading = true
        image = RemotePhotoCache.load(context, url, maxWidthPx)
        loading = false
    }

    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = image
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}
