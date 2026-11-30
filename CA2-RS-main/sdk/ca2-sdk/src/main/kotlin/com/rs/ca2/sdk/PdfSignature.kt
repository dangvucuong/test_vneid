package com.rs.ca2.sdk

import java.security.MessageDigest
import java.util.Date
import java.util.Locale

internal object PdfSignature {
    const val CONTENTS_BYTES = 16384
    private const val BYTE_RANGE_PLACEHOLDER = "/ByteRange [0 /********** /********** /**********]"

    fun prepare(
        pdfBytes: ByteArray,
        pageNumber: Int,
        rect: SignRect?,
        signerName: String,
        reason: String,
        signingTime: Date,
        fontBytes: ByteArray,
    ): PreparedPdf {
        val name = signerName.trim()
        if (name.isEmpty()) throw Ca2Exception.Business("pdf", "Thiếu tên người ký.")
        if (fontBytes.isEmpty()) throw Ca2Exception.Business("pdf", "Thiếu font để ghi người ký.")
        val font = TrueTypeFont(fontBytes)
        var pdf = String(pdfBytes, Charsets.ISO_8859_1)
        if (!pdf.endsWith("\n")) pdf += "\n"
        val trailer = readTrailer(pdf)
        val offsets = readXref(pdf, trailer.xrefPos)
        val pageRef = pageReferenceAt(pdf, offsets, trailer.root, pageNumber)
        val pageIndex = objectNumber(pageRef)
        val pageBody = objectBody(pdf, offsets[pageIndex] ?: error("Không tìm thấy trang đã khoanh vùng."))
        val (pageWidth, pageHeight) = mediaBox(pageBody)
        val box = normalizeRect(rect, pageWidth, pageHeight)
        var next = trailer.size
        val signatureIndex = next++
        val widgetIndex = next++
        val formIndex = next++
        val appearanceIndex = next++
        val type0Index = next++
        val cidIndex = next++
        val descriptorIndex = next++
        val fontFileIndex = next++
        val unicodeIndex = next++
        val layout = layout(font, signatureLines(name, signingTime), box)
        val used = linkedMapOf<Int, Int>()
        val commands = buildString {
            append("q\n")
            append(checkMark(layout.checkX, layout.checkY, layout.checkSize))
            append("\nBT\n/F1 ${pdfNumber(layout.size)} Tf\n0.05 0.16 0.40 rg\n")
            layout.rows.forEach { row ->
                append("1 0 0 1 ${pdfNumber(row.x)} ${pdfNumber(row.y)} Tm\n")
                append(glyphText(font, row.text, used))
                append("\n")
            }
            append("ET\nQ\n")
        }
        val appearance = appearanceObject(appearanceIndex, box, type0Index, commands)
        val fontObjects = fontObjects(
            font, fontBytes, type0Index, cidIndex, descriptorIndex, fontFileIndex, unicodeIndex, used,
        )
        val contents = "0".repeat(CONTENTS_BYTES * 2)
        val signatureObject =
            "$signatureIndex 0 obj\n<<\n" +
                "/Type /Sig\n" +
                "/Filter /Adobe.PPKLite\n" +
                "/SubFilter /adbe.pkcs7.detached\n" +
                "$BYTE_RANGE_PLACEHOLDER\n" +
                "/Contents <$contents>\n" +
                "/Reason ${pdfLiteral(reason.ifBlank { "Ky VNeID tren mobile" })}\n" +
                "/M (${pdfDate(signingTime)})\n" +
                "/Name ${pdfUtf16(name)}\n" +
                ">>\nendobj\n"
        val widgetObject =
            "$widgetIndex 0 obj\n<<\n" +
                "/Type /Annot\n" +
                "/Subtype /Widget\n" +
                "/FT /Sig\n" +
                "/Rect [${pdfNumber(box.x)} ${pdfNumber(box.y)} ${pdfNumber(box.x + box.width)} ${pdfNumber(box.y + box.height)}]\n" +
                "/V $signatureIndex 0 R\n" +
                "/T (Signature1)\n" +
                "/F 4\n" +
                "/Border [0 0 0]\n" +
                "/AP << /N $appearanceIndex 0 R >>\n" +
                "/P $pageIndex 0 R\n" +
                ">>\nendobj\n"
        val formObject =
            "$formIndex 0 obj\n<<\n" +
                "/Type /AcroForm\n" +
                "/SigFlags 3\n" +
                "/Fields [$widgetIndex 0 R]\n" +
                ">>\nendobj\n"
        val rootIndex = objectNumber(trailer.root)
        val rootBody = objectBody(pdf, offsets[rootIndex] ?: throw Ca2Exception.Business("pdf", "Không đọc được catalog của PDF."))
            .replace(Regex("/AcroForm\\s+\\d+\\s+\\d+\\s+R"), "")
        val rootObject = "$rootIndex 0 obj\n<<\n$rootBody\n/AcroForm $formIndex 0 R\n>>\nendobj\n"
        val pageWithAnnot = if (Regex("/Annots\\s*\\[").containsMatchIn(pageBody)) {
            pageBody.replace(Regex("/Annots\\s*\\["), "/Annots [$widgetIndex 0 R ")
        } else {
            "$pageBody\n/Annots [$widgetIndex 0 R]"
        }
        val pageObject = "$pageIndex 0 obj\n<<\n$pageWithAnnot\n>>\nendobj\n"

        val pieces = mutableListOf(pdf)
        var cursor = pdf.length
        val added = mutableListOf<Pair<Int, Int>>()
        fun push(index: Int, text: String) {
            added += index to cursor
            pieces += text
            cursor += text.length
        }
        fontObjects.forEach { (index, text) -> push(index, text) }
        push(appearanceIndex, appearance)
        push(signatureIndex, signatureObject)
        push(widgetIndex, widgetObject)
        push(formIndex, formObject)
        push(rootIndex, rootObject)
        push(pageIndex, pageObject)
        val xrefStart = cursor
        val xref = buildString {
            append("xref\n0 1\n0000000000 65535 f \n")
            added.forEach { (index, offset) ->
                append("$index 1\n${offset.toString().padStart(10, '0')} 00000 n \n")
            }
            append("trailer\n<<\n")
            append("/Size $next\n")
            append("/Root ${trailer.root}\n")
            if (trailer.info.isNotEmpty()) append("/Info ${trailer.info}\n")
            append("/Prev ${trailer.xrefPos}\n")
            append(">>\n")
            append("startxref\n$xrefStart\n%%EOF\n")
        }
        pdf = pieces.joinToString("") + xref
        val rangeAt = pdf.indexOf(BYTE_RANGE_PLACEHOLDER)
        val contentsAt = pdf.indexOf("/Contents <", rangeAt)
        val placeholderAt = pdf.indexOf("<", contentsAt)
        val placeholderEnd = pdf.indexOf(">", placeholderAt)
        if (rangeAt < 0 || placeholderAt < 0 || placeholderEnd < 0) {
            throw Ca2Exception.Business("pdf", "Không tạo được vùng chữ ký trong PDF.")
        }
        val byteRange = intArrayOf(0, placeholderAt, placeholderEnd + 1, pdf.length - (placeholderEnd + 1))
        var actual = "/ByteRange [${byteRange.joinToString(" ")}]"
        if (actual.length > BYTE_RANGE_PLACEHOLDER.length) {
            throw Ca2Exception.Business("pdf", "File PDF lớn hơn vùng ByteRange dành sẵn.")
        }
        actual += " ".repeat(BYTE_RANGE_PLACEHOLDER.length - actual.length)
        pdf = pdf.substring(0, rangeAt) + actual + pdf.substring(rangeAt + BYTE_RANGE_PLACEHOLDER.length)
        return PreparedPdf(
            pdf = pdf.toByteArray(Charsets.ISO_8859_1),
            byteRange = byteRange,
            placeholderAt = placeholderAt,
            placeholderEnd = placeholderEnd,
            signingTime = signingTime,
        )
    }

