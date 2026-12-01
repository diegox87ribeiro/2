package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.LiveMarketDataRepository
import com.example.data.repository.UpcomingDividendDraft
import com.example.data.repository.UpcomingDividendRecognitionResult
import com.example.domain.model.B3CalendarUtils
import com.example.domain.model.DividendDisplayEvent
import com.example.domain.model.DividendEventType
import com.example.domain.model.DividendMonitorCalculator
import com.example.domain.model.DividendRadarProfile
import com.example.domain.model.DividendStatus
import com.example.domain.model.ProjectionConfidence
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class AgendaViewMode(val label: String) {
    CALENDAR("Calendário"),
    LIST("Lista")
}

enum class AgendaHorizonFilter(val label: String) {
    NEXT_7D("Próximos 7 dias"),
    NEXT_30D("Próximos 30 dias"),
    MONTH("Mês selecionado")
}

private fun agendaStatusColor(status: DividendStatus): Color = when (status) {
    DividendStatus.RECEIVED -> ReceivedGreen
    DividendStatus.CONFIRMED -> ConfirmedBlue
    DividendStatus.PROJECTED -> ProjectedAmber
    DividendStatus.CANCELLED -> CancelledRed
}

fun formatUpdatedTimestamp(millis: Long): String {
    if (millis <= 0L) return ""
    val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).apply {
        timeZone = TimeZone.getTimeZone("America/Sao_Paulo")
    }
    return fmt.format(Date(millis))
}

/**
 * ETAPA 3 — Agenda de Dividendos (Visão Calendário mensal e Lista + Janela de Rotação + Próximos 7/30 dias).
 */
