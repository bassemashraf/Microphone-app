package com.bassem.micspeaker

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Funny one-tap sounds. Every sound is synthesized in code at startup,
 * so the app ships no audio files and no licensed recordings.
 */
class SoundEffects(context: Context) {

    enum class Fx(val label: String) {
        AIR_HORN("📯 Air horn"),
        BA_DUM_TSS("🥁 Ba-dum-tss"),
        APPLAUSE("👏 Applause"),
        BOING("🌀 Boing"),
        PEW_PEW("🔫 Pew pew"),
        SAD_TROMBONE("😢 Sad trombone"),
    }

    private val sr: Int = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        .getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000

    @Volatile private var bank: Map<Fx, ShortArray> = emptyMap()
    private val main = Handler(Looper.getMainLooper())
    private val live = mutableListOf<AudioTrack>()

    /** 0..1 */
    @Volatile var volume = 0.9f

    init {
        Thread({
            bank = Fx.values().associateWith { toPcm(normalize(synth(it))) }
        }, "fx-synth").start()
    }

    fun play(fx: Fx) {
        val pcm = bank[fx] ?: return // still generating (takes a fraction of a second)
        if (live.size >= 6) live.removeAt(0).let { runCatching { it.stop(); it.release() } }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        track.write(pcm, 0, pcm.size)
        track.setVolume(volume)
        track.play()
        live.add(track)
        val ms = pcm.size * 1000L / sr + 300
        main.postDelayed({
            if (live.remove(track)) runCatching { track.stop(); track.release() }
        }, ms)
    }

    fun release() {
        live.forEach { runCatching { it.stop(); it.release() } }
        live.clear()
    }

    // ------------------------------------------------------------------ synthesis

    private fun synth(fx: Fx): FloatArray = when (fx) {
        Fx.AIR_HORN -> airHorn()
        Fx.BA_DUM_TSS -> rimshot()
        Fx.APPLAUSE -> applause()
        Fx.BOING -> boing()
        Fx.PEW_PEW -> pew()
        Fx.SAD_TROMBONE -> sadTrombone()
    }

    private fun buf(seconds: Double) = FloatArray((seconds * sr).toInt())

    /** Short, short, looong. */
    private fun airHorn(): FloatArray {
        val out = buf(1.5)
        val blasts = listOf(0.0 to 0.16, 0.24 to 0.40, 0.48 to 1.45)
        for ((start, end) in blasts) {
            val s0 = (start * sr).toInt()
            val len = ((end - start) * sr).toInt()
            val phases = DoubleArray(3)
            val freqs = doubleArrayOf(415.0, 419.5, 523.0)
            val amps = doubleArrayOf(1.0, 0.8, 0.45)
            for (i in 0 until len) {
                val t = i.toDouble() / sr
                val bend = 1.0 - 0.05 * exp(-t * 30)          // pitch scoops up at the start
                var v = 0.0
                for (o in 0..2) {
                    phases[o] += 2 * PI * freqs[o] * bend / sr
                    var h = 1
                    while (h <= 12 && h * freqs[o] < sr / 2.2) {
                        v += amps[o] * sin(phases[o] * h) / h
                        h++
                    }
                }
                val env = minOf(1.0, t / 0.015) * minOf(1.0, (len - i).toDouble() / (0.04 * sr))
                out[s0 + i] += (softClip(v * 0.9) * env).toFloat()
            }
        }
        return out
    }

    /** Ba-dum-tss: two tom hits and a cymbal. */
    private fun rimshot(): FloatArray {
        val out = buf(1.6)
        tom(out, 0.0, 210.0, 0.35)
        tom(out, 0.17, 160.0, 0.4)
        // cymbal: high-passed noise with a long tail
        val rnd = Random(7)
        val s0 = (0.38 * sr).toInt()
        var p1 = 0f; var p2 = 0f
        for (i in s0 until out.size) {
            val t = (i - s0).toDouble() / sr
            val n = rnd.nextFloat() * 2 - 1
            val hp = n - p1 - (p1 - p2) * 0.5f   // crude high-pass
            p2 = p1; p1 = n
            out[i] += (hp * 0.55 * exp(-t * 3.2) * minOf(1.0, t / 0.002)).toFloat()
        }
        return out
    }

    private fun tom(out: FloatArray, at: Double, f0: Double, dur: Double) {
        val s0 = (at * sr).toInt()
        val len = (dur * sr).toInt()
        val rnd = Random(at.hashCode())
        var ph = 0.0
        for (i in 0 until len) {
            if (s0 + i >= out.size) break
            val t = i.toDouble() / sr
            val f = f0 * (0.55 + 0.45 * exp(-t * 18))
            ph += 2 * PI * f / sr
            val body = sin(ph) * exp(-t * 9)
            val click = (rnd.nextFloat() * 2 - 1) * exp(-t * 250) * 0.6
            out[s0 + i] += (body + click).toFloat()
        }
    }

