package com.capsopasme.scanner.core.data

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Relation
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "documents")
internal data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at", index = true) val updatedAt: Long,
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
)

internal data class DocumentRow(
    @Embedded val document: DocumentEntity,
    @ColumnInfo(name = "page_count") val pageCount: Int,
    @ColumnInfo(name = "cover_page_id") val coverPageId: String?,
)

internal data class DocumentWithPages(
    @Embedded val document: DocumentEntity,
    @Relation(parentColumns = ["id"], entityColumns = ["document_id"]) val pages: List<PageEntity>,
)

@Dao
internal interface DocumentDao {
    @Query(
        """
        SELECT d.*,
            (SELECT COUNT(*) FROM pages p WHERE p.document_id = d.id) AS page_count,
            (SELECT p.id FROM pages p WHERE p.document_id = d.id ORDER BY p.position LIMIT 1) AS cover_page_id
        FROM documents d
        ORDER BY d.updated_at DESC
        """,
    )
    fun observeAll(): Flow<List<DocumentRow>>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id")
    fun observe(id: String): Flow<DocumentWithPages?>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun get(id: String): DocumentWithPages?

    @Insert
    suspend fun insert(document: DocumentEntity)

    @Insert
    suspend fun insert(page: PageEntity)

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM pages WHERE document_id = :documentId")
    suspend fun nextPosition(documentId: String): Int

    @Query("UPDATE documents SET updated_at = :time WHERE id = :id")
    suspend fun touch(id: String, time: Long): Int

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT id FROM pages")
    suspend fun pageIds(): List<String>

    /** Adds the page after the last one. Creates the document first when [newDocument] is given. */
    @Transaction
    suspend fun append(page: PageEntity, newDocument: DocumentEntity?) {
        if (newDocument != null) insert(newDocument)
        insert(page.copy(position = nextPosition(page.documentId)))
        touch(page.documentId, page.createdAt)
    }
}

@Database(entities = [DocumentEntity::class, PageEntity::class], version = 1)
internal abstract class ScannerDatabase : RoomDatabase() {
    abstract fun documents(): DocumentDao

    companion object {
        const val FILE_NAME = "scanner.db"
    }
}
