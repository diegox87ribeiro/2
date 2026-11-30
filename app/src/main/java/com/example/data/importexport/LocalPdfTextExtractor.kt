package com.example.data.importexport

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import kotlin.math.abs

/**
 * Extrator de texto PDF em Kotlin puro (sem dependências externas), voltado para leitura
 * local e instantânea de Notas de Corretagem padrão SINACOR e Extratos de Corretora em PDF.
 *
 * Suporta objetos indiretos, fluxos `/FlateDecode` e `/ASCII85Decode`, mapas `/ToUnicode`
 * (`beginbfchar` e `beginbfrange` com destino escalar ou array), Form XObjects (`/Do`)
 * e reconstrução espacial de linhas pelas coordenadas transformadas `(x, y)` de cada página.
 *
 * Para PDFs escaneados (apenas imagem) ou criptografados, retorna lista vazia para que
 * o fluxo utilize o fallback multimodal via Gemini.
 */
object LocalPdfTextExtractor {

    private data class PdfObj(
        val id: Int,
        val header: String,
        val streamBytes: ByteArray?
    )

    private data class Matrix(
        val a: Double = 1.0,
        val b: Double = 0.0,
        val c: Double = 0.0,
        val d: Double = 1.0,
        val e: Double = 0.0,
        val f: Double = 0.0
    ) {
        fun multiply(other: Matrix): Matrix = Matrix(
            a = a * other.a + b * other.c,
            b = a * other.b + b * other.d,
            c = c * other.a + d * other.c,
            d = c * other.b + d * other.d,
            e = e * other.a + f * other.c + other.e,
            f = e * other.b + f * other.d + other.f
        )
    }

    private data class ToUnicodeMap(
        val singleByte: Map<Int, String> = emptyMap(),
        val doubleByte: Map<Int, String> = emptyMap(),
        val isTwoBytePreferred: Boolean = false
    ) {
        fun decode(rawBytes: ByteArray): String {
            if (rawBytes.isEmpty()) return ""
            val sb = StringBuilder(rawBytes.size)
            if (isTwoBytePreferred && rawBytes.size >= 2) {
                var i = 0
                while (i + 1 < rawBytes.size) {
                    val code = ((rawBytes[i].toInt() and 0xFF) shl 8) or (rawBytes[i + 1].toInt() and 0xFF)
                    val mapped = doubleByte[code]
                    if (mapped != null) {
                        sb.append(mapped)
                    } else if (code in 0x20..0x7E) {
                        sb.append(code.toChar())
                    }
                    i += 2
                }
                return sb.toString()
            }
            for (b in rawBytes) {
                val code = b.toInt() and 0xFF
                val mapped = singleByte[code]
                if (mapped != null) {
                    sb.append(mapped)
                } else if (code in 0x20..0xFF) {
                    sb.append(winAnsiChar(code))
                }
            }
            return sb.toString()
        }
    }

    private data class TextFragment(
        val x: Double,
        val y: Double,
        val text: String
    )

    private sealed interface Token {
        data class Number(val value: Double) : Token
        data class Name(val name: String) : Token
        data class Str(val bytes: ByteArray, val isHex: Boolean) : Token
        data class Array(val items: List<Token>) : Token
        data class Op(val name: String) : Token
    }

    private val OBJ_START_REGEX = Regex("""(?m)(?:^|[\r\n])\s*(\d+)\s+(\d+)\s+obj\b""")
    private val REF_REGEX = Regex("""(\d+)\s+\d+\s+R""")

