package com.capsopasme.scanner.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.capsopasme.scanner.core.model.PageFilter
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ScanPreferencesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `choices are there again after a restart`() = runBlocking {
        val file = File(folder.root, "settings.preferences_pb")
        suspend fun <T> session(block: suspend (ScanPreferences) -> T): T {
            val scope = CoroutineScope(Dispatchers.IO + Job())
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            return block(StoredScanPreferences(store, scope)).also { scope.coroutineContext.job.cancelAndJoin() }
        }
        assertThat(session { it.options.first() }).isEqualTo(ScanOptions(autoCapture = true, batch = false, filter = PageFilter.Magic))
        session { it.update { options -> options.copy(autoCapture = false, batch = true, filter = PageFilter.BlackWhite) } }
        assertThat(session { it.options.first() }).isEqualTo(ScanOptions(autoCapture = false, batch = true, filter = PageFilter.BlackWhite))
    }

    @Test
    fun `broken storage means defaults, not a crash`() = runBlocking {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("unreadable") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = throw IOException("full")
        }
        val preferences = StoredScanPreferences(broken, CoroutineScope(Dispatchers.IO))
        assertThat(preferences.options.first()).isEqualTo(ScanOptions())
        preferences.update { it.copy(batch = true) }
    }
}
