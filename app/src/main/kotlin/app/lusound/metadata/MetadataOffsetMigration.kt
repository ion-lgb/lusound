package app.lusound.metadata

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v7 → v8: append the per-track lyric timing offset column.
 *
 * Append-only with `NOT NULL DEFAULT 0`, so existing rows and cascading children stay intact.
 */
internal fun metadataOffsetMigration(): List<String> = listOf(
    "ALTER TABLE `track_metadata` ADD COLUMN `lyricsOffsetMs` INTEGER NOT NULL DEFAULT 0",
)

val METADATA_OFFSET_MIGRATION: Migration = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        metadataOffsetMigration().forEach(db::execSQL)
    }
}
