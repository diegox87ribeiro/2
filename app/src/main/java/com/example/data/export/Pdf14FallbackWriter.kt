package com.example.data.export

import com.example.domain.model.ActivityReportData
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/**
 * Escritor PDF 1.4 puro em Kotlin (formato A4, multipágina, codificação WinAnsi/CP1252)
 * utilizado como fallback resiliente caso android.graphics.pdf.PdfDocument não esteja
 * disponível no ambiente de execução (ex.: JVM/Robolectric ou dispositivos sem backend Skia PDF).
 */
internal object Pdf14FallbackWriter {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val LINES_PER_PAGE = 48
    private val ptBrLocale = Locale("pt", "BR")
    private val win1252: Charset = runCatching { Charset.forName("windows-1252") }
        .getOrDefault(Charsets.ISO_8859_1)

    private data class StyledLine(
        val text: String,
        val isBold: Boolean = false,
        val fontSize: Int = 9
    )

    fun generate(report: ActivityReportData): Pair<ByteArray, Int> {
        val allLines = buildDocumentLines(report)
        val pages = allLines.chunked(LINES_PER_PAGE).ifEmpty {
            listOf(listOf(StyledLine("INVEST AI - Relatório de Atividades", isBold = true, fontSize = 13)))
        }
        val bytes = assemblePdf14(pages, report)
        return bytes to pages.size
    }

