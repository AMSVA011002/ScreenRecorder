package com.amsva.screenrecorder

import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.amsva.screenrecorder.Device.context
import com.amsva.screenrecorder.Device.shell
import com.amsva.screenrecorder.call.CallRecordingAccessibilityService
import com.amsva.screenrecorder.data.OptionsStore
import com.amsva.screenrecorder.data.RecordingStore
import com.amsva.screenrecorder.recorder.CaptureWarning
import com.amsva.screenrecorder.recorder.Recorder
import com.amsva.screenrecorder.recorder.RecorderService
import com.amsva.screenrecorder.recorder.RecorderState
import com.amsva.screenrecorder.recorder.RecordingOptions
import com.amsva.screenrecorder.recorder.RecordingResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** End to end: the real app, the real consent dialog and a real phone call. */
@RunWith(AndroidJUnit4::class)
class RecordingTest {
    private val audio = context.getSystemService(AudioManager::class.java)

    @Before
    fun setUp() {
        Device.ui.wakeUp()
        shell("wm dismiss-keyguard")
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        if (Build.VERSION.SDK_INT >= 33) {
            shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        }
        shell("settings delete secure enabled_accessibility_services")
        OptionsStore.save(context, RecordingOptions())
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        Recorder.consumeResult()
    }

    @After
    fun tearDown() {
        if (Recorder.state.value != RecorderState.Idle) {
            RecorderService.stop(context)
            Device.waitUntil("the recorder to stop") { Recorder.state.value == RecorderState.Idle }
        }
        shell("settings delete secure enabled_accessibility_services")
        RecordingStore.list(context).forEach { RecordingStore.delete(context, it.uri) }
    }

    @Test
    fun recordsTheScreenAndDeviceAudio() {
        // Microphone off, so any sound in the file came from the device.
        OptionsStore.save(context, RecordingOptions(deviceAudio = true, microphone = false))
        Device.startRecording()
        val tone = Device.playTone()
        SystemClock.sleep(4_000)
        shell("screencap -p /data/local/tmp/recording.png")

        val result = Device.stopRecording {
            Device.tap(By.desc(context.getString(R.string.record_stop)))
        }
        tone.release()
        SystemClock.sleep(1_000)
        shell("screencap -p /data/local/tmp/home.png")

        assertNull(result.error)
        val uri = checkNotNull(result.uri)
        val tracks = Device.tracks(uri)
        val peak = Device.audioPeak(uri)
        val saved = RecordingStore.list(context).single { it.uri == uri }
        Device.report("screen recording: tracks=$tracks audioPeak=$peak bytes=${saved.sizeBytes}")
        assertTrue("$tracks", checkNotNull(tracks["video/avc"]) >= 3_000)
        assertTrue("$tracks", checkNotNull(tracks["audio/mp4a-latm"]) >= 3_000)
        assertTrue("Device audio is silent: peak $peak", peak > 1_000)
    }

    @Test
    fun withCallAccessTheMicrophoneStaysLiveDuringAPhoneCall() {
        val component = "${context.packageName}/${CallRecordingAccessibilityService::class.java.name}"
        shell("settings put secure enabled_accessibility_services $component")
        shell("settings put secure accessibility_enabled 1")
        Device.waitUntil("call access") { CallRecordingAccessibilityService.isEnabled(context) }
        SystemClock.sleep(2_000)

        val (during, result) = recordThroughAPhoneCall()

        Device.report("call with access: ${during.status} warning=${during.warning} muted=${result.mutedMicMillis}ms")
        assertTrue(during.status.inCall)
        assertTrue(during.status.micAvailable)
        assertFalse("Android muted the microphone", during.status.micSilenced)
        assertTrue("Muted for ${result.mutedMicMillis} ms", result.mutedMicMillis < 1_000)
        assertNotNull(result.uri)
    }

    @Test
    fun withoutCallAccessTheAppReportsThatTheMicrophoneIsMuted() {
        val (during, result) = recordThroughAPhoneCall()

        Device.report("call without access: ${during.status} warning=${during.warning} muted=${result.mutedMicMillis}ms")
        assertTrue(during.status.inCall)
        assertTrue("Expected Android to mute the microphone", during.status.micSilenced)
        assertEquals(CaptureWarning.CallAccessNeeded, during.warning)
        assertTrue("Muted for ${result.mutedMicMillis} ms", result.mutedMicMillis >= 2_000)
    }

    private fun recordThroughAPhoneCall(): Pair<RecorderState.Recording, RecordingResult> {
        Device.startRecording()
        try {
            shell("am start -a android.intent.action.CALL -d tel:5550100")
            Device.waitUntil("the call to start") { audio.mode == AudioManager.MODE_IN_CALL }
            SystemClock.sleep(6_000)
            val during = Recorder.state.value as RecorderState.Recording
            val result = Device.stopRecording { RecorderService.stop(context) }
            return during to result
        } finally {
            shell("input keyevent KEYCODE_ENDCALL")
            Device.waitUntil("the call to end") { audio.mode == AudioManager.MODE_NORMAL }
        }
    }
}
