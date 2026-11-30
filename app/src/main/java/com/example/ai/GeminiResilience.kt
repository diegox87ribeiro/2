package com.example.ai

import android.util.Log
import com.example.data.repository.GeminiTaskModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.ConcurrentHashMap

/**
 * Resiliência centralizada para chamadas ao Firebase AI Logic (`Firebase.ai`):
 * - Detecta sobrecarga transitória (`503` / "high demand" / "overloaded") e aplica retry curto com backoff.
 * - Detecta esgotamento de cota gratuita (`429` / "quota exceeded" / "resource_exhausted") e memoriza
 *   um período de cooldown para aquele modelo, redirecionando automaticamente para o modelo gratuito
 *   alternativo (`gemini-3.5-flash-lite` ↔ `gemini-3.8-flash`) que possui cota independente.
 * - Nunca inventa respostas simuladas: se todos os modelos falharem, propaga o erro real ao usuário.
 */
object GeminiResilience {
    private const val TAG = "GeminiResilience"
    private const val HIGH_DEMAND_COOLDOWN_MS = 2 * 60_000L
    private const val DEFAULT_QUOTA_COOLDOWN_MS = 30 * 60_000L
    private const val MAX_QUOTA_COOLDOWN_MS = 12 * 60 * 60_000L
    private const val TRANSIENT_RETRY_DELAY_MS = 1_200L

    private val cooldownUntilByModel = ConcurrentHashMap<String, Long>()

    fun isQuotaExceededError(error: Throwable?): Boolean {
        val msg = collectErrorText(error).lowercase()
        return msg.contains("exceeded your current quota") ||
            msg.contains("quota exceeded") ||
            msg.contains("free_tier") ||
            msg.contains("resource_exhausted") ||
            msg.contains("rate-limit") ||
            msg.contains("rate limit") ||
            msg.contains("429")
    }

    fun isHighDemandOrTransientError(error: Throwable?): Boolean {
        val msg = collectErrorText(error).lowercase()
        return msg.contains("high demand") ||
            msg.contains("overloaded") ||
            msg.contains("temporarily unavailable") ||
            msg.contains("service unavailable") ||
            msg.contains("try again later") ||
            msg.contains("503") ||
            msg.contains("500")
    }

    fun buildFallbackOrder(
        preferredModelId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): List<String> {
        val primary = preferredModelId.trim().ifBlank { GeminiTaskModel.GENERAL.modelId }
        val candidates = when (primary) {
            GeminiTaskModel.GENERAL.modelId -> listOf(
                GeminiTaskModel.GENERAL.modelId,
                GeminiTaskModel.FAST.modelId
            )
            GeminiTaskModel.FAST.modelId -> listOf(
                GeminiTaskModel.FAST.modelId,
                GeminiTaskModel.GENERAL.modelId
            )
            GeminiTaskModel.DEEP_REASONING.modelId -> listOf(
                GeminiTaskModel.DEEP_REASONING.modelId,
                GeminiTaskModel.GENERAL.modelId,
                GeminiTaskModel.FAST.modelId
            )
            else -> listOf(primary, GeminiTaskModel.FAST.modelId).distinct()
        }
        val available = candidates.filter { (cooldownUntilByModel[it] ?: 0L) <= nowMillis }
        val cooledDown = candidates.filter { (cooldownUntilByModel[it] ?: 0L) > nowMillis }
        return available + cooledDown
    }

    fun markModelFailure(
        modelId: String,
        error: Throwable,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        when {
            isQuotaExceededError(error) -> {
                val parsedCooldown = parseRetryDurationMillis(collectErrorText(error))
                    ?: DEFAULT_QUOTA_COOLDOWN_MS
                val bounded = parsedCooldown.coerceIn(5 * 60_000L, MAX_QUOTA_COOLDOWN_MS)
                cooldownUntilByModel[modelId] = nowMillis + bounded
                safeLogWarn("Modelo $modelId atingiu cota gratuita; cooldown de ${bounded / 60_000L} min ativado.")
            }
            isHighDemandOrTransientError(error) -> {
                cooldownUntilByModel[modelId] = nowMillis + HIGH_DEMAND_COOLDOWN_MS
                safeLogWarn("Modelo $modelId em alta demanda transitória; priorizando fallback por 2 min.")
            }
        }
    }

