package com.example.ui.components

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.export.ActivityReportPdfGenerator
import com.example.domain.model.ActivityReportBuilder
import com.example.domain.model.ActivityReportConfig
import com.example.domain.model.ActivityReportPeriod
import com.example.domain.model.PortfolioType
import com.example.ui.theme.CoralRed
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldOnPrimary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.InvestDashboardState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivityReportPdfCard(
    state: InvestDashboardState,
    initialPortfolioType: PortfolioType = PortfolioType.REAL,
    initialTickerFilter: String? = null,
    onNotify: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedPeriod by remember { mutableStateOf(ActivityReportPeriod.LAST_90D) }
    var selectedPortfolioType by remember(initialPortfolioType) { mutableStateOf(initialPortfolioType) }
    var selectedTicker by remember(initialTickerFilter) { mutableStateOf(initialTickerFilter) }
    var includeOperations by remember { mutableStateOf(true) }
    var includeDividends by remember { mutableStateOf(true) }
    var includeAuditLogs by remember { mutableStateOf(true) }
    var includePositions by remember { mutableStateOf(true) }
    var includeImports by remember { mutableStateOf(true) }

    var isGenerating by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val availableTickers = remember(state.realPositions, state.simPositions, state.operations, state.dividendEvents, selectedPortfolioType) {
        val posTickers = if (selectedPortfolioType == PortfolioType.REAL) {
            state.realPositions.map { it.ticker }
        } else {
            state.simPositions.map { it.ticker }
        }
        val opTickers = state.operations
            .filter { it.portfolioType == selectedPortfolioType.name }
            .map { it.ticker }
        val divTickers = state.dividendEvents
            .filter { !it.isDeleted }
            .map { it.assetTicker }
        (posTickers + opTickers + divTickers)
            .map { it.trim().uppercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(10)
    }

    val config = remember(
        selectedPeriod,
        selectedPortfolioType,
        includeOperations,
        includeDividends,
        includeAuditLogs,
        includePositions,
        includeImports,
        selectedTicker
    ) {
        ActivityReportConfig(
            period = selectedPeriod,
            portfolioType = selectedPortfolioType,
            includeOperations = includeOperations,
            includeDividends = includeDividends,
            includeAuditLogs = includeAuditLogs,
            includePositions = includePositions,
            includeImports = includeImports,
            tickerFilter = selectedTicker
        )
    }

    val previewReport = remember(state, config) {
        ActivityReportBuilder.build(state = state, config = config)
    }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            isGenerating = true
            statusMessage = null
            statusIsError = false
            scope.launch {
                val reportSnapshot = ActivityReportBuilder.build(state = state, config = config)
                val result = withContext(Dispatchers.IO) {
                    ActivityReportPdfGenerator.writePdfToUri(context, uri, reportSnapshot)
                }
                isGenerating = false
                result.onSuccess { outcome ->
                    val kb = (outcome.byteCount / 1024).coerceAtLeast(1)
                    val msg = "PDF salvo com sucesso (${outcome.pageCount} pág. • ${kb} KB)."
                    statusMessage = msg
                    statusIsError = false
                    onNotify(msg)
                }.onFailure { err ->
                    val msg = "Falha ao salvar PDF: ${err.localizedMessage ?: "erro de gravação"}"
                    statusMessage = msg
                    statusIsError = true
                    onNotify(msg)
                }
            }
        }
    }

    FintechCard(
        borderColor = EmeraldPrimary.copy(alpha = 0.5f),
        modifier = modifier.testTag("activity_pdf_report_card")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.PictureAsPdf,
                contentDescription = stringResource(R.string.cd_activity_pdf_icon),
                tint = EmeraldPrimary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.activity_pdf_title),
                style = MaterialTheme.typography.titleMedium,
                color = EmeraldPrimary
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.activity_pdf_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )

        Spacer(Modifier.height(10.dp))
        Text("Período de Atividades", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        Spacer(Modifier.height(4.dp))
        FilterChipBar(
            options = ActivityReportPeriod.entries.map { it to it.shortLabel },
            selected = selectedPeriod,
            onSelect = { selectedPeriod = it },
            testTagPrefix = "activity_pdf_period_"
        )

        Spacer(Modifier.height(8.dp))
        Text("Carteira", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        Spacer(Modifier.height(4.dp))
        FilterChipBar(
            options = listOf(
                PortfolioType.REAL to PortfolioType.REAL.label,
                PortfolioType.SIMULATION to PortfolioType.SIMULATION.label
            ),
            selected = selectedPortfolioType,
            onSelect = {
                selectedPortfolioType = it
                selectedTicker = null
            },
            testTagPrefix = "activity_pdf_portfolio_"
        )

        if (availableTickers.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Filtrar por Ativo (opcional)", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
            Spacer(Modifier.height(4.dp))
            FilterChipBar<String?>(
                options = listOf(null to "Todos") + availableTickers.map { it to it },
                selected = selectedTicker,
                onSelect = { selectedTicker = it },
                testTagPrefix = "activity_pdf_ticker_"
            )
        }

        Spacer(Modifier.height(10.dp))
        Text("Seções incluídas no PDF", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        Spacer(Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            SectionToggleChip(
                label = "Operações (${previewReport.operations.size})",
                selected = includeOperations,
                onToggle = { includeOperations = !includeOperations },
                tag = "activity_pdf_section_operations"
            )
            SectionToggleChip(
                label = "Proventos (${previewReport.dividends.size})",
                selected = includeDividends,
                onToggle = { includeDividends = !includeDividends },
                tag = "activity_pdf_section_dividends"
            )
            SectionToggleChip(
                label = "Auditoria (${previewReport.auditLogs.size})",
                selected = includeAuditLogs,
                onToggle = { includeAuditLogs = !includeAuditLogs },
                tag = "activity_pdf_section_audit"
            )
            SectionToggleChip(
                label = "Posições (${previewReport.positions.size})",
                selected = includePositions,
                onToggle = { includePositions = !includePositions },
                tag = "activity_pdf_section_positions"
            )
            SectionToggleChip(
                label = "Importações (${previewReport.imports.size})",
                selected = includeImports,
                onToggle = { includeImports = !includeImports },
                tag = "activity_pdf_section_imports"
            )
        }

        Spacer(Modifier.height(10.dp))
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("activity_pdf_summary_box")
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Prévia: ${previewReport.periodRangeLabel}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Patrimônio: ${formatBrl(previewReport.totalEquityBrl)} • Atividades: ${previewReport.totalActivityCount} registro(s)",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = TextSecondary
                )
                Text(
                    text = "Compras: ${formatBrl(previewReport.totalBoughtBrl)} • Vendas: ${formatBrl(previewReport.totalSoldBrl)} • Proventos (líq.): ${formatBrl(previewReport.receivedDividendsNetBrl)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = TextSecondary
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = {
                    savePdfLauncher.launch(ActivityReportPdfGenerator.suggestedFileName(previewReport))
                },
                enabled = !isGenerating && config.hasAnySectionSelected,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldPrimary,
                    contentColor = EmeraldOnPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("emit_activity_pdf_button")
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = EmeraldOnPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.activity_pdf_generating))
                } else {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = stringResource(R.string.cd_activity_pdf_save),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.activity_pdf_save_cta))
                }
            }

            OutlinedButton(
                onClick = {
                    isGenerating = true
                    statusMessage = null
                    statusIsError = false
                    scope.launch {
                        val reportSnapshot = ActivityReportBuilder.build(state = state, config = config)
                        val result = withContext(Dispatchers.IO) {
                            ActivityReportPdfGenerator.createShareablePdfUri(context, reportSnapshot)
                        }
                        isGenerating = false
                        result.onSuccess { (uri, outcome) ->
                            val kb = (outcome.byteCount / 1024).coerceAtLeast(1)
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_SUBJECT, "Relatório de Atividades INVEST AI (${reportSnapshot.periodLabel})")
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Relatório de Atividades INVEST AI • ${reportSnapshot.portfolioLabel} • ${reportSnapshot.periodRangeLabel}."
                                )
                                putExtra(Intent.EXTRA_STREAM, uri)
                                clipData = ClipData.newRawUri("Relatório de Atividades PDF", uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(
                                    Intent.createChooser(sendIntent, "Compartilhar Relatório em PDF")
                                )
                                val msg = "PDF pronto para compartilhamento (${outcome.pageCount} pág. • ${kb} KB)."
                                statusMessage = msg
                                statusIsError = false
                                onNotify(msg)
                            }.onFailure { err ->
                                val msg = "Não foi possível abrir o compartilhamento: ${err.localizedMessage ?: "sem app disponível"}"
                                statusMessage = msg
                                statusIsError = true
                                onNotify(msg)
                            }
                        }.onFailure { err ->
                            val msg = "Erro ao gerar PDF: ${err.localizedMessage ?: "falha interna"}"
                            statusMessage = msg
                            statusIsError = true
                            onNotify(msg)
                        }
                    }
                },
                enabled = !isGenerating && config.hasAnySectionSelected,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("share_activity_pdf_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = stringResource(R.string.cd_activity_pdf_share),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.activity_pdf_share_cta))
            }
        }

        if (!config.hasAnySectionSelected) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Selecione pelo menos uma seção para emitir o relatório em PDF.",
                style = MaterialTheme.typography.labelSmall,
                color = CoralRed
            )
        }

        statusMessage?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = if (statusIsError) CoralRed else EmeraldPrimary,
                modifier = Modifier.testTag("activity_pdf_status_label")
            )
        }
    }
}

@Composable
private fun SectionToggleChip(
    label: String,
    selected: Boolean,
    onToggle: () -> Unit,
    tag: String
) {
    FilterChip(
        selected = selected,
        onClick = onToggle,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        leadingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
            }
        } else {
            null
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = EmeraldPrimary.copy(alpha = 0.2f),
            selectedLabelColor = EmeraldPrimary,
            selectedLeadingIconColor = EmeraldPrimary
        ),
        modifier = Modifier.testTag(tag)
    )
}

@Composable
fun ActivityReportPdfDialog(
    state: InvestDashboardState,
    initialPortfolioType: PortfolioType,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .testTag("activity_pdf_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.activity_pdf_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("activity_pdf_dialog_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.activity_pdf_dialog_close)
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                ActivityReportPdfCard(
                    state = state,
                    initialPortfolioType = initialPortfolioType,
                    onNotify = onNotify
                )
            }
        }
    }
}
