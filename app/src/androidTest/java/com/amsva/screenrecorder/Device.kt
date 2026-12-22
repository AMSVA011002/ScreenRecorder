package com.amsva.screenrecorder

import android.app.UiAutomation
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.amsva.screenrecorder.launch.QuickStartActivity
import com.amsva.screenrecorder.recorder.Recorder
import com.amsva.screenrecorder.recorder.RecorderState
import com.amsva.screenrecorder.recorder.RecordingResult
import java.nio.ByteOrder
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Helpers that drive a real device or emulator the way a user would. */
object Device {
    private const val TIMEOUT_MS = 30_000L

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext

    val ui: UiDevice by lazy {
        // UiAutomation normally switches accessibility services off, including ours.
        Configurator.getInstance().setUiAutomationFlags(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        UiDevice.getInstance(instrumentation)
    }

    fun shell(command: String): String = ui.executeShellCommand(command)

    /** Reported by CI as part of the test run. */
    fun report(message: String) {
        Log.i("DeviceTest", message)
    }

    fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $what; ${describeScreen()}" }
            SystemClock.sleep(100)
        }
    }

    private fun describeScreen(): String {
        val texts = ui.findObjects(By.text(Pattern.compile(".+"))).mapNotNull { it.text }.take(20)
        return "${ui.currentPackageName} shows $texts"
    }

    fun tap(selector: BySelector) {
        val target = ui.wait(Until.findObject(selector), TIMEOUT_MS)
            ?: error("Nothing matches $selector; ${describeScreen()}")
        target.click()
    }

    fun openApp() {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        ui.wait(Until.hasObject(By.desc(context.getString(R.string.record_start))), TIMEOUT_MS)
    }

    fun startRecording() {
        openApp()
        tap(By.desc(context.getString(R.string.record_start)))
        allowCapture()
    }

    private val tile = "${context.packageName}/com.amsva.screenrecorder.launch.RecordTileService"

    /** Taps the Quick Settings tile, the way to start without leaving a call. */
    fun startRecordingFromTile() {
        shell("cmd statusbar add-tile $tile")
        // A newly added tile can miss a tap while System UI is setting it up.
        for (attempt in 1..3) {
            shell("cmd statusbar expand-settings")
            SystemClock.sleep(2_000)
            tap(By.text(context.getString(R.string.tile_record)))
            if (ui.wait(Until.hasObject(By.res("android", "button1")), 10_000)) break
            report("no consent dialog after tile tap $attempt")
            shell("cmd statusbar collapse")
            SystemClock.sleep(1_000)
        }
        allowCapture()
    }

    /** Adds the tile and opens Quick Settings once, so System UI sets it up early. */
    fun addTile() {
        shell("cmd statusbar add-tile $tile")
        shell("cmd statusbar expand-settings")
        SystemClock.sleep(3_000)
        shell("cmd statusbar collapse")
    }

    /** Opens what the tile opens, over whatever is on screen. */
    fun startRecordingOverTheScreen() {
        context.startActivity(
            Intent(context, QuickStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        allowCapture()
    }

    fun removeTile() {
        shell("cmd statusbar remove-tile $tile")
    }

    private fun allowCapture() {
        // The system's screen capture consent dialog. A tap can be lost while it
        // is still animating in, so check that the dialog went away.
        for (attempt in 1..3) {
            tap(By.res("android", "button1"))
            if (ui.wait(Until.gone(By.res("android", "button1")), 5_000)) break
            report("consent tap $attempt had no effect")
        }
        waitUntil("recording to start") {
            Recorder.lastResult.value?.error?.let { error(it) }
            Recorder.state.value is RecorderState.Recording
        }
    }

    fun stopRecording(stop: () -> Unit): RecordingResult {
        stop()
        waitUntil("the recording to be saved") {
            Recorder.lastResult.value != null && Recorder.state.value == RecorderState.Idle
        }
        return checkNotNull(Recorder.lastResult.value)
    }

    /** A steady 440 Hz tone, played the way a media app would. */
    fun playTone(): AudioTrack {
        val rate = 48_000
        val samples = ShortArray(rate) { (sin(2 * PI * 440 * it / rate) * 12_000).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(samples.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(samples, 0, samples.size)
        track.setLoopPoints(0, samples.size, -1)
        track.play()
        return track
    }

    /** MIME type to duration in milliseconds for each track of a recording. */
    fun tracks(uri: Uri): Map<String, Long> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            return (0 until extractor.trackCount).associate {
                val format = extractor.getTrackFormat(it)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                mime to format.getLong(MediaFormat.KEY_DURATION) / 1_000
            }
        } finally {
            extractor.release()
        }
    }

    /** Loudest sample in the recording's audio, from 0 (silence) to 32767. */
    fun audioPeak(uri: Uri): Int {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
        }
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var peak = 0
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
                check(SystemClock.elapsedRealtime() < deadline) { "Audio decoding did not finish" }
                if (!inputDone) {
                    val input = decoder.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        val size = extractor.readSampleData(checkNotNull(decoder.getInputBuffer(input)), 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val output = decoder.dequeueOutputBuffer(info, 10_000)
                if (output >= 0) {
                    val buffer = checkNotNull(decoder.getOutputBuffer(output)).order(ByteOrder.nativeOrder())
                    val samples = buffer.asShortBuffer()
                    for (i in 0 until info.size / 2) peak = maxOf(peak, abs(samples.get(i).toInt()))
                    decoder.releaseOutputBuffer(output, false)
                }
            }
            return peak
        } finally {
            decoder.release()
            extractor.release()
        }
    }
}
