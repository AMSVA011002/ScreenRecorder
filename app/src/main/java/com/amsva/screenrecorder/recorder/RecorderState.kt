package com.amsva.screenrecorder.recorder

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RecordingOptions(
    val deviceAudio: Boolean = true,
    val microphone: Boolean = true,
) {
    val anyAudio get() = deviceAudio || microphone
}

/** Live facts about an ongoing recording, used to warn the user before it is too late. */
data class CaptureStatus(
    val micAvailable: Boolean = true,
    val deviceAudioAvailable: Boolean = true,
    val micSilenced: Boolean = false,
    val inCall: Boolean = false,
    val speakerOn: Boolean = false,
)

enum class CaptureWarning {
    AudioUnavailable,
    MicOffDuringCall,
    CallAccessNeeded,
    MicMuted,
    SpeakerOff,
}

/** The most important problem with the current recording, if any. */
fun captureWarning(
    options: RecordingOptions,
    status: CaptureStatus,
    callAccessEnabled: Boolean,
): CaptureWarning? {
    val micFailed = options.microphone && !status.micAvailable
    val deviceFailed = options.deviceAudio && !status.deviceAudioAvailable
    return when {
        micFailed || deviceFailed -> CaptureWarning.AudioUnavailable
        !status.inCall -> if (options.microphone && status.micSilenced) CaptureWarning.MicMuted else null
        !options.microphone -> CaptureWarning.MicOffDuringCall
        status.micSilenced && !callAccessEnabled -> CaptureWarning.CallAccessNeeded
        status.micSilenced -> CaptureWarning.MicMuted
        !status.speakerOn -> CaptureWarning.SpeakerOff
        else -> null
    }
}

sealed interface RecorderState {
    data object Idle : RecorderState

    data object Starting : RecorderState

    data class Recording(
        val startedAtElapsedMs: Long,
        val options: RecordingOptions,
        val status: CaptureStatus = CaptureStatus(),
        val warning: CaptureWarning? = null,
    ) : RecorderState

    data object Saving : RecorderState
}

/** What happened to the last recording. [uri] is null when nothing was saved. */
data class RecordingResult(
    val uri: Uri?,
    val mutedMicMillis: Long = 0,
    val error: String? = null,
)

/** Single source of truth shared by the service, the screen and the quick settings tile. */
object Recorder {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state = _state.asStateFlow()

    private val _lastResult = MutableStateFlow<RecordingResult?>(null)
    val lastResult = _lastResult.asStateFlow()

    internal fun setState(state: RecorderState) {
        _state.value = state
    }

    internal fun updateStatus(status: CaptureStatus, warning: CaptureWarning?) {
        _state.update { current ->
            if (current is RecorderState.Recording) {
                current.copy(status = status, warning = warning)
            } else {
                current
            }
        }
    }

    internal fun publishResult(result: RecordingResult) {
        _lastResult.value = result
    }

    fun consumeResult() {
        _lastResult.value = null
    }
}
