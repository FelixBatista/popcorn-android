package butter.droid.base.vlc

import android.content.Context
import android.content.SharedPreferences
import android.preference.PreferenceManager
import android.util.Log
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.PrefUtils
import org.videolan.libvlc.Media
import org.videolan.libvlc.util.HWDecoderUtil
import org.videolan.libvlc.util.VLCUtil

/** LibVLC configuration shared by the Android phone and TV players. */
object VLCOptions {
    const val HW_ACCELERATION_AUTOMATIC = -1
    const val HW_ACCELERATION_DISABLED = 0
    const val HW_ACCELERATION_DECODING = 1
    const val HW_ACCELERATION_FULL = 2
    const val MEDIA_VIDEO = 0x01
    const val MEDIA_NO_HWACCEL = 0x02
    private const val MEDIA_PAUSED = 0x04
    const val MEDIA_FORCE_AUDIO = 0x08
    const val MEDIA_NO_DIRECT_RENDER = 0x10

    @JvmStatic @Suppress("UNUSED_PARAMETER", "DEPRECATION")
    fun getLibOptions(context: Context, timeStretching: Boolean, subtitlesEncoding: String, frameSkip: Boolean,
                      chroma: String?, verbose: Boolean): ArrayList<String> {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val caching = preferences.getInt("network_caching_value", 0).coerceIn(0, 60_000)
        return arrayListOf<String>().apply {
            add(if (timeStretching) "--audio-time-stretch" else "--no-audio-time-stretch")
            add("--avcodec-skiploopfilter"); add(deblocking().toString())
            add("--avcodec-skip-frame"); add(if (frameSkip) "2" else "0")
            add("--avcodec-skip-idct"); add(if (frameSkip) "2" else "0")
            add("--subsdec-encoding"); add(subtitlesEncoding)
            add("--stats")
            addAll(chromaOptions(chroma))
            if (caching > 0) add("--network-caching=$caching")
            add(if (verbose) "-vvv" else "--quiet")
        }
    }

    internal fun chromaOptions(chroma: String?): List<String> =
        if (chroma in setOf("RV16", "RV32", "YV12")) listOf("--android-display-chroma", checkNotNull(chroma))
        else emptyList()

    private fun deblocking(): Int {
        val machine = VLCUtil.getMachineSpecs() ?: return -1
        return when {
            machine.hasArmV6 && !machine.hasArmV7 || machine.hasMips -> 4
            machine.frequency >= 1200 && machine.processors > 2 -> 1
            machine.bogoMIPS >= 1200 && machine.processors > 2 -> {
                Log.d("VLCConfig", "Using bogoMIPS for deblocking")
                1
            }
            else -> 3
        }
    }

    @JvmStatic fun getAout(preferences: SharedPreferences): String {
        val selected = preferences.getString("aout", "-1")?.toIntOrNull() ?: -1
        val device = HWDecoderUtil.getAudioOutputFromDevice()
        val opensles = device == HWDecoderUtil.AudioOutput.OPENSLES ||
            (device != HWDecoderUtil.AudioOutput.AUDIOTRACK && selected == 1)
        return if (opensles) "opensles_android" else "android_audiotrack"
    }

    @JvmStatic fun setMediaOptions(media: Media, context: Context, flags: Int) {
        val hardware = if (flags and MEDIA_NO_HWACCEL != 0) HW_ACCELERATION_DISABLED
        else try { PrefUtils.get(context, Prefs.HW_ACCELERATION, HW_ACCELERATION_AUTOMATIC) }
        catch (_: NumberFormatException) { HW_ACCELERATION_AUTOMATIC }
        when (hardware) {
            HW_ACCELERATION_DISABLED -> media.setHWDecoderEnabled(false, false)
            HW_ACCELERATION_DECODING, HW_ACCELERATION_FULL -> {
                media.setHWDecoderEnabled(true, true)
                if (hardware == HW_ACCELERATION_DECODING) {
                    media.addOption(":no-mediacodec-dr")
                    media.addOption(":no-omxil-dr")
                }
            }
        }
        if (flags and MEDIA_NO_DIRECT_RENDER != 0 && hardware != HW_ACCELERATION_DISABLED) {
            media.addOption(":no-mediacodec-dr")
            media.addOption(":no-omxil-dr")
        }
        if (flags and MEDIA_VIDEO == 0) media.addOption(":no-video")
        if (flags and MEDIA_PAUSED != 0) media.addOption(":start-paused")
    }
}
