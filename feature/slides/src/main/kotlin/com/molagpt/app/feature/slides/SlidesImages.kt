package com.molagpt.app.feature.slides

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.sqrt

/**
 * 插入文稿的图片统一成 PNG 或 JPEG（服务端与 PowerPoint 都能读），按 EXIF 方向转正，
 * 不超过 10 MB 与 1600 万像素，与 Desktop 的限制一致。
 */
internal object SlidesImages {
    class Normalized(val bytes: ByteArray, val mime: String, val width: Int, val height: Int, val hash: String)

    private const val MAX_SOURCE = 32L shl 20
    private const val MAX_BYTES = 10 shl 20
    private const val MAX_PIXELS = 16_000_000L

    fun normalize(context: Context, uri: Uri): Normalized {
        val source = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_SOURCE) throw IOException("图片超过 32 MB")
            }
            out.toByteArray()
        } ?: throw IOException("图片无法读取")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        val mime = bounds.outMimeType
        val upright = mime != "image/jpeg" || orientation(source) == ExifInterface.ORIENTATION_NORMAL
        if ((mime == "image/png" || mime == "image/jpeg") && upright && source.size <= MAX_BYTES &&
            bounds.outWidth.toLong() * bounds.outHeight <= MAX_PIXELS && bounds.outWidth > 0
        ) {
            return Normalized(source, mime, bounds.outWidth, bounds.outHeight, SlidesDraft.sha256(source))
        }

        var bitmap = decode(source) ?: throw IOException("图片无法读取")
        var scale = 1.0
        while (true) {
            val encoded = ByteArrayOutputStream()
            val png = bitmap.hasAlpha()
            bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, encoded)
            val bytes = encoded.toByteArray()
            if (bytes.size <= MAX_BYTES) {
                return Normalized(bytes, if (png) "image/png" else "image/jpeg", bitmap.width, bitmap.height, SlidesDraft.sha256(bytes))
            }
            scale *= 0.8
            bitmap = Bitmap.createScaledBitmap(bitmap, (bitmap.width * 0.8).toInt().coerceAtLeast(1), (bitmap.height * 0.8).toInt().coerceAtLeast(1), true)
            if (scale < 0.1) throw IOException("图片不能超过 10 MB")
        }
    }

    /** 解码并转正，像素数超过上限时按比例缩小。 */
    private fun decode(source: ByteArray): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(source))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val pixels = info.size.width.toLong() * info.size.height
                if (pixels > MAX_PIXELS) {
                    val k = sqrt(MAX_PIXELS.toDouble() / pixels)
                    decoder.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        var sample = 1
        while (bounds.outWidth.toLong() * bounds.outHeight / (sample * sample) > MAX_PIXELS) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(source, 0, source.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val degrees = when (orientation(source)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }

    /** JPEG 的 EXIF 方向；读不到（含 Android 6 无法从内存读取）时按需要转正处理。 */
    private fun orientation(source: ByteArray): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return ExifInterface.ORIENTATION_UNDEFINED
        return runCatching {
            ExifInterface(ByteArrayInputStream(source)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }
}
