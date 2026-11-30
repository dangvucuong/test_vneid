package com.rs.ca2.sdk

internal class TrueTypeFont(private val data: ByteArray) {
    val unitsPerEm: Int
    val ascent: Int
    val descent: Int
    val xMin: Int
    val yMin: Int
    val xMax: Int
    val yMax: Int
    private val glyphOf: (Int) -> Int
    private val advances: IntArray
    private val fallbackAdvance: Int

    init {
        if (data.size < 12) throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
        val tables = mutableMapOf<String, Int>()
        val count = u16(4)
        var cursor = 12
        repeat(count) {
            if (cursor + 16 > data.size) throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
            val tag = String(data, cursor, 4, Charsets.US_ASCII)
            tables[tag] = u32(cursor + 8)
            cursor += 16
        }
        val head = tables["head"] ?: throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
        val hhea = tables["hhea"] ?: throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
        val hmtx = tables["hmtx"] ?: throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
        val cmap = tables["cmap"] ?: throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
        unitsPerEm = u16(head + 18).coerceAtLeast(1)
        xMin = s16(head + 36)
        yMin = s16(head + 38)
        xMax = s16(head + 40)
        yMax = s16(head + 42)
        ascent = s16(hhea + 4)
        descent = s16(hhea + 6)
        val metrics = u16(hhea + 34).coerceAtLeast(1)
        advances = IntArray(metrics) { index -> u16(hmtx + index * 4) }
        fallbackAdvance = advances.last()
        glyphOf = readCmap(cmap)
    }

    fun glyphId(codePoint: Int): Int = glyphOf(codePoint)

    fun width(text: String, size: Double): Double {
        var units = 0
        var index = 0
        while (index < text.length) {
            val code = text.codePointAt(index)
            val glyph = glyphId(code)
            units += if (glyph in advances.indices) advances[glyph] else fallbackAdvance
            index += Character.charCount(code)
        }
        return units * size / unitsPerEm
    }

    private fun readCmap(offset: Int): (Int) -> Int {
        val subtables = u16(offset + 2)
        var format12 = -1
        var format4 = -1
        for (index in 0 until subtables) {
            val entry = offset + 4 + index * 8
            val platform = u16(entry)
            val encoding = u16(entry + 2)
            val sub = offset + u32(entry + 4)
            val format = u16(sub)
            val unicode = platform == 0 || (platform == 3 && (encoding == 1 || encoding == 10))
            if (!unicode) continue
            if (format == 12) format12 = sub
            if (format == 4) format4 = sub
        }
        if (format12 >= 0) return format12(format12)
        if (format4 >= 0) return format4(format4)
        throw Ca2Exception.Business("font", "Không đọc được font chữ ký.")
    }

    private fun format4(offset: Int): (Int) -> Int {
        val segCount = u16(offset + 6) / 2
        var pos = offset + 14
        val endCode = IntArray(segCount) { u16(pos + it * 2) }
        pos += segCount * 2 + 2
        val startCode = IntArray(segCount) { u16(pos + it * 2) }
        pos += segCount * 2
        val idDelta = IntArray(segCount) { s16(pos + it * 2) }
        pos += segCount * 2
        val idRangeOffset = IntArray(segCount) { u16(pos + it * 2) }
        val rangePos = pos
        return { code ->
            val segment = endCode.indexOfFirst { code <= it }
            if (segment < 0 || code < startCode[segment]) 0
            else if (idRangeOffset[segment] == 0) (code + idDelta[segment]) and 0xffff
            else {
                val glyphPos = rangePos + segment * 2 + idRangeOffset[segment] + (code - startCode[segment]) * 2
                val glyph = if (glyphPos + 1 < data.size) u16(glyphPos) else 0
                if (glyph == 0) 0 else (glyph + idDelta[segment]) and 0xffff
            }
        }
    }

    private fun format12(offset: Int): (Int) -> Int {
        val groups = u32(offset + 12)
        val records = (0 until groups).map { index ->
            val at = offset + 16 + index * 12
            intArrayOf(u32(at), u32(at + 4), u32(at + 8))
        }
        return { code ->
            val group = records.firstOrNull { code >= it[0] && code <= it[1] }
            if (group == null) 0 else group[2] + (code - group[0])
        }
    }

    private fun u16(offset: Int): Int {
        return ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)
    }

    private fun u32(offset: Int): Int {
        return ((data[offset].toInt() and 0xff) shl 24) or
            ((data[offset + 1].toInt() and 0xff) shl 16) or
            ((data[offset + 2].toInt() and 0xff) shl 8) or
            (data[offset + 3].toInt() and 0xff)
    }

    private fun s16(offset: Int): Int = u16(offset).toShort().toInt()
}
