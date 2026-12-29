package com.capsopasme.scanner.core.data

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

enum class ExportFormat(val extension: String, val mimeType: String) {
    /** One file for each document. */
    Pdf("pdf", "application/pdf"),

    /** One file for each page. */
    Jpeg("jpg", "image/jpeg"),
    Png("png", "image/png"),
}

enum class PaperSize {
    /** The size of the paper it was scanned from, as far as that can be told from its proportions. */
    AsScanned,
    A4,
    Letter,
}

/** How much of a page's detail is kept. Black-and-white pages in PDFs are small as they are, and never change. */
enum class ExportQuality(internal val longSide: Int, internal val jpegQuality: Int) {
    /** Exactly as it is. */
    High(Int.MAX_VALUE, 92),

    /** 200 dots per inch on A4: good enough to print. */
    Medium(2340, 80),

    /** 140 dots per inch: good enough to read, and easy to send. */
    Small(1640, 60),
}

data class ExportOptions(
    val format: ExportFormat = ExportFormat.Pdf,
    /** PDF only. */
    val paper: PaperSize = PaperSize.AsScanned,
    val quality: ExportQuality = ExportQuality.High,
    /** PDF only: puts the text over the pages invisibly, so that it can be searched and copied. */
    val withText: Boolean = true,
)

/** How something was last exported, which is what is suggested next time. Never fails, like [ScanPreferences]. */
interface ExportPreferences {
    val options: Flow<ExportOptions>

    /** Finishes even if the caller stops waiting. */
    suspend fun update(change: (ExportOptions) -> ExportOptions)
}

internal class StoredExportPreferences @Inject constructor(
    private val store: DataStore<Preferences>,
    @param:ApplicationScope private val scope: CoroutineScope,
) : ExportPreferences {
    override val options: Flow<ExportOptions> = store.data
        .catch { e ->
            if (e !is IOException) throw e
            Log.w(TAG, "The settings cannot be read", e)
            emit(emptyPreferences())
        }
        .map(::read)

    override suspend fun update(change: (ExportOptions) -> ExportOptions) = scope.async {
        try {
            store.edit { preferences ->
                val changed = change(read(preferences))
                preferences[FORMAT] = changed.format.name
                preferences[PAPER] = changed.paper.name
                preferences[QUALITY] = changed.quality.name
                preferences[WITH_TEXT] = changed.withText
            }
        } catch (e: IOException) {
            Log.w(TAG, "The settings cannot be saved", e)
        }
        Unit
    }.await()

    private fun read(preferences: Preferences): ExportOptions {
        val default = ExportOptions()
        return ExportOptions(
            format = ExportFormat.entries.find { it.name == preferences[FORMAT] } ?: default.format,
            paper = PaperSize.entries.find { it.name == preferences[PAPER] } ?: default.paper,
            quality = ExportQuality.entries.find { it.name == preferences[QUALITY] } ?: default.quality,
            withText = preferences[WITH_TEXT] ?: default.withText,
        )
    }

    private companion object {
        const val TAG = "ExportPreferences"
        val FORMAT = stringPreferencesKey("export_format")
        val PAPER = stringPreferencesKey("export_paper")
        val QUALITY = stringPreferencesKey("export_quality")
        val WITH_TEXT = booleanPreferencesKey("export_with_text")
    }
}
