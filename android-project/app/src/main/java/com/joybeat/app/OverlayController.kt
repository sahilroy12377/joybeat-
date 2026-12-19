package com.joybeat.app

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat

data class OverlayData(
    val device: DeviceConfig,
    val isConnected: Boolean,
    val isTestPreview: Boolean,
    val sessionDurationMs: Long,
    val todayDurationMs: Long,
    val currentVolumePct: Int,
    val avgVolumePct: Int,
    val maxVolumePct: Int,
    val disconnectCount: Int,
    val batteryPct: Int?,
    val hasMic: Boolean,
    val isUnknown: Boolean = false,
    val lastRssiDbm: Int? = null,
    val proximityTrend: String = SignalAnalyzer.TREND_UNAVAILABLE,
    val disconnectReasonProxy: String = SignalAnalyzer.REASON_UNKNOWN
)

/**
 * True system-wide overlay attached directly to WindowManager with TYPE_APPLICATION_OVERLAY.
 * Uses the exact same white rounded card UI for Connected, Disconnected, and Unknown states.
 */
class OverlayController(context: Context) {

    private val appContext = context.applicationContext
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var activeBitmap: Bitmap? = null
    private var activeAnimatable: Animatable? = null
    private var progressAnimator: ObjectAnimator? = null
    private var isVisible = false

    private val dismissRunnable = Runnable { hide() }

    fun show(data: OverlayData) {
        if (!Settings.canDrawOverlays(appContext)) return
        mainHandler.post { showOnMain(data) }
    }

    fun hide() {
        mainHandler.post { hideOnMain() }
    }

    private fun showOnMain(data: OverlayData) {
        hideOnMain()

        val root = LayoutInflater.from(appContext)
            .inflate(R.layout.view_device_overlay, null, false)

        val card = root.findViewById<View>(R.id.overlayCard)
        val tvBadge = root.findViewById<TextView>(R.id.tvOverlayStateBadge)
        val tvName = root.findViewById<TextView>(R.id.tvOverlayDeviceName)
        val tvMeta = root.findViewById<TextView>(R.id.tvOverlayDeviceMeta)
        val ivCutout = root.findViewById<ImageView>(R.id.ivOverlayDeviceCutout)
        val tvLine1 = root.findViewById<TextView>(R.id.tvOverlayLine1)
        val tvLine2 = root.findViewById<TextView>(R.id.tvOverlayLine2)
        val tvLine3 = root.findViewById<TextView>(R.id.tvOverlayLine3)
        val pbSignal = root.findViewById<ProgressBar>(R.id.pbOverlaySignal)
        val progress = root.findViewById<View>(R.id.viewOverlayProgress)

        val sessionText = AudioLogDb.formatDuration(data.sessionDurationMs)
        val todayText = AudioLogDb.formatDuration(data.todayDurationMs)
        val isBt = data.device.connectionType == AudioLogDb.CONN_BLUETOOTH

        if (isBt && data.lastRssiDbm != null) {
            pbSignal.visibility = View.VISIBLE
            pbSignal.progress = SignalAnalyzer.scoreFromRssi(data.lastRssiDbm)
        } else {
            pbSignal.visibility = View.GONE
            pbSignal.progress = 0
        }

        if (data.isUnknown) {
            tvBadge.text = appContext.getString(R.string.unknown_device_badge)
            tvBadge.setBackgroundResource(R.drawable.bg_badge_unknown)
            tvBadge.setTextColor(ContextCompat.getColor(appContext, R.color.status_unknown))

            tvName.text = data.device.displayName
            tvMeta.text = if (data.isConnected) {
                "Unrecognized Bluetooth device"
            } else {
                "Unrecognized device · Disconnected"
            }

            // Use AnimatedVectorDrawable directly; never pass vector XML to BitmapFactory.
            ivCutout.setImageResource(R.drawable.ic_device_unknown_animated)
            activeAnimatable = (ivCutout.drawable as? Animatable)?.also { it.start() }
            ivCutout.contentDescription = appContext.getString(R.string.unknown_device_badge)
            ivCutout.setOnTouchListener { _, _ -> false }

            tvLine1.text = appContext.getString(R.string.unknown_device_message)
            tvLine1.setTextColor(ContextCompat.getColor(appContext, R.color.status_unknown))

            tvLine2.text = if (data.isConnected) {
                SignalAnalyzer.formatSignalWithTrend(data.lastRssiDbm, data.proximityTrend)
            } else {
                SignalAnalyzer.formatDropReasonLabel(data.disconnectReasonProxy)
            }
            tvLine2.setTextColor(ContextCompat.getColor(appContext, R.color.text_primary))

            tvLine3.text = if (data.isConnected) {
                "Not saved to your 3 known devices"
            } else {
                "Session $sessionText · Not saved to known devices"
            }
            tvLine3.setTextColor(ContextCompat.getColor(appContext, R.color.text_secondary))
        } else {
            if (data.isConnected) {
                tvBadge.text = if (data.isTestPreview) "[TEST] Connected" else "Connected"
                tvBadge.setBackgroundResource(R.drawable.bg_badge_connected)
                tvBadge.setTextColor(ContextCompat.getColor(appContext, R.color.accent_teal))
            } else {
                tvBadge.text = "Disconnected"
                tvBadge.setBackgroundResource(R.drawable.bg_badge_disconnected)
                tvBadge.setTextColor(ContextCompat.getColor(appContext, R.color.text_secondary))
            }

            tvName.text = data.device.displayName
            tvMeta.text = if (!isBt) {
                if (data.hasMic) "Wired headset · Mic ready" else "Wired headset"
            } else {
                "Bluetooth"
            }

            // Load vector drawables directly; decode PNG cutouts with ARGB_8888 to keep alpha.
            if (data.device.drawableFileName.endsWith(".xml", ignoreCase = true)) {
                ivCutout.setImageResource(data.device.drawableResId)
            } else {
                val bitmap = decodeAlphaCutout(data.device.drawableResId, 480)
                if (bitmap != null) {
                    activeBitmap = bitmap
                    ivCutout.setImageBitmap(bitmap)
                } else {
                    ivCutout.setImageResource(data.device.drawableResId)
                }
            }
            ivCutout.contentDescription = data.device.displayName
            ivCutout.setOnTouchListener { _, _ -> false }

            tvLine1.setTextColor(ContextCompat.getColor(appContext, R.color.text_primary))
            tvLine3.setTextColor(ContextCompat.getColor(appContext, R.color.text_secondary))

            if (data.isConnected) {
                tvLine1.text = "Active $sessionText · Today $todayText"

                val highVol = data.currentVolumePct >= AudioLogDb.HIGH_VOLUME_THRESHOLD_PCT
                val avgSuffix = if (data.avgVolumePct > 0) " (avg ${data.avgVolumePct}%)" else ""
                tvLine2.text = if (highVol) {
                    "Volume ${data.currentVolumePct}%$avgSuffix · High volume"
                } else {
                    "Volume ${data.currentVolumePct}%$avgSuffix"
                }
                tvLine2.setTextColor(
                    ContextCompat.getColor(
                        appContext,
                        if (highVol) R.color.status_warn else R.color.text_primary
                    )
                )

                tvLine3.text = if (!isBt) {
                    SignalAnalyzer.WIRED_NO_RF_LABEL
                } else {
                    val batteryText = data.batteryPct?.let { "Battery: $it%" }
                        ?: appContext.getString(R.string.battery_not_available)
                    val signalText = SignalAnalyzer.formatSignalWithTrend(
                        data.lastRssiDbm,
                        data.proximityTrend
                    )
                    "$batteryText · $signalText"
                }
            } else {
                tvLine1.text = "Session $sessionText · Today $todayText"

                val maxHigh = data.maxVolumePct >= AudioLogDb.HIGH_VOLUME_THRESHOLD_PCT
                tvLine2.text = if (maxHigh) {
                    "Avg ${data.avgVolumePct}% · Max ${data.maxVolumePct}% · High volume"
                } else {
                    "Avg ${data.avgVolumePct}% · Max ${data.maxVolumePct}%"
                }
                tvLine2.setTextColor(
                    ContextCompat.getColor(
                        appContext,
                        if (maxHigh) R.color.status_warn else R.color.text_primary
                    )
                )

                tvLine3.text = if (isBt) {
                    val dropLabel = SignalAnalyzer.formatDropReasonLabel(data.disconnectReasonProxy)
                    "Disconnects: ${data.disconnectCount} · $dropLabel"
                } else {
                    "Disconnects: ${data.disconnectCount} · ${SignalAnalyzer.WIRED_NO_RF_LABEL}"
                }
            }
        }

        // Tap anywhere (backdrop or card) to close immediately
        val dismissClick = View.OnClickListener { hide() }
        root.setOnClickListener(dismissClick)
        card.setOnClickListener(dismissClick)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
        }

