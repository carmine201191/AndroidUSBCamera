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
package com.jiangdg.ausbc.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.ImageReader
import android.hardware.usb.UsbDevice
import android.provider.MediaStore
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import com.jiangdg.ausbc.MultiCameraClient
import com.jiangdg.ausbc.MultiCameraClient.Companion.CAPTURE_TIMES_OUT_SEC
import com.jiangdg.ausbc.MultiCameraClient.Companion.MAX_NV21_DATA
import com.jiangdg.ausbc.callback.ICameraStateCallBack
import com.jiangdg.ausbc.callback.ICaptureCallBack
import com.jiangdg.ausbc.callback.IFocusCallBack
import com.jiangdg.ausbc.callback.IPreviewDataCallBack
import com.jiangdg.ausbc.camera.bean.CameraRequest
import com.jiangdg.ausbc.camera.bean.PreviewSize
import com.jiangdg.ausbc.render.env.DigitalZoomState
import com.jiangdg.ausbc.utils.CameraUtils
import com.jiangdg.ausbc.utils.FullResStill
import com.jiangdg.ausbc.utils.Logger
import com.jiangdg.ausbc.utils.MediaUtils
import com.jiangdg.ausbc.utils.Utils
import com.jiangdg.ausbc.utils.YuyvStill
import com.jiangdg.uvc.IFrameCallback
import com.jiangdg.uvc.UVCCamera
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** UVC Camera
 *
 * @author Created by jiangdg on 2023/1/15
 */
class CameraUVC(ctx: Context, device: UsbDevice) : MultiCameraClient.ICamera(ctx, device) {
    private var mUvcCamera: UVCCamera? = null
    private val mCameraPreviewSize by lazy {
        arrayListOf<PreviewSize>()
    }

    private val frameCallBack = IFrameCallback { frame ->
        frame?.apply {
            frame.position(0)
            val data = ByteArray(capacity())
            get(data)
            mCameraRequest?.apply {
                if (data.size != previewWidth * previewHeight * 3 / 2) {
                    return@IFrameCallback
                }
                // for preview callback
                mPreviewDataCbList.forEach { cb ->
                    cb?.onPreviewData(data, previewWidth, previewHeight, IPreviewDataCallBack.DataFormat.NV21)
                }
                // for image
                if (mNV21DataQueue.size >= MAX_NV21_DATA) {
                    mNV21DataQueue.removeLast()
                }
                mNV21DataQueue.offerFirst(data)
                // for video
                // avoid preview size changed
                putVideoData(data)
            }
        }
    }

    override fun getAllPreviewSizes(aspectRatio: Double?): MutableList<PreviewSize> {
        val previewSizeList = arrayListOf<PreviewSize>()
        val isMjpegFormat = mCameraRequest?.previewFormat == CameraRequest.PreviewFormat.FORMAT_MJPEG
        if (isMjpegFormat && (mUvcCamera?.supportedSizeList?.isNotEmpty() == true)) {
            mUvcCamera?.supportedSizeList
        }  else {
            mUvcCamera?.getSupportedSizeList(UVCCamera.FRAME_FORMAT_YUYV)
        }?.let { sizeList ->
            if (sizeList.size > mCameraPreviewSize.size) {
                mCameraPreviewSize.clear()
                sizeList.forEach { size->
                    val width = size.width
                    val height = size.height
                    mCameraPreviewSize.add(PreviewSize(width, height))
                }
            }
            if (Utils.debugCamera) {
                Logger.i(TAG, "aspect ratio = $aspectRatio, supportedSizeList = $sizeList")
            }
            mCameraPreviewSize
        }?.onEach { size ->
            val width = size.width
            val height = size.height
            val ratio = width.toDouble() / height
            if (aspectRatio == null || aspectRatio == ratio) {
                previewSizeList.add(PreviewSize(width, height))
            }
        }
        return previewSizeList
    }

