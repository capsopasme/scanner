package com.capsopasme.scanner.feature.scan

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent

@Module
@InstallIn(ViewModelComponent::class)
internal interface ScanModule {
    @Binds
    fun scanCamera(implementation: CameraXScanCamera): ScanCamera
}
