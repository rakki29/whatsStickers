package com.example.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "sticker_packs")
data class StickerPackEntity(
    @PrimaryKey val identifier: String,
    val name: String,
    val publisher: String,
    val trayIconFileName: String,
    val imageDataVersion: Int = 1,
    val isAnimated: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "stickers",
    foreignKeys = [
        ForeignKey(
            entity = StickerPackEntity::class,
            parentColumns = ["identifier"],
            childColumns = ["packIdentifier"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["packIdentifier"])],
)
data class StickerEntity(
    @PrimaryKey val id: String,
    val packIdentifier: String,
    val webpFileName: String,
    val previewFileName: String,
    val clipMp4FileName: String?,
    val audioFileName: String?,
    val emojisCsv: String,
    val caption: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val frameCount: Int,
    val hasAudio: Boolean,
    val createdAt: Long = System.currentTimeMillis(),
)

data class StickerPackWithStickers(
    @Embedded val pack: StickerPackEntity,
    @Relation(
        parentColumn = "identifier",
        entityColumn = "packIdentifier",
    )
    val stickers: List<StickerEntity>,
)