        try {
            windowManager.addView(root, params)
            rootView = root
            isVisible = true

            val popInAnim = AnimationUtils.loadAnimation(appContext, R.anim.overlay_pop_in)
            popInAnim.setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation?) = Unit
                override fun onAnimationRepeat(animation: Animation?) = Unit
                override fun onAnimationEnd(animation: Animation?) {
                    if (!isVisible || rootView == null) return
                    val floatAnim = AnimationUtils.loadAnimation(appContext, R.anim.overlay_float)
                    ivCutout.startAnimation(floatAnim)
                }
            })
            card.startAnimation(popInAnim)

            if (data.isUnknown) {
                val unknownPop = AnimationUtils.loadAnimation(appContext, R.anim.unknown_alert_pop)
                ivCutout.startAnimation(unknownPop)
            }

            progress.scaleX = 1f
            progressAnimator = ObjectAnimator.ofFloat(progress, View.SCALE_X, 1f, 0f).apply {
                duration = AUTO_DISMISS_MS
                interpolator = LinearInterpolator()
                start()
            }

            mainHandler.postDelayed(dismissRunnable, AUTO_DISMISS_MS)
        } catch (_: Exception) {
            hideOnMain()
        }
    }

    private fun hideOnMain() {
        mainHandler.removeCallbacks(dismissRunnable)
        progressAnimator?.cancel()
        progressAnimator = null

        activeAnimatable?.let {
            try {
                it.stop()
            } catch (_: Exception) {
                // Safe guard
            }
        }
        activeAnimatable = null

        val view = rootView
        rootView = null
        isVisible = false

        if (view != null) {
            view.findViewById<ImageView>(R.id.ivOverlayDeviceCutout)?.apply {
                clearAnimation()
                setImageDrawable(null)
            }
            view.findViewById<View>(R.id.overlayCard)?.clearAnimation()
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
                // Already detached
            }
        }

        activeBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        activeBitmap = null
    }

    private fun decodeAlphaCutout(resId: Int, maxPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(appContext.resources, resId, bounds)
            var sample = 1
            while (bounds.outHeight / sample > maxPx || bounds.outWidth / sample > maxPx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(appContext.resources, resId, opts)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val AUTO_DISMISS_MS = 6000L
    }
}
