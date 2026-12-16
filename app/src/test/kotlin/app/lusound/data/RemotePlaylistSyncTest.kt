package app.lusound.data

import app.lusound.core.model.Playlist
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.File
import java.sql.DriverManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Phase 3 remote playlist sync & deduplication invariants:
 * - Remote tracks stay isolated from local/CUE library visibility filters
 * - Lookup index on `playlists(remote_source_key, remote_playlist_id)` supports in-place re-sync
 * - Replacing synced items removes removed remote entries while preserving favorite flags
 */
class RemotePlaylistSyncTest {
    @Test
    fun remoteTracksAreExcludedFromLocalLibraryVisibility() {
        val local = Track(id = "loc:1", title = "Local Song", sourceKind = TrackSourceKind.LOCAL)
        val cue = Track(id = "cue:1", title = "CUE Track", sourceKind = TrackSourceKind.CUE)
        val remote = Track(
            id = "remote:wy:1",
            title = "Remote Track",
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "wy",
            remoteId = "1",
            isFavorite = true,
        )

        val localVisible = listOf(local, cue, remote).filterNot { it.isRemote }
        assertEquals(listOf("loc:1", "cue:1"), localVisible.map { it.id })

        val favorites = listOf(local, cue, remote).filter { it.isFavorite }
        assertEquals(listOf("remote:wy:1"), favorites.map { it.id })

        val remotePlaylist = Playlist(
            id = "pl1",
            name = "Synced",
            remoteSourceKey = "wy",
            remotePlaylistId = "9988",
            autoSync = true,
        )
        assertTrue(remotePlaylist.isRemoteSynced)
        assertFalse(Playlist(id = "pl2", name = "Local").isRemoteSynced)
    }

    @Test
    fun sonoraV1SchemaSupportsRemoteLookupAndInPlaceItemReplacement() {
        val schemaFile = listOf(
            File("schemas/app.lusound.data.SonoraDatabase/1.json"),
            File("app/schemas/app.lusound.data.SonoraDatabase/1.json"),
        ).firstOrNull { it.isFile }
            ?: error("Exported Room schema not found for app.lusound.data.SonoraDatabase/1.json")

        val root = Json.parseToJsonElement(schemaFile.readText(Charsets.UTF_8)).jsonObject
        val entities = root.getValue("database").jsonObject.getValue("entities").jsonArray

        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA foreign_keys = ON;")
                for (entityElement in entities) {
                    val entity = entityElement.jsonObject
                    val tableName = entity.getValue("tableName").jsonPrimitive.content
                    stmt.execute(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                    entity["indices"]?.jsonArray?.forEach { indexEl ->
                        stmt.execute(
                            indexEl.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tableName),
                        )
                    }
                    entity["contentSyncTriggers"]?.jsonArray?.forEach { triggerEl ->
                        stmt.execute(triggerEl.jsonPrimitive.content)
                    }
                }

                // Seed synced playlist + tracks
                stmt.execute(
                    """
                    INSERT INTO tracks (id, title, artist, album, album_artist, genre, duration, source_kind, source_key, remote_id, date_added, is_favorite)
                    VALUES
                      ('remote:wy:1', 'Song One', 'Artist', 'Album', 'Artist', '', 180.0, 'remotePlugin', 'wy', '1', 1000, 1),
                      ('remote:wy:2', 'Song Two', 'Artist', 'Album', 'Artist', '', 200.0, 'remotePlugin', 'wy', '2', 1000, 0);
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO playlists (id, name, description_text, is_system, created_at, updated_at, remote_source_key, remote_playlist_id, auto_sync, last_synced_at)
                    VALUES ('pl-wy-1', 'Daily Mix', '', 0, 1000, 1000, 'wy', '778899', 1, 1000);
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO playlist_items (item_id, playlist_id, track_id, sort_order, added_at)
                    VALUES ('i1', 'pl-wy-1', 'remote:wy:1', 0, 1000), ('i2', 'pl-wy-1', 'remote:wy:2', 1, 1000);
                    """.trimIndent(),
                )

                // Lookup by (remote_source_key, remote_playlist_id) matches PlaylistDao.findByRemote
                stmt.executeQuery("SELECT id FROM playlists WHERE remote_source_key = 'wy' AND remote_playlist_id = '778899'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("pl-wy-1", rs.getString(1))
                }

                // Re-sync in place: replace playlist items while favorite flag on remote:wy:1 persists
                stmt.execute("DELETE FROM playlist_items WHERE playlist_id = 'pl-wy-1';")
                stmt.execute("INSERT INTO playlist_items (item_id, playlist_id, track_id, sort_order, added_at) VALUES ('i3', 'pl-wy-1', 'remote:wy:1', 0, 2000);")

                stmt.executeQuery("SELECT COUNT(*) FROM playlist_items WHERE playlist_id = 'pl-wy-1'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
                }
                stmt.executeQuery("SELECT is_favorite FROM tracks WHERE id = 'remote:wy:1'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
                }
            }
        }
    }
}
