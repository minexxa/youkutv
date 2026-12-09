package com.youku.tv.data.db

import android.content.Context
import androidx.room.*

/** 收藏 */
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val vid: String,
    val title: String,
    val poster: String?,
    val showId: String?,
    val savedAt: Long,
)

/** 观看历史（含断点续播位置） */
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val vid: String,
    val title: String,
    val poster: String?,
    val showId: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites ORDER BY savedAt DESC")
    suspend fun all(): List<FavoriteEntity>

    @Query("SELECT * FROM favorites WHERE vid = :vid")
    suspend fun get(vid: String): FavoriteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE vid = :vid")
    suspend fun delete(vid: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY updatedAt DESC LIMIT 50")
    suspend fun recent(): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE vid = :vid")
    suspend fun get(vid: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: HistoryEntity)
}

@Database(entities = [FavoriteEntity::class, HistoryEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao

    companion object {
        @Volatile private var inst: AppDatabase? = null
        fun get(ctx: Context): AppDatabase = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx, AppDatabase::class.java, "youku_tv.db")
                .fallbackToDestructiveMigration()
                .build().also { inst = it }
        }
    }
}
