package com.omahelfer.app.ai

import com.omahelfer.app.core.AiProvider
import com.omahelfer.app.core.AppSettings

data class AiEndpointStage(
    val stageLabel: String,
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val baseUrl: String
)

/**
 * Baut die aktive 3-Stufen-Fallback-Kette aus den Admin-Einstellungen zusammen:
 * - Stufe 1: Haupt-API + Hauptmodell (bzw. Chat-Override bei "Frag die KI")
 * - Stufe 2: Optionales zweites Modell beim selben Anbieter
 * - Stufe 3: Optionaler Fallback-Anbieter (z.B. OpenRouter mit openrouter/free)
 */
object AiStageResolver {

    const val OPENROUTER_BASE_URL = "https://openrouter.ai/api/v1"
    const val OPENROUTER_FREE_MODEL = "openrouter/free"
    const val MISTRAL_BASE_URL = "https://api.mistral.ai/v1"
    const val MISTRAL_DEFAULT_MODEL = "mistral-small-latest"

    fun buildStages(
        settings: AppSettings,
        primaryModelOverride: String = ""
    ): List<AiEndpointStage> {
        val stages = mutableListOf<AiEndpointStage>()
        val seenKeys = mutableSetOf<String>()

        fun addIfUnique(stage: AiEndpointStage) {
            if (stage.apiKey.isBlank() || stage.model.isBlank()) return
            val normUrl = if (stage.provider == AiProvider.GEMINI) {
                "gemini"
            } else {
                stage.baseUrl.trim().trimEnd('/').lowercase()
            }
            val dedupKey = "${stage.provider.id}|$normUrl|${stage.apiKey}|${stage.model.lowercase()}"
            if (seenKeys.add(dedupKey)) {
                stages.add(stage)
            }
        }

        // Stufe 1: Haupt-API
        if (settings.aiApiKey.isNotBlank()) {
            val defaultPrimaryModel = defaultModelFor(settings.aiProvider, settings.aiBaseUrl)
            val stage1Model = primaryModelOverride.trim()
                .ifBlank { settings.aiModel.trim() }
                .ifBlank { defaultPrimaryModel }

            addIfUnique(
                AiEndpointStage(
                    stageLabel = "Stufe 1",
                    provider = settings.aiProvider,
                    apiKey = settings.aiApiKey,
                    model = stage1Model,
                    baseUrl = settings.aiBaseUrl.trim().trimEnd('/')
                )
            )

            // Stufe 2: Zweites Modell beim selben Anbieter (optional)
            val stage2Model = settings.aiStage2Model.trim()
            if (stage2Model.isNotBlank()) {
                addIfUnique(
                    AiEndpointStage(
                        stageLabel = "Stufe 2",
                        provider = settings.aiProvider,
                        apiKey = settings.aiApiKey,
                        model = stage2Model,
                        baseUrl = settings.aiBaseUrl.trim().trimEnd('/')
                    )
                )
            }
        }

        // Stufe 3: Fallback-Anbieter (z.B. OpenRouter / Mistral / 2. Gemini-Key)
        if (settings.fallbackEnabled && settings.fallbackApiKey.isNotBlank()) {
            val fbBaseUrl = settings.fallbackBaseUrl.trim().trimEnd('/')
                .ifBlank { OPENROUTER_BASE_URL }
            val fbModel = settings.fallbackModel.trim()
                .ifBlank { defaultModelFor(settings.fallbackProvider, fbBaseUrl) }

            addIfUnique(
                AiEndpointStage(
                    stageLabel = "Stufe 3 (Fallback)",
                    provider = settings.fallbackProvider,
                    apiKey = settings.fallbackApiKey,
                    model = fbModel,
                    baseUrl = fbBaseUrl
                )
            )
        }

        return stages
    }

    /** Ab Gemini 3 empfiehlt Google, die Temperatur nicht mehr selbst zu setzen. */
    fun supportsCustomTemperature(geminiModel: String): Boolean = geminiModel.startsWith("gemini-2")

    fun isOpenRouter(baseUrl: String): Boolean {
        return baseUrl.contains("openrouter.ai", ignoreCase = true)
    }

    fun defaultModelFor(provider: AiProvider, baseUrl: String): String {
        return when (provider) {
            AiProvider.GEMINI -> AppSettings.DEFAULT_GEMINI_MODEL
            AiProvider.OPENAI_COMPATIBLE -> when {
                isOpenRouter(baseUrl) -> OPENROUTER_FREE_MODEL
                baseUrl.contains("mistral.ai", ignoreCase = true) -> MISTRAL_DEFAULT_MODEL
                else -> "gpt-4o-mini"
            }
        }
    }
}
