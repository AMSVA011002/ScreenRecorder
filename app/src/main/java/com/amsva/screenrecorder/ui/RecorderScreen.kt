package com.amsva.screenrecorder.ui

import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as SystemIcon
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.amsva.screenrecorder.R
import com.amsva.screenrecorder.call.CallRecordingAccessibilityService
import com.amsva.screenrecorder.data.OptionsStore
import com.amsva.screenrecorder.data.Recording
import com.amsva.screenrecorder.launch.RecordTileService
import com.amsva.screenrecorder.recorder.CaptureWarning
import com.amsva.screenrecorder.recorder.Recorder
import com.amsva.screenrecorder.recorder.RecorderState
import com.amsva.screenrecorder.recorder.RecordingOptions
import com.amsva.screenrecorder.recorder.message
import com.amsva.screenrecorder.recorder.title
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderScreen(
    onRecord: () -> Unit,
    onStop: () -> Unit,
    audioPermissionDenied: Boolean,
    onAudioPermissionMessageShown: () -> Unit,
    recordingsModel: RecordingsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val state by Recorder.state.collectAsStateWithLifecycle()
    val lastResult by Recorder.lastResult.collectAsStateWithLifecycle()
    val recordings by recordingsModel.recordings.collectAsStateWithLifecycle()
    var options by remember { mutableStateOf(OptionsStore.load(context)) }
    var callAccess by remember { mutableStateOf(false) }
    var explainCallAccess by remember { mutableStateOf(false) }
    // Help for Android 13+ "restricted settings" only once turning it on was tried.
    var triedCallAccess by rememberSaveable { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Recording?>(null) }

    // Settings may have changed while we were away, and new recordings may exist.
    LifecycleResumeEffect(Unit) {
        callAccess = CallRecordingAccessibilityService.isEnabled(context)
        recordingsModel.refresh()
        onPauseOrDispose {}
    }
    LaunchedEffect(state == RecorderState.Idle) {
        if (state == RecorderState.Idle) recordingsModel.refresh()
    }

    val noPlayerMessage = stringResource(R.string.error_no_player)
    fun play(uri: Uri) {
        if (!openPlayer(context, uri)) {
            scope.launch { snackbar.showSnackbar(noPlayerMessage) }
        }
    }

    val resultMessage = lastResult?.let { result ->
        when {
            result.error != null -> result.error
            result.mutedMicMillis >= 2_000 ->
                stringResource(R.string.result_saved_muted, formatDuration(result.mutedMicMillis))
            else -> stringResource(R.string.result_saved)
        }
    }
    val playLabel = stringResource(R.string.action_play)
    LaunchedEffect(lastResult) {
        val result = lastResult ?: return@LaunchedEffect
        val choice = snackbar.showSnackbar(
            message = resultMessage.orEmpty(),
            actionLabel = playLabel.takeIf { result.uri != null },
            duration = SnackbarDuration.Long,
        )
        if (choice == SnackbarResult.ActionPerformed) result.uri?.let(::play)
        Recorder.consumeResult()
    }

    val permissionMessage = stringResource(R.string.error_audio_permission)
    val appInfoLabel = stringResource(R.string.action_app_info)
    LaunchedEffect(audioPermissionDenied) {
        if (audioPermissionDenied) {
            val choice = snackbar.showSnackbar(permissionMessage, appInfoLabel, duration = SnackbarDuration.Long)
            if (choice == SnackbarResult.ActionPerformed) openAppInfo(context)
            onAudioPermissionMessageShown()
        }
    }

    val tileAddedMessage = stringResource(R.string.tile_already_added)
    fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestTile(context) { scope.launch { snackbar.showSnackbar(tileAddedMessage) } }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { RecordControl(state, onRecord, onStop) }
            (state as? RecorderState.Recording)?.warning?.let { warning ->
                item { WarningCard(warning) }
            }
            item {
                AudioCard(options, enabled = state == RecorderState.Idle) {
                    options = it
                    OptionsStore.save(context, it)
                }
            }
            item {
                CallCard(
                    callAccess,
                    showRestrictedHelp = triedCallAccess && Build.VERSION.SDK_INT >= 33,
                    onEnable = { explainCallAccess = true },
                    onAddTile = ::addTile,
                )
            }
            item { SectionTitle(R.string.section_recordings) }
            if (recordings.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.recordings_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(recordings, key = { it.uri.toString() }) { recording ->
                RecordingRow(
                    recording,
                    onPlay = { play(recording.uri) },
                    onShare = { share(context, recording.uri) },
                    onDelete = { toDelete = recording },
                )
            }
        }
    }

    toDelete?.let { recording ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_text, recording.name)) },
            confirmButton = {
                TextButton(onClick = {
                    recordingsModel.delete(recording)
                    toDelete = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (explainCallAccess) {
        AlertDialog(
            onDismissRequest = { explainCallAccess = false },
            title = { Text(stringResource(R.string.call_access_dialog_title)) },
            text = { Text(stringResource(R.string.call_access_dialog_text)) },
            confirmButton = {
                TextButton(onClick = {
                    explainCallAccess = false
                    triedCallAccess = true
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text(stringResource(R.string.action_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { explainCallAccess = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun RecordControl(state: RecorderState, onRecord: () -> Unit, onStop: () -> Unit) {
    val recording = state as? RecorderState.Recording
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val label = stringResource(if (recording != null) R.string.record_stop else R.string.record_start)
        Box(
            modifier = Modifier
                .size(136.dp)
                .border(4.dp, RecordRed.copy(alpha = 0.3f), CircleShape)
                .padding(12.dp),
        ) {
            Surface(
                onClick = { if (recording != null) onStop() else onRecord() },
                enabled = recording != null || state == RecorderState.Idle,
                shape = CircleShape,
                color = RecordRed,
                modifier = Modifier.fillMaxSize().semantics { contentDescription = label },
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    when {
                        recording != null ->
                            Box(Modifier.size(40.dp).background(Color.White, RoundedCornerShape(8.dp)))
                        state == RecorderState.Idle ->
                            Box(Modifier.size(52.dp).background(Color.White, CircleShape))
                        else -> CircularProgressIndicator(color = Color.White)
                    }
                }
            }
        }
        if (recording != null) {
            RecordingTimer(recording.startedAtElapsedMs)
            Text(stringResource(R.string.status_recording), color = RecordRed)
        } else {
            val status = when (state) {
                RecorderState.Starting -> R.string.status_starting
                RecorderState.Saving -> R.string.status_saving
                else -> R.string.status_idle
            }
            Text(
                stringResource(status),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// Its own composable, so that only the digits redraw as time passes.
@Composable
private fun RecordingTimer(startedAtElapsedMs: Long) {
    var elapsed by remember(startedAtElapsedMs) {
        mutableLongStateOf(SystemClock.elapsedRealtime() - startedAtElapsedMs)
    }
    LaunchedEffect(startedAtElapsedMs) {
        while (true) {
            elapsed = SystemClock.elapsedRealtime() - startedAtElapsedMs
            delay(1_000 - elapsed % 1_000)
        }
    }
    Text(
        formatDuration(elapsed),
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun WarningCard(warning: CaptureWarning) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null)
            Column {
                Text(stringResource(warning.title()), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(warning.message()), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun Section(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(vertical = 4.dp), content = content)
        }
    }
}

@Composable
private fun AudioCard(options: RecordingOptions, enabled: Boolean, onChange: (RecordingOptions) -> Unit) {
    Section(R.string.section_audio) {
        AudioSwitch(
            icon = R.drawable.ic_volume,
            title = R.string.option_device_audio,
            hint = R.string.option_device_audio_hint,
            checked = options.deviceAudio,
            enabled = enabled,
        ) { onChange(options.copy(deviceAudio = it)) }
        AudioSwitch(
            icon = R.drawable.ic_mic,
            title = R.string.option_microphone,
            hint = R.string.option_microphone_hint,
            checked = options.microphone,
            enabled = enabled,
        ) { onChange(options.copy(microphone = it)) }
    }
}

@Composable
private fun AudioSwitch(
    @DrawableRes icon: Int,
    @StringRes title: Int,
    @StringRes hint: Int,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
    )
}

@Composable
private fun CallCard(
    callAccess: Boolean,
    showRestrictedHelp: Boolean,
    onEnable: () -> Unit,
    onAddTile: () -> Unit,
) {
    Section(R.string.section_calls) {
        ListItem(
            headlineContent = {
                Text(stringResource(if (callAccess) R.string.call_access_on else R.string.call_access_off))
            },
            supportingContent = {
                Text(stringResource(if (callAccess) R.string.call_access_on_hint else R.string.call_access_off_hint))
            },
            leadingContent = {
                Icon(
                    painterResource(if (callAccess) R.drawable.ic_check else R.drawable.ic_call),
                    contentDescription = null,
                    tint = if (callAccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (!callAccess) {
            val context = LocalContext.current
            Row(
                modifier = Modifier.padding(start = 56.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onEnable) { Text(stringResource(R.string.call_access_enable)) }
                if (showRestrictedHelp) {
                    TextButton(onClick = { openAppInfo(context) }) {
                        Text(stringResource(R.string.action_app_info))
                    }
                }
            }
            if (showRestrictedHelp) {
                Text(
                    stringResource(R.string.call_access_restricted_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }
        }
        // The tile starts a recording without leaving the call screen.
        if (Build.VERSION.SDK_INT >= 33) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.tile_prompt_title)) },
                supportingContent = { Text(stringResource(R.string.tile_prompt_hint)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_add_tile), contentDescription = null) },
                trailingContent = {
                    TextButton(onClick = onAddTile) { Text(stringResource(R.string.tile_prompt_add)) }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

@Composable
private fun RecordingRow(recording: Recording, onPlay: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val date = DateUtils.formatDateTime(
        context,
        recording.addedAtMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    val details = formatDuration(recording.durationMillis) + " · " +
        Formatter.formatShortFileSize(context, recording.sizeBytes)
    Card(
        onClick = onPlay,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        ListItem(
            headlineContent = { Text(date) },
            supportingContent = { Text(details) },
            leadingContent = {
                Icon(painterResource(R.drawable.ic_play), contentDescription = stringResource(R.string.action_play))
            },
            trailingContent = {
                Row {
                    IconButton(onClick = onShare) {
                        Icon(painterResource(R.drawable.ic_share), contentDescription = stringResource(R.string.action_share))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.action_delete))
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

// Asks the system to show its own "add this tile?" dialog.
@RequiresApi(33)
private fun requestTile(context: Context, onAlreadyAdded: () -> Unit) {
    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(context, RecordTileService::class.java),
        context.getString(R.string.tile_record),
        SystemIcon.createWithResource(context, R.drawable.ic_record),
        context.mainExecutor,
    ) { result ->
        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) onAlreadyAdded()
    }
}

// Where Android 13+ hides "Allow restricted settings" for apps installed from an APK.
private fun openAppInfo(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )
}

private fun openPlayer(context: Context, uri: Uri): Boolean = try {
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
    true
} catch (_: ActivityNotFoundException) {
    false
}

private fun share(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("video/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}
