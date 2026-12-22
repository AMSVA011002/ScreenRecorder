package com.amsva.screenrecorder.launch

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.amsva.screenrecorder.R
import com.amsva.screenrecorder.recorder.Recorder
import com.amsva.screenrecorder.recorder.RecorderService
import com.amsva.screenrecorder.recorder.RecorderState
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "RecordTile"

/** Start and stop recording from Quick Settings, even in the middle of a call. */
class RecordTileService : TileService() {
    private val scope = MainScope()
    private var listening: Job? = null

    override fun onStartListening() {
        Log.d(TAG, "Listening")
        listening?.cancel()
        listening = scope.launch { Recorder.state.collect { render(it) } }
    }

    override fun onStopListening() {
        listening?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        Log.d(TAG, "Clicked while ${Recorder.state.value}")
        when (Recorder.state.value) {
            is RecorderState.Recording -> RecorderService.stop(this)
            RecorderState.Idle -> {
                val intent = Intent(this, QuickStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 34) {
                    val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                    startActivityAndCollapse(pending)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            }
            else -> Unit
        }
    }

    private fun render(state: RecorderState) {
        val tile = qsTile ?: return
        val recording = state is RecorderState.Recording
        tile.state = if (recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (recording) R.string.tile_stop else R.string.tile_record)
        tile.updateTile()
    }
}
