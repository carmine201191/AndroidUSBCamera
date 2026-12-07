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
package com.jiangdg.ausbc.widget

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.jiangdg.ausbc.render.env.DigitalZoomState
import com.jiangdg.ausbc.utils.DigitalZoomController

/**
 * Touch gestures for the digital zoom of the camera preview.
 *
 *  - pinch: zoom around the point between the fingers (moving the fingers also pans)
 *  - one finger drag: pan, only when zoomed in
 *  - double tap: zoom in to [doubleTapScale] around the tap, or back to 1x if already zoomed
 *
 * Usage (set it on the camera preview view, so view size and picture size match):
 * ```
 * val zoomListener = DigitalZoomTouchListener(context) { state ->
 *     getCurrentCamera()?.setDigitalZoom(state)
 * }
 * cameraView.setOnTouchListener(zoomListener)
 * ```
 *
 * @param context context
 * @param maxScale maximum zoom factor
 * @param doubleTapScale zoom factor used by double tap
 * @param onZoomChanged called on the main thread every time the zoom state changes
 */
class DigitalZoomTouchListener(
    context: Context,
    maxScale: Float = DigitalZoomController.DEFAULT_MAX_SCALE,
    private val doubleTapScale: Float = DEFAULT_DOUBLE_TAP_SCALE,
    private val onZoomChanged: (DigitalZoomState) -> Unit
) : View.OnTouchListener {
    private val mController = DigitalZoomController(maxScale)

    /**
     * Single tap on the picture (not part of a double tap): x, y in view pixels, then
     * the view width and height. Used for tap to focus.
     */
    var onTap: ((x: Float, y: Float, viewWidth: Int, viewHeight: Int) -> Unit)? = null
    private var mView: View? = null
    private var mLastFocusX = 0f
    private var mLastFocusY = 0f

    private val mScaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                mLastFocusX = detector.focusX
                mLastFocusY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val view = mView ?: return false
                val w = view.width
                val h = view.height
                // two fingers moving together = pan
                mController.panBy(detector.focusX - mLastFocusX, detector.focusY - mLastFocusY, w, h)
                mLastFocusX = detector.focusX
                mLastFocusY = detector.focusY
                dispatch(mController.zoomBy(detector.scaleFactor, detector.focusX, detector.focusY, w, h))
                return true
            }
        }
    ).apply {
        // double tap is used to toggle the zoom, avoid the "tap and drag to scale" gesture
        isQuickScaleEnabled = false
    }

    private val mGestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent?): Boolean = true

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent?,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (mScaleDetector.isInProgress) {
                    return false
                }
                val view = mView ?: return false
                // distance = previous - current, the picture must follow the finger
                dispatch(mController.panBy(-distanceX, -distanceY, view.width, view.height))
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent?): Boolean {
                val view = mView ?: return false
                e ?: return false
                onTap?.invoke(e.x, e.y, view.width, view.height)
                return true
            }

            override fun onDoubleTap(e: MotionEvent?): Boolean {
                val view = mView ?: return false
                e ?: return false
                if (mController.state.isZoomed) {
                    dispatch(mController.reset())
                } else {
                    dispatch(mController.zoomTo(doubleTapScale, e.x, e.y, view.width, view.height))
                }
                return true
            }
        }
    )

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        mView = v
        mScaleDetector.onTouchEvent(event)
        mGestureDetector.onTouchEvent(event)
        return true
    }

    /**
     * Current zoom state
     */
    fun getState(): DigitalZoomState = mController.state

    /**
     * Set the zoom from outside the gestures (slider, buttons...), around the view center
     *
     * @param scale zoom factor, 1.0 means no zoom
     */
    fun setScale(scale: Float) {
        dispatch(mController.zoomToCenter(scale))
    }

    /**
     * Back to 1x
     */
    fun reset() {
        dispatch(mController.reset())
    }

    /**
     * Align the gestures with a zoom state coming from elsewhere,
     * e.g. the state kept by the camera after the preview restarted.
     * Doesn't call the listener.
     */
    fun restore(state: DigitalZoomState) {
        mController.restore(state)
    }

    private fun dispatch(state: DigitalZoomState) {
        onZoomChanged(state)
    }

    companion object {
        const val DEFAULT_DOUBLE_TAP_SCALE = 2f
    }
}
