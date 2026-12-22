package com.amsva.screenrecorder.recorder

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Thread-safe wrapper around [MediaMuxer] for one video and an optional audio track.
 *
 * MediaMuxer can only start once every track has been added, so samples that
 * arrive earlier are held back. Timestamps are rebased to the start of the
 * recording and forced to increase within each track.
 */
internal class Mp4Writer(
    fileDescriptor: FileDescriptor,
    private var expectedTracks: Int,
    private val baseTimeUs: Long,
) {
    private class Sample(val track: Int, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private val muxer = MediaMuxer(fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val lastTimestamps = mutableMapOf<Int, Long>()
    private val pending = mutableListOf<Sample>()
    private var addedTracks = 0
    private var videoTrack = -1
    private var videoSamples = 0
    private var started = false
    private var closed = false

    @Synchronized
    fun addTrack(format: MediaFormat): Int {
        check(!started && !closed) { "Tracks must be added before the muxer starts" }
        val track = muxer.addTrack(format)
        addedTracks++
        if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) videoTrack = track
        startIfReady()
        return track
    }

    /** Called when a planned track will never arrive, for example when audio capture fails. */
    @Synchronized
    fun dropExpectedTrack() {
        expectedTracks--
        startIfReady()
    }

    @Synchronized
    fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (closed || info.size <= 0 || info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
        val timestamp = maxOf(
            info.presentationTimeUs - baseTimeUs,
            (lastTimestamps[track] ?: -1L) + 1,
        )
        lastTimestamps[track] = timestamp
        data.position(info.offset)
        data.limit(info.offset + info.size)
        val rebased = MediaCodec.BufferInfo()
        rebased.set(0, info.size, timestamp, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
        if (started) {
            muxer.writeSampleData(track, data.slice(), rebased)
        } else {
            val copy = ByteBuffer.allocateDirect(info.size)
            copy.put(data)
            copy.flip()
            pending += Sample(track, copy, rebased)
        }
        if (track == videoTrack) videoSamples++
    }

    /**
     * Finishes the file. [endTimeUs] is when recording stopped, so a screen that
     * stayed still at the end keeps its full duration. Returns false if the file
     * has no usable video.
     */
    @Synchronized
    fun close(endTimeUs: Long): Boolean {
        if (closed) return false
        if (!started && videoSamples > 0) {
            expectedTracks = addedTracks
            startIfReady()
        }
        closed = true
        var complete = started && videoSamples > 0
        if (started) {
            complete = runCatching {
                markEndOfVideo(endTimeUs - baseTimeUs)
                muxer.stop()
            }.isSuccess && complete
        }
        runCatching { muxer.release() }
        return complete
    }

    // An empty end-of-stream sample sets the duration of the last frame.
    private fun markEndOfVideo(endUs: Long) {
        val last = lastTimestamps[videoTrack] ?: return
        if (endUs <= last) return
        val info = MediaCodec.BufferInfo()
        info.set(0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        muxer.writeSampleData(videoTrack, ByteBuffer.allocate(0), info)
    }

    private fun startIfReady() {
        if (started || closed || addedTracks == 0 || addedTracks < expectedTracks) return
        muxer.start()
        started = true
        pending.forEach { muxer.writeSampleData(it.track, it.data, it.info) }
        pending.clear()
    }
}
