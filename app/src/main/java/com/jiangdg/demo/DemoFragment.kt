/*
 * Copyright 2017-2022 Jiangdg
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
package com.jiangdg.demo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.children
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.lifecycleScope
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.list.listItemsSingleChoice
import com.jiangdg.ausbc.MultiCameraClient
import com.jiangdg.ausbc.base.BaseBottomDialog
import com.jiangdg.ausbc.base.CameraFragment
import com.jiangdg.ausbc.callback.ICameraStateCallBack
import com.jiangdg.demo.databinding.FragmentDemoBinding
import com.jiangdg.ausbc.callback.ICaptureCallBack
import com.jiangdg.ausbc.callback.IFocusCallBack
import com.jiangdg.ausbc.callback.IPlayCallBack
import com.jiangdg.ausbc.camera.CameraUVC
import com.jiangdg.ausbc.render.effect.EffectBlackWhite
import com.jiangdg.ausbc.render.effect.EffectSoul
import com.jiangdg.ausbc.render.effect.EffectZoom
import com.jiangdg.ausbc.render.effect.bean.CameraEffect
import com.jiangdg.ausbc.camera.bean.CameraRequest
import com.jiangdg.ausbc.render.env.DigitalZoomState
import com.jiangdg.ausbc.render.env.RotateType
import com.jiangdg.ausbc.utils.*
import com.jiangdg.ausbc.utils.bus.BusKey
import com.jiangdg.ausbc.utils.bus.EventBus
import com.jiangdg.utils.imageloader.ILoader
import com.jiangdg.utils.imageloader.ImageLoaders
import com.jiangdg.ausbc.widget.*
import com.jiangdg.demo.EffectListDialog.Companion.KEY_ANIMATION
import com.jiangdg.demo.EffectListDialog.Companion.KEY_FILTER
import com.jiangdg.demo.databinding.DialogMoreBinding
import com.jiangdg.utils.MMKVUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.*

/** CameraFragment Usage Demo
 *
 * @author Created by jiangdg on 2022/1/28
 */
class DemoFragment : CameraFragment(), View.OnClickListener, CaptureMediaView.OnViewClickListener {
    private var mMultiCameraDialog: MultiCameraDialog? = null
    private lateinit var mMoreBindingView: DialogMoreBinding
    private var mMoreMenu: PopupWindow? = null
    private var isCapturingVideoOrAudio: Boolean = false
    private var isPlayingMic: Boolean = false
    private var mRecTimer: Timer? = null
    private var mRecSeconds = 0
    private var mRecMinute = 0
    private var mRecHours = 0

    private val mCameraModeTabMap = mapOf(
        CaptureMediaView.CaptureMode.MODE_CAPTURE_PIC to R.id.takePictureModeTv,
        CaptureMediaView.CaptureMode.MODE_CAPTURE_VIDEO to R.id.recordVideoModeTv
    )

    private val mEffectDataList by lazy {
        arrayListOf(
            CameraEffect.NONE_FILTER,
            CameraEffect(
                EffectBlackWhite.ID,
                "Bianco e nero",
                CameraEffect.CLASSIFY_ID_FILTER,
                effect = EffectBlackWhite(requireActivity()),
                coverResId = R.mipmap.filter0
            ),
            CameraEffect.NONE_ANIMATION,
            CameraEffect(
                EffectZoom.ID,
                "Zoom",
                CameraEffect.CLASSIFY_ID_ANIMATION,
                effect = EffectZoom(requireActivity()),
                coverResId = R.mipmap.filter2
            ),
            CameraEffect(
                EffectSoul.ID,
                "Fantasma",
                CameraEffect.CLASSIFY_ID_ANIMATION,
                effect = EffectSoul(requireActivity()),
                coverResId = R.mipmap.filter1
            ),
        )
    }

    private val mTakePictureTipView: TipView by lazy {
        mViewBinding.takePictureTipViewStub.inflate() as TipView
    }

    private val mMainHandler: Handler by lazy {
        Handler(Looper.getMainLooper()) {
            when(it.what) {
                WHAT_START_TIMER -> {
                    if (mRecSeconds % 2 != 0) {
                        mViewBinding.recStateIv.visibility = View.VISIBLE
                    } else {
                        mViewBinding.recStateIv.visibility = View.INVISIBLE
                    }
                    mViewBinding.recTimeTv.text = calculateTime(mRecSeconds, mRecMinute)
                }
                WHAT_STOP_TIMER -> {
                    mViewBinding.modeSwitchLayout.visibility = View.VISIBLE
                    mViewBinding.toolbarGroup.visibility = View.VISIBLE
                    mViewBinding.albumPreviewIv.visibility = View.VISIBLE
                    mViewBinding.lensFacingBtn1.visibility = View.VISIBLE
                    mViewBinding.recTimerLayout.visibility = View.GONE
                    mViewBinding.recTimeTv.text = calculateTime(0, 0)
                }
            }
            true
        }
    }

    private var mCameraMode = CaptureMediaView.CaptureMode.MODE_CAPTURE_PIC
    private var mZoomTouchListener: DigitalZoomTouchListener? = null
    private var mBrightnessMin = 0
    private var mBurstShots = 1
    private var mRawStill = false
    private var mAutoFocusOn = true

    private lateinit var mViewBinding: FragmentDemoBinding

    override fun initView() {
        super.initView()
        mViewBinding.lensFacingBtn1.setOnClickListener(this)
        mViewBinding.effectsBtn.setOnClickListener(this)
        mViewBinding.cameraTypeBtn.setOnClickListener(this)
        mViewBinding.powerBtn.setOnClickListener(this)
        mViewBinding.settingsBtn.setOnClickListener(this)
        mViewBinding.resolutionBtn.setOnClickListener(this)
        mViewBinding.albumPreviewIv.setOnClickListener(this)
        mViewBinding.captureBtn.setOnViewClickListener(this)
        mViewBinding.albumPreviewIv.setTheme(PreviewImageView.Theme.DARK)
        switchLayoutClick()
        initDigitalZoom()
        initScaleMode()
        initAdjustPanel()
    }

