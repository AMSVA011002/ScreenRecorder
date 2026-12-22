package com.amsva.screenrecorder.launch

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.amsva.screenrecorder.R

/**
 * Invisible screen used by the quick settings tile, so recording can start
 * without leaving the current app or call.
 */
class QuickStartActivity : ComponentActivity() {
    private val launcher = CaptureLauncher(this) { outcome ->
        if (outcome == LaunchOutcome.AudioPermissionDenied) {
            Toast.makeText(this, R.string.error_audio_permission, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // After a rotation the pending dialog delivers its result to the new instance.
        if (savedInstanceState == null) launcher.launch()
    }
}
