package app.lusound.metadata

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The v7 → v8 metadata offset migration against a real SQLite on the JVM.
 */
class MetadataOffsetMigrationTest {
    private lateinit var db: Connection

    @Before
    fun openVersionSevenDatabase() {
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
        versionSevenSchema().forEach(::execute)
        execute("INSERT INTO `tracks` (`uri`,`title`,`artist`,`album`,`folder`,`durationMs`,`artworkUri`,`container`,`sourceKind`,`sourceRef`) VALUES ('content://media/1','标题','歌手','专辑','Music',1000,NULL,'flac','MEDIASTORE',NULL)")
        execute("INSERT INTO `track_metadata` (`uri`,`fingerprint`,`sourceRevision`,`lyrics`,`lyricsSource`,`checkedAt`) VALUES ('content://media/1','fp','rev','[00:01.00]词','LRCLIB',123)")
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun existingRowsKeepDataAndDefaultOffsetToZero() {
        migrate()

        db.createStatement().use { statement ->
            statement.executeQuery("SELECT `lyrics`,`lyricsSource`,`lyricsOffsetMs` FROM `track_metadata`").use { rows ->
                assertTrue(rows.next())
                assertEquals("[00:01.00]词", rows.getString(1))
                assertEquals("LRCLIB", rows.getString(2))
                assertEquals(0L, rows.getLong(3))
                assertEquals(false, rows.next())
            }
        }
    }

    @Test
    fun offsetCanBeUpdatedAndReadBack() {
        migrate()

        execute("UPDATE `track_metadata` SET `lyricsOffsetMs` = -1500 WHERE `uri` = 'content://media/1'")
        db.createStatement().use { statement ->
            statement.executeQuery("SELECT `lyricsOffsetMs` FROM `track_metadata`").use { rows ->
                assertTrue(rows.next())
                assertEquals(-1500L, rows.getLong(1))
            }
        }
    }

    @Test
    fun migratedTrackMetadataTableMatchesTheExportedVersionEightSchema() {
        migrate()

        val database = Json.parseToJsonElement(File("schemas/app.lusound.library.LibraryDatabase/8.json").readText())
            .jsonObject.getValue("database").jsonObject
        val table = database.getValue("entities").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("tableName").jsonPrimitive.content == "track_metadata" }
        val expected = table.getValue("fields").jsonArray.map { field ->
            val value = field.jsonObject
            listOf(
                value.getValue("columnName").jsonPrimitive.content,
                value.getValue("affinity").jsonPrimitive.content,
                (value["notNull"]?.jsonPrimitive?.booleanOrNull ?: false).toString(),
                value["defaultValue"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }

        assertEquals(expected, liveColumns("track_metadata"))
    }

    private fun migrate() {
        db.autoCommit = false
        try {
            metadataOffsetMigration().forEach(::execute)
            db.commit()
        } catch (error: Exception) {
            db.rollback()
            throw error
        } finally {
            db.autoCommit = true
        }
    }

    private fun execute(sql: String) {
        db.createStatement().use { it.execute(sql) }
    }

    private fun liveColumns(table: String): List<List<String>> = db.createStatement().use { statement ->
        statement.executeQuery("SELECT `name`, `type`, `notnull`, `dflt_value` FROM pragma_table_info('$table')").use { rows ->
            buildList {
                while (rows.next()) {
                    add(listOf(rows.getString(1), rows.getString(2), (rows.getInt(3) != 0).toString(), rows.getString(4).orEmpty()))
                }
            }
        }
    }

    private fun versionSevenSchema(): List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS `tracks` (`uri` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `folder` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `artworkUri` TEXT, `container` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `sourceRef` TEXT, `bitrateKbps` INTEGER, `sampleRateHz` INTEGER, `bitDepth` INTEGER, `identityKey` TEXT, PRIMARY KEY(`uri`))",
        "CREATE TABLE IF NOT EXISTS `track_metadata` (`uri` TEXT NOT NULL, `fingerprint` TEXT NOT NULL, `sourceRevision` TEXT NOT NULL, `lyrics` TEXT, `lyricsSource` TEXT, `lyricsUrl` TEXT, `coverUri` TEXT, `coverSource` TEXT, `coverUrl` TEXT, `checkedAt` INTEGER NOT NULL, `error` TEXT, PRIMARY KEY(`uri`), FOREIGN KEY(`uri`) REFERENCES `tracks`(`uri`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
}
