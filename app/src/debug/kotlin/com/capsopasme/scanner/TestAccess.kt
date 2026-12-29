package com.capsopasme.scanner

import com.capsopasme.scanner.core.data.DocumentExporter
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.ScanPreferences
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets device tests look behind the screen. Debug builds only. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestAccess {
    fun repository(): DocumentRepository
    fun exporter(): DocumentExporter
    fun preferences(): ScanPreferences
}
