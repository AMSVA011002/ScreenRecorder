package com.amsva.screenrecorder.recorder

import androidx.annotation.StringRes
import com.amsva.screenrecorder.R

@StringRes
fun CaptureWarning.title(): Int = when (this) {
    CaptureWarning.AudioUnavailable -> R.string.warning_audio_unavailable_title
    CaptureWarning.MicOffDuringCall -> R.string.warning_mic_off_title
    CaptureWarning.CallAccessNeeded -> R.string.warning_call_access_title
    CaptureWarning.MicMuted -> R.string.warning_mic_muted_title
    CaptureWarning.SpeakerOff -> R.string.warning_speaker_off_title
}

@StringRes
fun CaptureWarning.message(): Int = when (this) {
    CaptureWarning.AudioUnavailable -> R.string.warning_audio_unavailable
    CaptureWarning.MicOffDuringCall -> R.string.warning_mic_off
    CaptureWarning.CallAccessNeeded -> R.string.warning_call_access
    CaptureWarning.MicMuted -> R.string.warning_mic_muted
    CaptureWarning.SpeakerOff -> R.string.warning_speaker_off
}
