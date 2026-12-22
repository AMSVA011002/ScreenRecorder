package com.amsva.screenrecorder.recorder

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.IntentCompat
import com.amsva.screenrecorder.MainActivity
import com.amsva.screenrecorder.R
import com.amsva.screenrecorder.call.CallRecordingAccessibilityService
import com.amsva.screenrecorder.data.RecordingStore
import java.util.concurrent.TimeUnit

private const val TAG = "RecorderService"

/**
 * Foreground service that owns a recording from the moment the user grants
 * screen capture until the file is saved.
 */
class RecorderService : Service() {
    private class ActiveRecording(
        val session: CaptureSession,
        val projection: MediaProjection,
        val uri: Uri,
        val file: ParcelFileDescriptor,
        val options: RecordingOptions,
        val startedAtElapsedMs: Long,
        val wakeLock: PowerManager.WakeLock,
    ) {
        var shownWarning: CaptureWarning? = null
    }

    // Start and stop run here, in order, off the main thread.
    private val controlThread = HandlerThread("recorder-control")
    private val encoderThread = HandlerThread("recorder-encoder")
    private lateinit var control: Handler

    private var active: ActiveRecording? = null // Only touched on the control thread.

    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

    private val projectionCallback = object : MediaProjection.Callback() {
        // The user ended screen sharing from the status bar, or the screen locked.
        override fun onStop() {
            finishRecording()
        }
    }

