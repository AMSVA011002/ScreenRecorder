package com.amsva.screenrecorder.recorder

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Process
import android.util.Log
import java.nio.ByteOrder

private const val TAG = "AudioCapture"
private const val SAMPLE_RATE = 48_000
private const val CHUNK_FRAMES = 1024

// VOICE_RECOGNITION is recorded at a low level; +6 dB keeps voices audible.
private const val MIC_GAIN = 2f

/**
 * Records the microphone and other apps' playback, mixes them and encodes AAC
 * on a dedicated thread.
 */
internal class AudioCapture private constructor(
    @Volatile private var mic: AudioRecord?,
    @Volatile private var device: AudioRecord?,
    private val writer: Mp4Writer,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** True while Android is feeding the microphone silence (another app has priority). */
    @Volatile var micSilenced = false
        private set

    @Volatile var mutedMicMicros = 0L
        private set

    val micAvailable get() = mic != null
    val deviceAudioAvailable get() = device != null

    /** Starts the sources, dropping any that refuse. Returns false if none could start. */
    fun start(): Boolean {
        mic = mic?.startOrRelease("microphone")
        device = device?.startOrRelease("device audio")
        if (mic == null && device == null) return false
        running = true
        thread = Thread(::record, "audio-capture").apply { start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(3_000)
        thread = null
    }

    private fun AudioRecord.startOrRelease(name: String): AudioRecord? {
        val started = runCatching { startRecording() }.isSuccess &&
            recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (started) return this
        Log.w(TAG, "Could not start $name")
        release()
        return null
    }

    private fun record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val encoder = try {
            AacEncoder(writer)
        } catch (e: Exception) {
            Log.e(TAG, "AAC encoder unavailable", e)
            writer.dropExpectedTrack()
            releaseSources()
            return
        }

        val micBuffer = ShortArray(CHUNK_FRAMES)
        val deviceBuffer = ShortArray(CHUNK_FRAMES * 2)
        val scratch = ShortArray(CHUNK_FRAMES * 2)
        val mixed = ShortArray(CHUNK_FRAMES * 2)
        // Holds up to 200 ms of device audio while waiting for the matching mic samples.
        val deviceQueue = PcmFifo(capacity = SAMPLE_RATE / 5 * 2, samplesPerFrame = 2)
        val clock = AudioClock(SAMPLE_RATE)
        var chunks = 0

        try {
            while (running) {
                val micRecord = mic
                val deviceRecord = device
                val frames: Int
                if (micRecord != null) {
                    // The mic paces the loop; device audio is drained without blocking.
                    frames = micRecord.read(micBuffer, 0, CHUNK_FRAMES)
                    if (frames < 0) {
                        Log.w(TAG, "Microphone stopped: $frames")
                        mic = null
                        micRecord.release()
                        continue
                    }
                    if (deviceRecord != null) {
                        while (true) {
                            val read = deviceRecord.read(scratch, 0, scratch.size, AudioRecord.READ_NON_BLOCKING)
                            if (read <= 0) break
                            deviceQueue.write(scratch, read)
                        }
                        deviceQueue.read(deviceBuffer, frames * 2)
                    }
                } else if (deviceRecord != null) {
                    val read = deviceRecord.read(deviceBuffer, 0, deviceBuffer.size)
                    if (read < 0) break
                    frames = read / 2
                } else {
                    break
                }
                if (frames == 0) continue

                mixToStereo(
                    device = if (deviceRecord != null) deviceBuffer else null,
                    mic = if (micRecord != null) micBuffer else null,
                    out = mixed,
                    frames = frames,
                    micGain = MIC_GAIN,
                )
                encoder.encode(mixed, frames, clock.timestampFor(frames, System.nanoTime() / 1_000))

                if (micRecord != null) {
                    // Android reports silencing through the recording configuration.
                    if (chunks++ % 16 == 0) {
                        micSilenced = micRecord.activeRecordingConfiguration?.isClientSilenced == true
                    }
                    if (micSilenced) mutedMicMicros += frames * 1_000_000L / SAMPLE_RATE
                }
            }
            encoder.finish(clock.timestampFor(0, System.nanoTime() / 1_000))
        } catch (e: Exception) {
            Log.e(TAG, "Audio capture failed", e)
        } finally {
            encoder.release()
            releaseSources()
        }
    }

    private fun releaseSources() {
        listOfNotNull(mic, device).forEach {
            runCatching { it.stop() }
            it.release()
        }
    }

    private class AacEncoder(private val writer: Mp4Writer) {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        private val info = MediaCodec.BufferInfo()
        private var track = -1

        init {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * 4)
            }
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
            } catch (e: Exception) {
                codec.release()
                throw e
            }
        }

        fun encode(pcm: ShortArray, frames: Int, timestampUs: Long) {
            val total = frames * 2
            var offset = 0
            while (offset < total) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index < 0) {
                    drain()
                    continue
                }
                val input = codec.getInputBuffer(index) ?: error("Missing input buffer")
                input.clear()
                val shorts = input.order(ByteOrder.nativeOrder()).asShortBuffer()
                val count = minOf(total - offset, shorts.remaining())
                shorts.put(pcm, offset, count)
                val chunkTime = timestampUs + offset / 2 * 1_000_000L / SAMPLE_RATE
                codec.queueInputBuffer(index, 0, count * 2, chunkTime, 0)
                offset += count
            }
            drain()
        }

        fun finish(timestampUs: Long) {
            var index = codec.dequeueInputBuffer(100_000)
            var attempts = 0
            while (index < 0 && attempts++ < 10) {
                drain()
                index = codec.dequeueInputBuffer(100_000)
            }
            if (index < 0) return
            codec.queueInputBuffer(index, 0, 0, timestampUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(untilEndOfStream = true)
        }

        private fun drain(untilEndOfStream: Boolean = false) {
            var idleRounds = 0
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (untilEndOfStream) 10_000 else 0)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = writer.addTrack(codec.outputFormat)
                } else if (index >= 0) {
                    val output = codec.getOutputBuffer(index)
                    if (output != null && track >= 0) writer.write(track, output, info)
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (!untilEndOfStream || idleRounds++ > 100) {
                    return
                }
            }
        }

        fun release() {
            runCatching { codec.stop() }
            codec.release()
        }
    }

    companion object {
        /**
         * Builds the requested sources. The caller must hold RECORD_AUDIO.
         * Returns null if neither source can be created.
         */
        fun create(options: RecordingOptions, projection: MediaProjection, writer: Mp4Writer): AudioCapture? {
            val mic = if (options.microphone) createSource("microphone") { microphone() } else null
            val device = if (options.deviceAudio) createSource("device audio") { playback(projection) } else null
            return if (mic == null && device == null) null else AudioCapture(mic, device, writer)
        }

        private fun createSource(name: String, build: () -> AudioRecord): AudioRecord? = try {
            val record = build()
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record
            } else {
                record.release()
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "No $name capture", e)
            null
        }

        // VOICE_RECOGNITION is the source Android keeps delivering during a call to
        // apps with an enabled accessibility service. VOICE_COMMUNICATION would be
        // "privacy sensitive" and could mute the call app instead.
        @SuppressLint("MissingPermission")
        private fun microphone() = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_MONO))
            .setBufferSizeInBytes(bufferSize(AudioFormat.CHANNEL_IN_MONO, channels = 1))
            .build()

        // Only media, games and unknown usage may be captured; Android never
        // exposes call audio through playback capture.
        @SuppressLint("MissingPermission")
        private fun playback(projection: MediaProjection) = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(
                AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build(),
            )
            .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_STEREO))
            .setBufferSizeInBytes(bufferSize(AudioFormat.CHANNEL_IN_STEREO, channels = 2))
            .build()

        private fun pcm(channelMask: Int) = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(channelMask)
            .build()

        private fun bufferSize(channelMask: Int, channels: Int) = 4 * maxOf(
            AudioRecord.getMinBufferSize(SAMPLE_RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT),
            CHUNK_FRAMES * channels * 2,
        )
    }
}