    /**
     * Extrai o texto de todas as páginas de um PDF, preservando a ordem visual das linhas.
     * Retorna lista vazia caso o PDF seja criptografado, corrompido ou apenas imagem.
     */
    fun extractPages(pdfBytes: ByteArray): List<String> {
        if (pdfBytes.size < 32) return emptyList()
        val latin = String(pdfBytes, Charsets.ISO_8859_1)
        if (latin.contains("/Encrypt")) return emptyList()

        val objects = parseObjects(pdfBytes, latin)
        if (objects.isEmpty()) return emptyList()

        val pageIds = collectPageObjectIds(objects)
        if (pageIds.isEmpty()) return emptyList()

        val cmapCache = hashMapOf<Int, ToUnicodeMap>()
        val pagesOut = mutableListOf<String>()

        for (pageId in pageIds) {
            val pageObj = objects[pageId] ?: continue
            val fontMaps = resolveFontMapsForDict(pageObj.header, objects, cmapCache)
            val xObjectIds = resolveXObjectsForDict(pageObj.header, objects)
            val contentIds = resolveContentStreamIds(pageObj.header, objects)

            val fragments = mutableListOf<TextFragment>()
            for (cid in contentIds) {
                val cObj = objects[cid] ?: continue
                val decoded = decodeObjectStream(cObj) ?: continue
                parseContentStream(
                    streamBytes = decoded,
                    fontMaps = fontMaps,
                    xObjectIds = xObjectIds,
                    objects = objects,
                    cmapCache = cmapCache,
                    initialCtm = Matrix(),
                    fragments = fragments,
                    depth = 0
                )
            }
            pagesOut.add(reconstructLines(fragments))
        }

        return pagesOut
    }

    private fun parseObjects(pdfBytes: ByteArray, latin: String): Map<Int, PdfObj> {
        val result = linkedMapOf<Int, PdfObj>()
        val matches = OBJ_START_REGEX.findAll(latin).toList()
        for (idx in matches.indices) {
            val m = matches[idx]
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val bodyStart = m.range.last + 1
            val nextLimit = if (idx + 1 < matches.size) matches[idx + 1].range.first else latin.length
            val endObjIdx = latin.indexOf("endobj", bodyStart).let { found ->
                if (found in bodyStart..nextLimit) found else nextLimit
            }
            val streamKwIdx = findStreamKeyword(latin, bodyStart, endObjIdx)
            if (streamKwIdx >= 0) {
                val header = latin.substring(bodyStart, streamKwIdx)
                var dataStart = streamKwIdx + 6
                if (dataStart < endObjIdx && pdfBytes[dataStart] == '\r'.code.toByte()) dataStart++
                if (dataStart < endObjIdx && pdfBytes[dataStart] == '\n'.code.toByte()) dataStart++
                val endStreamIdx = latin.lastIndexOf("endstream", endObjIdx)
                if (endStreamIdx in dataStart..endObjIdx) {
                    var dataEnd = endStreamIdx
                    while (dataEnd > dataStart && (pdfBytes[dataEnd - 1] == '\n'.code.toByte() || pdfBytes[dataEnd - 1] == '\r'.code.toByte())) {
                        dataEnd--
                    }
                    val streamSlice = pdfBytes.copyOfRange(dataStart, dataEnd)
                    result[id] = PdfObj(id = id, header = header, streamBytes = streamSlice)
                    continue
                }
            }
            val header = latin.substring(bodyStart, endObjIdx)
            result[id] = PdfObj(id = id, header = header, streamBytes = null)
        }
        return result
    }

    private fun findStreamKeyword(latin: String, start: Int, end: Int): Int {
        var pos = start
        while (pos < end) {
            val found = latin.indexOf("stream", pos)
            if (found < 0 || found >= end) return -1
            val prevOk = found == start || latin[found - 1].isWhitespace() || latin[found - 1] == '>'
            val afterIdx = found + 6
            val nextOk = afterIdx < end && (latin[afterIdx] == '\r' || latin[afterIdx] == '\n')
            if (prevOk && nextOk) return found
            pos = found + 6
        }
        return -1
    }

    private fun collectPageObjectIds(objects: Map<Int, PdfObj>): List<Int> {
        val pagesRoot = objects.values.firstOrNull { obj ->
            obj.header.contains("/Type") &&
                Regex("""/Type\s*/Pages\b""").containsMatchIn(obj.header) &&
                !obj.header.contains("/Parent")
        } ?: objects.values.firstOrNull { Regex("""/Type\s*/Pages\b""").containsMatchIn(it.header) }

        if (pagesRoot != null) {
            val collected = mutableListOf<Int>()
            val visited = hashSetOf<Int>()
            fun walk(nodeId: Int) {
                if (!visited.add(nodeId)) return
                val obj = objects[nodeId] ?: return
                if (Regex("""/Type\s*/Page\b""").containsMatchIn(obj.header) &&
                    !Regex("""/Type\s*/Pages\b""").containsMatchIn(obj.header)
                ) {
                    collected.add(nodeId)
                    return
                }
                val kidsSection = extractBracketValue(obj.header, "/Kids") ?: return
                for (m in REF_REGEX.findAll(kidsSection)) {
                    m.groupValues[1].toIntOrNull()?.let { walk(it) }
                }
            }
            walk(pagesRoot.id)
            if (collected.isNotEmpty()) return collected
        }

        // Fallback por ordem de objeto
        return objects.values
            .filter {
                Regex("""/Type\s*/Page\b""").containsMatchIn(it.header) &&
                    !Regex("""/Type\s*/Pages\b""").containsMatchIn(it.header)
            }
            .map { it.id }
    }

