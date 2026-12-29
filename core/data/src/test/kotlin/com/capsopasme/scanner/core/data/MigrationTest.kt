package com.capsopasme.scanner.core.data

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opens databases exactly as earlier versions of the app left them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Builds a database from the schema that was recorded when that version was released. */
    internal suspend fun create(version: Int, vararg rows: String): String {
        val name = "version-$version.db"
        val file = context.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        val schema = File("schemas/com.capsopasme.scanner.core.data.ScannerDatabase/$version.json").readText()
        val database = JSONObject(schema).getJSONObject("database")
        val connection = BundledSQLiteDriver().open(file.path)
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            connection.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                connection.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = database.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) connection.execSQL(setup.getString(i))
        rows.forEach { connection.execSQL(it) }
        connection.execSQL("PRAGMA user_version = $version")
        connection.close()
        return name
    }

    @Test
    fun `documents from version 1 are kept, and so are their page images`() = runBlocking {
        val name = create(
            1,
            "INSERT INTO documents VALUES ('d', '合同', 1000, 2000)",
            "INSERT INTO pages VALUES ('p', 'd', 0, '0.1,0.1;0.9,0.1;0.9,0.9;0.1,0.9', 2100, 2970, 1000)",
        )
        val document = open(name)
        assertThat(document.title).isEqualTo("合同")
        assertThat(document.pages.single().width).isEqualTo(2100)
        // Version 1 always wrote this file name.
        assertThat(document.pages.single().image).isEqualTo(File("pages/p/page.jpg"))
        // It knew no filters, so nothing may look different after the update.
        assertThat(document.pages.single().edit).isEqualTo(PageEdit(Quad.decode("0.1,0.1;0.9,0.1;0.9,0.9;0.1,0.9")))
    }

    @Test
    fun `pages from version 2 keep their revision and get no filter`() = runBlocking {
        val name = create(
            2,
            "INSERT INTO documents VALUES ('d', 'Invoice', 1000, 2000)",
            "INSERT INTO pages VALUES ('p', 'd', 0, '0,0;1,0;1,1;0,1', 2100, 2970, 1000, 4)",
        )
        val page = open(name).pages.single()
        assertThat(page.image).isEqualTo(File("pages/p/page-4.jpg"))
        assertThat(page.edit).isEqualTo(PageEdit(Quad.Full))
        assertThat(page.bilevel).isNull()
    }

    @Test
    fun `documents from version 3 are complete, and neither deleted nor sorted`() = runBlocking {
        val name = create(
            3,
            "INSERT INTO documents VALUES ('d', 'Invoice', 1000, 2000)",
            "INSERT INTO pages VALUES ('p', 'd', 0, '0,0;1,0;1,1;0,1', 2970, 2100, 1000, 2, 'black_white', 10, -5, 1, 1.5)",
            "INSERT INTO pages VALUES ('q', 'd', 1, '0,0;1,0;1,1;0,1', 2100, 2970, 1000, 0, 'magic', 0, 0, 0, 0)",
        )
        val document = open(name)
        assertThat(document.folder).isNull()
        assertThat(document.tags).isEmpty()
        assertThat(document.pages.map { it.id }).containsExactly("p", "q").inOrder()
        assertThat(document.pages[0].edit)
            .isEqualTo(PageEdit(Quad.Full, 1, 1.5f, PageLook(PageFilter.BlackWhite, brightness = 10, contrast = -5)))
    }

    @Test
    fun `pages from version 4 are waiting to be read`() = runBlocking {
        val name = create(
            4,
            "INSERT INTO folders VALUES ('f', 'Taxes')",
            "INSERT INTO documents VALUES ('d', 'Invoice', 1000, 2000, 'f', NULL)",
            "INSERT INTO pages VALUES ('p', 'd', 0, '0,0;1,0;1,1;0,1', 2970, 2100, 1000, 2, 'magic', 0, 0, 1, 0, NULL)",
        )
        val document = open(name) { database ->
            assertThat(database.texts().unread().first()).containsExactly(UnreadPage("p", "d", 2))
        }
        assertThat(document.folder?.name).isEqualTo("Taxes")
    }

    private suspend fun open(name: String, check: suspend (ScannerDatabase) -> Unit = {}): Document {
        val database = Room.databaseBuilder<ScannerDatabase>(context, name)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        return try {
            check(database)
            database.documents().get("d")!!.toDocument(PageFiles(File("pages"), File("captures")))
        } finally {
            database.close()
        }
    }
}
