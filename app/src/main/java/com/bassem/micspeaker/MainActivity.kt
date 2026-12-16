package com.bassem.micspeaker

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CompoundButton
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var engine: AudioEngine
    private lateinit var fx: SoundEffects
    private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var startBtn: Button
    private lateinit var muteBtn: Button
    private lateinit var outputText: TextView
    private lateinit var meter: ProgressBar
    private val effectButtons = mutableMapOf<VoiceEffect, Button>()

    private val bg = Color.parseColor("#121218")
    private val card = Color.parseColor("#1E1E28")
    private val purple = Color.parseColor("#7C4DFF")
    private val green = Color.parseColor("#2E7D32")
    private val red = Color.parseColor("#C62828")
    private val amber = Color.parseColor("#FF8F00")
    private val grey = Color.parseColor("#3A3A48")

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refreshOutput()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refreshOutput()
    }

    private val meterTick = object : Runnable {
        override fun run() {
            meter.progress = (engine.level * 100).toInt()
            if (engine.isRunning) ui.postDelayed(this, 60) else meter.progress = 0
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = AudioEngine(applicationContext)
        fx = SoundEffects(applicationContext)
        engine.onError = { msg -> ui.post { toast(msg); setLiveUi(false) } }
        volumeControlStream = AudioManager.STREAM_MUSIC  // phone volume keys control the speaker volume
        setContentView(buildUi())
        audioManager.registerAudioDeviceCallback(deviceCallback, ui)
        refreshOutput()
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        engine.stop()
        fx.release()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ actions

    private fun toggleLive() {
        if (engine.isRunning) {
            engine.stop()
            setLiveUi(false)
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startLive()
    }

    private fun startLive() {
        if (engine.start()) {
            setLiveUi(true)
            ui.postDelayed({ refreshOutput() }, 400)
        } else {
            toast("Couldn't open the microphone. Is another app using it?")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startLive()
            else toast("The app needs the microphone to play your voice.")
        }
    }

    private fun setLiveUi(live: Boolean) {
        startBtn.text = if (live) "■  STOP" else "🎤  START"
        tint(startBtn, if (live) red else green)
        if (live) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            ui.post(meterTick)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            meter.progress = 0
        }
        refreshOutput()
    }

    private fun toggleMute() {
        engine.muted = !engine.muted
        muteBtn.text = if (engine.muted) "🔇  MUTED (tap to unmute)" else "🔈  MUTE"
        tint(muteBtn, if (engine.muted) amber else grey)
    }

    private fun selectEffect(e: VoiceEffect) {
        engine.effect = e
        effectButtons.forEach { (k, b) -> tint(b, if (k == e) purple else grey) }
    }

    private fun refreshOutput() {
        if (!::outputText.isInitialized) return
        val routed = if (engine.isRunning) engine.routedOutput() else null
        val dev = routed ?: pickLikelyOutput()
        val name = if (dev == null) "Phone speaker" else when (dev.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth: ${dev.productName}"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (call mode): ${dev.productName}"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headphones"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio: ${dev.productName}"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
            else -> if (isBle(dev.type)) "Bluetooth: ${dev.productName}" else dev.productName.toString()
        }
        outputText.text = "🔊 Sound goes to: $name"
    }

    private fun isBle(type: Int) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        (type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    private fun pickLikelyOutput(): AudioDeviceInfo? {
        val outs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || isBle(it.type) }
            ?: outs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
    }

    // ------------------------------------------------------------------ UI (built in code, no XML layouts)

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(24))
        }

        root.addView(text("Mic Speaker", 28f, bold = true))
        root.addView(text("Talk into your phone, hear it on the speaker.", 14f, Color.LTGRAY).apply {
            setPadding(0, dp(2), 0, dp(14))
        })

        outputText = text("", 15f, Color.WHITE).apply {
            background = rounded(card); setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        root.addView(outputText, lp(bottom = 14))

        startBtn = bigButton("🎤  START", green, 24f, 84) { toggleLive() }
        root.addView(startBtn, lp(bottom = 10))

        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#69F0AE"))
        }
        root.addView(meter, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).also {
            it.bottomMargin = dp(12)
        })

        muteBtn = bigButton("🔈  MUTE", grey, 20f, 64) { toggleMute() }
        root.addView(muteBtn, lp(bottom = 18))

        // Volume
        root.addView(section("Mic volume"))
        root.addView(slider(100, 200) { engine.gain = it / 100f }, lp(bottom = 6))
        root.addView(Switch(this).apply {
            text = "Noise gate (cuts hiss between words)"
            setTextColor(Color.LTGRAY); isChecked = true
            setOnCheckedChangeListener { _: CompoundButton, on: Boolean -> engine.noiseGate = on }
        }, lp(bottom = 18))

        // Voice effects
        root.addView(section("Voice effect"))
        val effects = grid(3)
        VoiceEffect.values().forEach { e ->
            val b = smallButton(e.label, if (e == VoiceEffect.NORMAL) purple else grey) { selectEffect(e) }
            effectButtons[e] = b
            effects.addView(b, gridCell())
        }
        root.addView(effects, lp(bottom = 18))

        // Funny sounds
        root.addView(section("Funny sounds"))
        val sounds = grid(2)
        SoundEffects.Fx.values().forEach { s ->
            sounds.addView(smallButton(s.label, Color.parseColor("#00838F")) { fx.play(s) }, gridCell(56))
        }
        root.addView(sounds, lp(bottom = 8))
        root.addView(section("Sounds volume"))
        root.addView(slider(90, 100) { fx.volume = it / 100f }, lp(bottom = 18))

        root.addView(text(
            "Tips: if it howls or squeals, turn the volume down or move the phone away from the speaker. " +
                "Bluetooth speakers add a short delay, that's normal. Keep the app open while you talk.",
            13f, Color.GRAY
        ))

        return ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(root)
        }
    }

    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun section(s: String) = text(s, 13f, Color.parseColor("#B39DDB"), bold = true).apply {
        isAllCaps = true; setPadding(0, 0, 0, dp(6))
    }

    private fun bigButton(label: String, color: Int, size: Float, heightDp: Int, onClick: () -> Unit) =
        Button(this).apply {
            text = label; textSize = size; isAllCaps = false
            setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            stateListAnimator = null
            tint(this, color)
            minimumHeight = dp(heightDp)
            setOnClickListener { onClick() }
        }

    private fun smallButton(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 14f; isAllCaps = false
        setTextColor(Color.WHITE); stateListAnimator = null
        tint(this, color)
        setOnClickListener { onClick() }
    }

    private fun tint(b: Button, color: Int) { b.background = rounded(color, 16) }

    private fun rounded(color: Int, radiusDp: Int = 14) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun slider(start: Int, max: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
        this.max = max; progress = start
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) = onChange(p)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun grid(cols: Int) = GridLayout(this).apply { columnCount = cols; useDefaultMargins = false }

    private fun gridCell(heightDp: Int = 48) = GridLayout.LayoutParams(
        GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)
    ).apply {
        width = 0; height = dp(heightDp)
        setMargins(dp(4), dp(4), dp(4), dp(4))
        setGravity(Gravity.FILL)
    }

    private fun lp(bottom: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(bottom) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object { private const val REQ_MIC = 7 }
}
