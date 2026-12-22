package com.amsva.screenrecorder.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Recording(
    val uri: Uri,
    val name: String,
    val addedAtMillis: Long,
    val durationMillis: Long,
    val sizeBytes: Long,
)

/**
 * Recordings live in the shared Movies/ScreenRecorder folder, so they show up in
 * the gallery and survive uninstalling the app. No storage permission is needed.
 */
object RecordingStore {
    private const val FOLDER = "Movies/ScreenRecorder"

    private val collection: Uri
        get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Creates a hidden, pending entry that [publish] makes visible. */
    fun create(context: Context): Uri {
        val name = "Recording_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(collection, values) ?: error("Could not create the recording file")
    }

    fun publish(context: Context, uri: Uri) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        context.contentResolver.update(uri, values, null, null)
    }

    fun delete(context: Context, uri: Uri) {
        runCatching { context.contentResolver.delete(uri, null, null) }
    }

    /** This app's recordings, newest first. */
    fun list(context: Context): List<Recording> {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
        )
        val recordings = mutableListOf<Recording>()
        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf("$FOLDER/"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                recordings += Recording(
                    uri = ContentUris.withAppendedId(collection, cursor.getLong(0)),
                    name = cursor.getString(1).orEmpty(),
                    addedAtMillis = cursor.getLong(2) * 1_000,
                    durationMillis = cursor.getLong(3),
                    sizeBytes = cursor.getLong(4),
                )
            }
        }
        return recordings
    }
}
