package io.github.davidggjg.patchwork.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.io.IOException

/**
 * Makes an icon of any picture. Launchers cut icons to a shape of their own and only show the middle two
 * thirds, so the picture goes there and what is around it is filled up.
 */
object IconMaker {
    private const val SIZE = 432
    private const val VISIBLE = 288

    fun read(context: Context, source: Uri): Bitmap {
        fun <T> open(read: (java.io.InputStream) -> T): T =
            (context.contentResolver.openInputStream(source) ?: throw IOException("Cannot open the image")).use(read)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open { BitmapFactory.decodeStream(it, null, bounds) }
        // A photo of a phone has far more pixels than an icon can show
        val sample = generateSequence(1) { it * 2 }.first { minOf(bounds.outWidth, bounds.outHeight) / (it * 2) < SIZE }
        return open { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IOException("This is not an image")
    }

    fun iconFrom(picture: Bitmap): Bitmap {
        val icon = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(icon)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val corners = listOf(0 to 0, picture.width - 1 to 0, 0 to picture.height - 1, picture.width - 1 to picture.height - 1)
            .map { (x, y) -> picture.getPixel(x, y) }
        if (corners.any { Color.alpha(it) < 250 }) {
            // A logo without a background is shown whole, with room to every shape
            canvas.drawColor(Color.WHITE)
            val scale = VISIBLE * 0.74f / maxOf(picture.width, picture.height)
            val width = (picture.width * scale).toInt()
            val height = (picture.height * scale).toInt()
            val left = (SIZE - width) / 2
            val top = (SIZE - height) / 2
            canvas.drawBitmap(picture, null, Rect(left, top, left + width, top + height), smooth)
        } else {
            canvas.drawColor(corners.first())
            val side = minOf(picture.width, picture.height)
            val left = (picture.width - side) / 2
            val top = (picture.height - side) / 2
            val edge = (SIZE - VISIBLE) / 2
            canvas.drawBitmap(picture, Rect(left, top, left + side, top + side), Rect(edge, edge, SIZE - edge, SIZE - edge), smooth)
        }
        return icon
    }
}
