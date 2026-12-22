package com.amsva.screenrecorder

import com.amsva.screenrecorder.recorder.AudioClock
import com.amsva.screenrecorder.recorder.PcmFifo
import com.amsva.screenrecorder.recorder.mixToStereo
import com.amsva.screenrecorder.recorder.softClip
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTest {
    private fun PcmFifo.take(count: Int) = ShortArray(count) { -1 }.also { read(it, count) }

    @Test
    fun fifoKeepsOrderAndPadsWithSilence() {
        val fifo = PcmFifo(capacity = 8, samplesPerFrame = 2)
        fifo.write(shortArrayOf(1, 2), 2)
        fifo.write(shortArrayOf(3, 4), 2)

        assertArrayEquals(shortArrayOf(1, 2, 3, 4, 0, 0), fifo.take(6))
        assertEquals(0, fifo.size)
    }

    @Test
    fun fifoDropsOldestWholeFramesWhenFull() {
        val fifo = PcmFifo(capacity = 8, samplesPerFrame = 2)
        fifo.write(shortArrayOf(1, 2, 3, 4, 5, 6), 6)
        fifo.write(shortArrayOf(7, 8, 9, 10), 4)

        assertArrayEquals(shortArrayOf(3, 4, 5, 6, 7, 8, 9, 10), fifo.take(8))
    }

    @Test
    fun fifoKeepsTheNewestPartOfAnOversizedWrite() {
        val fifo = PcmFifo(capacity = 4, samplesPerFrame = 2)
        fifo.write(shortArrayOf(1, 2), 2)
        fifo.write(ShortArray(10) { (it + 1).toShort() }, 10)

        assertArrayEquals(shortArrayOf(7, 8, 9, 10), fifo.take(4))
    }

    @Test
    fun mixAddsAmplifiedMicToBothChannels() {
        val out = ShortArray(4)
        mixToStereo(
            device = shortArrayOf(100, 200, 300, 400),
            mic = shortArrayOf(1000, -1000),
            out = out,
            frames = 2,
            micGain = 2f,
        )
        assertArrayEquals(shortArrayOf(2100, 2200, -1700, -1600), out)
    }

    @Test
    fun mixWorksWithOneSource() {
        val out = ShortArray(2)
        mixToStereo(device = null, mic = shortArrayOf(50), out = out, frames = 1, micGain = 1f)
        assertArrayEquals(shortArrayOf(50, 50), out)

        mixToStereo(device = shortArrayOf(7, -7), mic = null, out = out, frames = 1, micGain = 2f)
        assertArrayEquals(shortArrayOf(7, -7), out)
    }

    @Test
    fun softClipLeavesNormalLevelsAloneAndNeverWraps() {
        assertEquals(12_345.toShort(), softClip(12_345f))
        assertEquals((-20_000).toShort(), softClip(-20_000f))
        assertTrue(softClip(40_000f) in 30_000..32_767)
        assertTrue(softClip(-40_000f) in -32_767..-30_000)
        assertEquals(32_767.toShort(), softClip(1_000_000f))
    }

    @Test
    fun clockIsGaplessAndJumpsOverStalls() {
        val clock = AudioClock(sampleRate = 48_000)
        // 480 frames are 10 ms.
        assertEquals(990_000L, clock.timestampFor(480, nowUs = 1_000_000))
        assertEquals(1_000_000L, clock.timestampFor(480, nowUs = 1_013_000))
        assertEquals(2_990_000L, clock.timestampFor(480, nowUs = 3_000_000))
        assertEquals(3_000_000L, clock.timestampFor(480, nowUs = 3_010_000))
    }
}
