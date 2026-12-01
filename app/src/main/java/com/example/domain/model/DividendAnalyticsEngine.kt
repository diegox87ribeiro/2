package com.example.domain.model

import com.example.data.local.DividendEventEntity
import com.example.data.local.PortfolioOperationEntity
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class DividendFrequency(val label: String, val stepMonths: Int) {
    MENSAL("Mensal", 1),
    TRIMESTRAL("Trimestral", 3),
    SEMESTRAL("Semestral", 6),
    ANUAL("Anual", 12)
}

enum class ProjectionConfidence(val code: String, val label: String) {
    ALTA("ALTA", "Alta"),
    MEDIA("MEDIA", "Média"),
    BAIXA("BAIXA", "Baixa");

    companion object {
        fun fromCode(raw: String): ProjectionConfidence? {
            return entries.firstOrNull { it.code.equals(raw.trim(), ignoreCase = true) }
        }
    }
}

data class GrossNetAmounts(
    val grossCents: Long,
    val irrfCents: Long,
    val netCents: Long,
    val appliedIrrfRatePercent: Double
) {
    val grossBrl: Double get() = grossCents / 100.0
    val irrfBrl: Double get() = irrfCents / 100.0
    val netBrl: Double get() = netCents / 100.0
}

data class RotationWindowInfo(
    val buyUntilDateIso: String,
    val buyUntilDateBr: String,
    val sellFromDateIso: String,
    val sellFromDateBr: String,
    val paymentDateIso: String,
    val paymentDateBr: String,
    val eventYieldPercent: Double,
    val daysUntilDataCom: Int?,
    val daysUntilPayment: Int?
)

data class DividendRadarProfile(
    val ticker: String,
    val assetClass: AssetClass,
    val frequency: DividendFrequency,
    val typicalDataComDay: Int,
    val dataComGroup: DataComGroup?,
    val medianPaymentLagDays: Int,
    val expectedUnitAmountBrl: Double,
    val expectedUnitCents: Long,
    val confidence: ProjectionConfidence,
    val coefficientOfVariation: Double,
    val historyMonthsSpan: Int,
    val sampleCount: Int,
    val eligibleQuantity: Double,
    val nextProjectedEvents: List<RadarProjectedEvent>
)

data class RadarProjectedEvent(
    val ticker: String,
    val eventType: DividendEventType,
    val dataComDateIso: String,
    val exDateIso: String,
    val paymentDateIso: String,
    val unitAmountBrl: Double,
    val eligibleQuantity: Double,
    val amounts: GrossNetAmounts,
    val confidence: ProjectionConfidence,
    val frequency: DividendFrequency,
    val dedupKey: String,
    val cycleKey: String
)

/**
 * Motor determinístico de proventos (100% matemático via BigDecimal/centavos, fuso America/Sao_Paulo, ZERO IA).
 * Calcula:
 * - Quantidade elegível no fechamento da Data-Com (compras posteriores só contam no próximo evento)
 * - Valores Bruto e Líquido com IRRF configurável para JCP
 * - Janela de rotação por evento (comprar até Data-Com, vender a partir da Data-Ex, yield e dias até pgto)
 * - Radar Estatístico de Projeção para ativos com 12+ meses de histórico
 */
object DividendAnalyticsEngine {

    private val HUNDRED = BigDecimal("100")

    fun brlToCents(value: Double): Long {
        if (!value.isFinite() || value <= 0.0) return 0L
        return BigDecimal.valueOf(value)
            .multiply(HUNDRED)
            .setScale(0, RoundingMode.HALF_UP)
            .toLong()
    }

    fun centsToBrl(cents: Long): Double = cents / 100.0

