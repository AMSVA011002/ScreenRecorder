package com.amsva.screenrecorder.ui

import java.util.Locale

/** 0:05, 12:34 or 1:02:03. */
fun formatDuration(millis: Long): String {
    val total = millis.coerceAtLeast(0) / 1_000
    val hours = total / 3_600
    val minutes = total % 3_600 / 60
    val seconds = total % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
