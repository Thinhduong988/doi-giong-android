package com.example.voicechanger.call

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.example.voicechanger.audio.VoiceEffect
import com.example.voicechanger.audio.VoiceEffectProcessor
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Gọi thoại VoIP trực tiếp qua Wi-Fi/LAN (UDP, không cần server).
 *
 * - Máy chủ (host): bind cổng UDP [PORT], chờ HELLO từ máy gọi.
 * - Máy gọi (call): gửi HELLO lặp lại tới IP máy chủ cho tới khi được đáp lại.
 * - Luồng gửi: mic → [VoiceEffectProcessor] → UDP (PCM 16-bit, 16 kHz, mono, 20 ms/gói).
 * - Luồng nhận: UDP → jitter buffer → AudioTrack.
 */
class UdpCallEngine(private val listener: Listener) {

    interface Listener {
        fun onStateChanged(state: State)
        fun onError(message: String)
    }

    enum class State { IDLE, WAITING, CALLING, CONNECTED }

    companion object {
        const val PORT = 50005
        const val SAMPLE_RATE = 16000
        const val FRAME_SIZE = 320 // 20 ms
        private const val HEADER_HELLO: Byte = 0
        private const val HEADER_AUDIO: Byte = 1
        private const val MAX_QUEUE_PACKETS = 8
    }

    @Volatile
    var effect: VoiceEffect = VoiceEffect.NORMAL

    @Volatile
    private var state: State = State.IDLE

    @Volatile
    private var running = false

    @Volatile
    private var peer: InetSocketAddress? = null

    private var socket: DatagramSocket? = null
    private var receiverThread: Thread? = null
    private var helloThread: Thread? = null
    private var senderThread: Thread? = null
    private var playbackThread: Thread? = null

    private val jitterQueue = ArrayBlockingQueue<ShortArray>(MAX_QUEUE_PACKETS)

    /** Máy chủ: mở cổng UDP và chờ máy khác gọi tới. */
    fun host() {
        if (running) return
        if (!startSocket(bind = true)) return
        initSession(State.WAITING)
        receiverThread = Thread({ receiveLoop(isHost = true) }, "CallReceiver").apply { start() }
    }

