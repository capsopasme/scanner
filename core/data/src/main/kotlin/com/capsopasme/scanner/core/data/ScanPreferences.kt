package com.capsopasme.scanner.core.data

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.capsopasme.scanner.core.model.PageFilter
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** How the camera was last used, which is how it opens next time. */
data class ScanOptions(
    /** Takes the photo by itself once the page lies still. */
    val autoCapture: Boolean = true,
    /** Keeps the camera open to scan several pages in a row. */
    val batch: Boolean = false,
    /** What new pages are cleaned up with. */
    val filter: PageFilter = PageFilter.Magic,
)

/** Never fails: when storage does, the defaults apply and changes last until the camera is closed. */
interface ScanPreferences {
    val options: Flow<ScanOptions>

    /** Finishes even if the caller stops waiting. */
    suspend fun update(change: (ScanOptions) -> ScanOptions)
}

internal class StoredScanPreferences @Inject constructor(
    private val store: DataStore<Preferences>,
    @param:ApplicationScope private val scope: CoroutineScope,
) : ScanPreferences {
    override val options: Flow<ScanOptions> = store.data
        .catch { e ->
            if (e !is IOException) throw e
            Log.w(TAG, "The settings cannot be read", e)
            emit(emptyPreferences())
        }
        .map(::read)

    override suspend fun update(change: (ScanOptions) -> ScanOptions) = scope.async {
        try {
            store.edit { preferences ->
                val changed = change(read(preferences))
                preferences[AUTO_CAPTURE] = changed.autoCapture
                preferences[BATCH] = changed.batch
                preferences[FILTER] = changed.filter.key
            }
        } catch (e: IOException) {
            Log.w(TAG, "The settings cannot be saved", e)
        }
        Unit
    }.await()

    private fun read(preferences: Preferences): ScanOptions {
        val default = ScanOptions()
        return ScanOptions(
            autoCapture = preferences[AUTO_CAPTURE] ?: default.autoCapture,
            batch = preferences[BATCH] ?: default.batch,
            filter = preferences[FILTER]?.let(PageFilter::of) ?: default.filter,
        )
    }

    private companion object {
        const val TAG = "ScanPreferences"
        val AUTO_CAPTURE = booleanPreferencesKey("scan_auto_capture")
        val BATCH = booleanPreferencesKey("scan_batch")
        val FILTER = stringPreferencesKey("scan_filter")
    }
}
