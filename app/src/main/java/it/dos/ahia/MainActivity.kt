package it.dos.ahia

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    companion object {
        private const val REQ_AUDIO = 10
        private const val REQ_NOTIF = 11
    }

    private lateinit var toggle: TextView
    private lateinit var ring: View
    private lateinit var status: TextView
    private lateinit var audioName: TextView
    private lateinit var testButton: TextView
    private lateinit var sensitivity: SeekBar
    private lateinit var sensitivityLabel: TextView
    private lateinit var loopSwitch: Switch
    private lateinit var dropsLabel: TextView
    private lateinit var batteryCard: View

    private lateinit var preview: AlarmPlayer
    private var pulse: AnimatorSet? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toggle = findViewById(R.id.toggle)
        ring = findViewById(R.id.ring)
        status = findViewById(R.id.status)
        audioName = findViewById(R.id.audio_name)
        testButton = findViewById(R.id.test_button)
        sensitivity = findViewById(R.id.sensitivity)
        sensitivityLabel = findViewById(R.id.sensitivity_label)
        loopSwitch = findViewById(R.id.loop_switch)
        dropsLabel = findViewById(R.id.drops_label)
        batteryCard = findViewById(R.id.battery_card)

        preview = AlarmPlayer(this)
        preview.onFinished = { runOnUiThread { testButton.text = "Prova" } }

        toggle.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (FallService.running) stopMonitoring() else startMonitoring()
        }

        findViewById<View>(R.id.choose_audio).setOnClickListener { pickAudio() }

        testButton.setOnClickListener {
            if (preview.isPlaying) {
                preview.stop()
            } else if (preview.play(loop = false)) {
                testButton.text = "Ferma"
            } else {
                Toast.makeText(this, "Impossibile riprodurre questo file", Toast.LENGTH_LONG).show()
            }
        }

        sensitivity.progress = Prefs.sensitivity(this)
        updateSensitivityLabel(sensitivity.progress)
        sensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateSensitivityLabel(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                Prefs.setSensitivity(this@MainActivity, sensitivity.progress)
                if (FallService.running) FallService.start(this@MainActivity) // applica subito
            }
        })

        loopSwitch.isChecked = Prefs.loop(this)
        loopSwitch.setOnCheckedChangeListener { _, checked -> Prefs.setLoop(this, checked) }

        findViewById<View>(R.id.battery_button).setOnClickListener { askBatteryExemption() }
    }

    override fun onResume() {
        super.onResume()
        // Se l'utente l'aveva lasciata attiva e il sistema l'ha chiusa, la riavvia.
        if (Prefs.isActive(this) && !FallService.running) FallService.start(this)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        if (preview.isPlaying) preview.stop()
    }

    // --- Monitoraggio -----------------------------------------------------------

    private fun startMonitoring() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            // Il servizio funziona anche senza permesso: la notifica resta solo nascosta.
        }
        Prefs.setActive(this, true)
        FallService.start(this)
        toggle.postDelayed({ refresh() }, 250)
        refresh(forceActive = true)
    }

    private fun stopMonitoring() {
        Prefs.setActive(this, false)
        FallService.stop(this)
        toggle.postDelayed({ refresh() }, 250)
        refresh(forceActive = false)
    }

    private fun refresh(forceActive: Boolean? = null) {
        val active = forceActive ?: FallService.running
        toggle.isSelected = active
        toggle.text = if (active) "IN\nASCOLTO" else "ATTIVA"
        status.text = if (active) {
            "Lascialo cadere (su qualcosa di morbido) per provarlo."
        } else {
            "Spento. Tocca il cerchio per iniziare."
        }
        if (active) startPulse() else stopPulse()

        audioName.text = if (Prefs.hasCustomAudio(this)) {
            Prefs.audioName(this) ?: "Audio personalizzato"
        } else {
            "Suoneria sveglia di sistema"
        }

        val n = Prefs.drops(this)
        dropsLabel.text = when (n) {
            0 -> "Nessuna caduta rilevata finora"
            1 -> "1 caduta rilevata"
            else -> "$n cadute rilevate"
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        batteryCard.visibility =
            if (pm.isIgnoringBatteryOptimizations(packageName)) View.GONE else View.VISIBLE
    }

    private fun updateSensitivityLabel(progress: Int) {
        val ms = Prefs.minFallMs(progress)
        val cm = Prefs.fallHeightCm(ms)
        sensitivityLabel.text = "Scatta dopo circa $cm cm di caduta ($ms ms)"
    }

    // --- Animazione del cerchio -------------------------------------------------

    private fun startPulse() {
        if (pulse?.isRunning == true) return
        ring.visibility = View.VISIBLE
        val sx = ObjectAnimator.ofFloat(ring, View.SCALE_X, 1f, 1.35f)
        val sy = ObjectAnimator.ofFloat(ring, View.SCALE_Y, 1f, 1.35f)
        val a = ObjectAnimator.ofFloat(ring, View.ALPHA, 0.7f, 0f)
        listOf(sx, sy, a).forEach {
            it.repeatCount = ValueAnimator.INFINITE
            it.duration = 1600
        }
        pulse = AnimatorSet().apply {
            playTogether(sx, sy, a)
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        ring.visibility = View.INVISIBLE
    }

    // --- Scelta del file audio --------------------------------------------------

    private fun pickAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        try {
            startActivityForResult(intent, REQ_AUDIO)
        } catch (e: Exception) {
            Toast.makeText(this, "Nessuna app per scegliere file audio", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Activity framework API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_AUDIO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        audioName.text = "Copio il file…"
        Thread {
            val ok = copyAudio(uri)
            runOnUiThread {
                if (!ok) Toast.makeText(this, "Non sono riuscito a leggere il file", Toast.LENGTH_LONG).show()
                refresh()
            }
        }.start()
    }

    /** Copia il file nella memoria dell'app, così resta disponibile anche se l'originale si sposta. */
    private fun copyAudio(uri: Uri): Boolean = try {
        val tmp = java.io.File(filesDir, "allarme_audio.tmp")
        contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("stream nullo")
        val dest = Prefs.audioFile(this)
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) throw IllegalStateException("rename fallito")
        Prefs.setAudioName(this, displayName(uri))
        true
    } catch (e: Exception) {
        false
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    // --- Risparmio batteria -----------------------------------------------------

    @SuppressLint("BatteryLife")
    private fun askBatteryExemption() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