    /** A small crowd clapping. */
    private fun applause(): FloatArray {
        val dur = 3.2
        val out = buf(dur)
        val rnd = Random(42)
        val clapLen = (0.03 * sr).toInt()
        var t = 0.0
        while (t < dur - 0.05) {
            val density = when {
                t < 0.35 -> 8 + 60 * t / 0.35
                t > dur - 1.2 -> 68 * ((dur - t) / 1.2)
                else -> 68.0
            }.coerceAtLeast(3.0)
            t += -kotlin.math.ln(1 - rnd.nextDouble()) / density
            val s0 = (t * sr).toInt()
            val amp = 0.25 + rnd.nextDouble() * 0.75
            val bright = 0.3f + rnd.nextFloat() * 0.5f
            var lp = 0f; var prev = 0f
            for (i in 0 until clapLen) {
                if (s0 + i >= out.size) break
                val n = rnd.nextFloat() * 2 - 1
                lp += (n - lp) * bright
                val hp = lp - prev; prev = lp
                val e = exp(-i.toDouble() / (0.005 * sr))
                out[s0 + i] += (hp * amp * e).toFloat()
            }
        }
        return out
    }

    /** Spring "boing". */
    private fun boing(): FloatArray {
        val out = buf(1.0)
        var ph = 0.0
        for (i in out.indices) {
            val t = i.toDouble() / sr
            val base = 95 + 240 * (1 - exp(-t * 8))
            val f = base * (1 + 0.16 * exp(-t * 2.5) * sin(2 * PI * 13 * t))
            ph += 2 * PI * f / sr
            val v = sin(ph) + 0.35 * sin(2 * ph) + 0.15 * sin(3 * ph)
            out[i] = (v * exp(-t * 3.2) * minOf(1.0, t / 0.004)).toFloat()
        }
        return out
    }

    /** Two laser shots. */
    private fun pew(): FloatArray {
        val out = buf(0.65)
        for (at in doubleArrayOf(0.0, 0.3)) {
            val s0 = (at * sr).toInt()
            val len = (0.24 * sr).toInt()
            var ph = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / sr
                val f = 250 + 1700 * exp(-t * 16)
                ph += 2 * PI * f / sr
                val v = sin(ph) + 0.3 * sin(3 * ph)
                val env = minOf(1.0, t / 0.003) * exp(-t * 7)
                out[s0 + i] += (v * env).toFloat()
            }
        }
        return out
    }

    /** Wah, wah, wah, waaaah. */
    private fun sadTrombone(): FloatArray {
        val notes = listOf(
            Triple(0.00, 0.42, 233.08),
            Triple(0.45, 0.42, 220.00),
            Triple(0.90, 0.42, 207.65),
            Triple(1.35, 1.40, 196.00),
        )
        val out = buf(2.9)
        for ((at, dur, f0) in notes) {
            val s0 = (at * sr).toInt()
            val len = (dur * sr).toInt()
            var ph = 0.0
            val last = dur > 1.0
            for (i in 0 until len) {
                if (s0 + i >= out.size) break
                val t = i.toDouble() / sr
                val vib = if (last && t > 0.3) 1 + 0.025 * sin(2 * PI * 5.5 * t) else 1.0
                val f = f0 * vib * (1 - 0.02 * exp(-t * 20))
                ph += 2 * PI * f / sr
                // "wah": brightness opens up then closes
                val env = minOf(1.0, t / 0.06) * minOf(1.0, (len - i).toDouble() / (0.08 * sr))
                val bright = 0.25 + 0.75 * sin(PI * minOf(1.0, t / dur))
                var v = 0.0
                for (h in 1..10) v += sin(ph * h) * Math.pow(bright, (h - 1).toDouble()) / h
                out[s0 + i] += (v * env * 0.8).toFloat()
            }
        }
        return out
    }

    // ------------------------------------------------------------------ helpers

    private fun softClip(x: Double) = kotlin.math.tanh(x)

    private fun normalize(a: FloatArray): FloatArray {
        var peak = 1e-6f
        for (v in a) if (abs(v) > peak) peak = abs(v)
        val g = 0.9f / peak
        for (i in a.indices) a[i] *= g
        return a
    }

    private fun toPcm(a: FloatArray) = ShortArray(a.size) { (a[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
}
