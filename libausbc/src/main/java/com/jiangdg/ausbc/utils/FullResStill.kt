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
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.jiangdg.ausbc.render.env.DigitalZoomState
import java.io.File
import java.io.FileOutputStream

/**
 * Full resolution stills built from the raw MJPEG frame sent by the camera.
 *
 * The OpenGL path only knows the (screen sized) framebuffer, so photos taken
 * there are small. Here the original camera frame is used instead:
 *  - not zoomed: the camera JPEG is written as it is (no decoding, no quality loss),
 *  - zoomed: only the visible area is decoded (BitmapRegionDecoder) at full resolution
 *    and saved as JPEG, so the result matches what the preview shows.
 */
object FullResStill {
    private const val TAG = "FullResStill"
    private const val CROP_JPEG_QUALITY = 95

    // Standard JPEG Huffman tables (Annex K). Many UVC cameras leave the DHT out of
    // their MJPEG frames, which makes strict decoders refuse the file.
    private val STD_DHT: ByteArray by lazy {
        val hex = "ffc401a20000010501010101010100000000000000000102030405060708090a0b100002010303020403050504040000" +
        "017d01020300041105122131410613516107227114328191a1082342b1c11552d1f02433627282090a161718191a2526" +
        "2728292a3435363738393a434445464748494a535455565758595a636465666768696a737475767778797a8384858687" +
        "88898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9da" +
        "e1e2e3e4e5e6e7e8e9eaf1f2f3f4f5f6f7f8f9fa0100030101010101010101010000000000000102030405060708090a" +
        "0b1100020102040403040705040400010277000102031104052131061241510761711322328108144291a1b1c1092333" +
        "52f0156272d10a162434e125f11718191a262728292a35363738393a434445464748494a535455565758595a63646566" +
        "6768696a737475767778797a82838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9ba" +
        "c2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae2e3e4e5e6e7e8e9eaf2f3f4f5f6f7f8f9fa"
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /**
     * Returns a self-contained JPEG (Huffman tables added if missing), or null if the
     * data is not a JPEG.
     */
    fun prepareJpeg(raw: ByteArray?): ByteArray? {
        if (raw == null || raw.size < 4) return null
        if (raw[0] != 0xFF.toByte() || raw[1] != 0xD8.toByte()) return null
        // walk the marker segments up to SOS looking for DHT
        var pos = 2
        var hasDht = false
        while (pos + 4 <= raw.size) {
            if (raw[pos] != 0xFF.toByte()) break
            val marker = raw[pos + 1].toInt() and 0xFF
            if (marker == 0xFF) { pos++; continue }
            if (marker == 0xC4) { hasDht = true; break }
            if (marker == 0xDA || marker == 0xD9) break
            if (marker in 0xD0..0xD8 || marker == 0x01) { pos += 2; continue }
            val len = ((raw[pos + 2].toInt() and 0xFF) shl 8) or (raw[pos + 3].toInt() and 0xFF)
            if (len < 2) break
            pos += 2 + len
        }
        if (hasDht) return raw
        val out = ByteArray(raw.size + STD_DHT.size)
        out[0] = raw[0]
        out[1] = raw[1]
        System.arraycopy(STD_DHT, 0, out, 2, STD_DHT.size)
        System.arraycopy(raw, 2, out, 2 + STD_DHT.size, raw.size - 2)
        return out
    }

    /**
     * Area of the source frame visible with this zoom, as fractions (0..1) of the width
     * and the height: left, top, right, bottom.
     */
    fun visibleArea(zoom: DigitalZoomState): FloatArray {
        val s = zoom.scale
        val left = ((-1f - zoom.translateX) / s + 1f) / 2f
        val right = ((1f - zoom.translateX) / s + 1f) / 2f
        val top = (1f - (1f - zoom.translateY) / s) / 2f
        val bottom = (1f - (-1f - zoom.translateY) / s) / 2f
        return floatArrayOf(left, top, right, bottom)
    }

    /**
     * Saves the still, cropping to the zoomed area if needed.
     *
     * @return the width and height of the saved picture, or null if saving failed
     */
    fun save(jpeg: ByteArray, zoom: DigitalZoomState, path: String): IntArray? {
        return try {
            File(path).parentFile?.mkdirs()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) {
                Logger.e(TAG, "cannot read the size of the camera frame")
                return null
            }
            if (!zoom.isZoomed) {
                FileOutputStream(path).use { it.write(jpeg) }
                return intArrayOf(w, h)
            }
            val a = visibleArea(zoom.clamped())
            val rect = Rect(
                (a[0] * w).toInt().coerceIn(0, w - 1),
                (a[1] * h).toInt().coerceIn(0, h - 1),
                Math.round(a[2] * w).coerceIn(1, w),
                Math.round(a[3] * h).coerceIn(1, h)
            )
            if (rect.width() < 2 || rect.height() < 2) return null
            val decoder = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
            val bitmap: Bitmap?
            try {
                bitmap = decoder.decodeRegion(rect, BitmapFactory.Options())
            } finally {
                decoder.recycle()
            }
            if (bitmap == null) return null
            FileOutputStream(path).use { bitmap.compress(Bitmap.CompressFormat.JPEG, CROP_JPEG_QUALITY, it) }
            val size = intArrayOf(bitmap.width, bitmap.height)
            bitmap.recycle()
            size
        } catch (e: Throwable) {
            Logger.e(TAG, "save full resolution still failed, err = ${e.localizedMessage}", e)
            File(path).delete()
            null
        }
    }
}
