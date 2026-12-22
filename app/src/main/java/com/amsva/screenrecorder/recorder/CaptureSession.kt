package com.amsva.screenrecorder.recorder

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.util.DisplayMetrics
import android.view.Display
import java.io.FileDescriptor

/** One recording: screen to H.264, audio to AAC, both written into one MP4. */
internal class CaptureSession private constructor(
    private val writer: Mp4Writer,
    private val video: VideoEncoder,
    private val audio: AudioCapture?,
    private val display: VirtualDisplay,
    private val options: RecordingOptions,
) {
    val micAvailable get() = options.microphone && audio?.micAvailable == true
    val deviceAudioAvailable get() = options.deviceAudio && audio?.deviceAudioAvailable == true
    val micSilenced get() = audio?.micSilenced == true
    val mutedMicMicros get() = audio?.mutedMicMicros ?: 0L

    /** Stops capture and finishes the file. Returns false if nothing usable was written. */
    fun stop(): Boolean {
        val endTimeUs = System.nanoTime() / 1_000
        display.release()
        audio?.stop()
        video.finish()
        return writer.close(endTimeUs)
    }

    companion object {
        /**
         * Starts recording into [file]. [handler] receives encoder callbacks and
         * must not be the thread that later calls [stop].
         */
        fun start(
            context: Context,
            projection: MediaProjection,
            options: RecordingOptions,
            file: FileDescriptor,
            handler: Handler,
            onError: () -> Unit,
        ): CaptureSession {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION") // Works from a service on every supported version.
            context.getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY)
                .getRealMetrics(metrics)

            val writer = Mp4Writer(file, if (options.anyAudio) 2 else 1, System.nanoTime() / 1_000)
            val video = VideoEncoder.start(metrics.widthPixels, metrics.heightPixels, writer, handler, onError)
            var audio: AudioCapture? = null
            try {
                if (options.anyAudio) {
                    audio = AudioCapture.create(options, projection, writer)?.takeIf { it.start() }
                    if (audio == null) writer.dropExpectedTrack()
                }
                val display = projection.createVirtualDisplay(
                    "ScreenRecorder",
                    video.size.width,
                    video.size.height,
                    metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    video.inputSurface,
                    null,
                    null,
                ) ?: error("Android refused to mirror the screen")
                return CaptureSession(writer, video, audio, display, options)
            } catch (e: Exception) {
                audio?.stop()
                video.release()
                writer.close(System.nanoTime() / 1_000)
                throw e
            }
        }
    }
}
