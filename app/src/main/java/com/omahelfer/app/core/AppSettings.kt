package com.omahelfer.app.core

import android.content.Context
import android.content.SharedPreferences
import com.omahelfer.app.scans.ScanMode

enum class AiProvider(val id: String, val displayName: String) {
    GEMINI("gemini", "Google Gemini"),
    OPENAI_COMPATIBLE("openai", "OpenAI-kompatibel (GPT / OpenRouter / Lokal)");

    companion object {
        fun fromId(id: String?): AiProvider =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

enum class PrintModeScope(val id: String, val displayName: String) {
    ALL("all", "Alle"),
    RECIPES_ONLY("recipes", "Nur Rezepte"),
    HANDWRITING_ONLY("handwriting", "Nur Handschrift");

    companion object {
        fun fromId(id: String?): PrintModeScope =
            entries.firstOrNull { it.id == id } ?: ALL
    }
}

enum class WhatsAppTileMode(val id: String, val displayName: String) {
    DIRECT_LATEST("direct_latest", "Direkt neuester Kontakt"),
    RECENT_LIST("recent_list", "Liste der letzten Kontakte");

    companion object {
        fun fromId(id: String?): WhatsAppTileMode =
            entries.firstOrNull { it.id == id } ?: DIRECT_LATEST
    }
}

enum class NavigationTravelMode(
    val id: String,
    val displayName: String,
    val googleNavMode: String?,
    val webDirMode: String
) {
    WALKING("walking", "Zu Fuß", "w", "walking"),
    TRANSIT("transit", "ÖPNV", null, "transit"),
    DRIVING("driving", "Auto", "d", "driving"),
    BICYCLING("bicycling", "Fahrrad", "b", "bicycling");

    companion object {
        fun fromId(id: String?): NavigationTravelMode =
            entries.firstOrNull { it.id == id } ?: WALKING
    }
}

class AppSettings(context: Context) {

    companion object {
        const val KEY_PENDING_OMA_ERROR = "pending_oma_error"
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
        private const val OLD_DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        private const val KEY_MODEL_MIGRATED = "migrated_gemini_3_5"
        private const val LAST_ALERT_PREFIX = "last_alert_"
        private const val KEY_ACCOUNT_NAME = "contact_account_name"
        private const val KEY_ACCOUNT_TYPE = "contact_account_type"
        val MAGNIFIER_ZOOM_PRESETS = listOf(2f, 3f, 5f)
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("oma_helfer_settings", Context.MODE_PRIVATE)

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** Stellt einmalig alle Modellfelder um, in denen noch das alte Standardmodell gespeichert ist. */
    fun migrateIfNeeded() {
        if (prefs.getBoolean(KEY_MODEL_MIGRATED, false)) return
        val editor = prefs.edit().putBoolean(KEY_MODEL_MIGRATED, true)
        listOf("ai_model", "ai_stage2_model", "ai_fallback_model", "ask_ai_model").forEach { key ->
            if (prefs.getString(key, null) == OLD_DEFAULT_GEMINI_MODEL) {
                editor.putString(key, DEFAULT_GEMINI_MODEL)
                AppLogger.info("Einstellungen", "$key: $OLD_DEFAULT_GEMINI_MODEL -> $DEFAULT_GEMINI_MODEL")
            }
        }
        editor.apply()
    }

    // --- Einstellungen sichern & übertragen ---
    fun exportValues(): Map<String, Any?> = prefs.all.filterKeys { !isDeviceState(it) }

    /**
     * Ersetzt alle Einstellungen. Ein Kontakte-Zielkonto wird nur übernommen, wenn [isKnownAccount] es auf
     * diesem Handy findet, sonst ließen sich keine Kontakte mehr speichern.
     * @return false, wenn das Zielkonto aus der Datei hier fehlt.
     */
    fun importValues(values: Map<String, Any>, isKnownAccount: (name: String, type: String) -> Boolean): Boolean {
        val accountName = values[KEY_ACCOUNT_NAME] as? String ?: ""
        val accountType = values[KEY_ACCOUNT_TYPE] as? String ?: ""
        val accountOk = accountName.isBlank() || isKnownAccount(accountName, accountType)

        val editor = prefs.edit()
        prefs.all.keys.filterNot(::isDeviceState).forEach(editor::remove)
        values.forEach { (key, value) ->
            if (isDeviceState(key)) return@forEach
            if (!accountOk && (key == KEY_ACCOUNT_NAME || key == KEY_ACCOUNT_TYPE)) return@forEach
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
            }
        }
        editor.apply()
        return accountOk
    }

    private fun isDeviceState(key: String): Boolean =
        key == KEY_PENDING_OMA_ERROR || key.startsWith(LAST_ALERT_PREFIX)

    // --- Meldung an Angehörige, wenn etwas nicht klappt ---
    var adminAlertEnabled: Boolean
        get() = prefs.getBoolean("admin_alert_enabled", true)
        set(value) = prefs.edit().putBoolean("admin_alert_enabled", value).apply()

    fun getLastAlertMillis(key: String): Long = prefs.getLong(LAST_ALERT_PREFIX + key, 0L)

    fun setLastAlertMillis(key: String, millis: Long) {
        prefs.edit().putLong(LAST_ALERT_PREFIX + key, millis).apply()
    }

    // --- Admin-Schutz ---
    var adminPin: String
        get() = prefs.getString("admin_pin", "") ?: ""
        set(value) = prefs.edit().putString("admin_pin", value.trim()).apply()

    // --- Kurze Fehlermeldung für Oma auf dem Startbildschirm ---
    var pendingOmaError: String
        get() = prefs.getString(KEY_PENDING_OMA_ERROR, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PENDING_OMA_ERROR, value.trim()).apply()

    // --- KI-API Konfiguration ---
    var aiProvider: AiProvider
        get() = AiProvider.fromId(prefs.getString("ai_provider", AiProvider.GEMINI.id))
        set(value) = prefs.edit().putString("ai_provider", value.id).apply()

    var aiApiKey: String
        get() = prefs.getString("ai_api_key", "") ?: ""
        set(value) = prefs.edit().putString("ai_api_key", value.trim()).apply()

    var aiModel: String
        get() = prefs.getString("ai_model", DEFAULT_GEMINI_MODEL) ?: DEFAULT_GEMINI_MODEL
        set(value) = prefs.edit().putString("ai_model", value.trim()).apply()

    var aiBaseUrl: String
        get() = prefs.getString("ai_base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
        set(value) = prefs.edit().putString("ai_base_url", value.trim()).apply()

    // --- KI-API Stufe 2 (2. Modell beim selben Anbieter, optional) ---
    var aiStage2Model: String
        get() = prefs.getString("ai_stage2_model", "") ?: ""
        set(value) = prefs.edit().putString("ai_stage2_model", value.trim()).apply()

    // --- KI-API Stufe 3 (Fallback-Anbieter, Standard: OpenRouter Gratis) ---
    var fallbackEnabled: Boolean
        get() = prefs.getBoolean("ai_fallback_enabled", false)
        set(value) = prefs.edit().putBoolean("ai_fallback_enabled", value).apply()

    var fallbackProvider: AiProvider
        get() = AiProvider.fromId(prefs.getString("ai_fallback_provider", AiProvider.OPENAI_COMPATIBLE.id))
        set(value) = prefs.edit().putString("ai_fallback_provider", value.id).apply()

    var fallbackApiKey: String
        get() = prefs.getString("ai_fallback_api_key", "") ?: ""
        set(value) = prefs.edit().putString("ai_fallback_api_key", value.trim()).apply()

    var fallbackBaseUrl: String
        get() = prefs.getString("ai_fallback_base_url", "https://openrouter.ai/api/v1") ?: "https://openrouter.ai/api/v1"
        set(value) = prefs.edit().putString("ai_fallback_base_url", value.trim()).apply()

    var fallbackModel: String
        get() = prefs.getString("ai_fallback_model", "openrouter/free") ?: "openrouter/free"
        set(value) = prefs.edit().putString("ai_fallback_model", value.trim()).apply()

    var customRecipePrompt: String
        get() = prefs.getString("custom_recipe_prompt", "") ?: ""
        set(value) = prefs.edit().putString("custom_recipe_prompt", value.trim()).apply()

    var customHandwritingPrompt: String
        get() = prefs.getString("custom_handwriting_prompt", "") ?: ""
        set(value) = prefs.edit().putString("custom_handwriting_prompt", value.trim()).apply()

    // --- Versand: SMTP E-Mail (Standard: WEB.DE) ---
    var smtpEnabled: Boolean
        get() = prefs.getBoolean("smtp_enabled", false)
        set(value) = prefs.edit().putBoolean("smtp_enabled", value).apply()

    var smtpHost: String
        get() = prefs.getString("smtp_host", "smtp.web.de") ?: "smtp.web.de"
        set(value) = prefs.edit().putString("smtp_host", value.trim()).apply()

    var smtpPort: Int
        get() = prefs.getInt("smtp_port", 587)
        set(value) = prefs.edit().putInt("smtp_port", value).apply()

    var smtpUsername: String
        get() = prefs.getString("smtp_username", "") ?: ""
        set(value) = prefs.edit().putString("smtp_username", value.trim()).apply()

    var smtpPassword: String
        get() = prefs.getString("smtp_password", "") ?: ""
        set(value) = prefs.edit().putString("smtp_password", value.trim()).apply()

    var smtpRecipient: String
        get() = prefs.getString("smtp_recipient", "") ?: ""
        set(value) = prefs.edit().putString("smtp_recipient", value.trim()).apply()

    var smtpAttachOriginalPhoto: Boolean
        get() = prefs.getBoolean("smtp_attach_photo", false)
        set(value) = prefs.edit().putBoolean("smtp_attach_photo", value).apply()

    // --- Versand: Telegram Bot ---
    var telegramEnabled: Boolean
        get() = prefs.getBoolean("telegram_enabled", false)
        set(value) = prefs.edit().putBoolean("telegram_enabled", value).apply()

    var telegramBotToken: String
        get() = prefs.getString("telegram_bot_token", "") ?: ""
        set(value) = prefs.edit().putString("telegram_bot_token", value.trim()).apply()

    var telegramChatId: String
        get() = prefs.getString("telegram_chat_id", "") ?: ""
        set(value) = prefs.edit().putString("telegram_chat_id", value.trim()).apply()

    // --- Versand: Webhook (HTTP POST) ---
    var webhookEnabled: Boolean
        get() = prefs.getBoolean("webhook_enabled", false)
        set(value) = prefs.edit().putBoolean("webhook_enabled", value).apply()

    var webhookUrl: String
        get() = prefs.getString("webhook_url", "") ?: ""
        set(value) = prefs.edit().putString("webhook_url", value.trim()).apply()

    var webhookAuthHeader: String
        get() = prefs.getString("webhook_auth_header", "") ?: ""
        set(value) = prefs.edit().putString("webhook_auth_header", value.trim()).apply()

    // --- Direktdruck: WLAN-Drucker (IPP) ---
    var ippEnabled: Boolean
        get() = prefs.getBoolean("ipp_enabled", false)
        set(value) = prefs.edit().putBoolean("ipp_enabled", value).apply()

    var ippPrinterUri: String
        get() = prefs.getString("ipp_printer_uri", "") ?: ""
        set(value) = prefs.edit().putString("ipp_printer_uri", value.trim()).apply()

    var ippPrintScope: PrintModeScope
        get() = PrintModeScope.fromId(prefs.getString("ipp_print_scope", PrintModeScope.ALL.id))
        set(value) = prefs.edit().putString("ipp_print_scope", value.id).apply()

    var ippIgnoreErrors: Boolean
        get() = prefs.getBoolean("ipp_ignore_errors", true)
        set(value) = prefs.edit().putBoolean("ipp_ignore_errors", value).apply()

    var ippCopies: Int
        get() = prefs.getInt("ipp_copies", 1).coerceIn(1, 5)
        set(value) = prefs.edit().putInt("ipp_copies", value.coerceIn(1, 5)).apply()

    fun shouldAutoPrint(mode: ScanMode): Boolean {
        if (!ippEnabled || ippPrinterUri.isBlank()) return false
        return when (ippPrintScope) {
            PrintModeScope.ALL -> true
            PrintModeScope.RECIPES_ONLY -> mode == ScanMode.RECIPE
            PrintModeScope.HANDWRITING_ONLY -> mode == ScanMode.HANDWRITING
        }
    }

    // --- WhatsApp-Kachel ---
    var whatsAppTileMode: WhatsAppTileMode
        get() = WhatsAppTileMode.fromId(prefs.getString("whatsapp_tile_mode", WhatsAppTileMode.DIRECT_LATEST.id))
        set(value) = prefs.edit().putString("whatsapp_tile_mode", value.id).apply()

    var whatsAppCountryCode: String
        get() = (prefs.getString("whatsapp_country_code", "49") ?: "49").filter { it.isDigit() }.ifBlank { "49" }
        set(value) = prefs.edit().putString("whatsapp_country_code", value.filter { it.isDigit() }.ifBlank { "49" }).apply()

    var whatsAppRecentLimit: Int
        get() = prefs.getInt("whatsapp_recent_limit", 10).coerceIn(1, 50)
        set(value) = prefs.edit().putInt("whatsapp_recent_limit", value.coerceIn(1, 50)).apply()

    // --- Standbild-Lupe ---
    var magnifierDefaultZoom: Float
        get() {
            val saved = prefs.getFloat("magnifier_default_zoom", 3f)
            return if (saved in MAGNIFIER_ZOOM_PRESETS) saved else 3f
        }
        set(value) {
            val safe = if (value in MAGNIFIER_ZOOM_PRESETS) value else 3f
            prefs.edit().putFloat("magnifier_default_zoom", safe).apply()
        }

    var magnifierShowZoomButtons: Boolean
        get() = prefs.getBoolean("magnifier_show_zoom_buttons", true)
        set(value) = prefs.edit().putBoolean("magnifier_show_zoom_buttons", value).apply()

    var magnifierAutoTorch: Boolean
        get() = prefs.getBoolean("magnifier_auto_torch", true)
        set(value) = prefs.edit().putBoolean("magnifier_auto_torch", value).apply()

    // --- Nach-Hause-Navigation ---
    var homeAddress: String
        get() = prefs.getString("home_address", "") ?: ""
        set(value) = prefs.edit().putString("home_address", value.trim()).apply()

    var homeNavMode: NavigationTravelMode
        get() = NavigationTravelMode.fromId(prefs.getString("home_nav_mode", NavigationTravelMode.WALKING.id))
        set(value) = prefs.edit().putString("home_nav_mode", value.id).apply()

    var homeNavDirectStart: Boolean
        get() = prefs.getBoolean("home_nav_direct_start", true)
        set(value) = prefs.edit().putBoolean("home_nav_direct_start", value).apply()

    // --- Frag die KI ---
    var askAiUseGoogleSearch: Boolean
        get() = prefs.getBoolean("ask_ai_use_google_search", true)
        set(value) = prefs.edit().putBoolean("ask_ai_use_google_search", value).apply()

    var askAiModel: String
        get() = prefs.getString("ask_ai_model", "") ?: ""
        set(value) = prefs.edit().putString("ask_ai_model", value.trim()).apply()

    var askAiSystemPrompt: String
        get() = prefs.getString("ask_ai_system_prompt", "") ?: ""
        set(value) = prefs.edit().putString("ask_ai_system_prompt", value.trim()).apply()

    // --- Kontakte Zielkonto ---
    var contactAccountName: String
        get() = prefs.getString(KEY_ACCOUNT_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACCOUNT_NAME, value.trim()).apply()

    var contactAccountType: String
        get() = prefs.getString(KEY_ACCOUNT_TYPE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACCOUNT_TYPE, value.trim()).apply()

    // --- Startbildschirm-Kacheln: Ein/Aus, Reihenfolge & eigene Bezeichnung ---
    fun isToolEnabled(toolId: String, defaultEnabled: Boolean = true): Boolean {
        return prefs.getBoolean("tool_enabled_$toolId", defaultEnabled)
    }

    fun setToolEnabled(toolId: String, enabled: Boolean) {
        prefs.edit().putBoolean("tool_enabled_$toolId", enabled).apply()
    }

    var toolOrder: List<String>
        get() {
            val raw = prefs.getString("tool_order", "") ?: ""
            if (raw.isBlank()) return emptyList()
            return raw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        }
        set(value) {
            prefs.edit().putString("tool_order", value.joinToString(",")).apply()
        }

    fun getCustomToolTitleRaw(toolId: String): String {
        return prefs.getString("tool_title_$toolId", "") ?: ""
    }

    fun getToolTitle(toolId: String, defaultTitle: String): String {
        return getCustomToolTitleRaw(toolId).trim().ifBlank { defaultTitle }
    }

    fun setToolTitle(toolId: String, customTitle: String) {
        val clean = customTitle.trim()
        if (clean.isBlank()) {
            prefs.edit().remove("tool_title_$toolId").apply()
        } else {
            prefs.edit().putString("tool_title_$toolId", clean).apply()
        }
    }

    fun resetToolCustomization(toolIds: List<String>) {
        val editor = prefs.edit().remove("tool_order")
        toolIds.forEach { id -> editor.remove("tool_title_$id") }
        editor.apply()
    }
}