    private fun resolveContentStreamIds(pageHeader: String, objects: Map<Int, PdfObj>): List<Int> {
        val idx = pageHeader.indexOf("/Contents")
        if (idx < 0) return emptyList()
        val tail = pageHeader.substring(idx + "/Contents".length).trimStart()
        return if (tail.startsWith("[")) {
            val end = tail.indexOf(']')
            val arr = if (end > 0) tail.substring(1, end) else tail
            REF_REGEX.findAll(arr).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        } else {
            val refId = REF_REGEX.find(tail)?.groupValues?.get(1)?.toIntOrNull() ?: return emptyList()
            val target = objects[refId] ?: return listOf(refId)
            if (target.streamBytes != null) {
                listOf(refId)
            } else {
                REF_REGEX.findAll(target.header).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
            }
        }
    }

    private fun resolveResourcesHeader(dictHeader: String, objects: Map<Int, PdfObj>): String {
        val idx = dictHeader.indexOf("/Resources")
        if (idx < 0) return dictHeader
        val tail = dictHeader.substring(idx + "/Resources".length).trimStart()
        return if (tail.startsWith("<<")) {
            extractBalancedDict(tail) ?: tail
        } else {
            val refId = REF_REGEX.find(tail)?.groupValues?.get(1)?.toIntOrNull()
            refId?.let { objects[it]?.header } ?: dictHeader
        }
    }

