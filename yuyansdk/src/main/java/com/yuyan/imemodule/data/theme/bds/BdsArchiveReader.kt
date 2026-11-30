package com.yuyan.imemodule.data.theme.bds

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * 百度输入法 .bds 皮肤读取器。
 *
 * .bds 本质上是一个 zip。但市面上大量皮肤会把“中央目录”标记为加密（flag bit 0），
 * 实际 payload 却是普通 raw deflate，标准 ZipInputStream / ZipFile 会直接抛出
 * “encrypted ZIP entry not supported”。所以这里不依赖中央目录的加密标记，
 * 只按本地头定位数据，然后用 Inflater(true) 解压。
 *
 * 只处理“标记异常但数据未加密”的兼容包；真正加密的包不做破解，会抛出异常由上层提示。
 */
object BdsArchiveReader {

    private const val TAG = "BdsArchiveReader"
    private const val MAX_ENTRIES = 4096
    private const val MAX_TOTAL_UNCOMPRESSED = 256L * 1024 * 1024
    private const val MAX_ENTRY_UNCOMPRESSED = 64L * 1024 * 1024

    data class Entry(val name: String, val bytes: ByteArray)

    fun read(file: File): Map<String, ByteArray> {
        require(file.exists()) { "皮肤文件不存在" }
        val bytes = file.readBytes()
        if (bytes.size < 4) throw IllegalArgumentException("不是有效的 .bds 文件")

        // 先按本地头顺序扫描。百度皮肤的中央目录经常被标成 encrypted，
        // 但数据本身是 raw deflate；本地头扫描是唯一可靠路径。
        val local = runCatching { readByLocalHeaders(bytes) }
            .onFailure { Log.w(TAG, "本地头扫描失败，尝试中央目录: ${it.message}") }
            .getOrNull()

        val central = if (local.isNullOrEmpty()) {
            runCatching { readByCentralDirectory(bytes) }
                .onFailure { Log.w(TAG, "读取中央目录失败: ${it.message}") }
                .getOrNull()
        } else {
            null
        }

        val rawEntries = if (!local.isNullOrEmpty()) local else central.orEmpty()

        if (rawEntries.isEmpty()) throw IllegalArgumentException("皮肤包内没有可读取的文件")

        var total = 0L
        val result = LinkedHashMap<String, ByteArray>()
        for (entry in rawEntries) {
            val name = normalizeName(entry.first)
            if (name.isEmpty() || name.endsWith("/")) continue
            val data = entry.second
            if (data.size > MAX_ENTRY_UNCOMPRESSED) {
                throw IllegalArgumentException("皮肤内文件过大: $name")
            }
            total += data.size
            if (total > MAX_TOTAL_UNCOMPRESSED) {
                throw IllegalArgumentException("皮肤解压后体积超过限制")
            }
            result[name] = data
            if (result.size > MAX_ENTRIES) throw IllegalArgumentException("皮肤文件数量超过限制")
        }
        return result
    }

    private fun readByCentralDirectory(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val eocd = findEocd(bytes) ?: return emptyList()
        val count = u16(bytes, eocd + 10)
        val cdOffset = u32(bytes, eocd + 16)
        if (cdOffset <= 0 || cdOffset >= bytes.size) return emptyList()

        var p = cdOffset
        val result = ArrayList<Pair<String, ByteArray>>(count)
        repeat(count) {
            if (p + 46 > bytes.size || u32(bytes, p) != 0x02014b50) return@repeat
            val flags = u16(bytes, p + 8)
            val method = u16(bytes, p + 10)
            val crc = u32(bytes, p + 16)
            val compressedSize = u32(bytes, p + 20)
            val uncompressedSize = u32(bytes, p + 24)
            val nameLen = u16(bytes, p + 28)
            val extraLen = u16(bytes, p + 30)
            val commentLen = u16(bytes, p + 32)
            val localOffset = u32(bytes, p + 42)
            val name = decodeName(bytes, p + 46, nameLen, flags)

            val data = runCatching {
                readEntryData(bytes, localOffset, method, compressedSize, uncompressedSize)
            }.onFailure {
                Log.w(TAG, "解压失败 $name: ${it.message}")
            }.getOrNull()
            if (data != null) {
                verifyCrc(name, crc.toLong(), data)
                result.add(name to data)
            }
            p += 46 + nameLen + extraLen + commentLen
        }
        return result
    }