@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.dividendAgendaTabItems(
    events: List<DividendDisplayEvent>,
    viewMode: AgendaViewMode,
    horizon: AgendaHorizonFilter,
    calendarYear: Int,
    calendarMonthZeroBased: Int,
    selectedDayOfMonth: Int?,
    showNetValues: Boolean,
    lastDataUpdatedAtMillis: Long,
    onViewModeChange: (AgendaViewMode) -> Unit,
    onHorizonChange: (AgendaHorizonFilter) -> Unit,
    onShiftMonth: (Int) -> Unit,
    onSelectDay: (Int?) -> Unit,
    onScanUpcomingPrint: () -> Unit,
    onInspectEvent: (DividendDisplayEvent) -> Unit
) {
    val activeEvents = events.filter { it.status != DividendStatus.CANCELLED }

    item(key = "agenda_controls_card") {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = DarkPremiumCard,
            border = BorderStroke(1.dp, DarkPremiumBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dividend_agenda_header")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Agenda de Dividendos",
                            style = MaterialTheme.typography.titleLarge,
                            color = PremiumTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Data-Com, Data-Ex, janela de rotação e dias até o pagamento.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PremiumTextSecondary
                        )
                    }
                    OutlinedButton(
                        onClick = onScanUpcomingPrint,
                        border = BorderStroke(1.dp, ConfirmedBlue.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("agenda_scan_print_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = ConfirmedBlue, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Ler Print", color = ConfirmedBlue)
                    }
                }

                // Aviso de cache offline / data de atualização
                if (lastDataUpdatedAtMillis > 0L) {
                    val ageHours = (System.currentTimeMillis() - lastDataUpdatedAtMillis) / (60L * 60L * 1000L)
                    val stamp = formatUpdatedTimestamp(lastDataUpdatedAtMillis)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (ageHours >= 12) ProjectedAmber.copy(alpha = 0.14f) else DarkPremiumCardSecondary,
                        border = BorderStroke(1.dp, if (ageHours >= 12) ProjectedAmber.copy(alpha = 0.45f) else DarkPremiumBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (ageHours >= 12) Icons.Default.WarningAmber else Icons.Default.Info,
                                contentDescription = null,
                                tint = if (ageHours >= 12) ProjectedAmber else ConfirmedBlue,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (ageHours >= 12) {
                                    "Modo cache • Sem atualização desde $stamp"
                                } else {
                                    "Dados atualizados em $stamp (fuso America/Sao_Paulo)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ageHours >= 12) ProjectedAmber else PremiumTextSecondary
                            )
                        }
                    }
                }

                // Alternador Calendário / Lista
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgendaViewMode.entries.forEach { mode ->
                        FilterChip(
                            selected = viewMode == mode,
                            onClick = { onViewModeChange(mode) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (mode == AgendaViewMode.CALENDAR) Icons.Default.CalendarMonth else Icons.Default.FormatListBulleted,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TechBluePrimary.copy(alpha = 0.25f),
                                selectedLabelColor = ConfirmedBlue
                            ),
                            modifier = Modifier.testTag("agenda_mode_${mode.name.lowercase()}")
                        )
                    }
                }

                // Horizonte rápido: Próximos 7 / 30 dias / Mês selecionado
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AgendaHorizonFilter.entries.forEach { h ->
                        FilterChip(
                            selected = horizon == h,
                            onClick = {
                                onHorizonChange(h)
                                onSelectDay(null)
                            },
                            label = { Text(h.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EmeraldContainer,
                                selectedLabelColor = EmeraldPrimary
                            ),
                            modifier = Modifier.testTag("agenda_horizon_${h.name.lowercase()}")
                        )
                    }
                }
            }
        }
    }

    // Grade Mensal quando modo == CALENDAR
    if (viewMode == AgendaViewMode.CALENDAR) {
        item(key = "agenda_month_grid") {
            AgendaMonthCalendarCard(
                year = calendarYear,
                monthZeroBased = calendarMonthZeroBased,
                selectedDay = selectedDayOfMonth,
                events = activeEvents,
                onShiftMonth = onShiftMonth,
                onSelectDay = onSelectDay
            )
        }
    }

    // Filtragem final dos eventos exibidos na Agenda
    val filteredAgendaEvents = activeEvents.filter { ev ->
        when {
            viewMode == AgendaViewMode.CALENDAR && selectedDayOfMonth != null -> {
                val payCal = B3CalendarUtils.parseFlexibleDateToCalendar(ev.paymentDateIso.ifBlank { ev.paymentDate })
                val comCal = B3CalendarUtils.parseFlexibleDateToCalendar(ev.dataComDateIso.ifBlank { ev.dataComDate })
                val matchesPay = payCal != null &&
                    payCal.get(Calendar.YEAR) == calendarYear &&
                    payCal.get(Calendar.MONTH) == calendarMonthZeroBased &&
                    payCal.get(Calendar.DAY_OF_MONTH) == selectedDayOfMonth
                val matchesCom = comCal != null &&
                    comCal.get(Calendar.YEAR) == calendarYear &&
                    comCal.get(Calendar.MONTH) == calendarMonthZeroBased &&
                    comCal.get(Calendar.DAY_OF_MONTH) == selectedDayOfMonth
                matchesPay || matchesCom
            }
            horizon == AgendaHorizonFilter.NEXT_7D -> {
                val dp = ev.daysUntilPayment
                val dc = ev.daysUntilDataCom
                (dp != null && dp in 0..7) || (dc != null && dc in 0..7)
            }
            horizon == AgendaHorizonFilter.NEXT_30D -> {
                val dp = ev.daysUntilPayment
                val dc = ev.daysUntilDataCom
                (dp != null && dp in 0..30) || (dc != null && dc in 0..30)
            }
            else -> {
                ev.year == calendarYear && ev.monthIndex == calendarMonthZeroBased
            }
        }
    }.sortedBy { it.sortYmd }

    if (filteredAgendaEvents.isEmpty()) {
        item(key = "agenda_empty_card") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = DarkPremiumCard,
                border = BorderStroke(1.dp, DarkPremiumBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Nenhum evento de provento nesta janela.",
                        style = MaterialTheme.typography.titleSmall,
                        color = PremiumTextPrimary
                    )
                    Text(
                        text = "Troque o horizonte (7d/30d/mês), use o Radar Estatístico ou leia um print de Próximos Lançamentos da corretora.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PremiumTextSecondary
                    )
                }
            }
        }
    } else {
        items(
            items = filteredAgendaEvents,
            key = { ev -> "agenda_${ev.id}_${ev.assetTicker}_${ev.paymentDateIso}_${ev.status.name}" }
        ) { event ->
            AgendaDividendEventCard(
                event = event,
                showNetValues = showNetValues,
                onClick = { onInspectEvent(event) }
            )
        }
    }
}