    override fun <T> openCameraInternal(cameraView: T) {
        if (Utils.isTargetSdkOverP(ctx) && !CameraUtils.hasCameraPermission(ctx)) {
            closeCamera()
            postStateEvent(ICameraStateCallBack.State.ERROR, "Manca il permesso per la camera.")
            Logger.e(TAG,"open camera failed, need Manifest.permission.CAMERA permission when targetSdk>=28")
            return
        }
        if (mCtrlBlock == null) {
            closeCamera()
            postStateEvent(ICameraStateCallBack.State.ERROR, "Blocco di controllo USB non disponibile")
            return
        }
        // 1. create a UVCCamera
        val request = mCameraRequest!!
        try {
            mUvcCamera = UVCCamera().apply {
                open(mCtrlBlock)
            }
        } catch (e: Exception) {
            closeCamera()
            postStateEvent(ICameraStateCallBack.State.ERROR, "Apertura della camera non riuscita: ${e.localizedMessage}")
            Logger.e(TAG, "open camera failed.", e)
        }

        // 2. set preview size and register preview callback
        var previewSize = getSuitableSize(request.previewWidth, request.previewHeight).apply {
            mCameraRequest!!.previewWidth = width
            mCameraRequest!!.previewHeight = height
        }
        val previewFormat = if (mCameraRequest?.previewFormat == CameraRequest.PreviewFormat.FORMAT_YUYV) {
            UVCCamera.FRAME_FORMAT_YUYV
        } else {
            UVCCamera.FRAME_FORMAT_MJPEG
        }
        try {
            Logger.i(TAG, "getSuitableSize: $previewSize")
            if (! isPreviewSizeSupported(previewSize)) {
                closeCamera()
                postStateEvent(ICameraStateCallBack.State.ERROR, "Risoluzione non supportata")
                Logger.e(TAG, "open camera failed, preview size($previewSize) unsupported-> ${mUvcCamera?.supportedSizeList}")
                return
            }
            initEncodeProcessor(previewSize.width, previewSize.height)
            // if give custom minFps or maxFps or unsupported preview size
            // this method will fail
            val cap = lowPowerFpsCap()
            try {
                mUvcCamera?.setPreviewSize(
                    previewSize.width,
                    previewSize.height,
                    MIN_FS,
                    cap,
                    previewFormat,
                    UVCCamera.DEFAULT_BANDWIDTH
                )
            } catch (capError: Exception) {
                if (cap == MAX_FPS) throw capError
                // the mode does not offer the capped rate: use the normal one
                Logger.i(TAG, "fps cap $cap not accepted, using the camera default")
                mUvcCamera?.setPreviewSize(
                    previewSize.width,
                    previewSize.height,
                    MIN_FS,
                    MAX_FPS,
                    previewFormat,
                    UVCCamera.DEFAULT_BANDWIDTH
                )
            }
        } catch (e: Exception) {
            try {
                previewSize = getSuitableSize(request.previewWidth, request.previewHeight).apply {
                    mCameraRequest!!.previewWidth = width
                    mCameraRequest!!.previewHeight = height
                }
                if (! isPreviewSizeSupported(previewSize)) {
                    postStateEvent(ICameraStateCallBack.State.ERROR, "Risoluzione non supportata")
                    closeCamera()
                    Logger.e(TAG, "open camera failed, preview size($previewSize) unsupported-> ${mUvcCamera?.supportedSizeList}")
                    return
                }
                Logger.e(TAG, " setPreviewSize failed(format is $previewFormat), try to use other format...")
                mUvcCamera?.setPreviewSize(
                    previewSize.width,
                    previewSize.height,
                    MIN_FS,
                    MAX_FPS,
                    if (previewFormat == UVCCamera.FRAME_FORMAT_YUYV) {
                        UVCCamera.FRAME_FORMAT_MJPEG
                    } else {
                        UVCCamera.FRAME_FORMAT_YUYV
                    },
                    UVCCamera.DEFAULT_BANDWIDTH
                )
            } catch (e: Exception) {
                closeCamera()
                postStateEvent(ICameraStateCallBack.State.ERROR, "Errore: ${e.localizedMessage}")
                Logger.e(TAG, " setPreviewSize failed, even using yuv format", e)
                return
            }
        }
        // if not opengl render or opengl render with preview callback
        // there should opened
        if (! isNeedGLESRender || mCameraRequest!!.isRawPreviewData || mCameraRequest!!.isCaptureRawImage) {
            mUvcCamera?.setFrameCallback(frameCallBack, UVCCamera.PIXEL_FORMAT_YUV420SP)
        }
        // 3. start preview
        mPreviewView = cameraView
        attachPreviewDisplay(cameraView)
        mUvcCamera?.autoFocus = true
        mUvcCamera?.autoWhiteBlance = true
        mUvcCamera?.startPreview()
        mUvcCamera?.updateCameraParams()
        isPreviewed = true
        // the camera may have opened with another size than requested
        updateInternalRenderSize()
        postStateEvent(ICameraStateCallBack.State.OPENED)
        if (Utils.debugCamera) {
            Logger.i(TAG, " start preview, name = ${device.deviceName}, preview=$previewSize")
        }
    }

