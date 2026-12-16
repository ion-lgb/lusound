package app.lusound.data

import app.lusound.core.model.WatchedFolder
import java.io.File
import java.sql.DriverManager
import kotlin.io.path.createTempDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the Room-exported `SonoraDatabase` v1 schema against real `sqlite-jdbc` (DDL, FTS4 sync
 * triggers, cascade deletes) and tests legacy upgrade planning helpers.
 */
class SonoraSchemaTest {
    @Test
    fun exportedV1SchemaCreatesAllTablesFtsTriggersAndCascadeDeletes() {
        val schemaFile = listOf(
            File("schemas/app.lusound.data.SonoraDatabase/1.json"),
            File("app/schemas/app.lusound.data.SonoraDatabase/1.json"),
        ).firstOrNull { it.isFile }
            ?: error("Exported Room schema not found for app.lusound.data.SonoraDatabase/1.json")

        val root = Json.parseToJsonElement(schemaFile.readText(Charsets.UTF_8)).jsonObject
        val database = root.getValue("database").jsonObject
        val entities = database.getValue("entities").jsonArray

        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA foreign_keys = ON;")
                for (entityElement in entities) {
                    val entity = entityElement.jsonObject
                    val tableName = entity.getValue("tableName").jsonPrimitive.content
                    val createSql = entity.getValue("createSql").jsonPrimitive.content
                        .replace("\${TABLE_NAME}", tableName)
                    stmt.execute(createSql)

                    entity["indices"]?.jsonArray?.forEach { indexEl ->
                        val indexSql = indexEl.jsonObject.getValue("createSql").jsonPrimitive.content
                            .replace("\${TABLE_NAME}", tableName)
                        stmt.execute(indexSql)
                    }
                    entity["contentSyncTriggers"]?.jsonArray?.forEach { triggerEl ->
                        stmt.execute(triggerEl.jsonPrimitive.content)
                    }
                }

                // Verify all 8 expected tables exist
                val tables = mutableSetOf<String>()
                stmt.executeQuery("SELECT name FROM sqlite_master WHERE type IN ('table')").use { rs ->
                    while (rs.next()) tables += rs.getString(1)
                }
                assertTrue(
                    "Expected all 8 Sonora tables in $tables",
                    setOf(
                        "tracks", "tracks_fts", "playlists", "playlist_items",
                        "watched_folders", "installed_plugins", "play_history", "app_settings",
                    ).all { it in tables },
                )

                // Insert a track + playlist + playlist_item + play_history and verify FTS4 & cascade delete
                stmt.execute(
                    """
                    INSERT INTO tracks (
                        id, title, artist, album, album_artist, genre, duration,
                        source_kind, source_key, available_qualities, date_added, is_favorite, extra_metadata
                    ) VALUES (
                        'trk-1', 'Jay Chou 青花瓷', 'Jay Chou', '我很忙', 'Jay Chou', 'Pop', 239.0,
                        'local', 'local', '[]', 1000, 0, '{}'
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO playlists (id, name, description_text, is_system, created_at, updated_at, auto_sync)
                    VALUES ('pl-1', 'Favorites', '', 0, 1000, 1000, 0);
                    """.trimIndent(),
                )
                stmt.execute(
                    "INSERT INTO playlist_items (item_id, playlist_id, track_id, sort_order, added_at) VALUES ('item-1', 'pl-1', 'trk-1', 0, 1000);",
                )
                stmt.execute(
                    "INSERT INTO play_history (id, track_id, played_at) VALUES ('hist-1', 'trk-1', 1000);",
                )

                // FTS4 sync trigger should allow MATCH queries on title/artist
                val ftsHits = mutableListOf<String>()
                stmt.executeQuery(
                    """
                    SELECT tracks.id FROM tracks
                    JOIN tracks_fts ON tracks.rowid = tracks_fts.rowid
                    WHERE tracks_fts MATCH 'Jay*'
                    """.trimIndent(),
                ).use { rs ->
                    while (rs.next()) ftsHits += rs.getString(1)
                }
                assertEquals(listOf("trk-1"), ftsHits)

                // Deleting the track must cascade to playlist_items & play_history
                stmt.execute("DELETE FROM tracks WHERE id = 'trk-1';")
                stmt.executeQuery("SELECT COUNT(*) FROM playlist_items").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
                stmt.executeQuery("SELECT COUNT(*) FROM play_history").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
            }
        }
    }

    @Test
    fun legacyUpgradeHelpersImportPersistedSafFoldersAndCleanOldFiles() {
        val planned = planLegacySafImport(
            persistedTreeUris = setOf("content://tree/b", "content://tree/a", " "),
            existingTreeUris = setOf("content://tree/a"),
            displayNameOf = { "Folder(${it.substringAfterLast('/')})" },
        )
        assertEquals(1, planned.size)
        assertEquals(
            WatchedFolder(
                id = planned.single().id,
                treeUri = "content://tree/b",
                displayName = "Folder(b)",
            ),
            planned.single(),
        )

        val root = createTempDirectory("legacy-cleanup-test").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val filesDir = File(root, "files").apply { mkdirs() }
            val targets = listOf(
                File(dbDir, "lusound.db"),
                File(dbDir, "lusound.db-wal"),
                File(dbDir, "lusound.db-shm"),
                File(filesDir, "playback-state.json"),
                File(filesDir, "folder-scan-state.json"),
            )
            targets.forEach { it.writeText("old") }
            val keepFile = File(dbDir, "sonora.db").apply { writeText("keep") }

            val deletedCount = deleteLegacyStorageFiles(dbDir, filesDir)
            assertEquals(targets.size, deletedCount)
            targets.forEach { assertFalse(it.exists()) }
            assertTrue(keepFile.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