    /** Máy gọi: gửi HELLO lặp lại tới hostIp cho tới khi máy chủ trả lời. */
    fun call(hostIp: String) {
        if (running) return
        val address = try {
            InetAddress.getByName(hostIp)
        } catch (e: Exception) {
            listener.onError("IP không hợp lệ: $hostIp")
            return
        }
        if (!startSocket(bind = false)) return
        initSession(State.CALLING)

        val target = InetSocketAddress(address, PORT)
        receiverThread = Thread({ receiveLoop(isHost = false) }, "CallReceiver").apply { start() }
        helloThread = Thread({
            val hello = byteArrayOf(HEADER_HELLO)
            val packet = DatagramPacket(hello, hello.size, target)
            while (running && state == State.CALLING) {
                try {
                    socket?.send(packet)
                } catch (_: Exception) {
                }
                try {
                    Thread.sleep(400)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "CallHello").apply { start() }
    }

    fun stop() {
        if (!running && state == State.IDLE) return
        running = false
        setState(State.IDLE)
        try { socket?.close() } catch (_: Exception) { }
        socket = null
        peer = null
        jitterQueue.clear()
        joinQuietly(receiverThread)
        joinQuietly(helloThread)
        joinQuietly(senderThread)
        joinQuietly(playbackThread)
        receiverThread = null
        helloThread = null
        senderThread = null
        playbackThread = null
    }

    private fun joinQuietly(thread: Thread?) {
        try {
            thread?.join(500)
        } catch (_: InterruptedException) {
        }
    }

    private fun startSocket(bind: Boolean): Boolean {
        return try {
            socket = if (bind) DatagramSocket(PORT) else DatagramSocket()
            true
        } catch (e: Exception) {
            listener.onError("Không mở được cổng UDP $PORT: ${e.message}")
            false
        }
    }

    private fun initSession(initialState: State) {
        peer = null
        jitterQueue.clear()
        running = true
        setState(initialState)
    }

    private fun setState(newState: State) {
        state = newState
        listener.onStateChanged(newState)
    }

    private fun receiveLoop(isHost: Boolean) {
        val buffer = ByteArray(2048)
        val packet = DatagramPacket(buffer, buffer.size)
        while (running) {
            try {
                socket?.receive(packet)
            } catch (e: SocketException) {
                break // socket đã bị đóng
            } catch (e: IOException) {
                if (!running) break
                continue
            }
            val length = packet.length
            if (length < 1) continue
            val sender = InetSocketAddress(packet.address, packet.port)
            val currentPeer = peer

            when (buffer[0]) {
                HEADER_HELLO -> {
                    if (currentPeer == null) {
                        peer = sender
                        if (isHost) sendHello(sender)
                        becomeConnected()
                    } else if (currentPeer == sender) {
                        // Client lặp HELLO tới khi nhận được trả lời
                        if (isHost) sendHello(sender)
                        if (state != State.CONNECTED) becomeConnected()
                    }
                }

                HEADER_AUDIO -> {
                    if (length <= 1) continue
                    if (currentPeer == null) {
                        // Client nhận gói audio của host trước khi kịp nhận HELLO
                        peer = sender
                        becomeConnected()
                    } else if (currentPeer != sender) {
                        continue
                    }
                    enqueueAudio(buffer, length)
                }
            }
        }
    }

    private fun enqueueAudio(buffer: ByteArray, length: Int) {
        val sampleCount = (length - 1) / 2
        val samples = ShortArray(sampleCount)
        var pos = 1
        for (i in 0 until sampleCount) {
            val lo = buffer[pos].toInt() and 0xFF
            val hi = buffer[pos + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort()
            pos += 2
        }
        if (jitterQueue.remainingCapacity() == 0) jitterQueue.poll()
        jitterQueue.offer(samples)
    }

    private fun becomeConnected() {
        if (state == State.CONNECTED) return
        setState(State.CONNECTED)
        startPlayback()
        startSender()
    }

    private fun sendHello(target: InetSocketAddress) {
        val hello = byteArrayOf(HEADER_HELLO)
        val packet = DatagramPacket(hello, hello.size, target)
        try {
            socket?.send(packet)
        } catch (_: Exception) {
        }
    }

    private fun startSender() {
        if (senderThread != null) return
        senderThread = Thread({ sendLoop() }, "CallSender").apply { start() }
    }

    private fun sendLoop() {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = max(minBuffer, FRAME_SIZE * 2 * 8)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (e: Exception) {
            if (running) listener.onError("Không tạo được AudioRecord: ${e.message}")
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            if (running) listener.onError("Micro không khả dụng")
            return
        }

        val processor = VoiceEffectProcessor(SAMPLE_RATE)
        val input = ShortArray(FRAME_SIZE)
        val output = ShortArray(FRAME_SIZE)
        val packetBytes = ByteArray(1 + FRAME_SIZE * 2)
        packetBytes[0] = HEADER_AUDIO

        try {
            record.startRecording()
            while (running) {
                val read = record.read(input, 0, FRAME_SIZE)
                if (read <= 0) continue
                processor.process(effect, input, output, read)

                var pos = 1
                for (i in 0 until read) {
                    val s = output[i].toInt()
                    packetBytes[pos++] = (s and 0xFF).toByte()
                    packetBytes[pos++] = ((s shr 8) and 0xFF).toByte()
                }
                val target = peer ?: continue
                try {
                    socket?.send(DatagramPacket(packetBytes, pos, target))
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            if (running) listener.onError("Lỗi micro: ${e.message}")
        } finally {
            try { record.stop() } catch (_: Exception) { }
            record.release()
        }
    }

    private fun startPlayback() {
        if (playbackThread != null) return
        playbackThread = Thread({ playbackLoop() }, "CallPlayback").apply { start() }
    }

    private fun playbackLoop() {
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = max(minBuffer, FRAME_SIZE * 2 * 8)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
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

        try {
            track.play()
            while (running) {
                val chunk = jitterQueue.poll(120, TimeUnit.MILLISECONDS) ?: continue
                track.write(chunk, 0, chunk.size)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (running) listener.onError("Lỗi phát âm thanh: ${e.message}")
        } finally {
            try { track.stop() } catch (_: Exception) { }
            track.release()
        }
    }
}