@Composable
private fun AgendaMonthCalendarCard(
    year: Int,
    monthZeroBased: Int,
    selectedDay: Int?,
    events: List<DividendDisplayEvent>,
    onShiftMonth: (Int) -> Unit,
    onSelectDay: (Int?) -> Unit
) {
    val monthName = DividendMonitorCalculator.monthFullNamesPt.getOrElse(monthZeroBased) { "Mês" }
    val firstDayCal = remember(year, monthZeroBased) {
        B3CalendarUtils.calendarSaoPaulo(year, monthZeroBased, 1)
    }
    val daysInMonth = firstDayCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val startWeekdayOffset = (firstDayCal.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY).coerceIn(0, 6)

    // Mapeia dia do mês -> status presentes (Data-Com ou Pagamento)
    val statusesByDay = remember(events, year, monthZeroBased) {
        val map = mutableMapOf<Int, MutableSet<DividendStatus>>()
        events.forEach { ev ->
            listOf(ev.paymentDateIso.ifBlank { ev.paymentDate }, ev.dataComDateIso.ifBlank { ev.dataComDate })
                .forEach { raw ->
                    val cal = B3CalendarUtils.parseFlexibleDateToCalendar(raw)
                    if (cal != null && cal.get(Calendar.YEAR) == year && cal.get(Calendar.MONTH) == monthZeroBased) {
                        map.getOrPut(cal.get(Calendar.DAY_OF_MONTH)) { mutableSetOf() }.add(ev.status)
                    }
                }
        }
        map
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DarkPremiumCard,
        border = BorderStroke(1.dp, DarkPremiumBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agenda_month_calendar_grid")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { onShiftMonth(-1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mês anterior", tint = PremiumTextPrimary)
                }
                Text(
                    text = "$monthName $year",
                    style = MaterialTheme.typography.titleMedium,
                    color = PremiumTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = { onShiftMonth(1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Próximo mês", tint = PremiumTextPrimary)
                }
            }

            // Cabeçalho dias da semana
            Row(modifier = Modifier.fillMaxWidth()) {
                listOf("D", "S", "T", "Q", "Q", "S", "S").forEach { wd ->
                    Text(
                        text = wd,
                        style = MaterialTheme.typography.labelSmall,
                        color = PremiumTextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val totalCells = startWeekdayOffset + daysInMonth
            val rows = (totalCells + 6) / 7
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (c in 0 until 7) {
                        val cellIndex = r * 7 + c
                        val dayNum = cellIndex - startWeekdayOffset + 1
                        if (dayNum in 1..daysInMonth) {
                            val dayStatuses = statusesByDay[dayNum].orEmpty()
                            val isSelected = selectedDay == dayNum
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = when {
                                    isSelected -> TechBluePrimary.copy(alpha = 0.28f)
                                    dayStatuses.isNotEmpty() -> DarkPremiumCardSecondary
                                    else -> Color.Transparent
                                },
                                border = if (isSelected) BorderStroke(1.dp, ConfirmedBlue) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clickable {
                                        onSelectDay(if (isSelected) null else dayNum)
                                    }
                                    .testTag("agenda_day_cell_$dayNum")
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(2.dp)
                                ) {
                                    Text(
                                        text = dayNum.toString(),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isSelected || dayStatuses.isNotEmpty()) PremiumTextPrimary else PremiumTextSecondary,
                                        fontWeight = if (dayStatuses.isNotEmpty()) FontWeight.Bold else FontWeight.Normal
                                    )
                                    if (dayStatuses.isNotEmpty()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            dayStatuses.take(3).forEach { st ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(5.dp)
                                                        .clip(CircleShape)
                                                        .background(agendaStatusColor(st))
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                        }
                    }
                }
            }

            // Legenda de cores
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                CalendarLegendDot(ReceivedGreen, "Recebido")
                CalendarLegendDot(ConfirmedBlue, "Confirmado")
                CalendarLegendDot(ProjectedAmber, "Projetado")
            }
        }
    }
}

