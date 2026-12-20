package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface StickerDao {
    @Transaction
    @Query("SELECT * FROM sticker_packs ORDER BY createdAt DESC")
    fun observePacksWithStickers(): Flow<List<StickerPackWithStickers>>

    @Transaction
    @Query("SELECT * FROM sticker_packs WHERE identifier = :packId")
    fun observePack(packId: String): Flow<StickerPackWithStickers?>

    @Query("SELECT * FROM stickers ORDER BY createdAt DESC LIMIT 12")
    fun observeRecentStickers(): Flow<List<StickerEntity>>

    @Query("SELECT * FROM sticker_packs ORDER BY createdAt DESC")
    fun getAllPacksSync(): List<StickerPackEntity>

    @Query("SELECT * FROM sticker_packs WHERE identifier = :packId LIMIT 1")
    fun getPackSync(packId: String): StickerPackEntity?

    @Query("SELECT * FROM stickers WHERE packIdentifier = :packId ORDER BY createdAt ASC")
    fun getStickersForPackSync(packId: String): List<StickerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPack(pack: StickerPackEntity)

    @Update
    suspend fun updatePack(pack: StickerPackEntity)

    @Query("DELETE FROM sticker_packs WHERE identifier = :packId")
    suspend fun deletePack(packId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSticker(sticker: StickerEntity)

    @Query("SELECT * FROM stickers WHERE id = :stickerId LIMIT 1")
    suspend fun getStickerById(stickerId: String): StickerEntity?

    @Query("DELETE FROM stickers WHERE id = :stickerId")
    suspend fun deleteSticker(stickerId: String)

    @Query("SELECT * FROM sticker_packs ORDER BY createdAt ASC LIMIT 1")
    suspend fun getFirstPack(): StickerPackEntity?

    @Query("SELECT COUNT(*) FROM stickers WHERE packIdentifier = :packId")
    suspend fun countStickersInPack(packId: String): Int
}
