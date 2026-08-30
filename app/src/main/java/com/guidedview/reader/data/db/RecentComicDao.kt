package com.guidedview.reader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentComicDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(comic: RecentComicEntity)

    @Query("SELECT * FROM recent_comics ORDER BY lastOpenedAt DESC LIMIT 1")
    suspend fun mostRecent(): RecentComicEntity?

    @Query("SELECT * FROM recent_comics ORDER BY lastOpenedAt DESC")
    fun allRecent(): Flow<List<RecentComicEntity>>

    @Query("SELECT * FROM recent_comics WHERE uri = :uri LIMIT 1")
    suspend fun findByUri(uri: String): RecentComicEntity?

    @Query("DELETE FROM recent_comics WHERE uri = :uri")
    suspend fun delete(uri: String)
}