    // The 50MP module (2757:1306) heats a lot: its preview is capped at 15 fps.
    // Other modules keep the full rate.
    private fun lowPowerFpsCap(): Int =
        if (device.vendorId == 0x2757 && device.productId == 0x1306) 15 else MAX_FPS

    override fun closeCameraInternal() {
        postStateEvent(ICameraStateCallBack.State.CLOSED)
        isPreviewed = false
        releaseEncodeProcessor()
        mUvcCamera?.destroy()
        mUvcCamera = null
        mPreviewSurface?.release()
        mPreviewSurface = null
        if (Utils.debugCamera) {
            Logger.i(TAG, " stop preview, name = ${device.deviceName}")
        }
    }

    override fun captureImageInternal(savePath: String?, callback: ICaptureCallBack) {
        mSaveImageExecutor.submit {
            if (! CameraUtils.hasStoragePermission(ctx)) {
                mMainHandler.post {
                    callback.onError("Manca il permesso per l'archiviazione")
                }
                Logger.e(TAG,"open camera failed, have no storage permission")
                return@submit
            }
            if (! isPreviewed) {
                mMainHandler.post {
                    callback.onError("La camera non è in anteprima")
                }
                Logger.i(TAG, "captureImageInternal failed, camera not previewing")
                return@submit
            }
            val data = mNV21DataQueue.pollFirst(CAPTURE_TIMES_OUT_SEC, TimeUnit.SECONDS)
            if (data == null) {
                mMainHandler.post {
                    callback.onError("Tempo scaduto")
                }
                Logger.i(TAG, "captureImageInternal failed, times out.")
                return@submit
            }
            mMainHandler.post {
                callback.onBegin()
            }
            val date = mDateFormat.format(System.currentTimeMillis())
            val title = savePath ?: "IMG_AUSBC_$date"
            val displayName = savePath ?: "$title.jpg"
            val path = savePath ?: "$mCameraDir/$displayName"
            val location = Utils.getGpsLocation(ctx)
            val width = mCameraRequest!!.previewWidth
            val height = mCameraRequest!!.previewHeight
            val ret = MediaUtils.saveYuv2Jpeg(path, data, width, height)
            if (! ret) {
                val file = File(path)
                if (file.exists()) {
                    file.delete()
                }
                mMainHandler.post {
                    callback.onError("Salvataggio della foto non riuscito.")
                }
                Logger.w(TAG, "Salvataggio della foto non riuscito.")
                return@submit
            }
            val values = ContentValues()
            values.put(MediaStore.Images.ImageColumns.TITLE, title)
            values.put(MediaStore.Images.ImageColumns.DISPLAY_NAME, displayName)
            values.put(MediaStore.Images.ImageColumns.DATA, path)
            values.put(MediaStore.Images.ImageColumns.DATE_TAKEN, date)
            values.put(MediaStore.Images.ImageColumns.LONGITUDE, location?.longitude)
            values.put(MediaStore.Images.ImageColumns.LATITUDE, location?.latitude)
            ctx.contentResolver?.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            mMainHandler.post {
                callback.onComplete(path)
            }
            if (Utils.debugCamera) { Logger.i(TAG, "captureImageInternal save path = $path") }
        }
    }

    private val mFocusExecutor by lazy { Executors.newSingleThreadExecutor() }
    private val mFocusToken = AtomicInteger(0)

    /** True if the camera lets the app set the focus position (UVC "Focus (Absolute)"). */
    fun isManualFocusSupported(): Boolean {
        return try {
            mUvcCamera?.checkSupportFlag(UVCCamera.CTRL_FOCUS_ABS.toLong()) == true
        } catch (e: Throwable) {
            false
        }
    }

