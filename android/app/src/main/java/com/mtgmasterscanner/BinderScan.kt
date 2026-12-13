package com.mtgmasterscanner

import android.graphics.Bitmap

/**
 * Splits a binder-page photo into one bitmap per pocket.
 *
 * The Binder tab shows a grid overlay on the camera preview; the user
 * aligns the physical page to the grid, and this splits the captured
 * photo by the same fractions. Each cell is inset by [insetFraction] of
 * the cell size on every side so pocket borders and plastic glare at
 * the edges stay out of the OCR crop. Cells come back in row-major
 * order (slot 1 is top-left), matching how binder pages are read.
 */
object BinderScan {

    fun splitGrid(
        bitmap: Bitmap,
        rows: Int,
        cols: Int,
        insetFraction: Float = 0.07f,
    ): List<Bitmap> {
        val cellW = bitmap.width / cols
        val cellH = bitmap.height / rows
        val insetX = (cellW * insetFraction).toInt()
        val insetY = (cellH * insetFraction).toInt()
        val out = ArrayList<Bitmap>(rows * cols)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val x = c * cellW + insetX
                val y = r * cellH + insetY
                val w = (cellW - insetX * 2).coerceAtLeast(1)
                val h = (cellH - insetY * 2).coerceAtLeast(1)
                out.add(Bitmap.createBitmap(bitmap, x, y, w, h))
            }
        }
        return out
    }
}
