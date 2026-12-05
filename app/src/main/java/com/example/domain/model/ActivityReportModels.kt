package com.example.domain.model

import com.example.data.local.DividendEventEntity
import com.example.data.local.FinancialAuditLogEntity
import com.example.data.local.ImportHistoryEntity
import com.example.data.local.PortfolioOperationEntity
import com.example.ui.viewmodel.InvestDashboardState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

enum class ActivityReportPeriod(
    val label: String,
    val shortLabel: String,
    val daysBack: Int?
) {
    LAST_30D("Últimos 30 dias", "30 dias", 30),
    LAST_90D("Últimos 90 dias", "90 dias", 90),
    LAST_6M("Últimos 6 meses", "6 meses", 180),
    CURRENT_YEAR("Ano atual", "Ano", null),
    ALL("Todo o histórico", "Tudo", null)
}

data class ActivityReportConfig(
    val period: ActivityReportPeriod = ActivityReportPeriod.LAST_90D,
    val portfolioType: PortfolioType = PortfolioType.REAL,
    val includeOperations: Boolean = true,
    val includeDividends: Boolean = true,
    val includeAuditLogs: Boolean = true,
    val includePositions: Boolean = true,
    val includeImports: Boolean = true,
    val tickerFilter: String? = null
) {
    val hasAnySectionSelected: Boolean
        get() = includeOperations || includeDividends || includeAuditLogs || includePositions || includeImports
}

data class ActivityOperationRow(
    val id: Long,
    val dateIso: String,
    val dateBr: String,
    val ticker: String,
    val operationType: OperationType,
    val quantity: Double,
    val unitPriceBrl: Double,
    val totalValueBrl: Double,
    val notes: String,
    val brokerAccount: String
)

data class ActivityDividendRow(
    val id: Long,
    val paymentDateIso: String,
    val paymentDateBr: String,
    val dataComBr: String,
    val ticker: String,
    val eventTypeLabel: String,
    val status: DividendStatus,
    val quantityReference: Double,
    val unitAmountBrl: Double,
    val grossTotalBrl: Double,
    val netTotalBrl: Double,
    val source: String,
    val notes: String
)

data class ActivityAuditRow(
    val id: Long,
    val changedAtMillis: Long,
    val changedAtBr: String,
    val entityType: String,
    val actionType: String,
    val ticker: String,
    val statusTransition: String,
    val summary: String,
    val source: String,
    val reason: String
)

data class ActivityPositionRow(
    val ticker: String,
    val name: String,
    val assetClassLabel: String,
    val quantity: Double,
    val averagePriceBrl: Double,
    val currentPriceBrl: Double,
    val totalCostBrl: Double,
    val totalCurrentBrl: Double,
    val profitLossBrl: Double,
    val profitLossPercent: Double,
    val hasMarketPrice: Boolean
)

data class ActivityImportRow(
    val id: Long,
    val importedAtBr: String,
    val fileName: String,
    val fileType: String,
    val recordCount: Int,
    val cashBalanceBrl: Double,
    val notes: String
)

data class ActivityReportData(
    val generatedAtMillis: Long,
    val generatedAtBrLabel: String,
    val generatedDateIso: String,
    val periodLabel: String,
    val periodRangeLabel: String,
    val portfolioLabel: String,
    val tickerFilter: String?,
    val config: ActivityReportConfig,
    val totalEquityBrl: Double,
    val totalInvestedBrl: Double,
    val cashBrl: Double,
    val hhiScore: Double,
    val hhiRiskLabel: String,
    val totalBoughtBrl: Double,
    val totalSoldBrl: Double,
    val totalContributionsBrl: Double,
    val netOperationsFlowBrl: Double,
    val receivedDividendsGrossBrl: Double,
    val receivedDividendsNetBrl: Double,
    val confirmedDividendsNetBrl: Double,
    val projectedDividendsNetBrl: Double,
    val operations: List<ActivityOperationRow>,
    val dividends: List<ActivityDividendRow>,
    val auditLogs: List<ActivityAuditRow>,
    val positions: List<ActivityPositionRow>,
    val imports: List<ActivityImportRow>
) {
    val totalActivityCount: Int
        get() = operations.size + dividends.size + auditLogs.size + imports.size
}

object ActivityReportBuilder {