    fun clearCooldownsForTest() {
        cooldownUntilByModel.clear()
    }

    suspend fun <T> executeWithFallback(
        preferredModelId: String,
        maxRetriesOnTransient: Int = 1,
        block: suspend (modelId: String) -> T
    ): T {
        val order = buildFallbackOrder(preferredModelId)
        var lastError: Throwable? = null

        for ((index, modelId) in order.withIndex()) {
            var attempt = 0
            while (true) {
                try {
                    val result = block(modelId)
                    cooldownUntilByModel.remove(modelId)
                    return result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    val isQuota = isQuotaExceededError(e)
                    val isHighDemand = isHighDemandOrTransientError(e)
                    val hasNextFallback = index < order.lastIndex

                    if (isQuota) {
                        markModelFailure(modelId, e)
                        if (hasNextFallback) {
                            safeLogInfo("Alternando imediatamente de $modelId para ${order[index + 1]} por limite de cota.")
                            break
                        }
                        throw e
                    }

                    if (isHighDemand) {
                        if (attempt < maxRetriesOnTransient && !hasNextFallback) {
                            attempt++
                            delay(TRANSIENT_RETRY_DELAY_MS * attempt)
                            continue
                        }
                        if (attempt == 0 && !hasNextFallback) {
                            attempt++
                            delay(TRANSIENT_RETRY_DELAY_MS)
                            continue
                        }
                        markModelFailure(modelId, e)
                        if (hasNextFallback) {
                            safeLogInfo("Alternando de $modelId para ${order[index + 1]} devido a alta demanda.")
                            break
                        }
                        throw e
                    }

                    // Erro não relacionado a cota/demanda (ex.: App Check, rede offline, payload inválido): propaga imediatamente.
                    throw e
                }
            }
        }

        throw lastError ?: IllegalStateException("Não foi possível concluir a chamada ao Gemini.")
    }

    fun streamWithFallback(
        preferredModelId: String,
        streamFactory: (modelId: String) -> Flow<String>
    ): Flow<String> = flow {
        val order = buildFallbackOrder(preferredModelId)
        var lastError: Throwable? = null

        for ((index, modelId) in order.withIndex()) {
            var emittedAny = false
            try {
                streamFactory(modelId).collect { chunk ->
                    emittedAny = true
                    emit(chunk)
                }
                cooldownUntilByModel.remove(modelId)
                return@flow
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val retryable = isQuotaExceededError(e) || isHighDemandOrTransientError(e)
                if (retryable) {
                    markModelFailure(modelId, e)
                }
                if (!emittedAny && retryable && index < order.lastIndex) {
                    safeLogInfo("Fallback de streaming de $modelId para ${order[index + 1]}.")
                    continue
                }
                throw e
            }
        }

        throw lastError ?: IllegalStateException("Não foi possível iniciar o streaming do Gemini.")
    }

    private fun safeLogWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private fun safeLogInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    internal fun parseRetryDurationMillis(message: String): Long? {
        // Ex.: "Please retry in 17h52m31.558088714s." ou "Please retry in 45s."
        val regex = Regex("""retry in\s+(?:(\d+)h)?(?:(\d+)m)?(?:(\d+(?:\.\d+)?)s)?""", RegexOption.IGNORE_CASE)
        val match = regex.find(message) ?: return null
        val hours = match.groupValues[1].toLongOrNull() ?: 0L
        val minutes = match.groupValues[2].toLongOrNull() ?: 0L
        val seconds = match.groupValues[3].toDoubleOrNull()?.toLong() ?: 0L
        val totalMs = ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L
        return totalMs.takeIf { it > 0L }
    }

    internal fun extractFriendlyRetryHint(message: String): String? {
        val ms = parseRetryDurationMillis(message) ?: return null
        val totalMinutes = (ms / 60_000L).coerceAtLeast(1L)
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return when {
            hours > 0L && mins > 0L -> "${hours}h ${mins}min"
            hours > 0L -> "${hours}h"
            else -> "${mins}min"
        }
    }

    private fun collectErrorText(error: Throwable?): String {
        if (error == null) return ""
        return buildString {
            var cur: Throwable? = error
            var depth = 0
            while (cur != null && depth < 4) {
                cur.localizedMessage?.let { append(it).append(' ') }
                cur.message?.let { append(it).append(' ') }
                cur = cur.cause
                depth++
            }
        }
    }
}
