package com.omahelfer.app.ui.admin

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.omahelfer.app.contacts.RecentContactsStore
import com.omahelfer.app.core.WhatsAppTileMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import com.omahelfer.app.core.NavigationTravelMode
import com.omahelfer.app.navigation.HomeNavigationLauncher
import com.omahelfer.app.navigation.HomeNavigationResult
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.omahelfer.app.contacts.ContactRepository
import com.omahelfer.app.ai.AiEndpointStage
import com.omahelfer.app.ai.AiStageResolver
import com.omahelfer.app.core.AiProvider
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import com.omahelfer.app.core.PrintModeScope
import com.omahelfer.app.core.ToolRegistry
import com.omahelfer.app.printing.DiscoveredPrinter
import com.omahelfer.app.printing.IppPrintService
import com.omahelfer.app.printing.IppPrinterDiscovery
import com.omahelfer.app.scans.ScanAiClient
import com.omahelfer.app.scans.ScanDeliveryService
import com.omahelfer.app.scans.ScanHistoryStore
import com.omahelfer.app.scans.ScanJobStatus
import com.omahelfer.app.scans.ScanMode
import com.omahelfer.app.scans.ScanProcessingWorker
import com.omahelfer.app.scans.ScanRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminSettingsScreen(
    settings: AppSettings,
    permissionRefreshKey: Int,
    onRequestPermissions: () -> Unit,
    onClose: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Konfig", "Scans", "Logs")
    // Nach einem Import muss die Konfig-Seite alle Felder neu einlesen
    var importCounter by remember { mutableIntStateOf(0) }
    var importMessage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF3F4F6))
            .safeDrawingPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E293B))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Admin-Einstellungen",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Button(
                onClick = onClose,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E5F5C)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Schließen", color = Color.White)
            }
        }

        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, fontWeight = FontWeight.SemiBold) }
                )
            }
        }

        when (selectedTab) {
            0 -> key(importCounter) {
                AdminConfigTab(
                    settings = settings,
                    permissionRefreshKey = permissionRefreshKey,
                    initialStatus = importMessage,
                    onRequestPermissions = onRequestPermissions,
                    onImported = { message ->
                        importMessage = message
                        importCounter++
                    }
                )
            }
            1 -> AdminScansTab(settings = settings)
            2 -> AdminLogsTab()
        }
    }
}

