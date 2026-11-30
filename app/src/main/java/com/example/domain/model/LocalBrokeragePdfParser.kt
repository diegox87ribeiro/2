package com.example.domain.model

import java.text.Normalizer
import java.util.Locale

/**
 * Parser determinístico local (offline, sem consumo de cota Gemini) para documentos
 * financeiros brasileiros em PDF com camada de texto selecionável:
 * 1. Notas de Corretagem padrão SINACOR — B3 RV Listado (`NOTA_B3`).
 * 2. Notas de Corretagem padrão SINACOR — BM&F Derivativos Futuros (`NOTA_BMF`).
 * 3. Extratos de Conta Corrente de Corretora (ex.: Genial Investimentos) com
 *    proventos pagos por código ISIN B3 e saldo final em caixa (`EXTRATO_PROVENTOS`).
 */
object LocalBrokeragePdfParser {

    private val PT_MONTHS = mapOf(
        "jan" to "01",
        "fev" to "02",
        "mar" to "03",
        "abr" to "04",
        "mai" to "05",
        "jun" to "06",
        "jul" to "07",
        "ago" to "08",
        "set" to "09",
        "out" to "10",
        "nov" to "11",
        "dez" to "12"
    )

    private val B3_TRADE_LINE_REGEX = Regex(
        """(?:B3\s+RV\s+LISTADO|1-BOVESPA|BOVESPA|B3)\s*([CV])\s+(VISTA|FRACIONARIO|OPCOES|TERMO)\s+(.+?)\s+(\d+(?:\.\d{3})*(?:,\d+)?)\s+(\d+(?:\.\d{3})*,\d{2,4})\s+(\d+(?:\.\d{3})*,\d{2})\s+([DC])\b""",
        RegexOption.IGNORE_CASE
    )

    private val BMF_TRADE_LINE_REGEX = Regex(
        """^\s*([CV])\s+([A-Z]{3}\s*[FGHJKMNQUVXZ]\d{2})\s+(\d{2}/\d{2}/\d{4})\s+(\d+(?:\.\d{3})*)\s+(\d+(?:\.\d{3})*,\d{2,4})\s+(DAY\s*TRADE|NORMAL|SWING\s*TRADE|POSICAO)\s+(\d+(?:\.\d{3})*,\d{2})\s+([DC])""",
        RegexOption.IGNORE_CASE
    )

    private val OBS_FLAG_REGEX = Regex("""^(?:[@#]+|D[@#]*|[@#]*D|H|2|8)$""")

    private val STATEMENT_AMOUNT_REGEX = Regex("""([+-])\s*R\$\s*(\d+(?:\.\d{3})*,\d{2})""")

    private val STATEMENT_DATE_REGEX = Regex(
        """\b(?:(?:seg|ter|qua|qui|sex|sab|s[aá]b|dom)\s+)?(\d{1,2})\s+(jan|fev|mar|abr|mai|jun|jul|ago|set|out|nov|dez)\s+(\d{4})\b""",
        RegexOption.IGNORE_CASE
    )

    private val NUMERIC_DATE_REGEX = Regex("""\b(\d{2}/\d{2}/\d{4})\b""")

    private val ISIN_TAIL_QTY_REGEX = Regex(
        """\bBR[A-Z0-9]{4}(?:ACN|CTF|CDA|UNT|CDI|REC|BDR)[A-Z0-9]{2}\d\b(?:\s+(\d+(?:\.\d{3})*)(?:\s+(\d+(?:\.\d{3})*,\d{2}))?)?""",
        RegexOption.IGNORE_CASE
    )

    fun parsePages(pages: List<String>, fileName: String = ""): OrderScreenshotRecognitionResult? {
        val nonEmptyPages = pages.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonEmptyPages.isEmpty()) return null

        val joinedSample = nonEmptyPages.take(3).joinToString("\n")
        val normalizedSample = stripAccents(joinedSample).uppercase()

