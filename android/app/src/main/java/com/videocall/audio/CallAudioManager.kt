package com.videocall.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Manages Android audio routing (MODE_IN_COMMUNICATION, speakerphone / communication device)
 * and audio focus interruptions.
 */
class CallAudioManager(
    context: Context,
    private val onInterruptionChanged: (interrupted: Boolean, reason: String) -> Unit,
) {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var savedAudioMode: Int = AudioManager.MODE_NORMAL
    private var savedSpeakerphoneOn: Boolean = false
    private var isActive = false
    private var focusRequest: AudioFocusRequest? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                onInterruptionChanged(true, "Audio focus lost to another app")
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                onInterruptionChanged(true, "Incoming system audio or phone call interruption")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                onInterruptionChanged(false, "Audio focus restored")
            }
        }
    }

    fun start(speakerOn: Boolean = true) {
        if (!isActive) {
            savedAudioMode = audioManager.mode
            @Suppress("DEPRECATION")
            savedSpeakerphoneOn = audioManager.isSpeakerphoneOn
            isActive = true
        }

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        setSpeakerphoneOn(speakerOn)
        requestAudioFocus()
    }

    fun setSpeakerphoneOn(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val targetType = if (enabled) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                val devices = audioManager.availableCommunicationDevices
                val target = devices.firstOrNull { it.type == targetType }
                if (target != null) {
                    audioManager.setCommunicationDevice(target)
                } else if (!enabled) {
                    audioManager.clearCommunicationDevice()
                }
            } catch (_: Exception) {
            }
        }
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = enabled
    }

    fun isSpeakerphoneOn(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val current = audioManager.communicationDevice
            if (current != null) {
                return current.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
        }
        @Suppress("DEPRECATION")
        return audioManager.isSpeakerphoneOn
    }

    fun stop() {
        if (!isActive) return
        abandonAudioFocus()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
            audioManager.mode = savedAudioMode
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = savedSpeakerphoneOn
        } catch (_: Exception) {
        }
        isActive = false
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_VOICE_CALL,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            )
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req ->
                audioManager.abandonAudioFocusRequest(req)
            }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
    }
}
