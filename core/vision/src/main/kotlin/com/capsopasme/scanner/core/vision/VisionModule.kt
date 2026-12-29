package com.capsopasme.scanner.core.vision

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class VisionDispatcher

@Module
@InstallIn(SingletonComponent::class)
internal interface VisionModule {
    @Binds
    fun pageProcessor(implementation: DefaultPageProcessor): PageProcessor

    @Binds
    fun textRecognizer(implementation: DefaultTextRecognizer): TextRecognizer

    @Binds
    fun pageCopies(implementation: DefaultPageCopies): PageCopies

    @Binds
    fun pagePreviews(implementation: DefaultPagePreviews): PagePreviews

    @Binds
    fun liveOutlineDetector(implementation: DefaultLiveOutlineDetector): LiveOutlineDetector

    companion object {
        @Provides
        @Singleton
        fun cornerModel(@ApplicationContext context: Context) = CornerModel { context.assets.open(CornerModel.ASSET) }

        @Provides
        @Singleton
        fun textModels(@ApplicationContext context: Context) = TextModels { context.assets.open(it) }

        @Provides
        @VisionDispatcher
        fun visionDispatcher(): CoroutineDispatcher = Dispatchers.Default
    }
}
