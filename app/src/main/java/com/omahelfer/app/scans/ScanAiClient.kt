package com.omahelfer.app.scans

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

class PermanentAiException(message: String, val omaMessage: String) : Exception(message)
class TransientAiException(message: String) : IOException(message)

class ScanAiClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    companion object {
        val DEFAULT_RECIPE_PROMPT = """
            Du bist ein präziser Rezept-Assistent. Lies das abfotografierte Rezept (gedruckt oder handschriftlich) vollständig aus und bringe es in eine sauber gegliederte, gut druckbare deutsche Form.
            Korrigiere offensichtliche OCR-/Tippfehler behutsam, aber verändere keine Mengenangaben und erfinde keine Zutaten hinzu.
            Antworte AUSSCHLIESSLICH mit gültigem JSON im folgenden Schema (kein Markdown, kein Text davor oder danach):
            {
              "ist_rezept": true,
              "titel": "Name des Rezepts",
              "untertitel": "Kurze Kategorie oder Quelle (leer lassen falls nichts steht)",
              "portionen": "z.B. 4 Portionen oder 1 Springform (leer lassen falls unbekannt)",
              "zeit": "z.B. Vorbereitung: 15 Min. | Backzeit: 45 Min. (leer lassen falls unbekannt)",
              "zutaten": [
                {
                  "gruppe": "Name der Gruppe z.B. Für den Teig (leer lassen bei nur einer Gruppe)",
                  "eintraege": ["250 g Mehl", "3 Eier"]
                }
              ],
              "zubereitung": [
                "Erster klar formulierter Schritt.",
                "Zweiter klar formulierter Schritt."
              ],
              "tipps": [
                "Optionale Backtemperatur, Hinweise oder Tipps aus dem Rezept."
              ]
            }
            Falls auf dem Foto absolut kein Rezept oder kein lesbarer Text erkennbar ist, setze "ist_rezept": false.
        """.trimIndent()

