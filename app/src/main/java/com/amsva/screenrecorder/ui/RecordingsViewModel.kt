package com.amsva.screenrecorder.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amsva.screenrecorder.data.Recording
import com.amsva.screenrecorder.data.RecordingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecordingsViewModel(application: Application) : AndroidViewModel(application) {
    private val _recordings = MutableStateFlow<List<Recording>>(emptyList())
    val recordings = _recordings.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _recordings.value = withContext(Dispatchers.IO) { RecordingStore.list(getApplication<Application>()) }
        }
    }

    fun delete(recording: Recording) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { RecordingStore.delete(getApplication<Application>(), recording.uri) }
            refresh()
        }
    }
}
