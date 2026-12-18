package com.videocall.ui

import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp
import com.videocall.VideoCallModule

class RTCVideoViewManager : SimpleViewManager<RTCVideoView>() {

    override fun getName(): String = REACT_CLASS

    override fun createViewInstance(reactContext: ThemedReactContext): RTCVideoView {
        val view = RTCVideoView(reactContext)
        val manager = VideoCallModule.activeWebRtcManager
            ?: reactContext.getNativeModule(VideoCallModule::class.java)?.let { VideoCallModule.activeWebRtcManager }
        manager?.let { view.bindManager(it) }
        return view
    }

    override fun onDropViewInstance(view: RTCVideoView) {
        super.onDropViewInstance(view)
        view.releaseRenderer()
    }

    @ReactProp(name = "streamType")
    fun setStreamType(view: RTCVideoView, streamType: String?) {
        VideoCallModule.activeWebRtcManager?.let { manager ->
            view.bindManager(manager)
        }
        view.setStreamType(streamType ?: "local")
    }

    @ReactProp(name = "mirror", defaultBoolean = false)
    fun setMirror(view: RTCVideoView, mirror: Boolean) {
        view.setMirror(mirror)
    }

    @ReactProp(name = "objectFit")
    fun setObjectFit(view: RTCVideoView, objectFit: String?) {
        view.setObjectFit(objectFit ?: "cover")
    }

    @ReactProp(name = "zOrderMediaOverlay", defaultBoolean = false)
    fun setZOrderMediaOverlay(view: RTCVideoView, overlay: Boolean) {
        view.setZOrderMediaOverlay(overlay)
    }

    companion object {
        const val REACT_CLASS = "RTCVideoView"
    }
}