    fun hashByteRange(pdf: ByteArray, byteRange: IntArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(pdf, byteRange[0], byteRange[1] - byteRange[0])
        digest.update(pdf, byteRange[2], byteRange[3])
        return digest.digest()
    }

    fun embed(prepared: PreparedPdf, cmsDer: ByteArray): ByteArray {
        val cms = CmsSignature.cmsHex(cmsDer)
        val capacity = prepared.placeholderEnd - prepared.placeholderAt - 1
        if (cms.length > capacity) {
            throw Ca2Exception.Business("pdf", "Chữ ký dài hơn vùng dành sẵn trong PDF.")
        }
        val padded = cms + "0".repeat(capacity - cms.length)
        val pdf = prepared.pdf.copyOf()
        padded.forEachIndexed { index, char ->
            pdf[prepared.placeholderAt + 1 + index] = char.code.toByte()
        }
        return pdf
    }

    private fun signatureLines(signerName: String, signingTime: Date): List<String> {
        return listOf("Người ký: $signerName", "Ngày giờ ký: ${formatSignTime(signingTime)}")
    }

    private fun layout(font: TrueTypeFont, lines: List<String>, rect: SignRect): TextLayout {
        val pad = 5.0
        val checkSize = maxOf(9.0, minOf(16.0, rect.height - pad * 2, rect.width * 0.22))
        val gap = 6.0
        val textMax = maxOf(rect.width - pad * 2 - checkSize - gap, 8.0)
        val fitted = fitText(font, lines, textMax, maxOf(rect.height - 6, 8.0))
        val widths = fitted.rows.map { font.width(it, fitted.size) }
        val widest = widths.maxOrNull() ?: 0.0
        val groupWidth = checkSize + gap + widest
        val groupX = maxOf(pad, (rect.width - groupWidth) / 2)
        val blockHeight = maxOf(fitted.rows.size * fitted.leading, fitted.size)
        val firstBaseline = (rect.height + blockHeight) / 2 - fitted.size
        return TextLayout(
            size = fitted.size,
            rows = fitted.rows.mapIndexed { index, text ->
                TextRow(
                    text = text,
                    x = groupX + checkSize + gap + maxOf((widest - widths[index]) / 2, 0.0),
                    y = firstBaseline - index * fitted.leading,
                )
            },
            checkX = groupX,
            checkY = maxOf((rect.height - checkSize) / 2, 2.0),
            checkSize = checkSize,
        )
    }

