package com.capsopasme.scanner

import android.app.Application
import com.capsopasme.scanner.core.data.ApplicationScope
import com.capsopasme.scanner.core.data.DocumentRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class ScannerApplication : Application() {
    @Inject
    lateinit var repository: DocumentRepository

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        scope.launch { repository.cleanUp() }
    }
}