    /**
     * Calcula Bruto, IRRF na fonte (somente JCP) e Líquido em centavos exatos com BigDecimal.
     */
    fun computeGrossAndNetCents(
        eventType: DividendEventType,
        unitAmount: Double,
        quantity: Double,
        explicitGrossTotalBrl: Double? = null,
        jcpIrrfRatePercent: Double = 15.0
    ): GrossNetAmounts {
        val grossBd = when {
            explicitGrossTotalBrl != null && explicitGrossTotalBrl > 0.0 ->
                BigDecimal.valueOf(explicitGrossTotalBrl)
            unitAmount > 0.0 && quantity > 0.0 ->
                BigDecimal.valueOf(unitAmount).multiply(BigDecimal.valueOf(quantity))
            else -> BigDecimal.ZERO
        }.max(BigDecimal.ZERO)

        val grossCents = grossBd.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).toLong()
        val appliedRate = if (eventType == DividendEventType.JCP) {
            jcpIrrfRatePercent.coerceIn(0.0, 35.0)
        } else {
            0.0
        }

        val irrfCents = if (appliedRate > 0.0 && grossCents > 0L) {
            BigDecimal.valueOf(grossCents)
                .multiply(BigDecimal.valueOf(appliedRate))
                .divide(HUNDRED, 0, RoundingMode.HALF_UP)
                .toLong()
                .coerceIn(0L, grossCents)
        } else {
            0L
        }

        return GrossNetAmounts(
            grossCents = grossCents,
            irrfCents = irrfCents,
            netCents = (grossCents - irrfCents).coerceAtLeast(0L),
            appliedIrrfRatePercent = appliedRate
        )
    }

    /**
     * Quantidade elegível = cotas/ações em carteira no fechamento do dia da Data-Com.
     * Compras realizadas estritamente após a Data-Com não entram neste evento (apenas no próximo).
     * Se o ativo não possuir operações de COMPRA/VENDA registradas (ex.: importação de saldo inicial),
     * utiliza `fallbackPositionQuantity`.
     */
    fun computeEligibleQuantityAtDataCom(
        ticker: String,
        dataComDateRaw: String,
        operations: List<PortfolioOperationEntity>,
        fallbackPositionQuantity: Double
    ): Double {
        val normTicker = ticker.trim().uppercase(Locale.ROOT)
        val dataComIso = B3CalendarUtils.normalizeToIso(dataComDateRaw)
        if (normTicker.isBlank() || dataComIso.isBlank()) {
            return fallbackPositionQuantity.coerceAtLeast(0.0)
        }

        val tradeOps = operations
            .filter { op ->
                op.ticker.trim().uppercase(Locale.ROOT) == normTicker &&
                    op.portfolioType.equals(PortfolioType.REAL.name, ignoreCase = true) &&
                    (op.operationType.equals(OperationType.COMPRA.name, ignoreCase = true) ||
                        op.operationType.equals(OperationType.VENDA.name, ignoreCase = true)) &&
                    op.quantity > 0.0
            }
            .mapNotNull { op ->
                val opIso = B3CalendarUtils.normalizeToIso(op.dateIso)
                if (opIso.isBlank()) null else opIso to op
            }
            .sortedWith(compareBy<Pair<String, PortfolioOperationEntity>> { it.first }.thenBy { it.second.createdAt }.thenBy { it.second.id })

        if (tradeOps.isEmpty()) {
            return fallbackPositionQuantity.coerceAtLeast(0.0)
        }

        var qtyBd = BigDecimal.ZERO
        for ((opIso, op) in tradeOps) {
            // Apenas operações até o fechamento do dia da Data-Com (<= dataComIso) são elegíveis
            if (opIso > dataComIso) continue
            val delta = BigDecimal.valueOf(op.quantity)
            qtyBd = if (op.operationType.equals(OperationType.COMPRA.name, ignoreCase = true)) {
                qtyBd.add(delta)
            } else {
                qtyBd.subtract(delta).max(BigDecimal.ZERO)
            }
        }
        return qtyBd.setScale(6, RoundingMode.HALF_UP).toDouble().coerceAtLeast(0.0)
    }

    /**
     * Resolve Data-Com (ISO), Data-Ex (ISO) e Janela de Rotação para um evento.
     */
    fun computeRotationWindow(
        dataComDateRaw: String,
        exDateRaw: String,
        paymentDateRaw: String,
        unitAmount: Double,
        currentPriceBrl: Double,
        referenceMillis: Long = System.currentTimeMillis()
    ): RotationWindowInfo {
        val parsedCom = B3CalendarUtils.parseFlexibleDateToCalendar(dataComDateRaw)
        val parsedEx = B3CalendarUtils.parseFlexibleDateToCalendar(exDateRaw)
        val parsedPay = B3CalendarUtils.parseFlexibleDateToCalendar(paymentDateRaw)

        val resolvedCom = parsedCom ?: parsedEx?.let { B3CalendarUtils.previousB3BusinessDayBefore(it) }
        val resolvedEx = parsedEx ?: resolvedCom?.let { B3CalendarUtils.nextB3BusinessDayAfter(it) }

        val comIso = resolvedCom?.let(B3CalendarUtils::formatIso).orEmpty()
        val exIso = resolvedEx?.let(B3CalendarUtils::formatIso).orEmpty()
        val payIso = parsedPay?.let(B3CalendarUtils::formatIso).orEmpty()

        val todayIso = B3CalendarUtils.todayIsoSaoPaulo(referenceMillis)
        val daysToCom = if (comIso.isNotBlank()) B3CalendarUtils.daysBetweenIso(todayIso, comIso) else null
        val daysToPay = if (payIso.isNotBlank()) B3CalendarUtils.daysBetweenIso(todayIso, payIso) else null

        val yieldPct = if (unitAmount > 0.0 && currentPriceBrl > 0.0) {
            BigDecimal.valueOf(unitAmount)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(currentPriceBrl), 4, RoundingMode.HALF_UP)
                .toDouble()
        } else {
            0.0
        }

        return RotationWindowInfo(
            buyUntilDateIso = comIso,
            buyUntilDateBr = resolvedCom?.let(B3CalendarUtils::formatBr).orEmpty(),
            sellFromDateIso = exIso,
            sellFromDateBr = resolvedEx?.let(B3CalendarUtils::formatBr).orEmpty(),
            paymentDateIso = payIso,
            paymentDateBr = parsedPay?.let(B3CalendarUtils::formatBr).orEmpty(),
            eventYieldPercent = yieldPct,
            daysUntilDataCom = daysToCom,
            daysUntilPayment = daysToPay
        )
    }

    fun buildCycleKey(ticker: String, year: Int, monthOneBased: Int): String {
        return "${ticker.trim().uppercase(Locale.ROOT)}|${String.format(Locale.US, "%04d-%02d", year, monthOneBased)}"
    }

    fun buildRadarDedupKey(ticker: String, year: Int, monthOneBased: Int): String {
        return "${ticker.trim().uppercase(Locale.ROOT)}|RADAR|${String.format(Locale.US, "%04d-%02d", year, monthOneBased)}"
    }
}

