package com.example.data.repository

import com.example.ai.GeminiResilience
import com.example.domain.model.AiAgentRole
import com.example.domain.model.AiConclusion
import com.example.domain.model.AiRecommendation
import com.example.domain.model.HhiRiskReport
import com.example.domain.model.MarketAsset
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Implementação oficial usando Firebase AI Logic (`Firebase.ai`) com suporte a:
 * 1. Pareceres estruturados em JSON (`gemini-3.8-flash` + `responseSchema`).
 * 2. Chat multi-turno com streaming (`startChat` + `sendMessageStream`) e seleção de modelo por tarefa.
 * Respeita integralmente o consentimento explícito antes de incluir dados da carteira pessoal.
 */
class FirebaseAiRepository : AiRepository {
    override val isLiveGeminiEnabled: Boolean = true

    private val recommendationSchema = Schema.obj(
        properties = mapOf(
            "tese" to Schema.string(description = "Tese de investimento clara e objetiva em português do Brasil"),
            "dadosUtilizados" to Schema.string(description = "Resumo exato dos dados utilizados na análise"),
            "dataBase" to Schema.string(description = "Data-base dos dados analisados"),
            "fonteConsultada" to Schema.string(description = "Fontes priorizando B3, CVM, Banco Central, ANBIMA e RI"),
            "indicadoresRelevantes" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "nome" to Schema.string(description = "Nome do indicador"),
                        "valor" to Schema.string(description = "Valor formatado")
                    )
                ),
                description = "Lista de indicadores relevantes analisados"
            ),
            "riscosIdentificados" to Schema.array(
                items = Schema.string(),
                description = "Lista dos principais riscos identificados"
            ),
            "cenarioOtimista" to Schema.string(description = "Descrição do cenário otimista"),
            "cenarioBase" to Schema.string(description = "Descrição do cenário base"),
            "cenarioPessimista" to Schema.string(description = "Descrição do cenário pessimista"),
            "nivelConfianca" to Schema.integer(description = "Nível de confiança de 0 a 100"),
            "conclusao" to Schema.enumeration(
                values = listOf("COMPRAR", "MANTER", "VENDER", "AGUARDAR"),
                description = "Conclusão final do agente"
            )
        )
    )

    private val baseSystemInstruction = content {
        text(
            "Você é um assistente especialista da plataforma INVEST AI (Brasil), atuando conforme o papel solicitado " +
                "(Analista, Gestor ou Auditor). Priorize B3, CVM, Banco Central, ANBIMA e Relações com Investidores (RI). " +
                "Nunca invente cotações, posições, datas-base ou fontes; quando um ativo usar dados demonstrativos, " +
                "deixe isso explícito. Nunca execute ordens financeiras, nunca peça senhas bancárias e só considere " +
                "métricas pessoais se explicitamente autorizadas na mensagem. Responda exclusivamente em português do Brasil."
        )
    }

    private val recommendationModelsById = ConcurrentHashMap<String, GenerativeModel>()
    private val chatModelsByKey = ConcurrentHashMap<String, GenerativeModel>()
    private val audioModelsById = ConcurrentHashMap<String, GenerativeModel>()

    private fun getOrCreateRecommendationModel(modelId: String): GenerativeModel =
        recommendationModelsById.getOrPut(modelId) {
            Firebase.ai.generativeModel(
                modelName = modelId,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = recommendationSchema
                    temperature = 0.25f
                },
                systemInstruction = baseSystemInstruction
            )
        }

    private fun getOrCreateChatModel(modelId: String, useGoogleSearch: Boolean): GenerativeModel =
        chatModelsByKey.getOrPut("$modelId|$useGoogleSearch") {
            val temp = if (modelId == GeminiTaskModel.FAST.modelId) 0.3f else 0.35f
            if (useGoogleSearch) {
                Firebase.ai.generativeModel(
                    modelName = modelId,
                    generationConfig = generationConfig { temperature = temp },
                    tools = listOf(Tool.googleSearch()),
                    systemInstruction = baseSystemInstruction
                )
            } else {
                Firebase.ai.generativeModel(
                    modelName = modelId,
                    generationConfig = generationConfig { temperature = temp },
                    systemInstruction = baseSystemInstruction
                )
            }
        }

    private fun getOrCreateAudioModel(modelId: String): GenerativeModel =
        audioModelsById.getOrPut(modelId) {
            Firebase.ai.generativeModel(
                modelName = modelId,
                generationConfig = generationConfig { temperature = 0.1f }
            )
        }

    override suspend fun transcribeAudio(
        audioBytes: ByteArray,
        mimeType: String
    ): String {
        val prompt = content {
            inlineData(bytes = audioBytes, mimeType = mimeType)
            text(
                "Transcreva fielmente em português do Brasil o áudio gravado pelo investidor. " +
                    "Retorne apenas o texto transcrito, preservando siglas de ativos da B3 (ex.: MXRF11, SMRE11, VALE3, HGLG11, PETR4), " +
                    "sem comentários extras ou marcações."
            )
        }
        val response = GeminiResilience.executeWithFallback(GeminiTaskModel.GENERAL.modelId) { modelId ->
            getOrCreateAudioModel(modelId).generateContent(prompt)
        }
        return response.text?.trim()?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Não foi possível transcrever fala compreensível no áudio gravado.")
    }

    override fun streamChatReply(
        role: AiAgentRole,
        modelOption: GeminiTaskModel,
        history: List<ChatTurn>,
        userMessage: String,
        focusedAsset: MarketAsset?,
        hhiReport: HhiRiskReport,
        includePersonalPortfolio: Boolean,
        useGoogleSearch: Boolean
    ): Flow<String> = GeminiResilience.streamWithFallback(modelOption.modelId) { modelId ->
        flow {
            val activeModel = getOrCreateChatModel(modelId, useGoogleSearch)

        val roleInstruction = when (role) {
            AiAgentRole.ANALISTA ->
                "Papel ativo: ANALISTA (avaliação fundamentalista, técnica, múltiplos P/VP, DY, P/L, ROE e consistência de proventos)."
            AiAgentRole.GESTOR ->
                "Papel ativo: GESTOR (alocação de carteira, diversificação setorial, liquidez, grupo Data-Com G1–G4 e risco HHI)."
            AiAgentRole.AUDITOR ->
                "Papel ativo: AUDITOR (verificação crítica de consistência de dados, cálculos, fontes CVM/B3/BCB/ANBIMA/RI e riscos)."
        }

        val assetContext = focusedAsset?.let { asset ->
            val safePvp = if (asset.pvp in 0.05..30.0) "${"%.2f".format(asset.pvp)}x" else "N/D"
            val safeDy = if (asset.dy12m in 0.01..80.0) "${"%.2f".format(asset.dy12m)}%" else "N/D"
            "\nAtivo em foco (${if (asset.isDemoData) "BASE DEMONSTRATIVA" else "BASE IMPORTADA"}): " +
                "${asset.ticker} - ${asset.name} (${asset.assetClass.label}, setor ${asset.sector}), " +
                "Preço R$ ${"%.2f".format(asset.price)}, DY $safeDy, " +
                "P/VP $safePvp, Liquidez R$ ${"%.1f".format(asset.liquidezDiariaMilhoes)}M, " +
                "Base ${asset.dataBaseDate}, Fonte ${asset.sourceLabel}."
        }.orEmpty()

        val privacyContext = if (includePersonalPortfolio && hhiReport.totalInvestedBrl > 0) {
            "\nContexto pessoal autorizado: Patrimônio R$ ${"%.2f".format(hhiReport.totalEquityBrl)}, " +
                "Caixa R$ ${"%.2f".format(hhiReport.cashBrl)}, HHI ${hhiReport.hhiScore.toInt()} pts (${hhiReport.classification})."
        } else {
            "\nDados pessoais da carteira: ISOLADOS LOCALMENTE (não inferir posições pessoais)."
        }

        val searchHint = if (useGoogleSearch) {
            "\nPesquisa Google (Search Grounding) ATIVADA: consulte dados atuais na web (B3, CVM, RI, Fatos Relevantes, proventos e notícias recentes) e cite as fontes."
        } else {
            ""
        }

        val firebaseHistory = history.takeLast(20).map { turn ->
            val roleKey = if (turn.senderRole.equals("USER", ignoreCase = true)) "user" else "model"
            content(roleKey) { text(turn.text) }
        }

        val chat = activeModel.startChat(history = firebaseHistory)
        val composedPrompt = "$roleInstruction$assetContext$privacyContext$searchHint\n\nMensagem do investidor: $userMessage"

        val groundingSources = linkedMapOf<String, String>()
        chat.sendMessageStream(composedPrompt).collect { chunk ->
            val delta = chunk.text.orEmpty()
            if (delta.isNotEmpty()) {
                emit(delta)
            }
            if (useGoogleSearch) {
                chunk.candidates.firstOrNull()?.groundingMetadata?.groundingChunks?.forEach { gChunk ->
                    val web = gChunk.web
                    val uri = web?.uri?.takeIf { it.isNotBlank() }
                    val title = web?.title?.takeIf { it.isNotBlank() } ?: uri
                    if (uri != null && title != null) {
                        groundingSources[uri] = title
                    }
                }
            }
        }

            if (useGoogleSearch && groundingSources.isNotEmpty()) {
                val sourcesBlock = buildString {
                    append("\n\nFontes consultadas (Google Search):")
                    groundingSources.entries.take(5).forEach { (uri, title) ->
                        append("\n• $title ($uri)")
                    }
                }
                emit(sourcesBlock)
            }
        }
    }

    override suspend fun generateRecommendation(
        role: AiAgentRole,
        asset: MarketAsset,
        hhiReport: HhiRiskReport,
        includePersonalPortfolio: Boolean,
        customPrompt: String,
        horizonLabel: String,
        focusLabel: String
    ): AiRecommendation {
        val roleDirective = when (role) {
            AiAgentRole.ANALISTA ->
                "Atue como ANALISTA: avalie fundamentos (DY, P/VP, P/L, ROE, inadimplência, vacância), leitura técnica (MM9, MM21, MM200, IFR 14, suporte/resistência) e consistência de dividendos."
            AiAgentRole.GESTOR ->
                "Atue como GESTOR: avalie alocação, diversificação setorial, liquidez diária, grupo de Data-Com (G1–G4) e risco de concentração HHI."
            AiAgentRole.AUDITOR ->
                "Atue como AUDITOR: verifique consistência dos dados, cálculos, eventuais lacunas, aderência às fontes (B3/CVM/BCB/ANBIMA/RI) e se o dado é demonstrativo ou importado."
        }

        val portfolioSection = if (includePersonalPortfolio && hhiReport.totalInvestedBrl > 0) {
            val weight = hhiReport.byAsset.firstOrNull { it.label == asset.ticker }?.weightPercent ?: 0.0
            "AUTORIZAÇÃO EXPLÍCITA CONCEDIDA PELO USUÁRIO PARA DADOS DA CARTEIRA:\n" +
                "- Patrimônio Total: R$ ${"%.2f".format(hhiReport.totalEquityBrl)}\n" +
                "- Caixa Disponível: R$ ${"%.2f".format(hhiReport.cashBrl)}\n" +
                "- Índice HHI Real: ${hhiReport.hhiScore.toInt()} pts (${hhiReport.classification})\n" +
                "- Peso atual de ${asset.ticker} na carteira: ${"%.2f".format(weight)}%"
        } else {
            "DADOS PESSOAIS DA CARTEIRA: NÃO AUTORIZADOS / ISOLADOS LOCALMENTE. Não assuma nenhuma posição pessoal do usuário."
        }

        val prompt = """
            $roleDirective
            PARÂMETROS ESTRUTURADOS DO PROMPT:
            - Horizonte de Análise: $horizonLabel
            - Foco Principal: $focusLabel

            ATIVO ANALISADO (Base local identificada como ${if (asset.isDemoData) "Demonstrativa" else "Importada"}):
            - Ticker: ${asset.ticker} | Nome: ${asset.name}
            - Classe: ${asset.assetClass.label} | Setor: ${asset.sector}
            - Preço de referência: R$ ${"%.2f".format(asset.price)} | Data-base: ${asset.dataBaseDate}
            - Fonte local: ${asset.sourceLabel}
            - DY 12m: ${"%.2f".format(asset.dy12m)}% | P/VP: ${"%.2f".format(asset.pvp)}x | P/L: ${"%.2f".format(asset.pl)}x | ROE: ${"%.2f".format(asset.roe)}%
            - Liquidez diária: R$ ${"%.2f".format(asset.liquidezDiariaMilhoes)}M | Inadimplência: ${"%.2f".format(asset.inadimplenciaPercent)}% | Vacância: ${"%.2f".format(asset.vacanciaPercent)}%
            - Data-Com: Dia ${asset.dataComDay ?: "N/A"} (${asset.dataComGroup?.label ?: "Sem grupo"}) | Último provento: R$ ${"%.4f".format(asset.lastDividendBrl)}
            - Técnico: IFR(14)=${"%.1f".format(asset.rsi14)}, MM9=${"%.2f".format(asset.mm9)}, MM21=${"%.2f".format(asset.mm21)}, MM200=${"%.2f".format(asset.mm200)}, Suporte=${"%.2f".format(asset.supportPrice)}, Resistência=${"%.2f".format(asset.resistancePrice)}
            - Riscos conhecidos: ${asset.riskSummary}

            $portfolioSection

            Pergunta/Foco adicional do usuário: ${customPrompt.ifBlank { "Análise completa conforme seu papel." }}
        """.trimIndent()

        val response = GeminiResilience.executeWithFallback(GeminiTaskModel.GENERAL.modelId) { modelId ->
            getOrCreateRecommendationModel(modelId).generateContent(prompt)
        }
        val jsonText = response.text ?: throw IllegalStateException("O modelo Gemini retornou resposta vazia.")
        val json = JSONObject(jsonText)

        val indicatorsArray = json.optJSONArray("indicadoresRelevantes")
        val indicators = buildList {
            if (indicatorsArray != null) {
                for (i in 0 until indicatorsArray.length()) {
                    val obj = indicatorsArray.optJSONObject(i) ?: continue
                    add(obj.optString("nome") to obj.optString("valor"))
                }
            }
        }

        val risksArray = json.optJSONArray("riscosIdentificados")
        val risks = buildList {
            if (risksArray != null) {
                for (i in 0 until risksArray.length()) {
                    val item = risksArray.optString(i)
                    if (item.isNotBlank()) add(item)
                }
            }
        }

        val conclusionStr = json.optString("conclusao", "AGUARDAR").uppercase()
        val conclusion = runCatching { AiConclusion.valueOf(conclusionStr) }.getOrDefault(AiConclusion.AGUARDAR)

        return AiRecommendation(
            id = UUID.randomUUID().toString(),
            agentRole = role,
            ticker = asset.ticker,
            tese = json.optString("tese"),
            dadosUtilizados = json.optString("dadosUtilizados"),
            dataBase = json.optString("dataBase", asset.dataBaseDate),
            fonteConsultada = json.optString("fonteConsultada", asset.sourceLabel),
            indicadoresRelevantes = indicators,
            riscosIdentificados = risks.ifEmpty { listOf(asset.riskSummary) },
            cenarioOtimista = json.optString("cenarioOtimista"),
            cenarioBase = json.optString("cenarioBase"),
            cenarioPessimista = json.optString("cenarioPessimista"),
            nivelConfianca = json.optInt("nivelConfianca", 75).coerceIn(0, 100),
            conclusao = conclusion,
            usedPersonalPortfolioData = includePersonalPortfolio,
            isDemoPlaceholder = false
        )
    }

    override suspend fun explainDividendSummary(
        calculatedSummaryPrompt: String
    ): String {
        val prompt = """
            Você é o assistente de explicação do Monitor de Dividendos do INVEST AI.
            REGRA ABSOLUTA: TODOS os números, datas e percentuais abaixo JÁ FORAM CALCULADOS pelo motor financeiro local.
            NUNCA invente, altere ou recalcule nenhum valor, data ou percentual.
            Escreva um resumo curto e objetivo (máximo 5 linhas ou 4 tópicos curtos em português do Brasil) destacando:
            1) O que entra/está previsto no mês (recebido, confirmado e projetado)
            2) Concentração nos principais pagadores ou grupos G1–G4
            3) Se há JCP com IRRF retido ou divergências projetado × recebido que merecem conferência.

            DADOS JÁ CALCULADOS:
            $calculatedSummaryPrompt
        """.trimIndent()

        val response = GeminiResilience.executeWithFallback(GeminiTaskModel.FAST.modelId) { modelId ->
            getOrCreateChatModel(modelId, useGoogleSearch = false).generateContent(prompt)
        }
        return response.text?.trim().orEmpty()
            .ifBlank { "Não foi possível gerar a explicação agora. Tente novamente em instantes." }
    }
}
