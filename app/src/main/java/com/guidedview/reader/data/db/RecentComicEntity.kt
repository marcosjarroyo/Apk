package com.guidedview.reader.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One row per comic ever opened. The primary key is the content:// URI
 * string itself -- Android's persistable URI permission (requested when the
 * file is first picked, see ReaderScreen's OpenDocument launcher) means we
 * can just re-open this exact URI next time, no need to duplicate the
 * file's bytes anywhere (unlike the browser demo, which had to copy the
 * whole file into IndexedDB because a web page can't hold a durable handle
 * to an arbitrary local file across reloads).
 */
@Entity(tableName = "recent_comics")
data class RecentComicEntity(
    @PrimaryKey val uri: String,
    val displayName: String,
    val lastPageIndex: Int,
    val lastPanelIndex: Int,
    val mode: String,          // "GUIDED" or "FULL_PAGE"
    val readingOrder: String,  // "LTR" or "RTL"
    val lastOpenedAt: Long
)
