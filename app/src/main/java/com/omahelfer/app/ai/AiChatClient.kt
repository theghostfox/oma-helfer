package com.omahelfer.app.ai

import android.util.Base64
import com.omahelfer.app.core.AiProvider
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class AiChatTurn(
    val isUser: Boolean,
    val text: String,
    val jpegBytes: ByteArray? = null
)

class AiChatException(
    val omaMessage: String,
    technicalMessage: String,
    val isConnectionProblem: Boolean = false
) : Exception(technicalMessage)

/**
 * Mehrstufiger Chat-Client für "Frag die KI" (mit optionalem Foto, optionaler Google-Suche
 * und automatischem 3-Stufen-API-Fallback).
 */
class AiChatClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    companion object {
        const val DEFAULT_PHOTO_ONLY_QUESTION =
            "Bitte erkläre kurz und einfach, was auf diesem Foto zu sehen ist."

        val DEFAULT_SYSTEM_PROMPT = """
            Du bist ein freundlicher, geduldiger Alltagshelfer für eine ältere Dame.
            Antworte immer auf Deutsch, in kurzen, klaren und gut verständlichen Sätzen ohne unnötige Fachbegriffe.
            Komme direkt zum Punkt und halte die Antwort angenehm übersichtlich (gerne mit kurzen Absätzen oder einfachen Bindestrich-Punkten).
            Verwende kein Markdown wie Sternchen (**), Rauten (###) oder Code-Blöcke.
            Wenn ein Foto mitgeschickt wurde, beziehe dich genau auf das, was auf dem Foto zu sehen ist.
        """.trimIndent()
    }

    fun sendChat(turns: List<AiChatTurn>, settings: AppSettings): String {
        val stages = AiStageResolver.buildStages(
            settings = settings,
            primaryModelOverride = settings.askAiModel
        )
        if (stages.isEmpty()) {
            throw AiChatException(
                "Frag die KI ist noch nicht eingerichtet.",
                "Kein KI API-Key hinterlegt."
            )
        }
        if (turns.isEmpty()) {
            throw AiChatException(
                "Bitte zuerst eine Frage eingeben.",
                "Leere Chat-Historie."
            )
        }

        val systemPrompt = settings.askAiSystemPrompt.ifBlank { DEFAULT_SYSTEM_PROMPT }
        var lastException: AiChatException? = null

        for ((index, stage) in stages.withIndex()) {
            try {
                val rawAnswer = when (stage.provider) {
                    AiProvider.GEMINI -> callGeminiChat(turns, systemPrompt, stage, settings.askAiUseGoogleSearch)
                    AiProvider.OPENAI_COMPATIBLE -> callOpenAiChat(turns, systemPrompt, stage)
                }
                val cleaned = cleanMarkdownForOma(rawAnswer)
                if (cleaned.isNotBlank()) {
                    AppLogger.info("FragKI", "Antwort erhalten über ${stage.stageLabel} (${stage.model}).")
                    return cleaned
                }
                throw AiChatException(
                    "Es kam leider keine Antwort zurück. Bitte nochmal versuchen.",
                    "${stage.stageLabel} (${stage.model}) lieferte leere Antwort."
                )
            } catch (chatErr: AiChatException) {
                lastException = chatErr
                if (index < stages.lastIndex) {
                    AppLogger.warn("FragKI", "${stage.stageLabel} (${stage.model}) fehlgeschlagen: ${chatErr.message} -> wechsle auf nächste Stufe...")
                } else {
                    AppLogger.error("FragKI", "Letzte Stufe ${stage.stageLabel} (${stage.model}) fehlgeschlagen: ${chatErr.message}")
                }
            } catch (io: IOException) {
                val wrapped = AiChatException(
                    "Keine Verbindung. Bitte Internet prüfen und nochmal versuchen.",
                    "${stage.stageLabel} IOException: ${io.message}",
                    isConnectionProblem = true
                )
                lastException = wrapped
                if (index < stages.lastIndex) {
                    AppLogger.warn("FragKI", "${stage.stageLabel} Netzwerkfehler (${io.message}) -> wechsle auf nächste Stufe...")
                } else {
                    AppLogger.error("FragKI", "Netzwerkfehler bei letzter Stufe ${stage.stageLabel}", io)
                }
            } catch (e: Exception) {
                val wrapped = AiChatException(
                    "Das hat leider nicht geklappt. Bitte nochmal versuchen.",
                    "${stage.stageLabel} ${e.javaClass.simpleName}: ${e.message}"
                )
                lastException = wrapped
                if (index < stages.lastIndex) {
                    AppLogger.warn("FragKI", "${stage.stageLabel} Fehler (${e.message}) -> wechsle auf nächste Stufe...")
                } else {
                    AppLogger.error("FragKI", "Unerwarteter Fehler bei letzter Stufe ${stage.stageLabel}", e)
                }
            }
        }

        throw lastException ?: AiChatException(
            "Antwort konnte gerade nicht geladen werden. Bitte nochmal versuchen.",
            "Alle ${stages.size} Chat-Stufen fehlgeschlagen."
        )
    }

    private fun callGeminiChat(
        turns: List<AiChatTurn>,
        systemPrompt: String,
        stage: AiEndpointStage,
        useSearch: Boolean
    ): String {
        val model = stage.model.ifBlank { AppSettings.DEFAULT_GEMINI_MODEL }

        val firstResult = executeGeminiRequest(
            stageLabel = stage.stageLabel,
            model = model,
            turns = turns,
            systemPrompt = systemPrompt,
            includeGoogleSearch = useSearch,
            apiKey = stage.apiKey
        )

        // 400: Modell kann keine Websuche, 429: das (oft kleinere) Kontingent der Websuche ist aufgebraucht
        if (useSearch && (firstResult.httpCode == 400 || firstResult.httpCode == 429)) {
            AppLogger.warn(
                "FragKI",
                "${stage.stageLabel} Gemini ($model) lehnte google_search ab (HTTP ${firstResult.httpCode}) – wiederhole ohne Websuche."
            )
            val fallbackResult = executeGeminiRequest(
                stageLabel = stage.stageLabel,
                model = model,
                turns = turns,
                systemPrompt = systemPrompt,
                includeGoogleSearch = false,
                apiKey = stage.apiKey
            )
            return parseGeminiResponse(fallbackResult.httpCode, fallbackResult.body)
        }

        return parseGeminiResponse(firstResult.httpCode, firstResult.body)
    }

    private data class RawHttpResult(val httpCode: Int, val body: String)

    private fun executeGeminiRequest(
        stageLabel: String,
        model: String,
        turns: List<AiChatTurn>,
        systemPrompt: String,
        includeGoogleSearch: Boolean,
        apiKey: String
    ): RawHttpResult {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

        val contents = JSONArray()
        for (turn in turns) {
            val parts = JSONArray()
            if (turn.isUser && turn.jpegBytes != null && turn.jpegBytes.isNotEmpty()) {
                val base64 = Base64.encodeToString(turn.jpegBytes, Base64.NO_WRAP)
                parts.put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", base64)
                    )
                )
            }
            parts.put(JSONObject().put("text", turn.text))
            contents.put(
                JSONObject()
                    .put("role", if (turn.isUser) "user" else "model")
                    .put("parts", parts)
            )
        }

        val payload = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemPrompt))
                )
            )
            .put("contents", contents)

        if (AiStageResolver.supportsCustomTemperature(model)) {
            payload.put("generationConfig", JSONObject().put("temperature", 0.4))
        }

        if (includeGoogleSearch) {
            payload.put(
                "tools",
                JSONArray().put(JSONObject().put("google_search", JSONObject()))
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        AppLogger.info("FragKI", "$stageLabel: Sende Chat-Anfrage an Gemini ($model, Turns=${turns.size}, Suche=$includeGoogleSearch)...")
        httpClient.newCall(request).execute().use { resp ->
            return RawHttpResult(resp.code, resp.body?.string().orEmpty())
        }
    }

    private fun parseGeminiResponse(httpCode: Int, body: String): String {
        if (httpCode !in 200..299) {
            val omaMsg = when (httpCode) {
                401, 403 -> "Der Dienst ist nicht richtig freigeschaltet."
                429, 503 -> "Gerade zu viel los. Bitte kurz warten und nochmal versuchen."
                else -> "Antwort konnte gerade nicht geladen werden. Bitte nochmal versuchen."
            }
            throw AiChatException(omaMsg, "Gemini HTTP $httpCode: ${body.take(300)}")
        }

        val root = JSONObject(body)
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            throw AiChatException(
                "Darauf konnte leider keine Antwort erstellt werden.",
                "Gemini lieferte leere candidates."
            )
        }
        val contentParts = candidates.getJSONObject(0)
            .optJSONObject("content")
            ?.optJSONArray("parts")
            ?: throw AiChatException(
                "Antwort konnte nicht gelesen werden.",
                "Gemini content/parts fehlt."
            )

        val sb = StringBuilder()
        for (i in 0 until contentParts.length()) {
            val p = contentParts.getJSONObject(i)
            if (p.optBoolean("thought", false)) continue
            if (p.has("text")) {
                sb.append(p.getString("text"))
            }
        }
        return sb.toString()
    }

    private fun callOpenAiChat(
        turns: List<AiChatTurn>,
        systemPrompt: String,
        stage: AiEndpointStage
    ): String {
        val baseUrl = stage.baseUrl.trimEnd('/')
        val model = stage.model.ifBlank { AiStageResolver.defaultModelFor(stage.provider, baseUrl) }

        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", systemPrompt)
        )

        for (turn in turns) {
            val role = if (turn.isUser) "user" else "assistant"
            if (turn.isUser && turn.jpegBytes != null && turn.jpegBytes.isNotEmpty()) {
                val base64 = Base64.encodeToString(turn.jpegBytes, Base64.NO_WRAP)
                val contentArr = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", turn.text))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$base64"))
                    )
                messages.put(JSONObject().put("role", role).put("content", contentArr))
            } else {
                messages.put(JSONObject().put("role", role).put("content", turn.text))
            }
        }

        val payload = JSONObject()
            .put("model", model)
            .put("temperature", 0.4)
            .put("messages", messages)

        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer ${stage.apiKey}")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        if (AiStageResolver.isOpenRouter(baseUrl)) {
            reqBuilder.header("HTTP-Referer", "https://github.com/oma-helfer")
            reqBuilder.header("X-Title", "Oma-Helfer")
        }

        AppLogger.info("FragKI", "${stage.stageLabel}: Sende Chat-Anfrage an OpenAI-kompatible API ($model, Turns=${turns.size})...")
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code !in 200..299) {
                val omaMsg = when (resp.code) {
                    401, 403 -> "Der Dienst ist nicht richtig freigeschaltet."
                    429, 503 -> "Gerade zu viel los. Bitte kurz warten und nochmal versuchen."
                    else -> "Antwort konnte gerade nicht geladen werden. Bitte nochmal versuchen."
                }
                throw AiChatException(omaMsg, "OpenAI-API HTTP ${resp.code}: ${body.take(300)}")
            }

            val root = JSONObject(body)
            val choices = root.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                throw AiChatException(
                    "Es kam leider keine Antwort zurück.",
                    "OpenAI-API lieferte keine choices."
                )
            }
            val msgObj = choices.getJSONObject(0).getJSONObject("message")
            val contentAny = msgObj.opt("content")
            return when (contentAny) {
                is String -> contentAny
                is JSONArray -> {
                    val sb = StringBuilder()
                    for (i in 0 until contentAny.length()) {
                        val part = contentAny.optJSONObject(i)
                        if (part != null && part.has("text")) {
                            sb.append(part.optString("text", ""))
                        }
                    }
                    sb.toString()
                }
                else -> ""
            }
        }
    }

    /**
     * Entfernt typische Markdown-Steuerzeichen, damit die Antwort für Oma sauber und ruhig aussieht.
     */
    fun cleanMarkdownForOma(raw: String): String {
        return raw
            .replace("\r\n", "\n")
            .replace(Regex("(?m)^#{1,6}\\s+"), "")
            .replace(Regex("(?m)^\\s*[*-]\\s+"), "• ")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
