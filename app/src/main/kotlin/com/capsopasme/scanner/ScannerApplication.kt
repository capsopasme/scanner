package com.capsopasme.scanner

import android.app.Application
import com.capsopasme.scanner.core.data.ApplicationScope
import com.capsopasme.scanner.core.data.Deletions
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.PageTexts
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class ScannerApplication : Application() {
    @Inject
    lateinit var repository: DocumentRepository

    @Inject
    lateinit var deletions: Deletions

    @Inject
    lateinit var texts: PageTexts

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            deletions.finishLeftovers()
            repository.cleanUp()
        }
        scope.launch { texts.keepReading() }
    }
}