    private fun resolveFontMapsForDict(
        dictHeader: String,
        objects: Map<Int, PdfObj>,
        cmapCache: MutableMap<Int, ToUnicodeMap>
    ): Map<String, ToUnicodeMap> {
        val resources = resolveResourcesHeader(dictHeader, objects)
        val fontIdx = resources.indexOf("/Font")
        if (fontIdx < 0) return emptyMap()
        val tail = resources.substring(fontIdx + "/Font".length).trimStart()
        val fontDict = if (tail.startsWith("<<")) {
            extractBalancedDict(tail).orEmpty()
        } else {
            val refId = REF_REGEX.find(tail)?.groupValues?.get(1)?.toIntOrNull()
            refId?.let { objects[it]?.header }.orEmpty()
        }
        if (fontDict.isBlank()) return emptyMap()

        val map = hashMapOf<String, ToUnicodeMap>()
        val entryRegex = Regex("""/([A-Za-z0-9_+.-]+)\s+(\d+)\s+\d+\s+R""")
        for (m in entryRegex.findAll(fontDict)) {
            val fontAlias = m.groupValues[1]
            val fontObjId = m.groupValues[2].toIntOrNull() ?: continue
            val fontObj = objects[fontObjId] ?: continue
            val toUnicodeRef = Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""")
                .find(fontObj.header)?.groupValues?.get(1)?.toIntOrNull()
            if (toUnicodeRef != null) {
                val cmap = cmapCache.getOrPut(toUnicodeRef) {
                    val cmapObj = objects[toUnicodeRef]
                    val bytes = cmapObj?.let { decodeObjectStream(it) }
                    if (bytes != null) parseToUnicodeCMap(String(bytes, Charsets.ISO_8859_1)) else ToUnicodeMap()
                }
                map[fontAlias] = cmap
            }
        }
        return map
    }

    private fun resolveXObjectsForDict(dictHeader: String, objects: Map<Int, PdfObj>): Map<String, Int> {
        val resources = resolveResourcesHeader(dictHeader, objects)
        val xIdx = resources.indexOf("/XObject")
        if (xIdx < 0) return emptyMap()
        val tail = resources.substring(xIdx + "/XObject".length).trimStart()
        val xDict = if (tail.startsWith("<<")) {
            extractBalancedDict(tail).orEmpty()
        } else {
            val refId = REF_REGEX.find(tail)?.groupValues?.get(1)?.toIntOrNull()
            refId?.let { objects[it]?.header }.orEmpty()
        }
        if (xDict.isBlank()) return emptyMap()
        val out = hashMapOf<String, Int>()
        val entryRegex = Regex("""/([A-Za-z0-9_+.-]+)\s+(\d+)\s+\d+\s+R""")
        for (m in entryRegex.findAll(xDict)) {
            val alias = m.groupValues[1]
            val id = m.groupValues[2].toIntOrNull() ?: continue
            out[alias] = id
        }
        return out
    }

    private fun decodeObjectStream(obj: PdfObj): ByteArray? {
        val raw = obj.streamBytes ?: return null
        val filters = extractFilters(obj.header)
        var current = raw
        for (filter in filters) {
            current = when (filter) {
                "FlateDecode", "Fl" -> inflateZlib(current) ?: return null
                "ASCII85Decode", "A85" -> decodeAscii85(current) ?: return null
                "ASCIIHexDecode", "AHx" -> decodeAsciiHex(current)
                else -> return null
            }
        }
        return current
    }

    private fun extractFilters(header: String): List<String> {
        val idx = header.indexOf("/Filter")
        if (idx < 0) return emptyList()
        val tail = header.substring(idx + "/Filter".length).trimStart()
        return if (tail.startsWith("[")) {
            val end = tail.indexOf(']')
            val inside = if (end > 0) tail.substring(1, end) else tail
            Regex("""/([A-Za-z0-9]+)""").findAll(inside).map { it.groupValues[1] }.toList()
        } else {
            Regex("""^/([A-Za-z0-9]+)""").find(tail)?.groupValues?.get(1)?.let { listOf(it) } ?: emptyList()
        }
    }

    private fun inflateZlib(input: ByteArray): ByteArray? {
        fun tryInflate(nowrap: Boolean): ByteArray? = runCatching {
            val inflater = Inflater(nowrap)
            try {
                inflater.setInput(input)
                val out = ByteArrayOutputStream(input.size * 2)
                val buf = ByteArray(8192)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count > 0) {
                        out.write(buf, 0, count)
                    } else if (inflater.needsInput() || inflater.needsDictionary()) {
                        break
                    }
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            } finally {
                inflater.end()
            }
        }.getOrNull()

        return tryInflate(false) ?: tryInflate(true)
    }

    private fun decodeAscii85(input: ByteArray): ByteArray? = runCatching {
        val out = ByteArrayOutputStream()
        val group = IntArray(5)
        var count = 0
        var i = 0
        while (i < input.size) {
            val ch = input[i].toInt() and 0xFF
            i++
            if (ch == '~'.code) break
            if (ch <= 32) continue
            if (ch == 'z'.code && count == 0) {
                out.write(0); out.write(0); out.write(0); out.write(0)
                continue
            }
            if (ch < 33 || ch > 117) continue
            group[count++] = ch - 33
            if (count == 5) {
                var value = 0L
                for (k in 0..4) value = value * 85L + group[k]
                out.write(((value shr 24) and 0xFF).toInt())
                out.write(((value shr 16) and 0xFF).toInt())
                out.write(((value shr 8) and 0xFF).toInt())
                out.write((value and 0xFF).toInt())
                count = 0
            }
        }
        if (count > 1) {
            for (k in count..4) group[k] = 84
            var value = 0L
            for (k in 0..4) value = value * 85L + group[k]
            for (k in 0 until (count - 1)) {
                out.write(((value shr (24 - k * 8)) and 0xFF).toInt())
            }
        }
        out.toByteArray()
    }.getOrNull()

    private fun decodeAsciiHex(input: ByteArray): ByteArray {
        val hex = StringBuilder()
        for (b in input) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c == '>') break
            if (c.isDigit() || c in 'a'..'f' || c in 'A'..'F') hex.append(c)
        }
        if (hex.length % 2 == 1) hex.append('0')
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun parseToUnicodeCMap(cmapText: String): ToUnicodeMap {
        val single = hashMapOf<Int, String>()
        val dbl = hashMapOf<Int, String>()
        var sawTwoByte = false

        val csMatch = Regex("""begincodespacerange(.*?)endcodespacerange""", RegexOption.DOT_MATCHES_ALL)
            .find(cmapText)
        if (csMatch != null) {
            val firstHex = Regex("""<([0-9A-Fa-f]+)>""").find(csMatch.groupValues[1])?.groupValues?.get(1)
            if (firstHex != null && firstHex.length >= 4) sawTwoByte = true
        }

        // beginbfchar ... endbfchar
        val bfCharBlocks = Regex("""beginbfchar(.*?)endbfchar""", RegexOption.DOT_MATCHES_ALL).findAll(cmapText)
        val bfCharPair = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
        for (block in bfCharBlocks) {
            for (m in bfCharPair.findAll(block.groupValues[1])) {
                val srcHex = m.groupValues[1]
                val dstHex = m.groupValues[2]
                val srcCode = srcHex.toIntOrNull(16) ?: continue
                val decoded = decodeUtf16BeHex(dstHex)
                if (srcHex.length >= 4) {
                    sawTwoByte = true
                    dbl[srcCode] = decoded
                } else {
                    single[srcCode] = decoded
                }
            }
        }

        // beginbfrange ... endbfrange
        val bfRangeBlocks = Regex("""beginbfrange(.*?)endbfrange""", RegexOption.DOT_MATCHES_ALL).findAll(cmapText)
        val bfRangeLine = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*(<([0-9A-Fa-f]+)>|\[([^\]]+)\])""")
        for (block in bfRangeBlocks) {
            for (m in bfRangeLine.findAll(block.groupValues[1])) {
                val startHex = m.groupValues[1]
                val endHex = m.groupValues[2]
                val startCode = startHex.toIntOrNull(16) ?: continue
                val endCode = endHex.toIntOrNull(16) ?: continue
                if (endCode < startCode || endCode - startCode > 4096) continue
                val twoByte = startHex.length >= 4
                if (twoByte) sawTwoByte = true
                val targetMap = if (twoByte) dbl else single

                val scalarDestHex = m.groupValues[4]
                val arrayDestBody = m.groupValues[5]
                if (scalarDestHex.isNotEmpty()) {
                    val baseDest = scalarDestHex.toIntOrNull(16) ?: continue
                    for (code in startCode..endCode) {
                        val offset = code - startCode
                        val targetCp = baseDest + offset
                        targetMap[code] = String(Character.toChars(targetCp))
                    }
                } else if (arrayDestBody.isNotEmpty()) {
                    val hexItems = Regex("""<([0-9A-Fa-f]+)>""").findAll(arrayDestBody)
                        .map { decodeUtf16BeHex(it.groupValues[1]) }
                        .toList()
                    for ((offset, decoded) in hexItems.withIndex()) {
                        val code = startCode + offset
                        if (code > endCode) break
                        targetMap[code] = decoded
                    }
                }
            }
        }

        return ToUnicodeMap(
            singleByte = single,
            doubleByte = dbl,
            isTwoBytePreferred = sawTwoByte && dbl.isNotEmpty()
        )
    }

