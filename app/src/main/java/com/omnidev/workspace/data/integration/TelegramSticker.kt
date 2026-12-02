package com.omnidev.workspace.data.integration

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import java.io.ByteArrayOutputStream

internal object TelegramSticker {
    @Suppress("DEPRECATION")
    fun render(): ByteArray? {
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 122, 106) }
            canvas.drawCircle(256f, 256f, 224f, paint)
            paint.color = Color.WHITE
            paint.textSize = 150f
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            canvas.drawText("Omni", 256f, 256f - (paint.ascent() + paint.descent()) / 2, paint)
            return ByteArrayOutputStream().use { out ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP
                if (bitmap.compress(format, 90, out)) out.toByteArray() else null
            }
        } finally {
            bitmap.recycle()
        }
    }
}