        val DEFAULT_HANDWRITING_PROMPT = """
            Du bist ein präziser Transkriptions-Assistent für handgeschriebene Texte aller Art (Briefe, Notizen, Zettel, Listen, Karten, Erinnerungen, Adressen).
            Lies den gesamten handgeschriebenen (oder gemischten) Text auf dem Foto sorgfältig aus und bringe ihn in eine sauber gegliederte, gut druckbare deutsche Form.
            Bleibe inhaltlich originalgetreu, erfinde nichts hinzu und lasse nichts aus. Behalte Absätze, Listen, Daten und Grußformeln sinnvoll bei.
            Wenn ein einzelnes Wort wirklich unleserlich ist, schreibe an dieser Stelle [unleserlich].
            Antworte AUSSCHLIESSLICH mit gültigem JSON im folgenden Schema (kein Markdown, kein Text davor oder danach):
            {
              "ist_text": true,
              "titel": "Kurze, treffende Überschrift (z.B. Brief, Einkaufsliste, Notiz oder Überschrift aus dem Text)",
              "datum_oder_kontext": "Datum, Ort oder Absender falls im Text erkennbar (sonst leer lassen)",
              "abschnitte": [
                {
                  "ueberschrift": "Optionale Zwischenüberschrift (leer lassen falls keine vorhanden)",
                  "absaetze": [
                    "Erster sauber abgetippter Absatz.",
                    "Zweiter Absatz."
                  ],
                  "aufzaehlung": [
                    "Optionaler Listenpunkt 1",
                    "Optionaler Listenpunkt 2"
                  ]
                }
              ],
              "hinweise": [
                "Optionaler kurzer Hinweis, z.B. falls eine Stelle schwer lesbar war (sonst leeres Array)"
              ]
            }
            Falls auf dem Foto absolut kein lesbarer Text erkennbar ist, setze "ist_text": false.
        """.trimIndent()
    }

    fun extractDocument(jpegBytes: ByteArray, mode: ScanMode, settings: AppSettings): ParsedScanDocument {
        val apiKey = settings.aiApiKey
        if (apiKey.isBlank()) {
            throw PermanentAiException(
                "Kein KI API-Key hinterlegt.",
                "Diese Funktion ist noch nicht eingerichtet."
            )
        }

        val prompt = when (mode) {
            ScanMode.RECIPE -> settings.customRecipePrompt.ifBlank { DEFAULT_RECIPE_PROMPT }
            ScanMode.HANDWRITING -> settings.customHandwritingPrompt.ifBlank { DEFAULT_HANDWRITING_PROMPT }
        }

        val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

        val rawResponseText = when (settings.aiProvider) {
            AiProvider.GEMINI -> callGemini(base64Image, prompt, settings)
            AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(base64Image, prompt, settings)
        }

        return when (mode) {
            ScanMode.RECIPE -> {
                val parsed = parseRecipeJson(rawResponseText)
                if (!parsed.isRecipe || (parsed.ingredientGroups.isEmpty() && parsed.steps.isEmpty())) {
                    throw PermanentAiException(
                        "KI erkannte kein lesbares Rezept im Foto.",
                        "Das Rezept war nicht gut lesbar. Bitte nochmal fotografieren."
                    )
                }
                parsed
            }
            ScanMode.HANDWRITING -> {
                val parsed = parseHandwritingJson(rawResponseText)
                val hasContent = parsed.sections.any { it.paragraphs.isNotEmpty() || it.bullets.isNotEmpty() }
                if (!parsed.isReadableText || !hasContent) {
                    throw PermanentAiException(
                        "KI erkannte keinen lesbaren handgeschriebenen Text im Foto.",
                        "Die Schrift war nicht gut lesbar. Bitte nochmal fotografieren."
                    )
                }
                parsed
            }
        }
    }

    fun testConnection(settings: AppSettings): String {
        if (settings.aiApiKey.isBlank()) {
            throw IllegalStateException("Bitte zuerst einen API-Key eintragen.")
        }
        val start = System.currentTimeMillis()
        when (settings.aiProvider) {
            AiProvider.GEMINI -> {
                val model = settings.aiModel.ifBlank { AppSettings.DEFAULT_GEMINI_MODEL }
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val payload = JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", "Antworte nur mit: OK"))
                        )
                    )
                )
                val req = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", settings.aiApiKey)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${body.take(300)}")
                    }
                    val ms = System.currentTimeMillis() - start
                    return "Gemini ($model) erreichbar (${ms} ms)."
                }
            }
            AiProvider.OPENAI_COMPATIBLE -> {
                val baseUrl = settings.aiBaseUrl.trimEnd('/')
                val model = settings.aiModel.ifBlank { "gpt-4o-mini" }
                val payload = JSONObject()
                    .put("model", model)
                    .put("max_tokens", 10)
                    .put(
                        "messages",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("content", "Antworte nur mit: OK")
                        )
                    )
                val req = Request.Builder()
                    .url("$baseUrl/chat/completions")
                    .header("Authorization", "Bearer ${settings.aiApiKey}")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${body.take(300)}")
                    }
                    val ms = System.currentTimeMillis() - start
                    return "API ($model) erreichbar (${ms} ms)."
                }
            }
        }
    }

    /**
     * Ruft die aktuell für diesen API-Key freigeschalteten Modelle direkt von der API ab.
     * Dadurch muss man Modell-IDs nicht raten.
     */
    fun fetchAvailableModels(settings: AppSettings): List<String> {
        if (settings.aiApiKey.isBlank()) {
            throw IllegalStateException("Bitte zuerst einen API-Key eintragen.")
        }
        return when (settings.aiProvider) {
            AiProvider.GEMINI -> {
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100")
                    .header("x-goog-api-key", settings.aiApiKey)
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${body.take(250)}")
                    }
                    val models = JSONObject(body).optJSONArray("models") ?: JSONArray()
                    val result = mutableListOf<String>()
                    for (i in 0 until models.length()) {
                        val item = models.getJSONObject(i)
                        val methods = item.optJSONArray("supportedGenerationMethods")
                        var supportsGenerate = false
                        if (methods != null) {
                            for (j in 0 until methods.length()) {
                                if (methods.optString(j) == "generateContent") {
                                    supportsGenerate = true
                                    break
                                }
                            }
                        }
                        if (supportsGenerate) {
                            val id = item.optString("name", "").removePrefix("models/").trim()
                            if (id.isNotBlank() && id.contains("gemini", ignoreCase = true)) {
                                result.add(id)
                            }
                        }
                    }
                    // Flash-Modelle ganz nach vorne sortieren
                    result.sortedWith(
                        compareByDescending<String> { it.contains("flash", ignoreCase = true) }
                            .thenByDescending { it }
                    ).take(15)
                }
            }
            AiProvider.OPENAI_COMPATIBLE -> {
                val baseUrl = settings.aiBaseUrl.trimEnd('/')
                val req = Request.Builder()
                    .url("$baseUrl/models")
                    .header("Authorization", "Bearer ${settings.aiApiKey}")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${body.take(250)}")
                    }
                    val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
                    val result = mutableListOf<String>()
                    for (i in 0 until data.length()) {
                        val id = data.getJSONObject(i).optString("id", "").trim()
                        if (id.isNotBlank()) result.add(id)
                    }
                    result.sorted().take(20)
                }
            }
        }
    }

    private fun callGemini(base64Image: String, prompt: String, settings: AppSettings): String {
        val model = settings.aiModel.ifBlank { AppSettings.DEFAULT_GEMINI_MODEL }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", base64Image)
                )
            )

        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.15)
                    .put("responseMimeType", "application/json")
            )

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", settings.aiApiKey)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        AppLogger.info("KI", "Sende Scan-Foto an Gemini ($model)...")
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            handleHttpStatus(response.code, body, "Gemini")

            val root = JSONObject(body)
            val candidates = root.optJSONArray("candidates")
                ?: throw TransientAiException("Gemini lieferte keine candidates: ${body.take(250)}")
            if (candidates.length() == 0) {
                throw PermanentAiException(
                    "Gemini lieferte leere Antwort (evtl. Filter).",
                    "Das Foto konnte nicht ausgewertet werden."
                )
            }
            val contentParts = candidates.getJSONObject(0)
                .optJSONObject("content")
                ?.optJSONArray("parts")
                ?: throw TransientAiException("Gemini content/parts fehlt.")

            val textBuilder = StringBuilder()
            for (i in 0 until contentParts.length()) {
                val p = contentParts.getJSONObject(i)
                if (p.optBoolean("thought", false)) continue
                if (p.has("text")) {
                    textBuilder.append(p.getString("text"))
                }
            }
            return textBuilder.toString()
        }
    }

    private fun callOpenAiCompatible(base64Image: String, prompt: String, settings: AppSettings): String {
        val baseUrl = settings.aiBaseUrl.trimEnd('/')
        val model = settings.aiModel.ifBlank { "gpt-4o-mini" }

        val contentArray = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,$base64Image")
                    )
            )

        val payload = JSONObject()
            .put("model", model)
            .put("temperature", 0.15)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", contentArray)
                )
            )

        val request = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer ${settings.aiApiKey}")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        AppLogger.info("KI", "Sende Scan-Foto an OpenAI-kompatible API ($model)...")
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            handleHttpStatus(response.code, body, "OpenAI-API")

            val root = JSONObject(body)
            val choices = root.optJSONArray("choices")
                ?: throw TransientAiException("API lieferte keine choices: ${body.take(250)}")
            if (choices.length() == 0) {
                throw TransientAiException("API lieferte leere choices.")
            }
            return choices.getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        }
    }

    private fun handleHttpStatus(code: Int, body: String, providerLabel: String) {
        if (code in 200..299) return
        val snippet = body.take(300)
        when (code) {
            400, 401, 403, 404 -> throw PermanentAiException(
                "$providerLabel HTTP $code: $snippet",
                "Der Dienst hat einen Fehler gemeldet."
            )
            else -> throw TransientAiException("$providerLabel HTTP $code: $snippet")
        }
    }

    fun parseRecipeJson(rawText: String): ParsedScanDocument.Recipe {
        val cleaned = extractJsonObjectString(rawText)
        val json = JSONObject(cleaned)

        val isRecipe = json.optBoolean("ist_rezept", true)
        val title = json.optString("titel", "").trim().ifBlank { "Rezept" }
        val subtitle = json.optString("untertitel", "").trim()
        val servings = json.optString("portionen", "").trim()
        val duration = json.optString("zeit", "").trim()

        val groups = mutableListOf<IngredientGroup>()
        val zutatenRaw = json.opt("zutaten")
        if (zutatenRaw is JSONArray) {
            val flatItems = mutableListOf<String>()
            for (i in 0 until zutatenRaw.length()) {
                val elem = zutatenRaw.get(i)
                when (elem) {
                    is JSONObject -> {
                        val grpTitle = elem.optString("gruppe", "").trim()
                        val entriesArr = elem.optJSONArray("eintraege")
                        val items = mutableListOf<String>()
                        if (entriesArr != null) {
                            for (j in 0 until entriesArr.length()) {
                                val item = entriesArr.optString(j, "").trim()
                                if (item.isNotBlank()) items.add(item)
                            }
                        }
                        if (items.isNotEmpty()) {
                            groups.add(IngredientGroup(grpTitle, items))
                        }
                    }
                    is String -> {
                        if (elem.isNotBlank()) flatItems.add(elem.trim())
                    }
                }
            }
            if (flatItems.isNotEmpty()) {
                groups.add(0, IngredientGroup("", flatItems))
            }
        }

        val steps = readStringArray(json.optJSONArray("zubereitung"))
        val tips = readStringArray(json.optJSONArray("tipps"))

        return ParsedScanDocument.Recipe(
            isRecipe = isRecipe,
            title = title,
            subtitle = subtitle,
            servings = servings,
            duration = duration,
            ingredientGroups = groups,
            steps = steps,
            tips = tips,
            rawJson = cleaned
        )
    }

    fun parseHandwritingJson(rawText: String): ParsedScanDocument.Handwriting {
        val cleaned = extractJsonObjectString(rawText)
        val json = JSONObject(cleaned)

        val isText = json.optBoolean("ist_text", true)
        val title = json.optString("titel", "").trim().ifBlank { "Handschriftliche Notiz" }
        val dateOrContext = json.optString("datum_oder_kontext", "").trim()

        val sections = mutableListOf<TextSection>()
        val sectionsRaw = json.opt("abschnitte")
        if (sectionsRaw is JSONArray) {
            val fallbackParagraphs = mutableListOf<String>()
            for (i in 0 until sectionsRaw.length()) {
                val elem = sectionsRaw.get(i)
                when (elem) {
                    is JSONObject -> {
                        val heading = elem.optString("ueberschrift", "").trim()
                        val paragraphs = readStringArray(elem.optJSONArray("absaetze"))
                        val bullets = readStringArray(elem.optJSONArray("aufzaehlung"))
                        if (heading.isNotBlank() || paragraphs.isNotEmpty() || bullets.isNotEmpty()) {
                            sections.add(TextSection(heading, paragraphs, bullets))
                        }
                    }
                    is String -> {
                        if (elem.isNotBlank()) fallbackParagraphs.add(elem.trim())
                    }
                }
            }
            if (fallbackParagraphs.isNotEmpty()) {
                sections.add(0, TextSection("", fallbackParagraphs, emptyList()))
            }
        }

        // Fallback falls das Modell ein einfaches "text"-Feld statt "abschnitte" geliefert hat
        if (sections.isEmpty()) {
            val plainText = json.optString("text", "").trim()
            if (plainText.isNotBlank()) {
                val paras = plainText.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }
                if (paras.isNotEmpty()) {
                    sections.add(TextSection("", paras, emptyList()))
                }
            }
        }

        val notes = readStringArray(json.optJSONArray("hinweise"))

        return ParsedScanDocument.Handwriting(
            isReadableText = isText,
            title = title,
            dateOrContext = dateOrContext,
            sections = sections,
            notes = notes,
            rawJson = cleaned
        )
    }

    private fun readStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotBlank()) list.add(s)
        }
        return list
    }

    private fun extractJsonObjectString(text: String): String {
        val trimmed = text.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1)
        }
        throw TransientAiException("Antwort enthielt kein gültiges JSON: ${trimmed.take(200)}")
    }
}
