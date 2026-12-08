/*
 * Copyright 2017-2023 Jiangdg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.jiangdg.ausbc.utils

import android.graphics.Bitmap
import com.jiangdg.ausbc.render.env.DigitalZoomState
import java.io.File
import java.io.FileOutputStream

/**
 * Still picture from one raw YUYV frame of the camera: no compression by the camera module,
 * the only JPEG step is ours, at maximum quality.
 */
object YuyvStill {
    private const val TAG = "YuyvStill"
    private const val ROWS_PER_CHUNK = 64

    /**
     * @param yuyv one frame, YUYV (Y0 U Y1 V), width * height * 2 bytes
     * @param zoom the digital zoom: only the visible area is saved
     * @return width and height of the saved picture, or null if saving failed
     */
    fun save(yuyv: ByteArray, width: Int, height: Int, zoom: DigitalZoomState, path: String): IntArray? {
        return try {
            if (yuyv.size < width * height * 2) {
                Logger.e(TAG, "raw frame too small: ${yuyv.size}")
                return null
            }
            var x0 = 0
            var y0 = 0
            var x1 = width
            var y1 = height
            if (zoom.isZoomed) {
                val a = FullResStill.visibleArea(zoom.clamped())
                x0 = (a[0] * width).toInt().coerceIn(0, width - 2)
                y0 = (a[1] * height).toInt().coerceIn(0, height - 2)
                x1 = Math.round(a[2] * width).coerceIn(x0 + 2, width)
                y1 = Math.round(a[3] * height).coerceIn(y0 + 2, height)
            }
            // YUYV shares U and V between two pixels: work on pairs
            x0 = x0 and 1.inv()
            x1 = (x1 + 1) and 1.inv()
            if (x1 > width) x1 = width and 1.inv()
            val outW = x1 - x0
            val outH = y1 - y0
            if (outW < 2 || outH < 2) return null
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val chunk = IntArray(outW * ROWS_PER_CHUNK)
            var row = 0
            while (row < outH) {
                val rows = minOf(ROWS_PER_CHUNK, outH - row)
                for (r in 0 until rows) {
                    var src = ((y0 + row + r) * width + x0) * 2
                    var dst = r * outW
                    var x = 0
                    while (x < outW) {
                        val y0v = yuyv[src].toInt() and 0xFF
                        val u = (yuyv[src + 1].toInt() and 0xFF) - 128
                        val y1v = yuyv[src + 2].toInt() and 0xFF
                        val v = (yuyv[src + 3].toInt() and 0xFF) - 128
                        // same full range BT.601 conversion as the preview (libuvc)
                        val rAdd = (22987 * v) shr 14
                        val gAdd = (-5636 * u - 11698 * v) shr 14
                        val bAdd = (29049 * u) shr 14
                        chunk[dst++] = pack(y0v + rAdd, y0v + gAdd, y0v + bAdd)
                        chunk[dst++] = pack(y1v + rAdd, y1v + gAdd, y1v + bAdd)
                        src += 4
                        x += 2
                    }
                }
                bmp.setPixels(chunk, 0, outW, 0, row, outW, rows)
                row += rows
            }
            File(path).parentFile?.mkdirs()
            FileOutputStream(path).use { bmp.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            bmp.recycle()
            intArrayOf(outW, outH)
        } catch (e: Throwable) {
            Logger.e(TAG, "save raw still failed, err = ${e.localizedMessage}", e)
            File(path).delete()
            null
        }
    }

    /**
     * True if the frame is flat (black, grey, one colour): the camera did not really send a
     * picture. Samples the brightness over the whole frame.
     */
    fun isBlack(yuyv: ByteArray, width: Int, height: Int): Boolean {
        var min = 255
        var max = 0
        var sum = 0L
        var n = 0
        var i = 0
        val total = minOf(width * height * 2, yuyv.size)
        val step = 997 * 2
        while (i < total) {
            val y = yuyv[i].toInt() and 0xFF
            if (y < min) min = y
            if (y > max) max = y
            sum += y
            n++
            i += step
        }
        val flat = n == 0 || max - min < 24 || sum / n < 6
        Logger.i(TAG, "raw frame check: min=$min max=$max mean=${if (n > 0) sum / n else 0} -> flat=$flat")
        return flat
    }

    private fun pack(r: Int, g: Int, b: Int): Int {
        val rr = if (r < 0) 0 else if (r > 255) 255 else r
        val gg = if (g < 0) 0 else if (g > 255) 255 else g
        val bb = if (b < 0) 0 else if (b > 255) 255 else b
        return (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
    }
}
