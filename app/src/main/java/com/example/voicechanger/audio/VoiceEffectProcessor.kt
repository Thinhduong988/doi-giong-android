package com.example.voicechanger.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Xử lý chuỗi mẫu PCM 16-bit đơn kênh, áp dụng hiệu ứng đổi giọng theo thời gian thực.
 * Không phụ thuộc thư viện ngoài, chạy hoàn toàn trên CPU.
 */
class VoiceEffectProcessor(private val sampleRate: Int) {

    private val pitchShifter = GranularPitchShifter()
    private val echo = EchoEffect(sampleRate)

    // Ring modulation (robot / alien)
    private var ringPhase = 0.0
    private val ringPhaseStep = 2.0 * PI / sampleRate

    // Bộ lọc đơn cực cho hiệu ứng radio
    private val hpAlpha: Float
    private val lpAlpha: Float
    private var hpPrevX = 0f
    private var hpPrevY = 0f
    private var lpY = 0f

    init {
        // High-pass ~600 Hz, low-pass ~2.6 kHz
        val rcHp = 1f / (2f * PI.toFloat() * 600f)
        val dt = 1f / sampleRate
        hpAlpha = rcHp / (rcHp + dt)

        val rcLp = 1f / (2f * PI.toFloat() * 2600f)
        lpAlpha = dt / (rcLp + dt)
    }

    fun process(effect: VoiceEffect, input: ShortArray, output: ShortArray, count: Int) {
        for (i in 0 until count) {
            val x = input[i] / 32768f

            // Luôn chạy pitch shifter để trạng thái liền mạch khi đổi hiệu ứng
            pitchShifter.ratio = pitchRatioFor(effect)
            val shifted = pitchShifter.process(x)

            val dry = x
            var y: Float = when (effect) {
                VoiceEffect.NORMAL -> dry
                VoiceEffect.CHIPMUNK -> shifted
                VoiceEffect.DEEP -> shifted
                VoiceEffect.ROBOT -> ringModulate(dry, 85.0)
                VoiceEffect.ECHO -> echo.process(dry)
                VoiceEffect.RADIO -> radio(dry)
                VoiceEffect.ALIEN -> ringModulate(shifted, 42.0)
            }

            // Giới hạn biên độ tránh méo tiếng
            y = y.coerceIn(-1f, 1f)
            output[i] = (y * 32767f).toInt().toShort()
        }
    }

    private fun pitchRatioFor(effect: VoiceEffect): Float = when (effect) {
        VoiceEffect.CHIPMUNK -> 1.45f
        VoiceEffect.DEEP -> 0.72f
        VoiceEffect.ALIEN -> 1.35f
        else -> 1.0f
    }

    private fun ringModulate(x: Float, frequency: Double): Float {
        ringPhase += ringPhaseStep * frequency
        if (ringPhase > 2.0 * PI) ringPhase -= 2.0 * PI
        return sin(ringPhase).toFloat() * x * 1.8f
    }

    private fun radio(x: Float): Float {
        // High-pass
        val hp = hpAlpha * (hpPrevY + x - hpPrevX)
        hpPrevX = x
        hpPrevY = hp
        // Low-pass
        lpY += lpAlpha * (hp - lpY)
        // Khuếch đại + soft clip
        return tanh(lpY * 3.5f)
    }
}

/**
 * Đổi cao độ giọng bằng granular synthesis (overlap-add, cửa sổ Hann, 50% chồng lấp).
 * - ratio > 1: giọng cao hơn
 * - ratio < 1: giọng trầm hơn
 * Độ trễ cố định ~grainSize mẫu (64 ms ở 16 kHz).
 */
private class GranularPitchShifter {

    private class Grain(val startInput: Long, val ratio: Float) {
        var age: Int = 0
    }

    private val grainSize = 1024
    private val hop = grainSize / 2
    private val bufferSize = 8192 // lũy thừa của 2
    private val buffer = FloatArray(bufferSize)
    private var writeIndex = 0
    private var inputCount = 0L
    private var outputCount = 0L
    private val grains = ArrayList<Grain>(2)

    var ratio: Float = 1f

    fun process(input: Float): Float {
        buffer[writeIndex] = input
        writeIndex = (writeIndex + 1) and (bufferSize - 1)
        inputCount++

        if (outputCount % hop == 0L) {
            val start = inputCount - grainSize
            if (start >= 0) {
                grains.add(Grain(start, ratio))
            }
        }

        var sum = 0f
        var i = 0
        while (i < grains.size) {
            val g = grains[i]
            if (g.age >= grainSize) {
                grains.removeAt(i)
                continue
            }
            val pos = g.startInput + g.age * g.ratio
            val sample = readInterpolated(pos)
            val window = 0.5f * (1f - cos(2f * PI.toFloat() * g.age / grainSize))
            sum += sample * window
            g.age++
            i++
        }

        outputCount++
        return sum
    }

    private fun readInterpolated(absolutePos: Float): Float {
        val idx = floor(absolutePos)
        val frac = absolutePos - idx
        val i0 = (idx.toLong() and (bufferSize - 1).toLong()).toInt()
        val i1 = (i0 + 1) and (bufferSize - 1)
        return buffer[i0] * (1f - frac) + buffer[i1] * frac
    }
}

/** Hiệu ứng vang đơn giản: delay line + hồi tiếp. */
private class EchoEffect(sampleRate: Int) {
    private val buffer = FloatArray((sampleRate * 0.28f).toInt().coerceAtLeast(1))
    private var index = 0

    fun process(input: Float): Float {
        val delayed = buffer[index]
        buffer[index] = input + delayed * 0.35f
        index = (index + 1) % buffer.size
        return input + delayed * 0.5f
    }
}
