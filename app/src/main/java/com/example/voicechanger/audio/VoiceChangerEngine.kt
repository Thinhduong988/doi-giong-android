package com.example.voicechanger.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlin.math.max

/**
 * Luồng thu micro → xử lý hiệu ứng → phát ra loa/tai nghe theo thời gian thực.
 */
class VoiceChangerEngine {

    companion object {
        const val SAMPLE_RATE = 16000
        const val FRAME_SIZE = 320 // 20 ms
    }

    @Volatile
    var effect: VoiceEffect = VoiceEffect.NORMAL

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    private var lastError: String? = null

    private var worker: Thread? = null

    fun start() {
        if (isRunning) return
        lastError = null
        isRunning = true
        worker = Thread({ runLoop() }, "VoiceChangerAudio").apply { start() }
    }

    fun stop() {
        isRunning = false
        worker?.join(1500)
        worker = null
    }

    fun consumeError(): String? {
        val e = lastError
        lastError = null
        return e
    }

    private fun runLoop() {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = max(minBuffer, FRAME_SIZE * 2 * 8)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (e: Exception) {
            fail("Không tạo được AudioRecord: ${e.message}")
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            fail("Micro không khả dụng")
            return
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val processor = VoiceEffectProcessor(SAMPLE_RATE)
        val input = ShortArray(FRAME_SIZE)
        val output = ShortArray(FRAME_SIZE)

        try {
            record.startRecording()
            track.play()
            while (isRunning) {
                val read = record.read(input, 0, FRAME_SIZE)
                if (read <= 0) continue
                processor.process(effect, input, output, read)
                track.write(output, 0, read)
            }
        } catch (e: Exception) {
            fail("Lỗi phát âm thanh: ${e.message}")
        } finally {
            try { record.stop() } catch (_: Exception) { }
            record.release()
            try { track.stop() } catch (_: Exception) { }
            track.release()
            isRunning = false
        }
    }

    private fun fail(message: String) {
        lastError = message
        isRunning = false
    }
}
