package com.example.data.export

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.domain.model.ActivityAuditRow
import com.example.domain.model.ActivityDividendRow
import com.example.domain.model.ActivityImportRow
import com.example.domain.model.ActivityOperationRow
import com.example.domain.model.ActivityPositionRow
import com.example.domain.model.ActivityReportData
import com.example.domain.model.DividendStatus
import com.example.domain.model.OperationType
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.NumberFormat
import java.util.Locale

data class PdfExportOutcome(
    val fileName: String,
    val byteCount: Int,
    val pageCount: Int
)

/**
 * Gerador nativo de Relatório de Atividades em PDF (formato A4, multipágina)
 * utilizando android.graphics.pdf.PdfDocument sem dependências externas pesadas.
 */
object ActivityReportPdfGenerator {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_X = 32f
    private const val MARGIN_TOP = 32f
    private const val FOOTER_RESERVE = 40f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN_X * 2f)
    private const val CONTENT_BOTTOM = PAGE_HEIGHT - FOOTER_RESERVE

    private val colorNavyHeader = Color.rgb(11, 18, 32)
    private val colorEmerald = Color.rgb(16, 185, 129)
    private val colorCyan = Color.rgb(6, 182, 212)
    private val colorAmber = Color.rgb(217, 119, 6)
    private val colorRed = Color.rgb(220, 38, 38)
    private val colorInkPrimary = Color.rgb(15, 23, 42)
    private val colorInkSecondary = Color.rgb(71, 85, 105)
    private val colorSurfaceLight = Color.rgb(241, 245, 249)
    private val colorRowAlt = Color.rgb(248, 250, 252)
    private val colorBorder = Color.rgb(203, 213, 225)
    private val colorWhite = Color.WHITE

    private val ptBrLocale = Locale("pt", "BR")

    fun suggestedFileName(report: ActivityReportData): String {
        val tickerSuffix = report.tickerFilter?.let { "_${it.lowercase(Locale.US)}" }.orEmpty()
        val periodCode = report.config.period.name.lowercase(Locale.US)
        return "invest_ai_relatorio_atividades_${report.generatedDateIso}_${periodCode}${tickerSuffix}.pdf"
    }

    fun generatePdfBytes(report: ActivityReportData): Pair<ByteArray, Int> {
        val nativeAttempt = runCatching {
            val document = PdfDocument()
            try {
                val renderer = PdfPageRenderer(document, report)
                renderer.renderFullReport()
                val pageCount = renderer.finishCurrentPageAndReturnCount()
                val out = ByteArrayOutputStream()
                document.writeTo(out)
                val bytes = out.toByteArray()
                require(bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == "%PDF-") {
                    "Saída inválida do PdfDocument nativo."
                }
                bytes to pageCount
            } finally {
                runCatching { document.close() }
            }
        }
        return nativeAttempt.getOrElse {
            Pdf14FallbackWriter.generate(report)
        }
    }

    fun writePdfToUri(
        context: Context,
        uri: Uri,
        report: ActivityReportData
    ): Result<PdfExportOutcome> = runCatching {
        val (bytes, pageCount) = generatePdfBytes(report)
        val outputStream = context.contentResolver.openOutputStream(uri)
            ?: error("Não foi possível abrir o destino selecionado para gravação do PDF.")
        outputStream.use { stream ->
            stream.write(bytes)
            stream.flush()
        }
        PdfExportOutcome(
            fileName = suggestedFileName(report),
            byteCount = bytes.size,
            pageCount = pageCount
        )
    }

    fun createShareablePdfUri(
        context: Context,
        report: ActivityReportData
    ): Result<Pair<Uri, PdfExportOutcome>> = runCatching {
        val (bytes, pageCount) = generatePdfBytes(report)
        val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
        // Mantém o cache enxuto removendo PDFs antigos
        reportsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(5)
            ?.forEach { runCatching { it.delete() } }

        val fileName = suggestedFileName(report)
        val pdfFile = File(reportsDir, fileName)
        pdfFile.writeBytes(bytes)

        val authority = "${context.packageName}.fileprovider"
        val shareUri = FileProvider.getUriForFile(context, authority, pdfFile)
        shareUri to PdfExportOutcome(
            fileName = fileName,
            byteCount = bytes.size,
            pageCount = pageCount
        )
    }

    private class PdfPageRenderer(
        private val document: PdfDocument,
        private val report: ActivityReportData
    ) {
        private var pageNumber = 0
        private var currentPage: PdfDocument.Page? = null
        private var canvas: Canvas = Canvas()
        private var y = MARGIN_TOP

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
            color = colorBorder
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorWhite
            textSize = 15f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(203, 213, 225)
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkPrimary
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val kpiLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkSecondary
            textSize = 7.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val kpiValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkPrimary
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val kpiSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkSecondary
            textSize = 7.2f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val tableHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorWhite
            textSize = 7.6f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkPrimary
            textSize = 7.6f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val cellBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkPrimary
            textSize = 7.6f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val cellMutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkSecondary
            textSize = 7.4f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorInkSecondary
            textSize = 7.2f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        fun renderFullReport() {
            startNewPage(isFirstPage = true)
            drawHeaderBanner()
            drawExecutiveKpis()

            if (report.config.includeOperations) {
                drawOperationsSection(report.operations)
            }
            if (report.config.includeDividends) {
                drawDividendsSection(report.dividends)
            }
            if (report.config.includeAuditLogs) {
                drawAuditLogsSection(report.auditLogs)
            }
            if (report.config.includePositions) {
                drawPositionsSection(report.positions)
            }
            if (report.config.includeImports) {
                drawImportsSection(report.imports)
            }
        }

        fun finishCurrentPageAndReturnCount(): Int {
            currentPage?.let { page ->
                drawFooter()
                document.finishPage(page)
                currentPage = null
            }
            return pageNumber
        }

        private fun startNewPage(isFirstPage: Boolean) {
            currentPage?.let { page ->
                drawFooter()
                document.finishPage(page)
            }
            pageNumber += 1
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            val page = document.startPage(info)
            currentPage = page
            canvas = page.canvas
            y = MARGIN_TOP

            if (!isFirstPage) {
                drawContinuationHeader()
            }
        }

        private fun ensureSpace(requiredHeight: Float, onPageBreak: (() -> Unit)? = null) {
            if (y + requiredHeight > CONTENT_BOTTOM) {
                startNewPage(isFirstPage = false)
                onPageBreak?.invoke()
            }
        }

        private fun drawHeaderBanner() {
            val bannerHeight = 68f
            val rect = RectF(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + bannerHeight)
            bgPaint.color = colorNavyHeader
            canvas.drawRoundRect(rect, 8f, 8f, bgPaint)

            // Barra de acento esmeralda no topo esquerdo
            bgPaint.color = colorEmerald
            canvas.drawRoundRect(RectF(MARGIN_X, y, MARGIN_X + 6f, y + bannerHeight), 3f, 3f, bgPaint)

            canvas.drawText("INVEST AI • RELATÓRIO DE ATIVIDADES", MARGIN_X + 16f, y + 23f, titlePaint)
            val filterTxt = report.tickerFilter?.let { " • Ativo: $it" }.orEmpty()
            canvas.drawText(
                "${report.portfolioLabel} • ${report.periodLabel} (${report.periodRangeLabel})$filterTxt",
                MARGIN_X + 16f,
                y + 40f,
                subtitlePaint
            )
            canvas.drawText(
                "Emitido em: ${report.generatedAtBrLabel} (America/Sao_Paulo) • ${report.totalActivityCount} registro(s) de atividade",
                MARGIN_X + 16f,
                y + 54f,
                subtitlePaint
            )
            y += bannerHeight + 12f
        }

        private fun drawContinuationHeader() {
            bgPaint.color = colorSurfaceLight
            canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + 22f, bgPaint)
            bgPaint.color = colorEmerald
            canvas.drawRect(MARGIN_X, y, MARGIN_X + 4f, y + 22f, bgPaint)
            canvas.drawText(
                "INVEST AI • Relatório de Atividades (${report.periodLabel}) • Continuação",
                MARGIN_X + 10f,
                y + 14f,
                cellBoldPaint
            )
            y += 30f
        }

        private fun drawExecutiveKpis() {
            ensureSpace(108f)
            val gap = 8f
            val cardW = (CONTENT_WIDTH - gap * 2f) / 3f
            val cardH = 46f

            drawKpiBox(
                x = MARGIN_X,
                top = y,
                width = cardW,
                height = cardH,
                accentColor = colorEmerald,
                label = "PATRIMÔNIO (${report.portfolioLabel.uppercase(ptBrLocale)})",
                value = formatCurrency(report.totalEquityBrl),
                sub = "Investido: ${formatCurrency(report.totalInvestedBrl)} • Caixa: ${formatCurrency(report.cashBrl)}"
            )
            drawKpiBox(
                x = MARGIN_X + cardW + gap,
                top = y,
                width = cardW,
                height = cardH,
                accentColor = colorCyan,
                label = "COMPRAS & VENDAS NO PERÍODO",
                value = formatCurrency(report.totalBoughtBrl),
                sub = "Vendas: ${formatCurrency(report.totalSoldBrl)} • Fluxo: ${formatSignedCurrency(report.netOperationsFlowBrl)}"
            )
            drawKpiBox(
                x = MARGIN_X + (cardW + gap) * 2f,
                top = y,
                width = cardW,
                height = cardH,
                accentColor = colorAmber,
                label = "PROVENTOS RECEBIDOS (LÍQ.)",
                value = formatCurrency(report.receivedDividendsNetBrl),
                sub = "Confirmados: ${formatCurrency(report.confirmedDividendsNetBrl)} • Proj.: ${formatCurrency(report.projectedDividendsNetBrl)}"
            )
            y += cardH + 8f

            // Segunda faixa compacta de resumo
            val stripH = 26f
            val stripRect = RectF(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + stripH)
            bgPaint.color = colorSurfaceLight
            canvas.drawRoundRect(stripRect, 5f, 5f, bgPaint)
            canvas.drawRoundRect(stripRect, 5f, 5f, strokePaint)
            val summaryText =
                "Risco HHI: ${String.format(ptBrLocale, "%.0f", report.hhiScore)} (${report.hhiRiskLabel})  |  " +
                    "Operações: ${report.operations.size}  |  Proventos: ${report.dividends.size}  |  " +
                    "Auditoria: ${report.auditLogs.size}  |  Posições: ${report.positions.size}"
            canvas.drawText(ellipsize(summaryText, cellMutedPaint, CONTENT_WIDTH - 16f), MARGIN_X + 8f, y + 16f, cellMutedPaint)
            y += stripH + 14f
        }

        private fun drawKpiBox(
            x: Float,
            top: Float,
            width: Float,
            height: Float,
            accentColor: Int,
            label: String,
            value: String,
            sub: String
        ) {
            val rect = RectF(x, top, x + width, top + height)
            bgPaint.color = colorWhite
            canvas.drawRoundRect(rect, 6f, 6f, bgPaint)
            canvas.drawRoundRect(rect, 6f, 6f, strokePaint)
            bgPaint.color = accentColor
            canvas.drawRect(x + 1f, top + 1f, x + width - 1f, top + 4f, bgPaint)

            canvas.drawText(ellipsize(label, kpiLabelPaint, width - 12f), x + 6f, top + 15f, kpiLabelPaint)
            canvas.drawText(ellipsize(value, kpiValuePaint, width - 12f), x + 6f, top + 29f, kpiValuePaint)
            canvas.drawText(ellipsize(sub, kpiSubPaint, width - 12f), x + 6f, top + 40f, kpiSubPaint)
        }

        private fun drawSectionHeader(title: String, countBadge: String) {
            ensureSpace(44f)
            bgPaint.color = colorEmerald
            canvas.drawRect(MARGIN_X, y, MARGIN_X + 3.5f, y + 14f, bgPaint)
            canvas.drawText(title, MARGIN_X + 9f, y + 11f, sectionPaint)

            val badgeW = cellMutedPaint.measureText(countBadge)
            canvas.drawText(countBadge, MARGIN_X + CONTENT_WIDTH - badgeW, y + 11f, cellMutedPaint)
            y += 20f
        }

        private fun drawTableHeader(columns: List<Pair<String, Float>>) {
            val headerH = 19f
            bgPaint.color = colorNavyHeader
            canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + headerH, bgPaint)
            var cursorX = MARGIN_X + 4f
            for ((label, width) in columns) {
                canvas.drawText(ellipsize(label, tableHeaderPaint, width - 6f), cursorX, y + 12.5f, tableHeaderPaint)
                cursorX += width
            }
            y += headerH
        }

        private fun drawEmptySectionNotice(message: String) {
            ensureSpace(24f)
            bgPaint.color = colorRowAlt
            canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + 20f, bgPaint)
            canvas.drawText(message, MARGIN_X + 8f, y + 13f, cellMutedPaint)
            y += 28f
        }

        private fun drawOperationsSection(operations: List<ActivityOperationRow>) {
            drawSectionHeader("1. Operações e Movimentações", "${operations.size} registro(s)")
            if (operations.isEmpty()) {
                drawEmptySectionNotice("Nenhuma operação registrada para o filtro e período selecionados.")
                return
            }

            val cols = listOf(
                "Data" to 58f,
                "Ativo" to 52f,
                "Tipo" to 62f,
                "Qtd" to 46f,
                "Preço Unit." to 68f,
                "Total (R$)" to 74f,
                "Observações / Origem" to (CONTENT_WIDTH - 360f)
            )
            drawTableHeader(cols)

            val rowH = 18f
            operations.forEachIndexed { index, op ->
                ensureSpace(rowH + 4f) { drawTableHeader(cols) }
                drawRowBackground(index, rowH)

                val typeColor = when (op.operationType) {
                    OperationType.COMPRA -> colorEmerald
                    OperationType.VENDA -> colorRed
                    OperationType.PROVENTO -> colorCyan
                    OperationType.APORTE_CAIXA -> colorAmber
                    OperationType.RETIRADA_CAIXA -> colorRed
                }
                val noteStr = listOf(op.brokerAccount, op.notes).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "-" }
                val values = listOf(
                    op.dateBr to cellPaint,
                    op.ticker to cellBoldPaint,
                    op.operationType.label to Paint(cellBoldPaint).apply { color = typeColor },
                    formatQty(op.quantity) to cellPaint,
                    formatCurrency(op.unitPriceBrl) to cellPaint,
                    formatCurrency(op.totalValueBrl) to cellBoldPaint,
                    noteStr to cellMutedPaint
                )
                drawTableRowCells(cols, values, rowH)
                y += rowH
            }
            y += 12f
        }

        private fun drawDividendsSection(dividends: List<ActivityDividendRow>) {
            drawSectionHeader("2. Proventos no Período", "${dividends.size} evento(s)")
            if (dividends.isEmpty()) {
                drawEmptySectionNotice("Nenhum evento de provento encontrado para o filtro e período selecionados.")
                return
            }

            val cols = listOf(
                "Pgto" to 56f,
                "Data-Com" to 56f,
                "Ativo" to 52f,
                "Tipo" to 68f,
                "Status" to 64f,
                "Bruto" to 66f,
                "Líquido" to 66f,
                "Fonte" to (CONTENT_WIDTH - 428f)
            )
            drawTableHeader(cols)

            val rowH = 18f
            dividends.forEachIndexed { index, ev ->
                ensureSpace(rowH + 4f) { drawTableHeader(cols) }
                drawRowBackground(index, rowH)

                val statusColor = when (ev.status) {
                    DividendStatus.RECEIVED -> colorEmerald
                    DividendStatus.CONFIRMED -> colorCyan
                    DividendStatus.PROJECTED -> colorAmber
                    DividendStatus.CANCELLED -> colorRed
                }
                val values = listOf(
                    ev.paymentDateBr to cellPaint,
                    ev.dataComBr to cellMutedPaint,
                    ev.ticker to cellBoldPaint,
                    ev.eventTypeLabel to cellPaint,
                    ev.status.label to Paint(cellBoldPaint).apply { color = statusColor },
                    formatCurrency(ev.grossTotalBrl) to cellPaint,
                    formatCurrency(ev.netTotalBrl) to cellBoldPaint,
                    ev.source to cellMutedPaint
                )
                drawTableRowCells(cols, values, rowH)
                y += rowH
            }
            y += 12f
        }

        private fun drawAuditLogsSection(logs: List<ActivityAuditRow>) {
            drawSectionHeader("3. Auditoria e Histórico de Alterações", "${logs.size} registro(s)")
            if (logs.isEmpty()) {
                drawEmptySectionNotice("Nenhum evento de auditoria registrado no período selecionado.")
                return
            }

            val cols = listOf(
                "Data / Hora" to 78f,
                "Ação" to 66f,
                "Ativo" to 48f,
                "Status" to 88f,
                "Resumo / Motivo" to (CONTENT_WIDTH - 280f)
            )
            drawTableHeader(cols)

            val rowH = 18f
            logs.forEachIndexed { index, log ->
                ensureSpace(rowH + 4f) { drawTableHeader(cols) }
                drawRowBackground(index, rowH)

                val detailText = buildString {
                    append(log.summary)
                    if (log.reason.isNotBlank()) {
                        append(" — ")
                        append(log.reason)
                    }
                }
                val values = listOf(
                    log.changedAtBr to cellMutedPaint,
                    log.actionType to cellBoldPaint,
                    log.ticker to cellBoldPaint,
                    log.statusTransition to cellPaint,
                    detailText to cellMutedPaint
                )
                drawTableRowCells(cols, values, rowH)
                y += rowH
            }
            y += 12f
        }

        private fun drawPositionsSection(positions: List<ActivityPositionRow>) {
            drawSectionHeader("4. Posição Consolidada (${report.portfolioLabel})", "${positions.size} ativo(s)")
            if (positions.isEmpty()) {
                drawEmptySectionNotice("Nenhuma posição ativa nesta carteira para o filtro selecionado.")
                return
            }

            val cols = listOf(
                "Ativo" to 56f,
                "Classe" to 80f,
                "Qtd" to 50f,
                "PM (R$)" to 70f,
                "Atual (R$)" to 70f,
                "Total (R$)" to 82f,
                "Resultado" to (CONTENT_WIDTH - 408f)
            )
            drawTableHeader(cols)

            val rowH = 18f
            positions.forEachIndexed { index, pos ->
                ensureSpace(rowH + 4f) { drawTableHeader(cols) }
                drawRowBackground(index, rowH)

                val plColor = if (pos.profitLossBrl >= 0.0) colorEmerald else colorRed
                val plLabel = if (pos.hasMarketPrice) {
                    "${formatSignedCurrency(pos.profitLossBrl)} (${String.format(ptBrLocale, "%+.1f%%", pos.profitLossPercent)})"
                } else {
                    "Sem cotação"
                }
                val values = listOf(
                    pos.ticker to cellBoldPaint,
                    pos.assetClassLabel to cellMutedPaint,
                    formatQty(pos.quantity) to cellPaint,
                    formatCurrency(pos.averagePriceBrl) to cellPaint,
                    (if (pos.hasMarketPrice) formatCurrency(pos.currentPriceBrl) else "-") to cellPaint,
                    formatCurrency(pos.totalCurrentBrl) to cellBoldPaint,
                    plLabel to Paint(cellBoldPaint).apply { color = if (pos.hasMarketPrice) plColor else colorInkSecondary }
                )
                drawTableRowCells(cols, values, rowH)
                y += rowH
            }
            y += 12f
        }

        private fun drawImportsSection(imports: List<ActivityImportRow>) {
            drawSectionHeader("5. Histórico de Importações", "${imports.size} arquivo(s)")
            if (imports.isEmpty()) {
                drawEmptySectionNotice("Nenhuma importação de planilha registrada no período selecionado.")
                return
            }

            val cols = listOf(
                "Data / Hora" to 82f,
                "Arquivo" to 165f,
                "Tipo" to 46f,
                "Itens" to 44f,
                "Caixa (R$)" to 76f,
                "Observações" to (CONTENT_WIDTH - 413f)
            )
            drawTableHeader(cols)

            val rowH = 18f
            imports.forEachIndexed { index, imp ->
                ensureSpace(rowH + 4f) { drawTableHeader(cols) }
                drawRowBackground(index, rowH)
                val values = listOf(
                    imp.importedAtBr to cellMutedPaint,
                    imp.fileName to cellBoldPaint,
                    imp.fileType to cellPaint,
                    imp.recordCount.toString() to cellPaint,
                    formatCurrency(imp.cashBalanceBrl) to cellPaint,
                    imp.notes.ifBlank { "-" } to cellMutedPaint
                )
                drawTableRowCells(cols, values, rowH)
                y += rowH
            }
            y += 12f
        }

        private fun drawRowBackground(index: Int, rowH: Float) {
            bgPaint.color = if (index % 2 == 0) colorWhite else colorRowAlt
            canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + rowH, bgPaint)
            canvas.drawLine(MARGIN_X, y + rowH, MARGIN_X + CONTENT_WIDTH, y + rowH, strokePaint)
        }

        private fun drawTableRowCells(
            cols: List<Pair<String, Float>>,
            values: List<Pair<String, Paint>>,
            rowH: Float
        ) {
            var cursorX = MARGIN_X + 4f
            val baselineY = y + (rowH * 0.68f)
            cols.forEachIndexed { idx, (_, colWidth) ->
                val (text, paint) = values[idx]
                canvas.drawText(ellipsize(text, paint, colWidth - 6f), cursorX, baselineY, paint)
                cursorX += colWidth
            }
        }

        private fun drawFooter() {
            val footerY = PAGE_HEIGHT - 22f
            canvas.drawLine(MARGIN_X, footerY - 12f, MARGIN_X + CONTENT_WIDTH, footerY - 12f, strokePaint)
            val leftText = "INVEST AI • Documento exclusivamente analítico — não constitui recomendação de compra/venda."
            canvas.drawText(leftText, MARGIN_X, footerY, footerPaint)
            val pageText = "Página $pageNumber"
            val pageW = footerPaint.measureText(pageText)
            canvas.drawText(pageText, MARGIN_X + CONTENT_WIDTH - pageW, footerY, footerPaint)
        }

        private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
            if (text.isEmpty() || maxWidth <= 8f) return ""
            if (paint.measureText(text) <= maxWidth) return text
            val ellipsis = "…"
            val ellipsisW = paint.measureText(ellipsis)
            val available = (maxWidth - ellipsisW).coerceAtLeast(0f)
            val count = paint.breakText(text, true, available, null)
            return if (count > 0) text.substring(0, count).trimEnd() + ellipsis else ellipsis
        }

        private fun formatCurrency(value: Double): String {
            return NumberFormat.getCurrencyInstance(ptBrLocale).format(value)
        }

        private fun formatSignedCurrency(value: Double): String {
            val formatted = NumberFormat.getCurrencyInstance(ptBrLocale).format(kotlin.math.abs(value))
            return if (value >= 0.0) "+$formatted" else "-$formatted"
        }

        private fun formatQty(qty: Double): String {
            return if (qty % 1.0 == 0.0) {
                qty.toLong().toString()
            } else {
                String.format(ptBrLocale, "%.2f", qty)
            }
        }
    }
}