@Composable
private fun CalendarLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgendaDividendEventCard(
    event: DividendDisplayEvent,
    showNetValues: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val accent = agendaStatusColor(event.status)
    val displayTotal = if (showNetValues) event.netTotalBrl else event.grossTotalBrl
    val updatedStr = formatUpdatedTimestamp(event.sourceUpdatedAtMillis)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = DarkPremiumCard,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .testTag("agenda_event_card_${event.assetTicker}_${event.id}")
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
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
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
                    }
                    Spacer(Modifier.height(2.dp))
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
                        text = formatBrl(displayTotal),
                        style = MonoValueStyle.copy(fontWeight = FontWeight.Bold),
                        color = accent
                    )
                    val modeTag = if (event.eventType == DividendEventType.JCP && event.irrfRatePercent > 0.0) {
                        if (showNetValues) "Líq. (IR ${"%.0f".format(event.irrfRatePercent)}%)" else "Bruto (Líq. ${formatBrl(event.netTotalBrl)})"
                    } else {
                        "Valor/cota: ${formatBrl(event.unitAmount)}"
                    }
                    Text(
                        text = modeTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = PremiumTextSecondary
                    )
                }
            }

            // Datas-chave: Data-Com | Data-Ex | Pagamento
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Data-Com: ${event.dataComDate.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = PremiumTextPrimary)
                Text("Data-Ex: ${event.exDate.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                Text("Pgto: ${event.paymentDate.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
            }

            // Janela de Rotação
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DarkPremiumCardSecondary,
                border = BorderStroke(1.dp, DarkPremiumBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agenda_rotation_window_${event.assetTicker}")
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Comprar até: ${event.dataComDate.ifBlank { "—" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Pode vender a partir de: ${event.exDate.ifBlank { "—" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val yieldTxt = if (event.eventYieldPercent > 0.0) {
                            "Yield do evento: ${formatPct(event.eventYieldPercent, false)}"
                        } else {
                            "Yield do evento: —"
                        }
                        val daysTxt = when (val d = event.daysUntilPayment) {
                            null -> "Pagamento: —"
                            0 -> "Pagamento HOJE"
                            1 -> "Pagamento AMANHÃ"
                            in 2..365 -> "Faltam $d dias p/ pagamento"
                            else -> "Pago há ${-d} dias"
                        }
                        Text(yieldTxt, style = MaterialTheme.typography.labelSmall, color = AmberGold, fontWeight = FontWeight.SemiBold)
                        Text(daysTxt, style = MaterialTheme.typography.labelSmall, color = PremiumTextSecondary)
                    }
                }
            }

            // Link externo seguro para Investidor10 (sem scraping automático)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Qtd elegível (Data-Com): ${String.format(Locale("pt", "BR"), "%.2f", event.quantityReference)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = PremiumTextSecondary
                )
                TextButton(
                    onClick = {
                        val url = LiveMarketDataRepository.buildInvestidor10Url(event.assetTicker)
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    },
                    modifier = Modifier.heightIn(min = 36.dp)
                ) {
                    Text("Abrir Investidor10", style = MaterialTheme.typography.labelSmall, color = ConfirmedBlue)
                    Spacer(Modifier.width(3.dp))
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Abrir Investidor10", tint = ConfirmedBlue, modifier = Modifier.size(13.dp))
                }
            }
        }
    }
}

/**
 * ETAPA 4 — Radar Estatístico de Projeção (100% determinístico, ZERO IA nos números).
 */
