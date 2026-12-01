package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.example.ai.GeminiResilience
import com.example.domain.model.B3CalendarUtils
import com.example.domain.model.DividendEventType
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class UpcomingDividendDraft(
    val id: String,
    val ticker: String,
    val eventType: DividendEventType,
    val dataComDate: String,
    val exDate: String,
    val paymentDate: String,
    val unitAmount: Double,
    val quantity: Double,
    val totalAmount: Double,
    val sourceLabel: String = "Print Corretora",
    val notes: String = "",
    val selected: Boolean = true
)

data class UpcomingDividendRecognitionResult(
    val brokerLabel: String,
    val items: List<UpcomingDividendDraft>,
    val warnings: List<String> = emptyList()
)

object UpcomingDividendJsonParser {

    fun parseJsonResponse(rawJson: String): UpcomingDividendRecognitionResult {
        val clean = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (clean.isBlank()) {
            return UpcomingDividendRecognitionResult("Corretora", emptyList(), listOf("Resposta vazia do modelo."))
        }
        val root = JSONObject(clean)
        val broker = root.optString("corretora", "Print Corretora").trim().ifBlank { "Print Corretora" }
        val warnings = buildList {
            val arr = root.optJSONArray("alertas")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val w = arr.optString(i).trim()
                    if (w.isNotBlank()) add(w)
                }
            }
        }
        val arr = root.optJSONArray("lancamentos")
        val items = mutableListOf<UpcomingDividendDraft>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ticker = obj.optString("ticker", "").trim().uppercase(Locale.ROOT)
                    .replace(Regex("[^A-Z0-9]"), "")
                if (ticker.length < 4) continue

                val typeRaw = obj.optString("tipo", "DIVIDENDO")
                val type = parseEventType(typeRaw, ticker)

                val rawCom = obj.optString("dataCom", "").trim()
                val rawEx = obj.optString("dataEx", "").trim()
                val rawPay = obj.optString("dataPagamento", "").trim()

                val comIso = B3CalendarUtils.normalizeToIso(rawCom)
                val exIso = B3CalendarUtils.normalizeToIso(rawEx).ifBlank {
                    B3CalendarUtils.parseFlexibleDateToCalendar(comIso)
                        ?.let { B3CalendarUtils.formatIso(B3CalendarUtils.nextB3BusinessDayAfter(it)) }
                        .orEmpty()
                }
                val payIso = B3CalendarUtils.normalizeToIso(rawPay)

                val unit = obj.optDouble("valorPorCota", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                val qty = obj.optDouble("quantidade", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                val totalRaw = obj.optDouble("valorTotal", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                val resolvedTotal = when {
                    totalRaw > 0.0 -> totalRaw
                    unit > 0.0 && qty > 0.0 -> unit * qty
                    else -> 0.0
                }
                val resolvedUnit = when {
                    unit > 0.0 -> unit
                    resolvedTotal > 0.0 && qty > 0.0 -> resolvedTotal / qty
                    else -> 0.0
                }
                if (resolvedTotal <= 0.0 && resolvedUnit <= 0.0) continue

                items.add(
                    UpcomingDividendDraft(
                        id = "${ticker}_${payIso.ifBlank { comIso }}_$i",
                        ticker = ticker,
                        eventType = type,
                        dataComDate = if (comIso.isNotBlank()) B3CalendarUtils.isoToBr(comIso) else rawCom,
                        exDate = if (exIso.isNotBlank()) B3CalendarUtils.isoToBr(exIso) else rawEx,
                        paymentDate = if (payIso.isNotBlank()) B3CalendarUtils.isoToBr(payIso) else rawPay,
                        unitAmount = resolvedUnit,
                        quantity = qty,
                        totalAmount = resolvedTotal,
                        sourceLabel = "Print $broker",
                        notes = obj.optString("observacao", "").trim()
                    )
                )
            }
        }
        return UpcomingDividendRecognitionResult(
            brokerLabel = broker,
            items = items,
            warnings = warnings
        )
    }

    private fun parseEventType(raw: String, ticker: String): DividendEventType {
        val u = raw.trim().uppercase(Locale.ROOT)
        return when {
            u.contains("JCP") || u.contains("JUROS") -> DividendEventType.JCP
            u.contains("AMORT") -> DividendEventType.AMORTIZACAO
            u.contains("FIAGRO") -> DividendEventType.RENDIMENTO_FIAGRO
            u.contains("FII") || u.contains("REND") -> DividendEventType.RENDIMENTO_FII
            ticker.endsWith("11") && !u.contains("DIVID") -> DividendEventType.RENDIMENTO_FII
            else -> DividendEventType.DIVIDENDO
        }
    }
}

/**
 * Leitor multimodal via Firebase AI Logic (`Firebase.ai`) para prints da tela de
 * "Próximos lançamentos / Agenda de Proventos" de corretoras brasileiras.
 * Sempre retorna uma lista revisável antes de gravar eventos CONFIRMED no banco local.
 */
