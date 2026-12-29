package com.capsopasme.scanner.feature.library

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.BackupException
import com.capsopasme.scanner.core.data.Backups
import com.capsopasme.scanner.core.data.RestoreResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal enum class BackupTask { BackUp, Restore }

internal sealed interface BackupState {
    data object Idle : BackupState

    /** [part] is null when nobody knows how much there is to do. */
    data class Running(val task: BackupTask, val part: Float?) : BackupState
    data object BackedUp : BackupState
    data class Restored(val result: RestoreResult) : BackupState

    /** [reason] is null when it is the storage that failed. */
    data class Failed(val reason: BackupException.Reason?) : BackupState
}

@HiltViewModel
internal class BackupViewModel @Inject constructor(private val backups: Backups) : ViewModel() {
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    /** How large a backup would be. */
    val size = flow { emit(backups.size()) }

    private var job: Job? = null

    /** Null when the user did not pick anything. */
    fun backUp(target: Uri?) = run(BackupTask.BackUp, target) { file, onProgress ->
        backups.create(file, onProgress)
        BackupState.BackedUp
    }

    fun restore(source: Uri?) = run(BackupTask.Restore, source) { file, onProgress ->
        BackupState.Restored(backups.restore(file, onProgress))
    }

    private fun run(task: BackupTask, file: Uri?, work: suspend (Uri, onProgress: (Float?) -> Unit) -> BackupState) {
        if (file == null || job?.isActive == true) return
        _state.value = BackupState.Running(task, null)
        job = viewModelScope.launch {
            // In case this is cancelled.
            var end: BackupState = BackupState.Idle
            try {
                end = work(file) { _state.value = BackupState.Running(task, it) }
            } catch (e: IOException) {
                Log.w(TAG, "$task failed", e)
                end = BackupState.Failed((e as? BackupException)?.reason)
            } finally {
                _state.value = end
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun onOutcomeHandled() {
        if (job?.isActive != true) _state.value = BackupState.Idle
    }

    private companion object {
        const val TAG = "BackupViewModel"
    }
}