    private fun buildDocumentLines(report: ActivityReportData): List<StyledLine> = buildList {
        add(StyledLine("INVEST AI - RELATORIO DE ATIVIDADES", isBold = true, fontSize = 13))
        val filterStr = report.tickerFilter?.let { " | Ativo: $it" }.orEmpty()
        add(StyledLine("${report.portfolioLabel} | ${report.periodLabel} (${report.periodRangeLabel})$filterStr", fontSize = 9))
        add(StyledLine("Emitido em: ${report.generatedAtBrLabel} (America/Sao_Paulo) | ${report.totalActivityCount} registro(s)", fontSize = 8))
        add(StyledLine("------------------------------------------------------------------------------------------------", fontSize = 8))
        add(
            StyledLine(
                "Patrimônio: ${fmtBrl(report.totalEquityBrl)} | Investido: ${fmtBrl(report.totalInvestedBrl)} | Caixa: ${fmtBrl(report.cashBrl)}",
                isBold = true,
                fontSize = 9
            )
        )
        add(
            StyledLine(
                "Compras: ${fmtBrl(report.totalBoughtBrl)} | Vendas: ${fmtBrl(report.totalSoldBrl)} | Fluxo: ${fmtSignedBrl(report.netOperationsFlowBrl)}",
                fontSize = 9
            )
        )
        add(
            StyledLine(
                "Proventos Recebidos (Líq.): ${fmtBrl(report.receivedDividendsNetBrl)} | Confirmados: ${fmtBrl(report.confirmedDividendsNetBrl)} | Projetados: ${fmtBrl(report.projectedDividendsNetBrl)}",
                fontSize = 9
            )
        )
        add(
            StyledLine(
                "Risco HHI: ${String.format(ptBrLocale, "%.0f", report.hhiScore)} (${report.hhiRiskLabel})",
                fontSize = 8
            )
        )
        add(StyledLine("", fontSize = 8))

        if (report.config.includeOperations) {
            add(StyledLine("1. OPERAÇÕES E MOVIMENTAÇÕES (${report.operations.size})", isBold = true, fontSize = 10))
            if (report.operations.isEmpty()) {
                add(StyledLine("Nenhuma operação registrada no período selecionado.", fontSize = 8))
            } else {
                add(StyledLine("Data       | Ativo  | Tipo       | Qtd    | Preço Unit.  | Total        | Notas", isBold = true, fontSize = 8))
                report.operations.forEach { op ->
                    val note = listOf(op.brokerAccount, op.notes).filter { it.isNotBlank() }.joinToString(" - ").take(28)
                    val row = "${op.dateBr.padEnd(10)} | ${op.ticker.padEnd(6)} | ${op.operationType.label.take(10).padEnd(10)} | " +
                        "${fmtQty(op.quantity).padEnd(6)} | ${fmtBrl(op.unitPriceBrl).padEnd(12)} | ${fmtBrl(op.totalValueBrl).padEnd(12)} | $note"
                    add(StyledLine(row, fontSize = 8))
                }
            }
            add(StyledLine("", fontSize = 8))
        }

        if (report.config.includeDividends) {
            add(StyledLine("2. PROVENTOS NO PERÍODO (${report.dividends.size})", isBold = true, fontSize = 10))
            if (report.dividends.isEmpty()) {
                add(StyledLine("Nenhum evento de provento encontrado no período selecionado.", fontSize = 8))
            } else {
                add(StyledLine("Pgto       | Data-Com   | Ativo  | Status     | Bruto        | Líquido      | Fonte", isBold = true, fontSize = 8))
                report.dividends.forEach { ev ->
                    val row = "${ev.paymentDateBr.padEnd(10)} | ${ev.dataComBr.padEnd(10)} | ${ev.ticker.padEnd(6)} | " +
                        "${ev.status.label.take(10).padEnd(10)} | ${fmtBrl(ev.grossTotalBrl).padEnd(12)} | ${fmtBrl(ev.netTotalBrl).padEnd(12)} | ${ev.source.take(16)}"
                    add(StyledLine(row, fontSize = 8))
                }
            }
            add(StyledLine("", fontSize = 8))
        }

        if (report.config.includeAuditLogs) {
            add(StyledLine("3. AUDITORIA E HISTÓRICO DE ALTERAÇÕES (${report.auditLogs.size})", isBold = true, fontSize = 10))
            if (report.auditLogs.isEmpty()) {
                add(StyledLine("Nenhum evento de auditoria registrado no período selecionado.", fontSize = 8))
            } else {
                report.auditLogs.forEach { log ->
                    val detail = listOf(log.summary, log.reason).filter { it.isNotBlank() }.joinToString(" - ").take(45)
                    val row = "${log.changedAtBr} | ${log.actionType.take(10)} | ${log.ticker} | ${log.statusTransition.take(14)} | $detail"
                    add(StyledLine(row, fontSize = 8))
                }
            }
            add(StyledLine("", fontSize = 8))
        }

        if (report.config.includePositions) {
            add(StyledLine("4. POSIÇÃO CONSOLIDADA - ${report.portfolioLabel.uppercase(ptBrLocale)} (${report.positions.size})", isBold = true, fontSize = 10))
            if (report.positions.isEmpty()) {
                add(StyledLine("Nenhuma posição ativa nesta carteira para o filtro selecionado.", fontSize = 8))
            } else {
                add(StyledLine("Ativo  | Classe         | Qtd    | PM           | Atual        | Total", isBold = true, fontSize = 8))
                report.positions.forEach { pos ->
                    val cur = if (pos.hasMarketPrice) fmtBrl(pos.currentPriceBrl) else "-"
                    val row = "${pos.ticker.padEnd(6)} | ${pos.assetClassLabel.take(14).padEnd(14)} | " +
                        "${fmtQty(pos.quantity).padEnd(6)} | ${fmtBrl(pos.averagePriceBrl).padEnd(12)} | ${cur.padEnd(12)} | ${fmtBrl(pos.totalCurrentBrl)}"
                    add(StyledLine(row, fontSize = 8))
                }
            }
            add(StyledLine("", fontSize = 8))
        }

        if (report.config.includeImports) {
            add(StyledLine("5. HISTÓRICO DE IMPORTAÇÕES (${report.imports.size})", isBold = true, fontSize = 10))
            if (report.imports.isEmpty()) {
                add(StyledLine("Nenhuma importação registrada no período selecionado.", fontSize = 8))
            } else {
                report.imports.forEach { imp ->
                    val row = "${imp.importedAtBr} | ${imp.fileName.take(32)} | ${imp.fileType} | ${imp.recordCount} itens | Caixa: ${fmtBrl(imp.cashBalanceBrl)}"
                    add(StyledLine(row, fontSize = 8))
                }
            }
        }
    }

