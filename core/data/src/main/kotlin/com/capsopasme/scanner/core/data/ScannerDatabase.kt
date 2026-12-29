package com.capsopasme.scanner.core.data

import androidx.room3.AutoMigration
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.Junction
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Relation
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import com.capsopasme.scanner.core.model.PageEdit
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "documents")
internal data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at", index = true) val updatedAt: Long,
    /** Not a foreign key: adding one would mean rebuilding this table, and with it every document. */
    @ColumnInfo(name = "folder_id") val folderId: String? = null,
    /** When the document was deleted. It can be brought back until its row is gone. See [Deletions]. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

/** Image files are not listed here: their paths follow from the page's id. See [PageFiles]. */
@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("document_id", "position")],
)
internal data class PageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "document_id") val documentId: String,
    val position: Int,
    val outline: String,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** Goes up each time the page is changed, and names the image file it was written to. */
    @ColumnInfo(defaultValue = "0") val revision: Int = 0,
    @ColumnInfo(defaultValue = "original") val filter: String = "original",
    @ColumnInfo(defaultValue = "0") val brightness: Int = 0,
    @ColumnInfo(defaultValue = "0") val contrast: Int = 0,
    @ColumnInfo(name = "quarter_turns", defaultValue = "0") val quarterTurns: Int = 0,
    @ColumnInfo(defaultValue = "0") val tilt: Float = 0f,
    /** When the page was deleted by itself. Pages of a deleted document are not marked. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

@Entity(tableName = "folders", indices = [Index("name", unique = true)])
internal data class FolderEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
)

@Entity(tableName = "tags", indices = [Index("name", unique = true)])
internal data class TagEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
)

@Entity(
    tableName = "document_tags",
    primaryKeys = ["document_id", "tag_id"],
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tag_id")],
)
internal data class DocumentTagEntity(
    @ColumnInfo(name = "document_id") val documentId: String,
    @ColumnInfo(name = "tag_id") val tagId: String,
)

internal data class DocumentRow(
    @Embedded val document: DocumentEntity,
    @ColumnInfo(name = "page_count") val pageCount: Int,
    @ColumnInfo(name = "cover_page_id") val coverPageId: String?,
    @ColumnInfo(name = "cover_revision") val coverRevision: Int?,
    @Relation(parentColumns = ["folder_id"], entityColumns = ["id"]) val folder: FolderEntity?,
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["id"],
        associateBy = Junction(DocumentTagEntity::class, parentColumns = ["document_id"], entityColumns = ["tag_id"]),
    )
    val tags: List<TagEntity>,
)

internal data class DocumentWithPages(
    @Embedded val document: DocumentEntity,
    @Relation(parentColumns = ["id"], entityColumns = ["document_id"]) val pages: List<PageEntity>,
    @Relation(parentColumns = ["folder_id"], entityColumns = ["id"]) val folder: FolderEntity?,
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["id"],
        associateBy = Junction(DocumentTagEntity::class, parentColumns = ["document_id"], entityColumns = ["tag_id"]),
    )
    val tags: List<TagEntity>,
)

@Dao
internal interface DocumentDao {
    @Transaction
    @Query(
        """
        SELECT d.*,
            (SELECT COUNT(*) FROM pages p WHERE p.document_id = d.id AND p.deleted_at IS NULL) AS page_count,
            (SELECT p.id FROM pages p WHERE p.document_id = d.id AND p.deleted_at IS NULL
                ORDER BY p.position LIMIT 1) AS cover_page_id,
            (SELECT p.revision FROM pages p WHERE p.document_id = d.id AND p.deleted_at IS NULL
                ORDER BY p.position LIMIT 1) AS cover_revision
        FROM documents d
        WHERE d.deleted_at IS NULL
        ORDER BY d.updated_at DESC
        """,
    )
    fun observeAll(): Flow<List<DocumentRow>>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id AND deleted_at IS NULL")
    fun observe(id: String): Flow<DocumentWithPages?>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id AND deleted_at IS NULL")
    suspend fun get(id: String): DocumentWithPages?

    @Insert
    suspend fun insert(document: DocumentEntity)

    @Insert
    suspend fun insert(page: PageEntity)

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM pages WHERE document_id = :documentId")
    suspend fun nextPosition(documentId: String): Int

    @Query("UPDATE documents SET updated_at = :time WHERE id = :id")
    suspend fun touch(id: String, time: Long): Int

    @Query("UPDATE documents SET title = :title WHERE id = :id")
    suspend fun setTitle(id: String, title: String)

    @Query("SELECT * FROM pages WHERE id = :id AND deleted_at IS NULL")
    suspend fun page(id: String): PageEntity?

    /** Every page of a document in order, deleted ones included. */
    @Query("SELECT id FROM pages WHERE document_id = :documentId ORDER BY position")
    suspend fun pageOrder(documentId: String): List<String>

    @Query("UPDATE pages SET position = :position WHERE id = :id")
    suspend fun setPosition(id: String, position: Int)

    @Query("DELETE FROM pages WHERE id = :id")
    suspend fun deletePageRow(id: String)

    /** Changes nothing and returns 0 when the page has been changed or deleted meanwhile. */
    @Query(
        """
        UPDATE pages SET outline = :outline, filter = :filter, brightness = :brightness, contrast = :contrast,
            quarter_turns = :quarterTurns, tilt = :tilt, width = :width, height = :height, revision = revision + 1
        WHERE id = :id AND revision = :revision
        """,
    )
    suspend fun updateEdit(
        id: String, revision: Int, outline: String, filter: String, brightness: Int, contrast: Int,
        quarterTurns: Int, tilt: Float, width: Int, height: Int,
    ): Int

    @Query("UPDATE page_texts SET revision = revision + 1 WHERE page_id = :pageId AND revision = :revision")
    suspend fun keepText(pageId: String, revision: Int)

    @Query("SELECT id FROM pages")
    suspend fun pageIds(): List<String>

    /** Adds the page after the last one. Creates the document first when [newDocument] is given. */
    @Transaction
    suspend fun append(page: PageEntity, newDocument: DocumentEntity?) {
        if (newDocument != null) insert(newDocument)
        insert(page.copy(position = nextPosition(page.documentId)))
        touch(page.documentId, page.createdAt)
    }

    @Transaction
    suspend fun change(page: PageEntity, edit: PageEdit, width: Int, height: Int, time: Long): Boolean {
        val changed = updateEdit(
            page.id, page.revision, edit.outline.encode(), edit.look.filter.key, edit.look.brightness,
            edit.look.contrast, edit.quarterTurns, edit.tilt, width, height,
        )
        if (changed == 0) return false
        // Another filter leaves the text where it is, so there is no need to read it again.
        val isTextInPlace = edit.outline.encode() == page.outline && edit.quarterTurns == page.quarterTurns && edit.tilt == page.tilt
        if (isTextInPlace) keepText(page.id, page.revision)
        touch(page.documentId, time)
        return true
    }

    /** Puts [replacement] where [old] was. Returns false when that page is gone. */
    @Transaction
    suspend fun replace(old: PageEntity, replacement: PageEntity): Boolean {
        val current = page(old.id) ?: return false
        deletePageRow(old.id)
        insert(replacement.copy(documentId = current.documentId, position = current.position))
        touch(current.documentId, replacement.createdAt)
        return true
    }

    /**
     * Puts the pages of a document in the order of [pageIds]. Pages that are not in the list stay where
     * they are: some may just have been scanned, and deleted ones can still come back.
     */
    @Transaction
    suspend fun reorder(documentId: String, pageIds: List<String>, time: Long) {
        val before = pageOrder(documentId)
        val moving = pageIds.filter(before.toSet()::contains).distinct()
        val next = moving.iterator()
        val after = before.map { if (it in moving) next.next() else it }
        if (after == before) return
        after.forEachIndexed { position, id -> setPosition(id, position) }
        touch(documentId, time)
    }
}

@Database(
    entities = [
        DocumentEntity::class, PageEntity::class, FolderEntity::class, TagEntity::class, DocumentTagEntity::class,
        PageTextEntity::class,
    ],
    version = ScannerDatabase.VERSION,
    // 2: pages.revision
    // 3: pages.filter, brightness, contrast, quarter_turns and tilt
    // 4: folders, tags, document_tags, documents.folder_id, and deleted_at of documents and pages
    // 5: page_texts
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
    ],
)
internal abstract class ScannerDatabase : RoomDatabase() {
    abstract fun documents(): DocumentDao
    abstract fun labels(): LabelDao
    abstract fun deletions(): DeletionDao
    abstract fun texts(): PageTextDao
    abstract fun backups(): BackupDao

    companion object {
        const val FILE_NAME = "scanner.db"
        const val VERSION = 5
    }
}
