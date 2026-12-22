package com.amsva.screenrecorder.recorder

data class VideoSize(val width: Int, val height: Int)

/**
 * Fits the display inside [maxLongSide] x [maxShortSide] (in either
 * orientation) keeping its aspect ratio, then rounds down to the encoder's
 * alignment.
 */
fun fitVideoSize(
    displayWidth: Int,
    displayHeight: Int,
    maxLongSide: Int,
    maxShortSide: Int,
    widthAlignment: Int = 2,
    heightAlignment: Int = 2,
): VideoSize {
    val scale = minOf(
        1.0,
        maxLongSide.toDouble() / maxOf(displayWidth, displayHeight),
        maxShortSide.toDouble() / minOf(displayWidth, displayHeight),
    )
    fun align(value: Double, alignment: Int) =
        maxOf(alignment, (value + 0.001).toInt() / alignment * alignment)
    return VideoSize(
        align(displayWidth * scale, widthAlignment),
        align(displayHeight * scale, heightAlignment),
    )
}

/** Screen content compresses well, so about 0.12 bits per pixel looks sharp. */
fun videoBitRate(size: VideoSize, frameRate: Int): Int =
    (size.width.toLong() * size.height * frameRate * 12 / 100)
        .coerceIn(2_000_000L, 12_000_000L)
        .toInt()
