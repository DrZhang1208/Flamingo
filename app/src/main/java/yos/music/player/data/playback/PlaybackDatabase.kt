package yos.music.player.data.playback

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [PlaybackSongEntity::class, PlaybackQueueEntity::class, PlaybackStateEntity::class],
    version = 3,
    exportSchema = false
)
abstract class PlaybackDatabase : RoomDatabase() {
    abstract fun playbackDao(): PlaybackDao

    companion object {
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playback_state ADD COLUMN playCounted INTEGER")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playback_state ADD COLUMN wanderMode INTEGER")
                db.execSQL("ALTER TABLE playback_state ADD COLUMN queueIndex INTEGER")
            }
        }

        @Volatile private var instance: PlaybackDatabase? = null

        fun get(context: Context): PlaybackDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PlaybackDatabase::class.java,
                    "playback.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
    }
}
