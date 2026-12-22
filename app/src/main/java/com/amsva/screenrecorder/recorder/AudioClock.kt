package com.amsva.screenrecorder.recorder

/**
 * Presentation timestamps for a continuous PCM stream, on the same monotonic
 * clock the video frames use.
 *
 * Timestamps advance by sample count so audio stays gapless. If the source
 * stalls (which can happen when the audio route changes mid call), the clock
 * jumps forward so audio does not slide ahead of the video.
 */
class AudioClock(private val sampleRate: Int, private val maxLagUs: Long = 500_000L) {
    private var anchorUs = 0L
    private var started = false
    private var framesEmitted = 0L

    /** Returns the timestamp of a chunk of [frames] that finished being read at [nowUs]. */
    fun timestampFor(frames: Int, nowUs: Long): Long {
        val chunkUs = frames * 1_000_000L / sampleRate
        if (!started) {
            anchorUs = nowUs - chunkUs
            started = true
        }
        var timestampUs = anchorUs + framesEmitted * 1_000_000L / sampleRate
        val lagUs = nowUs - chunkUs - timestampUs
        if (lagUs > maxLagUs) {
            anchorUs += lagUs
            timestampUs += lagUs
        }
        framesEmitted += frames
        return timestampUs
    }
}
