package com.capsopasme.scanner.feature.library

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.capsopasme.scanner.core.data.BackupException
import com.capsopasme.scanner.core.data.Backups
import com.capsopasme.scanner.core.data.RestoreResult
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupViewModelTest {
    private val backups = FakeBackups()
    private val viewModel by lazy { BackupViewModel(backups) }
    private val file = Uri.parse("content://somewhere/1")

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a backup runs to its end and says so`() = runTest {
        backups.gate = CompletableDeferred()
        viewModel.backUp(file)
        assertThat(viewModel.state.value).isEqualTo(BackupState.Running(BackupTask.BackUp, .25f))
        // Nothing can come in between.
        viewModel.restore(file)
        viewModel.onOutcomeHandled()
        assertThat(viewModel.state.value).isEqualTo(BackupState.Running(BackupTask.BackUp, .25f))
        backups.gate!!.complete(Unit)
        assertThat(viewModel.state.value).isEqualTo(BackupState.BackedUp)
        viewModel.onOutcomeHandled()
        assertThat(viewModel.state.value).isEqualTo(BackupState.Idle)
    }

    @Test
    fun `nothing happens without a file, and little after cancelling`() = runTest {
        viewModel.backUp(null)
        viewModel.restore(null)
        assertThat(viewModel.state.value).isEqualTo(BackupState.Idle)
        backups.gate = CompletableDeferred()
        viewModel.restore(file)
        viewModel.cancel()
        assertThat(viewModel.state.value).isEqualTo(BackupState.Idle)
        backups.gate = null
        viewModel.restore(file)
        assertThat(viewModel.state.value).isEqualTo(BackupState.Restored(RestoreResult(1, 2, 3)))
    }

    @Test
    fun `failures have a reason if there is one`() = runTest {
        backups.failure = BackupException(BackupException.Reason.TooNew)
        viewModel.restore(file)
        assertThat(viewModel.state.value).isEqualTo(BackupState.Failed(BackupException.Reason.TooNew))
        backups.failure = IOException("full")
        viewModel.backUp(file)
        assertThat(viewModel.state.value).isEqualTo(BackupState.Failed(null))
    }

    private class FakeBackups : Backups {
        var gate: CompletableDeferred<Unit>? = null
        var failure: IOException? = null

        override suspend fun size() = 1_000L

        override suspend fun create(target: Uri, onProgress: (Float?) -> Unit) {
            onProgress(.25f)
            failure?.let { throw it }
            gate?.await()
        }

        override suspend fun restore(source: Uri, onProgress: (Float?) -> Unit): RestoreResult {
            create(source, onProgress)
            return RestoreResult(1, 2, 3)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class BackupScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { ScannerTheme(darkTheme = dark, content = content) }
        compose.waitForIdle()
        captureScreenRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")
    }

    @Test
    fun beforeABackup() {
        var continued = false
        shoot("backup_intro") { BackupIntro(1_240_000_000, {}, { continued = true }) }
        compose.onNodeWithText("Choose a place").performClick()
        assertThat(continued).isTrue()
    }

    @Test
    @Config(qualifiers = "+zh")
    fun beforeABackupInChinese() = shoot("backup_intro_zh", dark = true) { BackupIntro(1_240_000_000, {}, {}) }

    @Test
    fun running() = shoot("backup_running") { BackupProgress(BackupState.Running(BackupTask.BackUp, .4f), {}, {}) }

    @Test
    fun beforeRestoring() = shoot("restore_intro") { RestoreIntro({}, {}) }

    @Test
    fun restored() = shoot("restore_done", dark = true) { BackupProgress(BackupState.Restored(RestoreResult(12, 3, 1)), {}, {}) }

    @Test
    fun failed() = shoot("restore_failed") { BackupProgress(BackupState.Failed(BackupException.Reason.NotABackup), {}, {}) }
}
