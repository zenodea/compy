package dev.compy.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File

/**
 * Makes a smaller copy of a large photo to send in its place. A phone photo is several megabytes,
 * and the agents it usually goes to read it as well at a fraction of that. The photo on the phone
 * is never changed.
 */
object PhotoShrink {
    /** The longest side a shrunk photo has, in pixels. */
    const val LONGEST_SIDE = 2000
    private const val QUALITY = 88

    /** The size to shrink a [width] by [height] picture to, or null when it's already small enough. */
    fun targetSize(width: Int, height: Int, longest: Int = LONGEST_SIDE): Pair<Int, Int>? {
        if (width <= 0 || height <= 0) return null
        val side = maxOf(width, height)
        if (side <= longest) return null
        val scale = longest.toDouble() / side
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }

    /**
     * Kinds of photo worth shrinking. Not PNGs, which are mostly screenshots whose small text a JPEG
     * would blur, nor GIFs, which would lose their movement.
     */
    fun shrinks(mime: String?): Boolean = mime != null && mime.lowercase() in SHRINKABLE

    private val SHRINKABLE = setOf("image/jpeg", "image/jpg", "image/webp", "image/heic", "image/heif", "image/avif")

    /** The name a shrunk copy goes by: the same, ending in .jpg. */
    fun shrunkName(name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        return "$base.jpg"
    }

    /**
     * Writes a smaller JPEG of the picture at [uri] into [dir], or returns null to send the
     * original: when it's small already, has see-through parts a JPEG would turn black, can't be
     * read, or wouldn't come out smaller. Decoding straight to the smaller size keeps memory low,
     * and the decoder turns the picture the way its camera said it was held.
     */
    fun shrink(context: Context, uri: Uri, originalSize: Long, dir: File): File? {
        var bitmap: Bitmap? = null
        var out: File? = null
        return try {
            val source = if (uri.scheme == "file") ImageDecoder.createSource(File(uri.path ?: return null)) else ImageDecoder.createSource(context.contentResolver, uri)
            var small = false
            bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val target = targetSize(info.size.width, info.size.height)
                if (target == null) {
                    small = true
                    // Only the size was needed. A tiny decode is the quickest way out.
                    decoder.setTargetSize(1, 1)
                } else {
                    decoder.setTargetSize(target.first, target.second)
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            if (small || bitmap.hasAlpha()) return null
            dir.mkdirs()
            out = File.createTempFile("shrunk", ".jpg", dir)
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
            if (originalSize in 1..out.length()) {
                out.delete()
                null
            } else {
                out
            }
        } catch (e: Exception) {
            out?.delete()
            null
        } catch (e: OutOfMemoryError) {
            out?.delete()
            null
        } finally {
            bitmap?.recycle()
        }
    }
}
