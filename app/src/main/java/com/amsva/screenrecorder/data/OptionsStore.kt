package com.amsva.screenrecorder.data

import android.content.Context
import androidx.core.content.edit
import com.amsva.screenrecorder.recorder.RecordingOptions

/** Remembers the audio switches, shared by the app screen and the quick settings tile. */
object OptionsStore {
    private const val DEVICE_AUDIO = "device_audio"
    private const val MICROPHONE = "microphone"

    private fun preferences(context: Context) =
        context.getSharedPreferences("options", Context.MODE_PRIVATE)

    fun load(context: Context): RecordingOptions {
        val preferences = preferences(context)
        return RecordingOptions(
            deviceAudio = preferences.getBoolean(DEVICE_AUDIO, true),
            microphone = preferences.getBoolean(MICROPHONE, true),
        )
    }

    fun save(context: Context, options: RecordingOptions) {
        preferences(context).edit {
            putBoolean(DEVICE_AUDIO, options.deviceAudio)
            putBoolean(MICROPHONE, options.microphone)
        }
    }
}
