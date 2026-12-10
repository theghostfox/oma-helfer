package com.omahelfer.app

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.omahelfer.app.contacts.RecentContactsStore
import com.omahelfer.app.contacts.WhatsAppLauncher
import com.omahelfer.app.contacts.WhatsAppOpenResult
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import com.omahelfer.app.core.ToolIds
import com.omahelfer.app.core.ToolRegistry
import com.omahelfer.app.core.WhatsAppTileMode
import com.omahelfer.app.navigation.HomeNavigationLauncher
import com.omahelfer.app.navigation.HomeNavigationResult
import com.omahelfer.app.scans.ScanMode
import com.omahelfer.app.ui.admin.AdminPinDialog
import com.omahelfer.app.ui.admin.AdminSettingsScreen
import com.omahelfer.app.ui.home.HomeScreen
import com.omahelfer.app.ui.theme.OmaHelferTheme
import com.omahelfer.app.ui.tools.AddContactScreen
import com.omahelfer.app.ui.tools.AskAiScreen
import com.omahelfer.app.ui.tools.MagnifierScreen
import com.omahelfer.app.ui.tools.RecentWhatsAppContactsScreen
import com.omahelfer.app.ui.tools.ScanCameraScreen

private sealed class AppScreen {
    data object Home : AppScreen()
    data class Tool(val toolId: String) : AppScreen()
    data object AdminSettings : AppScreen()
}

class MainActivity : ComponentActivity() {

    private lateinit var settings: AppSettings

    private var currentScreen by mutableStateOf<AppScreen>(AppScreen.Home)
    private var showPinDialog by mutableStateOf(false)
    private var pendingOmaError by mutableStateOf("")
    private var uiRefreshCounter by mutableIntStateOf(0)