/**
 * Radar Estatístico de Projeção (100% determinístico — sem IA nos números).
 * Exige 12+ meses de histórico real de proventos por ativo para inferir frequência,
 * dia típico de Data-Com (→ grupo G1–G4 apenas para mensais), defasagem até pagamento,
 * valor esperado pela mediana dos últimos N pagamentos e confiança (Alta/Média/Baixa).
 */
object DividendProjectionRadar {

    private data class HistoricalPoint(
        val paymentIso: String,
        val paymentCal: Calendar,
        val dataComCal: Calendar?,
        val unitAmount: Double,
        val eventType: DividendEventType
    )

    fun analyzeAndGenerateProjections(
        events: List<DividendEventEntity>,
        realPositions: List<PortfolioItemView>,
        operations: List<PortfolioOperationEntity>,
        jcpIrrfRatePercent: Double = 15.0,
        referenceMillis: Long = System.currentTimeMillis(),
        horizonMonths: Int = 3,
        medianWindowSize: Int = 6
    ): List<DividendRadarProfile> {
        val today = B3CalendarUtils.todaySaoPaulo(referenceMillis)
        val positionsByTicker = realPositions
            .filter { it.quantity > 0.0 && it.ticker.isNotBlank() && !it.ticker.equals("CAIXA", ignoreCase = true) }
            .groupBy { it.ticker.trim().uppercase(Locale.ROOT) }

        val activeEvents = events.filter { !it.isDeleted }
        val realHistoryByTicker = activeEvents
            .filter { ev ->
                val status = DividendStatus.fromCode(ev.status)
                (status == DividendStatus.RECEIVED || status == DividendStatus.CONFIRMED) &&
                    !ev.isAutoGeneratedProjection &&
                    !ev.estimated
            }
            .groupBy { it.assetTicker.trim().uppercase(Locale.ROOT) }

        // Índices de ciclos já cobertos por eventos reais (CONFIRMADO ou RECEBIDO) para nunca duplicar
        val coveredRealCycles = activeEvents
            .filter { ev ->
                val st = DividendStatus.fromCode(ev.status)
                st == DividendStatus.RECEIVED || st == DividendStatus.CONFIRMED
            }
            .mapNotNull { ev ->
                val cal = B3CalendarUtils.parseFlexibleDateToCalendar(ev.paymentDateIso.ifBlank { ev.paymentDate })
                    ?: return@mapNotNull null
                DividendAnalyticsEngine.buildCycleKey(
                    ev.assetTicker,
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH) + 1
                )
            }
            .toSet()

