package com.capsopasme.scanner

import com.capsopasme.scanner.core.data.Backups
import com.capsopasme.scanner.core.data.Deletions
import com.capsopasme.scanner.core.data.DocumentExporter
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.LabelRepository
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.data.ScanPreferences
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets device tests look behind the screen. Debug builds only. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestAccess {
    fun repository(): DocumentRepository
    fun labels(): LabelRepository
    fun deletions(): Deletions
    fun texts(): PageTexts
    fun exporter(): DocumentExporter
    fun backups(): Backups
    fun preferences(): ScanPreferences
}
