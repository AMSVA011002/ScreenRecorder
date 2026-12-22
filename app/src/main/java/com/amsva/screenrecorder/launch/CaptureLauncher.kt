package com.amsva.screenrecorder.launch

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.amsva.screenrecorder.data.OptionsStore
import com.amsva.screenrecorder.recorder.RecorderService

enum class LaunchOutcome { Started, Cancelled, AudioPermissionDenied }

/**
 * Walks through the permissions and the system screen capture consent dialog,
 * then starts the recorder. Create it while the activity is being constructed.
 */
class CaptureLauncher(
    private val activity: ComponentActivity,
    private val onResult: (LaunchOutcome) -> Unit,
) {
    private val permissions =
        activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Notifications are optional; audio permission is not.
            if (audioAllowed()) requestConsent() else onResult(LaunchOutcome.AudioPermissionDenied)
        }

    private val consent =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            Log.d("CaptureLauncher", "Screen capture consent result ${result.resultCode}")
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                RecorderService.start(activity, result.resultCode, data, OptionsStore.load(activity))
                onResult(LaunchOutcome.Started)
            } else {
                onResult(LaunchOutcome.Cancelled)
            }
        }

    fun launch() {
        val wanted = buildList {
            if (OptionsStore.load(activity).anyAudio) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = wanted.filterNot(::granted)
        if (missing.isEmpty()) requestConsent() else permissions.launch(missing.toTypedArray())
    }

    private fun requestConsent() {
        val manager = activity.getSystemService(MediaProjectionManager::class.java)
        // Ask for the whole screen: a single-app capture would miss the call screen.
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        consent.launch(intent)
    }

    private fun audioAllowed() =
        !OptionsStore.load(activity).anyAudio || granted(Manifest.permission.RECORD_AUDIO)

    private fun granted(permission: String) =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
