package it.dos.ahia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlin.math.sqrt

/**
 * Servizio in primo piano che legge l'accelerometro e riconosce la caduta libera.
 *
 * Fermo, il telefono misura circa 9,8 m/s² (la gravità). In caduta libera la misura
 * scende quasi a zero. Se resta sotto soglia per abbastanza tempo, parte l'allarme.
 */
class FallService : Service(), SensorEventListener {

    companion object {
        const val ACTION_STOP = "it.dos.ahia.STOP"
        const val ACTION_SILENCE = "it.dos.ahia.SILENCE"
        private const val CHANNEL_ID = "monitor"
        private const val NOTIF_ID = 1

        /** Sotto questa accelerazione totale (m/s²) consideriamo il telefono in caduta libera. */
        private const val FREE_FALL_THRESHOLD = 3.0f

        /** Pausa minima tra due allarmi, per ignorare i rimbalzi. */
        private const val COOLDOWN_NS = 2_000_000_000L

        @Volatile
        var running = false
            private set

        fun start(c: Context) {
            c.startForegroundService(Intent(c, FallService::class.java))
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, FallService::class.java))
        }
    }

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var alarm: AlarmPlayer

    private var minFallNs = 0L
    private var fallStartNs = 0L
    private var lastTriggerNs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        alarm = AlarmPlayer(this)
        alarm.onFinished = { updateNotification() }
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs.setActive(this, false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SILENCE -> {
                alarm.stop()
                return START_STICKY
            }
        }

        startInForeground()
        // Rilegge la sensibilità a ogni avvio, così le modifiche valgono subito.
        minFallNs = Prefs.minFallMs(this) * 1_000_000L

        if (!running) {
            val sensor = accelerometer
            if (sensor == null) {
                Prefs.setActive(this, false)
                stopSelf()
                return START_NOT_STICKY
            }
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ahia:monitor").apply {
                setReferenceCounted(false)
                acquire()
            }
            running = true
        }
        return START_STICKY
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt(x * x + y * y + z * z)

        if (magnitude < FREE_FALL_THRESHOLD) {
            if (fallStartNs == 0L) {
                fallStartNs = event.timestamp
            } else if (event.timestamp - fallStartNs >= minFallNs &&
                event.timestamp - lastTriggerNs > COOLDOWN_NS &&
                !alarm.isPlaying
            ) {
                lastTriggerNs = event.timestamp
                fallStartNs = 0L
                onDropDetected()
            }
        } else {
            fallStartNs = 0L
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun onDropDetected() {
        Prefs.incrementDrops(this)
        alarm.play(Prefs.loop(this))
        updateNotification()
    }

    override fun onDestroy() {
        sensorManager.unregisterListener(this)
        alarm.onFinished = null
        alarm.stop()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        running = false
        super.onDestroy()
    }

    // --- Notifica ---------------------------------------------------------------

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Monitoraggio cadute",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Notifica fissa mentre Ahia è in ascolto"
            setShowBadge(false)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, FallService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val silenceIntent = PendingIntent.getService(
            this, 2,
            Intent(this, FallService::class.java).setAction(ACTION_SILENCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_stat)

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setContentIntent(openApp)
            .setCategory(Notification.CATEGORY_SERVICE)

        if (alarm.isPlaying) {
            builder.setContentTitle("Ahia! Caduta rilevata")
                .setContentText("Tocca «Silenzia» per fermare il suono")
                .addAction(Notification.Action.Builder(icon, "Silenzia", silenceIntent).build())
        } else {
            builder.setContentTitle("Ahia è in ascolto")
                .setContentText("Se il telefono cade, parte il tuo audio")
        }
        builder.addAction(Notification.Action.Builder(icon, "Spegni", stopIntent).build())
        return builder.build()
    }

    private fun startInForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun updateNotification() {
        if (!running) return
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIF_ID, buildNotification())
    }
}