    private fun decodeUtf16BeHex(hex: String): String {
        val clean = if (hex.length % 2 == 1) "0$hex" else hex
        if (clean.length <= 4) {
            val cp = clean.toIntOrNull(16) ?: return ""
            return if (cp == 0) "" else cp.toChar().toString()
        }
        val bytes = ByteArray(clean.length / 2)
        for (i in bytes.indices) {
            bytes[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return String(bytes, Charsets.UTF_16BE).replace("\u0000", "")
    }

    private fun parseContentStream(
        streamBytes: ByteArray,
        fontMaps: Map<String, ToUnicodeMap>,
        xObjectIds: Map<String, Int>,
        objects: Map<Int, PdfObj>,
        cmapCache: MutableMap<Int, ToUnicodeMap>,
        initialCtm: Matrix,
        fragments: MutableList<TextFragment>,
        depth: Int
    ) {
        if (depth > 4) return
        val tokens = tokenizeContentStream(streamBytes)
        val ctmStack = ArrayDeque<Matrix>()
        var ctm = initialCtm
        var textMatrix = Matrix()
        var textLineMatrix = Matrix()
        var leading = 0.0
        var activeFont: ToUnicodeMap? = null
        val operands = mutableListOf<Token>()

        fun emitBytes(raw: ByteArray, isHex: Boolean) {
            val decoded = when {
                activeFont != null -> activeFont!!.decode(raw)
                !isHex -> decodeWinAnsi(raw)
                else -> decodeWinAnsi(raw)
            }
            if (decoded.isEmpty()) return
            val combined = textMatrix.multiply(ctm)
            fragments.add(TextFragment(x = combined.e, y = combined.f, text = decoded))
        }

        for (tok in tokens) {
            if (tok !is Token.Op) {
                operands.add(tok)
                continue
            }
            when (tok.name) {
                "q" -> ctmStack.addLast(ctm)
                "Q" -> if (ctmStack.isNotEmpty()) ctm = ctmStack.removeLast()
                "cm" -> if (operands.size >= 6) {
                    val m = Matrix(
                        numAt(operands, operands.size - 6),
                        numAt(operands, operands.size - 5),
                        numAt(operands, operands.size - 4),
                        numAt(operands, operands.size - 3),
                        numAt(operands, operands.size - 2),
                        numAt(operands, operands.size - 1)
                    )
                    ctm = m.multiply(ctm)
                }
                "BT" -> {
                    textMatrix = Matrix()
                    textLineMatrix = Matrix()
                }
                "ET" -> Unit
                "Tf" -> if (operands.size >= 2) {
                    val fontName = (operands[operands.size - 2] as? Token.Name)?.name
                    activeFont = fontName?.let { fontMaps[it] }
                }
                "TL" -> if (operands.isNotEmpty()) {
                    leading = numAt(operands, operands.lastIndex)
                }
                "Tm" -> if (operands.size >= 6) {
                    val m = Matrix(
                        numAt(operands, operands.size - 6),
                        numAt(operands, operands.size - 5),
                        numAt(operands, operands.size - 4),
                        numAt(operands, operands.size - 3),
                        numAt(operands, operands.size - 2),
                        numAt(operands, operands.size - 1)
                    )
                    textMatrix = m
                    textLineMatrix = m
                }
                "Td" -> if (operands.size >= 2) {
                    val tx = numAt(operands, operands.size - 2)
                    val ty = numAt(operands, operands.size - 1)
                    textLineMatrix = Matrix(e = tx, f = ty).multiply(textLineMatrix)
                    textMatrix = textLineMatrix
                }
                "TD" -> if (operands.size >= 2) {
                    val tx = numAt(operands, operands.size - 2)
                    val ty = numAt(operands, operands.size - 1)
                    leading = -ty
                    textLineMatrix = Matrix(e = tx, f = ty).multiply(textLineMatrix)
                    textMatrix = textLineMatrix
                }
                "T*" -> {
                    textLineMatrix = Matrix(e = 0.0, f = -leading).multiply(textLineMatrix)
                    textMatrix = textLineMatrix
                }
                "Tj" -> {
                    val s = operands.lastOrNull() as? Token.Str
                    if (s != null) emitBytes(s.bytes, s.isHex)
                }
                "'" -> {
                    textLineMatrix = Matrix(e = 0.0, f = -leading).multiply(textLineMatrix)
                    textMatrix = textLineMatrix
                    val s = operands.lastOrNull() as? Token.Str
                    if (s != null) emitBytes(s.bytes, s.isHex)
                }
                "\"" -> {
                    textLineMatrix = Matrix(e = 0.0, f = -leading).multiply(textLineMatrix)
                    textMatrix = textLineMatrix
                    val s = operands.lastOrNull() as? Token.Str
                    if (s != null) emitBytes(s.bytes, s.isHex)
                }
                "TJ" -> {
                    val arr = operands.lastOrNull() as? Token.Array
                    if (arr != null) {
                        val combinedSb = StringBuilder()
                        for (item in arr.items) {
                            when (item) {
                                is Token.Str -> {
                                    val piece = activeFont?.decode(item.bytes) ?: decodeWinAnsi(item.bytes)
                                    combinedSb.append(piece)
                                }
                                is Token.Number -> {
                                    if (item.value <= -180.0 && combinedSb.isNotEmpty() && !combinedSb.endsWith(" ")) {
                                        combinedSb.append(' ')
                                    }
                                }
                                else -> Unit
                            }
                        }
                        if (combinedSb.isNotEmpty()) {
                            val combined = textMatrix.multiply(ctm)
                            fragments.add(TextFragment(x = combined.e, y = combined.f, text = combinedSb.toString()))
                        }
                    }
                }
                "Do" -> {
                    val xName = (operands.lastOrNull() as? Token.Name)?.name
                    val xId = xName?.let { xObjectIds[it] }
                    val xObj = xId?.let { objects[it] }
                    if (xObj != null && xObj.header.contains("/Form")) {
                        val decodedForm = decodeObjectStream(xObj)
                        if (decodedForm != null) {
                            val formFonts = fontMaps + resolveFontMapsForDict(xObj.header, objects, cmapCache)
                            val formXObjs = xObjectIds + resolveXObjectsForDict(xObj.header, objects)
                            parseContentStream(
                                streamBytes = decodedForm,
                                fontMaps = formFonts,
                                xObjectIds = formXObjs,
                                objects = objects,
                                cmapCache = cmapCache,
                                initialCtm = ctm,
                                fragments = fragments,
                                depth = depth + 1
                            )
                        }
                    }
                }
            }
            operands.clear()
        }
    }

    private fun numAt(list: List<Token>, index: Int): Double =
        (list.getOrNull(index) as? Token.Number)?.value ?: 0.0

    private fun tokenizeContentStream(bytes: ByteArray): List<Token> {
        val out = mutableListOf<Token>()
        val n = bytes.size
        var i = 0

        fun skipWsAndComments() {
            while (i < n) {
                val b = bytes[i].toInt() and 0xFF
                if (b <= 32) {
                    i++
                } else if (b == '%'.code) {
                    while (i < n && bytes[i] != '\n'.code.toByte() && bytes[i] != '\r'.code.toByte()) i++
                } else {
                    break
                }
            }
        }

        fun readLiteralString(): Token.Str {
            i++ // skip '('
            val buf = ByteArrayOutputStream()
            var depth = 1
            while (i < n && depth > 0) {
                val b = bytes[i].toInt() and 0xFF
                i++
                when (b) {
                    '\\'.code -> {
                        if (i >= n) break
                        val esc = bytes[i].toInt() and 0xFF
                        i++
                        when (esc) {
                            'n'.code -> buf.write('\n'.code)
                            'r'.code -> buf.write('\r'.code)
                            't'.code -> buf.write('\t'.code)
                            'b'.code -> buf.write('\b'.code)
                            'f'.code -> buf.write(12)
                            '('.code, ')'.code, '\\'.code -> buf.write(esc)
                            '\r'.code -> if (i < n && bytes[i] == '\n'.code.toByte()) i++
                            '\n'.code -> Unit
                            in '0'.code..'7'.code -> {
                                var oct = esc - '0'.code
                                var digits = 1
                                while (digits < 3 && i < n) {
                                    val next = bytes[i].toInt() and 0xFF
                                    if (next in '0'.code..'7'.code) {
                                        oct = (oct shl 3) + (next - '0'.code)
                                        i++
                                        digits++
                                    } else {
                                        break
                                    }
                                }
                                buf.write(oct and 0xFF)
                            }
                            else -> buf.write(esc)
                        }
                    }
                    '('.code -> {
                        depth++
                        buf.write(b)
                    }
                    ')'.code -> {
                        depth--
                        if (depth > 0) buf.write(b)
                    }
                    else -> buf.write(b)
                }
            }
            return Token.Str(buf.toByteArray(), isHex = false)
        }

        fun readHexString(): Token.Str {
            i++ // skip '<'
            val hex = StringBuilder()
            while (i < n) {
                val c = (bytes[i].toInt() and 0xFF).toChar()
                i++
                if (c == '>') break
                if (c.isDigit() || c in 'a'..'f' || c in 'A'..'F') hex.append(c)
            }
            if (hex.length % 2 == 1) hex.append('0')
            val arr = ByteArray(hex.length / 2)
            for (k in arr.indices) {
                arr[k] = hex.substring(k * 2, k * 2 + 2).toInt(16).toByte()
            }
            return Token.Str(arr, isHex = true)
        }

        fun readToken(): Token? {
            skipWsAndComments()
            if (i >= n) return null
            val b = bytes[i].toInt() and 0xFF
            return when (b) {
                '('.code -> readLiteralString()
                '<'.code -> {
                    if (i + 1 < n && bytes[i + 1] == '<'.code.toByte()) {
                        // inline dict << ... >> - skip balanced
                        i += 2
                        var d = 1
                        while (i < n && d > 0) {
                            if (i + 1 < n && bytes[i] == '<'.code.toByte() && bytes[i + 1] == '<'.code.toByte()) {
                                d++; i += 2
                            } else if (i + 1 < n && bytes[i] == '>'.code.toByte() && bytes[i + 1] == '>'.code.toByte()) {
                                d--; i += 2
                            } else {
                                i++
                            }
                        }
                        Token.Name("DICT")
                    } else {
                        readHexString()
                    }
                }
                '['.code -> {
                    i++
                    val items = mutableListOf<Token>()
                    while (i < n) {
                        skipWsAndComments()
                        if (i >= n) break
                        if (bytes[i] == ']'.code.toByte()) {
                            i++
                            break
                        }
                        readToken()?.let { items.add(it) }
                    }
                    Token.Array(items)
                }
                '/'.code -> {
                    i++
                    val sb = StringBuilder()
                    while (i < n) {
                        val c = bytes[i].toInt() and 0xFF
                        if (c <= 32 || c in intArrayOf('('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '/'.code, '%'.code)) break
                        sb.append(c.toChar())
                        i++
                    }
                    Token.Name(sb.toString())
                }
                else -> {
                    val sb = StringBuilder()
                    while (i < n) {
                        val c = bytes[i].toInt() and 0xFF
                        if (c <= 32 || c in intArrayOf('('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '/'.code, '%'.code)) break
                        sb.append(c.toChar())
                        i++
                    }
                    val word = sb.toString()
                    if (word.isEmpty()) {
                        i++
                        null
                    } else {
                        val num = word.toDoubleOrNull()
                        if (num != null && num.isFinite()) Token.Number(num) else Token.Op(word)
                    }
                }
            }
        }

        while (i < n) {
            val tok = readToken() ?: break
            out.add(tok)
        }
        return out
    }

    /**
     * Reagrupa fragmentos de texto por linha visual (Y decrescente = topo para base,
     * X crescente = esquerda para direita) inserindo espaços quando há salto horizontal entre colunas.
     */
    private fun reconstructLines(fragments: List<TextFragment>): String {
        if (fragments.isEmpty()) return ""
        val sortedByY = fragments.sortedByDescending { it.y }
        val lines = mutableListOf<MutableList<TextFragment>>()
        val yTolerance = 3.2

        for (frag in sortedByY) {
            val targetLine = lines.firstOrNull { line ->
                abs(line.first().y - frag.y) <= yTolerance
            }
            if (targetLine != null) {
                targetLine.add(frag)
            } else {
                lines.add(mutableListOf(frag))
            }
        }

        val sb = StringBuilder()
        for (line in lines) {
            line.sortBy { it.x }
            val lineSb = StringBuilder()
            var prevEndX = Double.NaN
            for (frag in line) {
                val txt = frag.text
                if (txt.isEmpty()) continue
                if (!prevEndX.isNaN()) {
                    val gap = frag.x - prevEndX
                    if (gap > 8.0 && lineSb.isNotEmpty() && !lineSb.endsWith(" ") && !txt.startsWith(" ")) {
                        lineSb.append(' ')
                    }
                }
                lineSb.append(txt)
                // Estimativa leve da largura do fragmento para detectar mudança de coluna
                prevEndX = frag.x + (txt.length * 3.8)
            }
            val cleaned = lineSb.toString().replace(Regex("\\s+"), " ").trim()
            if (cleaned.isNotEmpty()) {
                sb.appendLine(cleaned)
            }
        }
        return sb.toString().trim()
    }

    private fun extractBracketValue(header: String, key: String): String? {
        val idx = header.indexOf(key)
        if (idx < 0) return null
        val start = header.indexOf('[', idx)
        val end = if (start >= 0) header.indexOf(']', start) else -1
        return if (start >= 0 && end > start) header.substring(start + 1, end) else null
    }

    private fun extractBalancedDict(text: String): String? {
        if (!text.startsWith("<<")) return null
        var depth = 0
        var i = 0
        while (i + 1 < text.length) {
            if (text[i] == '<' && text[i + 1] == '<') {
                depth++
                i += 2
            } else if (text[i] == '>' && text[i + 1] == '>') {
                depth--
                i += 2
                if (depth == 0) return text.substring(0, i)
            } else {
                i++
            }
        }
        return text
    }

    private fun decodeWinAnsi(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            sb.append(winAnsiChar(b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun winAnsiChar(code: Int): Char = when (code) {
        0x80 -> '€'
        0x92 -> '\''
        0x93, 0x94 -> '"'
        0x96, 0x97 -> '-'
        else -> code.toChar()
    }
}