    /**
     * Shows what the connected UVC camera declares (VID:PID, formats, sizes, fps)
     * with a button to copy the text.
     */
    private fun showCameraInfo() {
        val info = (getCurrentCamera() as? CameraUVC)?.getCameraInfo()
        if (info.isNullOrEmpty()) {
            ToastUtils.show("Apri prima la camera")
            return
        }
        MaterialDialog(requireContext()).show {
            title(text = "Info camera")
            message(text = info)
            positiveButton(text = "Copia") {
                val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("info camera", info))
                ToastUtils.show("Copiato")
            }
            negativeButton(text = "Chiudi")
        }
    }

    /**
     * FILL (default): the video covers the whole screen, the edges that don't fit are cropped.
     * FIT: the whole video is visible, with black bars if the aspect ratios differ.
     */
    private fun initScaleMode() {
        val view = mViewBinding.cameraViewContainer.getChildAt(0) as? AspectRatioTextureView ?: return
        view.setScaleMode(AspectRatioTextureView.ScaleMode.FILL)
        updateScaleModeIcon(view.getScaleMode())
    }

    /** Top bar, first icon. */
    private fun toggleScaleMode() {
        val view = mViewBinding.cameraViewContainer.getChildAt(0) as? AspectRatioTextureView ?: return
        val next = if (view.getScaleMode() == AspectRatioTextureView.ScaleMode.FILL) {
            AspectRatioTextureView.ScaleMode.FIT
        } else {
            AspectRatioTextureView.ScaleMode.FILL
        }
        view.setScaleMode(next)
        updateScaleModeIcon(next)
        ToastUtils.show(
            if (next == AspectRatioTextureView.ScaleMode.FILL) {
                "FILL: il video riempie tutto lo schermo"
            } else {
                "FIT: il video è visibile per intero"
            }
        )
    }

    private fun updateScaleModeIcon(mode: AspectRatioTextureView.ScaleMode) {
        mViewBinding.settingsBtn.setImageResource(
            if (mode == AspectRatioTextureView.ScaleMode.FILL) R.drawable.ic_scale_fill else R.drawable.ic_scale_fit
        )
    }

    /**
     * Digital zoom: pinch / drag / double tap on the preview, tap the indicator to go back to 1x
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun initDigitalZoom() {
        val listener = DigitalZoomTouchListener(requireContext()) { state ->
            setDigitalZoom(state)
            updateZoomIndicator(state)
        }
        mZoomTouchListener = listener
        listener.onTap = { x, y, w, h -> focusOnTap(x, y, w, h) }
        // the preview view is the only child of the container, see CameraFragment.initView()
        mViewBinding.cameraViewContainer.getChildAt(0)?.setOnTouchListener(listener)
        mViewBinding.zoomIndicatorTv.setOnClickListener {
            listener.reset()
        }
    }

    /**
     * Tap on the picture: focus on that point. Autofocus stays the normal mode, a tap locks the
     * focus where it is sharpest around the point; the Autofocus line in MENU goes back to auto.
     */
    private fun focusOnTap(x: Float, y: Float, viewW: Int, viewH: Int) {
        val camera = getCurrentCamera() as? CameraUVC ?: return
        if (viewW <= 0 || viewH <= 0) return
        // the picture shown is the part of the camera frame left by the digital zoom
        val area = FullResStill.visibleArea((getDigitalZoomState() ?: DigitalZoomState()).clamped())
        val fx = (area[0] + (x / viewW) * (area[2] - area[0])).coerceIn(0f, 1f)
        val fy = (area[1] + (y / viewH) * (area[3] - area[1])).coerceIn(0f, 1f)
        // marker at the finger position
        val photoView = mViewBinding.cameraViewContainer.getChildAt(0) ?: return
        val loc = IntArray(2)
        photoView.getLocationOnScreen(loc)
        val rootLoc = IntArray(2)
        mViewBinding.root.getLocationOnScreen(rootLoc)
        val ring = mViewBinding.focusRingIv
        ring.animate().cancel()
        ring.translationX = loc[0] + x - rootLoc[0] - ring.layoutParams.width / 2f
        ring.translationY = loc[1] + y - rootLoc[1] - ring.layoutParams.height / 2f
        camera.focusAt(fx, fy, object : IFocusCallBack {
            override fun onFocusStart() {
                ring.setColorFilter(0xFFFFD600.toInt())
                ring.alpha = 1f
                ring.visibility = View.VISIBLE
            }

            override fun onFocusDone(success: Boolean, autoFocusOn: Boolean, message: String) {
                ring.setColorFilter(if (success) 0xFF00E676.toInt() else 0xFFFF5252.toInt())
                ring.alpha = 1f
                ring.visibility = View.VISIBLE
                ring.animate().alpha(0f).setStartDelay(1200).setDuration(400).withEndAction {
                    ring.visibility = View.GONE
                }.start()
                updateAutoFocusLabel(autoFocusOn)
                ToastUtils.show(message)
            }
        })
    }

    private fun updateAutoFocusLabel(autoFocusOn: Boolean) {
        mAutoFocusOn = autoFocusOn
        mViewBinding.autoFocusTv.text = if (autoFocusOn) {
            "Autofocus: attivo (tocca l'immagine per mettere a fuoco un punto)"
        } else {
            "Autofocus: spento, fuoco bloccato (tocca qui per l'autofocus)"
        }
    }

    private val prefs by lazy { requireContext().getSharedPreferences("settings", android.content.Context.MODE_PRIVATE) }

    private var mWbAuto = true

    // the user switches the camera on and off with the first button of the bar
    private var mCameraOn = true

    override fun shouldAutoOpenCamera(): Boolean = mCameraOn

    private fun togglePower() {
        if (getCurrentCamera() == null) {
            ToastUtils.show("Nessuna camera collegata")
            return
        }
        if (mCameraOn) {
            if (getCurrentCamera()?.isRecording() == true) {
                ToastUtils.show("Ferma prima la registrazione")
                return
            }
            mCameraOn = false
            closeCamera()
            mViewBinding.powerBtn.setImageResource(R.drawable.ic_power_off)
            mViewBinding.adjustPanel.visibility = View.GONE
            mViewBinding.uvcLogoIv.visibility = View.VISIBLE
            mViewBinding.frameRateTv.visibility = View.GONE
            ToastUtils.show("Camera spenta")
        } else {
            mCameraOn = true
            mViewBinding.powerBtn.setImageResource(R.drawable.ic_power_on)
            // like a new plug-in: a fresh USB connection, then the camera opens (onConnectDev).
            // Reopening on the old connection left a black preview.
            val device = getCurrentCamera()?.getUsbDevice()
            mViewBinding.root.postDelayed({
                if (!mCameraOn) return@postDelayed
                requestPermission(device)
            }, 150)
            // safety net: nothing opened after a while, open on the current connection
            mViewBinding.root.postDelayed({
                if (mCameraOn && getCurrentCamera()?.isCameraOpened() != true) {
                    openCamera(getCameraView())
                }
            }, 6000)
        }
    }

    private fun restorePercent(cam: CameraUVC, name: String, sb: SeekBar, apply: (Int) -> Unit) {
        run {
            val cur = when (name) {
                "Contrasto" -> cam.getContrast()
                "Saturazione" -> cam.getSaturation()
                else -> cam.getSharpness()
            }
            sb.progress = (cur ?: 50).coerceIn(0, 100)
        }
    }

    private fun initWhiteBalance() {
        mWbAuto = true
        updateWbUi()
        mViewBinding.wbModeTv.setOnClickListener {
            mWbAuto = !mWbAuto
            applyWhiteBalance()
            updateWbUi()
        }
        mViewBinding.wbSb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                try {
                    (getCurrentCamera() as? CameraUVC)?.setWhiteBalance(progress)
                } catch (e: Throwable) {
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        mViewBinding.wbSb.progress = 50
    }

    private fun updateWbUi() {
        mViewBinding.wbModeTv.text = if (mWbAuto) {
            "Bilanciamento del bianco: automatico"
        } else {
            "Bilanciamento del bianco: manuale"
        }
        mViewBinding.wbSb.visibility = if (mWbAuto) View.GONE else View.VISIBLE
    }

    private fun applyWhiteBalance() {
        (getCurrentCamera() as? CameraUVC)?.also { cam ->
            try {
                cam.setAutoWhiteBalance(mWbAuto)
                if (!mWbAuto) cam.setWhiteBalance(mViewBinding.wbSb.progress)
            } catch (e: Throwable) {
                ToastUtils.show("Bilanciamento del bianco non supportato da questa camera")
            }
        }
    }

    private fun bindPercentSlider(sb: SeekBar, label: TextView, name: String, apply: (Int) -> Unit) {
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = "$name $progress%"
                if (!fromUser) return
                try {
                    apply(progress)
                } catch (e: Throwable) {
                    ToastUtils.show("$name non supportata da questa camera")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun updateRawStillLabel() {
        mViewBinding.rawStillTv.text = if (mRawStill) {
            "Foto: RAW YUYV senza compressione (lenta)"
        } else {
            "Foto: JPEG della camera (veloce)"
        }
    }

    /**
     * MENU: panel with the zoom, brightness and burst sliders
     */
    private fun initAdjustPanel() {
        updateAutoFocusLabel(true)
        mViewBinding.autoFocusTv.setOnClickListener {
            (getCurrentCamera() as? CameraUVC)?.also {
                it.setAutoFocus(true)
                updateAutoFocusLabel(true)
            }
        }
        mViewBinding.rawStillTv.visibility = View.GONE
        updateRawStillLabel()
        mViewBinding.rawStillTv.setOnClickListener {
            mRawStill = !mRawStill
            getCurrentCamera()?.rawStill = mRawStill
            updateRawStillLabel()
            if (mRawStill) {
                ToastUtils.show("RAW YUYV: nessuna compressione, ma lenta (anche qualche secondo a foto) e l'anteprima si ferma per un attimo")
            }
        }
        // zoom 1.0x .. 8.0x in steps of 0.1
        mViewBinding.zoomSb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                mZoomTouchListener?.setScale(1f + progress / 10f)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        initWhiteBalance()
        mViewBinding.moreAdjustTv.setOnClickListener {
            val open = mViewBinding.extraAdjustPanel.visibility != View.VISIBLE
            mViewBinding.extraAdjustPanel.visibility = if (open) View.VISIBLE else View.GONE
            mViewBinding.moreAdjustTv.text = if (open) "Altre regolazioni ▲" else "Altre regolazioni ▼"
        }
        // contrast, saturation and sharpness: percent of the range of the camera
        bindPercentSlider(mViewBinding.contrastSb, mViewBinding.contrastLabelTv, "Contrasto") {
            (getCurrentCamera() as? CameraUVC)?.setContrast(it)
        }
        bindPercentSlider(mViewBinding.saturationSb, mViewBinding.saturationLabelTv, "Saturazione") {
            (getCurrentCamera() as? CameraUVC)?.setSaturation(it)
        }
        bindPercentSlider(mViewBinding.sharpnessSb, mViewBinding.sharpnessLabelTv, "Nitidezza") {
            (getCurrentCamera() as? CameraUVC)?.setSharpness(it)
        }
        // brightness range comes from the camera, set in handleCameraOpened()
        mViewBinding.brightnessSb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val value = progress + mBrightnessMin
                (getCurrentCamera() as? CameraUVC)?.setBrightness(value)
                mViewBinding.brightnessLabelTv.text = "Luminosità $value"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        // burst: take several frames and keep the sharpest one
        mViewBinding.burstSb.progress = BURST_STEPS.indexOf(mBurstShots).coerceAtLeast(0)
        updateBurstLabel()
        mViewBinding.burstSb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                mBurstShots = BURST_STEPS[progress.coerceIn(0, BURST_STEPS.size - 1)]
                getCurrentCamera()?.burstShots = mBurstShots
                updateBurstLabel()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun updateBurstLabel() {
        mViewBinding.burstLabelTv.text = if (mBurstShots <= 1) {
            "Scatto multiplo: no"
        } else {
            "Scatto multiplo: $mBurstShots foto, tiene la più nitida"
        }
    }

    private fun updateZoomIndicator(state: DigitalZoomState) {
        // keep the slider in line with pinch / double tap
        mViewBinding.zoomSb.progress = Math.round((state.scale - 1f) * 10f).coerceIn(0, mViewBinding.zoomSb.max)
        mViewBinding.zoomLabelTv.text = String.format(Locale.US, "Zoom %.1fx", state.scale)
        mViewBinding.zoomIndicatorTv.apply {
            if (state.isZoomed) {
                text = String.format(Locale.US, "x%.1f", state.scale)
                visibility = View.VISIBLE
            } else {
                visibility = View.GONE
            }
        }
    }

    override fun initData() {
        super.initData()
        EventBus.with<Int>(BusKey.KEY_FRAME_RATE).observe(this, {
            mViewBinding.frameRateTv.text = "Frame rate:  $it fps"
        })

        EventBus.with<Boolean>(BusKey.KEY_RENDER_READY).observe(this, { ready ->
            if (! ready) return@observe
            getDefaultEffect()?.apply {
                when(getClassifyId()) {
                    CameraEffect.CLASSIFY_ID_FILTER -> {
                        // check if need to set anim
                        val animId = MMKVUtils.getInt(KEY_ANIMATION, -99)
                        if (animId != -99) {
                            mEffectDataList.find {
                                it.id == animId
                            }?.also {
                                if (it.effect != null) {
                                    addRenderEffect(it.effect!!)
                                }
                            }
                        }
                        // set effect
                        val filterId = MMKVUtils.getInt(KEY_FILTER, -99)
                        if (filterId != -99) {
                            removeRenderEffect(this)
                            mEffectDataList.find {
                                it.id == filterId
                            }?.also {
                                if (it.effect != null) {
                                    addRenderEffect(it.effect!!)
                                }
                            }
                            return@apply
                        }
                        MMKVUtils.set(KEY_FILTER, getId())
                    }
                    CameraEffect.CLASSIFY_ID_ANIMATION -> {
                        // check if need to set filter
                        val filterId = MMKVUtils.getInt(KEY_ANIMATION, -99)
                        if (filterId != -99) {
                            mEffectDataList.find {
                                it.id == filterId
                            }?.also {
                                if (it.effect != null) {
                                    addRenderEffect(it.effect!!)
                                }
                            }
                        }
                        // set anim
                        val animId = MMKVUtils.getInt(KEY_ANIMATION, -99)
                        if (animId != -99) {
                            removeRenderEffect(this)
                            mEffectDataList.find {
                                it.id == animId
                            }?.also {
                                if (it.effect != null) {
                                    addRenderEffect(it.effect!!)
                                }
                            }
                            return@apply
                        }
                        MMKVUtils.set(KEY_ANIMATION, getId())
                    }
                    else -> throw IllegalStateException("Unsupported classify")
                }
            }
        })
    }

    override fun onCameraState(
        self: MultiCameraClient.ICamera,
        code: ICameraStateCallBack.State,
        msg: String?
    ) {
        when (code) {
            ICameraStateCallBack.State.OPENED -> handleCameraOpened()
            ICameraStateCallBack.State.CLOSED -> handleCameraClosed()
            ICameraStateCallBack.State.ERROR -> handleCameraError(msg)
        }
    }

    private fun handleCameraError(msg: String?) {
        mViewBinding.uvcLogoIv.visibility = View.VISIBLE
        mViewBinding.frameRateTv.visibility = View.GONE
        ToastUtils.show("Errore di apertura della camera: $msg")
    }

    private fun handleCameraClosed() {
        mViewBinding.uvcLogoIv.visibility = View.VISIBLE
        mViewBinding.frameRateTv.visibility = View.GONE
        // reset gestures and indicator, they are synced again with the camera when it opens
        DigitalZoomState().also {
            mZoomTouchListener?.restore(it)
            updateZoomIndicator(it)
        }
        ToastUtils.show("Camera chiusa")
    }

    private fun handleCameraOpened() {
        mCameraOn = true
        mViewBinding.powerBtn.setImageResource(R.drawable.ic_power_on)
        // the camera is open: the preview must stay alive for a few seconds before the
        // operation counts as survived (a crash while rendering has to keep the note)
        context?.let { CrashReport.note(it, "Anteprima appena aperta (${getCurrentCamera()?.getCameraRequest()?.previewWidth}x${getCurrentCamera()?.getCameraRequest()?.previewHeight}), chiusura durante il rendering") }
        mViewBinding.root.postDelayed({
            context?.let { CrashReport.note(it, "") }
        }, 6000)
        mViewBinding.uvcLogoIv.visibility = View.GONE
        mViewBinding.frameRateTv.visibility = View.VISIBLE
        // align gestures and indicator with the zoom kept by the camera
        // (it survives a preview restart, e.g. after changing the resolution)
        (getDigitalZoomState() ?: DigitalZoomState()).also {
            mZoomTouchListener?.restore(it)
            updateZoomIndicator(it)
        }
        // brightness slider: range given by the camera
        (getCurrentCamera() as? CameraUVC)?.also { cam ->
            val min = cam.getBrightnessMin() ?: 0
            val max = cam.getBrightnessMax() ?: 100
            mBrightnessMin = min
            mViewBinding.brightnessSb.max = (max - min).coerceAtLeast(1)
            val cur = cam.getBrightness() ?: min
            mViewBinding.brightnessSb.progress = (cur - min).coerceIn(0, mViewBinding.brightnessSb.max)
            mViewBinding.brightnessLabelTv.text = "Luminosità $cur"
        }
        // current values of the other adjustments; those set by the user in the past are restored
        (getCurrentCamera() as? CameraUVC)?.also { cam ->
            try {
                restorePercent(cam, "Contrasto", mViewBinding.contrastSb) { cam.setContrast(it) }
                restorePercent(cam, "Saturazione", mViewBinding.saturationSb) { cam.setSaturation(it) }
                restorePercent(cam, "Nitidezza", mViewBinding.sharpnessSb) { cam.setSharpness(it) }
                applyWhiteBalance()
            } catch (e: Throwable) {
                // not every camera has them
            }
        }
        // the camera starts in autofocus
        updateAutoFocusLabel(true)
        // keep the burst setting after the camera is reopened
        getCurrentCamera()?.burstShots = mBurstShots
        getCurrentCamera()?.rawStill = mRawStill
        ToastUtils.show("Camera aperta")
    }

    private fun switchLayoutClick() {
        mViewBinding.takePictureModeTv.setOnClickListener {
            if (mCameraMode == CaptureMediaView.CaptureMode.MODE_CAPTURE_PIC) {
                return@setOnClickListener
            }
            mCameraMode = CaptureMediaView.CaptureMode.MODE_CAPTURE_PIC
            updateCameraModeSwitchUI()
        }
        mViewBinding.recordVideoModeTv.setOnClickListener {
            if (mCameraMode == CaptureMediaView.CaptureMode.MODE_CAPTURE_VIDEO) {
                return@setOnClickListener
            }
            mCameraMode = CaptureMediaView.CaptureMode.MODE_CAPTURE_VIDEO
            updateCameraModeSwitchUI()
        }
        updateCameraModeSwitchUI()
        showRecentMedia()
    }

    override fun getCameraView(): IAspectRatio {
        return AspectRatioTextureView(requireContext())
    }

    override fun getCameraViewContainer(): ViewGroup {
        return mViewBinding.cameraViewContainer
    }

    override fun getRootView(inflater: LayoutInflater, container: ViewGroup?): View {
        mViewBinding = FragmentDemoBinding.inflate(inflater, container, false)
        return mViewBinding.root
    }

    override fun getGravity(): Int = Gravity.CENTER

    /**
     * The video is shown full screen, so ask for a high resolution by default.
     * If the camera doesn't support it, the closest supported size is used
     * (the resolution button lets the user pick any supported size).
     */
    override fun getCameraRequest(): CameraRequest {
        val sp = context?.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
        // the resolution is remembered for each camera module (VID:PID)
        val dev = getCurrentCamera()?.getUsbDevice()
        val key = if (dev != null) "_${dev.vendorId}_${dev.productId}" else ""
        val savedWidth = sp?.getInt("res_w$key", 1920)?.takeIf { it > 0 } ?: 1920
        val savedHeight = sp?.getInt("res_h$key", 1080)?.takeIf { it > 0 } ?: 1080
        return CameraRequest.Builder()
            .setPreviewWidth(savedWidth)
            .setPreviewHeight(savedHeight)
            .setRenderMode(CameraRequest.RenderMode.OPENGL)
            .setDefaultRotateType(RotateType.ANGLE_0)
            .setAudioSource(CameraRequest.AudioSource.SOURCE_SYS_MIC)
            .setPreviewFormat(CameraRequest.PreviewFormat.FORMAT_MJPEG)
            .setAspectRatioShow(true)
            .setCaptureRawImage(false)
            .setRawPreviewData(false)
            .create()
    }

    override fun onViewClick(mode: CaptureMediaView.CaptureMode?) {
        if (! isCameraOpened()) {
            ToastUtils.show("Camera non attiva!")
            return
        }
        when (mode) {
            CaptureMediaView.CaptureMode.MODE_CAPTURE_PIC -> {
                captureImage()
            }
            else -> {
                captureVideo()
            }
        }
    }

    private fun captureAudio() {
        if (isCapturingVideoOrAudio) {
            captureAudioStop()
            return
        }
        captureAudioStart(object : ICaptureCallBack {
            override fun onBegin() {
                isCapturingVideoOrAudio = true
                mViewBinding.captureBtn.setCaptureVideoState(CaptureMediaView.CaptureVideoState.DOING)
                mViewBinding.modeSwitchLayout.visibility = View.GONE
                mViewBinding.toolbarGroup.visibility = View.GONE
                mViewBinding.albumPreviewIv.visibility = View.GONE
                mViewBinding.lensFacingBtn1.visibility = View.GONE
                mViewBinding.recTimerLayout.visibility = View.VISIBLE
                startMediaTimer()
            }

            override fun onError(error: String?) {
                ToastUtils.show(error ?: "Errore sconosciuto")
                isCapturingVideoOrAudio = false
                mViewBinding.captureBtn.setCaptureVideoState(CaptureMediaView.CaptureVideoState.UNDO)
                stopMediaTimer()
            }

            override fun onComplete(path: String?) {
                isCapturingVideoOrAudio = false
                mViewBinding.captureBtn.setCaptureVideoState(CaptureMediaView.CaptureVideoState.UNDO)
                mViewBinding.modeSwitchLayout.visibility = View.VISIBLE
                mViewBinding.toolbarGroup.visibility = View.VISIBLE
                mViewBinding.albumPreviewIv.visibility = View.VISIBLE
                mViewBinding.lensFacingBtn1.visibility = View.VISIBLE
                mViewBinding.recTimerLayout.visibility = View.GONE
                stopMediaTimer()
                ToastUtils.show(path ?: "errore")
            }

        })
    }

    private fun captureVideo() {
        if (isCapturingVideoOrAudio) {
            captureVideoStop()
            return
        }
        captureVideoStart(object : ICaptureCallBack {
            override fun onBegin() {
                isCapturingVideoOrAudio = true
                mViewBinding.captureBtn.setCaptureVideoState(CaptureMediaView.CaptureVideoState.DOING)
                mViewBinding.modeSwitchLayout.visibility = View.GONE
                mViewBinding.toolbarGroup.visibility = View.GONE
                mViewBinding.albumPreviewIv.visibility = View.GONE
                mViewBinding.lensFacingBtn1.visibility = View.GONE
                mViewBinding.recTimerLayout.visibility = View.VISIBLE
                startMediaTimer()
            }

            override fun onError(error: String?) {
                ToastUtils.show(error ?: "Errore sconosciuto")
                isCapturingVideoOrAudio = false
                mViewBinding.captureBtn.setCaptureVideoState(CaptureMediaView.CaptureVideoState.UNDO)
                stopMediaTimer()
            }

            override fun onComplete(path: String?) {
                ToastUtils.show(path ?: "")
                isCapturingVideoOrAudio = false
                mViewBinding.captureBtn.setCaptureVideoState(CaptureMediaView.CaptureVideoState.UNDO)
                mViewBinding.modeSwitchLayout.visibility = View.VISIBLE
                mViewBinding.toolbarGroup.visibility = View.VISIBLE
                mViewBinding.albumPreviewIv.visibility = View.VISIBLE
                mViewBinding.lensFacingBtn1.visibility = View.VISIBLE
                mViewBinding.recTimerLayout.visibility = View.GONE
                showRecentMedia(false)
                stopMediaTimer()
            }

        })
    }

    private fun captureImage() {
        captureImage(object : ICaptureCallBack {
            override fun onBegin() {
                mTakePictureTipView.show("", 100)
                mViewBinding.albumPreviewIv.showImageLoadProgress()
                mViewBinding.albumPreviewIv.setNewImageFlag(true)
            }

            override fun onError(error: String?) {
                ToastUtils.show(error ?: "Errore sconosciuto")
                mViewBinding.albumPreviewIv.cancelAnimation()
                mViewBinding.albumPreviewIv.setNewImageFlag(false)
            }

            override fun onComplete(path: String?) {
                showRecentMedia(true)
                mViewBinding.albumPreviewIv.setNewImageFlag(false)
            }
        })
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mMultiCameraDialog?.hide()
    }

    override fun onClick(v: View?) {
//        if (! isCameraOpened()) {
//            ToastUtils.show("Camera non attiva!")
//            return
//        }
        clickAnimation(v!!, object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator?) {
                when (v) {
                    mViewBinding.lensFacingBtn1 -> {
                        getCurrentCamera()?.let { strategy ->
                            if (strategy is CameraUVC) {
                                showUsbDevicesDialog(getDeviceList(), strategy.getUsbDevice())
                                return
                            }
                        }
                    }
                    // top bar: FILL/FIT, INFO, MENU (zoom, brightness, burst)
                    mViewBinding.powerBtn -> {
                        togglePower()
                    }
                    mViewBinding.settingsBtn -> {
                        toggleScaleMode()
                    }
                    mViewBinding.effectsBtn -> {
                        showCameraInfo()
                    }
                    mViewBinding.cameraTypeBtn -> {
                        mViewBinding.adjustPanel.visibility =
                            if (mViewBinding.adjustPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    }
                    mViewBinding.resolutionBtn -> {
                        showResolutionDialog()
                    }
                    mViewBinding.albumPreviewIv -> {
                        goToGalley()
                    }
                    // more settings
                    mMoreBindingView.multiplex, mMoreBindingView.multiplexText -> {
                        goToMultiplexActivity()
                    }
                    mMoreBindingView.contact, mMoreBindingView.contactText -> {
                        showContactDialog()
                    }
                    else -> {
                    }
                }
            }
        })
    }

    @SuppressLint("CheckResult")
    private fun showUsbDevicesDialog(usbDeviceList: MutableList<UsbDevice>?, curDevice: UsbDevice?) {
        if (usbDeviceList.isNullOrEmpty()) {
            ToastUtils.show("Impossibile leggere i dispositivi USB")
            return
        }
        val list = arrayListOf<String>()
        var selectedIndex: Int = -1
        for (index in (0 until usbDeviceList.size)) {
            val dev = usbDeviceList[index]
            val devName = if (Build.VERSION.SDK_INT >=Build.VERSION_CODES.LOLLIPOP && !dev.productName.isNullOrEmpty()) {
                "${dev.productName}(${curDevice?.deviceId})"
            } else {
                dev.deviceName
            }
            val curDevName = if (Build.VERSION.SDK_INT >=Build.VERSION_CODES.LOLLIPOP && !curDevice?.productName.isNullOrEmpty()) {
                "${curDevice!!.productName}(${curDevice.deviceId})"
            } else {
                curDevice?.deviceName
            }
            if (devName == curDevName) {
                selectedIndex = index
            }
            list.add(devName)
        }
        MaterialDialog(requireContext()).show {
            title(text = "Dispositivo USB")
            listItemsSingleChoice(
                items = list,
                initialSelection = selectedIndex
            ) { dialog, index, text ->
                if (selectedIndex == index) {
                    return@listItemsSingleChoice
                }
                switchCamera(usbDeviceList[index])
            }
        }
    }

    private fun showEffectDialog() {
        EffectListDialog(requireActivity()).apply {
            setData(mEffectDataList, object : EffectListDialog.OnEffectClickListener {
                override fun onEffectClick(effect: CameraEffect) {
                    mEffectDataList.find {it.id == effect.id}.also {
                        if (it == null) {
                            ToastUtils.show("Impossibile applicare l'effetto")
                            return@also
                        }
                        updateRenderEffect(it.classifyId, it.effect)
                        // save to sp
                        if (effect.classifyId == CameraEffect.CLASSIFY_ID_ANIMATION) {
                            KEY_ANIMATION
                        } else {
                            KEY_FILTER
                        }.also { key ->
                            MMKVUtils.set(key, effect.id)
                        }
                    }
                }
            })
            show()
        }
    }

    @SuppressLint("CheckResult")
    private fun showResolutionDialog() {
        mMoreMenu?.dismiss()
        getAllPreviewSizes().let { previewSizes ->
            if (previewSizes.isNullOrEmpty()) {
                ToastUtils.show("Impossibile leggere le risoluzioni della camera")
                return
            }
            val list = arrayListOf<String>()
            var selectedIndex: Int = -1
            for (index in (0 until previewSizes.size)) {
                val w = previewSizes[index].width
                val h = previewSizes[index].height
                getCurrentPreviewSize()?.apply {
                    if (width == w && height == h) {
                        selectedIndex = index
                    }
                }
                list.add("$w x $h")
            }
            MaterialDialog(requireContext()).show {
                title(text = "Risoluzione")
                listItemsSingleChoice(
                    items = list,
                    initialSelection = selectedIndex
                ) { dialog, index, text ->
                    if (selectedIndex == index) {
                        return@listItemsSingleChoice
                    }
                    CrashReport.note(requireContext(), "Cambio risoluzione a ${previewSizes[index].width}x${previewSizes[index].height}")
                    val dev = getCurrentCamera()?.getUsbDevice()
                    val key = if (dev != null) "_${dev.vendorId}_${dev.productId}" else ""
                    prefs.edit().putInt("res_w$key", previewSizes[index].width).putInt("res_h$key", previewSizes[index].height).apply()
                    updateResolution(previewSizes[index].width, previewSizes[index].height)
                }
            }
        }
    }

    private fun goToMultiplexActivity() {
        mMoreMenu?.dismiss()
        mMultiCameraDialog = MultiCameraDialog()
        mMultiCameraDialog?.setOnDismissListener(object : BaseBottomDialog.OnDismissListener {
            override fun onDismiss() {
                registerMultiCamera()
            }
        })
        mMultiCameraDialog?.show(childFragmentManager, "multiRoadCameras")
        unRegisterMultiCamera()
    }

    private fun showContactDialog() {
        mMoreMenu?.dismiss()
        MaterialDialog(requireContext()).show {
            title(R.string.dialog_contact_title)
            message(text = getString(R.string.dialog_contact_message, getVersionName()))
        }
    }

    private  fun getVersionName(): String? {
        context ?: return null
        val packageManager = requireContext().packageManager
        try {
            val packageInfo = packageManager?.getPackageInfo(requireContext().packageName, 0)
            return packageInfo?.versionName
        } catch (e: PackageManager.NameNotFoundException) {
            e.printStackTrace()
        }
        return null
    }

    @Volatile
    private var mLastMediaPath: String? = null

    /** Opens the last picture or video itself in the viewer; the gallery if it can't be found. */
    private fun goToGalley() {
        try {
            val uri = mLastMediaPath?.let { findMediaUri(it) }
            if (uri != null) {
                val isVideo = mLastMediaPath?.endsWith(".mp4", true) == true
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, if (isVideo) "video/*" else "image/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(this)
                }
                return
            }
            Intent(
                Intent.ACTION_VIEW,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            ).apply {
                startActivity(this)
            }
        } catch (e: Exception) {
            ToastUtils.show("Errore di apertura: ${e.localizedMessage}")
        }
    }

    private fun findMediaUri(path: String): android.net.Uri? {
        val resolver = requireContext().contentResolver
        for (base in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
            resolver.query(base, arrayOf(MediaStore.MediaColumns._ID), MediaStore.MediaColumns.DATA + "=?", arrayOf(path), null)?.use {
                if (it.moveToFirst()) {
                    return android.content.ContentUris.withAppendedId(base, it.getLong(0))
                }
            }
        }
        return null
    }


    private fun showRecentMedia(isImage: Boolean? = null) {
        lifecycleScope.launch(Dispatchers.IO) {
            context ?: return@launch
            if (! isFragmentAttached()) {
                return@launch
            }
            try {
                if (isImage != null) {
                    MediaUtils.findRecentMedia(requireContext(), isImage)
                } else {
                    MediaUtils.findRecentMedia(requireContext())
                }?.also { path ->
                    mLastMediaPath = path
                    val size = Utils.dp2px(requireContext(), 38F)
                    ImageLoaders.of(this@DemoFragment)
                        .loadAsBitmap(path, size, size, object : ILoader.OnLoadedResultListener {
                            override fun onLoadedSuccess(bitmap: Bitmap?) {
                                lifecycleScope.launch(Dispatchers.Main) {
                                    mViewBinding.albumPreviewIv.canShowImageBorder = true
                                    mViewBinding.albumPreviewIv.setImageBitmap(bitmap)
                                }
                            }

                            override fun onLoadedFailed(error: Exception?) {
                                lifecycleScope.launch(Dispatchers.Main) {
                                    mViewBinding.albumPreviewIv.cancelAnimation()
                                }
                            }
                        })
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    ToastUtils.show("${e.localizedMessage}")
                }
                Logger.e(TAG, "showRecentMedia failed", e)
            }
        }
    }

    private fun updateCameraModeSwitchUI() {
        mViewBinding.modeSwitchLayout.children.forEach { it ->
            val tabTv = it as TextView
            val isSelected = tabTv.id == mCameraModeTabMap[mCameraMode]
            val typeface = if (isSelected) Typeface.BOLD else Typeface.NORMAL
            tabTv.typeface = Typeface.defaultFromStyle(typeface)
            if (isSelected) {
                0xFFFFFFFF
            } else {
                0xFFD7DAE1
            }.also {
                tabTv.setTextColor(it.toInt())
            }
            tabTv.setShadowLayer(
                Utils.dp2px(requireContext(), 1F).toFloat(),
                0F,
                0F,
                0xBF000000.toInt()
            )

            if (isSelected) {
                R.mipmap.camera_preview_dot_blue
            } else {
                R.drawable.camera_bottom_dot_transparent
            }.also {
                TextViewCompat.setCompoundDrawablesRelativeWithIntrinsicBounds(tabTv, 0, 0, 0, it)
            }
            tabTv.compoundDrawablePadding = 1
        }
        mViewBinding.captureBtn.setCaptureViewTheme(CaptureMediaView.CaptureViewTheme.THEME_WHITE)
        val height = mViewBinding.controlPanelLayout.height
        mViewBinding.captureBtn.setCaptureMode(mCameraMode)
        if (mCameraMode == CaptureMediaView.CaptureMode.MODE_CAPTURE_PIC) {
            val translationX = ObjectAnimator.ofFloat(
                mViewBinding.controlPanelLayout,
                "translationY",
                height.toFloat(),
                0.0f
            )
            translationX.duration = 600
            translationX.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: Animator?) {
                    super.onAnimationStart(animation)
                    mViewBinding.controlPanelLayout.visibility = View.VISIBLE
                }
            })
            translationX.start()
        } else {
            val translationX = ObjectAnimator.ofFloat(
                mViewBinding.controlPanelLayout,
                "translationY",
                0.0f,
                height.toFloat()
            )
            translationX.duration = 600
            translationX.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator?) {
                    super.onAnimationEnd(animation)
                    mViewBinding.controlPanelLayout.visibility = View.INVISIBLE
                }
            })
            translationX.start()
        }
    }

    private fun clickAnimation(v: View, listener: Animator.AnimatorListener) {
        val scaleXAnim: ObjectAnimator = ObjectAnimator.ofFloat(v, "scaleX", 1.0f, 0.4f, 1.0f)
        val scaleYAnim: ObjectAnimator = ObjectAnimator.ofFloat(v, "scaleY", 1.0f, 0.4f, 1.0f)
        val alphaAnim: ObjectAnimator = ObjectAnimator.ofFloat(v, "alpha", 1.0f, 0.4f, 1.0f)
        val animatorSet = AnimatorSet()
        animatorSet.duration = 150
        animatorSet.addListener(listener)
        animatorSet.playTogether(scaleXAnim, scaleYAnim, alphaAnim)
        animatorSet.start()
    }

    private fun showMoreMenu() {
        if (mMoreMenu == null) {
            layoutInflater.inflate(R.layout.dialog_more, null).apply {
                mMoreBindingView = DialogMoreBinding.bind(this)
                mMoreBindingView.multiplex.setOnClickListener(this@DemoFragment)
                mMoreBindingView.multiplexText.setOnClickListener(this@DemoFragment)
                mMoreBindingView.contact.setOnClickListener(this@DemoFragment)
                mMoreBindingView.contactText.setOnClickListener(this@DemoFragment)
                mMoreBindingView.resolution.setOnClickListener(this@DemoFragment)
                mMoreBindingView.resolutionText.setOnClickListener(this@DemoFragment)
                mMoreBindingView.contract.setOnClickListener(this@DemoFragment)
                mMoreBindingView.contractText.setOnClickListener(this@DemoFragment)
                mMoreMenu = PopupWindow(
                    this,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    true
                ).apply {
                    isOutsideTouchable = true
                    setBackgroundDrawable(
                        ContextCompat.getDrawable(requireContext(), R.mipmap.camera_icon_one_inch_alpha)
                    )
                }
            }
        }
        try {
            mMoreMenu?.showAsDropDown(mViewBinding.settingsBtn, 0, 0, Gravity.START)
        } catch (e: Exception) {
            Logger.e(TAG, "showMoreMenu fail", e)
        }
    }

    private fun startMediaTimer() {
        val pushTask: TimerTask = object : TimerTask() {
            override fun run() {
                //秒
                mRecSeconds++
                //分
                if (mRecSeconds >= 60) {
                    mRecSeconds = 0
                    mRecMinute++
                }
                //时
                if (mRecMinute >= 60) {
                    mRecMinute = 0
                    mRecHours++
                    if (mRecHours >= 24) {
                        mRecHours = 0
                        mRecMinute = 0
                        mRecSeconds = 0
                    }
                }
                mMainHandler.sendEmptyMessage(WHAT_START_TIMER)
            }
        }
        if (mRecTimer != null) {
            stopMediaTimer()
        }
        mRecTimer = Timer()
        //执行schedule后1s后运行run，之后每隔1s运行run
        mRecTimer?.schedule(pushTask, 1000, 1000)
    }

    private fun stopMediaTimer() {
        if (mRecTimer != null) {
            mRecTimer?.cancel()
            mRecTimer = null
        }
        mRecHours = 0
        mRecMinute = 0
        mRecSeconds = 0
        mMainHandler.sendEmptyMessage(WHAT_STOP_TIMER)
    }

    private fun calculateTime(seconds: Int, minute: Int, hour: Int? = null): String {
        val mBuilder = java.lang.StringBuilder()
        //时
        if (hour != null) {
            if (hour < 10) {
                mBuilder.append("0")
                mBuilder.append(hour)
            } else {
                mBuilder.append(hour)
            }
            mBuilder.append(":")
        }
        // 分
        if (minute < 10) {
            mBuilder.append("0")
            mBuilder.append(minute)
        } else {
            mBuilder.append(minute)
        }
        //秒
        mBuilder.append(":")
        if (seconds < 10) {
            mBuilder.append("0")
            mBuilder.append(seconds)
        } else {
            mBuilder.append(seconds)
        }
        return mBuilder.toString()
    }

    companion object {
        private val BURST_STEPS = intArrayOf(1, 3, 5, 8)
        private const val TAG  = "DemoFragment"
        private const val WHAT_START_TIMER = 0x00
        private const val WHAT_STOP_TIMER = 0x01
    }
}
