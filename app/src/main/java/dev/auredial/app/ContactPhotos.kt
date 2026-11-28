package dev.auredial.app

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.ContactsContract
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class ContactPhoto(val thumbnail: Uri?, val fullSize: Uri?) {
    internal companion object {
        fun fromProvider(thumbnail: String?, fullSize: String?): ContactPhoto? {
            val preview = thumbnail.asContactsUri()
            val full = fullSize.asContactsUri()
            return if (preview == null && full == null) null else ContactPhoto(preview, full)
        }

        private fun String?.asContactsUri() = this?.toUri()?.takeIf {
            it.scheme == ContentResolver.SCHEME_CONTENT && it.authority == ContactsContract.AUTHORITY
        }
    }
}

/** Contact photos are loaded only for visible avatars and are cached in memory. */
internal object ContactPhotos {
    private data class Request(val uri: Uri, val side: Int, val revision: Int)

    private val cache = object : LruCache<Request, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: Request, value: Bitmap) = value.allocationByteCount
    }
    private val decoder = Dispatchers.IO.limitedParallelism(2)
    private var revision by mutableIntStateOf(0)

    fun invalidate() {
        revision++
        cache.evictAll()
    }

    @Composable
    fun rememberBitmap(photo: ContactPhoto, size: Dp, preferFullSize: Boolean): ImageBitmap? {
        val context = LocalContext.current
        if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) return null
        val side = with(LocalDensity.current) { size.roundToPx() }.coerceIn(1, 384)
        val version = revision
        return key(photo, side, version, preferFullSize) {
            val requests = remember {
                val uris = if (preferFullSize) listOfNotNull(photo.fullSize, photo.thumbnail)
                    else listOfNotNull(photo.thumbnail, photo.fullSize)
                uris.distinct().map { Request(it, side, version) }
            }
            val bitmap by produceState<Bitmap?>(remember { requests.firstNotNullOfOrNull(cache::get) }) {
                value = withContext(decoder) {
                    requests.firstNotNullOfOrNull { load(context, it) }
                }
            }
            remember(bitmap) { bitmap?.asImageBitmap() }
        }
    }

    private fun load(context: Context, request: Request): Bitmap? {
        if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) return null
        cache.get(request)?.let { return it }
        val bitmap = runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, request.uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = info.size
                val longest = maxOf(size.width, size.height)
                if (longest > request.side) {
                    val ratio = request.side.toFloat() / longest
                    decoder.setTargetSize(
                        (size.width * ratio).roundToInt().coerceAtLeast(1),
                        (size.height * ratio).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }.getOrNull() ?: return null
        cache.put(request, bitmap)
        return bitmap
    }
}