        return when {
            isBrokerageNoteDocument(normalizedSample) -> parseSinacorBrokerageNote(nonEmptyPages)
            isAccountStatementDocument(normalizedSample) -> parseAccountStatement(nonEmptyPages)
            else -> null
        }
    }

    private fun isBrokerageNoteDocument(upperNoAccents: String): Boolean {
        return upperNoAccents.contains("NOTA DE CORRETAGEM") ||
            upperNoAccents.contains("NEGOCIOS REALIZADOS") ||
            upperNoAccents.contains("B3 RV LISTADO") ||
            upperNoAccents.contains("1-BOVESPA")
    }

    private fun isAccountStatementDocument(upperNoAccents: String): Boolean {
        val hasHeader = upperNoAccents.contains("EXTRATO DE CONTA CORRENTE") ||
            upperNoAccents.contains("SALDO FINAL DO PERIODO") ||
            upperNoAccents.contains("BALANCO DO PERIODO")
        val hasDividendMarker = upperNoAccents.contains("RENDIMENTOS") ||
            upperNoAccents.contains("DIVIDENDOS") ||
            upperNoAccents.contains("JUROS S/ CAPITAL")
        return hasHeader && (hasDividendMarker || upperNoAccents.contains("OPERACOES EM BOLSA"))
    }

    private fun parseSinacorBrokerageNote(pages: List<String>): OrderScreenshotRecognitionResult? {
        val brokerHeader = detectBrokerHeader(pages.first())
        val rawOrders = mutableListOf<RecognizedOrderDraft>()
        val distinctNotes = linkedSetOf<String>()
        var totalFeesBrl = 0.0
        var totalNetSettlement = 0.0
        var hasNetSettlement = false
        var detectedBmf = false

        for (page in pages) {
            val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val (noteNumber, tradeDate) = extractSinacorNoteHeader(lines)
            if (noteNumber.isNotBlank()) {
                distinctNotes.add("$noteNumber|$tradeDate")
            } else if (tradeDate.isNotBlank()) {
                distinctNotes.add(tradeDate)
            }

            // 1. Linhas de negócios B3 RV Listado
            for (line in lines) {
                val b3Match = B3_TRADE_LINE_REGEX.find(line)
                if (b3Match != null) {
                    val sideChar = b3Match.groupValues[1].uppercase()
                    val marketRaw = b3Match.groupValues[2].uppercase()
                    val specAndObs = b3Match.groupValues[3].trim()
                    val qty = parsePtBrNumber(b3Match.groupValues[4])
                    val unitPrice = parsePtBrNumber(b3Match.groupValues[5])
                    val totalVal = parsePtBrNumber(b3Match.groupValues[6])

                    val (cleanSpec, isDayTrade) = splitSpecAndObs(specAndObs)
                    val ticker = B3BrokerageSpecMapper.resolveTicker("", cleanSpec)
                    if (ticker.isBlank() || qty <= 0.0) continue

                    val opType = if (sideChar == "V") OperationType.VENDA else OperationType.COMPRA
                    val marketSegment = when {
                        marketRaw.contains("FRAC") -> "FRACIONARIO"
                        marketRaw.contains("OPC") -> "OPCOES"
                        else -> "VISTA"
                    }

                    rawOrders.add(
                        RecognizedOrderDraft(
                            ticker = ticker,
                            operationType = opType,
                            quantity = qty,
                            unitPrice = unitPrice,
                            totalValue = totalVal,
                            dateIso = tradeDate,
                            statusLabel = "Executada",
                            orderTypeLabel = if (isDayTrade) "Day Trade" else "Normal",
                            brokerLabel = brokerHeader,
                            isExecuted = true,
                            isIncomplete = ticker.length < 4 || unitPrice <= 0.0,
                            selected = ticker.length >= 4 && unitPrice > 0.0,
                            specificationTitle = cleanSpec,
                            noteNumber = noteNumber,
                            marketSegment = marketSegment,
                            isDayTrade = isDayTrade
                        )
                    )
                    continue
                }

                // 2. Linhas de negócios BM&F Futuros
                val bmfMatch = BMF_TRADE_LINE_REGEX.find(line)
                if (bmfMatch != null) {
                    detectedBmf = true
                    val sideChar = bmfMatch.groupValues[1].uppercase()
                    val rawCommodity = bmfMatch.groupValues[2].uppercase()
                    val expiry = bmfMatch.groupValues[3]
                    val qty = parsePtBrNumber(bmfMatch.groupValues[4])
                    val unitPrice = parsePtBrNumber(bmfMatch.groupValues[5])
                    val bizType = bmfMatch.groupValues[6].uppercase()
                    val totalVal = parsePtBrNumber(bmfMatch.groupValues[7])
                    val ticker = B3BrokerageSpecMapper.resolveTicker(rawCommodity, rawCommodity)
                    if (ticker.isBlank() || qty <= 0.0) continue

                    val isDayTrade = bizType.contains("DAY")
                    rawOrders.add(
                        RecognizedOrderDraft(
                            ticker = ticker,
                            operationType = if (sideChar == "V") OperationType.VENDA else OperationType.COMPRA,
                            quantity = qty,
                            unitPrice = unitPrice,
                            totalValue = totalVal,
                            dateIso = tradeDate,
                            statusLabel = "Executada",
                            orderTypeLabel = if (isDayTrade) "Day Trade" else "Normal",
                            brokerLabel = brokerHeader,
                            isExecuted = true,
                            isIncomplete = false,
                            selected = true,
                            specificationTitle = "$rawCommodity $expiry".trim(),
                            noteNumber = noteNumber,
                            marketSegment = "BMF_FUTUROS",
                            isDayTrade = isDayTrade
                        )
                    )
                }
            }

            // 3. Resumo Financeiro da folha (taxas e líquido)
            val pageFees = extractPageSinacorFees(lines)
            totalFeesBrl += pageFees
            extractPageSinacorNetSettlement(lines)?.let { net ->
                totalNetSettlement += net
                hasNetSettlement = true
            }
        }

        if (rawOrders.isEmpty()) return null

        val consolidated = OrderScreenshotJsonParser.consolidatePartialFills(rawOrders)
        val docKind = if (detectedBmf && consolidated.all { it.isFuturesContract }) "NOTA_BMF" else "NOTA_B3"

        return OrderScreenshotRecognitionResult(
            brokerHeader = brokerHeader,
            orders = consolidated,
            warnings = emptyList(),
            documentKind = docKind,
            totalFeesBrl = totalFeesBrl,
            totalNetSettlementBrl = if (hasNetSettlement) totalNetSettlement else null,
            notesCount = distinctNotes.size.coerceAtLeast(1),
            parsedLocally = true
        )
    }

    private fun parseAccountStatement(pages: List<String>): OrderScreenshotRecognitionResult? {
        val allText = pages.joinToString("\n")
        val brokerHeader = detectBrokerHeader(allText)
        val endingCash = extractStatementEndingBalance(pages.firstOrNull().orEmpty())

        val proventos = mutableListOf<RecognizedOrderDraft>()
        var currentDateBr = ""

        data class RawStatementEntry(
            val dateBr: String,
            val headerLine: String,
            val signedAmount: Double,
            val detailLines: MutableList<String> = mutableListOf()
        )

        val entries = mutableListOf<RawStatementEntry>()
        var activeEntry: RawStatementEntry? = null

        for (page in pages) {
            val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() }
            for (line in lines) {
                val noAccentsUpper = stripAccents(line).uppercase()
                if (noAccentsUpper.startsWith("EXTRATO DE CONTA") ||
                    noAccentsUpper.startsWith("DE 0") ||
                    noAccentsUpper.startsWith("DE 1") ||
                    noAccentsUpper.startsWith("DE 2") ||
                    noAccentsUpper.startsWith("DE 3") ||
                    noAccentsUpper.startsWith("SALDO FINAL") ||
                    noAccentsUpper.startsWith("BALANCO DO PERIODO") ||
                    noAccentsUpper.startsWith("TOTAL DE ENTRADAS") ||
                    noAccentsUpper.startsWith("TOTAL DE SAIDAS") ||
                    noAccentsUpper.startsWith("NOME:") ||
                    noAccentsUpper.startsWith("CONTA:") ||
                    noAccentsUpper.startsWith("EXTRATO GERADO") ||
                    noAccentsUpper.startsWith("CENTRAL DE ATENDIMENTO") ||
                    noAccentsUpper.startsWith("OUVIDORIA") ||
                    noAccentsUpper.startsWith("O EXTRATO DE CONTA") ||
                    noAccentsUpper.startsWith("A INFORMACAO APRESENTADA") ||
                    noAccentsUpper.contains("CORRETORA DE VALORES MOBILIARIOS")
                ) {
                    activeEntry = null
                    continue
                }

                // Atualiza data corrente se houver cabeçalho de data na linha (ex.: "Seg 30 nov 2026")
                parseStatementDate(line)?.let { currentDateBr = it }

                val amountMatch = STATEMENT_AMOUNT_REGEX.find(line)
                if (amountMatch != null) {
                    val sign = if (amountMatch.groupValues[1] == "-") -1.0 else 1.0
                    val value = parsePtBrNumber(amountMatch.groupValues[2]) * sign
                    val entry = RawStatementEntry(
                        dateBr = currentDateBr,
                        headerLine = line,
                        signedAmount = value
                    )
                    entries.add(entry)
                    activeEntry = entry
                } else {
                    activeEntry?.detailLines?.add(line)
                }
            }
            activeEntry = null
        }

        for (entry in entries) {
            if (entry.signedAmount <= 0.0) continue
            val fullText = (listOf(entry.headerLine) + entry.detailLines).joinToString(" ")
            val upperNoAccent = stripAccents(fullText).uppercase()

            // Ignora estornos, ajustes de BM&F, transferências, liquidações D+2 e remuneração de conta
            if (upperNoAccent.contains("ESTORNO") ||
                upperNoAccent.contains("OPERACOES EM BOLSA") ||
                upperNoAccent.contains("OPERACOES BOLSA") ||
                upperNoAccent.contains("AJUSTE DAY TRADE") ||
                upperNoAccent.contains("TRANSFERENCIA") ||
                upperNoAccent.contains("SALDO EM CONTA REMUNERADO")
            ) {
                continue
            }

            val isDividendCategory = upperNoAccent.contains("RENDIMENTO") ||
                upperNoAccent.contains("DIVIDENDO") ||
                upperNoAccent.contains("JUROS S/ CAPITAL") ||
                upperNoAccent.contains("JCP") ||
                upperNoAccent.contains("REMUNERACAO EMPRESTIMO")

            if (!isDividendCategory) continue

            val isinMatch = ISIN_TAIL_QTY_REGEX.find(fullText) ?: continue
            val isinRaw = isinMatch.value.substringBefore(" ").trim()
            val ticker = B3BrokerageSpecMapper.resolveIsin(isinRaw) ?: continue
            val qty = isinMatch.groupValues[1].takeIf { it.isNotBlank() }?.let { parsePtBrNumber(it) } ?: 0.0
            val irrf = isinMatch.groupValues[2].takeIf { it.isNotBlank() }?.let { parsePtBrNumber(it) } ?: 0.0
            val unitVal = if (qty > 0.0) entry.signedAmount / qty else entry.signedAmount

            val proventoKind = when {
                upperNoAccent.contains("REEMBOLSO") && upperNoAccent.contains("JCP") -> "Reembolso JCP-BTC"
                upperNoAccent.contains("JUROS S/ CAPITAL") || upperNoAccent.contains("JCP") -> "JCP"
                upperNoAccent.contains("EMPRESTIMO") || upperNoAccent.contains("BTC") -> "Aluguel BTC"
                upperNoAccent.contains("DIVIDENDO") -> "Dividendo"
                else -> "Rendimento"
            }

            val noteDetail = buildString {
                append(proventoKind)
                if (qty > 0.0) append(" • ${qty.toLong()} cota(s)/ação(ões)")
                if (irrf > 0.0) append(" • IRRF R$ ${String.format(Locale("pt", "BR"), "%.2f", irrf)}")
                append(" • ISIN ${isinRaw.uppercase()}")
            }

            proventos.add(
                RecognizedOrderDraft(
                    ticker = ticker,
                    operationType = OperationType.PROVENTO,
                    quantity = qty,
                    unitPrice = unitVal,
                    totalValue = entry.signedAmount,
                    dateIso = entry.dateBr,
                    statusLabel = "Recebido",
                    orderTypeLabel = proventoKind,
                    brokerLabel = brokerHeader,
                    isExecuted = true,
                    isIncomplete = false,
                    selected = true,
                    notes = noteDetail,
                    specificationTitle = isinRaw.uppercase(),
                    marketSegment = "PROVENTOS",
                    feesBrl = irrf
                )
            )
        }

        if (proventos.isEmpty() && endingCash == null) return null

        val warnings = mutableListOf<String>()
        if (proventos.isEmpty() && endingCash != null) {
            warnings.add("Nenhum provento (dividendo/rendimento/JCP) encontrado neste extrato; saldo final em caixa detectado.")
        }

        return OrderScreenshotRecognitionResult(
            brokerHeader = brokerHeader,
            orders = proventos,
            warnings = warnings,
            documentKind = "EXTRATO_PROVENTOS",
            totalFeesBrl = proventos.sumOf { it.feesBrl },
            totalNetSettlementBrl = proventos.sumOf { it.totalValue },
            notesCount = pages.size,
            endingCashBalanceBrl = endingCash,
            parsedLocally = true
        )
    }

    private fun extractSinacorNoteHeader(lines: List<String>): Pair<String, String> {
        var noteNumber = ""
        var tradeDate = ""
        val headerLimit = minOf(lines.size, 15)
        for (i in 0 until headerLimit) {
            val line = lines[i]
            val noAccents = stripAccents(line).uppercase()
            if (noAccents.contains("NR.NOTA") || noAccents.contains("DATA PREGAO")) {
                // Caso valores estejam na mesma linha ou na linha seguinte
                val combined = if (i + 1 < headerLimit) "$line ${lines[i + 1]}" else line
                val match = Regex("""(\d{3,10})\s+\d{1,3}\s+(\d{2}/\d{2}/\d{4})""").find(combined)
                if (match != null) {
                    noteNumber = match.groupValues[1]
                    tradeDate = match.groupValues[2]
                    break
                }
            }
        }
        if (tradeDate.isBlank()) {
            for (i in 0 until headerLimit) {
                val m = NUMERIC_DATE_REGEX.find(lines[i])
                if (m != null) {
                    tradeDate = m.groupValues[1]
                    val before = lines[i].substring(0, m.range.first)
                    if (noteNumber.isBlank()) {
                        noteNumber = Regex("""\b(\d{3,10})\b""").find(before)?.groupValues?.get(1).orEmpty()
                    }
                    break
                }
            }
        }
        return noteNumber to tradeDate
    }

    private fun splitSpecAndObs(raw: String): Pair<String, Boolean> {
        val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return "" to false
        val last = tokens.last().uppercase()
        return if (OBS_FLAG_REGEX.matches(last)) {
            val spec = tokens.dropLast(1).joinToString(" ").trim()
            spec to last.contains("D")
        } else {
            raw.trim() to false
        }
    }

    private fun extractPageSinacorFees(lines: List<String>): Double {
        var fees = 0.0
        for (line in lines) {
            val upper = stripAccents(line).uppercase()
            val isFeeLine = upper.contains("TAXA DE LIQUIDACAO") ||
                upper.contains("TAXA DE REGISTRO") ||
                upper.contains("EMOLUMENTOS") ||
                upper.contains("TAXA DE TRANSFERENCIA DE ATIVOS") ||
                upper.contains("TOTAL CORRETAGEM / DESPESAS") ||
                upper.contains("TOTAL DAS DESPESAS") ||
                (upper.contains("I.R.R.F") && upper.contains("OPERACOES"))
            if (!isFeeLine) continue
            val numbers = Regex("""(\d+(?:\.\d{3})*,\d{2})""").findAll(line).map { it.groupValues[1] }.toList()
            val feeVal = numbers.lastOrNull()?.let { parsePtBrNumber(it) } ?: 0.0
            fees += feeVal
        }
        return fees
    }

    private fun extractPageSinacorNetSettlement(lines: List<String>): Double? {
        for (line in lines) {
            val upper = stripAccents(line).uppercase()
            if (upper.contains("LIQUIDO PARA") || upper.contains("TOTAL LIQUIDO DA NOTA")) {
                val m = Regex("""(\d+(?:\.\d{3})*,\d{2})\s*([DC])\b""").find(upper)
                if (m != null) {
                    val value = parsePtBrNumber(m.groupValues[1])
                    return if (m.groupValues[2] == "D") -value else value
                }
            }
        }
        return null
    }

    private fun extractStatementEndingBalance(firstPage: String): Double? {
        val lines = firstPage.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val currencyRegex = Regex("""(-?)R\$(\d+(?:\.\d{3})*,\d{2})""")
        for (i in lines.indices) {
            val upper = stripAccents(lines[i]).uppercase()
            if (upper.contains("SALDO FINAL DO PERIODO")) {
                val combinedCompact = buildString {
                    append(lines[i])
                    if (i + 1 < lines.size) append(lines[i + 1])
                }.replace(Regex("\\s+"), "")
                val m = currencyRegex.find(combinedCompact)
                if (m != null) {
                    val neg = m.groupValues[1].contains("-")
                    val v = parsePtBrNumber(m.groupValues[2])
                    return if (neg) -v else v
                }
            }
        }
        return null
    }

    private fun detectBrokerHeader(text: String): String {
        val upper = stripAccents(text).uppercase()
        return when {
            upper.contains("GENIAL") -> "GENIAL INVESTIMENTOS"
            upper.contains("XP INVESTIMENTOS") || upper.contains("XP CCTVM") -> "XP INVESTIMENTOS"
            upper.contains("BTG PACTUAL") -> "BTG PACTUAL"
            upper.contains("RICO INVESTIMENTOS") -> "RICO"
            upper.contains("CLEAR CORRETORA") -> "CLEAR"
            upper.contains("NU INVEST") || upper.contains("EASYNVEST") -> "NUINVEST"
            upper.contains("INTER DTVM") || upper.contains("BANCO INTER") -> "INTER"
            upper.contains("ITAU CV") || upper.contains("ION ITAU") -> "ITAÚ CORRETORA"
            upper.contains("AGORA CTVM") -> "ÁGORA"
            upper.contains("TORO CTVM") -> "TORO"
            else -> "Corretora B3"
        }
    }

    private fun parseStatementDate(line: String): String? {
        STATEMENT_DATE_REGEX.find(line)?.let { m ->
            val day = m.groupValues[1].padStart(2, '0')
            val month = PT_MONTHS[m.groupValues[2].lowercase()] ?: return null
            val year = m.groupValues[3]
            return "$day/$month/$year"
        }
        return null
    }

    internal fun parsePtBrNumber(raw: String): Double {
        val cleaned = raw.trim().replace("R$", "").replace(" ", "")
        if (cleaned.isBlank()) return 0.0
        val normalized = if (cleaned.contains(",")) {
            cleaned.replace(".", "").replace(",", ".")
        } else {
            cleaned.replace(".", "")
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
    }

    private fun stripAccents(raw: String): String {
        return Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }
}