    private val statusTick = object : Runnable {
        override fun run() {
            val recording = active ?: return
            val mode = audioManager.mode
            val status = CaptureStatus(
                micAvailable = recording.session.micAvailable,
                deviceAudioAvailable = recording.session.deviceAudioAvailable,
                micSilenced = recording.session.micSilenced,
                inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION,
                speakerOn = isSpeakerOn(),
            )
            val callAccess = CallRecordingAccessibilityService.isEnabled(this@RecorderService)
            val warning = captureWarning(recording.options, status, callAccess)
            Recorder.updateStatus(status, warning)
            if (warning != recording.shownWarning) {
                recording.shownWarning = warning
                showWarning(recording, warning)
            }
            control.postDelayed(this, 1_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        controlThread.start()
        encoderThread.start()
        control = Handler(controlThread.looper)
        createChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording(intent)
            ACTION_STOP -> control.post {
                if (active == null && Recorder.state.value == RecorderState.Idle) stopSelf()
                finishRecording()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        control.post {
            finishRecording()
            encoderThread.quitSafely()
            controlThread.quitSafely()
        }
        super.onDestroy()
    }

    private fun startRecording(intent: Intent) {
        if (Recorder.state.value != RecorderState.Idle) return
        Recorder.setState(RecorderState.Starting)
        val options = RecordingOptions(
            deviceAudio = intent.getBooleanExtra(EXTRA_DEVICE_AUDIO, true),
            microphone = intent.getBooleanExtra(EXTRA_MICROPHONE, true),
        )
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)

        // Android requires the foreground service to run before the projection is created.
        try {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (options.anyAudio && Build.VERSION.SDK_INT >= 30) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(ONGOING_ID, recordingNotification(SystemClock.elapsedRealtime(), null), type)
        } catch (e: Exception) {
            Log.e(TAG, "Foreground service refused", e)
            end(RecordingResult(null, error = getString(R.string.error_start, e.message)))
            return
        }
        control.post { begin(resultCode, data, options) }
    }

    private fun begin(resultCode: Int, data: Intent?, options: RecordingOptions) {
        var projection: MediaProjection? = null
        var uri: Uri? = null
        var file: ParcelFileDescriptor? = null
        try {
            checkNotNull(data) { "Screen capture permission was not granted" }
            val manager = getSystemService(MediaProjectionManager::class.java)
            val granted = manager.getMediaProjection(resultCode, data)
                ?: error("Screen capture permission was not granted")
            projection = granted
            granted.registerCallback(projectionCallback, control)
            val output = RecordingStore.create(this)
            uri = output
            val descriptor = contentResolver.openFileDescriptor(output, "rw")
                ?: error("Could not open the recording file")
            file = descriptor
            val session = CaptureSession.start(
                context = this,
                projection = granted,
                options = options,
                file = descriptor.fileDescriptor,
                handler = Handler(encoderThread.looper),
                onError = { control.post { finishRecording(getString(R.string.error_encoder)) } },
            )
            val startedAt = SystemClock.elapsedRealtime()
            active = ActiveRecording(session, granted, output, descriptor, options, startedAt, keepScreenOn())
            Recorder.setState(RecorderState.Recording(startedAt, options))
            control.postDelayed(statusTick, 500)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            projection?.unregisterCallback(projectionCallback)
            projection?.stop()
            runCatching { file?.close() }
            uri?.let { RecordingStore.delete(this, it) }
            end(RecordingResult(null, error = getString(R.string.error_start, e.message)))
        }
    }

    private fun finishRecording(error: String? = null) {
        val recording = active ?: return
        active = null
        control.removeCallbacks(statusTick)
        Recorder.setState(RecorderState.Saving)

        val saved = runCatching { recording.session.stop() }
            .onFailure { Log.e(TAG, "Could not finish the file", it) }
            .getOrDefault(false)
        recording.projection.unregisterCallback(projectionCallback)
        runCatching { recording.projection.stop() }
        runCatching { recording.file.close() }
        if (saved) {
            RecordingStore.publish(this, recording.uri)
        } else {
            RecordingStore.delete(this, recording.uri)
        }
        if (recording.wakeLock.isHeld) recording.wakeLock.release()

        end(
            RecordingResult(
                uri = recording.uri.takeIf { saved },
                mutedMicMillis = recording.session.mutedMicMicros / 1_000,
                error = error ?: if (saved) null else getString(R.string.error_empty),
            ),
        )
    }

    private fun end(result: RecordingResult) {
        Recorder.publishResult(result)
        Recorder.setState(RecorderState.Idle)
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifications.cancel(WARNING_ID)
        result.uri?.let { notifications.notify(SAVED_ID, savedNotification(it, result.mutedMicMillis)) }
        stopSelf()
    }

    // Android 15+ stops screen capture when the phone locks, so keep the screen on.
    @Suppress("DEPRECATION")
    private fun keepScreenOn(): PowerManager.WakeLock =
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "ScreenRecorder:recording")
            .apply { acquire(TimeUnit.HOURS.toMillis(6)) }

    private fun isSpeakerOn(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) {
            audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn
        }

    private fun createChannels() {
        notifications.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_RECORDING,
                    getString(R.string.channel_recording),
                    NotificationManager.IMPORTANCE_LOW,
                ),
                // Pops up over the call, but silently: a sound would end up in the recording.
                NotificationChannel(
                    CHANNEL_WARNINGS,
                    getString(R.string.channel_warnings),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    setSound(null, null)
                    enableVibration(false)
                },
            ),
        )
    }

    private fun showWarning(recording: ActiveRecording, warning: CaptureWarning?) {
        notifications.notify(ONGOING_ID, recordingNotification(recording.startedAtElapsedMs, warning))
        if (warning == null) {
            notifications.cancel(WARNING_ID)
            return
        }
        val alert = Notification.Builder(this, CHANNEL_WARNINGS)
            .setSmallIcon(R.drawable.ic_warning)
            .setContentTitle(getString(warning.title()))
            .setContentText(getString(warning.message()))
            .setStyle(Notification.BigTextStyle().bigText(getString(warning.message())))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        notifications.notify(WARNING_ID, alert)
    }

    private fun recordingNotification(startedAtElapsedMs: Long, warning: CaptureWarning?): Notification {
        val startedAtWall = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - startedAtElapsedMs)
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(getString(R.string.notification_recording))
            .setContentText(getString(warning?.title() ?: R.string.notification_hint))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(startedAtWall)
            .setUsesChronometer(true)
            .setContentIntent(openApp())
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stop),
                    getString(R.string.action_stop),
                    stop,
                ).build(),
            )
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    private fun savedNotification(uri: Uri, mutedMicMillis: Long): Notification {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val text = if (mutedMicMillis >= 2_000) {
            getString(R.string.notification_saved_muted, mutedMicMillis / 1_000)
        } else {
            getString(R.string.notification_saved_hint)
        }
        return Notification.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(getString(R.string.notification_saved))
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, 1, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ACTION_STOP = "com.amsva.screenrecorder.STOP"
        private const val ACTION_START = "com.amsva.screenrecorder.START"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val EXTRA_DEVICE_AUDIO = "device_audio"
        private const val EXTRA_MICROPHONE = "microphone"
        private const val CHANNEL_RECORDING = "recording"
        private const val CHANNEL_WARNINGS = "warnings"
        private const val ONGOING_ID = 1
        private const val WARNING_ID = 2
        private const val SAVED_ID = 3

        /** Call with the result of the system's screen capture consent dialog. */
        fun start(context: Context, resultCode: Int, data: Intent, options: RecordingOptions) {
            val intent = Intent(context, RecorderService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_DEVICE_AUDIO, options.deviceAudio)
                .putExtra(EXTRA_MICROPHONE, options.microphone)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecorderService::class.java).setAction(ACTION_STOP))
        }
    }
}