    private var isAwaitingPermissionDialog = false
    private var adminBackgroundTimestamp = 0L

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppSettings.KEY_PENDING_OMA_ERROR) {
            runOnUiThread {
                pendingOmaError = settings.pendingOmaError
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        isAwaitingPermissionDialog = false
        AppLogger.info("Berechtigungen", "Ergebnis: $results")
        uiRefreshCounter++
    }

    private fun handleWhatsAppDirectClick() {
        val latest = RecentContactsStore(this).getLatest()
        if (latest == null) {
            pendingOmaError = "Noch kein neuer Kontakt mit Telefonnummer gespeichert."
            return
        }
        val res = WhatsAppLauncher.openChat(
            context = this,
            contactName = latest.name,
            rawPhone = latest.phone,
            settings = settings
        )
        if (res is WhatsAppOpenResult.Error) {
            pendingOmaError = res.omaMessage
        }
    }

    private fun handleNavigateHomeClick() {
        val res = HomeNavigationLauncher.startNavigation(this, settings)
        if (res is HomeNavigationResult.Error) {
            pendingOmaError = res.omaMessage
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = AppSettings(this)
        settings.registerListener(prefListener)
        pendingOmaError = settings.pendingOmaError

        setContent {
            OmaHelferTheme {
                val refreshKey = uiRefreshCounter
                val enabledTools = remember(refreshKey) { ToolRegistry.enabledTools(settings) }

                BackHandler(enabled = currentScreen != AppScreen.Home) {
                    currentScreen = AppScreen.Home
                    pendingOmaError = settings.pendingOmaError
                }

                when (val screen = currentScreen) {
                    AppScreen.Home -> {
                        HomeScreen(
                            tools = enabledTools,
                            pendingError = pendingOmaError,
                            onDismissError = {
                                settings.pendingOmaError = ""
                                pendingOmaError = ""
                            },
                            onToolClick = { tool ->
                                when {
                                    tool.id == ToolIds.WHATSAPP_NEW_CONTACT &&
                                        settings.whatsAppTileMode == WhatsAppTileMode.DIRECT_LATEST -> {
                                        handleWhatsAppDirectClick()
                                    }
                                    tool.id == ToolIds.NAVIGATE_HOME -> {
                                        handleNavigateHomeClick()
                                    }
                                    else -> {
                                        currentScreen = AppScreen.Tool(tool.id)
                                    }
                                }
                            },
                            onOpenAdminRequested = {
                                if (settings.adminPin.isNotBlank()) {
                                    showPinDialog = true
                                } else {
                                    currentScreen = AppScreen.AdminSettings
                                }
                            }
                        )
                    }

                    is AppScreen.Tool -> {
                        when (screen.toolId) {
                            ToolIds.ADD_CONTACT -> {
                                AddContactScreen(
                                    settings = settings,
                                    onDone = {
                                        currentScreen = AppScreen.Home
                                    },
                                    onBack = {
                                        currentScreen = AppScreen.Home
                                    }
                                )
                            }

                            ToolIds.WHATSAPP_NEW_CONTACT -> {
                                val tileTitle = settings.getToolTitle(
                                    ToolIds.WHATSAPP_NEW_CONTACT,
                                    ToolRegistry.defaultTitleFor(ToolIds.WHATSAPP_NEW_CONTACT)
                                )
                                RecentWhatsAppContactsScreen(
                                    title = tileTitle,
                                    settings = settings,
                                    onBack = {
                                        currentScreen = AppScreen.Home
                                    }
                                )
                            }

                            ToolIds.SCAN_RECIPE -> {
                                ScanCameraScreen(
                                    mode = ScanMode.RECIPE,
                                    accentColor = Color(0xFFB3541E),
                                    onPhotoQueued = {
                                        currentScreen = AppScreen.Home
                                    },
                                    onBack = {
                                        currentScreen = AppScreen.Home
                                    }
                                )
                            }

                            ToolIds.SCAN_HANDWRITING -> {
                                ScanCameraScreen(
                                    mode = ScanMode.HANDWRITING,
                                    accentColor = Color(0xFF25537A),
                                    onPhotoQueued = {
                                        currentScreen = AppScreen.Home
                                    },
                                    onBack = {
                                        currentScreen = AppScreen.Home
                                    }
                                )
                            }

                            ToolIds.MAGNIFIER -> {
                                MagnifierScreen(
                                    settings = settings,
                                    onBack = {
                                        currentScreen = AppScreen.Home
                                    }
                                )
                            }

                            ToolIds.ASK_AI -> {
                                val tileTitle = settings.getToolTitle(
                                    ToolIds.ASK_AI,
                                    ToolRegistry.defaultTitleFor(ToolIds.ASK_AI)
                                )
                                AskAiScreen(
                                    title = tileTitle,
                                    settings = settings,
                                    onFinish = {
                                        currentScreen = AppScreen.Home
                                    }
                                )
                            }

                            else -> {
                                currentScreen = AppScreen.Home
                            }
                        }
                    }

                    AppScreen.AdminSettings -> {
                        AdminSettingsScreen(
                            settings = settings,
                            permissionRefreshKey = refreshKey,
                            onRequestPermissions = {
                                isAwaitingPermissionDialog = true
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.CAMERA,
                                        Manifest.permission.READ_CONTACTS,
                                        Manifest.permission.WRITE_CONTACTS
                                    )
                                )
                            },
                            onClose = {
                                currentScreen = AppScreen.Home
                                pendingOmaError = settings.pendingOmaError
                                uiRefreshCounter++
                            }
                        )
                    }
                }

                if (showPinDialog) {
                    AdminPinDialog(
                        expectedPin = settings.adminPin,
                        onUnlocked = {
                            showPinDialog = false
                            currentScreen = AppScreen.AdminSettings
                        },
                        onDismiss = {
                            showPinDialog = false
                        }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        pendingOmaError = settings.pendingOmaError
        if (currentScreen == AppScreen.AdminSettings && adminBackgroundTimestamp > 0L) {
            val awayMillis = System.currentTimeMillis() - adminBackgroundTimestamp
            if (awayMillis > 120_000L) {
                currentScreen = AppScreen.Home
            }
            adminBackgroundTimestamp = 0L
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isAwaitingPermissionDialog) {
            showPinDialog = false
            if (currentScreen == AppScreen.AdminSettings) {
                // Kurze Gnadenfrist (2 Min.) zum Kopieren von API-Keys/Passwörtern
                adminBackgroundTimestamp = System.currentTimeMillis()
            } else {
                // Oma landet beim nächsten Öffnen garantiert wieder auf dem Startbildschirm
                currentScreen = AppScreen.Home
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        settings.unregisterListener(prefListener)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (currentScreen != AppScreen.AdminSettings) {
            currentScreen = AppScreen.Home
        }
        pendingOmaError = settings.pendingOmaError
    }
}
