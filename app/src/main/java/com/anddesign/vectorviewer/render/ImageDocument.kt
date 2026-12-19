package com.anddesign.vectorviewer.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.SizeF
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fotos e imágenes (JPG, PNG, WebP, HEIC, GIF, BMP, AVIF).
 * ImageDecoder aplica la rotación EXIF. Las fotos muy grandes se reducen a [maxSide] px
 * para no agotar la memoria; el tamaño informado sigue siendo el original (1 px = 0,75 pt).
 */
class ImageDocument private constructor(
    private val image: Bitmap,
    private val widthPx: Int,
    private val heightPx: Int,
    override val engineNote: String?,
) : VectorDocument {

    override val pageCount = 1
    override val hasRealScale = false
    override val isPreviewOnly = false

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    override fun pageSize(page: Int) = SizeF(widthPx * 0.75f, heightPx * 0.75f)

    override fun render(page: Int, bitmap: Bitmap, matrix: Matrix) {
        val canvas = Canvas(bitmap)
        canvas.concat(matrix)
        canvas.drawBitmap(image, null, RectF(0f, 0f, widthPx * 0.75f, heightPx * 0.75f), paint)
    }

    companion object {
        fun open(file: File, maxSide: Int = 4096): ImageDocument {
            var origW = 0
            var origH = 0
            val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                origW = info.size.width
                origH = info.size.height
                val longest = max(origW, origH)
                if (longest > maxSide) {
                    val f = maxSide.toFloat() / longest
                    decoder.setTargetSize(max(1, (origW * f).roundToInt()), max(1, (origH * f).roundToInt()))
                }
            }
            // Si la foto venía girada (EXIF), el bitmap ya está derecho: tomamos sus proporciones.
            val factor = max(origW, origH).toFloat() / max(1, max(bmp.width, bmp.height))
            val w = max(1, (bmp.width * factor).roundToInt())
            val h = max(1, (bmp.height * factor).roundToInt())
            return ImageDocument(bmp, w, h, "Imagen ${w} × ${h} px")
        }
    }
}
