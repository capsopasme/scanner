package com.capsopasme.scanner.core.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Tag
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The folders and tags documents are sorted into. Two of a kind cannot have the same name, whatever the
 * case of its letters. Names are trimmed.
 */
interface LabelRepository {
    val folders: Flow<List<Folder>>
    val tags: Flow<List<Tag>>

    /** Returns the folder with this name, which is made if there is none. */
    suspend fun createFolder(name: String): Folder

    /** Returns the tag with this name, which is made if there is none. */
    suspend fun createTag(name: String): Tag

    /** Returns false, and changes nothing, when another folder has this name. */
    suspend fun renameFolder(folderId: String, name: String): Boolean

    /** Returns false, and changes nothing, when another tag has this name. */
    suspend fun renameTag(tagId: String, name: String): Boolean

    /** Its documents stay, without a folder. */
    suspend fun deleteFolder(folderId: String)

    suspend fun deleteTag(tagId: String)

    /** Moves documents to a folder, or out of any when [folderId] is null. */
    suspend fun setFolder(documentIds: Set<String>, folderId: String?)

    /** Adds a tag to documents, or takes it away. */
    suspend fun setTag(documentIds: Set<String>, tagId: String, isSet: Boolean)
}

@Dao
internal interface LabelDao {
    @Query("SELECT * FROM folders ORDER BY name")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM tags ORDER BY name")
    fun observeTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM folders WHERE name = :name")
    suspend fun folderNamed(name: String): FolderEntity?

    @Query("SELECT * FROM tags WHERE name = :name")
    suspend fun tagNamed(name: String): TagEntity?

    @Insert
    suspend fun insert(folder: FolderEntity)

    @Insert
    suspend fun insert(tag: TagEntity)

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun setFolderName(id: String, name: String)

    @Query("UPDATE tags SET name = :name WHERE id = :id")
    suspend fun setTagName(id: String, name: String)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteFolderRow(id: String)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteTag(id: String)

    @Query("UPDATE documents SET folder_id = NULL WHERE folder_id = :folderId")
    suspend fun emptyFolder(folderId: String)

    @Query("UPDATE documents SET folder_id = :folderId WHERE id = :documentId")
    suspend fun setFolder(documentId: String, folderId: String?)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTag(tag: DocumentTagEntity)

    @Query("DELETE FROM document_tags WHERE document_id = :documentId AND tag_id = :tagId")
    suspend fun removeTag(documentId: String, tagId: String)

    @Transaction
    suspend fun folder(name: String, newId: String): FolderEntity =
        folderNamed(name) ?: FolderEntity(newId, name).also { insert(it) }

    @Transaction
    suspend fun tag(name: String, newId: String): TagEntity = tagNamed(name) ?: TagEntity(newId, name).also { insert(it) }

    @Transaction
    suspend fun renameFolder(id: String, name: String): Boolean {
        if (folderNamed(name)?.let { it.id != id } == true) return false
        setFolderName(id, name)
        return true
    }

    @Transaction
    suspend fun renameTag(id: String, name: String): Boolean {
        if (tagNamed(name)?.let { it.id != id } == true) return false
        setTagName(id, name)
        return true
    }

    @Transaction
    suspend fun deleteFolder(id: String) {
        emptyFolder(id)
        deleteFolderRow(id)
    }

    @Transaction
    suspend fun setFolder(documentIds: Set<String>, folderId: String?) = documentIds.forEach { setFolder(it, folderId) }

    @Transaction
    suspend fun setTag(documentIds: Set<String>, tagId: String, isSet: Boolean) = documentIds.forEach {
        if (isSet) addTag(DocumentTagEntity(it, tagId)) else removeTag(it, tagId)
    }
}

internal class DefaultLabelRepository @Inject constructor(private val dao: LabelDao) : LabelRepository {
    override val folders: Flow<List<Folder>> = dao.observeFolders().map { it.map(FolderEntity::toFolder) }
    override val tags: Flow<List<Tag>> = dao.observeTags().map { it.map(TagEntity::toTag) }

    override suspend fun createFolder(name: String) = dao.folder(checked(name), UUID.randomUUID().toString()).toFolder()
    override suspend fun createTag(name: String) = dao.tag(checked(name), UUID.randomUUID().toString()).toTag()
    override suspend fun renameFolder(folderId: String, name: String) = dao.renameFolder(folderId, checked(name))
    override suspend fun renameTag(tagId: String, name: String) = dao.renameTag(tagId, checked(name))
    override suspend fun deleteFolder(folderId: String) = dao.deleteFolder(folderId)
    override suspend fun deleteTag(tagId: String) = dao.deleteTag(tagId)
    override suspend fun setFolder(documentIds: Set<String>, folderId: String?) = dao.setFolder(documentIds, folderId)
    override suspend fun setTag(documentIds: Set<String>, tagId: String, isSet: Boolean) = dao.setTag(documentIds, tagId, isSet)

    private fun checked(name: String): String = name.trim().also { require(it.isNotEmpty()) { "A name is needed" } }
}

internal fun FolderEntity.toFolder() = Folder(id, name)

internal fun TagEntity.toTag() = Tag(id, name)
