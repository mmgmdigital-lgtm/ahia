package it.dos.ahia

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import kotlin.math.roundToInt

/** Impostazioni salvate dell'app. */
object Prefs {
    private const val NAME = "ahia"
    private const val KEY_ACTIVE = "active"
    private const val KEY_SENSITIVITY = "sensitivity"
    private const val KEY_LOOP = "loop"
    private const val KEY_AUDIO_NAME = "audio_name"
    private const val KEY_DROPS = "drops"

    const val DEFAULT_SENSITIVITY = 70

    private fun p(c: Context): SharedPreferences =
        c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** Copia interna del file audio scelto dall'utente. */
    fun audioFile(c: Context): File = File(c.filesDir, "allarme_audio")

    fun hasCustomAudio(c: Context): Boolean = audioFile(c).let { it.exists() && it.length() > 0 }

    fun audioName(c: Context): String? = p(c).getString(KEY_AUDIO_NAME, null)
    fun setAudioName(c: Context, name: String?) = p(c).edit().putString(KEY_AUDIO_NAME, name).apply()

    fun isActive(c: Context): Boolean = p(c).getBoolean(KEY_ACTIVE, false)
    fun setActive(c: Context, v: Boolean) = p(c).edit().putBoolean(KEY_ACTIVE, v).apply()

    /** 0 = poco sensibile, 100 = molto sensibile. */
    fun sensitivity(c: Context): Int = p(c).getInt(KEY_SENSITIVITY, DEFAULT_SENSITIVITY)
    fun setSensitivity(c: Context, v: Int) = p(c).edit().putInt(KEY_SENSITIVITY, v.coerceIn(0, 100)).apply()

    fun loop(c: Context): Boolean = p(c).getBoolean(KEY_LOOP, false)
    fun setLoop(c: Context, v: Boolean) = p(c).edit().putBoolean(KEY_LOOP, v).apply()

    fun drops(c: Context): Int = p(c).getInt(KEY_DROPS, 0)
    fun incrementDrops(c: Context) = p(c).edit().putInt(KEY_DROPS, drops(c) + 1).apply()

    /**
     * Durata minima di caduta libera prima di far scattare l'allarme.
     * Sensibilità 100 -> 60 ms, sensibilità 0 -> 400 ms.
     */
    fun minFallMs(sensitivity: Int): Long =
        (400 - sensitivity.coerceIn(0, 100) * 3.4).roundToInt().toLong()

    fun minFallMs(c: Context): Long = minFallMs(sensitivity(c))

    /** Altezza di caduta corrispondente (h = 1/2 g t²), in centimetri. */
    fun fallHeightCm(ms: Long): Int {
        val t = ms / 1000.0
        return (0.5 * 9.81 * t * t * 100).roundToInt()
    }
}
