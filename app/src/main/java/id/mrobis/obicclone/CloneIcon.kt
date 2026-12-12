package id.mrobis.obicclone

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Kotak crop persegi di tengah gambar sumber. */
internal data class IconCrop(val left: Int, val top: Int, val size: Int)

internal fun centerSquareCrop(width: Int, height: Int): IconCrop {
    require(width > 0 && height > 0) { "Ukuran gambar ikon tidak valid" }
    val size = minOf(width, height)
    return IconCrop(left = (width - size) / 2, top = (height - size) / 2, size = size)
}

internal fun normalizedBadgeText(text: String): String =
    text.trim().take(2).uppercase()

internal enum class IconResourceKind { RASTER, XML, OTHER }

/**
 * Klasifikasi path resource ikon dari ekstensinya. Path tanpa ekstensi
 * (resource yang diobfuskasi) dikembalikan sebagai OTHER agar pemanggil
 * mengendus isi berkasnya, bukan diam-diam melewatinya.
 */
internal fun classifyIconResourcePath(path: String): IconResourceKind {
    val lower = path.lowercase()
    return when {
        lower.endsWith(".png") || lower.endsWith(".webp") ||
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".gif") -> IconResourceKind.RASTER
        lower.endsWith(".xml") -> IconResourceKind.XML
        else -> IconResourceKind.OTHER
    }
}

/** Magic byte PNG/JPEG/WebP/GIF untuk path resource tanpa ekstensi. */
internal fun looksLikeRasterImage(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    val png = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
    val gif = bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte()
    val webp = bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
    return png || jpeg || gif || webp
}

/**
 * Geometri ikon final yang aman untuk mask launcher (squircle/circle).
 * Konten utama hanya menempati zona aman tengah, cincin dan badge seluruhnya
 * di dalam area yang tidak terpotong sudut mask.
 */
internal data class IconGeometry(
    val contentInset: Float,
    val contentSize: Float,
    val ringInset: Float,
    val ringWidth: Float,
    val badgeCenter: Float,
    val badgeRadius: Float,
    val maskCornerRadius: Float,
)

internal fun iconGeometry(sizePx: Int): IconGeometry {
    val size = sizePx.coerceAtLeast(1).toFloat()
    return IconGeometry(
        contentInset = size * 0.15f,
        contentSize = size * 0.70f,
        ringInset = size * 0.11f,
        ringWidth = size * 0.045f,
        badgeCenter = size * 0.76f,
        badgeRadius = size * 0.12f,
        maskCornerRadius = size * 0.225f,
    )
}

/**
 * Satu-satunya jalur menggambar ikon clone: normalisasi persegi, penanda
 * warna, dan badge. Pratinjau UI dan APK hasil clone memakai fungsi yang
 * sama supaya yang dilihat pengguna adalah yang dipasang.
 */
internal object CloneIconRenderer {

    const val ICON_PX = 512