        val profiles = mutableListOf<DividendRadarProfile>()

        for ((ticker, rawList) in realHistoryByTicker) {
            val points = rawList.mapNotNull { ev ->
                val payCal = B3CalendarUtils.parseFlexibleDateToCalendar(ev.paymentDateIso.ifBlank { ev.paymentDate })
                    ?: return@mapNotNull null
                val unit = when {
                    ev.unitAmount > 0.0 -> ev.unitAmount
                    ev.totalAmount > 0.0 && ev.quantityReference > 0.0 -> ev.totalAmount / ev.quantityReference
                    else -> 0.0
                }
                if (unit <= 0.0) return@mapNotNull null
                val comCal = B3CalendarUtils.parseFlexibleDateToCalendar(ev.dataComDateIso)
                    ?: B3CalendarUtils.parseFlexibleDateToCalendar(ev.exDateIso.ifBlank { ev.exDate })
                        ?.let { B3CalendarUtils.previousB3BusinessDayBefore(it) }
                HistoricalPoint(
                    paymentIso = B3CalendarUtils.formatIso(payCal),
                    paymentCal = payCal,
                    dataComCal = comCal,
                    unitAmount = unit,
                    eventType = DividendEventType.fromCode(ev.eventType)
                )
            }.sortedBy { it.paymentIso }

            if (points.size < 2) continue

            val firstIso = points.first().paymentIso
            val lastIso = points.last().paymentIso
            val spanDays = B3CalendarUtils.daysBetweenIso(firstIso, lastIso) ?: 0
            val distinctMonths = points.map { it.paymentIso.take(7) }.distinct().size
            // Exige 12+ meses de histórico (tolerância de ~11 meses de calendário = >= 330 dias ou >= 12 meses distintos)
            if (spanDays < 330 && distinctMonths < 12) continue

            val spanMonths = ((spanDays / 30.4375).roundToInt()).coerceAtLeast(distinctMonths)

            // Intervalos entre pagamentos consecutivos (filtrando múltiplos no mesmo mês)
            val monthlyDeduplicated = points
                .groupBy { it.paymentIso.take(7) }
                .values
                .map { monthPts ->
                    val sumUnit = monthPts.sumOf { it.unitAmount }
                    monthPts.last().copy(unitAmount = sumUnit)
                }
                .sortedBy { it.paymentIso }

            val intervalsDays = monthlyDeduplicated.zipWithNext { a, b ->
                B3CalendarUtils.daysBetweenIso(a.paymentIso, b.paymentIso) ?: 30
            }.filter { it > 0 }

            val medianInterval = if (intervalsDays.isNotEmpty()) medianDouble(intervalsDays.map { it.toDouble() }) else 30.0
            val frequency = when {
                medianInterval <= 42.0 && distinctMonths >= 9 -> DividendFrequency.MENSAL
                medianInterval <= 125.0 -> DividendFrequency.TRIMESTRAL
                medianInterval <= 240.0 -> DividendFrequency.SEMESTRAL
                else -> DividendFrequency.ANUAL
            }

            // Valor esperado por cota = mediana dos últimos N pagamentos
            val recentUnits = monthlyDeduplicated.takeLast(medianWindowSize.coerceAtLeast(2)).map { it.unitAmount }
            val expectedUnitBd = BigDecimal.valueOf(medianDouble(recentUnits)).setScale(4, RoundingMode.HALF_UP)
            val expectedUnit = expectedUnitBd.toDouble()
            val expectedUnitCents = DividendAnalyticsEngine.brlToCents(expectedUnit)

            // Confiança estatística baseada no coeficiente de variação (desvio padrão / média)
            val cv = coefficientOfVariation(recentUnits)
            val confidence = when {
                recentUnits.size >= 6 && cv <= 0.15 -> ProjectionConfidence.ALTA
                recentUnits.size >= 4 && cv <= 0.35 -> ProjectionConfidence.MEDIA
                else -> ProjectionConfidence.BAIXA
            }

            // Dia típico da Data-Com e defasagem mediana até o pagamento
            val lots = positionsByTicker[ticker].orEmpty()
            val fallbackDataComDay = lots.firstOrNull()?.dataComDay
            val comDays = points.mapNotNull { it.dataComCal?.get(Calendar.DAY_OF_MONTH)?.toDouble() }
            val typicalDataComDay = when {
                comDays.isNotEmpty() -> medianDouble(comDays).roundToInt().coerceIn(1, 31)
                fallbackDataComDay != null && fallbackDataComDay in 1..31 -> fallbackDataComDay
                else -> {
                    val payDays = points.map { it.paymentCal.get(Calendar.DAY_OF_MONTH).toDouble() }
                    (medianDouble(payDays).roundToInt() - 10).let { d -> if (d <= 0) d + 30 else d }.coerceIn(1, 31)
                }
            }

            val lags = points.mapNotNull { pt ->
                val com = pt.dataComCal ?: return@mapNotNull null
                B3CalendarUtils.daysBetweenIso(B3CalendarUtils.formatIso(com), pt.paymentIso)
                    ?.takeIf { it in 1..90 }
                    ?.toDouble()
            }
            val medianLagDays = if (lags.isNotEmpty()) {
                medianDouble(lags).roundToInt().coerceIn(1, 60)
            } else {
                10
            }

            // Regra estrita: classificação de grupo G1–G4 SOMENTE quando o ativo paga dividendo mensalmente
            val resolvedGroup = DataComGroup.fromDay(typicalDataComDay, isCyclical = frequency == DividendFrequency.MENSAL)

            val assetClass = lots.firstOrNull()?.assetClass ?: inferAssetClassFromType(points.last().eventType)
            val dominantType = points.groupingBy { it.eventType }.eachCount().maxByOrNull { it.value }?.key
                ?: DividendEventType.infer(assetClass, "")

            val currentPosQty = lots.sumOf { it.quantity }
            val nextEvents = mutableListOf<RadarProjectedEvent>()

            // Gera próximos eventos projetados respeitando frequência e calendário B3
            val lastPayCal = monthlyDeduplicated.last().paymentCal
            val stepMonths = frequency.stepMonths
            val cyclesToGenerate = when (frequency) {
                DividendFrequency.MENSAL -> horizonMonths.coerceIn(1, 6)
                DividendFrequency.TRIMESTRAL -> 2
                DividendFrequency.SEMESTRAL -> 2
                DividendFrequency.ANUAL -> 1
            }

            var anchorCal = (lastPayCal.clone() as Calendar)
            var generated = 0
            var guard = 0
            while (generated < cyclesToGenerate && guard < 24) {
                guard++
                anchorCal = (anchorCal.clone() as Calendar).apply {
                    set(Calendar.DAY_OF_MONTH, 1)
                    add(Calendar.MONTH, stepMonths)
                }
                val rawCom = B3CalendarUtils.calendarSaoPaulo(
                    year = anchorCal.get(Calendar.YEAR),
                    monthZeroBased = anchorCal.get(Calendar.MONTH),
                    day = typicalDataComDay
                )
                val adjustedCom = B3CalendarUtils.adjustToPreviousOrSameB3BusinessDay(rawCom)
                val adjustedEx = B3CalendarUtils.nextB3BusinessDayAfter(adjustedCom)
                val rawPay = (adjustedCom.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, medianLagDays)
                }
                val adjustedPay = B3CalendarUtils.adjustToNextOrSameB3BusinessDay(rawPay)

                // Só projeta ciclos cujo pagamento seja hoje ou futuro
                if (adjustedPay.before(today)) continue

                val payYear = adjustedPay.get(Calendar.YEAR)
                val payMonth = adjustedPay.get(Calendar.MONTH) + 1
                val cycleKey = DividendAnalyticsEngine.buildCycleKey(ticker, payYear, payMonth)
                val comIso = B3CalendarUtils.formatIso(adjustedCom)
                val exIso = B3CalendarUtils.formatIso(adjustedEx)
                val payIso = B3CalendarUtils.formatIso(adjustedPay)

                // Se já existe evento REAL (Confirmado ou Recebido) no ciclo, substitui sem duplicar
                if (cycleKey !in coveredRealCycles) {
                    val eligibleQty = DividendAnalyticsEngine.computeEligibleQuantityAtDataCom(
                        ticker = ticker,
                        dataComDateRaw = comIso,
                        operations = operations,
                        fallbackPositionQuantity = currentPosQty
                    )
                    if (eligibleQty > 0.0) {
                        val amounts = DividendAnalyticsEngine.computeGrossAndNetCents(
                            eventType = dominantType,
                            unitAmount = expectedUnit,
                            quantity = eligibleQty,
                            jcpIrrfRatePercent = jcpIrrfRatePercent
                        )
                        nextEvents.add(
                            RadarProjectedEvent(
                                ticker = ticker,
                                eventType = dominantType,
                                dataComDateIso = comIso,
                                exDateIso = exIso,
                                paymentDateIso = payIso,
                                unitAmountBrl = expectedUnit,
                                eligibleQuantity = eligibleQty,
                                amounts = amounts,
                                confidence = confidence,
                                frequency = frequency,
                                dedupKey = DividendAnalyticsEngine.buildRadarDedupKey(ticker, payYear, payMonth),
                                cycleKey = cycleKey
                            )
                        )
                    }
                }
                generated++
            }

