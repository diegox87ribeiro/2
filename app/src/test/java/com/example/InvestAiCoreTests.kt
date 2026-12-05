package com.example

import com.example.data.importexport.SpreadsheetImporter
import com.example.data.local.SavedAiRecommendationEntity
import com.example.data.repository.ChatTurn
import com.example.data.repository.GeminiTaskModel
import com.example.data.repository.MarketCatalogRepository
import com.example.data.repository.PlaceholderAiRepository
import com.example.data.repository.ReportExporter
import com.example.domain.model.AiAgentRole
import com.example.domain.model.AiConclusion
import com.example.domain.model.AssetClass
import com.example.domain.model.ConsolidatedReportAggregator
import com.example.domain.model.DataComGroup
import com.example.domain.model.HhiRiskReport
import com.example.domain.model.OperationType
import com.example.domain.model.PortfolioItemView
import com.example.domain.model.PortfolioType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class InvestAiCoreTests {

    @Test
    fun `dataComGroup maps day ranges G1 to G4 accurately`() {
        assertEquals(DataComGroup.G1, DataComGroup.fromDay(1))
        assertEquals(DataComGroup.G1, DataComGroup.fromDay(8))
        assertEquals(DataComGroup.G2, DataComGroup.fromDay(9))
        assertEquals(DataComGroup.G2, DataComGroup.fromDay(16))
        assertEquals(DataComGroup.G3, DataComGroup.fromDay(17))
        assertEquals(DataComGroup.G3, DataComGroup.fromDay(24))
        assertEquals(DataComGroup.G4, DataComGroup.fromDay(25))
        assertEquals(DataComGroup.G4, DataComGroup.fromDay(31))
        assertEquals(null, DataComGroup.fromDay(null))
    }

    @Test
    fun `hhi calculates exact concentration score and alerts`() {
        val singleAsset = listOf(
            PortfolioItemView(
                id = 1L,
                portfolioType = PortfolioType.REAL,
                ticker = "ITUB4",
                name = "Itau",
                assetClass = AssetClass.ACOES_BR,
                quantity = 100.0,
                averagePrice = 30.0,
                currentPrice = 35.0,
                sector = "Bancos",
                dataComDay = 3,
                dataSourceLabel = "CSV",
                isDemo = false,
                hasMarketPrice = true
            )
        )
        val concentrated = HhiRiskReport.calculate(singleAsset, cashBrl = 0.0)
        assertEquals(10000.0, concentrated.hhiScore, 0.1)
        assertTrue(concentrated.classification.contains("Alta"))
        assertTrue(concentrated.alerts.any { it.contains("2.500") })

        val balanced = listOf(
            singleAsset.first(),
            singleAsset.first().copy(id = 2L, ticker = "HGLG11", assetClass = AssetClass.FII, sector = "Logística", quantity = 20.0, currentPrice = 175.0)
        )
        val moderateOrHigh = HhiRiskReport.calculate(balanced, cashBrl = 1000.0)
        assertEquals(5000.0, moderateOrHigh.hhiScore, 0.1)
    }

    @Test
    fun `csv importer parses brazilian decimals and never invents missing market prices`() {
        val csv = """
            Ticker;Classe;Quantidade;Preço Médio;Preço Atual;Setor;Data-Com
            HGLG11;FII;10;155,50;160,20;Logística;30
            KNCA11;FIAGRO;20;95,00;;Agro;30
            CAIXA;Renda Fixa;1;1200,00;;;
        """.trimIndent()

        val result = SpreadsheetImporter.parseCsv("minha_carteira.csv", csv)
        assertEquals(2, result.positions.size)
        assertEquals(1200.0, result.cashBalanceBrl ?: 0.0, 0.01)

        val hglg = result.positions[0]
        assertEquals("HGLG11", hglg.ticker)
        assertEquals(AssetClass.FII.name, hglg.assetClass)
        assertTrue(hglg.hasMarketPrice)
        assertEquals(160.20, hglg.currentPrice, 0.01)

        val knca = result.positions[1]
        assertEquals("KNCA11", knca.ticker)
        assertFalse(knca.hasMarketPrice)
        assertEquals(0.0, knca.currentPrice, 0.01)
        assertTrue(result.warnings.any { it.contains("KNCA11") })
    }

    @Test
    fun `xlsx importer parses native zip sharedStrings and sheet1 xml`() {
        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="4" uniqueCount="4">
              <si><t>Ticker</t></si>
              <si><t>Quantidade</t></si>
              <si><t>Preco Medio</t></si>
              <si><t>BBAS3</t></si>
            </sst>
        """.trimIndent()

        val sheetXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="s"><v>0</v></c>
                  <c r="B1" t="s"><v>1</v></c>
                  <c r="C1" t="s"><v>2</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="s"><v>3</v></c>
                  <c r="B2" t="n"><v>50</v></c>
                  <c r="C2" t="n"><v>26.40</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zip.write(sharedStringsXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheetXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }

        val result = SpreadsheetImporter.parseXlsx("carteira.xlsx", ByteArrayInputStream(baos.toByteArray()))
        assertEquals(1, result.positions.size)
        assertEquals("BBAS3", result.positions.first().ticker)
        assertEquals(50.0, result.positions.first().quantity, 0.01)
        assertEquals(26.40, result.positions.first().averagePrice, 0.01)
    }

    @Test
    fun `placeholder ai repository returns all required fields and respects privacy consent`() = runTest {
        val repo = PlaceholderAiRepository()
        val asset = MarketCatalogRepository.catalogAssets.first()
        val hhi = HhiRiskReport.calculate(emptyList(), 0.0)

        val rec = repo.generateRecommendation(
            role = AiAgentRole.AUDITOR,
            asset = asset,
            hhiReport = hhi,
            includePersonalPortfolio = false,
            customPrompt = ""
        )
        assertTrue(rec.isDemoPlaceholder)
        assertFalse(rec.usedPersonalPortfolioData)
        assertTrue(rec.tese.isNotBlank())
        assertTrue(rec.fonteConsultada.isNotBlank())
        assertTrue(rec.indicadoresRelevantes.isNotEmpty())
        assertTrue(rec.riscosIdentificados.isNotEmpty())
        assertTrue(rec.cenarioOtimista.isNotBlank())
        assertTrue(rec.cenarioBase.isNotBlank())
        assertTrue(rec.cenarioPessimista.isNotBlank())
        assertTrue(rec.nivelConfianca in 1..100)
    }

    @Test
    fun `csv importer decodes windows-1252 bytes and consolidates duplicate tickers with weighted average`() {
        val rawCsv = """
            Ticker;Classe;Quantidade;Preço Médio;Preço Atual;Setor;Data-Com
            ITUB4;Ações BR;100;30,00;;Bancos;3
            ITUB4;Ações BR;100;34,00;36,50;Bancos;
        """.trimIndent()
        val win1252Bytes = rawCsv.toByteArray(java.nio.charset.Charset.forName("windows-1252"))

        val result = SpreadsheetImporter.parseCsvBytes("corretora_ansi.csv", win1252Bytes)
        assertEquals(1, result.positions.size)
        val itub = result.positions.first()
        assertEquals("ITUB4", itub.ticker)
        assertEquals(AssetClass.ACOES_BR.name, itub.assetClass)
        assertEquals(200.0, itub.quantity, 0.01)
        assertEquals(32.0, itub.averagePrice, 0.01)
        assertTrue(itub.hasMarketPrice)
        assertEquals(36.50, itub.currentPrice, 0.01)
        assertEquals(3, itub.dataComDay)
        assertTrue(result.warnings.any { it.contains("consolidado") })
    }

    @Test
    fun `standard csv template round-trips cleanly through importer`() {
        val template = SpreadsheetImporter.generateStandardCsvTemplate()
        val parsed = SpreadsheetImporter.parseCsv("invest_ai_modelo_carteira.csv", template)

        assertEquals(5, parsed.positions.size)
        assertEquals(2500.0, parsed.cashBalanceBrl ?: 0.0, 0.01)
        assertTrue(parsed.positions.any { it.ticker == "ITUB4" && it.assetClass == AssetClass.ACOES_BR.name })
        assertTrue(parsed.positions.any { it.ticker == "HGLG11" && it.assetClass == AssetClass.FII.name })
        assertTrue(parsed.positions.any { it.ticker == "KNCA11" && it.assetClass == AssetClass.FIAGRO.name })
        assertTrue(parsed.positions.any { it.ticker == "IVVB11" && it.assetClass == AssetClass.ETF.name })
        assertTrue(parsed.positions.any { it.ticker == "SELIC29" && it.assetClass == AssetClass.RENDA_FIXA.name })

        val asViews = parsed.positions.mapIndexed { idx, e ->
            PortfolioItemView(
                id = idx.toLong() + 1,
                portfolioType = PortfolioType.REAL,
                ticker = e.ticker,
                name = e.name,
                assetClass = AssetClass.valueOf(e.assetClass),
                quantity = e.quantity,
                averagePrice = e.averagePrice,
                currentPrice = e.currentPrice,
                sector = e.sector,
                dataComDay = e.dataComDay,
                dataSourceLabel = e.dataSourceLabel,
                isDemo = false,
                hasMarketPrice = e.hasMarketPrice
            )
        }
        val exported = SpreadsheetImporter.exportPositionsToCsv(asViews, parsed.cashBalanceBrl ?: 0.0)
        val reimported = SpreadsheetImporter.parseCsv("export.csv", exported)
        assertEquals(5, reimported.positions.size)
        assertEquals(2500.0, reimported.cashBalanceBrl ?: 0.0, 0.01)
    }

    @Test
    fun `xlsx importer handles formula strings rich text shared strings and error cells without inventing prices`() {
        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="4" uniqueCount="4">
              <si><t>Ativo</t></si>
              <si><t>Qtd</t></si>
              <si><t>Custo Médio</t></si>
              <si><t>Cotação</t></si>
            </sst>
        """.trimIndent()

        val sheetXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="s"><v>0</v></c>
                  <c r="B1" t="s"><v>1</v></c>
                  <c r="C1" t="s"><v>2</v></c>
                  <c r="D1" t="s"><v>3</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="str"><v>XPML11</v></c>
                  <c r="B2" t="n"><v>30</v></c>
                  <c r="C2" t="n"><v>104.50</v></c>
                  <c r="D2" t="e"><v>#N/A</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zip.write(sharedStringsXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheetXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }

        val result = SpreadsheetImporter.parseXlsx("carteira_formula.xlsx", ByteArrayInputStream(baos.toByteArray()))
        assertEquals(1, result.positions.size)
        val xpml = result.positions.first()
        assertEquals("XPML11", xpml.ticker)
        assertEquals(AssetClass.FII.name, xpml.assetClass)
        assertFalse(xpml.hasMarketPrice)
        assertEquals(0.0, xpml.currentPrice, 0.01)
        assertTrue(result.warnings.any { it.contains("XPML11") })
    }

    @Test
    fun `consolidated report aggregator synthesizes all three agents consensus and risks`() {
        val insights = listOf(
            SavedAiRecommendationEntity(
                id = 1L,
                agentRole = AiAgentRole.ANALISTA.name,
                ticker = "HGLG11",
                conclusion = AiConclusion.COMPRAR.label,
                confidence = 80,
                thesis = "DY sólido e vacância baixa.",
                usedPersonalData = false,
                sourceLabel = "RI Pátria / B3",
                dataBase = "2026-11-12",
                risksSummary = "Abertura de juros longos",
                createdAt = 300L
            ),
            SavedAiRecommendationEntity(
                id = 2L,
                agentRole = AiAgentRole.GESTOR.name,
                ticker = "HGLG11",
                conclusion = AiConclusion.MANTER.label,
                confidence = 75,
                thesis = "Peso dentro do teto de 15%.",
                usedPersonalData = true,
                sourceLabel = "Motor Local HHI",
                dataBase = "2026-11-12",
                risksSummary = "Concentração em logística",
                createdAt = 200L
            ),
            SavedAiRecommendationEntity(
                id = 3L,
                agentRole = AiAgentRole.AUDITOR.name,
                ticker = "HGLG11",
                conclusion = AiConclusion.MANTER.label,
                confidence = 91,
                thesis = "Múltiplos conferidos contra informe mensal.",
                usedPersonalData = true,
                sourceLabel = "CVM / B3",
                dataBase = "2026-11-12",
                risksSummary = "Validar último informe",
                createdAt = 100L
            )
        )
        val missingPricePos = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "KNCA11",
            name = "Kinea Agro",
            assetClass = AssetClass.FIAGRO,
            quantity = 10.0,
            averagePrice = 95.0,
            currentPrice = 0.0,
            sector = "Agro",
            dataComDay = 30,
            dataSourceLabel = "CSV",
            isDemo = false,
            hasMarketPrice = false
        )
        val hhi = HhiRiskReport.calculate(listOf(missingPricePos), cashBrl = 500.0)
        val report = ConsolidatedReportAggregator.aggregate(
            savedInsights = insights,
            realPositions = listOf(missingPricePos),
            realHhi = hhi,
            tickerFilter = "HGLG11"
        )

        assertEquals(3, report.coveredAgentsCount)
        assertEquals(82, report.averageConfidence)
        assertEquals(AiConclusion.MANTER, report.consensusConclusion)
        assertTrue(report.hasConsensusDivergence)
        assertEquals(1, report.missingPriceCount)
        assertTrue(report.combinedRisks.any { it.contains("Abertura de juros longos") })
        assertTrue(report.combinedRisks.any { it.contains("sem cotação") })

        val exportedTxt = ReportExporter.buildExecutiveReportText(
            realPositions = listOf(missingPricePos),
            simPositions = emptyList(),
            realHhi = hhi,
            simHhi = HhiRiskReport.calculate(emptyList(), 25000.0),
            latestImport = null,
            savedInsights = insights
        )
        assertTrue(exportedTxt.contains("SÍNTESE CONSOLIDADA DOS AGENTES IA"))
        assertTrue(exportedTxt.contains("Agente Analista [HGLG11]"))
        assertTrue(exportedTxt.contains("Agente Gestor [HGLG11]"))
        assertTrue(exportedTxt.contains("Agente Auditor [HGLG11]"))
    }

    @Test
    fun `multi-turn chat repository streams reply with role, model tier, and conversation history`() = runBlocking {
        val repo = PlaceholderAiRepository()
        val asset = MarketCatalogRepository.catalogAssets.first()
        val hhi = HhiRiskReport.calculate(emptyList(), cashBrl = 1000.0)
        val history = listOf(
            ChatTurn(senderRole = "USER", text = "Qual é o foco do Analista?"),
            ChatTurn(senderRole = "MODEL", text = "Fundamentos, múltiplos e técnica.")
        )

        val reply = repo.streamChatReply(
            role = AiAgentRole.GESTOR,
            modelOption = GeminiTaskModel.FAST,
            history = history,
            userMessage = "Como equilibrar G1–G4?",
            focusedAsset = asset,
            hhiReport = hhi,
            includePersonalPortfolio = false
        ).first()

        assertTrue(reply.contains("Gestor"))
        assertTrue(reply.contains(GeminiTaskModel.FAST.label))
        assertTrue(reply.contains(asset.ticker))
        assertEquals("gemini-3.8-flash", GeminiTaskModel.GENERAL.modelId)
        assertEquals("gemini-3.5-flash-lite", GeminiTaskModel.FAST.modelId)
        assertEquals("gemini-4-argon", GeminiTaskModel.DEEP_REASONING.modelId)
    }

    @Test
    fun `parseBrlDecimal parses Brazilian and US formatted numbers accurately`() {
        assertEquals(66.82, com.example.ui.screens.parseBrlDecimal("66,82")!!, 0.001)
        assertEquals(1234.56, com.example.ui.screens.parseBrlDecimal("R$ 1.234,56")!!, 0.001)
        assertEquals(150.25, com.example.ui.screens.parseBrlDecimal("150.25")!!, 0.001)
        assertEquals(null, com.example.ui.screens.parseBrlDecimal("   "))
    }

    @Test
    fun `dividend monitor computes monthly annual received and projected per asset`() {
        val hglg = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 100.0,
            averagePrice = 150.0,
            currentPrice = 156.40,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val itub = PortfolioItemView(
            id = 2L,
            portfolioType = PortfolioType.REAL,
            ticker = "ITUB4",
            name = "Itaú PN",
            assetClass = AssetClass.ACOES_BR,
            quantity = 200.0,
            averagePrice = 30.0,
            currentPrice = 35.80,
            sector = "Bancos",
            dataComDay = 3,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.NOVEMBER, 19, 10, 0, 0)
        }
        val todayStr = "19/11/2026"
        val prevMonthStr = "15/10/2026"
        val ops = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 1L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.PROVENTO.name,
                quantity = 1.0,
                unitPrice = 110.0,
                totalValue = 110.0,
                dateIso = todayStr,
                notes = "Rendimento nov",
                createdAt = cal.timeInMillis
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 2L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "ITUB4",
                operationType = OperationType.PROVENTO.name,
                quantity = 1.0,
                unitPrice = 85.0,
                totalValue = 85.0,
                dateIso = prevMonthStr,
                notes = "JCP out",
                createdAt = cal.timeInMillis - 30L * 24 * 60 * 60 * 1000
            )
        )

        val summary = com.example.domain.model.DividendMonitorCalculator.compute(
            realPositions = listOf(hglg, itub),
            marketAssets = MarketCatalogRepository.catalogAssets,
            operations = ops,
            referenceDateMillis = cal.timeInMillis
        )

        assertEquals(110.0, summary.receivedMonthlyBrl, 0.01)
        assertEquals(195.0, summary.receivedAnnualBrl, 0.01)
        assertTrue(summary.projectedMonthlyBrl > 150.0)
        assertTrue(summary.projectedAnnualBrl > summary.projectedMonthlyBrl * 11.9)
        assertEquals(2, summary.perAssetRows.size)
        val hglgRow = summary.perAssetRows.first { it.ticker == "HGLG11" }
        assertEquals(110.0, hglgRow.projectedMonthBrl, 0.01)
        assertEquals(1320.0, hglgRow.projectedAnnualBrl, 0.01)
    }

    @Test
    fun `comparison series builder normalizes portfolio assets and benchmarks to base 100`() {
        val pos = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "WEGE3",
            name = "WEG ON",
            assetClass = AssetClass.ACOES_BR,
            quantity = 10.0,
            averagePrice = 45.0,
            currentPrice = 52.90,
            sector = "Bens Industriais",
            dataComDay = 22,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val candidates = com.example.domain.model.ComparisonSeriesBuilder.buildCandidates(
            benchmarks = MarketCatalogRepository.benchmarks12m,
            realPositions = listOf(pos),
            marketAssets = MarketCatalogRepository.catalogAssets
        )
        val wege = candidates.first { it.shortLabel == "WEGE3" }
        assertEquals(12, wege.series.normalizedPoints12m.size)
        assertEquals(100.0, wege.series.normalizedPoints12m.first(), 0.001)
        assertEquals("Carteira Real", wege.groupLabel)
    }

    @Test
    fun `csv importer parses dividends in same asset table and standalone dividend history rows`() {
        val csv = """
            Ticker;Nome;Classe;Quantidade;Preço Médio;Preço Atual;Setor;Data-Com;Dividendo Valor;Data Provento;Tipo Provento
            HGLG11;Pátria Logística;FII;20;155,00;156,40;Logística;30;22,00;14/11/2026;Rendimento
            HGLG11;;;;;;;;22,00;14/10/2026;Rendimento
            ITUB4;Itaú Unibanco;Ações BR;100;31,50;35,80;Bancos;3;28,40;01/11/2026;JCP
            CAIXA;Reserva;Renda Fixa;1;1000,00;;;;;;
        """.trimIndent()

        val result = SpreadsheetImporter.parseCsv("carteira_e_proventos.csv", csv)
        assertEquals(2, result.positions.size)
        assertEquals(1000.0, result.cashBalanceBrl ?: 0.0, 0.01)
        assertEquals(3, result.dividends.size)
        assertTrue(result.dividends.all { it.operationType == OperationType.PROVENTO.name })
        assertEquals(22.0, result.dividends.first { it.ticker == "HGLG11" && it.dateIso == "14/11/2026" }.totalValue, 0.01)
        assertEquals(22.0, result.dividends.first { it.ticker == "HGLG11" && it.dateIso == "14/10/2026" }.totalValue, 0.01)
        assertEquals(28.40, result.dividends.first { it.ticker == "ITUB4" }.totalValue, 0.01)

        val templateParsed = SpreadsheetImporter.parseCsv("template.csv", SpreadsheetImporter.generateStandardCsvTemplate())
        assertEquals(5, templateParsed.positions.size)
        assertEquals(3, templateParsed.dividends.size)
    }

    @Test
    fun `valuation calculator computes Bazin ceiling Graham fair price and 5 pillar scores`() {
        val itub = MarketCatalogRepository.catalogAssets.first { it.ticker == "ITUB4" }
        val valResult = com.example.domain.model.ValuationAndComparisonCalculator.computeValuation(itub, targetBazinDyPercent = 6.0)

        val expectedBazin = (itub.price * (itub.dy12m / 100.0)) / 0.06
        assertEquals(expectedBazin, valResult.bazinCeilingPriceBrl ?: 0.0, 0.05)
        assertTrue((valResult.bazinMarginPercent ?: 0.0) > 0.0)
        assertTrue((valResult.grahamFairPriceBrl ?: 0.0) > itub.price)
        assertEquals(5, valResult.pillarScores.asList().size)
        assertTrue(valResult.overallScore in 1.0..100.0)
    }

    @Test
    fun `rebalance advisor allocates new contribution toward underweight classes and lowers HHI`() {
        val heavyStock = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "ITUB4",
            name = "Itaú PN",
            assetClass = AssetClass.ACOES_BR,
            quantity = 200.0,
            averagePrice = 30.0,
            currentPrice = 35.0,
            sector = "Bancos",
            dataComDay = 3,
            dataSourceLabel = "CSV",
            isDemo = false,
            hasMarketPrice = true
        )
        val plan = com.example.domain.model.RebalanceAdvisorCalculator.calculatePlan(
            realPositions = listOf(heavyStock),
            marketAssets = MarketCatalogRepository.catalogAssets,
            rawTargets = mapOf(
                AssetClass.ACOES_BR to 40.0,
                AssetClass.FII to 40.0,
                AssetClass.RENDA_FIXA to 20.0
            ),
            contributionBrl = 3000.0,
            respectHhiCap = true
        )
        assertEquals(10000.0, plan.hhiBefore, 0.5)
        assertTrue(plan.hhiAfter < plan.hhiBefore)
        assertTrue(plan.suggestions.any { it.assetClass == AssetClass.FII })
        assertEquals(3000.0, plan.suggestions.sumOf { it.suggestedAmountBrl }, 5.0)
    }

    @Test
    fun `tax report calculator enforces 20k stock exemption, 20pct FII tax, carry-forward losses, and DARF`() {
        val ops = listOf(
            // Compra ITUB4 1000x a 30 = 30.000
            com.example.data.local.PortfolioOperationEntity(
                id = 1L, portfolioType = PortfolioType.REAL.name, ticker = "ITUB4",
                operationType = OperationType.COMPRA.name, quantity = 1000.0, unitPrice = 30.0,
                totalValue = 30000.0, dateIso = "02/10/2026", notes = "Compra teste", createdAt = 100L
            ),
            // Venda ITUB4 500x a 36 = 18.000 (ISENTO <= 20k, lucro 3.000)
            com.example.data.local.PortfolioOperationEntity(
                id = 2L, portfolioType = PortfolioType.REAL.name, ticker = "ITUB4",
                operationType = OperationType.VENDA.name, quantity = 500.0, unitPrice = 36.0,
                totalValue = 18000.0, dateIso = "10/10/2026", notes = "Venda teste", createdAt = 200L
            ),
            // Compra HGLG11 100x a 150 = 15.000
            com.example.data.local.PortfolioOperationEntity(
                id = 3L, portfolioType = PortfolioType.REAL.name, ticker = "HGLG11",
                operationType = OperationType.COMPRA.name, quantity = 100.0, unitPrice = 150.0,
                totalValue = 15000.0, dateIso = "02/10/2026", notes = "Compra FII teste", createdAt = 300L
            ),
            // Venda HGLG11 50x a 160 = 8.000 (SEM ISENCAO em FII! Lucro 500 -> 20% = R$ 100)
            com.example.data.local.PortfolioOperationEntity(
                id = 4L, portfolioType = PortfolioType.REAL.name, ticker = "HGLG11",
                operationType = OperationType.VENDA.name, quantity = 50.0, unitPrice = 160.0,
                totalValue = 8000.0, dateIso = "15/10/2026", notes = "Venda FII teste", createdAt = 400L
            )
        )

        val reports = com.example.domain.model.TaxReportCalculator.computeMonthlyReports(
            operations = ops,
            realPositions = emptyList(),
            marketAssets = MarketCatalogRepository.catalogAssets,
            initialCarryLossCommonBrl = 500.0,
            initialCarryLossFiiBrl = 100.0
        )

        assertEquals(1, reports.size)
        val oct = reports.first()
        assertTrue(oct.isStockExempt20k)
        assertEquals(0.0, oct.darfCommonBrl, 0.01)
        // Lucro isento em acoes NAO consome prejuizo acumulado comum!
        assertEquals(500.0, oct.endingCarryLossCommonBrl, 0.01)
        // FII: 500 lucro - 100 prejuizo FII = 400 base * 20% = R$ 80,00 DARF
        assertEquals(400.0, oct.taxableFiiBaseBrl, 0.01)
        assertEquals(80.0, oct.darfFiiBrl, 0.01)
        assertEquals(80.0, oct.totalDarfBrl, 0.01)
        assertFalse(oct.isBelowDarfMinimum10Brl)
    }

    @Test
    fun `fundamental ranking filter hides non-matching assets and reveals them when criteria relax`() {
        val defaultCriteria = com.example.domain.model.FundamentalFilterCriteria(
            minDyPercent = 6.0,
            maxPvp = 1.25,
            minDailyLiquidityMillions = 1.5,
            maxInadimplenciaPercent = 3.0,
            minRoePercent = 12.0
        )

        val defaultRanked = com.example.domain.model.ValuationAndComparisonCalculator.filterFundamentalRanking(
            assets = MarketCatalogRepository.catalogAssets,
            criteria = defaultCriteria
        )
        val defaultTickers = defaultRanked.map { it.asset.ticker }.toSet()

        assertTrue("KNCR11" in defaultTickers)
        assertTrue("HGLG11" in defaultTickers)
        assertFalse("WEGE3" in defaultTickers) // DY 1.6% < 6%, P/VP 10.9 > 1.25
        assertFalse("ITUB4" in defaultTickers) // P/VP 1.85 > 1.25
        assertFalse("BBAS3" in defaultTickers) // Inadimplência 3.2% > 3.0%
        assertFalse("SELIC29" in defaultTickers) // Renda Fixa excluída

        val relaxedCriteria = defaultCriteria.copy(
            maxPvp = 2.0,
            maxInadimplenciaPercent = 3.5
        )
        val relaxedTickers = com.example.domain.model.ValuationAndComparisonCalculator.filterFundamentalRanking(
            assets = MarketCatalogRepository.catalogAssets,
            criteria = relaxedCriteria
        ).map { it.asset.ticker }.toSet()

        assertTrue("ITUB4" in relaxedTickers)
        assertTrue("BBAS3" in relaxedTickers)
        assertFalse("WEGE3" in relaxedTickers)
    }

    @Test
    fun `price target evaluator triggers AT_OR_BELOW and AT_OR_ABOVE accurately and ignores disabled or already triggered`() {
        val buyDip = com.example.data.local.PriceTargetAlertEntity(
            id = 1L,
            ticker = "VALE3",
            targetPriceBrl = 60.0,
            condition = com.example.domain.model.PriceAlertCondition.AT_OR_BELOW.code,
            isEnabled = true,
            hasTriggered = false
        )
        val takeProfit = com.example.data.local.PriceTargetAlertEntity(
            id = 2L,
            ticker = "PETR4",
            targetPriceBrl = 40.0,
            condition = com.example.domain.model.PriceAlertCondition.AT_OR_ABOVE.code,
            isEnabled = true,
            hasTriggered = false
        )
        val alreadyTriggered = buyDip.copy(id = 3L, hasTriggered = true)
        val paused = takeProfit.copy(id = 4L, isEnabled = false)

        val triggered = com.example.domain.model.PriceTargetEvaluator.evaluateAlerts(
            alerts = listOf(buyDip, takeProfit, alreadyTriggered, paused),
            quotesByTicker = mapOf(
                "VALE3" to (59.80 to "B3 Oficial"),
                "PETR4" to (40.10 to "Yahoo B3")
            )
        )

        assertEquals(2, triggered.size)
        assertEquals(listOf(1L, 2L), triggered.map { it.alert.id })
        assertFalse(com.example.domain.model.PriceTargetEvaluator.isTargetReached(buyDip, 61.50))
        assertFalse(com.example.domain.model.PriceTargetEvaluator.isTargetReached(takeProfit, 39.20))
        assertEquals(
            com.example.domain.model.PriceAlertCondition.AT_OR_BELOW,
            com.example.domain.model.PriceTargetEvaluator.suggestCondition(58.0, 64.0)
        )
        assertEquals(
            com.example.domain.model.PriceAlertCondition.AT_OR_ABOVE,
            com.example.domain.model.PriceTargetEvaluator.suggestCondition(70.0, 64.0)
        )
    }

    @Test
    fun `dividend monitor computes per-asset monthly received and projected Jan to Dec series accurately`() {
        val refCal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.NOVEMBER, 18, 12, 0, 0)
        }
        val hglg = PortfolioItemView(
            id = 10L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 100.0,
            averagePrice = 155.0,
            currentPrice = 156.40,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val smreCustom = PortfolioItemView(
            id = 11L,
            portfolioType = PortfolioType.REAL,
            ticker = "SMRE11",
            name = "Smart Real Estate FII",
            assetClass = AssetClass.FII,
            quantity = 50.0,
            averagePrice = 55.17,
            currentPrice = 56.30,
            sector = "FIIs",
            dataComDay = 30,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val ops = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 101L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.PROVENTO.name,
                quantity = 100.0,
                unitPrice = 1.10,
                totalValue = 110.0,
                dateIso = "14/10/2026",
                notes = "Rendimento Out",
                createdAt = refCal.timeInMillis - 30L * 24 * 60 * 60 * 1000
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 102L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.PROVENTO.name,
                quantity = 100.0,
                unitPrice = 1.15,
                totalValue = 115.0,
                dateIso = "14/11/2026",
                notes = "Rendimento Nov",
                createdAt = refCal.timeInMillis
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 103L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "SMRE11",
                operationType = OperationType.PROVENTO.name,
                quantity = 50.0,
                unitPrice = 0.60,
                totalValue = 30.0,
                dateIso = "16/10/2026",
                notes = "Rendimento SMRE11",
                createdAt = refCal.timeInMillis - 28L * 24 * 60 * 60 * 1000
            )
        )

        val summary = com.example.domain.model.DividendMonitorCalculator.compute(
            realPositions = listOf(hglg, smreCustom),
            marketAssets = MarketCatalogRepository.catalogAssets,
            operations = ops,
            referenceDateMillis = refCal.timeInMillis,
            selectedYear = 2026
        )

        assertEquals(2026, summary.selectedYear)
        assertTrue(summary.availableYears.containsAll(listOf(2025, 2026, 2027)))
        assertEquals(255.0, summary.receivedYearTotalBrl, 0.01)

        val hglgRow = summary.perAssetRows.first { it.ticker == "HGLG11" }
        assertEquals(12, hglgRow.monthlyPoints.size)
        assertEquals(110.0, hglgRow.receivedForMonth(java.util.Calendar.OCTOBER), 0.01)
        assertEquals(115.0, hglgRow.receivedForMonth(java.util.Calendar.NOVEMBER), 0.01)
        assertEquals(110.0, hglgRow.projectedForMonth(java.util.Calendar.NOVEMBER), 0.01)
        assertEquals(225.0, hglgRow.receivedYearBrl, 0.01)
        assertEquals(1, hglgRow.operationsForMonth(java.util.Calendar.NOVEMBER).size)

        val smreRow = summary.perAssetRows.first { it.ticker == "SMRE11" }
        assertEquals(30.0, smreRow.receivedForMonth(java.util.Calendar.OCTOBER), 0.01)
        assertEquals(30.0, smreRow.projectedForMonth(java.util.Calendar.NOVEMBER), 0.01)
        assertEquals(360.0, smreRow.projectedAnnualBrl, 0.01)

        for (m in 0..11) {
            val sumRec = summary.perAssetRows.sumOf { it.receivedForMonth(m) }
            val sumProj = summary.perAssetRows.sumOf { it.projectedForMonth(m) }
            assertEquals(sumRec, summary.monthlyJanToDec[m].receivedBrl, 0.01)
            assertEquals(sumProj, summary.monthlyJanToDec[m].projectedBrl, 0.01)
        }
    }

    @Test
    fun `dividend date alert evaluator detects upcoming Data-Com and Data-Ex respecting weekends and explicit Data-Ex`() {
        // 28/11/2026 (Saturday) -> Data-Com day 30/11/2026 (Monday, 2 days away) -> derived Data-Ex 01/12/2026 (Tuesday, 3 days away)
        val refCal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.NOVEMBER, 28, 10, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val hglg = PortfolioItemView(
            id = 20L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 20.0,
            averagePrice = 155.0,
            currentPrice = 156.40,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val smre = PortfolioItemView(
            id = 21L,
            portfolioType = PortfolioType.REAL,
            ticker = "SMRE11",
            name = "Smart Real Estate",
            assetClass = AssetClass.FII,
            quantity = 10.0,
            averagePrice = 55.0,
            currentPrice = 56.30,
            sector = "FIIs",
            dataComDay = 30,
            dataSourceLabel = "XLSX",
            isDemo = false,
            hasMarketPrice = true
        )
        val smreQuote = com.example.domain.model.LiveMarketQuote(
            ticker = "SMRE11",
            companyName = "Smart Real Estate",
            price = 56.30,
            changePercent1d = 0.0,
            dataComDay = 30,
            dataExDay = 3,
            lastDividendBrl = 0.60,
            primarySourceLabel = "Investidor10 + Yahoo",
            consultedSources = listOf("Investidor10", "Yahoo Finance"),
            marketTimestampLabel = "28/11/2026 10:00",
            b3PageUrl = "",
            advfnPageUrl = "",
            fetchedAtMillis = refCal.timeInMillis
        )

        val upcomingWithin3Days = com.example.domain.model.DividendDateAlertEvaluator.findUpcomingAlerts(
            realPositions = listOf(hglg, smre),
            marketAssets = MarketCatalogRepository.catalogAssets,
            liveQuotesByTicker = mapOf("SMRE11" to smreQuote),
            leadDays = 3,
            notifyDataCom = true,
            notifyDataEx = true,
            referenceDateMillis = refCal.timeInMillis
        )

        val hglgCom = upcomingWithin3Days.firstOrNull {
            it.ticker == "HGLG11" && it.eventType == com.example.domain.model.DividendDateEventType.DATA_COM
        }
        val hglgEx = upcomingWithin3Days.firstOrNull {
            it.ticker == "HGLG11" && it.eventType == com.example.domain.model.DividendDateEventType.DATA_EX
        }
        val smreCom = upcomingWithin3Days.firstOrNull {
            it.ticker == "SMRE11" && it.eventType == com.example.domain.model.DividendDateEventType.DATA_COM
        }
        val smreExIn3d = upcomingWithin3Days.firstOrNull {
            it.ticker == "SMRE11" && it.eventType == com.example.domain.model.DividendDateEventType.DATA_EX
        }

        org.junit.Assert.assertNotNull(hglgCom)
        assertEquals("30/11/2026", hglgCom!!.eventDateFormatted)
        assertEquals(2, hglgCom.daysUntil)

        org.junit.Assert.assertNotNull(hglgEx)
        assertEquals("01/12/2026", hglgEx!!.eventDateFormatted)
        assertEquals(3, hglgEx.daysUntil)

        org.junit.Assert.assertNotNull(smreCom)
        assertEquals(2, smreCom!!.daysUntil)
        // SMRE11 explicit Data-Ex is 03/12/2026 (5 days away) -> excluded from 3-day window, included in 5-day window
        assertEquals(null, smreExIn3d)

        val upcomingWithin5Days = com.example.domain.model.DividendDateAlertEvaluator.findUpcomingAlerts(
            realPositions = listOf(smre),
            marketAssets = MarketCatalogRepository.catalogAssets,
            liveQuotesByTicker = mapOf("SMRE11" to smreQuote),
            leadDays = 5,
            notifyDataCom = false,
            notifyDataEx = true,
            referenceDateMillis = refCal.timeInMillis
        )
        assertEquals(1, upcomingWithin5Days.size)
        assertEquals("03/12/2026", upcomingWithin5Days.first().eventDateFormatted)
        assertEquals(5, upcomingWithin5Days.first().daysUntil)
        assertEquals(6.0, upcomingWithin5Days.first().projectedDividendBrl, 0.01)
    }

    @Test
    fun `b3 calendar adjusts weekend Data-Com to previous business day, skips Finados holiday for Data-Ex, and parses full CSV dates`() {
        // 30/05/2026 é sábado -> Data-Com B3 deve recuar para sexta-feira 29/05/2026
        val refMay2026 = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.MAY, 25, 9, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val mayCom = com.example.domain.model.DividendDateAlertEvaluator.nextMonthlyOccurrence(refMay2026, 30)
        assertEquals(29, mayCom.get(java.util.Calendar.DAY_OF_MONTH))
        assertEquals(java.util.Calendar.MAY, mayCom.get(java.util.Calendar.MONTH))

        // 30/10/2026 (sexta) -> 31/10 (sáb), 01/11 (dom), 02/11 (Finados) -> Data-Ex 03/11/2026 (terça)
        val refOct2026 = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.OCTOBER, 29, 9, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val novEx = com.example.domain.model.DividendDateAlertEvaluator.nextDataExFromDataCom(refOct2026, 30)
        assertEquals(3, novEx.get(java.util.Calendar.DAY_OF_MONTH))
        assertEquals(java.util.Calendar.NOVEMBER, novEx.get(java.util.Calendar.MONTH))

        // Planilha com datas completas na coluna Data-Com
        assertEquals(30, SpreadsheetImporter.parseDataComDay("30/10/2026"))
        assertEquals(30, SpreadsheetImporter.parseDataComDay("2026-10-30"))
        assertEquals(18, SpreadsheetImporter.parseDataComDay("Dia 18"))
        assertEquals(null, SpreadsheetImporter.parseDataComDay(""))

        // Catálogo corrigido (sem datas fictícias para ações trimestrais e ITUB4/RURA11 no último dia útil)
        val byTicker = MarketCatalogRepository.catalogAssets.associateBy { it.ticker }
        assertEquals(30, byTicker["ITUB4"]?.dataComDay)
        assertEquals(30, byTicker["RURA11"]?.dataComDay)
        assertEquals(18, byTicker["XPML11"]?.dataComDay)
        assertEquals(12, byTicker["VGIA11"]?.dataComDay)
        assertEquals(null, byTicker["BBAS3"]?.dataComDay)
        assertEquals(null, byTicker["TAEE11"]?.dataComDay)
        assertEquals(null, byTicker["WEGE3"]?.dataComDay)
        assertEquals(null, byTicker["EGIE3"]?.dataComDay)
    }

    @Test
    fun `quick update csv template and minimal Ativo Preco Data Dividendos table parse cleanly`() {
        val template = SpreadsheetImporter.generateQuickUpdateCsvTemplate()
        val templateParsed = SpreadsheetImporter.parseCsv("invest_ai_atualizacao.csv", template)

        assertTrue(templateParsed.positions.isEmpty())
        assertEquals(5, templateParsed.quickUpdates.size)
        assertEquals(4, templateParsed.dividends.size)
        val itub = templateParsed.quickUpdates.first { it.ticker == "ITUB4" }
        assertEquals(36.40, itub.price ?: 0.0, 0.001)
        assertEquals(30, itub.dataComDay)
        assertEquals(28.40, itub.dividendAmount ?: 0.0, 0.001)

        // Tabela mínima exatamente com as 4 colunas solicitadas: Ativo;Preço;Data;Dividendos
        val minimalCsv = """
            Ativo;Preço;Data;Dividendos
            ITUB4;37,15;23/11/2026;32,50
            HGLG11;158,90;23/11/2026;
            MXRF11;;14/11/2026;19,20
        """.trimIndent()
        val parsed = SpreadsheetImporter.parseCsv("atualizacao_mensal.csv", minimalCsv)
        assertTrue(parsed.positions.isEmpty())
        assertEquals(3, parsed.quickUpdates.size)
        assertEquals(2, parsed.dividends.size)

        val rowItub = parsed.quickUpdates.first { it.ticker == "ITUB4" }
        assertEquals(37.15, rowItub.price ?: 0.0, 0.001)
        assertEquals("23/11/2026", rowItub.referenceDate)
        assertEquals(32.50, rowItub.dividendAmount ?: 0.0, 0.001)

        val rowHglg = parsed.quickUpdates.first { it.ticker == "HGLG11" }
        assertEquals(158.90, rowHglg.price ?: 0.0, 0.001)
        assertEquals("23/11/2026", rowHglg.referenceDate)
        assertEquals(null, rowHglg.dividendAmount)

        val rowMxrf = parsed.quickUpdates.first { it.ticker == "MXRF11" }
        assertEquals(null, rowMxrf.price)
        assertEquals("14/11/2026", rowMxrf.referenceDate)
        assertEquals(19.20, rowMxrf.dividendAmount ?: 0.0, 0.001)
        assertEquals("14/11/2026", parsed.dividends.first { it.ticker == "MXRF11" }.dateIso)
    }

    @Test
    fun `profitability evolution calculator rebases windows, adds dividends to total return, and computes alpha vs CDI`() {
        val empty = com.example.domain.model.PortfolioProfitabilityCalculator.compute(
            realPositions = emptyList(),
            marketAssets = emptyList(),
            operations = emptyList(),
            benchmarks = emptyList()
        )
        assertTrue(empty.points.isEmpty())

        val refCal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.NOVEMBER, 23, 12, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val positions = listOf(
            PortfolioItemView(
                id = 1L,
                portfolioType = PortfolioType.REAL,
                ticker = "ITUB4",
                name = "Itaú Unibanco PN",
                assetClass = AssetClass.ACOES_BR,
                quantity = 100.0,
                averagePrice = 30.0,
                currentPrice = 36.0,
                sector = "Bancos",
                dataComDay = 30,
                dataSourceLabel = "Teste",
                isDemo = false,
                hasMarketPrice = true
            )
        )
        val operations = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 10L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "ITUB4",
                operationType = OperationType.PROVENTO.name,
                quantity = 1.0,
                unitPrice = 150.0,
                totalValue = 150.0,
                dateIso = "10/11/2026",
                notes = "JCP"
            )
        )
        val benchmarks = listOf(
            com.example.domain.model.BenchmarkSeries(
                name = "CDI (Selic)",
                currentLabel = "+11,0%",
                return12mPercent = 11.0,
                normalizedPoints12m = (0..11).map { 100.0 + it * 1.0 },
                source = "BCB"
            ),
            com.example.domain.model.BenchmarkSeries(
                name = "Ibovespa",
                currentLabel = "+8,0%",
                return12mPercent = 8.0,
                normalizedPoints12m = listOf(100.0, 102.0, 99.0, 101.0, 103.0, 104.0, 102.0, 105.0, 106.0, 107.0, 107.5, 108.0),
                source = "B3"
            )
        )

        val fullYear = com.example.domain.model.PortfolioProfitabilityCalculator.compute(
            realPositions = positions,
            marketAssets = emptyList(),
            operations = operations,
            benchmarks = benchmarks,
            range = com.example.domain.model.ProfitabilityRange.Y1,
            referenceDateMillis = refCal.timeInMillis
        )
        assertEquals(12, fullYear.points.size)
        assertEquals(0.0, fullYear.points.first().portfolioReturnPct, 0.001)
        assertEquals(20.0, fullYear.currentReturnPct, 0.05) // 30 -> 36 = +20%
        assertEquals(25.0, fullYear.totalReturnWithDividendsPct, 0.05) // (3600 + 150)/3000 - 1 = +25%
        assertEquals(11.0, fullYear.cdiReturnPct, 0.05)
        assertEquals(14.0, fullYear.alphaVsCdiPct, 0.05)
        assertEquals(150.0, fullYear.totalDividendsBrl, 0.01)

        val threeMonths = com.example.domain.model.PortfolioProfitabilityCalculator.compute(
            realPositions = positions,
            marketAssets = emptyList(),
            operations = operations,
            benchmarks = benchmarks,
            range = com.example.domain.model.ProfitabilityRange.M3,
            referenceDateMillis = refCal.timeInMillis
        )
        assertEquals(3, threeMonths.points.size)
        assertEquals(0.0, threeMonths.points.first().portfolioReturnPct, 0.001)
        assertEquals(0.0, threeMonths.points.first().cdiReturnPct, 0.001)
    }

    @Test
    fun `non-cyclical assets do not receive G1-G4 DataComGroup across domain models, dividend monitor, and CSV import`() {
        assertEquals(DataComGroup.G4, DataComGroup.fromDay(30, isCyclical = true))
        assertEquals(null, DataComGroup.fromDay(30, isCyclical = false))
        assertEquals(null, DataComGroup.fromDay(5, isCyclical = false))

        val cyclicalPos = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 10.0,
            averagePrice = 155.0,
            currentPrice = 156.40,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "Manual",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = true
        )
        val nonCyclicalPos = PortfolioItemView(
            id = 2L,
            portfolioType = PortfolioType.REAL,
            ticker = "WEGE3",
            name = "WEG ON",
            assetClass = AssetClass.ACOES_BR,
            quantity = 50.0,
            averagePrice = 42.0,
            currentPrice = 52.90,
            sector = "Bens Industriais",
            dataComDay = 22,
            dataSourceLabel = "Manual",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = false
        )

        assertEquals(DataComGroup.G4, cyclicalPos.dataComGroup)
        assertEquals(null, nonCyclicalPos.dataComGroup)

        val summary = com.example.domain.model.DividendMonitorCalculator.compute(
            realPositions = listOf(cyclicalPos, nonCyclicalPos),
            marketAssets = MarketCatalogRepository.catalogAssets,
            operations = emptyList()
        )
        val hglgRow = summary.perAssetRows.first { it.ticker == "HGLG11" }
        val wegeRow = summary.perAssetRows.first { it.ticker == "WEGE3" }
        assertTrue(hglgRow.isCyclical)
        assertEquals(DataComGroup.G4, hglgRow.dataComGroup)
        assertFalse(wegeRow.isCyclical)
        assertEquals(null, wegeRow.dataComGroup)

        val csv = """
            Ticker;Nome;Classe;Quantidade;Preço Médio;Preço Atual;Setor;Data-Com;Cíclico
            HGLG11;Pátria Logística;FII;10;155,00;156,40;Logística;30;Sim
            WEGE3;WEG ON;Ações BR;50;42,00;52,90;Industrial;22;Não
        """.trimIndent()
        val parsed = SpreadsheetImporter.parseCsv("ciclicos.csv", csv)
        assertEquals(2, parsed.positions.size)
        assertTrue(parsed.positions.first { it.ticker == "HGLG11" }.isCyclical)
        assertFalse(parsed.positions.first { it.ticker == "WEGE3" }.isCyclical)
    }

    @Test
    fun `order screenshot helpers sanitize tickers, statuses, dates, and build deterministic refs`() {
        assertEquals("SMRE11", com.example.domain.model.OrderScreenshotJsonParser.sanitizeTicker("|${'$'}MRE11"))
        assertEquals("VALE3", com.example.domain.model.OrderScreenshotJsonParser.sanitizeTicker("VALE3F"))
        assertEquals("TRXF11", com.example.domain.model.OrderScreenshotJsonParser.sanitizeTicker(" trxf11 "))
        assertTrue(com.example.domain.model.OrderScreenshotJsonParser.isExecutedStatus("Executada"))
        assertFalse(com.example.domain.model.OrderScreenshotJsonParser.isExecutedStatus("Cancelada"))
        assertEquals("23/11/2026", com.example.domain.model.OrderScreenshotJsonParser.normalizeBrazilianDate("2026-11-23"))
        assertEquals("23/11/2026", com.example.domain.model.OrderScreenshotJsonParser.normalizeBrazilianDate("23/11/26"))

        val draft = com.example.domain.model.RecognizedOrderDraft(
            ticker = "TRXF11",
            operationType = OperationType.COMPRA,
            quantity = 5.0,
            unitPrice = 52.92,
            totalValue = 264.60,
            dateIso = "23/11/2026",
            timeLabel = "14:13:21"
        )
        assertTrue(draft.isReadyToLaunch)
        assertEquals(264.60, draft.computedTotalValue, 0.01)
        assertTrue(draft.buildExternalRefId().startsWith("PRINT:TRXF11:COMPRA:23/11/2026:14:13:21:"))
    }

    @Test
    fun `smart alert evaluator triggers sharp swings respecting direction and same-day cooldown`() {
        val anyAlert = com.example.data.local.AssetSwingAlertEntity(
            id = 1L,
            ticker = "MTRE3",
            thresholdPercent = 5.0,
            direction = com.example.domain.model.SwingDirection.ANY.code,
            isEnabled = true
        )
        val upOnly = anyAlert.copy(id = 2L, direction = com.example.domain.model.SwingDirection.SURGE_UP.code)
        val downOnly = anyAlert.copy(id = 3L, direction = com.example.domain.model.SwingDirection.DROP_DOWN.code)
        val alreadyFiredToday = anyAlert.copy(id = 4L, lastTriggeredDayKey = "2026-11-23")
        val disabled = anyAlert.copy(id = 5L, isEnabled = false)

        assertTrue(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(anyAlert, 5.2, "2026-11-23"))
        assertTrue(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(anyAlert, -5.0, "2026-11-23"))
        assertFalse(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(anyAlert, 4.9, "2026-11-23"))

        assertTrue(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(upOnly, 6.1, "2026-11-23"))
        assertFalse(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(upOnly, -8.5, "2026-11-23"))

        assertTrue(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(downOnly, -5.4, "2026-11-23"))
        assertFalse(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(downOnly, 7.2, "2026-11-23"))

        // Cooldown evita spam no mesmo dia, mas libera no dia seguinte
        assertFalse(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(alreadyFiredToday, 9.0, "2026-11-23"))
        assertTrue(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(alreadyFiredToday, 9.0, "2026-11-24"))
        assertFalse(com.example.domain.model.SmartAlertEvaluator.isSharpSwingTriggered(disabled, 12.0, "2026-11-23"))
    }

    @Test
    fun `smart alert evaluator computes progress and trigger state for all investment goal types`() {
        val hglg = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 100.0,
            averagePrice = 150.0,
            currentPrice = 160.0,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "Manual",
            isDemo = false,
            hasMarketPrice = true
        )

        val equityGoal = com.example.data.local.InvestmentGoalEntity(
            title = "Patrimônio 100k",
            goalType = com.example.domain.model.InvestmentGoalType.TOTAL_EQUITY.code,
            targetValue = 100_000.0
        )
        val equitySnap = com.example.domain.model.SmartAlertEvaluator.computeGoalProgress(
            goal = equityGoal,
            totalEquityBrl = 105_000.0,
            estimatedMonthlyDividendsBrl = 850.0,
            realPositions = listOf(hglg)
        )
        assertTrue(equitySnap.isReached)
        assertEquals(1.0f, equitySnap.progressFraction, 0.001f)

        val divGoal = com.example.data.local.InvestmentGoalEntity(
            title = "Renda 1k/mês",
            goalType = com.example.domain.model.InvestmentGoalType.MONTHLY_DIVIDENDS.code,
            targetValue = 1_000.0
        )
        val divSnap = com.example.domain.model.SmartAlertEvaluator.computeGoalProgress(
            goal = divGoal,
            totalEquityBrl = 50_000.0,
            estimatedMonthlyDividendsBrl = 500.0,
            realPositions = listOf(hglg)
        )
        assertFalse(divSnap.isReached)
        assertEquals(50.0, divSnap.progressPercent, 0.01)

        val assetValGoal = com.example.data.local.InvestmentGoalEntity(
            title = "R$ 15k em HGLG11",
            goalType = com.example.domain.model.InvestmentGoalType.ASSET_POSITION_VALUE.code,
            ticker = "HGLG11",
            targetValue = 15_000.0
        )
        val assetValSnap = com.example.domain.model.SmartAlertEvaluator.computeGoalProgress(
            goal = assetValGoal,
            totalEquityBrl = 50_000.0,
            estimatedMonthlyDividendsBrl = 500.0,
            realPositions = listOf(hglg)
        )
        assertTrue(assetValSnap.isReached)
        assertEquals(16_000.0, assetValSnap.currentValue, 0.01)

        val assetQtyGoal = com.example.data.local.InvestmentGoalEntity(
            title = "100 cotas HGLG11",
            goalType = com.example.domain.model.InvestmentGoalType.ASSET_QUANTITY.code,
            ticker = "HGLG11",
            targetValue = 100.0
        )
        val assetQtySnap = com.example.domain.model.SmartAlertEvaluator.computeGoalProgress(
            goal = assetQtyGoal,
            totalEquityBrl = 50_000.0,
            estimatedMonthlyDividendsBrl = 500.0,
            realPositions = listOf(hglg)
        )
        assertTrue(assetQtySnap.isReached)
        assertEquals(100.0, assetQtySnap.currentValue, 0.01)
    }

    @Test
    fun `cloud asset mapping and Gemini executive audit prompt preserve Firestore indicators, cyclical flag, and prior insights`() {
        assertEquals("PETR4", com.example.domain.model.CloudAsset.normalizeAssetDocId(" petr4 "))
        assertEquals("HGLG11", com.example.domain.model.CloudAsset.normalizeAssetDocId("HGLG11"))

        val pos = PortfolioItemView(
            id = 5L,
            portfolioType = PortfolioType.REAL,
            ticker = "WEGE3",
            name = "WEG ON",
            assetClass = AssetClass.ACOES_BR,
            quantity = 40.0,
            averagePrice = 42.0,
            currentPrice = 52.90,
            sector = "Bens Industriais",
            dataComDay = 22,
            dataSourceLabel = "Carteira Real B3",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = false
        )
        val market = MarketCatalogRepository.catalogAssets.first { it.ticker == "WEGE3" }
        val cloudAsset = com.example.domain.model.CloudAsset.fromLocalData(
            position = pos,
            marketAsset = market,
            userId = "uid_test"
        )

        assertEquals("WEGE3", cloudAsset.id)
        assertEquals("WEGE3", cloudAsset.ticker)
        assertFalse(cloudAsset.cyclical)
        assertEquals(null, cloudAsset.resolvedDataComGroup())
        assertEquals(40.0 * 52.90, cloudAsset.totalPositionBrl(), 0.01)

        val priorInsight = com.example.data.repository.CloudAgentInsight(
            id = "ins_1",
            userId = "uid_test",
            agentRole = "ANALISTA",
            ticker = "WEGE3",
            conclusion = "Manter",
            confidence = 82L,
            thesis = "ROE elevado e expansão internacional consistente."
        )
        val prompt = com.example.data.repository.GeminiFirestoreAssetAuditService.buildExecutiveAuditPrompt(
            asset = cloudAsset,
            relatedInsights = listOf(priorInsight)
        )
        assertTrue(prompt.contains("Ticker: WEGE3"))
        assertTrue(prompt.contains("Ativo não cíclico (sem enquadramento em grupos G1–G4)"))
        assertTrue(prompt.contains("PARECERES ANTERIORES NO FIRESTORE"))
        assertTrue(prompt.contains("ROE elevado e expansão internacional consistente."))
    }

    @Test
    fun `B3BrokerageSpecMapper resolves real Genial SINACOR B3 RV and BMF specifications to tickers`() {
        val mapper = com.example.domain.model.B3BrokerageSpecMapper
        val expectedMappings = mapOf(
            "ALLOS ON ED NM" to "ALOS3",
            "FII IRIM CI" to "IRIM11",
            "FII HECTARE CI" to "HCTR11",
            "FII EXES CI" to "EXES11",
            "FII SMRE CI ER" to "SMRE11",
            "FII DEVANT CI ER" to "DEVA11",
            "FII BTG AGRO CI" to "BTAL11",
            "FIAGRO BTAG CI" to "BTAG11",
            "VULCABRAS ON NM" to "VULC3",
            "FII MAUA RE CI" to "MCRE11",
            "WIZ CO ON NM" to "WIZC3",
            "MINERVA ON NM" to "BEEF3",
            "KLABIN S/A ON N2" to "KLBN3",
            "DEXXOS PAR ON N1" to "DEXP3",
            "FII BTHF CI" to "BTHF11",
            "FII RIZA AKN CI" to "RZAK11",
            "B3 ON NM" to "B3SA3",
            "SCHULZ PN" to "SHUL4",
            "MITRE REALTY ON NM" to "MTRE3",
            "CURY S/A ON NM" to "CURY3",
            "CAIXA SEGURI ON ED NM" to "CXSE3",
            "TENDA ON NM" to "TEND3",
            "CARTESIA FII CI" to "CACR11",
            "FII REC REND CI" to "RECR11",
            "FII EQI RECE CI" to "EQIR11",
            "LAVVI ON NM" to "LAVV3",
            "ISA ENERGIA PN EJ N1" to "ISAE4",
            "CEA MODAS ON NM" to "CEAB3",
            "COPEL ON NM" to "CPLE3",
            "FIAGRO ECO CI" to "EGAF11",
            "FII RB YIELD CI" to "RBHY11",
            "WIN Z26" to "WINZ26",
            "WDO F27" to "WDOF27"
        )

        expectedMappings.forEach { (spec, expectedTicker) ->
            assertEquals("Falha ao mapear '$spec'", expectedTicker, mapper.resolveTicker("", spec))
        }
        assertTrue(mapper.isFuturesTicker("WINZ26"))
        assertTrue(mapper.isFuturesTicker("WDOF27"))
        assertFalse(mapper.isFuturesTicker("ALOS3"))
        assertFalse(mapper.isFuturesTicker("DEVA11"))
    }

    @Test
    fun `OrderScreenshotJsonParser consolidates B3 partial fills and preserves BMF futures BRL adjustments`() {
        val partial1 = com.example.domain.model.RecognizedOrderDraft(
            ticker = "ALOS3",
            operationType = com.example.domain.model.OperationType.COMPRA,
            quantity = 2.0,
            unitPrice = 26.90,
            totalValue = 53.80,
            dateIso = "12/11/2026",
            specificationTitle = "ALLOS ON NM",
            noteNumber = "1656",
            marketSegment = "FRACIONARIO",
            isDayTrade = false
        )
        val partial2 = com.example.domain.model.RecognizedOrderDraft(
            ticker = "ALOS3",
            operationType = com.example.domain.model.OperationType.COMPRA,
            quantity = 3.0,
            unitPrice = 27.00,
            totalValue = 81.00,
            dateIso = "12/11/2026",
            specificationTitle = "ALLOS ON NM",
            noteNumber = "1656",
            marketSegment = "FRACIONARIO",
            isDayTrade = false
        )
        val devaDt = com.example.domain.model.RecognizedOrderDraft(
            ticker = "DEVA11",
            operationType = com.example.domain.model.OperationType.VENDA,
            quantity = 10.0,
            unitPrice = 24.50,
            totalValue = 245.00,
            dateIso = "16/11/2026",
            specificationTitle = "FII DEVANT CI ER",
            noteNumber = "2104",
            marketSegment = "VISTA",
            isDayTrade = true
        )

        val consolidated = com.example.domain.model.OrderScreenshotJsonParser.consolidatePartialFills(
            listOf(partial1, partial2, devaDt)
        )
        assertEquals(2, consolidated.size)

        val alos = consolidated.first { it.ticker == "ALOS3" }
        assertEquals(5.0, alos.quantity, 0.001)
        assertEquals(26.96, alos.unitPrice, 0.001) // (2*26.90 + 3*27.00) / 5
        assertEquals(134.80, alos.computedTotalValue, 0.01)
        assertTrue(alos.buildExternalRefId().startsWith("NOTA:1656:ALOS3:COMPRA:"))
        assertTrue(alos.notes.contains("Consolidado de 2 execuções parciais"))

        val deva = consolidated.first { it.ticker == "DEVA11" }
        assertTrue(deva.isDayTrade)
        assertTrue(deva.buildExternalRefId().contains(":DT:"))

        // BM&F Futuros: unitPrice em pontos (167.625) NÃO pode ser multiplicado por contratos no totalValue em reais (49,60)
        val win = com.example.domain.model.RecognizedOrderDraft(
            ticker = "WINZ26",
            operationType = com.example.domain.model.OperationType.VENDA,
            quantity = 2.0,
            unitPrice = 167625.0,
            totalValue = 49.60,
            dateIso = "03/11/2026",
            specificationTitle = "WIN Z26 16/12/2026",
            noteNumber = "534005",
            marketSegment = "BMF_FUTUROS",
            isDayTrade = true
        )
        assertTrue(win.isFuturesContract)
        assertEquals(167625.0, win.unitPrice, 0.01)
        assertEquals(49.60, win.computedTotalValue, 0.01)
        assertTrue(win.isReadyToLaunch)
        assertTrue(win.buildExternalRefId().startsWith("NOTA:534005:WINZ26:VENDA:03/11/2026:DT:"))
    }

    @Test
    fun `resolveAppCheckMode uses debug token in Debug builds and reCAPTCHA Enterprise in Release builds`() {
        // 1. Emulador / Harness AI Studio (Debug com token injetado via Intent) -> DEBUG_TOKEN
        assertEquals(
            com.example.ai.AppCheckProviderMode.DEBUG_TOKEN,
            com.example.ai.resolveAppCheckMode(
                isDebugBuild = true,
                intentDebugToken = "12345678-aaaa-bbbb-cccc-1234567890ab",
                recaptchaSiteKey = "6Lc2ZB0uAAAAAEFDwmkJPffRvbjNMf14qpKja0Wy"
            )
        )

        // 2. APK Debug instalado manualmente em aparelho físico (sem token via Intent) -> DEBUG_TOKEN
        // (reCAPTCHA Enterprise/Play Integrity recusam APKs debug sideloaded; Debug Token é obrigatório)
        assertEquals(
            com.example.ai.AppCheckProviderMode.DEBUG_TOKEN,
            com.example.ai.resolveAppCheckMode(
                isDebugBuild = true,
                intentDebugToken = null,
                recaptchaSiteKey = "6Lc2ZB0uAAAAAEFDwmkJPffRvbjNMf14qpKja0Wy"
            )
        )

        // 3. Build Release -> sempre RECAPTCHA_ENTERPRISE
        assertEquals(
            com.example.ai.AppCheckProviderMode.RECAPTCHA_ENTERPRISE,
            com.example.ai.resolveAppCheckMode(
                isDebugBuild = false,
                intentDebugToken = "ignored-in-release",
                recaptchaSiteKey = "6Lc2ZB0uAAAAAEFDwmkJPffRvbjNMf14qpKja0Wy"
            )
        )

        // 4. Detecção de erros relacionados ao Firebase App Check e parse de TTL
        assertTrue(com.example.ai.isAppCheckRelatedError("Firebase App Check token is invalid."))
        assertTrue(com.example.ai.isAppCheckRelatedError("HTTP 403 App attestation failed"))
        assertFalse(com.example.ai.isAppCheckRelatedError("Tempo esgotado ao ler o PDF"))
        assertEquals(3_600_000L, com.example.ai.parseAppCheckTtlMillis("3600s"))
        assertEquals(1_800_500L, com.example.ai.parseAppCheckTtlMillis("1800.5s"))
        assertEquals(3_600_000L, com.example.ai.parseAppCheckTtlMillis(null))
    }

    @Test
    fun `dividend history engine enforces mutually exclusive statuses, isCyclical projections, independent KPIs, filters, and CSV export`() {
        val refYmd = Triple(2026, 11, 10) // 10/11/2026

        val recurringFii = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "EGAF11",
            name = "Ecoagro FIAGRO",
            assetClass = AssetClass.FIAGRO,
            quantity = 25.0,
            averagePrice = 80.38,
            currentPrice = 70.99,
            sector = "Fiagro",
            dataComDay = 10,
            dataSourceLabel = "Carteira",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = true
        )
        val nonRecurringStock = PortfolioItemView(
            id = 2L,
            portfolioType = PortfolioType.REAL,
            ticker = "WEGE3",
            name = "WEG ON",
            assetClass = AssetClass.ACOES_BR,
            quantity = 10.0,
            averagePrice = 40.0,
            currentPrice = 45.0,
            sector = "Indústria",
            dataComDay = null,
            dataSourceLabel = "Carteira",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = false
        )

        val liveQuotes = mapOf(
            "EGAF11" to com.example.domain.model.LiveMarketQuote(
                ticker = "EGAF11",
                companyName = "Ecoagro",
                price = 70.99,
                changePercent1d = 0.2,
                lastDividendBrl = 0.82,
                dataComDay = 10,
                paymentDay = 17,
                primarySourceLabel = "B3 Oficial",
                consultedSources = listOf("B3 Oficial"),
                marketTimestampLabel = "10/11/2026",
                b3PageUrl = "",
                advfnPageUrl = "",
                fetchedAtMillis = 1_763_000_000_000L
            )
        )

        val persistedEvents = listOf(
            com.example.data.local.DividendEventEntity(
                id = 10L,
                assetTicker = "EGAF11",
                eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FIAGRO.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                exDate = "10/10/2026",
                paymentDate = "17/10/2026",
                unitAmount = 0.82,
                quantityReference = 25.0,
                totalAmount = 20.50,
                source = "Manual"
            ),
            com.example.data.local.DividendEventEntity(
                id = 11L,
                assetTicker = "EGAF11",
                eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FIAGRO.name,
                status = com.example.domain.model.DividendStatus.CONFIRMED.name,
                exDate = "10/11/2026",
                paymentDate = "17/11/2026",
                unitAmount = 0.85,
                quantityReference = 25.0,
                totalAmount = 21.25,
                source = "AutoSync"
            ),
            // Ativo cadastrado apenas com dividendo (sem posição na carteira)
            com.example.data.local.DividendEventEntity(
                id = 12L,
                assetTicker = "DIVONLY11",
                eventType = com.example.domain.model.DividendEventType.DIVIDENDO.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                exDate = "05/10/2026",
                paymentDate = "15/10/2026",
                unitAmount = 1.00,
                quantityReference = 10.0,
                totalAmount = 10.00,
                source = "Manual"
            ),
            // Evento cancelado deve ficar oculto por padrão
            com.example.data.local.DividendEventEntity(
                id = 13L,
                assetTicker = "EGAF11",
                eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FIAGRO.name,
                status = com.example.domain.model.DividendStatus.CANCELLED.name,
                exDate = "10/09/2026",
                paymentDate = "17/09/2026",
                unitAmount = 0.80,
                quantityReference = 25.0,
                totalAmount = 20.00,
                source = "Manual"
            )
        )

        val snap = com.example.domain.model.DividendHistoryEngine.buildSnapshot(
            persistedEvents = persistedEvents,
            realPositions = listOf(recurringFii, nonRecurringStock),
            marketAssets = MarketCatalogRepository.catalogAssets,
            liveQuotesByTicker = liveQuotes,
            filter = com.example.domain.model.DividendFilterState(period = com.example.domain.model.DividendPeriodFilter.ALL),
            referenceYmd = refYmd,
            projectionHorizonMonths = 4
        )

        // Totais independentes (nunca mistura Recebido com Confirmado ou Projetado)
        assertEquals(30.50, snap.totalReceivedBrl, 0.01) // 20.50 + 10.00
        assertEquals(21.25, snap.totalConfirmedBrl, 0.01)
        assertEquals(2, snap.receivedPaymentsCount)
        assertEquals(1, snap.confirmedPaymentsCount)

        // Novembro já tem CONFIRMADO de EGAF11 -> projeção só existe para Dez/2026, Jan/2027, Fev/2027 (3 meses)
        val egafProjected = snap.filteredEvents.filter {
            it.assetTicker == "EGAF11" && it.status == com.example.domain.model.DividendStatus.PROJECTED
        }
        assertEquals(3, egafProjected.size)
        assertEquals(20.50 * 3, snap.totalProjectedBrl, 0.01)

        // WEGE3 tem isCyclical == false -> ZERO projeções automáticas
        assertTrue(snap.filteredEvents.none { it.assetTicker == "WEGE3" && it.status == com.example.domain.model.DividendStatus.PROJECTED })

        // Evento cancelado oculto por padrão
        assertTrue(snap.filteredEvents.none { it.status == com.example.domain.model.DividendStatus.CANCELLED })

        // DIVONLY11 detectado como ticker apenas de dividendos
        assertTrue("DIVONLY11" in snap.dividendOnlyTickers)

        // Próximo pagamento prioriza CONFIRMADO (17/11/2026)
        assertEquals("17/11/2026", snap.nextExpectedPayment?.paymentDate)
        assertEquals(com.example.domain.model.DividendStatus.CONFIRMED, snap.nextExpectedPayment?.status)

        // Filtro por status RECEIVED retorna apenas os 2 recebidos e zera confirmado/projetado no snapshot filtrado
        val onlyReceived = com.example.domain.model.DividendHistoryEngine.buildSnapshot(
            persistedEvents = persistedEvents,
            realPositions = listOf(recurringFii, nonRecurringStock),
            marketAssets = MarketCatalogRepository.catalogAssets,
            liveQuotesByTicker = liveQuotes,
            filter = com.example.domain.model.DividendFilterState(
                period = com.example.domain.model.DividendPeriodFilter.ALL,
                selectedStatus = com.example.domain.model.DividendStatus.RECEIVED
            ),
            referenceYmd = refYmd
        )
        assertEquals(2, onlyReceived.filteredEvents.size)
        assertEquals(30.50, onlyReceived.totalReceivedBrl, 0.01)
        assertEquals(0.0, onlyReceived.totalConfirmedBrl, 0.01)
        assertEquals(0.0, onlyReceived.totalProjectedBrl, 0.01)

        // Exportação CSV respeita exatamente os eventos filtrados
        val csv = com.example.domain.model.DividendHistoryEngine.exportFilteredCsv(onlyReceived.filteredEvents)
        assertTrue(csv.contains("Data-Com;Data Pagamento;Ativo;Tipo;Valor por Cota;Quantidade;Valor Total;Status;Fonte;Observacoes"))
        assertTrue(csv.contains("EGAF11"))
        assertTrue(csv.contains("DIVONLY11"))
    }

    @Test
    fun `recalculatePositionFromOperations recalculates weighted average price and quantity after BUY and SELL edits`() {
        val ops = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 1L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "ITUB4",
                operationType = OperationType.COMPRA.name,
                quantity = 100.0,
                unitPrice = 30.0,
                totalValue = 3000.0,
                dateIso = "10/01/2026",
                notes = "Compra 1"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 2L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "ITUB4",
                operationType = OperationType.COMPRA.name,
                quantity = 100.0,
                unitPrice = 40.0,
                totalValue = 4000.0,
                dateIso = "15/02/2026",
                notes = "Compra 2"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 3L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "ITUB4",
                operationType = OperationType.VENDA.name,
                quantity = 50.0,
                unitPrice = 42.0,
                totalValue = 2100.0,
                dateIso = "20/03/2026",
                notes = "Venda parcial"
            )
        )

        val res = com.example.domain.model.DividendHistoryEngine.recalculatePositionFromOperations(null, ops)
        assertTrue(res.hadBuyOrSellOperations)
        assertEquals(150.0, res.quantity, 0.001)
        // PM ponderado após 100@30 + 100@40 = 35.00; venda parcial mantém PM = 35.00
        assertEquals(35.0, res.averagePrice, 0.001)
    }

    @Test
    fun `AssetDetailCalculator computes card indicators, average price steps, filtered orders, and equity evolution`() {
        val egaf = PortfolioItemView(
            id = 50L,
            portfolioType = PortfolioType.REAL,
            ticker = "EGAF11",
            name = "Ecoagro I Fiagro",
            assetClass = AssetClass.FIAGRO,
            quantity = 25.0,
            averagePrice = 80.38,
            currentPrice = 70.99,
            sector = "Fiagro",
            dataComDay = 5,
            dataSourceLabel = "Manual",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = true
        )
        val divEvent = com.example.data.local.DividendEventEntity(
            id = 10L,
            assetTicker = "EGAF11",
            eventType = com.example.domain.model.DividendEventType.DIVIDENDO.name,
            status = com.example.domain.model.DividendStatus.RECEIVED.name,
            exDate = "05/11/2026",
            paymentDate = "15/11/2026",
            unitAmount = 0.82,
            quantityReference = 25.0,
            totalAmount = 20.50,
            source = "Manual"
        )
        val indicators = com.example.domain.model.AssetDetailCalculator.computeCardIndicators(
            pos = egaf,
            catalogAsset = null,
            liveQuote = null,
            dividendEvents = listOf(divEvent),
            referenceYmd = Triple(2026, 11, 24)
        )
        assertEquals(0.82, indicators.dividendValueBrl ?: 0.0, 0.001)
        assertEquals("Pago", indicators.dividendStatusLabel)
        assertEquals("15/11/2026", indicators.dividendDateLabel)
        assertTrue(indicators.dividendDateIsEffective)
        assertTrue(indicators.sparklinePoints.size >= 4)

        val ops = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 1L, portfolioType = PortfolioType.REAL.name, ticker = "EGAF11",
                operationType = OperationType.COMPRA.name, quantity = 10.0, unitPrice = 85.0,
                totalValue = 850.0, dateIso = "10/09/2026", notes = "Compra 1"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 2L, portfolioType = PortfolioType.REAL.name, ticker = "EGAF11",
                operationType = OperationType.COMPRA.name, quantity = 20.0, unitPrice = 78.0,
                totalValue = 1560.0, dateIso = "05/11/2026", notes = "Compra 2"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 3L, portfolioType = PortfolioType.REAL.name, ticker = "EGAF11",
                operationType = OperationType.VENDA.name, quantity = 5.0, unitPrice = 72.0,
                totalValue = 360.0, dateIso = "18/11/2026", notes = "Venda parcial"
            )
        )
        val steps = com.example.domain.model.AssetDetailCalculator.buildAveragePriceTimeline(ops)
        assertEquals(3, steps.size)
        assertEquals(85.0, steps[0].resultingAveragePrice, 0.001)
        // (10*85 + 20*78) / 30 = 2410 / 30 = 80.3333
        assertEquals(80.3333, steps[1].resultingAveragePrice, 0.01)
        // Venda parcial preserva o PM e reduz quantidade para 25
        assertEquals(25.0, steps[2].accumulatedQuantity, 0.001)
        assertEquals(80.3333, steps[2].resultingAveragePrice, 0.01)

        val buysLast30d = com.example.domain.model.AssetDetailCalculator.filterOperations(
            operations = ops,
            ticker = "EGAF11",
            typeFilter = com.example.domain.model.OrderHistoryFilter.BUY,
            periodFilter = com.example.domain.model.OrderPeriodFilter.LAST_30D,
            referenceYmd = Triple(2026, 11, 24)
        )
        assertEquals(1, buysLast30d.size)
        assertEquals(2L, buysLast30d.first().id)

        val equity = com.example.domain.model.AssetDetailCalculator.buildEquityEvolution(egaf, steps, null)
        assertEquals(4, equity.size)
        assertEquals("Atual", equity.last().label)
        assertEquals(25.0 * 70.99, equity.last().marketValueBrl, 0.01)
    }

    @Test
    fun `assets launch without G1-G4 group and MonthlyDividendClassifier assigns group ONLY when monthly dividends are confirmed`() {
        // 1) Lançamento padrão (entidade e importação CSV sem coluna Cíclico) nasce SEM classificação de grupo
        val launchedEntity = com.example.data.local.PortfolioPositionEntity(
            portfolioType = PortfolioType.REAL.name,
            ticker = "PETR4",
            name = "Petrobras PN",
            assetClass = AssetClass.ACOES_BR.name,
            quantity = 100.0,
            averagePrice = 36.0,
            currentPrice = 38.0,
            hasMarketPrice = true,
            sector = "Petróleo",
            dataSourceLabel = "Manual"
        )
        assertFalse(launchedEntity.isCyclical)
        assertEquals(null, DataComGroup.fromDay(launchedEntity.dataComDay, launchedEntity.isCyclical))

        val csvWithoutCyclical = """
            Ticker;Nome;Classe;Quantidade;Preço Médio;Preço Atual;Setor;Data-Com
            PETR4;Petrobras PN;Ações BR;100;36,00;38,00;Petróleo;15
            EGAF11;Ecoagro;FIAGRO;25;80,00;71,00;Fiagro;5
        """.trimIndent()
        val parsed = SpreadsheetImporter.parseCsv("sem_grupo.csv", csvWithoutCyclical)
        assertEquals(2, parsed.positions.size)
        assertTrue(parsed.positions.all { !it.isCyclical })

        // 2) Pagador trimestral (4/12 meses) NÃO recebe grupo mesmo com dataComDay preenchido
        val quarterlyQuote = com.example.domain.model.LiveMarketQuote(
            ticker = "BBAS3",
            companyName = "Banco do Brasil",
            price = 28.50,
            changePercent1d = 0.4,
            dividendConsistencyMonths = 4,
            dividendHistory6m = listOf(0.0, 0.45, 0.0, 0.0, 0.48, 0.0),
            dataComDay = 30,
            primarySourceLabel = "Brapi",
            consultedSources = listOf("Brapi"),
            fetchedAtMillis = 1_763_650_000_000L,
            marketTimestampLabel = "24/11/2026",
            b3PageUrl = "",
            advfnPageUrl = ""
        )
        val quarterlyEval = com.example.domain.model.MonthlyDividendClassifier.evaluate(
            ticker = "BBAS3",
            liveQuote = quarterlyQuote
        )
        assertFalse(quarterlyEval.paysMonthlyDividends)
        assertEquals(null, quarterlyEval.group)

        // 3) Pagador mensal ao vivo (12/12 meses, Data-Com dia 5) recebe Grupo G1
        val monthlyQuote = quarterlyQuote.copy(
            ticker = "EGAF11",
            companyName = "Ecoagro I Fiagro",
            dividendConsistencyMonths = 12,
            dividendHistory6m = listOf(0.80, 0.81, 0.82, 0.80, 0.82, 0.82),
            dataComDay = 5
        )
        val monthlyEval = com.example.domain.model.MonthlyDividendClassifier.evaluate(
            ticker = "EGAF11",
            liveQuote = monthlyQuote
        )
        assertTrue(monthlyEval.paysMonthlyDividends)
        assertEquals(5, monthlyEval.resolvedDataComDay)
        assertEquals(DataComGroup.G1, monthlyEval.group)

        // 4) Pagador mensal identificado pelo histórico real do usuário (3 meses consecutivos) -> Grupo G3 (dia 18)
        val consecutiveEvents = listOf(
            com.example.data.local.DividendEventEntity(
                id = 1L, assetTicker = "XPML11", eventType = com.example.domain.model.DividendEventType.DIVIDENDO.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                exDate = "18/09/2026", paymentDate = "25/09/2026", unitAmount = 0.92, quantityReference = 10.0, totalAmount = 9.20
            ),
            com.example.data.local.DividendEventEntity(
                id = 2L, assetTicker = "XPML11", eventType = com.example.domain.model.DividendEventType.DIVIDENDO.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                exDate = "18/10/2026", paymentDate = "25/10/2026", unitAmount = 0.92, quantityReference = 10.0, totalAmount = 9.20
            ),
            com.example.data.local.DividendEventEntity(
                id = 3L, assetTicker = "XPML11", eventType = com.example.domain.model.DividendEventType.DIVIDENDO.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                exDate = "18/11/2026", paymentDate = "25/11/2026", unitAmount = 0.92, quantityReference = 10.0, totalAmount = 9.20
            )
        )
        val historyEval = com.example.domain.model.MonthlyDividendClassifier.evaluate(
            ticker = "XPML11",
            dividendEvents = consecutiveEvents
        )
        assertTrue(historyEval.paysMonthlyDividends)
        assertEquals(18, historyEval.resolvedDataComDay)
        assertEquals(DataComGroup.G3, historyEval.group)

        // 5) Histórico trimestral do usuário (Mar, Jun, Set) NÃO classifica como mensal
        val quarterlyUserEvents = listOf(
            consecutiveEvents[0].copy(id = 4L, assetTicker = "TAEE11", exDate = "10/03/2026", paymentDate = "20/03/2026"),
            consecutiveEvents[0].copy(id = 5L, assetTicker = "TAEE11", exDate = "10/06/2026", paymentDate = "20/06/2026"),
            consecutiveEvents[0].copy(id = 6L, assetTicker = "TAEE11", exDate = "10/09/2026", paymentDate = "20/09/2026")
        )
        val quarterlyHistoryEval = com.example.domain.model.MonthlyDividendClassifier.evaluate(
            ticker = "TAEE11",
            dividendEvents = quarterlyUserEvents
        )
        assertFalse(quarterlyHistoryEval.paysMonthlyDividends)
        assertEquals(null, quarterlyHistoryEval.group)
    }

    @Test
    fun `OrderScreenshotRecognizer detects PDF with BOM or octet-stream MIME, modern image formats, and rejects spreadsheets`() {
        // 1) PDF padrão sem extensão e com MIME genérico application/octet-stream
        val rawPdf = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".toByteArray(Charsets.US_ASCII)
        val (pdfKind, pdfMime) = com.example.data.repository.OrderScreenshotRecognizer.detectDocumentKindAndMime(
            bytes = rawPdf,
            displayName = "document:1000421",
            resolverMime = "application/octet-stream"
        )
        assertEquals(com.example.data.repository.BrokerageDocumentKind.PDF, pdfKind)
        assertEquals("application/pdf", pdfMime)

        // 2) PDF precedido de UTF-8 BOM + espaços (válido segundo ISO 32000 nos primeiros 1024 bytes)
        val bomPdf = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), ' '.code.toByte(), '\n'.code.toByte()) + rawPdf
        assertTrue(com.example.data.repository.OrderScreenshotRecognizer.containsPdfHeader(bomPdf))
        val (bomKind, _) = com.example.data.repository.OrderScreenshotRecognizer.detectDocumentKindAndMime(
            bytes = bomPdf,
            displayName = "NotaCorretagem_01-11-26.PDF",
            resolverMime = ""
        )
        assertEquals(com.example.data.repository.BrokerageDocumentKind.PDF, bomKind)

        // 3) Imagem HEIC (comum em aparelhos Samsung Galaxy) detectada pelos magic bytes ftypheic
        val heicHeader = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte()
        )
        val (heicKind, heicMime) = com.example.data.repository.OrderScreenshotRecognizer.detectDocumentKindAndMime(
            bytes = heicHeader,
            displayName = "IMG_20261124.heic",
            resolverMime = "application/octet-stream"
        )
        assertEquals(com.example.data.repository.BrokerageDocumentKind.IMAGE, heicKind)
        assertEquals("image/heic", heicMime)

        // 4) Imagem PNG / JPEG / WebP detectadas pelos magic bytes
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        assertEquals("image/png", com.example.data.repository.OrderScreenshotRecognizer.detectImageMimeFromBytes(pngHeader))
        val jpgHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg", com.example.data.repository.OrderScreenshotRecognizer.detectImageMimeFromBytes(jpgHeader))

        // 5) Planilha CSV rejeitada com segurança (sem cair no decoder de imagem)
        val csvBytes = "Ticker,Quantidade,PrecoMedio\nPETR4,100,35.50\n".toByteArray(Charsets.UTF_8)
        val (csvKind, _) = com.example.data.repository.OrderScreenshotRecognizer.detectDocumentKindAndMime(
            bytes = csvBytes,
            displayName = "carteira.csv",
            resolverMime = "text/csv"
        )
        assertEquals(com.example.data.repository.BrokerageDocumentKind.UNSUPPORTED, csvKind)
    }

    @Test
    fun `B3BrokerageSpecMapper resolves B3 ISIN codes and RBHY11 PFRM3 ALLD3 specs deterministically`() {
        assertEquals("ALLD3", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRALLDACNOR3"))
        assertEquals("PETR4", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRPETRACNPR6"))
        assertEquals("EXES11", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BREXESCTF006"))
        assertEquals("RBHY11", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRRBHYCTF005"))
        assertEquals("CURY3", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRCURYACNOR3"))
        assertEquals("MTRE3", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRMTREACNOR6"))
        assertEquals("DEXP3", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRDEXPACNOR1"))
        assertEquals("CXSE3", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRCXSEACNOR7"))
        assertEquals("BEEF3", com.example.domain.model.B3BrokerageSpecMapper.resolveIsin("BRBEEFACNOR6"))

        // Specs from SINACOR brokerage notes
        assertEquals("RBHY11", com.example.domain.model.B3BrokerageSpecMapper.resolveTicker("FII RB YIELD CI"))
        assertEquals("BTAL11", com.example.domain.model.B3BrokerageSpecMapper.resolveTicker("FII BTG AGRO CI"))
        assertEquals("BTAG11", com.example.domain.model.B3BrokerageSpecMapper.resolveTicker("FIAGRO BTAG CI"))
        assertEquals("PFRM3", com.example.domain.model.B3BrokerageSpecMapper.resolveTicker("PROFARMA ON NM"))
        assertEquals("ALLD3", com.example.domain.model.B3BrokerageSpecMapper.resolveTicker("ALLIED ON NM"))
        assertEquals("EXES11", com.example.domain.model.B3BrokerageSpecMapper.resolveTicker("FII EXES CTF BR EXES - BREXESCTF006"))
    }

    @Test
    fun `GeminiResilience falls back to gemini-3_5-flash-lite on 503 high demand and 429 quota exceeded and formats Portuguese errors`() = kotlinx.coroutines.runBlocking {
        com.example.ai.GeminiResilience.clearCooldownsForTest()

        // 1) Retry duration parsing
        assertEquals(64_351_000L, com.example.ai.GeminiResilience.parseRetryDurationMillis("Please retry in 17h52m31.558s."))
        assertEquals(45_000L, com.example.ai.GeminiResilience.parseRetryDurationMillis("retry in 45s"))

        // 2) 503 high demand triggers fallback to secondary model
        val primaryId = com.example.data.repository.GeminiTaskModel.GENERAL.modelId
        val fastId = com.example.data.repository.GeminiTaskModel.FAST.modelId
        val triedModels503 = mutableListOf<String>()
        val result503 = com.example.ai.GeminiResilience.executeWithFallback(
            preferredModelId = primaryId
        ) { modelId ->
            triedModels503.add(modelId)
            if (modelId == primaryId) {
                throw IllegalStateException("This model is currently experiencing high demand. Spikes in demand are usually temporary.")
            }
            "ok-from-$modelId"
        }
        assertEquals("ok-from-$fastId", result503)
        assertEquals(listOf(primaryId, fastId), triedModels503)

        // 3) 429 quota exceeded marks primary in cooldown so next call goes straight to fallback first
        com.example.ai.GeminiResilience.clearCooldownsForTest()
        val firstQuotaCalls = mutableListOf<String>()
        val resQuota = com.example.ai.GeminiResilience.executeWithFallback(
            preferredModelId = primaryId
        ) { modelId ->
            firstQuotaCalls.add(modelId)
            if (modelId == primaryId) {
                throw IllegalStateException("Quota exceeded for metric: generate_content_free_tier_requests, limit: 20. Please retry in 17h52m31s.")
            }
            "fallback-ok"
        }
        assertEquals("fallback-ok", resQuota)
        assertEquals(2, firstQuotaCalls.size)

        val secondCalls = mutableListOf<String>()
        com.example.ai.GeminiResilience.executeWithFallback(
            preferredModelId = primaryId
        ) { modelId ->
            secondCalls.add(modelId)
            "direct-fallback"
        }
        assertEquals(listOf(fastId), secondCalls)

        // 4) Actionable Portuguese error formatting preserves technical detail
        val formatted429 = com.example.ai.formatFirebaseAiError(
            IllegalStateException("You exceeded your current quota (limit: 20, Free Tier). Please retry in 17h52m31s."),
            "Fallback"
        )
        assertTrue(formatted429.contains("cota gratuita do Gemini"))
        assertTrue(formatted429.contains("17h 52min"))
        assertTrue(formatted429.contains("sem consumir cota da IA"))

        val formatted503 = com.example.ai.formatFirebaseAiError(
            IllegalStateException("This model is currently experiencing high demand. Please try again later."),
            "Fallback"
        )
        assertTrue(formatted503.contains("alta demanda"))
        com.example.ai.GeminiResilience.clearCooldownsForTest()
    }

    @Test
    fun `LocalBrokeragePdfParser parses SINACOR B3 notes and brokerage statements deterministically without AI quota`() {
        // 1) Synthetic SINACOR B3 RV Listado page with partial fills and Obs flags
        val sinacorPage = """
            NOTA DE NEGOCIAÇÃO
            Nr. nota   Folha   Data pregão
            1656       1       12/11/2026
            GENIAL INSTITUCIONAL CCTVM S/A
            Negócios realizados
            Q  Negociação        C/V  Tipo mercado  Prazo  Especificação do título        Obs.  Quantidade  Preço / Ajuste  Valor Operação / Ajuste  D/C
            B3 RV LISTADOC FRACIONARIO PROFARMA ON NM @# 5 6,80 34,00 D
            B3 RV LISTADOC FRACIONARIO PROFARMA ON NM @# 5 6,90 34,50 D
            B3 RV LISTADOV FRACIONARIO FII RB YIELD CI D# 2 88,50 177,00 C
            Total CBLC 68,50 D
            Total Bovespa / Soma 0,15 D
            Líquido para 16/11/2026 108,35 C
        """.trimIndent()

        val sinacorResult = com.example.domain.model.LocalBrokeragePdfParser.parsePages(listOf(sinacorPage))
        org.junit.Assert.assertNotNull(sinacorResult)
        assertEquals("NOTA_B3", sinacorResult!!.documentKind)
        assertTrue(sinacorResult.parsedLocally)
        assertEquals(1, sinacorResult.notesCount)
        assertEquals(2, sinacorResult.orders.size)

        val pfrm = sinacorResult.orders.first { it.ticker == "PFRM3" }
        assertEquals(OperationType.COMPRA, pfrm.operationType)
        assertEquals(10.0, pfrm.quantity, 0.001)
        assertEquals(6.85, pfrm.unitPrice, 0.001)
        assertEquals(68.50, pfrm.totalValue, 0.01)
        assertEquals("12/11/2026", pfrm.dateIso)
        assertEquals("1656", pfrm.noteNumber)

        val rbhy = sinacorResult.orders.first { it.ticker == "RBHY11" }
        assertEquals(OperationType.VENDA, rbhy.operationType)
        assertEquals(2.0, rbhy.quantity, 0.001)
        assertEquals(88.50, rbhy.unitPrice, 0.001)
        assertTrue(rbhy.isDayTrade)

        // 2) Synthetic brokerage account statement (Extrato de conta corrente - formato Genial)
        val statementPage = """
            Genial Investimentos
            Extrato de conta corrente
            Saldo final do período
            R $ 1 .0 1 9 ,0 4
            Seg 30 nov 2026
            Rendimentos +R$ 42,50
            Rendimento Brexesctf006 200 0,00
            Rendimentos +R$ 15,80
            Dividendos Bralldacnor3 100 0,00
            Rendimentos +R$ 28,10
            Juros S/ Capital Brpetracnpr6 50 4,21
            Rendimentos -R$ 28,10
            Estorno de dividendos Brpetracnpr6 50 0,00
            Operações em bolsa -R$ 68,50
            Nota 1656
            Saldo Em Conta Remunerado +R$ 1.019,04
        """.trimIndent()

        val stmtResult = com.example.domain.model.LocalBrokeragePdfParser.parsePages(listOf(statementPage))
        org.junit.Assert.assertNotNull(stmtResult)
        assertEquals("EXTRATO_PROVENTOS", stmtResult!!.documentKind)
        assertTrue(stmtResult.parsedLocally)
        assertTrue(stmtResult.isAccountStatement)
        assertEquals(1019.04, stmtResult.endingCashBalanceBrl ?: 0.0, 0.01)
        assertEquals(3, stmtResult.orders.size)
        assertTrue(stmtResult.orders.all { it.operationType == OperationType.PROVENTO && it.dateIso == "30/11/2026" })
        assertEquals(setOf("EXES11", "ALLD3", "PETR4"), stmtResult.orders.map { it.ticker }.toSet())
    }

    @Test
    fun `LocalPdfTextExtractor decodes minimal uncompressed and FlateDecode PDF streams`() {
        val streamBody = "BT /F1 12 Tf 72 720 Td (NOTA DE NEGOCIACAO 1656) Tj ET"
        val deflater = java.util.zip.Deflater()
        deflater.setInput(streamBody.toByteArray(Charsets.ISO_8859_1))
        deflater.finish()
        val buf = ByteArray(512)
        val compressedLen = deflater.deflate(buf)
        deflater.end()
        val compressed = buf.copyOf(compressedLen)

        val baos = java.io.ByteArrayOutputStream()
        fun w(s: String) = baos.write(s.toByteArray(Charsets.ISO_8859_1))
        w("%PDF-1.4\n")
        w("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
        w("2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n")
        w("3 0 obj << /Type /Page /Parent 2 0 R /Contents 4 0 R >> endobj\n")
        w("4 0 obj << /Length ${compressed.size} /Filter /FlateDecode >>\nstream\n")
        baos.write(compressed)
        w("\nendstream\nendobj\n%%EOF")

        val pages = com.example.data.importexport.LocalPdfTextExtractor.extractPages(baos.toByteArray())
        assertEquals(1, pages.size)
        assertTrue(pages.first().contains("NOTA DE NEGOCIACAO 1656"))
    }

    @Test
    fun `eligible quantity at Data-Com close excludes buys made after Data-Com and subtracts earlier sells`() {
        val ops = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 1L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.COMPRA.name,
                quantity = 50.0,
                unitPrice = 155.0,
                totalValue = 7750.0,
                dateIso = "2026-10-10",
                notes = "Compra 1"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 2L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.COMPRA.name,
                quantity = 20.0,
                unitPrice = 156.0,
                totalValue = 3120.0,
                dateIso = "2026-10-30", // Exatamente no dia da Data-Com -> ELEGÍVEL
                notes = "Compra no dia Data-Com"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 3L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.VENDA.name,
                quantity = 10.0,
                unitPrice = 158.0,
                totalValue = 1580.0,
                dateIso = "2026-10-20", // Venda antes da Data-Com -> subtrai
                notes = "Venda parcial"
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 4L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.COMPRA.name,
                quantity = 100.0,
                unitPrice = 154.0,
                totalValue = 15400.0,
                dateIso = "2026-11-03", // Compra APÓS Data-Com (na Data-Ex) -> só conta no próximo evento
                notes = "Compra após Data-Com"
            )
        )

        val eligibleOct = com.example.domain.model.DividendAnalyticsEngine.computeEligibleQuantityAtDataCom(
            ticker = "HGLG11",
            dataComDateRaw = "30/10/2026",
            operations = ops,
            fallbackPositionQuantity = 160.0
        )
        assertEquals(60.0, eligibleOct, 0.0001)

        // Próximo evento (Data-Com 30/11/2026) já inclui a compra de 03/11
        val eligibleNov = com.example.domain.model.DividendAnalyticsEngine.computeEligibleQuantityAtDataCom(
            ticker = "HGLG11",
            dataComDateRaw = "2026-11-30",
            operations = ops,
            fallbackPositionQuantity = 160.0
        )
        assertEquals(160.0, eligibleNov, 0.0001)
    }

    @Test
    fun `gross and net cents calculation applies configurable JCP IRRF with BigDecimal and exempts dividends and FIIs`() {
        val jcp15 = com.example.domain.model.DividendAnalyticsEngine.computeGrossAndNetCents(
            eventType = com.example.domain.model.DividendEventType.JCP,
            unitAmount = 1.00,
            quantity = 100.0,
            jcpIrrfRatePercent = 15.0
        )
        assertEquals(10000L, jcp15.grossCents)
        assertEquals(1500L, jcp15.irrfCents)
        assertEquals(8500L, jcp15.netCents)
        assertEquals(85.0, jcp15.netBrl, 0.001)

        val jcp20 = com.example.domain.model.DividendAnalyticsEngine.computeGrossAndNetCents(
            eventType = com.example.domain.model.DividendEventType.JCP,
            unitAmount = 0.50,
            quantity = 200.0,
            jcpIrrfRatePercent = 20.0
        )
        assertEquals(10000L, jcp20.grossCents)
        assertEquals(2000L, jcp20.irrfCents)
        assertEquals(8000L, jcp20.netCents)

        val fiiExempt = com.example.domain.model.DividendAnalyticsEngine.computeGrossAndNetCents(
            eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FII,
            unitAmount = 1.10,
            quantity = 100.0,
            jcpIrrfRatePercent = 15.0
        )
        assertEquals(11000L, fiiExempt.grossCents)
        assertEquals(0L, fiiExempt.irrfCents)
        assertEquals(11000L, fiiExempt.netCents)
    }

    @Test
    fun `B3CalendarUtils adjusts Data-Ex and payment dates across weekends and holidays in America Sao Paulo`() {
        // Data-Com sexta 30/10/2026 -> 31/10 (sáb), 01/11 (dom), 02/11 (Finados) -> Data-Ex terça 03/11/2026
        val comOct30 = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2026, java.util.Calendar.OCTOBER, 30)
        val exNov = com.example.domain.model.B3CalendarUtils.nextB3BusinessDayAfter(comOct30)
        assertEquals("2026-11-03", com.example.domain.model.B3CalendarUtils.formatIso(exNov))

        // Pagamento caindo no domingo 15/11/2026 -> avança para segunda 16/11/2026
        val paySun = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2026, java.util.Calendar.NOVEMBER, 15)
        val adjustedPay = com.example.domain.model.B3CalendarUtils.adjustToNextOrSameB3BusinessDay(paySun)
        assertEquals("2026-11-16", com.example.domain.model.B3CalendarUtils.formatIso(adjustedPay))

        // Janela de rotação calcula comprar até, vender a partir de, yield do evento e dias até pagamento
        val refMillis = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2026, java.util.Calendar.OCTOBER, 27).timeInMillis
        val window = com.example.domain.model.DividendAnalyticsEngine.computeRotationWindow(
            dataComDateRaw = "2026-10-30",
            exDateRaw = "",
            paymentDateRaw = "2026-11-16",
            unitAmount = 1.50,
            currentPriceBrl = 150.0,
            referenceMillis = refMillis
        )
        assertEquals("2026-10-30", window.buyUntilDateIso)
        assertEquals("2026-11-03", window.sellFromDateIso)
        assertEquals(1.0, window.eventYieldPercent, 0.001)
        assertEquals(3, window.daysUntilDataCom)
        assertEquals(20, window.daysUntilPayment)
    }

    @Test
    fun `statistical projection radar infers monthly and quarterly profiles, median, confidence, G1-G4 rule, and avoids duplicating confirmed cycles`() {
        val refCal = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2026, java.util.Calendar.NOVEMBER, 20)
        val hglgPos = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 100.0,
            averagePrice = 155.0,
            currentPrice = 160.0,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "Manual",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = true
        )
        val bbasPos = PortfolioItemView(
            id = 2L,
            portfolioType = PortfolioType.REAL,
            ticker = "BBAS3",
            name = "Banco do Brasil",
            assetClass = AssetClass.ACOES_BR,
            quantity = 200.0,
            averagePrice = 25.0,
            currentPrice = 28.0,
            sector = "Bancos",
            dataComDay = null,
            dataSourceLabel = "Manual",
            isDemo = false,
            hasMarketPrice = true,
            isCyclical = false
        )

        // 12 meses de histórico mensal consistente para HGLG11 (Nov/2025..Out/2026) + evento real CONFIRMADO em Dez/2026
        val events = mutableListOf<com.example.data.local.DividendEventEntity>()
        var idSeq = 1L
        for (offset in 0 until 12) {
            val cal = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2025, java.util.Calendar.NOVEMBER, 14)
            cal.add(java.util.Calendar.MONTH, offset)
            val comCal = (cal.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -14) }
            val unit = if (offset == 11) 1.20 else 1.10
            events.add(
                com.example.data.local.DividendEventEntity(
                    id = idSeq++,
                    assetTicker = "HGLG11",
                    eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FII.name,
                    status = com.example.domain.model.DividendStatus.RECEIVED.name,
                    exDate = com.example.domain.model.B3CalendarUtils.formatBr(comCal),
                    paymentDate = com.example.domain.model.B3CalendarUtils.formatBr(cal),
                    dataComDateIso = com.example.domain.model.B3CalendarUtils.formatIso(comCal),
                    paymentDateIso = com.example.domain.model.B3CalendarUtils.formatIso(cal),
                    unitAmount = unit,
                    quantityReference = 100.0,
                    totalAmount = unit * 100.0,
                    source = "Manual"
                )
            )
        }
        // Evento real já CONFIRMADO em Dez/2026 -> Radar NÃO pode duplicar esse ciclo!
        events.add(
            com.example.data.local.DividendEventEntity(
                id = idSeq++,
                assetTicker = "HGLG11",
                eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FII.name,
                status = com.example.domain.model.DividendStatus.CONFIRMED.name,
                exDate = "01/12/2026",
                paymentDate = "14/12/2026",
                dataComDateIso = "2026-11-30",
                paymentDateIso = "2026-12-14",
                unitAmount = 1.15,
                quantityReference = 100.0,
                totalAmount = 115.0,
                source = "Brapi"
            )
        )

        // 15 meses de histórico trimestral para BBAS3 (não-mensal -> grupo deve ser null!)
        listOf(
            "2025-08-20" to 0.45,
            "2025-11-20" to 0.50,
            "2026-02-20" to 0.48,
            "2026-05-20" to 0.52,
            "2026-08-20" to 0.49
        ).forEach { (payIso, unit) ->
            val payCal = com.example.domain.model.B3CalendarUtils.parseFlexibleDateToCalendar(payIso)!!
            val comCal = (payCal.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -10) }
            events.add(
                com.example.data.local.DividendEventEntity(
                    id = idSeq++,
                    assetTicker = "BBAS3",
                    eventType = com.example.domain.model.DividendEventType.JCP.name,
                    status = com.example.domain.model.DividendStatus.RECEIVED.name,
                    exDate = com.example.domain.model.B3CalendarUtils.formatBr(comCal),
                    paymentDate = com.example.domain.model.B3CalendarUtils.formatBr(payCal),
                    dataComDateIso = com.example.domain.model.B3CalendarUtils.formatIso(comCal),
                    paymentDateIso = payIso,
                    unitAmount = unit,
                    quantityReference = 200.0,
                    totalAmount = unit * 200.0,
                    source = "Manual"
                )
            )
        }

        val profiles = com.example.domain.model.DividendProjectionRadar.analyzeAndGenerateProjections(
            events = events,
            realPositions = listOf(hglgPos, bbasPos),
            operations = emptyList(),
            jcpIrrfRatePercent = 15.0,
            referenceMillis = refCal.timeInMillis,
            horizonMonths = 3
        )

        val hglgProfile = profiles.first { it.ticker == "HGLG11" }
        assertEquals(com.example.domain.model.DividendFrequency.MENSAL, hglgProfile.frequency)
        assertEquals(1.10, hglgProfile.expectedUnitAmountBrl, 0.001)
        assertEquals(com.example.domain.model.ProjectionConfidence.ALTA, hglgProfile.confidence)
        org.junit.Assert.assertNotNull(hglgProfile.dataComGroup)
        // Ciclo 2026-12 já tem evento CONFIRMADO, então não foi duplicado nas projeções
        assertTrue(hglgProfile.nextProjectedEvents.none { it.cycleKey == "HGLG11|2026-12" })
        assertTrue(hglgProfile.nextProjectedEvents.isNotEmpty())

        val bbasProfile = profiles.first { it.ticker == "BBAS3" }
        assertEquals(com.example.domain.model.DividendFrequency.TRIMESTRAL, bbasProfile.frequency)
        assertEquals(null, bbasProfile.dataComGroup) // NÃO-MENSAL nunca recebe grupo G1–G4
        assertEquals(0.49, bbasProfile.expectedUnitAmountBrl, 0.001)
        assertTrue(bbasProfile.nextProjectedEvents.all { it.amounts.irrfCents > 0L })
    }

    @Test
    fun `PAYMENT_DAY alert evaluator and ProfitChartEndpointValidator work safely`() {
        // Alerta de dia de pagamento (D-0 e D-1)
        val refPay = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2026, java.util.Calendar.DECEMBER, 14)
        val confirmedEvent = com.example.data.local.DividendEventEntity(
            id = 500L,
            assetTicker = "MXRF11",
            eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FII.name,
            status = com.example.domain.model.DividendStatus.CONFIRMED.name,
            exDate = "01/12/2026",
            paymentDate = "14/12/2026",
            dataComDateIso = "2026-11-30",
            exDateIso = "2026-12-01",
            paymentDateIso = "2026-12-14",
            unitAmount = 0.10,
            quantityReference = 500.0,
            totalAmount = 50.0
        )
        val payAlerts = com.example.domain.model.DividendDateAlertEvaluator.findUpcomingAlerts(
            realPositions = emptyList(),
            marketAssets = emptyList(),
            liveQuotesByTicker = emptyMap(),
            leadDays = 3,
            notifyDataCom = false,
            notifyDataEx = false,
            notifyPaymentDay = true,
            persistedEvents = listOf(confirmedEvent),
            referenceDateMillis = refPay.timeInMillis
        )
        assertEquals(1, payAlerts.size)
        assertEquals(com.example.domain.model.DividendDateEventType.PAYMENT_DAY, payAlerts.first().eventType)
        assertEquals(0, payAlerts.first().daysUntil)

        // Validador de segurança do ProfitChart: permite HTTPS público e HTTP privado LAN, bloqueia HTTP público
        assertTrue(com.example.data.repository.ProfitChartEndpointValidator.validateUrl("https://api.exemplo.com/profit").isSuccess)
        assertTrue(com.example.data.repository.ProfitChartEndpointValidator.validateUrl("http://192.168.1.50:8080/profit").isSuccess)
        assertFalse(com.example.data.repository.ProfitChartEndpointValidator.validateUrl("http://public-server.example.com/profit").isSuccess)
    }

    @Test
    fun `activity report builder filters by period, ticker, and aggregates operations, dividends, audit logs and positions`() {
        val refCal = com.example.domain.model.B3CalendarUtils.calendarSaoPaulo(2026, java.util.Calendar.DECEMBER, 5)
        val refMillis = refCal.timeInMillis
        val tenDaysAgoMillis = refMillis - 10L * 24L * 60L * 60L * 1000L
        val sixtyDaysAgoMillis = refMillis - 60L * 24L * 60L * 60L * 1000L

        val hglgPos = PortfolioItemView(
            id = 1L,
            portfolioType = PortfolioType.REAL,
            ticker = "HGLG11",
            name = "Pátria Logística",
            assetClass = AssetClass.FII,
            quantity = 20.0,
            averagePrice = 155.0,
            currentPrice = 160.0,
            sector = "Logística",
            dataComDay = 30,
            dataSourceLabel = "Importação",
            isDemo = false,
            hasMarketPrice = true
        )
        val itubPos = PortfolioItemView(
            id = 2L,
            portfolioType = PortfolioType.REAL,
            ticker = "ITUB4",
            name = "Itaú Unibanco PN",
            assetClass = AssetClass.ACOES_BR,
            quantity = 100.0,
            averagePrice = 32.0,
            currentPrice = 35.0,
            sector = "Bancos",
            dataComDay = 30,
            dataSourceLabel = "Importação",
            isDemo = false,
            hasMarketPrice = true
        )

        val ops = listOf(
            com.example.data.local.PortfolioOperationEntity(
                id = 1L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.COMPRA.name,
                quantity = 10.0,
                unitPrice = 155.0,
                totalValue = 1550.0,
                dateIso = "2026-11-25",
                notes = "Aporte mensal",
                createdAt = tenDaysAgoMillis
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 2L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "ITUB4",
                operationType = OperationType.VENDA.name,
                quantity = 20.0,
                unitPrice = 35.0,
                totalValue = 700.0,
                dateIso = "2026-12-01",
                notes = "Realização parcial",
                createdAt = refMillis
            ),
            com.example.data.local.PortfolioOperationEntity(
                id = 3L,
                portfolioType = PortfolioType.REAL.name,
                ticker = "HGLG11",
                operationType = OperationType.COMPRA.name,
                quantity = 10.0,
                unitPrice = 150.0,
                totalValue = 1500.0,
                dateIso = "2026-09-10",
                notes = "Compra antiga",
                createdAt = sixtyDaysAgoMillis
            )
        )

        val dividends = listOf(
            com.example.data.local.DividendEventEntity(
                id = 10L,
                assetTicker = "HGLG11",
                eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FII.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                dataComDateIso = "2026-10-30",
                paymentDateIso = "2026-11-16",
                unitAmount = 1.10,
                quantityReference = 20.0,
                totalAmount = 22.0,
                grossTotalCents = 2200L,
                netTotalCents = 2200L,
                source = "Manual"
            ),
            com.example.data.local.DividendEventEntity(
                id = 11L,
                assetTicker = "ITUB4",
                eventType = com.example.domain.model.DividendEventType.JCP.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                dataComDateIso = "2026-10-30",
                paymentDateIso = "2026-12-01",
                unitAmount = 1.00,
                quantityReference = 100.0,
                totalAmount = 100.0,
                irrfRatePercent = 15.0,
                source = "Brapi"
            ),
            com.example.data.local.DividendEventEntity(
                id = 12L,
                assetTicker = "HGLG11",
                eventType = com.example.domain.model.DividendEventType.RENDIMENTO_FII.name,
                status = com.example.domain.model.DividendStatus.RECEIVED.name,
                paymentDateIso = "2026-11-20",
                totalAmount = 99.0,
                isDeleted = true
            )
        )

        val audits = listOf(
            com.example.data.local.FinancialAuditLogEntity(
                id = 100L,
                entityType = "OPERATION",
                entityId = 1L,
                ticker = "HGLG11",
                actionType = "CREATE",
                newStatus = "ATIVO",
                newSummary = "Compra de 10 HGLG11",
                changedAt = tenDaysAgoMillis
            ),
            com.example.data.local.FinancialAuditLogEntity(
                id = 101L,
                entityType = "OPERATION",
                entityId = 3L,
                ticker = "HGLG11",
                actionType = "CREATE",
                newStatus = "ATIVO",
                newSummary = "Compra antiga",
                changedAt = sixtyDaysAgoMillis
            )
        )

        val state = com.example.ui.viewmodel.InvestDashboardState(
            realPositions = listOf(hglgPos, itubPos),
            realHhi = HhiRiskReport.calculate(listOf(hglgPos, itubPos), 1200.0),
            operations = ops,
            dividendEvents = dividends,
            financialAuditLogs = audits
        )

        // Janela 30 dias: ignora operação e auditoria de 60+ dias atrás e exclui provento deletado
        val report30d = com.example.domain.model.ActivityReportBuilder.build(
            state = state,
            config = com.example.domain.model.ActivityReportConfig(
                period = com.example.domain.model.ActivityReportPeriod.LAST_30D
            ),
            referenceMillis = refMillis
        )
        assertEquals(2, report30d.operations.size)
        assertEquals(1550.0, report30d.totalBoughtBrl, 0.01)
        assertEquals(700.0, report30d.totalSoldBrl, 0.01)
        assertEquals(-850.0, report30d.netOperationsFlowBrl, 0.01)
        assertEquals(2, report30d.dividends.size)
        assertEquals(122.0, report30d.receivedDividendsGrossBrl, 0.01)
        // 22.00 (FII isento) + 85.00 (JCP líquido 15% IRRF) = 107.00
        assertEquals(107.0, report30d.receivedDividendsNetBrl, 0.01)
        assertEquals(1, report30d.auditLogs.size)
        assertEquals(2, report30d.positions.size)

        // Todo o histórico + filtro de ticker HGLG11
        val reportAllHglg = com.example.domain.model.ActivityReportBuilder.build(
            state = state,
            config = com.example.domain.model.ActivityReportConfig(
                period = com.example.domain.model.ActivityReportPeriod.ALL,
                tickerFilter = "HGLG11"
            ),
            referenceMillis = refMillis
        )
        assertEquals(2, reportAllHglg.operations.size)
        assertEquals(3050.0, reportAllHglg.totalBoughtBrl, 0.01)
        assertEquals(0.0, reportAllHglg.totalSoldBrl, 0.01)
        assertEquals(1, reportAllHglg.dividends.size)
        assertEquals(22.0, reportAllHglg.receivedDividendsNetBrl, 0.01)
        assertEquals(2, reportAllHglg.auditLogs.size)
        assertEquals(1, reportAllHglg.positions.size)
        assertEquals("HGLG11", reportAllHglg.positions.first().ticker)
    }
}