    /** True if the camera has its own autofocus (UVC "Focus, Auto"). */
    fun isAutoFocusSupported(): Boolean {
        return try {
            mUvcCamera?.checkSupportFlag(UVCCamera.CTRL_FOCUS_AUTO.toLong()) == true
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Focus on a point of the picture.
     *
     * UVC has no "focus here" command, so the app does it itself: autofocus is switched off, the
     * focus position is swept from near to far, the sharpness of a window around the point is
     * measured on frames from the camera and the sharpest position is kept (focus stays locked
     * until [setAutoFocus] is called with true). Takes a few seconds.
     * Cameras without manual focus only get their autofocus restarted.
     *
     * @param x horizontal position in the camera frame, 0..1 from the left
     * @param y vertical position in the camera frame, 0..1 from the top
     */
    fun focusAt(x: Float, y: Float, callback: IFocusCallBack) {
        val token = mFocusToken.incrementAndGet()
        mFocusExecutor.submit {
            val cam = mUvcCamera
            if (cam == null || !isPreviewed) {
                mMainHandler.post { callback.onFocusDone(false, false, "Camera non pronta") }
                return@submit
            }
            if (!isManualFocusSupported()) {
                if (isAutoFocusSupported()) {
                    try {
                        cam.setAutoFocus(false)
                        Thread.sleep(150)
                        cam.setAutoFocus(true)
                    } catch (e: Throwable) {
                        Logger.w(TAG, "restart autofocus failed, err = ${e.localizedMessage}")
                    }
                    mMainHandler.post {
                        callback.onFocusDone(true, true, "Autofocus riavviato (questa camera non può mettere a fuoco un punto)")
                    }
                } else {
                    mMainHandler.post { callback.onFocusDone(false, false, "Questa camera ha il fuoco fisso") }
                }
                return@submit
            }
            mMainHandler.post { callback.onFocusStart() }
            try {
                cam.setAutoFocus(false)
                // window of about 20% of the frame width around the point, kept inside the frame
                val halfW = 0.10f
                val halfH = 0.10f
                val left = (x - halfW).coerceIn(0f, 1f - 2 * halfW)
                val top = (y - halfH).coerceIn(0f, 1f - 2 * halfH)
                val area = floatArrayOf(left, top, left + 2 * halfW, top + 2 * halfH)
                fun measure(position: Int): Double {
                    cam.setFocus(position)
                    Thread.sleep(FOCUS_SETTLE_MS)
                    cam.getSnapshotJpeg(FOCUS_FRAME_TIMEOUT_MS)   // may predate the move, drop it
                    val jpeg = FullResStill.prepareJpeg(cam.getSnapshotJpeg(FOCUS_FRAME_TIMEOUT_MS))
                        ?: return -1.0
                    return FullResStill.sharpnessArea(jpeg, area)
                }
                var bestPos = -1
                var bestScore = -1.0
                var measured = 0
                fun tryPosition(position: Int): Boolean {
                    if (mFocusToken.get() != token || !isPreviewed) return false
                    val score = measure(position.coerceIn(0, 100))
                    measured++
                    if (score > bestScore) {
                        bestScore = score
                        bestPos = position.coerceIn(0, 100)
                    }
                    return true
                }
                // coarse sweep over the whole range, then a finer one around the best position
                var aborted = false
                for (p in intArrayOf(0, 13, 25, 38, 50, 63, 75, 88, 100)) {
                    if (!tryPosition(p)) { aborted = true; break }
                }
                if (!aborted && bestPos >= 0) {
                    val center = bestPos
                    for (d in intArrayOf(-9, -6, -3, 3, 6, 9)) {
                        if (!tryPosition(center + d)) { aborted = true; break }
                    }
                }
                if (aborted) {
                    return@submit   // a newer request took over
                }
                if (bestPos < 0 || bestScore <= 0.0 || measured == 0) {
                    cam.setAutoFocus(true)
                    mMainHandler.post { callback.onFocusDone(false, true, "Messa a fuoco non riuscita, autofocus attivo") }
                    return@submit
                }
                cam.setFocus(bestPos)
                Logger.i(TAG, "focus at ($x, $y): position $bestPos, sharpness $bestScore")
                mMainHandler.post { callback.onFocusDone(true, false, "Fuoco bloccato") }
            } catch (e: Throwable) {
                Logger.e(TAG, "focus failed, err = ${e.localizedMessage}", e)
                try { mUvcCamera?.setAutoFocus(true) } catch (ignore: Throwable) { }
                mMainHandler.post { callback.onFocusDone(false, true, "Messa a fuoco non riuscita, autofocus attivo") }
            }
        }
    }

    private val mRawStillBusy = AtomicBoolean(false)

    // what the preview is drawn on: needed again when the stream is restarted
    @Volatile
    private var mPreviewView: Any? = null

    // the Surface made for the camera: it has to be released before a new one is made on the same
    // SurfaceTexture, or the new one can not connect and the preview freezes
    @Volatile
    private var mPreviewSurface: Surface? = null

    private fun attachSurface(surface: Surface) {
        mPreviewSurface?.release()
        mPreviewSurface = surface
        mUvcCamera?.setPreviewDisplay(surface)
    }

    private fun attachPreviewDisplay(cameraView: Any?) {
        when (cameraView) {
            is Surface -> mUvcCamera?.setPreviewDisplay(cameraView)
            is SurfaceTexture -> attachSurface(Surface(cameraView))
            is SurfaceView -> mUvcCamera?.setPreviewDisplay(cameraView.holder)
            is TextureView -> attachSurface(Surface(cameraView.surfaceTexture))
            else -> throw IllegalStateException("Only support Surface or SurfaceTexture or SurfaceView or TextureView or GLSurfaceView--$cameraView")
        }
    }

    private fun maxMjpegSize() = try {
        mUvcCamera?.getSupportedSizeList(UVCCamera.FRAME_FORMAT_MJPEG)?.maxByOrNull { it.width.toLong() * it.height }
    } catch (e: Throwable) {
        null
    }

    override fun supportsMaxResStill(): Boolean {
        val request = mCameraRequest ?: return false
        val max = maxMjpegSize() ?: return false
        return supportsFullResStill() && !isRecording() &&
            max.width.toLong() * max.height > request.previewWidth.toLong() * request.previewHeight
    }

    override fun captureMaxResImage(
        savePath: String?,
        callback: ICaptureCallBack,
        zoom: DigitalZoomState
    ): Boolean {
        val cam = mUvcCamera ?: return false
        val request = mCameraRequest ?: return false
        val max = maxMjpegSize() ?: return false
        if (!mRawStillBusy.compareAndSet(false, true)) {
            return false
        }
        val w = request.previewWidth
        val h = request.previewHeight
        var switched = false
        var reader: ImageReader? = null
        try {
            cam.stopPreview()
            switched = true
            cam.setPreviewSize(max.width, max.height, MIN_FS, MAX_FPS, UVCCamera.FRAME_FORMAT_MJPEG, UVCCamera.DEFAULT_BANDWIDTH)
            // the native preview starts only when it has a display (stopPreview released it).
            // A throw-away one: the real preview is left untouched, and does not get a huge
            // frame size for a moment
            val rd = ImageReader.newInstance(64, 64, PixelFormat.RGBA_8888, 2)
            reader = rd
            rd.setOnImageAvailableListener({ r ->
                try {
                    r.acquireLatestImage()?.close()
                } catch (e: Throwable) {
                }
            }, mMainHandler)
            cam.setPreviewDisplay(rd.surface)
            cam.startPreview()
            // let the exposure of the camera settle after the restart
            Thread.sleep(MAX_RES_SETTLE_MS)
            return doFullResImage(savePath, callback, zoom)
        } catch (e: Throwable) {
            Logger.e(TAG, "max resolution still failed, err = ${e.localizedMessage}", e)
            return false
        } finally {
            if (switched) {
                try {
                    cam.stopPreview()
                    cam.setPreviewSize(w, h, MIN_FS, MAX_FPS, UVCCamera.FRAME_FORMAT_MJPEG, UVCCamera.DEFAULT_BANDWIDTH)
                    if (!isNeedGLESRender || request.isRawPreviewData || request.isCaptureRawImage) {
                        cam.setFrameCallback(frameCallBack, UVCCamera.PIXEL_FORMAT_YUV420SP)
                    }
                    attachPreviewDisplay(mPreviewView)
                    cam.startPreview()
                } catch (e: Throwable) {
                    Logger.e(TAG, "restoring the preview failed, err = ${e.localizedMessage}", e)
                    mMainHandler.post { callback.onError("Anteprima non ripristinata, riapri la camera") }
                }
            }
            try {
                reader?.close()
            } catch (e: Throwable) {
            }
            mRawStillBusy.set(false)
        }
    }

    // the camera has to declare YUYV at the size being used
    override fun supportsRawStill(): Boolean {
        val request = mCameraRequest ?: return false
        if (!isPreviewed || mUvcCamera == null || isRecording()) return false
        return try {
            mUvcCamera?.getSupportedSizeList(UVCCamera.FRAME_FORMAT_YUYV)?.any {
                it.width == request.previewWidth && it.height == request.previewHeight
            } == true
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Still from one raw YUYV frame. The stream is switched to YUYV at the same size for the time
     * it takes to get a frame (a few seconds: over USB 2.0 the camera sends only a frame or two
     * per second), then the MJPEG preview is restored.
     */
    override fun captureRawStill(
        savePath: String?,
        callback: ICaptureCallBack,
        zoom: DigitalZoomState
    ): Boolean {
        val cam = mUvcCamera ?: return false
        val request = mCameraRequest ?: return false
        if (!CameraUtils.hasStoragePermission(ctx)) return false
        if (!mRawStillBusy.compareAndSet(false, true)) {
            mMainHandler.post { callback.onError("Foto RAW già in corso") }
            return true
        }
        val w = request.previewWidth
        val h = request.previewHeight
        val expected = w * h * 2
        var frame: ByteArray? = null
        mMainHandler.post { callback.onBegin() }
        try {
            val latch = CountDownLatch(1)
            var count = 0
            val oneShot = IFrameCallback { buf ->
                // the first frame after the switch can be partial: take the second good one
                if (buf != null && frame == null && buf.capacity() >= expected && ++count >= 2) {
                    buf.position(0)
                    val data = ByteArray(expected)
                    buf.get(data)
                    frame = data
                    latch.countDown()
                }
            }
            cam.stopPreview()
            cam.setPreviewSize(w, h, MIN_FS, MAX_FPS, UVCCamera.FRAME_FORMAT_YUYV, UVCCamera.DEFAULT_BANDWIDTH)
            cam.setFrameCallback(oneShot, UVCCamera.PIXEL_FORMAT_RAW)
            cam.startPreview()
            val ok = latch.await(RAW_STILL_TIMEOUT_SEC, TimeUnit.SECONDS)
            Logger.i(TAG, "raw still: frame received = $ok, frames = $count")
        } catch (e: Throwable) {
            Logger.e(TAG, "raw still failed, err = ${e.localizedMessage}", e)
        } finally {
            // back to the MJPEG preview, whatever happened
            try {
                cam.stopPreview()
                cam.setFrameCallback(null, 0)
                cam.setPreviewSize(w, h, MIN_FS, MAX_FPS, UVCCamera.FRAME_FORMAT_MJPEG, UVCCamera.DEFAULT_BANDWIDTH)
                if (!isNeedGLESRender || request.isRawPreviewData || request.isCaptureRawImage) {
                    cam.setFrameCallback(frameCallBack, UVCCamera.PIXEL_FORMAT_YUV420SP)
                }
                cam.startPreview()
            } catch (e: Throwable) {
                Logger.e(TAG, "restoring the preview after the raw still failed, err = ${e.localizedMessage}", e)
                mMainHandler.post { callback.onError("Anteprima non ripristinata, riapri la camera") }
            }
            mRawStillBusy.set(false)
        }
        val data = frame
        if (data == null) {
            Logger.w(TAG, "no raw frame, using the JPEG of the camera")
            return false
        }
        if (YuyvStill.isBlack(data, w, h)) {
            Logger.w(TAG, "raw frame is black, using the JPEG of the camera")
            return false
        }
        val date = mDateFormat.format(System.currentTimeMillis())
        val title = savePath ?: "IMG_AUSBC_RAW_$date"
        val displayName = savePath ?: "$title.jpg"
        val path = savePath ?: "$mCameraDir/$displayName"
        val size = YuyvStill.save(data, w, h, zoom, path) ?: return false
        val location = Utils.getGpsLocation(ctx)
        val values = ContentValues()
        values.put(MediaStore.Images.ImageColumns.TITLE, title)
        values.put(MediaStore.Images.ImageColumns.DISPLAY_NAME, displayName)
        values.put(MediaStore.Images.ImageColumns.DATA, path)
        values.put(MediaStore.Images.ImageColumns.DATE_TAKEN, date)
        values.put(MediaStore.Images.ImageColumns.WIDTH, size[0])
        values.put(MediaStore.Images.ImageColumns.HEIGHT, size[1])
        values.put(MediaStore.Images.ImageColumns.LONGITUDE, location?.longitude)
        values.put(MediaStore.Images.ImageColumns.LATITUDE, location?.latitude)
        ctx.contentResolver?.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        mMainHandler.post { callback.onComplete(path) }
        Logger.i(TAG, "raw still saved, ${size[0]}x${size[1]}, path = $path")
        return true
    }

    // only an MJPEG stream carries ready-made JPEG frames
    override fun supportsFullResStill(): Boolean {
        return isPreviewed && mUvcCamera != null &&
            mCameraRequest?.previewFormat == CameraRequest.PreviewFormat.FORMAT_MJPEG
    }

    override fun captureFullResImage(
        savePath: String?,
        callback: ICaptureCallBack,
        zoom: DigitalZoomState
    ): Boolean = doFullResImage(savePath, callback, zoom)

    private fun doFullResImage(
        savePath: String?,
        callback: ICaptureCallBack,
        zoom: DigitalZoomState
    ): Boolean {
        if (! CameraUtils.hasStoragePermission(ctx)) {
            return false
        }
        // one frame, or several (burst) of which the sharpest is kept
        val shots = burstShots.coerceIn(1, MAX_BURST)
        if (shots > 1) {
            mMainHandler.post { callback.onBegin() }
        }
        var jpeg: ByteArray? = null
        var bestScore = -1.0
        for (i in 0 until shots) {
            val raw = try {
                mUvcCamera?.getSnapshotJpeg(STILL_TIMEOUT_MS)
            } catch (e: Throwable) {
                null
            }
            val candidate = FullResStill.prepareJpeg(raw) ?: continue
            if (shots == 1) {
                jpeg = candidate
                break
            }
            val score = FullResStill.sharpness(candidate, zoom)
            if (jpeg == null || score > bestScore) {
                jpeg = candidate
                bestScore = score
            }
        }
        if (jpeg == null) {
            Logger.w(TAG, "full resolution still not available, using the preview size")
            return false
        }
        if (shots > 1) {
            Logger.i(TAG, "burst of $shots frames, best sharpness = $bestScore")
        }
        val date = mDateFormat.format(System.currentTimeMillis())
        val title = savePath ?: "IMG_AUSBC_$date"
        val displayName = savePath ?: "$title.jpg"
        val path = savePath ?: "$mCameraDir/$displayName"
        val size = FullResStill.save(jpeg, zoom, path)
        if (size == null) {
            Logger.w(TAG, "full resolution still failed, using the preview size")
            return false
        }
        val location = Utils.getGpsLocation(ctx)
        val values = ContentValues()
        values.put(MediaStore.Images.ImageColumns.TITLE, title)
        values.put(MediaStore.Images.ImageColumns.DISPLAY_NAME, displayName)
        values.put(MediaStore.Images.ImageColumns.DATA, path)
        values.put(MediaStore.Images.ImageColumns.DATE_TAKEN, date)
        values.put(MediaStore.Images.ImageColumns.WIDTH, size[0])
        values.put(MediaStore.Images.ImageColumns.HEIGHT, size[1])
        values.put(MediaStore.Images.ImageColumns.LONGITUDE, location?.longitude)
        values.put(MediaStore.Images.ImageColumns.LATITUDE, location?.latitude)
        ctx.contentResolver?.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        mMainHandler.post {
            if (shots == 1) {
                callback.onBegin()
            }
            callback.onComplete(path)
        }
        Logger.i(TAG, "full resolution still saved, ${size[0]}x${size[1]}, path = $path")
        return true
    }

    /**
     * Human readable description of the camera, useful to see what a UVC module
     * really declares: VID:PID, name, current mode and, for every format, the
     * supported sizes and frame intervals as reported by the device.
     */
    fun getCameraInfo(): String {
        val sb = StringBuilder()
        sb.append(String.format("VID:PID = %04X:%04X\n", device.vendorId, device.productId))
        sb.append("Device = ${device.deviceName}\n")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            sb.append("Product = ${device.productName}\n")
            sb.append("Manufacturer = ${device.manufacturerName}\n")
        }
        mCameraRequest?.let {
            sb.append("Requested format = ${it.previewFormat}\n")
            sb.append("Preview size = ${it.previewWidth}x${it.previewHeight}\n")
        }
        val raw = try {
            mUvcCamera?.supportedSize
        } catch (e: Exception) {
            null
        }
        sb.append("Manual focus = ${isManualFocusSupported()}, autofocus = ${isAutoFocusSupported()}\n")
        sb.append("\nSupported formats (type 6 = MJPEG, type 4 = YUYV):\n")
        if (raw.isNullOrEmpty()) {
            sb.append("not available (camera closed?)")
        } else {
            val pretty = try {
                org.json.JSONObject(raw).toString(2)
            } catch (e: Exception) {
                raw
            }
            sb.append(pretty)
        }
        return sb.toString()
    }

    /**
     * Is mic supported
     *
     * @return true camera support mic
     */
    fun isMicSupported() = CameraUtils.isCameraContainsMic(this.device)

    /**
     * Send camera command
     *
     * This method cannot be verified, please use it with caution
     */
    fun sendCameraCommand(command: Int) {
        mCameraHandler?.post {
            mUvcCamera?.sendCommand(command)
        }
    }

    /**
     * Set auto focus
     *
     * @param enable true enable auto focus
     */
    fun setAutoFocus(enable: Boolean) {
        mFocusToken.incrementAndGet()   // stops a running focus search
        mUvcCamera?.autoFocus = enable
    }

    /**
     * Get auto focus
     *
     * @return true enable auto focus
     */
    fun getAutoFocus() = mUvcCamera?.autoFocus

    /**
     * Reset auto focus
     */
    fun resetAutoFocus() {
        mUvcCamera?.resetFocus()
    }

    /**
     * Set auto white balance
     *
     * @param autoWhiteBalance true enable auto white balance
     */
    fun setAutoWhiteBalance(autoWhiteBalance: Boolean) {
        mUvcCamera?.autoWhiteBlance = autoWhiteBalance
    }

    /**
     * Set the white balance, percent of the range of the camera (needs auto white balance off)
     */
    fun setWhiteBalance(percent: Int) {
        mUvcCamera?.setWhiteBlance(percent)
    }

    /**
     * Get auto white balance
     *
     * @return true enable auto white balance
     */
    fun getAutoWhiteBalance() = mUvcCamera?.autoWhiteBlance

    /**
     * Set zoom
     *
     * @param zoom zoom value, 0 means reset
     */
    fun setZoom(zoom: Int) {
        mUvcCamera?.zoom = zoom
    }

    /**
     * Get zoom
     */
    fun getZoom() = mUvcCamera?.zoom

    /**
     * Reset zoom
     */
    fun resetZoom() {
        mUvcCamera?.resetZoom()
    }

    /**
     * Set gain
     *
     * @param gain gain value, 0 means reset
     */
    fun setGain(gain: Int) {
        mUvcCamera?.gain = gain
    }

    /**
     * Get gain
     */
    fun getGain() = mUvcCamera?.gain

    /**
     * Reset gain
     */
    fun resetGain() {
        mUvcCamera?.resetGain()
    }

    /**
     * Set gamma
     *
     * @param gamma gamma value, 0 means reset
     */
    fun setGamma(gamma: Int) {
        mUvcCamera?.gamma = gamma
    }

    /**
     * Get gamma
     */
    fun getGamma() = mUvcCamera?.gamma

    /**
     * Reset gamma
     */
    fun resetGamma() {
        mUvcCamera?.resetGamma()
    }

    /**
     * Set brightness
     *
     * @param brightness brightness value, 0 means reset
     */
    fun setBrightness(brightness: Int) {
        mUvcCamera?.brightness = brightness
    }

    /**
     * Get brightness
     */
    fun getBrightness() = mUvcCamera?.brightness
    
    fun getBrightnessMax() = mUvcCamera?.brightnessMax

    fun getBrightnessMin() = mUvcCamera?.brightnessMin
    
    /**
     * Reset brightnes
     */
    fun resetBrightness() {
        mUvcCamera?.resetBrightness()
    }

    /**
     * Set contrast
     *
     * @param contrast contrast value, 0 means reset
     */
    fun setContrast(contrast: Int) {
        mUvcCamera?.contrast = contrast
    }

    /**
     * Get contrast
     */
    fun getContrast() = mUvcCamera?.contrast

    /**
     * Reset contrast
     */
    fun resetContrast() {
        mUvcCamera?.resetContrast()
    }

    /**
     * Set sharpness
     *
     * @param sharpness sharpness value, 0 means reset
     */
    fun setSharpness(sharpness: Int) {
        mUvcCamera?.sharpness = sharpness
    }

    /**
     * Get sharpness
     */
    fun getSharpness() = mUvcCamera?.sharpness

    /**
     * Reset sharpness
     */
    fun resetSharpness() {
        mUvcCamera?.resetSharpness()
    }

    /**
     * Set saturation
     *
     * @param saturation saturation value, 0 means reset
     */
    fun setSaturation(saturation: Int) {
        mUvcCamera?.saturation = saturation
    }

    /**
     * Get saturation
     */
    fun getSaturation() = mUvcCamera?.saturation

    /**
     * Reset saturation
     */
    fun resetSaturation() {
        mUvcCamera?.resetSaturation()
    }

    /**
     * Set hue
     *
     * @param hue hue value, 0 means reset
     */
    fun setHue(hue: Int) {
        mUvcCamera?.hue = hue
    }

    /**
     * Get hue
     */
    fun getHue() = mUvcCamera?.hue

    /**
     * Reset saturation
     */
    fun resetHue() {
        mUvcCamera?.resetHue()
    }

    companion object {
        private const val TAG = "CameraUVC"
        private const val MIN_FS = 1
        private const val MAX_FPS = 61
        private const val STILL_TIMEOUT_MS = 2500
        private const val MAX_BURST = 10
        private const val RAW_STILL_TIMEOUT_SEC = 12L
        private const val MAX_RES_SETTLE_MS = 450L
        private const val FOCUS_SETTLE_MS = 220L
        private const val FOCUS_FRAME_TIMEOUT_MS = 1500
    }
}