package com.amsva.screenrecorder

import com.amsva.screenrecorder.recorder.CaptureStatus
import com.amsva.screenrecorder.recorder.CaptureWarning
import com.amsva.screenrecorder.recorder.RecordingOptions
import com.amsva.screenrecorder.recorder.VideoSize
import com.amsva.screenrecorder.recorder.captureWarning
import com.amsva.screenrecorder.recorder.fitVideoSize
import com.amsva.screenrecorder.recorder.videoBitRate
import com.amsva.screenrecorder.ui.formatDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecorderLogicTest {
    private val both = RecordingOptions()
    private val call = CaptureStatus(inCall = true, speakerOn = true)

    @Test
    fun noWarningWhenEverythingIsRecorded() {
        assertNull(captureWarning(both, CaptureStatus(), callAccessEnabled = false))
        assertNull(captureWarning(both, call, callAccessEnabled = true))
    }

    @Test
    fun warnsAboutCallProblems() {
        assertEquals(
            CaptureWarning.CallAccessNeeded,
            captureWarning(both, call.copy(micSilenced = true), callAccessEnabled = false),
        )
        assertEquals(
            CaptureWarning.MicMuted,
            captureWarning(both, call.copy(micSilenced = true), callAccessEnabled = true),
        )
        assertEquals(
            CaptureWarning.SpeakerOff,
            captureWarning(both, call.copy(speakerOn = false), callAccessEnabled = true),
        )
        assertEquals(
            CaptureWarning.MicOffDuringCall,
            captureWarning(both.copy(microphone = false), call, callAccessEnabled = true),
        )
    }

    @Test
    fun warnsAboutSourcesThatFailedOnlyWhenTheyWereWanted() {
        assertEquals(
            CaptureWarning.AudioUnavailable,
            captureWarning(both, CaptureStatus(deviceAudioAvailable = false), callAccessEnabled = false),
        )
        assertNull(
            captureWarning(
                both.copy(deviceAudio = false),
                CaptureStatus(deviceAudioAvailable = false),
                callAccessEnabled = false,
            ),
        )
    }

    @Test
    fun videoFitsInside1080pKeepingTheShape() {
        assertEquals(VideoSize(864, 1920), fitVideoSize(1080, 2400, 1920, 1080))
        assertEquals(VideoSize(1920, 864), fitVideoSize(2400, 1080, 1920, 1080))
        assertEquals(VideoSize(864, 1920), fitVideoSize(1440, 3200, 1920, 1080))
        assertEquals(VideoSize(720, 1280), fitVideoSize(720, 1280, 1920, 1080))
        assertEquals(VideoSize(1072, 1920), fitVideoSize(1080, 1920, 1920, 1080, 16, 16))
    }

    @Test
    fun bitRateScalesWithSizeWithinLimits() {
        assertEquals(7_464_960, videoBitRate(VideoSize(1080, 1920), 30))
        assertEquals(2_000_000, videoBitRate(VideoSize(320, 480), 30))
        assertEquals(12_000_000, videoBitRate(VideoSize(2160, 3840), 30))
    }

    @Test
    fun durationsReadLikeAClock() {
        assertEquals("0:00", formatDuration(-5))
        assertEquals("0:05", formatDuration(5_999))
        assertEquals("12:34", formatDuration(754_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
    }
}