    private fun fitText(font: TrueTypeFont, lines: List<String>, maxWidth: Double, maxHeight: Double): FittedText {
        var size = 8.0
        while (size >= 5.0) {
            val rows = lines.flatMap { wrap(font, it, size, maxWidth) }
            val leading = size + 1.5
            if (rows.size * leading <= maxHeight + 1) return FittedText(size, rows, leading)
            size -= 0.5
        }
        val rows = lines.flatMap { wrap(font, it, 5.0, maxWidth) }
        val leading = 6.5
        val maxRows = maxOf(1, (maxHeight / leading).toInt())
        return FittedText(5.0, rows.take(maxRows), leading)
    }

    private fun wrap(font: TrueTypeFont, text: String, size: Double, maxWidth: Double): List<String> {
        val source = text.replace(Regex("\\s+"), " ").trim()
        if (source.isEmpty()) return emptyList()
        val rows = mutableListOf<String>()
        var current = ""
        source.split(" ").forEach { word ->
            val next = if (current.isEmpty()) word else "$current $word"
            if (font.width(next, size) <= maxWidth) {
                current = next
                return@forEach
            }
            if (current.isNotEmpty()) rows += current
            if (font.width(word, size) <= maxWidth) {
                current = word
                return@forEach
            }
            current = ""
            word.forEach { character ->
                val extended = current + character
                if (font.width(extended, size) <= maxWidth) {
                    current = extended
                } else {
                    if (current.isNotEmpty()) rows += current
                    current = character.toString()
                }
            }
        }
        if (current.isNotEmpty()) rows += current
        return rows
    }

