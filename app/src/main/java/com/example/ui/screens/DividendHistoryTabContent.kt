package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.FilterListOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AssetClass
import com.example.domain.model.DataComGroup
import com.example.domain.model.DividendDisplayEvent
import com.example.domain.model.DividendEventType
import com.example.domain.model.DividendFilterState
import com.example.domain.model.DividendHistoryEngine
import com.example.domain.model.DividendHistorySnapshot
import com.example.domain.model.DividendPeriodFilter
import com.example.domain.model.DividendSortColumn
import com.example.domain.model.DividendStatus
import com.example.ui.components.ThreeSeriesDividendChart
import com.example.ui.components.formatBrl
import com.example.ui.components.formatPct
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CancelledRed
import com.example.ui.theme.ConfirmedBlue
import com.example.ui.theme.DarkPremiumBorder
import com.example.ui.theme.DarkPremiumCard
import com.example.ui.theme.DarkPremiumCardSecondary
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.MonoValueStyle
import com.example.ui.theme.PremiumTextPrimary
import com.example.ui.theme.PremiumTextSecondary
import com.example.ui.theme.ProjectedAmber
import com.example.ui.theme.ReceivedGreen
import com.example.ui.theme.TechBluePrimary
import com.example.ui.theme.VioletAccent
import com.example.ui.viewmodel.DividendExplanationUiState
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.dividendHistoryTabItems(
    snapshot: DividendHistorySnapshot,
    filter: DividendFilterState,
    isSyncingDividends: Boolean,
    syncStatusMessage: String,
    auditCount: Int,
    onFilterChange: (DividendFilterState) -> Unit,
    onRefreshNow: () -> Unit,
    onOpenNewEvent: () -> Unit,
    onOpenAuditDialog: () -> Unit,
    onOpenRenameTicker: (String) -> Unit,
    onEditEvent: (DividendDisplayEvent) -> Unit,
    onTransitionStatus: (DividendDisplayEvent, DividendStatus) -> Unit,
    onRequestDeleteEvent: (DividendDisplayEvent) -> Unit,
    onRestoreEvent: (DividendDisplayEvent) -> Unit,
    onInspectDetails: (DividendDisplayEvent) -> Unit,
    onExportCsvResult: (String) -> Unit,
    showNetValues: Boolean = false,
    jcpIrrfRatePercent: Double = 15.0,
    explanationState: DividendExplanationUiState = DividendExplanationUiState.Idle,
    onToggleShowNet: (Boolean) -> Unit = {},
    onUpdateJcpIrrfRate: (Double) -> Unit = {},
    onScanUpcomingPrint: () -> Unit = {},
    onExplainSummary: () -> Unit = {},
    onDismissExplanation: () -> Unit = {}
) {
    // 1. Cabeçalho Dark Premium + Bruto/Líquido + IRRF JCP + Ler Print + Explicar (IA)
    item(key = "history_header_card") {
        val context = LocalContext.current
        val csvExporter = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/csv")
        ) { uri ->
            if (uri != null) {
                runCatching {
                    val csv = DividendHistoryEngine.exportFilteredCsv(snapshot.filteredEvents)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write("\uFEFF".toByteArray(Charsets.UTF_8))
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    onExportCsvResult("CSV exportado com ${snapshot.filteredEvents.size} registro(s).")
                }.onFailure { err ->
                    onExportCsvResult("Falha ao exportar CSV: ${err.localizedMessage ?: "erro"}")
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = DarkPremiumCard,
            border = BorderStroke(1.dp, DarkPremiumBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dividend_history_header")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Monitor de Dividendos",
                            style = MaterialTheme.typography.titleLarge,
                            color = PremiumTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Recebidos, confirmados e projetados com bruto/líquido (IR JCP) e elegibilidade por Data-Com.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PremiumTextSecondary
                        )
                    }
                    Button(
                        onClick = onRefreshNow,
                        enabled = !isSyncingDividends,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TechBluePrimary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_history_refresh_button")
                    ) {
                        if (isSyncingDividends) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Atualizar")
                    }
                }

                // Modo de exibição Bruto / Líquido + Alíquota configurável de IRRF para JCP
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = !showNetValues,
                        onClick = { onToggleShowNet(false) },
                        label = { Text("Bruto", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = TechBluePrimary.copy(alpha = 0.25f),
                            selectedLabelColor = ConfirmedBlue
                        ),
                        modifier = Modifier.testTag("dividend_toggle_gross")
                    )
                    FilterChip(
                        selected = showNetValues,
                        onClick = { onToggleShowNet(true) },
                        label = { Text("Líquido (pós-IR)", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EmeraldContainer,
                            selectedLabelColor = EmeraldPrimary
                        ),
                        modifier = Modifier.testTag("dividend_toggle_net")
                    )
                    Text(
                        text = "IR JCP:",
                        style = MaterialTheme.typography.labelSmall,
                        color = PremiumTextSecondary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    listOf(0.0, 15.0, 20.0).forEach { rate ->
                        FilterChip(
                            selected = kotlin.math.abs(jcpIrrfRatePercent - rate) < 0.05,
                            onClick = { onUpdateJcpIrrfRate(rate) },
                            label = { Text("${rate.toInt()}%", style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ProjectedAmber.copy(alpha = 0.22f),
                                selectedLabelColor = ProjectedAmber
                            ),
                            modifier = Modifier.testTag("dividend_jcp_irrf_${rate.toInt()}")
                        )
                    }
                }

                // Banner de status de rede / cache offline
                if (snapshot.lastDataUpdatedAtMillis > 0L) {
                    val ageHours = (System.currentTimeMillis() - snapshot.lastDataUpdatedAtMillis) / (60L * 60L * 1000L)
                    val stamp = formatUpdatedTimestamp(snapshot.lastDataUpdatedAtMillis)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (ageHours >= 12) ProjectedAmber.copy(alpha = 0.14f) else DarkPremiumCardSecondary,
                        border = BorderStroke(1.dp, if (ageHours >= 12) ProjectedAmber.copy(alpha = 0.45f) else DarkPremiumBorder)
                    ) {
                        Text(
                            text = if (ageHours >= 12) {
                                "Cache offline • Sem atualização desde $stamp"
                            } else {
                                "Atualizado em $stamp • Prioridade: Manual > Brapi > B3 > Yahoo"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ageHours >= 12) ProjectedAmber else PremiumTextSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                if (syncStatusMessage.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = DarkPremiumCardSecondary,
                        border = BorderStroke(1.dp, DarkPremiumBorder)
                    ) {
                        Text(
                            text = syncStatusMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = ConfirmedBlue,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenNewEvent,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ReceivedGreen,
                            contentColor = EmeraldOnPrimary
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_history_add_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Novo Provento")
                    }
                    OutlinedButton(
                        onClick = onScanUpcomingPrint,
                        border = BorderStroke(1.dp, ConfirmedBlue.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_history_scan_print_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = ConfirmedBlue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Ler Print (IA)", color = ConfirmedBlue)
                    }
                    OutlinedButton(
                        onClick = onExplainSummary,
                        enabled = explanationState !is DividendExplanationUiState.Loading,
                        border = BorderStroke(1.dp, VioletAccent.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_history_explain_button")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = VioletAccent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Explicar", color = VioletAccent)
                    }
                    OutlinedButton(
                        onClick = { csvExporter.launch("invest_ai_historico_proventos.csv") },
                        border = BorderStroke(1.dp, DarkPremiumBorder),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_history_export_csv_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = ConfirmedBlue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("CSV", color = PremiumTextPrimary)
                    }
                    OutlinedButton(
                        onClick = onOpenAuditDialog,
                        border = BorderStroke(1.dp, DarkPremiumBorder),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_history_audit_button")
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, tint = ProjectedAmber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Auditoria ($auditCount)", color = PremiumTextPrimary)
                    }
                }
            }
        }
    }

    if (explanationState !is DividendExplanationUiState.Idle) {
        item(key = "history_ai_explanation") {
            DividendAiExplanationCard(
                state = explanationState,
                onDismiss = onDismissExplanation
            )
        }
    }

    // 2. Filtros combináveis (Período, Classe, Grupo G1–G4, Status, Tipo, Ativo, Só minha carteira, Cancelados)
    item(key = "history_filters_card") {
        DividendHistoryFiltersCard(
            filter = filter,
            availableTickers = snapshot.allAvailableTickers,
            onFilterChange = onFilterChange
        )
    }

    // 3. Banner para edição rápida de ticker de ativos que possuem APENAS dividendos cadastrados
    if (snapshot.dividendOnlyTickers.isNotEmpty()) {
        item(key = "dividend_only_tickers_banner") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = DarkPremiumCardSecondary,
                border = BorderStroke(1.dp, ProjectedAmber.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dividend_only_tickers_banner")
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Ativos cadastrados apenas por dividendos — toque para corrigir o ticker",
                        style = MaterialTheme.typography.labelLarge,
                        color = ProjectedAmber,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        snapshot.dividendOnlyTickers.sorted().forEach { divOnlyTicker ->
                            OutlinedButton(
                                onClick = { onOpenRenameTicker(divOnlyTicker) },
                                border = BorderStroke(1.dp, ProjectedAmber.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("edit_dividend_only_ticker_$divOnlyTicker")
                            ) {
                                Text(divOnlyTicker, color = PremiumTextPrimary, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Editar ticker $divOnlyTicker",
                                    tint = ProjectedAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 4. 6 Cards KPI do Monitor (Recebido no mês, A receber confirmado, Projetado, Total do ano, YoC, DY preço atual)
    item(key = "history_kpi_grid") {
        val monthReceivedVal = if (showNetValues) snapshot.receivedThisMonthNetBrl else snapshot.receivedThisMonthGrossBrl
        val periodReceivedVal = if (showNetValues) snapshot.totalReceivedNetBrl else snapshot.totalReceivedBrl
        val confirmedVal = if (showNetValues) snapshot.confirmedPendingNetBrl else snapshot.confirmedPendingGrossBrl
        val projectedVal = if (showNetValues) snapshot.projectedNetBrl else snapshot.projectedGrossBrl
        val yearTotalVal = if (showNetValues) snapshot.yearTotalNetBrl else snapshot.yearTotalGrossBrl
        val modeSuffix = if (showNetValues) "líq." else "bruto"

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PremiumKpiCard(
                    title = "Recebido no Mês ($modeSuffix)",
                    value = formatBrl(monthReceivedVal),
                    subtitle = "Período: ${formatBrl(periodReceivedVal)} (${snapshot.receivedPaymentsCount})",
                    accent = ReceivedGreen,
                    icon = Icons.Default.Paid,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_total_received")
                )
                PremiumKpiCard(
                    title = "A Receber Confirmado",
                    value = formatBrl(confirmedVal),
                    subtitle = "${snapshot.confirmedPaymentsCount} evento(s) confirmado(s)",
                    accent = ConfirmedBlue,
                    icon = Icons.Default.EventAvailable,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_total_confirmed")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PremiumKpiCard(
                    title = "Projetado (Estimado)",
                    value = formatBrl(projectedVal),
                    subtitle = "${snapshot.projectedPaymentsCount} estimativa(s) futura(s)",
                    accent = ProjectedAmber,
                    icon = Icons.Default.Schedule,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_total_projected")
                )
                PremiumKpiCard(
                    title = "Total do Ano ($modeSuffix)",
                    value = formatBrl(yearTotalVal),
                    subtitle = "Média/mês: ${formatBrl(snapshot.monthlyAverageReceivedBrl)}",
                    accent = VioletAccent,
                    icon = Icons.Default.AccountBalance,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_year_total")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PremiumKpiCard(
                    title = "Yield on Cost (YoC)",
                    value = formatPct(snapshot.yieldOnCostPercent, false),
                    subtitle = "Proventos 12m ÷ custo médio",
                    accent = ReceivedGreen,
                    icon = Icons.Default.TrendingUp,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_yield_on_cost")
                )
                PremiumKpiCard(
                    title = "DY Preço Atual",
                    value = formatPct(snapshot.dyOnCurrentPricePercent, false),
                    subtitle = "Proventos 12m ÷ cotação atual",
                    accent = ElectricCyan,
                    icon = Icons.Default.Percent,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("kpi_dy_current_price")
                )
            }

            // Comparativo Projetado × Recebido + Sinalização de divergências (syncDivergenceNote)
            if (snapshot.divergencesCount > 0 || snapshot.totalProjectedBrl > 0.0) {
                val delta = snapshot.projectedVsReceivedDeltaBrl
                val deltaColor = when {
                    snapshot.divergencesCount > 0 -> ProjectedAmber
                    delta >= 0.0 -> ReceivedGreen
                    else -> CancelledRed
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DarkPremiumCardSecondary,
                    border = BorderStroke(1.dp, deltaColor.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dividend_projected_vs_received_card")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (snapshot.divergencesCount > 0) Icons.Default.WarningAmber else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = deltaColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val sign = if (delta >= 0) "+" else ""
                            Text(
                                text = "Projetado × Recebido: $sign${formatBrl(delta)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = PremiumTextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (snapshot.divergencesCount > 0) {
                                    "${snapshot.divergencesCount} evento(s) com divergência sinalizada (syncDivergenceNote)."
                                } else {
                                    "Sem divergências críticas entre valores projetados e efetivamente recebidos."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = deltaColor
                            )
                        }
                    }
                }
            }
        }
    }

    // 5. Gráfico de Evolução com 3 Séries Independentes
    item(key = "history_three_series_chart") {
        ThreeSeriesDividendChart(
            points = snapshot.monthlySeries,
            monthlyAverageReceivedBrl = snapshot.monthlyAverageReceivedBrl
        )
    }

    // 6. Barra de ordenação e cabeçalho do Detalhamento
    item(key = "history_table_header") {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = DarkPremiumCard,
            border = BorderStroke(1.dp, DarkPremiumBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Detalhamento dos Proventos (${snapshot.filteredEvents.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = PremiumTextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = { onFilterChange(filter.copy(sortAscending = !filter.sortAscending)) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Inverter ordem", tint = ConfirmedBlue, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (filter.sortAscending) "Crescente" else "Decrescente", color = ConfirmedBlue)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DividendSortColumn.entries.forEach { col ->
                        FilterChip(
                            selected = filter.sortColumn == col,
                            onClick = {
                                val nextAsc = if (filter.sortColumn == col) !filter.sortAscending else false
                                onFilterChange(filter.copy(sortColumn = col, sortAscending = nextAsc))
                            },
                            label = { Text(col.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TechBluePrimary.copy(alpha = 0.25f),
                                selectedLabelColor = ConfirmedBlue
                            ),
                            modifier = Modifier.testTag("dividend_sort_${col.name}")
                        )
                    }
                }
            }
        }
    }

    // 7. Lista / Tabela responsiva de eventos de proventos
    if (snapshot.filteredEvents.isEmpty()) {
        item(key = "history_empty_state") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = DarkPremiumCard,
                border = BorderStroke(1.dp, DarkPremiumBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Nenhum provento encontrado com os filtros atuais.",
                        style = MaterialTheme.typography.titleSmall,
                        color = PremiumTextPrimary
                    )
                    Text(
                        text = "Cadastre um provento manual, ajuste os filtros ou marque ativos recorrentes (cíclicos) na Carteira para gerar projeções futuras.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PremiumTextSecondary
                    )
                }
            }
        }
    } else {
        items(
            items = snapshot.filteredEvents,
            key = { ev -> "${ev.id}_${ev.assetTicker}_${ev.paymentDate}_${ev.status.name}" }
        ) { event ->
            DividendHistoryEventCard(
                event = event,
                showNetValues = showNetValues,
                onEdit = { onEditEvent(event) },
                onTransitionStatus = { target -> onTransitionStatus(event, target) },
                onRequestDelete = { onRequestDeleteEvent(event) },
                onRestore = { onRestoreEvent(event) },
                onInspectDetails = { onInspectDetails(event) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DividendHistoryFiltersCard(
    filter: DividendFilterState,
    availableTickers: List<String>,
    onFilterChange: (DividendFilterState) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DarkPremiumCard,
        border = BorderStroke(1.dp, DarkPremiumBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dividend_history_filters_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Filtros Combináveis",
                    style = MaterialTheme.typography.titleSmall,
                    color = PremiumTextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                if (!filter.isDefault) {
                    TextButton(
                        onClick = { onFilterChange(DividendFilterState()) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dividend_clear_filters_button")
                    ) {
                        Icon(Icons.Default.FilterListOff, contentDescription = null, tint = CancelledRed, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Limpar filtros", color = CancelledRed)
                    }
                }
            }

            OutlinedTextField(
                value = filter.searchQuery,
                onValueChange = { onFilterChange(filter.copy(searchQuery = it)) },
                label = { Text("Buscar por ticker, ativo ou observação") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = ConfirmedBlue) },
                trailingIcon = {
                    if (filter.searchQuery.isNotBlank()) {
                        IconButton(onClick = { onFilterChange(filter.copy(searchQuery = "")) }) {
                            Icon(Icons.Default.Close, contentDescription = "Limpar busca")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dividend_history_search_input")
            )

            // Período
            Text("Período", style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DividendPeriodFilter.entries.forEach { p ->
                    FilterChip(
                        selected = filter.period == p,
                        onClick = { onFilterChange(filter.copy(period = p)) },
                        label = { Text(p.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = TechBluePrimary.copy(alpha = 0.28f),
                            selectedLabelColor = ConfirmedBlue
                        ),
                        modifier = Modifier.testTag("dividend_period_${p.name}")
                    )
                }
            }

            if (filter.period == DividendPeriodFilter.CUSTOM) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = filter.customStartDate,
                        onValueChange = { onFilterChange(filter.copy(customStartDate = it)) },
                        label = { Text("Início (dd/MM/aaaa)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = filter.customEndDate,
                        onValueChange = { onFilterChange(filter.copy(customEndDate = it)) },
                        label = { Text("Fim (dd/MM/aaaa)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Status
            Text("Status", style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filter.selectedStatus == null,
                    onClick = { onFilterChange(filter.copy(selectedStatus = null)) },
                    label = { Text("Todos ativos", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("dividend_status_filter_ALL")
                )
                listOf(DividendStatus.RECEIVED, DividendStatus.CONFIRMED, DividendStatus.PROJECTED).forEach { st ->
                    val col = statusColor(st)
                    FilterChip(
                        selected = filter.selectedStatus == st,
                        onClick = {
                            onFilterChange(filter.copy(selectedStatus = if (filter.selectedStatus == st) null else st))
                        },
                        label = { Text(st.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = col.copy(alpha = 0.22f),
                            selectedLabelColor = col
                        ),
                        modifier = Modifier.testTag("dividend_status_filter_${st.name}")
                    )
                }
            }

            // Tipo de provento
            Text("Tipo de Provento", style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filter.selectedType == null,
                    onClick = { onFilterChange(filter.copy(selectedType = null)) },
                    label = { Text("Todos tipos", style = MaterialTheme.typography.labelSmall) }
                )
                DividendEventType.entries.forEach { tp ->
                    FilterChip(
                        selected = filter.selectedType == tp,
                        onClick = {
                            onFilterChange(filter.copy(selectedType = if (filter.selectedType == tp) null else tp))
                        },
                        label = { Text(tp.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            // Classe de ativo (Ação, FII, Fiagro, ETF)
            Text("Classe do Ativo", style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filter.selectedAssetClass == null,
                    onClick = { onFilterChange(filter.copy(selectedAssetClass = null)) },
                    label = { Text("Todas", style = MaterialTheme.typography.labelSmall) }
                )
                listOf(AssetClass.ACOES_BR, AssetClass.FII, AssetClass.FIAGRO, AssetClass.ETF).forEach { cls ->
                    FilterChip(
                        selected = filter.selectedAssetClass == cls,
                        onClick = {
                            onFilterChange(filter.copy(selectedAssetClass = if (filter.selectedAssetClass == cls) null else cls))
                        },
                        label = { Text(cls.shortLabel, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("dividend_class_filter_${cls.name}")
                    )
                }
            }

            // Grupo Data-Com (G1–G4 — somente ativos mensais)
            Text("Grupo Data-Com (G1–G4)", style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filter.selectedGroup == null,
                    onClick = { onFilterChange(filter.copy(selectedGroup = null)) },
                    label = { Text("Todos grupos", style = MaterialTheme.typography.labelSmall) }
                )
                DataComGroup.entries.forEach { grp ->
                    FilterChip(
                        selected = filter.selectedGroup == grp,
                        onClick = {
                            onFilterChange(filter.copy(selectedGroup = if (filter.selectedGroup == grp) null else grp))
                        },
                        label = { Text(grp.code, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EmeraldContainer,
                            selectedLabelColor = EmeraldPrimary
                        ),
                        modifier = Modifier.testTag("dividend_group_filter_${grp.code}")
                    )
                }
            }

            // Ativo (Ticker)
            if (availableTickers.isNotEmpty()) {
                Text("Ativo", style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = filter.selectedTicker == null,
                        onClick = { onFilterChange(filter.copy(selectedTicker = null)) },
                        label = { Text("Todos ativos", style = MaterialTheme.typography.labelSmall) }
                    )
                    availableTickers.forEach { tkr ->
                        FilterChip(
                            selected = filter.selectedTicker.equals(tkr, ignoreCase = true),
                            onClick = {
                                val next = if (filter.selectedTicker.equals(tkr, ignoreCase = true)) null else tkr
                                onFilterChange(filter.copy(selectedTicker = next))
                            },
                            label = { Text(tkr, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Só minha carteira",
                    style = MaterialTheme.typography.bodySmall,
                    color = PremiumTextPrimary
                )
                Switch(
                    checked = filter.onlyMyPortfolio,
                    onCheckedChange = { onFilterChange(filter.copy(onlyMyPortfolio = it)) },
                    modifier = Modifier.testTag("dividend_only_my_portfolio_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Mostrar proventos cancelados",
                    style = MaterialTheme.typography.bodySmall,
                    color = PremiumTextSecondary
                )
                Switch(
                    checked = filter.showCancelled,
                    onCheckedChange = { onFilterChange(filter.copy(showCancelled = it)) },
                    modifier = Modifier.testTag("dividend_show_cancelled_switch")
                )
            }
        }
    }
}

@Composable
private fun PremiumKpiCard(
    title: String,
    value: String,
    subtitle: String,
    accent: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = DarkPremiumCard,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.32f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = PremiumTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MonoValueStyle.copy(
                    fontSize = MaterialTheme.typography.titleMedium.fontSize,
                    fontWeight = FontWeight.Bold
                ),
                color = PremiumTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DividendHistoryEventCard(
    event: DividendDisplayEvent,
    showNetValues: Boolean,
    onEdit: () -> Unit,
    onTransitionStatus: (DividendStatus) -> Unit,
    onRequestDelete: () -> Unit,
    onRestore: () -> Unit,
    onInspectDetails: () -> Unit
) {
    val accent = statusColor(event.status)
    val primaryTotal = if (showNetValues) event.netTotalBrl else event.grossTotalBrl
    val updatedStr = formatUpdatedTimestamp(event.sourceUpdatedAtMillis)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = DarkPremiumCard,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onInspectDetails() }
            .testTag("dividend_event_card_${event.assetTicker}_${event.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = event.assetTicker,
                            style = MaterialTheme.typography.titleMedium,
                            color = PremiumTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = accent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = event.status.badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        if (event.estimated || event.status == DividendStatus.PROJECTED) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = ProjectedAmber.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, ProjectedAmber.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "Estimado",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ProjectedAmber,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        event.dataComGroup?.let { grp ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = EmeraldContainer
                            ) {
                                Text(
                                    text = grp.code,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (!event.isAssetInPortfolio) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = ProjectedAmber.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "Só dividendo",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ProjectedAmber,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = buildString {
                            append(event.eventType.label)
                            append(" • ")
                            append(event.source)
                            if (updatedStr.isNotBlank()) append(" • Atualizado $updatedStr")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = PremiumTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatBrl(primaryTotal),
                        style = MonoValueStyle.copy(fontWeight = FontWeight.Bold),
                        color = accent
                    )
                    if (event.eventType == DividendEventType.JCP && event.irrfRatePercent > 0.0) {
                        val altLabel = if (showNetValues) {
                            "Bruto ${formatBrl(event.grossTotalBrl)} • IR ${"%.0f".format(event.irrfRatePercent)}%"
                        } else {
                            "Líq. ${formatBrl(event.netTotalBrl)} (IR ${"%.0f".format(event.irrfRatePercent)}%)"
                        }
                        Text(
                            text = altLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = ProjectedAmber
                        )
                    }
                    Text(
                        text = "Pgto ${event.paymentDate}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PremiumTextPrimary
                    )
                }
            }

            // Datas-chave (Data-Com, Data-Ex) + Quantidade elegível × Valor/Cota + Yield do evento
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Com: ${event.dataComDate.ifBlank { event.exDate.ifBlank { "—" } }} • Ex: ${event.exDate.ifBlank { "—" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = PremiumTextSecondary
                )
                if (event.eventYieldPercent > 0.0) {
                    Text(
                        text = "Yield ${formatPct(event.eventYieldPercent, false)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberGold,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Text(
                text = "Elegível: ${String.format(Locale("pt", "BR"), "%.2f", event.quantityReference)} unid. × ${formatBrl(event.unitAmount)}",
                style = MaterialTheme.typography.labelSmall,
                color = PremiumTextSecondary
            )

            if (event.syncDivergenceNote.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ProjectedAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, ProjectedAmber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = ProjectedAmber, modifier = Modifier.size(16.dp))
                        Text(event.syncDivergenceNote, style = MaterialTheme.typography.labelSmall, color = ProjectedAmber)
                    }
                }
            }

            // Ações de transição de status + Editar + Excluir + Detalhes
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (event.status) {
                    DividendStatus.PROJECTED -> {
                        OutlinedButton(
                            onClick = { onTransitionStatus(DividendStatus.CONFIRMED) },
                            border = BorderStroke(1.dp, ConfirmedBlue.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("action_confirm_dividend_${event.id}")
                        ) {
                            Text("Confirmar", color = ConfirmedBlue, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { onTransitionStatus(DividendStatus.RECEIVED) },
                            border = BorderStroke(1.dp, ReceivedGreen.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("action_receive_dividend_${event.id}")
                        ) {
                            Text("Marcar Recebido", color = ReceivedGreen, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    DividendStatus.CONFIRMED -> {
                        OutlinedButton(
                            onClick = { onTransitionStatus(DividendStatus.RECEIVED) },
                            border = BorderStroke(1.dp, ReceivedGreen.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("action_receive_dividend_${event.id}")
                        ) {
                            Text("Marcar Recebido", color = ReceivedGreen, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    DividendStatus.CANCELLED -> {
                        OutlinedButton(
                            onClick = onRestore,
                            border = BorderStroke(1.dp, ReceivedGreen.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("action_restore_dividend_${event.id}")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null, tint = ReceivedGreen, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restaurar", color = ReceivedGreen, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    DividendStatus.RECEIVED -> Unit
                }

                OutlinedButton(
                    onClick = onEdit,
                    border = BorderStroke(1.dp, DarkPremiumBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("action_edit_dividend_${event.id}")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Editar provento ${event.assetTicker}", tint = ConfirmedBlue, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Editar", color = PremiumTextPrimary, style = MaterialTheme.typography.labelMedium)
                }

                if (!event.isAutoGeneratedProjection) {
                    IconButton(
                        onClick = onRequestDelete,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("action_delete_dividend_${event.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Excluir provento ${event.assetTicker}",
                            tint = CancelledRed
                        )
                    }
                } else {
                    TextButton(
                        onClick = { onTransitionStatus(DividendStatus.CANCELLED) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Ignorar", color = PremiumTextSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                }

                IconButton(
                    onClick = onInspectDetails,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "Ver detalhes de ${event.assetTicker}",
                        tint = PremiumTextSecondary
                    )
                }
            }
        }
    }
}
