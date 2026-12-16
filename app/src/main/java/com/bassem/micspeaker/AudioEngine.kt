package com.bassem.micspeaker

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.util.Log

/**
 * Live loop: microphone -> effects -> speaker.
 *
 * Output uses the normal "media" stream, so Android sends it to whatever is
 * active: the phone speaker, wired headphones, or a connected Bluetooth speaker.
 */
class AudioEngine(private val context: Context) {

    @Volatile var muted = false
    @Volatile var gain = 1.0f            // 0.0 .. 2.0
    @Volatile var effect = VoiceEffect.NORMAL
    @Volatile var noiseGate = true

    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null

    val isRunning: Boolean get() = running

    /** Live input level 0..1 for the meter. */
    @Volatile var level = 0f
        private set

    /** Called on the audio thread if the loop dies (e.g. mic taken by a call). */
    var onError: ((String) -> Unit)? = null

    @SuppressLint("MissingPermission") // permission is checked in MainActivity before start()
    fun start(): Boolean {
        if (running) return true
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val sampleRate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val burst = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256
        // Small block = low delay. Keep it in a range most phones handle without crackle.
        var block = burst
        while (block < 192) block += burst
        block = block.coerceAtMost(1024)

        val inMin = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (inMin <= 0) return false

        val rec = createRecord(sampleRate, maxOf(inMin, block * 2 * 4)) ?: return false

        val outMin = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val trk = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(outMin, block * 2 * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "AudioTrack failed", e)
            rec.release()
            return false
        }

        record = rec
        track = trk
        running = true
        val processor = VoiceProcessor(sampleRate)

        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val input = ShortArray(block)
            val work = FloatArray(block)
            val output = ShortArray(block)
            try {
                rec.startRecording()
                trk.write(ShortArray(block * 2), 0, block * 2) // small cushion against crackle
                trk.play()
                while (running) {
                    val n = rec.read(input, 0, block)
                    if (n < 0) {
                        onError?.invoke("The microphone stopped (code $n).")
                        break
                    }
                    if (n == 0) continue
                    var peak = 0f
                    for (i in 0 until n) {
                        val s = input[i] / 32768f
                        work[i] = s
                        val a = if (s < 0) -s else s
                        if (a > peak) peak = a
                    }
                    level = peak
                    processor.process(work, n, effect, gain, muted, noiseGate)
                    for (i in 0 until n) {
                        val v = (work[i] * 32767f).toInt().coerceIn(-32768, 32767)
                        output[i] = v.toShort()
                    }
                    trk.write(output, 0, n)
                }
            } catch (e: Exception) {
                Log.e(TAG, "audio loop", e)
                onError?.invoke(e.message ?: "Audio error")
            } finally {
                running = false
                level = 0f
                try { rec.stop() } catch (_: Exception) {}
                try { trk.pause(); trk.flush(); trk.stop() } catch (_: Exception) {}
                rec.release()
                trk.release()
            }
        }, "mic-loop").also { it.start() }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createRecord(sampleRate: Int, bytes: Int): AudioRecord? {
        // VOICE_PERFORMANCE = raw-ish, low-latency mic meant for live monitoring (Android 10+).
        val sources = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaRecorder.AudioSource.VOICE_PERFORMANCE)
            add(MediaRecorder.AudioSource.MIC)
        }
        for (src in sources) {
            try {
                val r = AudioRecord(src, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bytes)
                if (r.state == AudioRecord.STATE_INITIALIZED) return r
                r.release()
            } catch (e: Exception) {
                Log.w(TAG, "mic source $src failed", e)
            }
        }
        return null
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record = null
        track = null
    }

    /** Name of the device the live sound is actually going to, if Android reports it. */
    fun routedOutput(): AudioDeviceInfo? = try { track?.routedDevice } catch (_: Exception) { null }

    companion object { private const val TAG = "MicSpeaker" }
}

enum class VoiceEffect(val label: String) {
    NORMAL("Normal"),
    ECHO("Echo"),
    ROBOT("Robot"),
    CHIPMUNK("Chipmunk"),
    DEEP("Deep voice"),
    ALIEN("Alien"),
}
