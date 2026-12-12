package com.csc.mitv.wallpaper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/**
 * The neutral dark picture behind things that have no picture of their own: an input with nothing
 * to show yet, a film whose first frame cannot be read, the "Follow App" card. Built-in wallpapers
 * were removed with everything but the mi TV 4 family, so this is the only picture made in code.
 */
object Placeholder {
    private const val TOP = 0xFF1C2026.toInt()
    private const val BOTTOM = 0xFF0B0D10.toInt()

    fun render(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), TOP, BOTTOM, Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        return bitmap
    }
}
