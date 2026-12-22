package com.amsva.screenrecorder.recorder

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.util.Log
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val TAG = "VideoEncoder"
private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
private const val FRAME_RATE = 30

/** Hardware H.264 encoder fed directly by the virtual display's surface. */
internal class VideoEncoder private constructor(
    private val codec: MediaCodec,
    val size: VideoSize,
    private val writer: Mp4Writer,
    handler: Handler,
    format: MediaFormat,
    onFailure: () -> Unit,
) {
    private val endOfStream = CountDownLatch(1)
    private var track = -1
    val inputSurface: Surface

    init {
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                track = writer.addTrack(format)
            }

            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                val buffer = codec.getOutputBuffer(index)
                // Writing fails when storage runs out, for example. Keep what is saved.
                val written = runCatching {
                    if (buffer != null && track >= 0) writer.write(track, buffer, info)
                }
                codec.releaseOutputBuffer(index, false)
                written.onFailure {
                    Log.e(TAG, "Could not write video", it)
                    onFailure()
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) endOfStream.countDown()
            }

            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                Log.e(TAG, "Encoder failed", e)
                endOfStream.countDown()
                onFailure()
            }
        }, handler)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = codec.createInputSurface()
    }

    /** Flushes remaining frames. Must not be called on the callback handler's thread. */
    fun finish() {
        runCatching {
            codec.signalEndOfInputStream()
            endOfStream.await(3, TimeUnit.SECONDS)
            codec.stop()
        }.onFailure { Log.w(TAG, "Encoder did not stop cleanly", it) }
        release()
    }

    fun release() {
        runCatching { codec.release() }
        inputSurface.release()
    }

    companion object {
        /** Starts an encoder at the largest size (up to 1080p) this device can actually encode. */
        fun start(
            displayWidth: Int,
            displayHeight: Int,
            writer: Mp4Writer,
            handler: Handler,
            onFailure: () -> Unit,
        ): VideoEncoder {
            var failure: Exception? = null
            for ((longSide, shortSide) in listOf(1920 to 1080, 1280 to 720, 854 to 480)) {
                val codec = MediaCodec.createEncoderByType(MIME)
                try {
                    val capabilities = codec.codecInfo.getCapabilitiesForType(MIME).videoCapabilities
                        ?: error("No video capabilities")
                    val size = fitVideoSize(
                        displayWidth, displayHeight, longSide, shortSide,
                        capabilities.widthAlignment, capabilities.heightAlignment,
                    )
                    if (!capabilities.isSizeSupported(size.width, size.height)) {
                        codec.release()
                        continue
                    }
                    val bitRate = capabilities.bitrateRange.clamp(videoBitRate(size, FRAME_RATE))
                    val encoder = VideoEncoder(codec, size, writer, handler, format(size, bitRate), onFailure)
                    codec.start()
                    return encoder
                } catch (e: Exception) {
                    Log.w(TAG, "Encoder rejected ${longSide}x$shortSide", e)
                    failure = e
                    codec.release()
                }
            }
            throw IllegalStateException("No supported video size", failure)
        }

        private fun format(size: VideoSize, bitRate: Int) =
            MediaFormat.createVideoFormat(MIME, size.width, size.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                // High refresh rate screens would otherwise double the file size.
                setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FRAME_RATE.toFloat())
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / FRAME_RATE * 3)
            }
    }
}
