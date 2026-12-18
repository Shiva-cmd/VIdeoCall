package com.videocall.ui

import android.content.Context
import android.widget.FrameLayout
import com.videocall.webrtc.WebRtcManager
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/**
 * Native Android SurfaceViewRenderer container managed by React Native.
 * Explicitly lays out the child SurfaceViewRenderer on every React Native / Fabric bounds update.
 */
class RTCVideoView(context: Context) : FrameLayout(context) {

    private val renderer = SurfaceViewRenderer(context)
    private var manager: WebRtcManager? = null
    private var streamType: String = "local"
    private var isInitialized = false
    private var attachedStreamType: String? = null

    init {
        addView(
            renderer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        renderer.setEnableHardwareScaler(true)
        renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = (right - left).coerceAtLeast(0)
        val h = (bottom - top).coerceAtLeast(0)
        renderer.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
        )
        renderer.layout(0, 0, w, h)
    }

    override fun requestLayout() {
        super.requestLayout()
        post(measureAndLayout)
    }

    private val measureAndLayout = Runnable {
        if (width > 0 && height > 0) {
            renderer.measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            renderer.layout(0, 0, width, height)
        }
    }

    fun bindManager(webRtcManager: WebRtcManager) {
        if (manager === webRtcManager && isInitialized) return
        manager = webRtcManager
        if (!isInitialized) {
            renderer.init(webRtcManager.eglBase.eglBaseContext, null)
            isInitialized = true
        }
        attachCurrentStream()
    }

    fun setStreamType(type: String) {
        if (streamType == type && attachedStreamType == type) return
        detachCurrentStream()
        streamType = type
        attachCurrentStream()
    }

    fun setMirror(mirror: Boolean) {
        renderer.setMirror(mirror)
    }

    fun setObjectFit(fit: String) {
        val scaling = if (fit == "contain") {
            RendererCommon.ScalingType.SCALE_ASPECT_FIT
        } else {
            RendererCommon.ScalingType.SCALE_ASPECT_FILL
        }
        renderer.setScalingType(scaling)
    }

    fun setZOrderMediaOverlay(overlay: Boolean) {
        renderer.setZOrderMediaOverlay(overlay)
        if (renderer.isAttachedToWindow) {
            removeView(renderer)
            addView(
                renderer,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
            )
            post(measureAndLayout)
        }
    }

    fun releaseRenderer() {
        removeCallbacks(measureAndLayout)
        detachCurrentStream()
        if (isInitialized) {
            try {
                renderer.clearImage()
                renderer.release()
            } catch (_: Exception) {
            }
            isInitialized = false
        }
        manager = null
    }

    private fun attachCurrentStream() {
        val mgr = manager ?: return
        if (!isInitialized) return
        if (attachedStreamType == streamType) return

        if (streamType == "remote") {
            mgr.registerRemoteSink(renderer)
        } else {
            mgr.registerLocalSink(renderer)
        }
        attachedStreamType = streamType
        post(measureAndLayout)
    }

    private fun detachCurrentStream() {
        val mgr = manager ?: return
        when (attachedStreamType) {
            "remote" -> mgr.unregisterRemoteSink(renderer)
            "local" -> mgr.unregisterLocalSink(renderer)
        }
        attachedStreamType = null
    }
}
