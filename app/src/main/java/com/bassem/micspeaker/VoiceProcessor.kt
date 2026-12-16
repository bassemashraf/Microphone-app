package com.bassem.micspeaker

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Real-time voice effects, one sample at a time. All DSP is written here,
 * no libraries.
 */
class VoiceProcessor(private val sampleRate: Int) {

    // ---- echo ----
    private val echoBuf = FloatArray(sampleRate)           // 1 s max
    private var echoPos = 0
    private val echoDelay = (sampleRate * 0.28f).toInt()

    // ---- pitch shifter (two crossfaded delay taps) ----
    private val pSize = 8192
    private val pMask = pSize - 1
    private val pBuf = FloatArray(pSize)
    private var pW = 0
    private var pD = 0f
    private val pWin = (sampleRate * 0.045f)                // ~45 ms window

    // ---- oscillators ----
    private var ringPhase = 0.0
    private var lfoPhase = 0.0

    // ---- gate / mute smoothing ----
    private var env = 0f
    private var gateGain = 1f
    private var muteGain = 1f
    private val muteStep = 1f / (sampleRate * 0.015f)       // 15 ms fade, no clicks

    private var lastEffect = VoiceEffect.NORMAL

    fun process(buf: FloatArray, n: Int, effect: VoiceEffect, gain: Float, muted: Boolean, gate: Boolean) {
        if (effect != lastEffect) {
            echoBuf.fill(0f); pBuf.fill(0f); pD = 0f
            lastEffect = effect
        }
        val gateOpen = 0.012f
        val release = 0.9995f
        for (i in 0 until n) {
            var x = buf[i]

            // Noise gate: cuts background hiss between words, which also helps against howling.
            if (gate) {
                val a = abs(x)
                env = if (a > env) a else env * release
                val target = if (env > gateOpen) 1f else 0f
                gateGain += (target - gateGain) * (if (target > gateGain) 0.02f else 0.0008f)
                x *= gateGain
            }

            // Mute with a short fade.
            if (muted) { if (muteGain > 0f) muteGain = (muteGain - muteStep).coerceAtLeast(0f) }
            else { if (muteGain < 1f) muteGain = (muteGain + muteStep).coerceAtMost(1f) }
            x *= muteGain * gain

            val y = when (effect) {
                VoiceEffect.NORMAL -> x
                VoiceEffect.ECHO -> echo(x)
                VoiceEffect.ROBOT -> robot(x)
                VoiceEffect.CHIPMUNK -> pitch(x, 1.7f)
                VoiceEffect.DEEP -> pitch(x, 0.68f)
                VoiceEffect.ALIEN -> alien(x)
            }
            buf[i] = limit(y)
        }
    }

    private fun echo(x: Float): Float {
        var r = echoPos - echoDelay
        if (r < 0) r += echoBuf.size
        val d = echoBuf[r]
        echoBuf[echoPos] = x + 0.45f * d
        echoPos++
        if (echoPos >= echoBuf.size) echoPos = 0
        return x + 0.6f * d
    }

    private fun robot(x: Float): Float {
        // Ring modulation at a low buzz frequency = classic robot voice.
        ringPhase += 2.0 * PI * 60.0 / sampleRate
        if (ringPhase > 2.0 * PI) ringPhase -= 2.0 * PI
        return (x * sin(ringPhase) * 1.6).toFloat()
    }

    private fun alien(x: Float): Float {
        // Wobbly high pitch.
        lfoPhase += 2.0 * PI * 5.5 / sampleRate
        if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI
        val ratio = 1.35f + 0.18f * sin(lfoPhase).toFloat()
        return pitch(x, ratio)
    }

    private fun pitch(x: Float, ratio: Float): Float {
        pBuf[pW] = x
        pD += 1f - ratio
        while (pD < 0f) pD += pWin
        while (pD >= pWin) pD -= pWin
        var d2 = pD + pWin * 0.5f
        if (d2 >= pWin) d2 -= pWin
        val s = sin(PI * pD / pWin).toFloat()
        val g1 = s * s
        val y = g1 * tap(pD + 2f) + (1f - g1) * tap(d2 + 2f)
        pW = (pW + 1) and pMask
        return y
    }

    private fun tap(delay: Float): Float {
        var p = pW - delay
        if (p < 0f) p += pSize
        val i0 = p.toInt()
        val f = p - i0
        val a = pBuf[i0 and pMask]
        val b = pBuf[(i0 + 1) and pMask]
        return a + (b - a) * f
    }

    /** Soft limiter so loud bits don't crackle. */
    private fun limit(x: Float): Float {
        val a = abs(x)
        if (a <= 0.8f) return x
        val y = 0.8f + 0.2f * tanh(((a - 0.8f) / 0.2f).toDouble()).toFloat()
        return if (x < 0) -y else y
    }
}