    private fun assemblePdf14(
        pages: List<List<StyledLine>>,
        report: ActivityReportData
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()

        fun writeAscii(text: String) {
            out.write(text.toByteArray(Charsets.US_ASCII))
        }

        fun writeRaw(bytes: ByteArray) {
            out.write(bytes)
        }

        // Cabeçalho PDF 1.4 com comentário binário padrão
        writeAscii("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")

        // Objetos fixos:
        // 1 = Catalog, 2 = Pages, 3 = Font Regular (Helvetica), 4 = Font Bold (Helvetica-Bold)
        // Para cada página i (0-based):
        //   pageObjId = 5 + i * 2
        //   contentObjId = 6 + i * 2
        val pageObjIds = pages.indices.map { 5 + it * 2 }

        // Obj 1: Catalog
        offsets += out.size()
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // Obj 2: Pages
        offsets += out.size()
        val kidsStr = pageObjIds.joinToString(" ") { "$it 0 R" }
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [ $kidsStr ] /Count ${pages.size} >>\nendobj\n")

        // Obj 3: Helvetica Regular
        offsets += out.size()
        writeAscii("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n")

        // Obj 4: Helvetica Bold
        offsets += out.size()
        writeAscii("4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\nendobj\n")

        val totalPages = pages.size
        pages.forEachIndexed { pageIndex, lines ->
            val pageObjId = 5 + pageIndex * 2
            val contentObjId = 6 + pageIndex * 2

            // Page object
            offsets += out.size()
            writeAscii(
                "$pageObjId 0 obj\n" +
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_WIDTH $PAGE_HEIGHT] " +
                    "/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> " +
                    "/Contents $contentObjId 0 R >>\n" +
                    "endobj\n"
            )

            // Content stream
            val streamBytes = buildPageStream(
                lines = lines,
                pageNumber = pageIndex + 1,
                totalPages = totalPages,
                generatedLabel = report.generatedAtBrLabel
            )
            offsets += out.size()
            writeAscii("$contentObjId 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n")
            writeRaw(streamBytes)
            writeAscii("\nendstream\nendobj\n")
        }

        val xrefOffset = out.size()
        val totalObjs = offsets.size + 1
        writeAscii("xref\n0 $totalObjs\n")
        writeAscii("0000000000 65535 f \n")
        offsets.forEach { offset ->
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", offset))
        }
        writeAscii(
            "trailer\n<< /Size $totalObjs /Root 1 0 R >>\n" +
                "startxref\n$xrefOffset\n%%EOF\n"
        )
        return out.toByteArray()
    }

    private fun buildPageStream(
        lines: List<StyledLine>,
        pageNumber: Int,
        totalPages: Int,
        generatedLabel: String
    ): ByteArray {
        val sb = StringBuilder()
        var y = PAGE_HEIGHT - 44
        lines.forEach { line ->
            val fontRef = if (line.isBold) "/F2" else "/F1"
            val escaped = escapePdfText(line.text.take(108))
            sb.append("BT $fontRef ${line.fontSize} Tf 36 $y Td ($escaped) Tj ET\n")
            y -= (line.fontSize + 6)
        }
        val footer = escapePdfText(
            "INVEST AI - Relatório de Atividades | Emissão: $generatedLabel | Página $pageNumber de $totalPages"
        )
        sb.append("BT /F1 7 Tf 36 24 Td ($footer) Tj ET\n")
        return sb.toString().toByteArray(win1252)
    }

    private fun escapePdfText(raw: String): String {
        return raw
            .replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
            .replace("→", "->")
            .replace("•", "-")
    }

    private fun fmtBrl(value: Double): String = NumberFormat.getCurrencyInstance(ptBrLocale).format(value)

    private fun fmtSignedBrl(value: Double): String {
        val f = NumberFormat.getCurrencyInstance(ptBrLocale).format(abs(value))
        return if (value >= 0.0) "+$f" else "-$f"
    }

    private fun fmtQty(qty: Double): String {
        return if (qty % 1.0 == 0.0) qty.toLong().toString() else String.format(ptBrLocale, "%.2f", qty)
    }
}