            profiles.add(
                DividendRadarProfile(
                    ticker = ticker,
                    assetClass = assetClass,
                    frequency = frequency,
                    typicalDataComDay = typicalDataComDay,
                    dataComGroup = resolvedGroup,
                    medianPaymentLagDays = medianLagDays,
                    expectedUnitAmountBrl = expectedUnit,
                    expectedUnitCents = expectedUnitCents,
                    confidence = confidence,
                    coefficientOfVariation = cv,
                    historyMonthsSpan = spanMonths,
                    sampleCount = points.size,
                    eligibleQuantity = currentPosQty,
                    nextProjectedEvents = nextEvents
                )
            )
        }

        return profiles.sortedWith(
            compareBy<DividendRadarProfile> { it.confidence.ordinal }
                .thenByDescending { it.expectedUnitAmountBrl * it.eligibleQuantity }
                .thenBy { it.ticker }
        )
    }

    internal fun medianDouble(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        } else {
            sorted[mid]
        }
    }

    internal fun coefficientOfVariation(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        if (abs(mean) < 1e-9) return 1.0
        val variance = values.sumOf { v -> val d = v - mean; d * d } / values.size
        return sqrt(variance) / abs(mean)
    }

    private fun inferAssetClassFromType(type: DividendEventType): AssetClass {
        return when (type) {
            DividendEventType.RENDIMENTO_FII -> AssetClass.FII
            DividendEventType.RENDIMENTO_FIAGRO -> AssetClass.FIAGRO
            else -> AssetClass.ACOES_BR
        }
    }
}
