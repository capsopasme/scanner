package com.capsopasme.scanner.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.time.Clock
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Lives as long as the app, for work that must outlast the screen that started it. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/** Where a photo waits between the shutter and [ScanSession.add]. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CaptureFolder

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class ExportFolder

@Module
@InstallIn(SingletonComponent::class)
internal interface DataModule {
    @Binds
    fun documentRepository(implementation: DefaultDocumentRepository): DocumentRepository

    @Binds
    fun labelRepository(implementation: DefaultLabelRepository): LabelRepository

    @Binds
    fun deletions(implementation: DefaultDeletions): Deletions

    @Binds
    fun pageTexts(implementation: DefaultPageTexts): PageTexts

    @Binds
    fun warmth(implementation: ThermalWarmth): Warmth

    @Binds
    fun undoTime(implementation: AccessibleUndoTime): UndoTime

    @Binds
    fun photoReader(implementation: AndroidPhotoReader): PhotoReader

    @Binds
    fun documentTitles(implementation: DatedDocumentTitles): DocumentTitles

    @Binds
    fun scanPreferences(implementation: StoredScanPreferences): ScanPreferences

    @Binds
    fun exportPreferences(implementation: StoredExportPreferences): ExportPreferences

    @Binds
    fun exportStorage(implementation: AndroidExportStorage): ExportStorage

    @Binds
    fun backups(implementation: DefaultBackups): Backups

    @Binds
    fun documentExporter(implementation: DefaultDocumentExporter): DocumentExporter

    companion object {
        @Provides
        @Singleton
        fun database(@ApplicationContext context: Context, @IoDispatcher io: CoroutineDispatcher): ScannerDatabase =
            Room.databaseBuilder<ScannerDatabase>(context, ScannerDatabase.FILE_NAME)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(io)
                .build()

        @Provides
        fun documentDao(database: ScannerDatabase): DocumentDao = database.documents()

        @Provides
        fun labelDao(database: ScannerDatabase): LabelDao = database.labels()

        @Provides
        fun deletionDao(database: ScannerDatabase): DeletionDao = database.deletions()

        @Provides
        fun pageTextDao(database: ScannerDatabase): PageTextDao = database.texts()

        @Provides
        fun backupDao(database: ScannerDatabase): BackupDao = database.backups()

        @Provides
        @Singleton
        fun pageFiles(@ApplicationContext context: Context, @CaptureFolder captures: File) =
            PageFiles(File(context.filesDir, "pages"), captures)

        @Provides
        @Singleton
        fun preferences(@ApplicationContext context: Context): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            // Losing a few choices is nothing; refusing to start over them would be.
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { context.preferencesDataStoreFile("settings") },
        )

        @Provides
        @CaptureFolder
        fun captureFolder(@ApplicationContext context: Context) = File(context.cacheDir, "captures")

        @Provides
        @ExportFolder
        fun exportFolder(@ApplicationContext context: Context) = File(context.cacheDir, "exports")

        @Provides
        fun clock(): Clock = Clock.systemDefaultZone()

        @Provides
        @IoDispatcher
        fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO

        @Provides
        @Singleton
        @ApplicationScope
        fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