@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.dividendRadarTabItems(
    profiles: List<DividendRadarProfile>,
    onGenerateAndSaveProjections: () -> Unit
) {
    item(key = "radar_header_card") {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = DarkPremiumCard,
            border = BorderStroke(1.dp, VioletAccent.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dividend_radar_header")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Radar, contentDescription = null, tint = VioletAccent, modifier = Modifier.size(22.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Radar de Projeção (Estatístico)",
                            style = MaterialTheme.typography.titleLarge,
                            color = PremiumTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Cálculo 100% matemático (sem IA nos números) para ativos com 12+ meses de histórico real.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PremiumTextSecondary
                        )
                    }
                }
                Text(
                    text = "Infere frequência, dia típico da Data-Com, defasagem até pagamento, valor esperado pela mediana dos últimos pagamentos e nível de confiança. Ao chegar o evento oficial, substitui via dedupKey sem duplicar.",
                    style = MaterialTheme.typography.labelSmall,
                    color = PremiumTextSecondary
                )
                Button(
                    onClick = onGenerateAndSaveProjections,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VioletAccent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("radar_generate_projections_button")
                ) {
                    Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Gerar / Atualizar Projeções na Agenda")
                }
            }
        }
    }

    if (profiles.isEmpty()) {
        item(key = "radar_empty_card") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = DarkPremiumCard,
                border = BorderStroke(1.dp, DarkPremiumBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Nenhum ativo atingiu 12+ meses de histórico ainda.",
                        style = MaterialTheme.typography.titleSmall,
                        color = PremiumTextPrimary
                    )
                    Text(
                        text = "Importe extratos de proventos ou lance o histórico dos últimos 12 meses para ativar as projeções estatísticas com mediana e confiança.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PremiumTextSecondary
                    )
                }
            }
        }
    } else {
        items(profiles, key = { "radar_${it.ticker}" }) { profile ->
            val confColor = when (profile.confidence) {
                ProjectionConfidence.ALTA -> ReceivedGreen
                ProjectionConfidence.MEDIA -> ProjectedAmber
                ProjectionConfidence.BAIXA -> CancelledRed
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = DarkPremiumCard,
                border = BorderStroke(1.dp, confColor.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("radar_profile_${profile.ticker}")
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(profile.ticker, style = MaterialTheme.typography.titleMedium, color = PremiumTextPrimary, fontWeight = FontWeight.Bold)
                            Surface(shape = RoundedCornerShape(999.dp), color = TechBluePrimary.copy(alpha = 0.2f)) {
                                Text(
                                    text = profile.frequency.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ConfirmedBlue,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            profile.dataComGroup?.let { grp ->
                                Surface(shape = RoundedCornerShape(999.dp), color = EmeraldContainer) {
                                    Text(
                                        text = grp.code,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldPrimary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = confColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, confColor.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "Confiança ${profile.confidence.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = confColor,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Mediana/cota: ${formatBrl(profile.expectedUnitAmountBrl)}",
                            style = MonoValueStyle.copy(fontWeight = FontWeight.Bold),
                            color = EmeraldPrimary
                        )
                        Text(
                            text = "Data-Com dia ${profile.typicalDataComDay} • +${profile.medianPaymentLagDays}d pgto",
                            style = MaterialTheme.typography.labelSmall,
                            color = PremiumTextSecondary
                        )
                    }

                    Text(
                        text = "${profile.sampleCount} pagamentos em ${profile.historyMonthsSpan} meses • Desvio (CV): ${"%.1f".format(profile.coefficientOfVariation * 100.0)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = PremiumTextSecondary
                    )

                    if (profile.nextProjectedEvents.isNotEmpty()) {
                        HorizontalDivider(color = DarkPremiumBorder)
                        profile.nextProjectedEvents.take(2).forEach { next ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Com ${B3CalendarUtils.isoToBr(next.dataComDateIso)} → Ex ${B3CalendarUtils.isoToBr(next.exDateIso)} → Pgto ${B3CalendarUtils.isoToBr(next.paymentDateIso)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PremiumTextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatBrl(next.amounts.grossBrl),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ProjectedAmber,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * ETAPA 5 — Cartão de explicação via Gemini (recebe apenas números já calculados, nunca inventa valores).
 */
@Composable
fun DividendAiExplanationCard(
    state: DividendExplanationUiState,
    onDismiss: () -> Unit
) {
    if (state is DividendExplanationUiState.Idle) return
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = DarkPremiumCardSecondary,
        border = BorderStroke(1.dp, VioletAccent.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dividend_ai_explanation_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = VioletAccent, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Resumo Explicativo (IA sobre números calculados)",
                        style = MaterialTheme.typography.labelLarge,
                        color = VioletAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Fechar explicação", tint = PremiumTextSecondary, modifier = Modifier.size(16.dp))
                }
            }
            when (state) {
                DividendExplanationUiState.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = VioletAccent)
                        Text("Analisando números já calculados do período...", style = MaterialTheme.typography.bodySmall, color = PremiumTextSecondary)
                    }
                }
                is DividendExplanationUiState.Ready -> {
                    Text(
                        text = state.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = PremiumTextPrimary
                    )
                }
                is DividendExplanationUiState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = CancelledRed
                    )
                }
                DividendExplanationUiState.Idle -> Unit
            }
        }
    }
}

/**
 * ETAPA 5 — Diálogo de Revisão para prints de "Próximos lançamentos" antes de gravar eventos CONFIRMED.
 */
@Composable
fun UpcomingDividendReviewDialog(
    result: UpcomingDividendRecognitionResult,
    onDismiss: () -> Unit,
    onConfirmSave: (List<UpcomingDividendDraft>) -> Unit
) {
    var drafts by remember(result) { mutableStateOf(result.items) }
    val selectedCount = drafts.count { it.selected }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Revisar Próximos Lançamentos", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "Fonte: ${result.brokerLabel} • Serão salvos como CONFIRMADO",
                    style = MaterialTheme.typography.bodySmall,
                    color = ConfirmedBlue
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (result.warnings.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ProjectedAmber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, ProjectedAmber.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = result.warnings.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall,
                            color = ProjectedAmber,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                drafts.forEachIndexed { idx, item ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = DarkPremiumCardSecondary,
                        border = BorderStroke(1.dp, if (item.selected) ConfirmedBlue.copy(alpha = 0.55f) else DarkPremiumBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("upcoming_print_review_item_${item.ticker}")
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = item.selected,
                                    onCheckedChange = { checked ->
                                        drafts = drafts.toMutableList().apply {
                                            this[idx] = item.copy(selected = checked)
                                        }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${item.ticker} • ${item.eventType.label}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = PremiumTextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Com: ${item.dataComDate.ifBlank { "—" }} • Ex: ${item.exDate.ifBlank { "—" }} • Pgto: ${item.paymentDate.ifBlank { "—" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PremiumTextSecondary
                                    )
                                }
                                Text(
                                    text = formatBrl(item.totalAmount),
                                    style = MonoValueStyle.copy(fontWeight = FontWeight.Bold),
                                    color = ConfirmedBlue
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = item.paymentDate,
                                    onValueChange = { v ->
                                        drafts = drafts.toMutableList().apply {
                                            this[idx] = item.copy(paymentDate = v)
                                        }
                                    },
                                    label = { Text("Pagamento") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = String.format(Locale.US, "%.2f", item.totalAmount),
                                    onValueChange = { v ->
                                        val parsed = v.replace(",", ".").toDoubleOrNull() ?: item.totalAmount
                                        drafts = drafts.toMutableList().apply {
                                            this[idx] = item.copy(totalAmount = parsed)
                                        }
                                    },
                                    label = { Text("Total (R$)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmSave(drafts) },
                enabled = selectedCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = ConfirmedBlue, contentColor = Color.White),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("upcoming_print_confirm_save_button")
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Salvar $selectedCount Confirmado(s)")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
