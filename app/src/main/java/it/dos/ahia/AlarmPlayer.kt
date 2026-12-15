package it.dos.ahia

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager

/**
 * Riproduce il suono scelto (o la suoneria di sveglia di sistema) sul canale "allarme",
 * portando il volume al massimo e ripristinandolo alla fine.
 */
class AlarmPlayer(context: Context) {

    private val ctx = context.applicationContext
    private val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var player: MediaPlayer? = null
    private var savedVolume = -1

    /** Chiamato quando la riproduzione termina o viene fermata. */
    var onFinished: (() -> Unit)? = null

    val isPlaying: Boolean
        get() = player != null

    fun play(loop: Boolean): Boolean {
        release(notify = false)
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            if (Prefs.hasCustomAudio(ctx)) {
                mp.setDataSource(Prefs.audioFile(ctx).absolutePath)
            } else {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                mp.setDataSource(ctx, uri)
            }
            mp.isLooping = loop
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ -> stop(); true }
            mp.prepare()
            raiseVolume()
            mp.start()
            player = mp
            true
        } catch (e: Exception) {
            mp.release()
            restoreVolume()
            false
        }
    }

    fun stop() = release(notify = true)

    private fun release(notify: Boolean) {
        val mp = player ?: return
        player = null
        try {
            mp.stop()
        } catch (_: Exception) {
        }
        mp.release()
        restoreVolume()
        if (notify) onFinished?.invoke()
    }

    private fun raiseVolume() {
        try {
            savedVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            audioManager.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0
            )
        } catch (_: SecurityException) {
            // Modalità "Non disturbare": il sistema può impedire di cambiare il volume.
            savedVolume = -1
        }
    }

    private fun restoreVolume() {
        if (savedVolume < 0) return
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
        } catch (_: SecurityException) {
        }
        savedVolume = -1
    }
}