    private val saoPauloTz: TimeZone = TimeZone.getTimeZone("America/Sao_Paulo")
    private val ptBrLocale: Locale = Locale("pt", "BR")

    fun build(
        state: InvestDashboardState,
        config: ActivityReportConfig = ActivityReportConfig(),
        referenceMillis: Long = System.currentTimeMillis()
    ): ActivityReportData {
        val todayCal = B3CalendarUtils.todaySaoPaulo(referenceMillis)
        val generatedDateIso = B3CalendarUtils.formatIso(todayCal)
        val generatedDateBr = B3CalendarUtils.formatBr(todayCal)
        val dateTimeFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", ptBrLocale).apply {
            timeZone = saoPauloTz
        }
        val generatedAtBrLabel = dateTimeFmt.format(Date(referenceMillis))

        val startCal: Calendar? = when (config.period) {
            ActivityReportPeriod.ALL -> null
            ActivityReportPeriod.CURRENT_YEAR -> B3CalendarUtils.calendarSaoPaulo(
                year = todayCal.get(Calendar.YEAR),
                monthZeroBased = Calendar.JANUARY,
                day = 1
            )
            else -> (todayCal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, -(config.period.daysBack ?: 90))
            }
        }
        val startMillis = startCal?.timeInMillis
        val endOfTodayMillis = (todayCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 1)
            add(Calendar.MILLISECOND, -1)
        }.timeInMillis

        val periodRangeLabel = if (startCal != null) {
            "${B3CalendarUtils.formatBr(startCal)} a $generatedDateBr"
        } else {
            "Histórico completo até $generatedDateBr"
        }

        val normalizedTicker = config.tickerFilter?.trim()?.uppercase(Locale.US)?.ifBlank { null }

        val activePositionsSource = if (config.portfolioType == PortfolioType.REAL) {
            state.realPositions
        } else {
            state.simPositions
        }
        val activeHhi = if (config.portfolioType == PortfolioType.REAL) {
            state.realHhi
        } else {
            state.simHhi
        }

        val filteredOps = if (config.includeOperations) {
            state.operations
                .filter { it.portfolioType == config.portfolioType.name }
                .filter { op -> normalizedTicker == null || op.ticker.equals(normalizedTicker, ignoreCase = true) }
                .filter { op -> isOperationWithinWindow(op, startMillis, endOfTodayMillis) }
                .map { op -> mapOperationRow(op) }
                .sortedWith(compareByDescending<ActivityOperationRow> { it.dateIso }.thenByDescending { it.id })
        } else {
            emptyList()
        }

        val jcpRate = state.preferences.jcpIrrfRatePercent.coerceIn(0.0, 50.0)
        val filteredDividends = if (config.includeDividends) {
            state.dividendEvents
                .filter { !it.isDeleted }
                .filter { ev -> normalizedTicker == null || ev.assetTicker.equals(normalizedTicker, ignoreCase = true) }
                .filter { ev -> isDividendWithinWindow(ev, startMillis, config.period) }
                .map { ev -> mapDividendRow(ev, jcpRate) }
                .sortedWith(compareByDescending<ActivityDividendRow> { it.paymentDateIso }.thenByDescending { it.id })
        } else {
            emptyList()
        }

        val filteredAuditLogs = if (config.includeAuditLogs) {
            state.financialAuditLogs
                .filter { log -> normalizedTicker == null || log.ticker.equals(normalizedTicker, ignoreCase = true) }
                .filter { log -> startMillis == null || log.changedAt >= startMillis }
                .map { log -> mapAuditRow(log, dateTimeFmt) }
                .sortedByDescending { it.changedAtMillis }
        } else {
            emptyList()
        }

        val filteredPositions = if (config.includePositions) {
            activePositionsSource
                .filter { pos -> normalizedTicker == null || pos.ticker.equals(normalizedTicker, ignoreCase = true) }
                .map { pos ->
                    ActivityPositionRow(
                        ticker = pos.ticker,
                        name = pos.name,
                        assetClassLabel = pos.assetClass.label,
                        quantity = pos.quantity,
                        averagePriceBrl = pos.averagePrice,
                        currentPriceBrl = if (pos.hasMarketPrice && pos.currentPrice > 0) pos.currentPrice else pos.averagePrice,
                        totalCostBrl = pos.totalCostBrl,
                        totalCurrentBrl = pos.totalCurrentBrl,
                        profitLossBrl = pos.profitLossBrl,
                        profitLossPercent = pos.profitLossPercent,
                        hasMarketPrice = pos.hasMarketPrice
                    )
                }
                .sortedByDescending { it.totalCurrentBrl }
        } else {
            emptyList()
        }

        val filteredImports = if (config.includeImports) {
            state.importHistory
                .filter { imp -> startMillis == null || imp.importedAt >= startMillis }
                .map { imp -> mapImportRow(imp, dateTimeFmt) }
                .sortedByDescending { it.id }
        } else {
            emptyList()
        }

        val totalBought = filteredOps
            .filter { it.operationType == OperationType.COMPRA }
            .sumOf { it.totalValueBrl }
        val totalSold = filteredOps
            .filter { it.operationType == OperationType.VENDA }
            .sumOf { it.totalValueBrl }
        val totalContributions = filteredOps
            .filter { it.operationType == OperationType.APORTE_CAIXA }
            .sumOf { it.totalValueBrl }

        val receivedDividendsGross = filteredDividends
            .filter { it.status == DividendStatus.RECEIVED }
            .sumOf { it.grossTotalBrl }
        val receivedDividendsNet = filteredDividends
            .filter { it.status == DividendStatus.RECEIVED }
            .sumOf { it.netTotalBrl }
        val confirmedDividendsNet = filteredDividends
            .filter { it.status == DividendStatus.CONFIRMED }
            .sumOf { it.netTotalBrl }
        val projectedDividendsNet = filteredDividends
            .filter { it.status == DividendStatus.PROJECTED }
            .sumOf { it.netTotalBrl }

        return ActivityReportData(
            generatedAtMillis = referenceMillis,
            generatedAtBrLabel = generatedAtBrLabel,
            generatedDateIso = generatedDateIso,
            periodLabel = config.period.label,
            periodRangeLabel = periodRangeLabel,
            portfolioLabel = config.portfolioType.label,
            tickerFilter = normalizedTicker,
            config = config,
            totalEquityBrl = activeHhi.totalEquityBrl,
            totalInvestedBrl = activeHhi.totalInvestedBrl,
            cashBrl = activeHhi.cashBrl,
            hhiScore = activeHhi.hhiScore,
            hhiRiskLabel = activeHhi.classification,
            totalBoughtBrl = totalBought,
            totalSoldBrl = totalSold,
            totalContributionsBrl = totalContributions,
            netOperationsFlowBrl = totalSold - totalBought,
            receivedDividendsGrossBrl = receivedDividendsGross,
            receivedDividendsNetBrl = receivedDividendsNet,
            confirmedDividendsNetBrl = confirmedDividendsNet,
            projectedDividendsNetBrl = projectedDividendsNet,
            operations = filteredOps,
            dividends = filteredDividends,
            auditLogs = filteredAuditLogs,
            positions = filteredPositions,
            imports = filteredImports
        )
    }

    private fun isOperationWithinWindow(
        op: PortfolioOperationEntity,
        startMillis: Long?,
        endOfTodayMillis: Long
    ): Boolean {
        if (startMillis == null) return true
        val parsedCal = B3CalendarUtils.parseFlexibleDateToCalendar(op.dateIso)
        val ts = parsedCal?.timeInMillis ?: op.createdAt
        return ts in startMillis..endOfTodayMillis
    }

    private fun isDividendWithinWindow(
        ev: DividendEventEntity,
        startMillis: Long?,
        period: ActivityReportPeriod
    ): Boolean {
        if (startMillis == null || period == ActivityReportPeriod.ALL) return true
        val rawDate = ev.paymentDateIso.ifBlank { ev.paymentDate }.ifBlank { ev.dataComDateIso }.ifBlank { ev.exDateIso }
        val parsedCal = B3CalendarUtils.parseFlexibleDateToCalendar(rawDate)
        val ts = parsedCal?.timeInMillis ?: ev.createdAt
        // Include future confirmed/projected events from startMillis onward so upcoming payments appear too
        return ts >= startMillis
    }

    private fun mapOperationRow(op: PortfolioOperationEntity): ActivityOperationRow {
        val parsedType = runCatching { OperationType.valueOf(op.operationType) }
            .getOrDefault(OperationType.COMPRA)
        val normalizedIso = B3CalendarUtils.normalizeToIso(op.dateIso).ifBlank { op.dateIso }
        val brDate = B3CalendarUtils.isoToBr(op.dateIso).ifBlank { op.dateIso }
        val total = if (op.totalValue > 0.0) op.totalValue else abs(op.quantity * op.unitPrice)
        return ActivityOperationRow(
            id = op.id,
            dateIso = normalizedIso,
            dateBr = brDate,
            ticker = op.ticker.uppercase(Locale.US),
            operationType = parsedType,
            quantity = op.quantity,
            unitPriceBrl = op.unitPrice,
            totalValueBrl = total,
            notes = op.notes.trim(),
            brokerAccount = op.brokerAccount.trim()
        )
    }

    private fun mapDividendRow(ev: DividendEventEntity, defaultJcpRate: Double): ActivityDividendRow {
        val status = runCatching { DividendStatus.valueOf(ev.status) }.getOrDefault(DividendStatus.RECEIVED)
        val eventType = runCatching { DividendEventType.valueOf(ev.eventType) }.getOrDefault(DividendEventType.DIVIDENDO)
        val rawPayment = ev.paymentDateIso.ifBlank { ev.paymentDate }
        val payIso = B3CalendarUtils.normalizeToIso(rawPayment).ifBlank { rawPayment }
        val payBr = B3CalendarUtils.isoToBr(rawPayment).ifBlank { "-" }
        val comBr = B3CalendarUtils.isoToBr(ev.dataComDateIso.ifBlank { ev.exDateIso.ifBlank { ev.exDate } }).ifBlank { "-" }

        val grossBrl = when {
            ev.grossTotalCents > 0L -> ev.grossTotalCents / 100.0
            ev.totalAmount > 0.0 -> ev.totalAmount
            else -> ev.unitAmount * ev.quantityReference
        }
        val netBrl = when {
            ev.netTotalCents > 0L -> ev.netTotalCents / 100.0
            eventType == DividendEventType.JCP -> {
                val rate = if (ev.irrfRatePercent > 0.0) ev.irrfRatePercent else defaultJcpRate
                val netCents = (grossBrl * (1.0 - rate / 100.0) * 100.0).roundToLong()
                netCents / 100.0
            }
            else -> grossBrl
        }

        return ActivityDividendRow(
            id = ev.id,
            paymentDateIso = payIso,
            paymentDateBr = payBr,
            dataComBr = comBr,
            ticker = ev.assetTicker.uppercase(Locale.US),
            eventTypeLabel = eventType.label,
            status = status,
            quantityReference = ev.quantityReference,
            unitAmountBrl = ev.unitAmount,
            grossTotalBrl = grossBrl,
            netTotalBrl = netBrl,
            source = ev.source.ifBlank { "Manual" },
            notes = ev.notes.trim()
        )
    }

    private fun mapAuditRow(
        log: FinancialAuditLogEntity,
        dateTimeFmt: SimpleDateFormat
    ): ActivityAuditRow {
        val transition = when {
            log.previousStatus.isNotBlank() && log.newStatus.isNotBlank() ->
                "${log.previousStatus} → ${log.newStatus}"
            log.newStatus.isNotBlank() -> log.newStatus
            log.previousStatus.isNotBlank() -> log.previousStatus
            else -> "-"
        }
        val summary = log.newSummary.ifBlank { log.previousSummary }.ifBlank { log.actionType }
        return ActivityAuditRow(
            id = log.id,
            changedAtMillis = log.changedAt,
            changedAtBr = dateTimeFmt.format(Date(log.changedAt)),
            entityType = log.entityType,
            actionType = log.actionType,
            ticker = log.ticker.ifBlank { "-" },
            statusTransition = transition,
            summary = summary,
            source = log.source.ifBlank { "Usuário" },
            reason = log.reason.trim()
        )
    }

    private fun mapImportRow(
        imp: ImportHistoryEntity,
        dateTimeFmt: SimpleDateFormat
    ): ActivityImportRow {
        return ActivityImportRow(
            id = imp.id,
            importedAtBr = dateTimeFmt.format(Date(imp.importedAt)),
            fileName = imp.fileName,
            fileType = imp.fileType,
            recordCount = imp.recordCount,
            cashBalanceBrl = imp.cashBalanceBrl,
            notes = imp.notes.trim()
        )
    }
}
