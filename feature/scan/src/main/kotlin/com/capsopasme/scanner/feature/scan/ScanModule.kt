package com.capsopasme.scanner.feature.scan

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dagger.hilt.android.qualifiers.ApplicationContext

@Module
@InstallIn(ViewModelComponent::class)
internal interface ScanModule {
    @Binds
    fun scanCamera(implementation: CameraXScanCamera): ScanCamera

    companion object {
        @Provides
        fun documentTitles(@ApplicationContext context: Context): DocumentTitles = DatedDocumentTitles(context)
    }
}
