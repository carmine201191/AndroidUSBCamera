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

import com.jiangdg.ausbc.render.env.DigitalZoomState

/**
 * Pure math for digital zoom (no Android / OpenGL dependency).
 *
 * It keeps a [DigitalZoomState] and updates it in response to
 * "zoom around a point" and "pan" requests expressed in view pixels,
 * always keeping the zoomed picture covering the whole view.
 *
 * Screen mapping used by the renderer: `screen = scale * picture + translate`
 * in normalized device coordinates (x to the right, y up).
 *
 * @property maxScale maximum zoom factor accepted by this controller
 */
class DigitalZoomController(maxScale: Float = DEFAULT_MAX_SCALE) {
    var maxScale: Float = maxScale.coerceIn(DigitalZoomState.MIN_SCALE, DigitalZoomState.MAX_SCALE)
        set(value) {
            field = value.coerceIn(DigitalZoomState.MIN_SCALE, DigitalZoomState.MAX_SCALE)
            state = state.clamped(field)
        }

    var state: DigitalZoomState = DigitalZoomState()
        private set

    /**
     * Multiply the current zoom by [factor], keeping the picture point under
     * ([focusX], [focusY]) (view pixels) fixed on screen.
     */
    fun zoomBy(factor: Float, focusX: Float, focusY: Float, viewWidth: Int, viewHeight: Int): DigitalZoomState {
        return zoomTo(state.scale * factor, focusX, focusY, viewWidth, viewHeight)
    }

    /**
     * Set an absolute zoom factor, keeping the picture point under
     * ([focusX], [focusY]) (view pixels) fixed on screen.
     */
    fun zoomTo(scale: Float, focusX: Float, focusY: Float, viewWidth: Int, viewHeight: Int): DigitalZoomState {
        if (viewWidth <= 0 || viewHeight <= 0) {
            return state
        }
        val fx = 2f * focusX / viewWidth - 1f
        val fy = 1f - 2f * focusY / viewHeight
        return zoomAroundNdc(scale, fx, fy)
    }

    /**
     * Set an absolute zoom factor around the center of the view
     * (useful for sliders and +/- buttons).
     */
    fun zoomToCenter(scale: Float): DigitalZoomState = zoomAroundNdc(scale, 0f, 0f)

    /**
     * Move the picture by ([dxPixels], [dyPixels]) view pixels (the picture follows the finger).
     */
    fun panBy(dxPixels: Float, dyPixels: Float, viewWidth: Int, viewHeight: Int): DigitalZoomState {
        if (viewWidth <= 0 || viewHeight <= 0 || !state.isZoomed) {
            return state
        }
        state = DigitalZoomState(
            state.scale,
            state.translateX + 2f * dxPixels / viewWidth,
            state.translateY - 2f * dyPixels / viewHeight
        ).clamped(maxScale)
        return state
    }

    /** Back to 1x, centered. */
    fun reset(): DigitalZoomState {
        state = DigitalZoomState()
        return state
    }

    /** Restore a state coming from elsewhere (e.g. the camera after a restart). */
    fun restore(newState: DigitalZoomState): DigitalZoomState {
        state = newState.clamped(maxScale)
        return state
    }

    private fun zoomAroundNdc(newScale: Float, fx: Float, fy: Float): DigitalZoomState {
        val old = state
        val s = newScale.coerceIn(DigitalZoomState.MIN_SCALE, maxScale)
        // The picture point under the focus is v = (f - t) / s_old.
        // We want it to stay under the focus: f = s_new * v + t_new.
        val ratio = s / old.scale
        state = DigitalZoomState(
            scale = s,
            translateX = fx - ratio * (fx - old.translateX),
            translateY = fy - ratio * (fy - old.translateY)
        ).clamped(maxScale)
        return state
    }

    companion object {
        const val DEFAULT_MAX_SCALE = 8f
    }
}