    /**
     * Decode gambar custom, terapkan orientasi EXIF, crop persegi di tengah,
     * lalu skala ke [ICON_PX]. Mengembalikan null bila gambar tidak bisa
     * dibaca sebagai bitmap (SVG, berkas rusak, dan sejenisnya).
     */
    fun decodeAndNormalize(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= ICON_PX &&
            bounds.outHeight / (sample * 2) >= ICON_PX
        ) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        val oriented = applyExifOrientation(bytes, decoded)
        return normalizeSquare(oriented, ICON_PX)
    }

    fun normalizeSquare(source: Bitmap, sizePx: Int = ICON_PX): Bitmap {
        val crop = centerSquareCrop(source.width, source.height)
        val cropped = Bitmap.createBitmap(source, crop.left, crop.top, crop.size, crop.size)
        val scaled = if (cropped.width == sizePx && cropped.height == sizePx) {
            cropped.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            Bitmap.createScaledBitmap(cropped, sizePx, sizePx, true)
        }
        if (cropped !== source && cropped !== scaled) cropped.recycle()
        return scaled
    }

    /**
     * Ikon final aman launcher: [base] digambar hanya di zona aman tengah
     * (70% kanvas) di atas warna latar hasil sampling tepi gambar, lalu
     * cincin/badge digambar di dalam area aman. Sebelumnya ikon full-bleed
     * dimasukkan ke resource legacy/adaptive sehingga launcher memperbesar
     * dan memotong tepinya: gambar terlihat ter-zoom, blur, ring/badge di
     * pojok hanya jadi bercak terpotong mask squircle.
     */
    fun renderFinal(base: Bitmap, marker: CloneMarkerColor, badgeText: String): Bitmap {
        val size = ICON_PX
        val square = normalizeSquare(base, size)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(sampleEdgeColor(square))
        val g = iconGeometry(size)
        val inset = g.contentInset.toInt()
        val content = g.contentSize.toInt()
        val clip = Path().apply {
            addRoundRect(
                RectF(inset.toFloat(), inset.toFloat(), (inset + content).toFloat(), (inset + content).toFloat()),
                size * 0.16f, size * 0.16f, Path.Direction.CW,
            )
        }
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(
            square,
            Rect(0, 0, square.width, square.height),
            Rect(inset, inset, inset + content, inset + content),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        canvas.restore()
        if (square !== base) square.recycle()
        drawMarker(canvas, size, size, marker, badgeText)
        return out
    }

    /** Pratinjau menyerupai launcher: ikon final dipotong mask squircle. */
    fun renderPreview(base: Bitmap, marker: CloneMarkerColor, badgeText: String): Bitmap {
        val finalIcon = renderFinal(base, marker, badgeText)
        val size = finalIcon.width
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val g = iconGeometry(size)
        val mask = Path().apply {
            addRoundRect(
                RectF(0f, 0f, size.toFloat(), size.toFloat()),
                g.maskCornerRadius, g.maskCornerRadius, Path.Direction.CW,
            )
        }
        canvas.clipPath(mask)
        canvas.drawBitmap(finalIcon, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        finalIcon.recycle()
        return out
    }

    /** Warna rata-rata tepi gambar untuk latar di luar zona aman. */
    private fun sampleEdgeColor(bitmap: Bitmap): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        val step = maxOf(1, bitmap.width / 32)
        fun add(x: Int, y: Int) {
            val c = bitmap.getPixel(x, y)
            if (android.graphics.Color.alpha(c) < 128) return
            r += android.graphics.Color.red(c)
            g += android.graphics.Color.green(c)
            b += android.graphics.Color.blue(c)
            n++
        }
        var i = 0
        while (i < bitmap.width) {
            add(i, 0); add(i, bitmap.height - 1); add(0, i); add(bitmap.width - 1, i)
            i += step
        }
        if (n == 0L) return 0xFFFFFFFF.toInt()
        return android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    fun drawMarker(
        canvas: Canvas,
        width: Int,
        height: Int,
        marker: CloneMarkerColor,
        badgeText: String,
    ) {
        val size = minOf(width, height).toFloat()
        val badge = normalizedBadgeText(badgeText)
        val argb = marker.argb
        if (argb != null) {
            val g = iconGeometry(size.toInt())
            val ringWidth = g.ringWidth
            val inset = g.ringInset
            canvas.drawRoundRect(
                inset, inset, width - inset, height - inset,
                size * 0.20f, size * 0.20f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = ringWidth
                    color = argb
                },
            )
        }
        if (argb == null && badge.isEmpty()) return
        val g = iconGeometry(size.toInt())
        val radius = if (badge.isEmpty()) g.badgeRadius * 0.8f else g.badgeRadius
        val cx = g.badgeCenter
        val cy = g.badgeCenter
        canvas.drawCircle(
            cx, cy, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() },
        )
        canvas.drawCircle(
            cx, cy, radius * 0.82f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb ?: 0xFF0F766E.toInt() },
        )
        if (badge.isNotEmpty()) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textSize = radius * if (badge.length > 1) 0.95f else 1.15f
            }
            val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(badge, cx, baseline, textPaint)
        }
    }

    fun encodePng(bitmap: Bitmap): ByteArray? {
        val out = ByteArrayOutputStream()
        val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return if (ok && out.size() > 0) out.toByteArray() else null
    }

    private fun applyExifOrientation(bytes: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                .also { if (it !== bitmap) bitmap.recycle() }
        } catch (_: Exception) {
            bitmap
        }
    }
}