    private fun glyphText(font: TrueTypeFont, text: String, used: MutableMap<Int, Int>): String {
        val hex = StringBuilder()
        var index = 0
        while (index < text.length) {
            val code = text.codePointAt(index)
            val glyph = font.glyphId(code)
            used.putIfAbsent(glyph, code)
            hex.append(glyph.toString(16).uppercase().padStart(4, '0'))
            index += Character.charCount(code)
        }
        return "<$hex> Tj"
    }

    private fun checkMark(x: Double, y: Double, size: Double): String {
        val cx = x + size / 2
        val cy = y + size / 2
        val radius = size / 2
        val curve = radius * 0.5522847498
        fun n(value: Double) = pdfNumber(value)
        return listOf(
            "0.13 0.69 0.30 rg",
            "${n(cx)} ${n(cy + radius)} m",
            "${n(cx + curve)} ${n(cy + radius)} ${n(cx + radius)} ${n(cy + curve)} ${n(cx + radius)} ${n(cy)} c",
            "${n(cx + radius)} ${n(cy - curve)} ${n(cx + curve)} ${n(cy - radius)} ${n(cx)} ${n(cy - radius)} c",
            "${n(cx - curve)} ${n(cy - radius)} ${n(cx - radius)} ${n(cy - curve)} ${n(cx - radius)} ${n(cy)} c",
            "${n(cx - radius)} ${n(cy + curve)} ${n(cx - curve)} ${n(cy + radius)} ${n(cx)} ${n(cy + radius)} c",
            "f",
            "1 1 1 RG",
            "1 J",
            "${n(maxOf(1.2, size * 0.12))} w",
            "${n(x + size * 0.26)} ${n(y + size * 0.5)} m",
            "${n(x + size * 0.44)} ${n(y + size * 0.3)} l",
            "${n(x + size * 0.76)} ${n(y + size * 0.7)} l",
            "S",
        ).joinToString("\n")
    }

    private fun appearanceObject(index: Int, rect: SignRect, fontIndex: Int, commands: String): String {
        val stream = commands.toByteArray(Charsets.ISO_8859_1)
        return "$index 0 obj\n<< /Type /XObject /Subtype /Form " +
            "/BBox [0 0 ${pdfNumber(rect.width)} ${pdfNumber(rect.height)}] " +
            "/Resources << /Font << /F1 $fontIndex 0 R >> >> " +
            "/Length ${stream.size} >>\nstream\n$commands\nendstream\nendobj\n"
    }

