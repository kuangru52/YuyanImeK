package com.yuyan.imemodule.database.entry

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 用户自造词实体
 */
@Entity(
    tableName = "user_word",
    indices = [
        Index(value = ["isEnabled", "t9"]),
        Index(value = ["isEnabled", "pinyinHead"]),
        Index(value = ["isEnabled", "word"])
    ]
)
data class UserWord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "word")
    var word: String,
    @ColumnInfo(name = "pinyin")
    var pinyin: String,
    @ColumnInfo(name = "pinyinHead")
    var pinyinHead: String = "",
    @ColumnInfo(name = "t9")
    var t9: String = "",
    @ColumnInfo(name = "frequency")
    var frequency: Int = 100,
    @ColumnInfo(name = "time")
    val time: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "fileName")
    var fileName: String = "",
    @ColumnInfo(name = "isEnabled")
    var isEnabled: Boolean = true,
    @ColumnInfo(name = "schema")
    var schema: String = "全部方案"
)
