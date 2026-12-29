package com.capsopasme.scanner.core.data

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Something that was deleted together, and comes back together. */
sealed interface Deletion {
    /** [number] is where the page was, counted from 1. */
    data class OfPage(val pageId: String, val number: Int) : Deletion

    /** [title] is the first document's. */
    data class OfDocuments(val documentIds: Set<String>, val title: String) : Deletion
}

/**
 * Deletes pages and documents in two steps. First they are only hidden, and can be brought back for a
 * few seconds. Then their photos are removed for good.
 *
 * All of this finishes even if the caller stops waiting: screens close as soon as what they show is gone.
 */
interface Deletions {
    /** What was deleted last, for as long as it can be brought back. */
    val undoable: StateFlow<Deletion?>

    /** Deletes a page, or its document when there is no other page in it. */
    suspend fun deletePage(pageId: String)

    suspend fun deleteDocuments(documentIds: Set<String>)

    /** Brings [deletion] back. Does nothing when it is too late. */
    suspend fun undo(deletion: Deletion)

    /** Removes what could still be brought back, at once. */
    suspend fun finishNow()

    /** Removes what was still waiting when the app was last closed. Call once when the app starts. */
    suspend fun finishLeftovers()
}

/** How long a deletion can be undone, in milliseconds. */
internal fun interface UndoTime {
    fun millis(): Long
}

/** Gives people more time who have asked Android for it. */
internal class AccessibleUndoTime @Inject constructor(@param:ApplicationContext private val context: Context) : UndoTime {
    override fun millis(): Long = context.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
        DEFAULT_MS, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS,
    ).toLong()

    private companion object {
        const val DEFAULT_MS = 8_000
    }
}

@Dao
internal interface DeletionDao {
    @Query("SELECT * FROM pages WHERE id = :pageId AND deleted_at IS NULL")
    suspend fun page(pageId: String): PageEntity?

    @Query("SELECT id FROM pages WHERE document_id = :documentId AND deleted_at IS NULL ORDER BY position")
    suspend fun visiblePages(documentId: String): List<String>

    @Query("SELECT * FROM documents WHERE id IN (:ids) AND deleted_at IS NULL ORDER BY updated_at DESC")
    suspend fun visibleDocuments(ids: Collection<String>): List<DocumentEntity>

    @Query("UPDATE documents SET updated_at = :time WHERE id = :id")
    suspend fun touch(id: String, time: Long)

    /** Hides a page, or shows it again when [time] is null. */
    @Query("UPDATE pages SET deleted_at = :time WHERE id = :pageId")
    suspend fun markPage(pageId: String, time: Long?)

    /** Hides documents, or shows them again when [time] is null. */
    @Query("UPDATE documents SET deleted_at = :time WHERE id IN (:ids)")
    suspend fun markDocuments(ids: Collection<String>, time: Long?)

    @Query("SELECT id FROM pages WHERE deleted_at < :time")
    suspend fun pagesDeletedBefore(time: Long): List<String>

    @Query("SELECT id FROM documents WHERE deleted_at < :time")
    suspend fun documentsDeletedBefore(time: Long): List<String>

    @Query("SELECT id FROM pages WHERE document_id IN (:documentIds)")
    suspend fun pagesOf(documentIds: Collection<String>): List<String>

    @Query("DELETE FROM pages WHERE id IN (:ids) AND deleted_at IS NOT NULL")
    suspend fun removePages(ids: Collection<String>)

    @Query("DELETE FROM documents WHERE id IN (:ids) AND deleted_at IS NOT NULL")
    suspend fun removeDocuments(ids: Collection<String>)

    @Transaction
    suspend fun deletePage(pageId: String, time: Long): Deletion? {
        val page = page(pageId) ?: return null
        val pages = visiblePages(page.documentId)
        if (pages.size == 1) return deleteDocuments(setOf(page.documentId), time)
        markPage(pageId, time)
        touch(page.documentId, time)
        return Deletion.OfPage(pageId, pages.indexOf(pageId) + 1)
    }

    @Transaction
    suspend fun deleteDocuments(ids: Collection<String>, time: Long): Deletion? {
        val documents = visibleDocuments(ids)
        if (documents.isEmpty()) return null
        val found = documents.map(DocumentEntity::id).toSet()
        markDocuments(found, time)
        return Deletion.OfDocuments(found, documents.first().title)
    }

    /** Returns the pages whose files can go. */
    @Transaction
    suspend fun remove(pageIds: Collection<String>, documentIds: Collection<String>): List<String> {
        val pages = pageIds + pagesOf(documentIds)
        removePages(pageIds)
        removeDocuments(documentIds)
        return pages
    }
}

@Singleton
internal class DefaultDeletions @Inject constructor(
    private val dao: DeletionDao,
    private val files: PageFiles,
    private val undoTime: UndoTime,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : Deletions {
    private val _undoable = MutableStateFlow<Deletion?>(null)
    override val undoable: StateFlow<Deletion?> = _undoable.asStateFlow()

    /** Undoing and expiring at the same moment must not meet halfway. */
    private val turn = Mutex()
    private var expiry: Job? = null

    override suspend fun deletePage(pageId: String) = delete { dao.deletePage(pageId, clock.millis()) }

    override suspend fun deleteDocuments(documentIds: Set<String>) = delete { dao.deleteDocuments(documentIds, clock.millis()) }

    private suspend fun delete(hide: suspend () -> Deletion?) = scope.async {
        turn.withLock {
            val deletion = hide() ?: return@withLock
            val previous = _undoable.value
            expiry?.cancel()
            _undoable.value = deletion
            expiry = scope.launch {
                delay(undoTime.millis())
                turn.withLock {
                    if (_undoable.value === deletion) {
                        _undoable.value = null
                        finish(deletion)
                    }
                }
            }
            // Only the latest deletion is offered for undoing, so the one before it is final now.
            if (previous != null) finish(previous)
        }
    }.await()

    override suspend fun undo(deletion: Deletion) = scope.async {
        turn.withLock {
            if (_undoable.value != deletion) return@withLock
            expiry?.cancel()
            when (deletion) {
                is Deletion.OfPage -> dao.markPage(deletion.pageId, null)
                is Deletion.OfDocuments -> dao.markDocuments(deletion.documentIds, null)
            }
            _undoable.value = null
        }
    }.await()

    override suspend fun finishNow() = scope.async {
        turn.withLock {
            val deletion = _undoable.value ?: return@withLock
            expiry?.cancel()
            _undoable.value = null
            finish(deletion)
        }
    }.await()

    override suspend fun finishLeftovers() {
        // What is deleted from now on is not a leftover.
        val now = clock.millis()
        turn.withLock { remove(dao.pagesDeletedBefore(now), dao.documentsDeletedBefore(now)) }
    }

    private suspend fun finish(deletion: Deletion) = when (deletion) {
        is Deletion.OfPage -> remove(listOf(deletion.pageId), emptyList())
        is Deletion.OfDocuments -> remove(emptyList(), deletion.documentIds)
    }

    private suspend fun remove(pageIds: Collection<String>, documentIds: Collection<String>) {
        if (pageIds.isEmpty() && documentIds.isEmpty()) return
        val pages = dao.remove(pageIds, documentIds)
        withContext(io) { pages.forEach(files::delete) }
    }
}