    private fun fontObjects(
        font: TrueTypeFont,
        bytes: ByteArray,
        type0: Int,
        cid: Int,
        descriptor: Int,
        file: Int,
        unicode: Int,
        used: Map<Int, Int>,
    ): List<Pair<Int, String>> {
        val scale = 1000.0 / font.unitsPerEm
        fun em(value: Int) = (value * scale).toInt()
        val widths = used.keys.sorted().joinToString(" ") { glyph ->
            val sample = used[glyph] ?: 0
            "$glyph [${em(widthUnits(font, sample))}]"
        }
        val cmap = toUnicode(used)
        val fileText = "$file 0 obj\n<< /Length ${bytes.size} /Length1 ${bytes.size} >>\nstream\n" +
            String(bytes, Charsets.ISO_8859_1) +
            "\nendstream\nendobj\n"
        val descriptorText =
            "$descriptor 0 obj\n<< /Type /FontDescriptor /FontName /SignFont /Flags 32 " +
                "/FontBBox [${em(font.xMin)} ${em(font.yMin)} ${em(font.xMax)} ${em(font.yMax)}] " +
                "/ItalicAngle 0 /Ascent ${em(font.ascent)} /Descent ${em(font.descent)} " +
                "/CapHeight ${em(font.ascent)} /StemV 80 /FontFile2 $file 0 R >>\nendobj\n"
        val cidText =
            "$cid 0 obj\n<< /Type /Font /Subtype /CIDFontType2 /BaseFont /SignFont " +
                "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
                "/FontDescriptor $descriptor 0 R /CIDToGIDMap /Identity /DW 1000 /W [$widths] >>\nendobj\n"
        val type0Text =
            "$type0 0 obj\n<< /Type /Font /Subtype /Type0 /BaseFont /SignFont /Encoding /Identity-H " +
                "/DescendantFonts [$cid 0 R] /ToUnicode $unicode 0 R >>\nendobj\n"
        val unicodeText = "$unicode 0 obj\n<< /Length ${cmap.length} >>\nstream\n$cmap\nendstream\nendobj\n"
        return listOf(
            file to fileText,
            descriptor to descriptorText,
            cid to cidText,
            type0 to type0Text,
            unicode to unicodeText,
        )
    }

    private fun widthUnits(font: TrueTypeFont, codePoint: Int): Int {
        return if (codePoint == 0) 0 else (font.width(String(Character.toChars(codePoint)), font.unitsPerEm.toDouble())).toInt()
    }

    private fun toUnicode(used: Map<Int, Int>): String {
        val rows = used.entries.joinToString("\n") { (glyph, code) ->
            "<${glyph.toString(16).uppercase().padStart(4, '0')}> <${code.toString(16).uppercase().padStart(4, '0')}>"
        }
        return """/CIDInit /ProcSet findresource begin
12 dict begin
begincmap
/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def
/CMapName /Adobe-Identity-UCS def
/CMapType 2 def
1 begincodespacerange
<0000> <FFFF>
endcodespacerange
${used.size} beginbfchar
$rows
endbfchar
endcmap
CMapName currentdict /CMap defineresource pop
end
end
"""
    }

    private fun mediaBox(body: String): Pair<Double, Double> {
        val match = Regex("/MediaBox\\s*\\[([^\\]]+)]").find(body) ?: return 595.0 to 842.0
        val numbers = Regex("[-+]?\\d*\\.?\\d+").findAll(match.groupValues[1]).map { it.value.toDouble() }.toList()
        if (numbers.size < 4) return 595.0 to 842.0
        return (numbers[2] - numbers[0]) to (numbers[3] - numbers[1])
    }

    private fun normalizeRect(rect: SignRect?, pageWidth: Double, pageHeight: Double): SignRect {
        val width = minOf(maxOf(rect?.width ?: 184.0, 36.0), pageWidth)
        val height = minOf(maxOf(rect?.height ?: 54.0, 20.0), pageHeight)
        val rawX = rect?.x ?: 36.0
        val rawY = rect?.y ?: 36.0
        val x = minOf(maxOf(if (rawX.isFinite()) rawX else 36.0, 0.0), maxOf(pageWidth - width, 0.0))
        val y = minOf(maxOf(if (rawY.isFinite()) rawY else 36.0, 0.0), maxOf(pageHeight - height, 0.0))
        return SignRect(x, y, width, height)
    }

    private fun pdfNumber(value: Double): String {
        if (!value.isFinite()) return "0"
        return String.format(Locale.US, "%.2f", value)
    }

    private fun pdfLiteral(value: String): String {
        val text = value.replace(Regex("[^\\u0020-\\u007E]"), "")
            .replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
        return "($text)"
    }

    private fun pdfUtf16(value: String): String {
        val hex = buildString {
            append("FEFF")
            value.forEach { append(it.code.toString(16).uppercase().padStart(4, '0')) }
        }
        return "<$hex>"
    }

