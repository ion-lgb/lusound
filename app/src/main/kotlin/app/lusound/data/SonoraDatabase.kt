package app.lusound.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

const val SONORA_DATABASE_NAME: String = "sonora.db"

@Database(
    entities = [
        TrackEntity::class,
        TrackFtsEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        WatchedFolderEntity::class,
        InstalledPluginEntity::class,
        PlayHistoryEntity::class,
        AppSettingEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class SonoraDatabase : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun playlists(): PlaylistDao
    abstract fun watchedFolders(): WatchedFolderDao
    abstract fun plugins(): PluginDao
    abstract fun playHistory(): PlayHistoryDao
    abstract fun settings(): SettingsDao
}

fun openSonoraDatabase(context: Context): SonoraDatabase =
    Room.databaseBuilder(context.applicationContext, SonoraDatabase::class.java, SONORA_DATABASE_NAME)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .addCallback(
            object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.setForeignKeyConstraintsEnabled(true)
                }
            },
        )
        .build()
