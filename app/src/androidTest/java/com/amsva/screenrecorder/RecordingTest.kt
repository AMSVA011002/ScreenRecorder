package com.amsva.screenrecorder

import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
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
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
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
        // A slow emulator can report System UI as not responding after booting.
        Device.ui.findObject(By.text("Wait"))?.click()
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
        shell("cmd statusbar collapse")
        Device.ui.findObject(By.text("Stop sharing screen?"))?.let { Device.ui.pressBack() }
        RecordingStore.list(context).forEach { RecordingStore.delete(context, it.uri) }
    }

    companion object {
        // Added once, as a user would add it.
        @BeforeClass
        @JvmStatic
        fun addTile() = Device.addTile()

        @AfterClass
        @JvmStatic
        fun removeTile() = Device.removeTile()
    }

    @Test
    fun recordsTheScreenAndDeviceAudio() {
        // Microphone off, so any sound in the file came from the device.
        OptionsStore.save(context, RecordingOptions(deviceAudio = true, microphone = false))
        Device.startRecording()
        val tone = Device.playTone()
        SystemClock.sleep(4_000)

        val result = Device.stopRecording {
            Device.tap(By.desc(context.getString(R.string.record_stop)))
        }
        tone.release()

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
    fun lockingThePhoneEndsTheRecordingAndKeepsIt() {
        // Android 15 QPR1 and newer stop screen capture when the phone locks.
        assumeTrue(Build.VERSION.SDK_INT >= 36)
        // Emulators have no lock screen until a PIN is set.
        shell("locksettings set-pin 1234")
        val result = try {
            Device.startRecording()
            SystemClock.sleep(3_000)
            Device.stopRecording { shell("input keyevent KEYCODE_SLEEP") }
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("locksettings clear --old 1234")
            shell("wm dismiss-keyguard")
        }

        assertNull(result.error)
        val tracks = Device.tracks(checkNotNull(result.uri))
        Device.report("phone locked: saved tracks=$tracks")
        assertTrue("$tracks", checkNotNull(tracks["video/avc"]) >= 2_000)
    }

    @Test
    fun aRecordingStartedDuringACallIsSavedAfterTheCallEnds() {
        duringAPhoneCall { Device.startRecordingOverTheScreen() }

        // Android 16 asks whether to stop sharing the screen after such a call.
        val asked = Device.ui.wait(Until.hasObject(By.text("Stop sharing")), 5_000)
        val result = Device.stopRecording {
            if (asked) Device.tap(By.text("Stop sharing")) else RecorderService.stop(context)
        }
        Device.report("after the call: asked to stop sharing=$asked error=${result.error}")
        assertNull(result.error)
        assertNotNull(result.uri)
    }

    @Test
    fun withCallAccessTheMicStaysLiveWhenACallComesDuringARecording() {
        enableCallAccess()
        Device.startRecording()
        val (during, result) = duringAPhoneCall { statusAndResult() }
        assertMicStayedLive("recording then call", during, result)
    }

    @Test
    fun withCallAccessTheMicStaysLiveWhenTheTileStartsRecordingDuringACall() {
        enableCallAccess()
        val (during, result) = duringAPhoneCall {
            Device.startRecordingFromTile()
            statusAndResult()
        }
        assertMicStayedLive("tile during call", during, result)
    }

    @Test
    fun withoutCallAccessTheAppReportsThatTheMicrophoneIsMuted() {
        // Microphone only: Android 10 decides per app, so allowed device audio
        // capture would keep the microphone open there too. Recording starts
        // during the call because Android 10 does not recheck when a call begins.
        OptionsStore.save(context, RecordingOptions(deviceAudio = false, microphone = true))
        val (during, result) = duringAPhoneCall {
            Device.startRecordingFromTile()
            statusAndResult()
        }

        report("call without access", during, result)
        assertTrue(during.status.inCall)
        assertTrue("Expected Android to mute the microphone", during.status.micSilenced)
        assertEquals(CaptureWarning.CallAccessNeeded, during.warning)
        assertTrue("Muted for ${result.mutedMicMillis} ms", result.mutedMicMillis >= 2_000)
    }

    private fun enableCallAccess() {
        val component = "${context.packageName}/${CallRecordingAccessibilityService::class.java.name}"
        shell("settings put secure enabled_accessibility_services $component")
        shell("settings put secure accessibility_enabled 1")
        Device.waitUntil("call access") { CallRecordingAccessibilityService.isEnabled(context) }
        SystemClock.sleep(2_000)
    }

    private fun <T> duringAPhoneCall(block: () -> T): T {
        try {
            shell("am start -a android.intent.action.CALL -d tel:5550100")
            Device.waitUntil("the call to start") { audio.mode == AudioManager.MODE_IN_CALL }
            SystemClock.sleep(3_000) // Let the call screen settle.
            return block()
        } finally {
            shell("input keyevent KEYCODE_ENDCALL")
            Device.waitUntil("the call to end") { audio.mode == AudioManager.MODE_NORMAL }
        }
    }

    private fun statusAndResult(): Pair<RecorderState.Recording, RecordingResult> {
        SystemClock.sleep(6_000)
        val during = Recorder.state.value as RecorderState.Recording
        return during to Device.stopRecording { RecorderService.stop(context) }
    }

    private fun report(name: String, during: RecorderState.Recording, result: RecordingResult) {
        Device.report("$name: ${during.status} warning=${during.warning} muted=${result.mutedMicMillis}ms")
    }

    private fun assertMicStayedLive(name: String, during: RecorderState.Recording, result: RecordingResult) {
        report("call with access, $name", during, result)
        assertTrue(during.status.inCall)
        assertTrue(during.status.micAvailable)
        assertFalse("Android muted the microphone", during.status.micSilenced)
        assertTrue("Muted for ${result.mutedMicMillis} ms", result.mutedMicMillis < 1_000)
        assertNotNull(result.uri)
    }
}