    private fun pdfDate(date: Date): String {
        val calendar = java.util.Calendar.getInstance()
        calendar.time = date
        fun pad(value: Int) = value.toString().padStart(2, '0')
        val offsetMinutes = calendar.get(java.util.Calendar.ZONE_OFFSET) / 60000 +
            calendar.get(java.util.Calendar.DST_OFFSET) / 60000
        val sign = if (offsetMinutes >= 0) "+" else "-"
        val absolute = kotlin.math.abs(offsetMinutes)
        return "D:${calendar.get(java.util.Calendar.YEAR)}" +
            pad(calendar.get(java.util.Calendar.MONTH) + 1) +
            pad(calendar.get(java.util.Calendar.DAY_OF_MONTH)) +
            pad(calendar.get(java.util.Calendar.HOUR_OF_DAY)) +
            pad(calendar.get(java.util.Calendar.MINUTE)) +
            pad(calendar.get(java.util.Calendar.SECOND)) +
            "$sign${pad(absolute / 60)}'${pad(absolute % 60)}'"
    }

    private fun formatSignTime(date: Date): String {
        val calendar = java.util.Calendar.getInstance()
        calendar.time = date
        fun pad(value: Int) = value.toString().padStart(2, '0')
        return "${pad(calendar.get(java.util.Calendar.DAY_OF_MONTH))}/" +
            "${pad(calendar.get(java.util.Calendar.MONTH) + 1)}/" +
            "${calendar.get(java.util.Calendar.YEAR)} " +
            "${pad(calendar.get(java.util.Calendar.HOUR_OF_DAY))}:" +
            "${pad(calendar.get(java.util.Calendar.MINUTE))}:" +
            pad(calendar.get(java.util.Calendar.SECOND))
    }

    private data class Trailer(val root: String, val info: String, val size: Int, val xrefPos: Int)

    private fun readTrailer(pdf: String): Trailer {
        val trailerAt = pdf.lastIndexOf("trailer")
        val startxrefAt = pdf.lastIndexOf("startxref")
        val eofAt = pdf.lastIndexOf("%%EOF")
        if (trailerAt < 0 || startxrefAt < 0 || eofAt < 0) {
            throw Ca2Exception.Business("pdf", "PDF không có trailer hợp lệ.")
        }
        val trailer = pdf.substring(trailerAt, startxrefAt)
        val root = Regex("/Root\\s+(\\d+\\s+\\d+\\s+R)").find(trailer)
        val info = Regex("/Info\\s+(\\d+\\s+\\d+\\s+R)").find(trailer)
        val size = Regex("/Size\\s+(\\d+)").find(trailer)
        val xrefPos = pdf.substring(startxrefAt + "startxref".length, eofAt).trim().toIntOrNull()
        if (root == null || size == null || xrefPos == null) {
            throw Ca2Exception.Business("pdf", "Không đọc được catalog của PDF.")
        }
        return Trailer(root.groupValues[1], info?.groupValues?.get(1).orEmpty(), size.groupValues[1].toInt(), xrefPos)
    }

