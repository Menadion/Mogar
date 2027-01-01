package io.github.menadion.magus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Profile pictures: a small square JPEG that lives in the person's family record next to their
// location, so no file storage is needed. 128 px is plenty for a 38 to 56 dp circle.
object Photos {
    const val SIZE = 128
    private const val QUALITY = 82
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 4f
    private const val MAX_CROP_SOURCE_PX = 1536

    // Crop framing normalized by baseSide = min(srcW, srcH).
    // (0f, 0f) is the middle square; +u moves the image right (picks further left in the source),
    // +v moves the image down (picks higher up in the source, e.g. a face near the top).
    data class CropState(val zoom: Float, val u: Float, val v: Float)
    data class CropRect(val left: Int, val top: Int, val side: Int)

    fun clampCrop(srcW: Int, srcH: Int, zoom: Float, u: Float, v: Float): CropState {
        if (srcW <= 0 || srcH <= 0) return CropState(MIN_ZOOM, 0f, 0f)
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val baseSide = min(srcW, srcH).toFloat()
        val cropSide = baseSide / z
        val maxU = ((srcW - cropSide) / 2f) / baseSide
        val maxV = ((srcH - cropSide) / 2f) / baseSide
        return CropState(z, u.coerceIn(-maxU, maxU), v.coerceIn(-maxV, maxV))
    }

    fun cropRect(srcW: Int, srcH: Int, zoom: Float = MIN_ZOOM, u: Float = 0f, v: Float = 0f): CropRect {
        if (srcW <= 0 || srcH <= 0) return CropRect(0, 0, 1)
        val c = clampCrop(srcW, srcH, zoom, u, v)
        val baseSide = min(srcW, srcH).toFloat()
        val cropSide = baseSide / c.zoom
        val side = cropSide.roundToInt().coerceIn(1, min(srcW, srcH))
        val left = ((srcW - cropSide) / 2f - c.u * baseSide).roundToInt().coerceIn(0, srcW - side)
        val top = ((srcH - cropSide) / 2f - c.v * baseSide).roundToInt().coerceIn(0, srcH - side)
        return CropRect(left, top, side)
    }

    // Loads a picked photo at up to ~1536 px on the longest side, rotated upright, for cropping.
    fun loadForCrop(context: Context, uri: Uri): Bitmap {
        return if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder also turns the photo the right way up.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val longest = max(info.size.width, info.size.height)
                decoder.setTargetSampleSize(max(1, longest / MAX_CROP_SOURCE_PX))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            val longest = max(bounds.outWidth, bounds.outHeight)
            val options = BitmapFactory.Options().apply { inSampleSize = max(1, longest / MAX_CROP_SOURCE_PX) }
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
                ?: error(context.getString(R.string.cant_read_picture))
        }
    }

    // Crops the chosen square out of source, scales to SIZE x SIZE, and encodes as JPEG bytes.
    fun cropToJpeg(source: Bitmap, zoom: Float = MIN_ZOOM, u: Float = 0f, v: Float = 0f): ByteArray {
        val r = cropRect(source.width, source.height, zoom, u, v)
        val square = Bitmap.createBitmap(source, r.left, r.top, r.side, r.side)
        val small = if (square.width == SIZE && square.height == SIZE) square else Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        return out.toByteArray()
    }

    // Reads the picked photo, takes its middle square, shrinks it, and returns JPEG bytes.
    fun shrink(context: Context, uri: Uri): ByteArray = cropToJpeg(loadForCrop(context, uri))

    fun decode(bytes: ByteArray?): Bitmap? =
        if (bytes == null) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    // A short key that changes when the picture changes, for caches.
    fun key(bytes: ByteArray?): String = if (bytes == null) "-" else bytes.size.toString() + ":" + bytes.contentHashCode()
}