    private fun readByLocalHeaders(bytes: ByteArray): List<Pair<String, ByteArray>> {
        var p = 0
        val result = ArrayList<Pair<String, ByteArray>>()
        while (p + 30 <= bytes.size) {
            if (u32(bytes, p) != 0x04034b50) {
                p++
                continue
            }
            val flags = u16(bytes, p + 6)
            val method = u16(bytes, p + 8)
            val crc = u32(bytes, p + 14)
            val compressedSize = u32(bytes, p + 18)
            val uncompressedSize = u32(bytes, p + 22)
            val nameLen = u16(bytes, p + 26)
            val extraLen = u16(bytes, p + 28)
            val name = decodeName(bytes, p + 30, nameLen, flags)
            val dataStart = p + 30 + nameLen + extraLen
            if (dataStart > bytes.size) break

            val data = runCatching {
                if (method == 0) {
                    // 目录项的本地头写的是 method=0、compressedSize=0，
                    // 不能把后面整个包都当成它的内容，否则会瞬间吃掉几十 MB。
                    if (compressedSize <= 0) ByteArray(0)
                    else bytes.copyOfRange(dataStart, (dataStart + compressedSize).coerceAtMost(bytes.size))
                } else {
                    inflateRaw(bytes, dataStart, bytes.size - dataStart)
                }
            }.onFailure {
                Log.w(TAG, "顺序解压失败 $name: ${it.message}")
            }.getOrNull()

            if (data != null) {
                verifyCrc(name, crc.toLong(), data)
                result.add(name to data)
            }

            p = if (compressedSize > 0) (dataStart + compressedSize).toInt() else {
                findNextLocalHeader(bytes, dataStart)
            }
        }
        return result
    }

    private fun readEntryData(
        bytes: ByteArray,
        localOffset: Int,
        method: Int,
        compressedSize: Int,
        uncompressedSize: Int,
    ): ByteArray {
        val offset = localOffset
        if (offset < 0 || offset + 30 > bytes.size || u32(bytes, offset) != 0x04034b50) {
            throw IllegalArgumentException("本地文件头损坏")
        }
        val localNameLen = u16(bytes, offset + 26)
        val localExtraLen = u16(bytes, offset + 28)
        val dataStart = offset + 30 + localNameLen + localExtraLen
        if (dataStart > bytes.size) throw IllegalArgumentException("数据偏移越界")

        return when (method) {
            0 -> {
                if (compressedSize <= 0) ByteArray(0)
                else bytes.copyOfRange(dataStart, (dataStart + compressedSize).coerceAtMost(bytes.size))
            }
            8 -> {
                val available = bytes.size - dataStart
                val length = if (compressedSize > 0) {
                    minOf(compressedSize.toInt(), available)
                } else {
                    available
                }
                inflateRaw(bytes, dataStart, length)
            }
            else -> throw IllegalArgumentException("不支持的压缩方式: $method")
        }
    }

    private fun inflateRaw(bytes: ByteArray, start: Int, length: Int): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(bytes, start, length)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, n)
                }
            }
            if (out.size() == 0) throw IllegalArgumentException("空压缩流")
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun findNextLocalHeader(bytes: ByteArray, from: Int): Int {
        var i = from
        while (i + 4 <= bytes.size) {
            if (u32(bytes, i) == 0x04034b50) return i
            i++
        }
        return bytes.size
    }

    private fun findEocd(bytes: ByteArray): Int? {
        var i = bytes.size - 22
        val min = maxOf(0, bytes.size - 22 - 0xFFFF)
        while (i >= min) {
            if (u32(bytes, i) == 0x06054b50) return i
            i--
        }
        return null
    }

    private fun verifyCrc(name: String, expected: Long, data: ByteArray) {
        if (expected == 0L) return
        val crc = CRC32().apply { update(data) }.value
        if (crc != expected) Log.w(TAG, "CRC 不匹配: $name")
    }

    private fun normalizeName(raw: String): String {
        return raw.replace('\\', '/').trimStart('/').trim()
    }

    private fun decodeName(bytes: ByteArray, offset: Int, length: Int, flags: Int): String {
        if (offset < 0 || length <= 0 || offset + length > bytes.size) return ""
        val raw = bytes.copyOfRange(offset, offset + length)
        if ((flags and 0x800) != 0) return String(raw, Charsets.UTF_8)
        val utf8 = String(raw, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        return runCatching { String(raw, Charset.forName("GBK")) }.getOrDefault("")
    }

    private fun u16(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 4 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }
}