    private fun readXref(pdf: String, xrefPos: Int): Map<Int, Int> {
        var cursor = xrefPos
        while (cursor < pdf.length && pdf[cursor] in "\n\r ") cursor++
        if (!pdf.startsWith("xref", cursor)) {
            throw Ca2Exception.Business("pdf", "PDF dùng xref nén. Hãy chọn file PDF thường.")
        }
        cursor += 4
        val offsets = linkedMapOf<Int, Int>()
        while (cursor < pdf.length) {
            while (cursor < pdf.length && pdf[cursor] in "\n\r ") cursor++
            if (pdf.startsWith("trailer", cursor)) break
            val header = Regex("^(\\d+)\\s+(\\d+)").find(pdf.substring(cursor, minOf(cursor + 40, pdf.length)))
                ?: throw Ca2Exception.Business("pdf", "Không đọc được bảng xref.")
            val start = header.groupValues[1].toInt()
            val count = header.groupValues[2].toInt()
            cursor += header.value.length
            if (cursor < pdf.length && pdf[cursor] == '\r') cursor++
            if (cursor < pdf.length && pdf[cursor] == '\n') cursor++
            repeat(count) { index ->
                if (cursor + 18 > pdf.length) throw Ca2Exception.Business("pdf", "Dòng xref không đủ dữ liệu.")
                val entry = pdf.substring(cursor, cursor + 20)
                if (entry.getOrNull(17) == 'n') offsets[start + index] = entry.substring(0, 10).trim().toInt()
                cursor += 20
            }
        }
        return offsets
    }

    private fun objectBody(pdf: String, offset: Int): String {
        val slice = pdf.substring(offset)
        val end = slice.indexOf("endobj")
        if (end < 0) throw Ca2Exception.Business("pdf", "Không tìm thấy endobj.")
        val source = slice.substring(0, end)
        val open = source.indexOf("<<")
        val close = source.lastIndexOf(">>")
        if (open < 0 || close < 0) throw Ca2Exception.Business("pdf", "Đối tượng PDF không phải dictionary.")
        return source.substring(open + 2, close)
    }

    private fun pageReferenceAt(pdf: String, offsets: Map<Int, Int>, rootRef: String, pageNumber: Int): String {
        val root = objectBody(pdf, offsets[objectNumber(rootRef)] ?: throw Ca2Exception.Business("pdf", "PDF không có trang."))
        val pagesMatch = Regex("/Pages\\s+(\\d+\\s+\\d+\\s+R)").find(root)
            ?: throw Ca2Exception.Business("pdf", "PDF không có trang.")
        val pages = objectBody(pdf, offsets[objectNumber(pagesMatch.groupValues[1])] ?: throw Ca2Exception.Business("pdf", "PDF không có trang."))
        val refs = pageReferences(pages)
        val chosen = refs.getOrNull((pageNumber.takeIf { it > 0 } ?: 1) - 1)
            ?: throw Ca2Exception.Business("pdf", "Không tìm thấy trang đã khoanh vùng.")
        val body = objectBody(pdf, offsets[objectNumber(chosen)] ?: throw Ca2Exception.Business("pdf", "Không tìm thấy trang đã khoanh vùng."))
        if (Regex("/Type\\s*/Pages\\b").containsMatchIn(body)) {
            return pageReferences(body).firstOrNull()
                ?: throw Ca2Exception.Business("pdf", "Không đọc được trang PDF.")
        }
        return chosen
    }

    private fun pageReferences(body: String): List<String> {
        val kids = Regex("/Kids\\s*\\[([^\\]]+)]").find(body) ?: return emptyList()
        return Regex("(\\d+)\\s+(\\d+)\\s+R").findAll(kids.groupValues[1]).map { "${it.groupValues[1]} ${it.groupValues[2]} R" }.toList()
    }

    private fun objectNumber(reference: String): Int {
        val match = Regex("^(\\d+)\\s+\\d+\\s+R$").find(reference.trim())
            ?: throw Ca2Exception.Business("pdf", "Không đọc được số đối tượng PDF.")
        return match.groupValues[1].toInt()
    }
}

internal data class PreparedPdf(
    val pdf: ByteArray,
    val byteRange: IntArray,
    val placeholderAt: Int,
    val placeholderEnd: Int,
    val signingTime: Date,
)

private data class TextLayout(
    val size: Double,
    val rows: List<TextRow>,
    val checkX: Double,
    val checkY: Double,
    val checkSize: Double,
)

private data class TextRow(val text: String, val x: Double, val y: Double)
private data class FittedText(val size: Double, val rows: List<String>, val leading: Double)

data class SignRect(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
)
