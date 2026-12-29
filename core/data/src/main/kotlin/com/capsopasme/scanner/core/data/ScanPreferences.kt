package com.capsopasme.scanner.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** How the camera was last used, which is how it opens next time. */
data class ScanOptions(
    /** Takes the photo by itself once the page lies still. */
    val autoCapture: Boolean = true,
    /** Keeps the camera open to scan several pages in a row. */
    val batch: Boolean = false,
)

interface ScanPreferences {
    val options: Flow<ScanOptions>

    suspend fun update(change: (ScanOptions) -> ScanOptions)
}

internal class StoredScanPreferences @Inject constructor(private val store: DataStore<Preferences>) : ScanPreferences {
    override val options: Flow<ScanOptions> = store.data.map(::read)

    override suspend fun update(change: (ScanOptions) -> ScanOptions) {
        store.edit { preferences ->
            val changed = change(read(preferences))
            preferences[AUTO_CAPTURE] = changed.autoCapture
            preferences[BATCH] = changed.batch
        }
    }

    private fun read(preferences: Preferences): ScanOptions {
        val default = ScanOptions()
        return ScanOptions(
            autoCapture = preferences[AUTO_CAPTURE] ?: default.autoCapture,
            batch = preferences[BATCH] ?: default.batch,
        )
    }

    private companion object {
        val AUTO_CAPTURE = booleanPreferencesKey("scan_auto_capture")
        val BATCH = booleanPreferencesKey("scan_batch")
    }
}
