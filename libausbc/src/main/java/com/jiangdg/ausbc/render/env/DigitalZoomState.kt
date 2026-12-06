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
package com.jiangdg.ausbc.render.env

/**
 * Digital zoom state applied by the OpenGL camera render.
 *
 * The zoom is applied in screen space (after rotation / flip), so it is not
 * affected by [RotateType]. A zoomed frame is what you get in the preview,
 * in the photos saved through the GL path and in the videos recorded
 * through the GL encoder.
 *
 * @property scale zoom factor, 1.0 means no zoom
 * @property translateX horizontal offset in normalized device coordinates (-1..1 range
 *      before clamping). Positive values move the picture to the right.
 * @property translateY vertical offset in normalized device coordinates. Positive values
 *      move the picture up.
 *
 * Offsets are always clamped to `abs(offset) <= scale - 1`, which guarantees
 * the zoomed picture always covers the whole view (no black borders).
 */
data class DigitalZoomState(
    val scale: Float = MIN_SCALE,
    val translateX: Float = 0f,
    val translateY: Float = 0f
) {
    /** True if the picture is zoomed in. */
    val isZoomed: Boolean
        get() = scale > MIN_SCALE + EPSILON

    /** Returns a copy with scale and offsets forced into the valid range. */
    fun clamped(maxScale: Float = MAX_SCALE): DigitalZoomState {
        val s = scale.coerceIn(MIN_SCALE, maxScale.coerceIn(MIN_SCALE, MAX_SCALE))
        val limit = s - 1f
        return DigitalZoomState(
            scale = s,
            translateX = translateX.coerceIn(-limit, limit),
            translateY = translateY.coerceIn(-limit, limit)
        )
    }

    companion object {
        const val MIN_SCALE = 1f

        /** Hard upper bound accepted by the renderer. */
        const val MAX_SCALE = 16f
        private const val EPSILON = 0.001f
    }
}