class UpcomingDividendScreenshotRecognizer(
    private val context: Context
) {
    private val modelsById = ConcurrentHashMap<String, GenerativeModel>()

    private val schema = Schema.obj(
        properties = mapOf(
            "corretora" to Schema.string(description = "Nome da corretora ou plataforma visível no print (ex.: XP, Rico, BTG, Inter, Clear, B3)"),
            "alertas" to Schema.array(
                items = Schema.string(),
                description = "Observações sobre campos ilegíveis ou parciais"
            ),
            "lancamentos" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "ticker" to Schema.string(description = "Código B3 em maiúsculas (ex.: HGLG11, BBAS3, PETR4)"),
                        "tipo" to Schema.enumeration(
                            values = listOf("DIVIDENDO", "JCP", "RENDIMENTO_FII", "RENDIMENTO_FIAGRO", "AMORTIZACAO", "OUTROS"),
                            description = "Tipo do provento"
                        ),
                        "dataCom" to Schema.string(description = "Data-Com no formato YYYY-MM-DD ou dd/MM/yyyy, vazio se ausente"),
                        "dataEx" to Schema.string(description = "Data-Ex no formato YYYY-MM-DD ou dd/MM/yyyy, vazio se ausente"),
                        "dataPagamento" to Schema.string(description = "Data prevista de pagamento no formato YYYY-MM-DD ou dd/MM/yyyy"),
                        "valorPorCota" to Schema.double(description = "Valor unitário por cota/ação em BRL (0 se não constar)"),
                        "quantidade" to Schema.double(description = "Quantidade de cotas/ações elegíveis (0 se não constar)"),
                        "valorTotal" to Schema.double(description = "Valor total a receber em BRL"),
                        "observacao" to Schema.string(description = "Nota curta caso seja valor líquido/bruto ou parcial")
                    )
                ),
                description = "Lista de proventos futuros visíveis no print"
            )
        )
    )

    private fun getOrCreateModel(modelId: String): GenerativeModel =
        modelsById.getOrPut(modelId) {
            Firebase.ai.generativeModel(
                modelName = modelId,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = schema
                    temperature = 0.05f
                }
            )
        }

    suspend fun recognizeFromUri(uri: Uri): Result<UpcomingDividendRecognitionResult> = withContext(Dispatchers.IO) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Firebase AI Logic não inicializado neste dispositivo.")
                )
            }
            val jpegBytes = loadAndCompressImage(uri)
                ?: return@withContext Result.failure(
                    IllegalStateException("Não foi possível carregar a imagem selecionada.")
                )

            val prompt = content {
                inlineData(bytes = jpegBytes, mimeType = "image/jpeg")
                text(
                    """
                    Analise este print da tela de "Próximos lançamentos", "Agenda de Proventos" ou "Dividendos Provisionados" de uma corretora brasileira (XP, Rico, BTG, Inter, Clear, Genial, NuInvest, Área do Investidor B3).
                    Extraia TODOS os lançamentos de proventos visíveis na imagem.
                    REGRAS ESTRITAS:
                    - Transcreva exatamente os tickers B3, datas e valores que aparecem no print; NUNCA invente números ou datas ausentes.
                    - Converta valores no padrão brasileiro (ex.: R$ 1.234,56 -> 1234.56).
                    - Classifique JCP / Juros Sobre Capital Próprio como "JCP", Rendimentos de FIIs como "RENDIMENTO_FII", Fiagros como "RENDIMENTO_FIAGRO", Amortizações como "AMORTIZACAO" e Dividendos como "DIVIDENDO".
                    - Retorne exclusivamente JSON válido conforme o schema.
                    """.trimIndent()
                )
            }

            val response = withTimeout(60_000L) {
                GeminiResilience.executeWithFallback(GeminiTaskModel.GENERAL.modelId) { modelId ->
                    getOrCreateModel(modelId).generateContent(prompt)
                }
            }
            val text = response.text?.trim().orEmpty()
            if (text.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("O Gemini não identificou proventos legíveis na imagem.")
                )
            }
            val parsed = UpcomingDividendJsonParser.parseJsonResponse(text)
            if (parsed.items.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Nenhum lançamento de provento encontrado neste print. Tente uma captura mais nítida da aba de Próximos Lançamentos.")
                )
            }
            Result.success(parsed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "Falha ao ler print de proventos: ${e.localizedMessage ?: "erro ao consultar IA"}"
                )
            )
        }
    }

    private fun loadAndCompressImage(uri: Uri): ByteArray? {
        val bitmap: Bitmap = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val maxDim = maxOf(info.size.width, info.size.height)
                    if (maxDim > 1800) {
                        val scale = 1800f / maxDim.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
        }.getOrNull() ?: return null

        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }
}
