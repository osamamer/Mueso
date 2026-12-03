package com.akshay.musicplayer.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        OnlinePlaylistEntity::class,
        OnlinePlaylistTrackEntity::class,
        PlayEntity::class,
        SyncItemEntity::class,
        SyncPlaylistEntity::class,
        SyncPlaylistItemEntity::class
    ],
    version = 9,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun onlinePlaylistDao(): OnlinePlaylistDao
    abstract fun accountDao(): AccountDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE online_playlists ADD COLUMN spotifyUrl TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE online_playlists ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE online_playlists ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlist_tracks ADD COLUMN dateAdded INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE online_playlist_tracks ADD COLUMN dateAdded INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN lastPlayedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE online_playlists ADD COLUMN lastPlayedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds listening history and account sync. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `plays` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, " +
                        "`album` TEXT, `durationMs` INTEGER NOT NULL, `artworkUrl` TEXT, `provider` TEXT, `providerId` TEXT, " +
                        "`startedAt` INTEGER NOT NULL, `msPlayed` INTEGER NOT NULL, `endReason` TEXT, `endPositionMs` INTEGER NOT NULL, " +
                        "`isSynced` INTEGER NOT NULL, `isDeleted` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_plays_startedAt` ON `plays` (`startedAt`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_items` (`collection` TEXT NOT NULL, `id` TEXT NOT NULL, `data` TEXT NOT NULL, " +
                        "`rev` INTEGER NOT NULL, `isDirty` INTEGER NOT NULL, `isDeleted` INTEGER NOT NULL, PRIMARY KEY(`collection`, `id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_playlists` (`localId` INTEGER NOT NULL, `remoteId` TEXT NOT NULL, " +
                        "`rev` INTEGER NOT NULL, `hash` TEXT NOT NULL, PRIMARY KEY(`localId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_playlist_items` (`localId` INTEGER NOT NULL, `trackId` INTEGER NOT NULL, " +
                        "`itemId` TEXT NOT NULL, PRIMARY KEY(`localId`, `trackId`))"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mueso_database"
                )
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