@Composable
private fun AdminConfigTab(
    settings: AppSettings,
    permissionRefreshKey: Int,
    initialStatus: String,
    onRequestPermissions: () -> Unit,
    onImported: (message: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(settings.aiProvider) }
    var apiKey by remember { mutableStateOf(settings.aiApiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var aiModel by remember { mutableStateOf(settings.aiModel) }
    var aiBaseUrl by remember { mutableStateOf(settings.aiBaseUrl) }
    var customRecipePrompt by remember { mutableStateOf(settings.customRecipePrompt) }
    var customHandwritingPrompt by remember { mutableStateOf(settings.customHandwritingPrompt) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }

    // KI-API Stufe 2 & Stufe 3 (Fallback)
    var aiStage2Model by remember { mutableStateOf(settings.aiStage2Model) }
    var fallbackEnabled by remember { mutableStateOf(settings.fallbackEnabled) }
    var fallbackProvider by remember { mutableStateOf(settings.fallbackProvider) }
    var fallbackApiKey by remember { mutableStateOf(settings.fallbackApiKey) }
    var showFallbackKey by remember { mutableStateOf(false) }
    var fallbackBaseUrl by remember { mutableStateOf(settings.fallbackBaseUrl) }
    var fallbackModel by remember { mutableStateOf(settings.fallbackModel) }
    var fetchedFallbackModels by remember { mutableStateOf<List<String>>(emptyList()) }

    var smtpEnabled by remember { mutableStateOf(settings.smtpEnabled) }
    var smtpHost by remember { mutableStateOf(settings.smtpHost) }
    var smtpPort by remember { mutableStateOf(settings.smtpPort.toString()) }
    var smtpUser by remember { mutableStateOf(settings.smtpUsername) }
    var smtpPass by remember { mutableStateOf(settings.smtpPassword) }
    var showSmtpPass by remember { mutableStateOf(false) }
    var smtpRecipient by remember { mutableStateOf(settings.smtpRecipient) }
    var smtpAttachPhoto by remember { mutableStateOf(settings.smtpAttachOriginalPhoto) }

    var telegramEnabled by remember { mutableStateOf(settings.telegramEnabled) }
    var telegramToken by remember { mutableStateOf(settings.telegramBotToken) }
    var telegramChatId by remember { mutableStateOf(settings.telegramChatId) }

    var webhookEnabled by remember { mutableStateOf(settings.webhookEnabled) }
    var webhookUrl by remember { mutableStateOf(settings.webhookUrl) }
    var webhookAuth by remember { mutableStateOf(settings.webhookAuthHeader) }

    // WLAN-Drucker (IPP)
    var ippEnabled by remember { mutableStateOf(settings.ippEnabled) }
    var ippPrinterUri by remember { mutableStateOf(settings.ippPrinterUri) }
    var ippPrintScope by remember { mutableStateOf(settings.ippPrintScope) }
    var ippIgnoreErrors by remember { mutableStateOf(settings.ippIgnoreErrors) }
    var ippCopies by remember { mutableStateOf(settings.ippCopies.toString()) }
    var discoveredPrinters by remember { mutableStateOf<List<DiscoveredPrinter>>(emptyList()) }

    // WhatsApp-Kachel
    var whatsAppMode by remember { mutableStateOf(settings.whatsAppTileMode) }
    var whatsAppCountryCode by remember { mutableStateOf(settings.whatsAppCountryCode) }
    var whatsAppRecentLimit by remember { mutableIntStateOf(settings.whatsAppRecentLimit) }
    val recentContactsStore = remember { RecentContactsStore(context) }
    var recentContactsList by remember { mutableStateOf(recentContactsStore.getAll()) }

    // Standbild-Lupe
    var magnifierDefaultZoom by remember { mutableFloatStateOf(settings.magnifierDefaultZoom) }
    var magnifierShowZoomButtons by remember { mutableStateOf(settings.magnifierShowZoomButtons) }
    var magnifierAutoTorch by remember { mutableStateOf(settings.magnifierAutoTorch) }

    // Nach-Hause-Navigation
    var homeAddress by remember { mutableStateOf(settings.homeAddress) }
    var homeNavMode by remember { mutableStateOf(settings.homeNavMode) }
    var homeNavDirectStart by remember { mutableStateOf(settings.homeNavDirectStart) }

    // Frag die KI
    var askAiUseGoogleSearch by remember { mutableStateOf(settings.askAiUseGoogleSearch) }
    var askAiModel by remember { mutableStateOf(settings.askAiModel) }
    var askAiSystemPrompt by remember { mutableStateOf(settings.askAiSystemPrompt) }

    // Startbildschirm-Kacheln (Reihenfolge, Bezeichnung, Aktiviert)
    var orderedToolIds by remember {
        mutableStateOf(ToolRegistry.orderedAllTools(settings).map { it.id })
    }
    var customToolTitles by remember {
        mutableStateOf(
            ToolRegistry.allTools.associate { it.id to settings.getCustomToolTitleRaw(it.id) }
        )
    }
    var toolEnabledMap by remember {
        mutableStateOf(
            ToolRegistry.allTools.associate { it.id to settings.isToolEnabled(it.id, it.defaultEnabled) }
        )
    }

    var adminPin by remember { mutableStateOf(settings.adminPin) }

    var selectedAccountName by remember { mutableStateOf(settings.contactAccountName) }
    var selectedAccountType by remember { mutableStateOf(settings.contactAccountType) }
    val discoveredAccounts = remember(permissionRefreshKey) {
        ContactRepository(context).discoverContactAccounts()
    }

    var adminAlertEnabled by remember { mutableStateOf(settings.adminAlertEnabled) }

    var statusBanner by remember { mutableStateOf(initialStatus) }
    var isTesting by remember { mutableStateOf(false) }

    val hasCam = remember(permissionRefreshKey) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }
    val hasWriteContacts = remember(permissionRefreshKey) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val hasReadContacts = remember(permissionRefreshKey) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun saveAll() {
        settings.aiProvider = provider
        settings.aiApiKey = apiKey
        settings.aiModel = aiModel
        settings.aiBaseUrl = aiBaseUrl
        settings.customRecipePrompt = customRecipePrompt
        settings.aiStage2Model = aiStage2Model
        settings.fallbackEnabled = fallbackEnabled
        settings.fallbackProvider = fallbackProvider
        settings.fallbackApiKey = fallbackApiKey
        settings.fallbackBaseUrl = fallbackBaseUrl
        settings.fallbackModel = fallbackModel
        settings.customHandwritingPrompt = customHandwritingPrompt

        settings.smtpEnabled = smtpEnabled
        settings.smtpHost = smtpHost
        settings.smtpPort = smtpPort.toIntOrNull() ?: 587
        settings.smtpUsername = smtpUser
        settings.smtpPassword = smtpPass
        settings.smtpRecipient = smtpRecipient
        settings.smtpAttachOriginalPhoto = smtpAttachPhoto

        settings.telegramEnabled = telegramEnabled
        settings.telegramBotToken = telegramToken
        settings.telegramChatId = telegramChatId

        settings.webhookEnabled = webhookEnabled
        settings.webhookUrl = webhookUrl
        settings.webhookAuthHeader = webhookAuth

        settings.ippEnabled = ippEnabled
        settings.ippPrinterUri = ippPrinterUri
        settings.ippPrintScope = ippPrintScope
        settings.ippIgnoreErrors = ippIgnoreErrors
        settings.ippCopies = (ippCopies.toIntOrNull() ?: 1).coerceIn(1, 5)

        settings.whatsAppTileMode = whatsAppMode
        settings.whatsAppCountryCode = whatsAppCountryCode
        settings.whatsAppRecentLimit = whatsAppRecentLimit

        settings.magnifierDefaultZoom = magnifierDefaultZoom
        settings.magnifierShowZoomButtons = magnifierShowZoomButtons
        settings.magnifierAutoTorch = magnifierAutoTorch

        settings.homeAddress = homeAddress
        settings.homeNavMode = homeNavMode
        settings.homeNavDirectStart = homeNavDirectStart

        settings.askAiUseGoogleSearch = askAiUseGoogleSearch
        settings.askAiModel = askAiModel
        settings.askAiSystemPrompt = askAiSystemPrompt

        settings.toolOrder = orderedToolIds
        ToolRegistry.allTools.forEach { tool ->
            settings.setToolTitle(tool.id, customToolTitles[tool.id].orEmpty())
            settings.setToolEnabled(tool.id, toolEnabledMap[tool.id] ?: tool.defaultEnabled)
        }

        settings.contactAccountName = selectedAccountName
        settings.contactAccountType = selectedAccountType
        settings.adminPin = adminPin
        settings.adminAlertEnabled = adminAlertEnabled

        AppLogger.info("Admin", "Einstellungen gespeichert.")
        statusBanner = "Einstellungen gespeichert."
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        if (statusBanner.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE0F2FE))) {
                Text(
                    text = statusBanner,
                    modifier = Modifier.padding(12.dp),
                    fontSize = 14.sp,
                    color = Color(0xFF0C4A6E)
                )
            }
        }

        // 1. Berechtigungen
        AdminSectionCard("1. Berechtigungen") {
            Text(
                text = "Kamera: ${if (hasCam) "OK" else "Fehlt"}  |  Kontakte: ${if (hasWriteContacts && hasReadContacts) "OK" else "Fehlt"}",
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                Text("Kamera & Kontakte freigeben")
            }
        }

        // 2. KI-API (3-Stufen-Fallback)
        AdminSectionCard("2. KI-API (3-Stufen-Fallback)") {
            Text(
                text = "Stufe 1: Haupt-API",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = Color(0xFF1E293B)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AiProvider.entries.forEach { p ->
                    FilterChip(
                        selected = provider == p,
                        onClick = {
                            provider = p
                            fetchedModels = emptyList()
                            if (p == AiProvider.GEMINI && (aiModel.isBlank() || aiModel.startsWith("gpt") || aiModel.contains("/"))) {
                                aiModel = AppSettings.DEFAULT_GEMINI_MODEL
                            } else if (p == AiProvider.OPENAI_COMPATIBLE && aiModel.startsWith("gemini")) {
                                aiModel = AiStageResolver.defaultModelFor(p, aiBaseUrl)
                            }
                        },
                        label = { Text(p.displayName) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("API-Key (Stufe 1 & 2)") },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = showApiKey, onCheckedChange = { showApiKey = it })
                Spacer(modifier = Modifier.width(8.dp))
                Text("Key anzeigen", fontSize = 13.sp)
            }

            if (provider == AiProvider.OPENAI_COMPATIBLE) {
                OutlinedTextField(
                    value = aiBaseUrl,
                    onValueChange = { aiBaseUrl = it },
                    label = { Text("Base-URL (z.B. https://openrouter.ai/api/v1)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            OutlinedTextField(
                value = aiModel,
                onValueChange = { aiModel = it },
                label = { Text("Stufe 1 Modell-ID (oder unten laden)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (fetchedModels.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text("Für Stufe 1 antippen:", fontSize = 12.sp, color = Color(0xFF475569))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    fetchedModels.forEach { m ->
                        FilterChip(
                            selected = aiModel == m,
                            onClick = { aiModel = m },
                            label = { Text(m, fontSize = 12.sp) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = !isTesting,
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Lade verfügbare Modelle (Stufe 1/2)..."
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ScanAiClient().fetchAvailableModels(provider, apiKey, aiBaseUrl) }
                            }
                            isTesting = false
                            result.fold(
                                onSuccess = { list ->
                                    fetchedModels = list
                                    statusBanner = if (list.isEmpty()) {
                                        "Keine passenden Modelle gemeldet."
                                    } else {
                                        "${list.size} Modelle geladen – oben für Stufe 1 oder unten für Stufe 2 auswählen."
                                    }
                                },
                                onFailure = { err ->
                                    statusBanner = "Modell-Abruf fehlgeschlagen: ${err.message}"
                                }
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Modelle laden")
                }
                OutlinedButton(
                    enabled = !isTesting,
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Teste Stufe 1..."
                        scope.launch {
                            val stage1 = AiEndpointStage(
                                stageLabel = "Stufe 1",
                                provider = provider,
                                apiKey = apiKey,
                                model = aiModel,
                                baseUrl = aiBaseUrl
                            )
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ScanAiClient().testStage(stage1) }
                            }
                            isTesting = false
                            statusBanner = result.fold(
                                onSuccess = { "OK: $it" },
                                onFailure = { "Stufe 1 Fehler: ${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stufe 1 testen")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            // --- Stufe 2 ---
            Text(
                text = "Stufe 2: 2. Modell beim selben Anbieter (optional)",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = Color(0xFF1E293B)
            )
            Text(
                text = "Wird automatisch versucht, wenn Stufe 1 überlastet oder am Limit ist.",
                fontSize = 12.sp,
                color = Color(0xFF64748B)
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = aiStage2Model,
                onValueChange = { aiStage2Model = it },
                label = { Text("Stufe 2 Modell-ID (leer = aus, z.B. ein Flash-Modell)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (fetchedModels.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text("Für Stufe 2 antippen:", fontSize = 12.sp, color = Color(0xFF475569))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    fetchedModels.forEach { m ->
                        FilterChip(
                            selected = aiStage2Model == m,
                            onClick = { aiStage2Model = m },
                            label = { Text(m, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (aiStage2Model.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    enabled = !isTesting,
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Teste Stufe 2..."
                        scope.launch {
                            val stage2 = AiEndpointStage(
                                stageLabel = "Stufe 2",
                                provider = provider,
                                apiKey = apiKey,
                                model = aiStage2Model,
                                baseUrl = aiBaseUrl
                            )
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ScanAiClient().testStage(stage2) }
                            }
                            isTesting = false
                            statusBanner = result.fold(
                                onSuccess = { "OK: $it" },
                                onFailure = { "Stufe 2 Fehler: ${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Stufe 2 testen")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            // --- Stufe 3 ---
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Stufe 3: Fallback-Anbieter",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFF1E293B)
                    )
                    Text(
                        text = "Greift automatisch, wenn Stufe 1 & 2 fehlschlagen (z.B. OpenRouter).",
                        fontSize = 12.sp,
                        color = Color(0xFF64748B)
                    )
                }
                Switch(
                    checked = fallbackEnabled,
                    onCheckedChange = { fallbackEnabled = it }
                )
            }

            if (fallbackEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                Text("Schnellauswahl:", fontSize = 12.sp, color = Color(0xFF475569))
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = fallbackProvider == AiProvider.OPENAI_COMPATIBLE &&
                            AiStageResolver.isOpenRouter(fallbackBaseUrl),
                        onClick = {
                            fallbackProvider = AiProvider.OPENAI_COMPATIBLE
                            fallbackBaseUrl = AiStageResolver.OPENROUTER_BASE_URL
                            fallbackModel = AiStageResolver.OPENROUTER_FREE_MODEL
                            fetchedFallbackModels = emptyList()
                        },
                        label = { Text("OpenRouter (Gratis)") }
                    )
                    FilterChip(
                        selected = fallbackProvider == AiProvider.OPENAI_COMPATIBLE &&
                            fallbackBaseUrl.contains("mistral.ai", ignoreCase = true),
                        onClick = {
                            fallbackProvider = AiProvider.OPENAI_COMPATIBLE
                            fallbackBaseUrl = AiStageResolver.MISTRAL_BASE_URL
                            fallbackModel = AiStageResolver.MISTRAL_DEFAULT_MODEL
                            fetchedFallbackModels = emptyList()
                        },
                        label = { Text("Mistral (Gratis)") }
                    )
                    FilterChip(
                        selected = fallbackProvider == AiProvider.GEMINI,
                        onClick = {
                            fallbackProvider = AiProvider.GEMINI
                            if (fallbackModel.isBlank() || fallbackModel.contains("/")) {
                                fallbackModel = AppSettings.DEFAULT_GEMINI_MODEL
                            }
                            fetchedFallbackModels = emptyList()
                        },
                        label = { Text("Gemini (2. Key)") }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = fallbackApiKey,
                    onValueChange = { fallbackApiKey = it },
                    label = { Text("Fallback API-Key (z.B. sk-or-v1-...)") },
                    singleLine = true,
                    visualTransformation = if (showFallbackKey) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = showFallbackKey, onCheckedChange = { showFallbackKey = it })
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Fallback-Key anzeigen", fontSize = 13.sp)
                }

                if (fallbackProvider == AiProvider.OPENAI_COMPATIBLE) {
                    OutlinedTextField(
                        value = fallbackBaseUrl,
                        onValueChange = { fallbackBaseUrl = it },
                        label = { Text("Fallback Base-URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }

                OutlinedTextField(
                    value = fallbackModel,
                    onValueChange = { fallbackModel = it },
                    label = { Text("Fallback Modell-ID (z.B. openrouter/free)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (fetchedFallbackModels.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Verfügbare Fallback-Modelle:", fontSize = 12.sp, color = Color(0xFF475569))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        fetchedFallbackModels.forEach { m ->
                            FilterChip(
                                selected = fallbackModel == m,
                                onClick = { fallbackModel = m },
                                label = { Text(m, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = !isTesting,
                        onClick = {
                            saveAll()
                            isTesting = true
                            statusBanner = "Lade Fallback-Modelle..."
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        ScanAiClient().fetchAvailableModels(
                                            fallbackProvider,
                                            fallbackApiKey,
                                            fallbackBaseUrl
                                        )
                                    }
                                }
                                isTesting = false
                                res.fold(
                                    onSuccess = { list ->
                                        fetchedFallbackModels = list
                                        statusBanner = if (list.isEmpty()) {
                                            "Keine Fallback-Modelle gemeldet."
                                        } else {
                                            "${list.size} Fallback-Modelle geladen."
                                        }
                                    },
                                    onFailure = { err ->
                                        statusBanner = "Fallback-Modelle Fehler: ${err.message}"
                                    }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Modelle laden")
                    }
                    OutlinedButton(
                        enabled = !isTesting,
                        onClick = {
                            saveAll()
                            isTesting = true
                            statusBanner = "Teste Stufe 3 (Fallback)..."
                            scope.launch {
                                val stage3 = AiEndpointStage(
                                    stageLabel = "Stufe 3",
                                    provider = fallbackProvider,
                                    apiKey = fallbackApiKey,
                                    model = fallbackModel,
                                    baseUrl = fallbackBaseUrl
                                )
                                val res = withContext(Dispatchers.IO) {
                                    runCatching { ScanAiClient().testStage(stage3) }
                                }
                                isTesting = false
                                statusBanner = res.fold(
                                    onSuccess = { "OK: $it" },
                                    onFailure = { "Stufe 3 Fehler: ${it.message}" }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Stufe 3 testen")
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            OutlinedTextField(
                value = customRecipePrompt,
                onValueChange = { customRecipePrompt = it },
                label = { Text("Eigener Rezept-Prompt (leer = Standard)") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = customHandwritingPrompt,
                onValueChange = { customHandwritingPrompt = it },
                label = { Text("Eigener Handschrift-Prompt (leer = Standard)") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 3. Direktdruck per WLAN-Drucker (IPP)
        AdminSectionCard("3. Direktdruck per WLAN-Drucker (IPP)") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Automatisch im WLAN drucken", fontWeight = FontWeight.Medium)
                Switch(checked = ippEnabled, onCheckedChange = { ippEnabled = it })
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PrintModeScope.entries.forEach { s ->
                    FilterChip(
                        selected = ippPrintScope == s,
                        onClick = { ippPrintScope = s },
                        label = { Text(s.displayName) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                enabled = !isTesting,
                onClick = {
                    isTesting = true
                    statusBanner = "Suche WLAN-Drucker im Netzwerk (ca. 5 Sek.)..."
                    scope.launch {
                        val list = withContext(Dispatchers.IO) {
                            IppPrinterDiscovery.discoverPrinters(context)
                        }
                        discoveredPrinters = list
                        isTesting = false
                        statusBanner = if (list.isEmpty()) {
                            "Keine Drucker automatisch gefunden. Bitte IP-Adresse manuell eintragen (z.B. 192.168.178.50)."
                        } else {
                            "${list.size} WLAN-Drucker gefunden – bitte antippen zum Übernehmen."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("WLAN-Drucker suchen")
            }

            if (discoveredPrinters.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                discoveredPrinters.forEach { printer ->
                    FilterChip(
                        selected = ippPrinterUri == printer.uri,
                        onClick = { ippPrinterUri = printer.uri },
                        label = { Text("${printer.displayName} (${printer.uri})", fontSize = 12.sp) },
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = ippPrinterUri,
                onValueChange = { ippPrinterUri = it },
                label = { Text("Drucker-Adresse (IP oder http://IP:631/ipp/print)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = ippCopies,
                onValueChange = { ippCopies = it.filter { c -> c.isDigit() }.take(1) },
                label = { Text("Anzahl Kopien (1–5)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            ) {
                Text("Druckfehler still ignorieren (Drucker aus / unterwegs)", fontSize = 13.sp, modifier = Modifier.weight(1f))
                Switch(checked = ippIgnoreErrors, onCheckedChange = { ippIgnoreErrors = it })
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = !isTesting && ippPrinterUri.isNotBlank(),
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Prüfe WLAN-Drucker..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { IppPrintService().probePrinter(settings.ippPrinterUri) }
                            }
                            isTesting = false
                            statusBanner = res.fold(
                                onSuccess = { "OK: ${it.summary}" },
                                onFailure = { "Drucker nicht erreichbar: ${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Drucker prüfen")
                }
                OutlinedButton(
                    enabled = !isTesting && ippPrinterUri.isNotBlank(),
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Sende Testseite an Drucker..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { IppPrintService().printTestPage(context, settings.ippPrinterUri) }
                            }
                            isTesting = false
                            statusBanner = res.fold(
                                onSuccess = { "Erfolg: $it" },
                                onFailure = { "Testdruck-Fehler: ${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Testdruck")
                }
            }
        }

        // 4. Hintergrund-Versand: E-Mail (SMTP)
        AdminSectionCard("4. PDF-Versand per E-Mail (SMTP)") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Per E-Mail senden", fontWeight = FontWeight.Medium)
                Switch(checked = smtpEnabled, onCheckedChange = { smtpEnabled = it })
            }

            if (smtpEnabled) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = smtpHost == "smtp.web.de" && smtpPort == "587",
                        onClick = {
                            smtpHost = "smtp.web.de"
                            smtpPort = "587"
                        },
                        label = { Text("WEB.DE (587)") }
                    )
                    FilterChip(
                        selected = smtpHost == "smtp.web.de" && smtpPort == "465",
                        onClick = {
                            smtpHost = "smtp.web.de"
                            smtpPort = "465"
                        },
                        label = { Text("WEB.DE (465)") }
                    )
                    FilterChip(
                        selected = smtpHost == "smtp.gmail.com" && smtpPort == "587",
                        onClick = {
                            smtpHost = "smtp.gmail.com"
                            smtpPort = "587"
                        },
                        label = { Text("Gmail (587)") }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = smtpHost,
                    onValueChange = { smtpHost = it },
                    label = { Text("SMTP-Server (z.B. smtp.web.de)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = smtpPort,
                    onValueChange = { smtpPort = it },
                    label = { Text("Port (587 = STARTTLS, 465 = SSL)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = smtpUser,
                    onValueChange = { smtpUser = it },
                    label = { Text("Absender-E-Mail (z.B. oma@web.de)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = smtpPass,
                    onValueChange = { smtpPass = it },
                    label = { Text("Passwort / WEB.DE App-Passwort") },
                    visualTransformation = if (showSmtpPass) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = showSmtpPass, onCheckedChange = { showSmtpPass = it })
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Passwort anzeigen", fontSize = 13.sp)
                }
                OutlinedTextField(
                    value = smtpRecipient,
                    onValueChange = { smtpRecipient = it },
                    label = { Text("Empfänger-E-Mail (deine Adresse)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Text("Originalfoto mit anhängen", fontSize = 14.sp)
                    Switch(checked = smtpAttachPhoto, onCheckedChange = { smtpAttachPhoto = it })
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    enabled = !isTesting,
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Sende Test-E-Mail..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { ScanDeliveryService().sendTestEmail(settings) }
                            }
                            isTesting = false
                            statusBanner = res.fold(
                                onSuccess = { "Test-E-Mail erfolgreich gesendet!" },
                                onFailure = { "SMTP-Fehler: ${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Test-E-Mail senden")
                }
            }
        }

        // 5. Hintergrund-Versand: Telegram Bot
        AdminSectionCard("5. PDF-Versand per Telegram Bot") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Per Telegram senden", fontWeight = FontWeight.Medium)
                Switch(checked = telegramEnabled, onCheckedChange = { telegramEnabled = it })
            }
            if (telegramEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = telegramToken,
                    onValueChange = { telegramToken = it },
                    label = { Text("Bot-Token (von @BotFather)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = telegramChatId,
                    onValueChange = { telegramChatId = it },
                    label = { Text("Deine Chat-ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    enabled = !isTesting,
                    onClick = {
                        saveAll()
                        isTesting = true
                        statusBanner = "Sende Telegram-Test..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { ScanDeliveryService().sendTestTelegram(settings) }
                            }
                            isTesting = false
                            statusBanner = res.fold(
                                onSuccess = { "Telegram-Test gesendet!" },
                                onFailure = { "Telegram-Fehler: ${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Telegram testen")
                }
            }
        }

        // 6. Hintergrund-Versand: Webhook
        AdminSectionCard("6. PDF-Versand per Webhook (optional)") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Per HTTP POST senden", fontWeight = FontWeight.Medium)
                Switch(checked = webhookEnabled, onCheckedChange = { webhookEnabled = it })
            }
            if (webhookEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = webhookUrl,
                    onValueChange = { webhookUrl = it },
                    label = { Text("Webhook-URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = webhookAuth,
                    onValueChange = { webhookAuth = it },
                    label = { Text("Authorization-Header (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 7. WhatsApp-Kachel
        AdminSectionCard("7. WhatsApp-Kachel") {
            Text("Verhalten beim Antippen:", fontSize = 13.sp, color = Color(0xFF475569))
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WhatsAppTileMode.entries.forEach { m ->
                    FilterChip(
                        selected = whatsAppMode == m,
                        onClick = { whatsAppMode = m },
                        label = { Text(m.displayName) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = whatsAppCountryCode,
                onValueChange = { whatsAppCountryCode = it.filter { c -> c.isDigit() }.take(4) },
                label = { Text("Standard-Ländervorwahl ohne + (z.B. 49 für DE)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (whatsAppMode == WhatsAppTileMode.RECENT_LIST) {
                Spacer(modifier = Modifier.height(8.dp))
                Text("Max. angezeigte Kontakte in der Liste:", fontSize = 13.sp, color = Color(0xFF475569))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(5, 10, 20, 50).forEach { limit ->
                        FilterChip(
                            selected = whatsAppRecentLimit == limit,
                            onClick = { whatsAppRecentLimit = limit },
                            label = { Text(if (limit == 50) "Alle (50)" else "$limit") }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            val latestName = recentContactsList.firstOrNull()?.let { "${it.name} (${it.phone})" } ?: "keiner"
            Text(
                text = "Über die App gespeicherte Kontakte: ${recentContactsList.size} • Neuester: $latestName",
                fontSize = 12.sp,
                color = Color(0xFF475569)
            )
            if (recentContactsList.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        recentContactsStore.clear()
                        recentContactsList = emptyList()
                        statusBanner = "Verlauf der gespeicherten App-Kontakte geleert."
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kontakt-Verlauf für WhatsApp leeren")
                }
            }
        }

        // 8. Standbild-Lupe
        AdminSectionCard("8. Standbild-Lupe") {
            Text("Standard-Zoom beim Öffnen:", fontSize = 13.sp, color = Color(0xFF475569))
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSettings.MAGNIFIER_ZOOM_PRESETS.forEach { zoom ->
                    FilterChip(
                        selected = magnifierDefaultZoom == zoom,
                        onClick = { magnifierDefaultZoom = zoom },
                        label = { Text("${zoom.toInt()}x") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Zoom-Tasten (2x / 3x / 5x) anzeigen", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = magnifierShowZoomButtons,
                    onCheckedChange = { magnifierShowZoomButtons = it }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Licht beim Öffnen automatisch an", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = magnifierAutoTorch,
                    onCheckedChange = { magnifierAutoTorch = it }
                )
            }
        }

        // 9. Nach-Hause-Navigation
        AdminSectionCard("9. Nach-Hause-Navigation") {
            OutlinedTextField(
                value = homeAddress,
                onValueChange = { homeAddress = it },
                label = { Text("Heimadresse (Straße, Hausnr., PLZ Ort)") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text("Verkehrsmittel:", fontSize = 13.sp, color = Color(0xFF475569))
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NavigationTravelMode.entries.forEach { m ->
                    FilterChip(
                        selected = homeNavMode == m,
                        onClick = { homeNavMode = m },
                        label = { Text(m.displayName) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Direkter Navigationsstart", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (homeNavMode.googleNavMode != null) {
                            "Startet Google Maps sofort ohne Bestätigungstippen."
                        } else {
                            "Bei ÖPNV öffnet Google Maps direkt die Verbindungsauswahl."
                        },
                        fontSize = 12.sp,
                        color = Color(0xFF64748B)
                    )
                }
                Switch(
                    checked = homeNavDirectStart,
                    onCheckedChange = { homeNavDirectStart = it }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                enabled = homeAddress.isNotBlank(),
                onClick = {
                    saveAll()
                    val res = HomeNavigationLauncher.startNavigation(context, settings)
                    if (res is HomeNavigationResult.Error) {
                        statusBanner = "Navigation-Fehler: ${res.omaMessage}"
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Navigation testen")
            }
        }

        // 10. Frag die KI
        AdminSectionCard("10. Frag die KI") {
            Text(
                text = "Nutzt automatisch die 3-Stufen-KI-Kette aus Abschnitt 2.",
                fontSize = 12.sp,
                color = Color(0xFF475569)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Google-Suche aktivieren (Gemini)", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "Hilft bei aktuellen Infos (Öffnungszeiten, Wetter, Preise).",
                        fontSize = 12.sp,
                        color = Color(0xFF64748B)
                    )
                }
                Switch(
                    checked = askAiUseGoogleSearch,
                    onCheckedChange = { askAiUseGoogleSearch = it }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = askAiModel,
                onValueChange = { askAiModel = it },
                label = { Text("Eigenes Chat-Modell (optional, leer = Hauptmodell)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = askAiSystemPrompt,
                onValueChange = { askAiSystemPrompt = it },
                label = { Text("Eigener System-Prompt (leer = Oma-Standard)") },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 11. Kontakte Zielkonto
        AdminSectionCard("11. Kontakte-Zielkonto") {
            Text(
                text = "Aktiv: ${if (selectedAccountName.isBlank()) "Standard (Gerät)" else "$selectedAccountName ($selectedAccountType)"}",
                fontSize = 13.sp,
                color = Color(0xFF475569)
            )
            Spacer(modifier = Modifier.height(8.dp))
            discoveredAccounts.forEach { acc ->
                val isSelected = acc.name == selectedAccountName && acc.type == selectedAccountType
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        selectedAccountName = acc.name
                        selectedAccountType = acc.type
                    },
                    label = { Text(acc.displayLabel) },
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }

        // 9. Startbildschirm-Kacheln (Reihenfolge, Bezeichnung & Sichtbarkeit)
        AdminSectionCard("12. Startbildschirm-Kacheln (Reihenfolge & Name)") {
            Text(
                text = "Reihenfolge per Pfeiltasten ändern und eigene Bezeichnungen festlegen (leer = Standard).",
                fontSize = 12.sp,
                color = Color(0xFF475569)
            )
            Spacer(modifier = Modifier.height(8.dp))

            val toolsById = remember { ToolRegistry.allTools.associateBy { it.id } }

            orderedToolIds.forEachIndexed { index, toolId ->
                val def = toolsById[toolId] ?: return@forEachIndexed
                val isEnabled = toolEnabledMap[toolId] ?: def.defaultEnabled
                val customTitle = customToolTitles[toolId].orEmpty()

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF8FAFC)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .background(def.backgroundColor, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "${index + 1}.",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = def.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF334155)
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    enabled = index > 0,
                                    onClick = {
                                        if (index > 0) {
                                            val mutable = orderedToolIds.toMutableList()
                                            val moved = mutable.removeAt(index)
                                            mutable.add(index - 1, moved)
                                            orderedToolIds = mutable
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = "Nach oben"
                                    )
                                }
                                IconButton(
                                    enabled = index < orderedToolIds.lastIndex,
                                    onClick = {
                                        if (index < orderedToolIds.lastIndex) {
                                            val mutable = orderedToolIds.toMutableList()
                                            val moved = mutable.removeAt(index)
                                            mutable.add(index + 1, moved)
                                            orderedToolIds = mutable
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Nach unten"
                                    )
                                }
                                Switch(
                                    checked = isEnabled,
                                    onCheckedChange = { checked ->
                                        toolEnabledMap = toolEnabledMap.toMutableMap().apply {
                                            put(toolId, checked)
                                        }
                                    }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = customTitle,
                            onValueChange = { updated ->
                                customToolTitles = customToolTitles.toMutableMap().apply {
                                    put(toolId, updated)
                                }
                            },
                            label = { Text("Bezeichnung (Standard: ${def.title})") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    val defaultIds = ToolRegistry.allTools.map { it.id }
                    settings.resetToolCustomization(defaultIds)
                    orderedToolIds = defaultIds
                    customToolTitles = defaultIds.associateWith { "" }
                    statusBanner = "Kachel-Reihenfolge und Bezeichnungen auf Standard zurückgesetzt."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Standard-Reihenfolge & Namen wiederherstellen")
            }
        }

        // 10. Admin-PIN
        AdminSectionCard("13. Zusätzliche Admin-PIN (optional)") {
            OutlinedTextField(
                value = adminPin,
                onValueChange = { adminPin = it },
                label = { Text("PIN (leer lassen = nur 3-Sekunden-Halten)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 14. Meldung an Angehörige
        AdminAlertSection(
            settings = settings,
            enabled = adminAlertEnabled,
            onEnabledChange = { adminAlertEnabled = it },
            canUseTelegram = telegramEnabled && telegramToken.isNotBlank() && telegramChatId.isNotBlank(),
            canUseEmail = smtpEnabled && smtpHost.isNotBlank() && smtpUser.isNotBlank() &&
                smtpPass.isNotBlank() && smtpRecipient.isNotBlank(),
            onSaveAll = { saveAll() }
        )

        // 15. Einstellungen exportieren & importieren
        SettingsBackupSection(
            settings = settings,
            onSaveAll = { saveAll() },
            onImported = onImported
        )

            Spacer(modifier = Modifier.height(12.dp))
        }

        HorizontalDivider()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Button(
                onClick = { saveAll() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E5F5C)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text("Einstellungen speichern", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AdminScansTab(settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { ScanHistoryStore(context) }
    var records by remember { mutableStateOf(store.getAll()) }
    var modeFilter by remember { mutableStateOf<ScanMode?>(null) }
    var feedback by remember { mutableStateOf("") }
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY) }

    val visibleRecords = if (modeFilter == null) records else records.filter { it.mode == modeFilter }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Gespeicherte Scans (${visibleRecords.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            OutlinedButton(onClick = { records = store.getAll() }) {
                Text("Aktualisieren")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = modeFilter == null,
                onClick = { modeFilter = null },
                label = { Text("Alle") }
            )
            FilterChip(
                selected = modeFilter == ScanMode.RECIPE,
                onClick = { modeFilter = ScanMode.RECIPE },
                label = { Text("Rezepte") }
            )
            FilterChip(
                selected = modeFilter == ScanMode.HANDWRITING,
                onClick = { modeFilter = ScanMode.HANDWRITING },
                label = { Text("Handschrift") }
            )
        }

        if (feedback.isNotBlank()) {
            Text(feedback, color = Color(0xFF1E5F5C), fontSize = 13.sp)
        }

        if (visibleRecords.isEmpty()) {
            Text("Noch keine Scans vorhanden.", color = Color.Gray)
        } else {
            visibleRecords.forEach { rec ->
                ScanHistoryCard(
                    record = rec,
                    dateText = dateFmt.format(Date(rec.createdAtMillis)),
                    canDirectPrint = settings.ippPrinterUri.isNotBlank(),
                    onOpenPdf = {
                        val file = File(rec.pdfPath)
                        if (file.exists()) {
                            shareOrOpenPdf(context, file)
                        } else {
                            feedback = "PDF-Datei nicht mehr gefunden."
                        }
                    },
                    canRetry = ScanProcessingWorker.canRetry(rec),
                    onRetry = {
                        feedback = if (ScanProcessingWorker.retry(context, rec.id)) {
                            "'${rec.title}' wird nochmal versucht. Gleich auf „Aktualisieren“ tippen."
                        } else {
                            "Das geht gerade nicht. Bitte zuerst auf „Aktualisieren“ tippen."
                        }
                        records = store.getAll()
                    },
                    onResend = {
                        val file = File(rec.pdfPath)
                        if (!file.exists()) {
                            feedback = "PDF-Datei fehlt."
                            return@ScanHistoryCard
                        }
                        feedback = "Sende '${rec.title}' erneut..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    ScanDeliveryService().deliverDocument(
                                        context = context,
                                        doc = ScanProcessingWorker.loadParsedDocument(file, rec.mode),
                                        mode = rec.mode,
                                        title = rec.title,
                                        pdfFile = file,
                                        originalPhoto = null,
                                        settings = settings
                                    )
                                }
                            }
                            res.fold(
                                onSuccess = { result ->
                                    val errors = result.errors.joinToString(" | ")
                                    if (result.delivered.isNotEmpty() || errors.isEmpty()) {
                                        store.updateById(rec.id) {
                                            it.copy(
                                                status = if (errors.isEmpty()) ScanJobStatus.DONE else ScanJobStatus.PARTIAL,
                                                deliveryInfo = result.summary,
                                                errorDetails = errors,
                                                deliveredChannels = result.delivered
                                            )
                                        }
                                        records = store.getAll()
                                    }
                                    feedback = if (errors.isEmpty()) {
                                        "Erneut gesendet: ${result.summary}"
                                    } else {
                                        "Nicht alles hat geklappt: $errors"
                                    }
                                },
                                onFailure = { err ->
                                    feedback = "Fehler beim Senden: ${err.message}"
                                }
                            )
                        }
                    },
                    onPrint = {
                        val file = File(rec.pdfPath)
                        if (!file.exists()) {
                            feedback = "PDF-Datei fehlt."
                            return@ScanHistoryCard
                        }
                        feedback = "Drucke '${rec.title}'..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    IppPrintService().printPdf(
                                        context = context,
                                        pdfFile = file,
                                        jobTitle = rec.title,
                                        rawUri = settings.ippPrinterUri,
                                        copies = settings.ippCopies
                                    )
                                }
                            }
                            feedback = res.fold(
                                onSuccess = { msg -> msg },
                                onFailure = { err -> "Druckfehler: ${err.message}" }
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ScanHistoryCard(
    record: ScanRecord,
    dateText: String,
    canDirectPrint: Boolean,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onOpenPdf: () -> Unit,
    onResend: () -> Unit,
    onPrint: () -> Unit
) {
    val statusColor = when (record.status) {
        ScanJobStatus.DONE -> Color(0xFF15803D)
        ScanJobStatus.FAILED -> Color(0xFFB91C1C)
        else -> Color(0xFFB45309)
    }
    val badgeBg = when (record.mode) {
        ScanMode.RECIPE -> Color(0xFFB3541E)
        ScanMode.HANDWRITING -> Color(0xFF25537A)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(badgeBg, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(record.mode.badgeLabel, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Text(record.status.label, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(record.title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(dateText, fontSize = 12.sp, color = Color.Gray)
            if (record.deliveryInfo.isNotBlank()) {
                Text(record.deliveryInfo, fontSize = 13.sp, color = Color(0xFF334155))
            }
            if (record.errorDetails.isNotBlank()) {
                Text(record.errorDetails, fontSize = 12.sp, color = Color(0xFFB91C1C))
            }
            if (canRetry) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Nochmal versuchen") }
            }
            if (record.pdfPath.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onOpenPdf) { Text("PDF öffnen") }
                    // Solange automatische Versuche laufen, würde ein Versand von Hand alles doppelt schicken
                    if (record.status != ScanJobStatus.PENDING && record.status != ScanJobStatus.PROCESSING) {
                        OutlinedButton(onClick = onResend) { Text("Alles erneut senden") }
                    }
                    if (canDirectPrint) {
                        OutlinedButton(onClick = onPrint) { Text("Drucken") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminLogsTab() {
    val context = LocalContext.current
    var errorsOnly by remember { mutableStateOf(false) }
    var logLines by remember { mutableStateOf(AppLogger.readLines(false)) }
    var infoText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = !errorsOnly,
                onClick = {
                    errorsOnly = false
                    logLines = AppLogger.readLines(false)
                },
                label = { Text("Alle") }
            )
            FilterChip(
                selected = errorsOnly,
                onClick = {
                    errorsOnly = true
                    logLines = AppLogger.readLines(true)
                },
                label = { Text("Nur Fehler") }
            )
            Spacer(modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OmaHelfer Logs", logLines.joinToString("\n")))
                infoText = "Logs in Zwischenablage kopiert."
            }) {
                Text("Kopieren")
            }
            OutlinedButton(onClick = {
                AppLogger.clear()
                logLines = emptyList()
                infoText = "Logs geleert."
            }) {
                Text("Leeren")
            }
        }

        if (infoText.isNotBlank()) {
            Text(infoText, fontSize = 12.sp, color = Color(0xFF1E5F5C), modifier = Modifier.padding(vertical = 4.dp))
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        if (logLines.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF0F172A), RoundedCornerShape(10.dp))
                    .padding(12.dp)
            ) {
                Text("Keine Log-Einträge vorhanden.", color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF0F172A), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                items(logLines) { line ->
                    val lineColor = when {
                        line.contains("[ERROR]") -> Color(0xFFFCA5A5)
                        line.contains("[WARN]") -> Color(0xFFFDE047)
                        else -> Color(0xFFE2E8F0)
                    }
                    Text(
                        text = line,
                        color = lineColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun AdminSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

private fun shareOrOpenPdf(context: Context, pdfFile: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pdfFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "PDF teilen"))
    } catch (e: Exception) {
        AppLogger.error("Admin", "PDF konnte nicht geöffnet werden", e)
    }
}
