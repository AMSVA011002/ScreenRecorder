package com.amsva.screenrecorder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.amsva.screenrecorder.launch.CaptureLauncher
import com.amsva.screenrecorder.launch.LaunchOutcome
import com.amsva.screenrecorder.recorder.RecorderService
import com.amsva.screenrecorder.ui.RecorderScreen
import com.amsva.screenrecorder.ui.ScreenRecorderTheme

class MainActivity : ComponentActivity() {
    private var audioPermissionDenied by mutableStateOf(false)

    private val launcher = CaptureLauncher(this) { outcome ->
        audioPermissionDenied = outcome == LaunchOutcome.AudioPermissionDenied
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScreenRecorderTheme {
                RecorderScreen(
                    onRecord = launcher::launch,
                    onStop = { RecorderService.stop(this) },
                    audioPermissionDenied = audioPermissionDenied,
                    onAudioPermissionMessageShown = { audioPermissionDenied = false },
                )
            }
        }
    }
}
