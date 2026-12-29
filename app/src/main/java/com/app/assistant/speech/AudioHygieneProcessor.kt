package com.app.assistant.speech

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AudioHygieneProcessor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val isHandsFree: Boolean,
    private val useVoiceCommunicationRouting: Boolean = true,
    private val onError: ((String) -> Unit)? = null,
    private val onSamplesReady: (FloatArray) -> Unit
) {
    private val audioRoutingHelper = AudioRoutingHelper(context)
    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var gainControl: AutomaticGainControl? = null

    @Volatile
    private var isRecording = false

    fun start(): Boolean {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "RECORD_AUDIO permission not granted")
            onError?.invoke("Microphone permission is required.")
            return false
        }

        try {
            if (useVoiceCommunicationRouting) {
                setupAudioRouting()
            }

            val sampleRate = 16000
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            if (minBufferSize <= 0) {
                val msg = "Audio hardware rejected 16 kHz mono capture configuration."
                com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", msg)
                if (useVoiceCommunicationRouting) stopRouting()
                onError?.invoke(msg)
                return false
            }
            val bufferSize = maxOf(minBufferSize * 2, 2048)

            val audioSource = if (useVoiceCommunicationRouting) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }

            val record = AudioRecord(
                audioSource,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                val msg = "Failed to initialize microphone. Another app may be using it."
                com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", msg)
                try {
                    record.release()
                } catch (_: Exception) {
                }
                if (useVoiceCommunicationRouting) stopRouting()
                onError?.invoke(msg)
                return false
            }

            audioRecord = record

            // Explicitly enable system audio effects on the audio session
            val sessionId = record.audioSessionId
            enableSystemAudioEffects(sessionId)

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                val msg = "Microphone failed to enter recording state."
                com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", msg)
                cleanResources()
                onError?.invoke(msg)
                return false
            }
            isRecording = true

            recordingJob = scope.launch(Dispatchers.IO) {
                val buffer = ShortArray(512)
                while (isRecording) {
                    val read = record.read(buffer, 0, buffer.size)
                    when {
                        read > 0 -> {
                            // Convert Short samples to Float samples in range [-1.0, 1.0]
                            val floatSamples = FloatArray(read) { buffer[it] / 32768.0f }
                            onSamplesReady(floatSamples)
                        }
                        read == AudioRecord.ERROR_INVALID_OPERATION ||
                            read == AudioRecord.ERROR_BAD_VALUE ||
                            read == AudioRecord.ERROR_DEAD_OBJECT -> {
                            val msg = when (read) {
                                AudioRecord.ERROR_DEAD_OBJECT -> "Microphone stream disconnected."
                                AudioRecord.ERROR_INVALID_OPERATION -> "Microphone read invalid operation."
                                else -> "Microphone read error (code $read)."
                            }
                            com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", msg)
                            isRecording = false
                            onError?.invoke(msg)
                            break
                        }
                    }
                }
            }

            com.app.assistant.common.RedactingLogger.i("AudioHygieneProcessor", "Audio recording started successfully.")
            return true

        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "Error starting audio recording", e)
            cleanResources()
            onError?.invoke("Unable to start microphone: ${e.message ?: "unknown error"}")
            return false
        }
    }

    fun stop() {
        com.app.assistant.common.RedactingLogger.i("AudioHygieneProcessor", "Stopping audio recording.")
        isRecording = false
        recordingJob?.cancel()
        recordingJob = null
        cleanResources()
    }

    private fun setupAudioRouting() {
        audioRoutingHelper.activate(preferSpeakerphone = isHandsFree)
    }

    private fun stopRouting() {
        audioRoutingHelper.release()
    }

    private fun enableSystemAudioEffects(audioSessionId: Int) {
        // Acoustic Echo Cancellation
        if (AcousticEchoCanceler.isAvailable()) {
            try {
                echoCanceler = AcousticEchoCanceler.create(audioSessionId)?.apply {
                    enabled = true
                    com.app.assistant.common.RedactingLogger.d("AudioHygieneProcessor", "System AcousticEchoCanceler enabled on session $audioSessionId")
                }
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "Failed to create AcousticEchoCanceler", e)
            }
        } else {
            com.app.assistant.common.RedactingLogger.w("AudioHygieneProcessor", "System AcousticEchoCanceler is not available on this device")
        }

        // Noise Suppression
        if (NoiseSuppressor.isAvailable()) {
            try {
                noiseSuppressor = NoiseSuppressor.create(audioSessionId)?.apply {
                    enabled = true
                    com.app.assistant.common.RedactingLogger.d("AudioHygieneProcessor", "System NoiseSuppressor enabled on session $audioSessionId")
                }
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "Failed to create NoiseSuppressor", e)
            }
        } else {
            com.app.assistant.common.RedactingLogger.w("AudioHygieneProcessor", "System NoiseSuppressor is not available on this device")
        }

        // Automatic Gain Control
        if (AutomaticGainControl.isAvailable()) {
            try {
                gainControl = AutomaticGainControl.create(audioSessionId)?.apply {
                    enabled = true
                    com.app.assistant.common.RedactingLogger.d("AudioHygieneProcessor", "System AutomaticGainControl enabled on session $audioSessionId")
                }
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "Failed to create AutomaticGainControl", e)
            }
        } else {
            com.app.assistant.common.RedactingLogger.w("AudioHygieneProcessor", "System AutomaticGainControl is not available on this device")
        }
    }

    private fun cleanResources() {
        try {
            audioRecord?.apply {
                if (state == AudioRecord.STATE_INITIALIZED) {
                    try {
                        stop()
                    } catch (e: Exception) {
                        com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "Error stopping AudioRecord", e)
                    }
                }
                release()
            }
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("AudioHygieneProcessor", "Error releasing AudioRecord", e)
        } finally {
            audioRecord = null
        }

        echoCanceler?.release()
        echoCanceler = null
        noiseSuppressor?.release()
        noiseSuppressor = null
        gainControl?.release()
        gainControl = null

        if (useVoiceCommunicationRouting) {
            stopRouting()
        }
    }
}
