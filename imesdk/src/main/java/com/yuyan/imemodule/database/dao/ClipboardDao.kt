package com.yuyan.imemodule.database.dao

import androidx.room.Dao
import androidx.room.Query
import com.yuyan.imemodule.database.BaseDao
import com.yuyan.imemodule.database.entry.Clipboard

@Dao
interface ClipboardDao : BaseDao<Clipboard> {

    @Query("select * from clipboard ORDER BY isKeep DESC, time DESC")
    fun getAll(): List<Clipboard>

    @Query("select * from clipboard ORDER BY time DESC LIMIT 1")
    fun getLatest(): Clipboard?

    @Query("delete from clipboard where content = :content")
    fun deleteByContent(content: String)

    @Query("delete from clipboard")
    fun deleteAll()

    @Query("SELECT COUNT(*) FROM clipboard")
    fun getCount(): Int

    @Query("DELETE FROM clipboard WHERE content IN ( SELECT content FROM clipboard WHERE isKeep = 0 ORDER BY time ASC LIMIT :overflow)")
    fun deleteOldest(overflow: Int)

    /** 超期删除：只删没置顶（isKeep = 0）且早于 [beforeTime] 的记录 */
    @Query("DELETE FROM clipboard WHERE isKeep = 0 AND time < :beforeTime")
    fun deleteExpired(beforeTime: Long)

    @Query("SELECT COUNT(*) FROM clipboard WHERE isKeep = 0")
    fun getUnpinnedCount(): Int

    @Query("DELETE FROM clipboard WHERE isKeep = 0")
    fun deleteAllExceptKeep()
}
