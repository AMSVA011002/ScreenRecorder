package com.amsva.screenrecorder.recorder

import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.tanh

/**
 * Fixed-capacity queue of interleaved 16-bit PCM.
 *
 * Used to line up the secondary audio source with the primary one. When it is
 * full the oldest frames are dropped, so clock drift between the two sources
 * can never turn into unbounded delay.
 */
class PcmFifo(private val capacity: Int, private val samplesPerFrame: Int) {
    private val buffer = ShortArray(capacity)
    private var head = 0

    var size = 0
        private set

    init {
        require(capacity > 0 && capacity % samplesPerFrame == 0) {
            "capacity must be a positive multiple of samplesPerFrame"
        }
    }

    fun write(source: ShortArray, count: Int) {
        val overflow = size + count - capacity
        if (overflow > 0) {
            // Drop whole frames only, otherwise left and right would swap.
            val drop = minOf(size, roundUpToFrame(overflow))
            head = (head + drop) % capacity
            size -= drop
        }
        // If one write is larger than the whole queue, keep only its newest part.
        val start = maxOf(0, count - capacity)
        for (i in start until count) {
            buffer[(head + size) % capacity] = source[i]
            size++
        }
    }

    /** Fills exactly [count] samples of [target], padding with silence. */
    fun read(target: ShortArray, count: Int) {
        val available = minOf(count, size)
        for (i in 0 until available) {
            target[i] = buffer[(head + i) % capacity]
        }
        target.fill(0, available, count)
        head = (head + available) % capacity
        size -= available
    }

    private fun roundUpToFrame(samples: Int) =
        (samples + samplesPerFrame - 1) / samplesPerFrame * samplesPerFrame
}

/**
 * Mixes mono microphone audio into stereo device audio.
 *
 * Either source may be null. [out] receives `frames * 2` samples.
 */
fun mixToStereo(
    device: ShortArray?,
    mic: ShortArray?,
    out: ShortArray,
    frames: Int,
    micGain: Float,
) {
    for (frame in 0 until frames) {
        val voice = if (mic != null) mic[frame] * micGain else 0f
        val left = frame * 2
        val right = left + 1
        out[left] = softClip(voice + (device?.get(left)?.toInt() ?: 0))
        out[right] = softClip(voice + (device?.get(right)?.toInt() ?: 0))
    }
}

private const val FULL_SCALE = 32767f
private const val KNEE = FULL_SCALE * 0.8f

/** Passes normal levels through unchanged and rounds off peaks instead of wrapping or hard clipping. */
fun softClip(sample: Float): Short {
    val magnitude = abs(sample)
    if (magnitude <= KNEE) return sample.toInt().toShort()
    val headroom = FULL_SCALE - KNEE
    val limited = KNEE + headroom * tanh((magnitude - KNEE) / headroom)
    return (sign(sample) * limited).toInt().toShort()
}
