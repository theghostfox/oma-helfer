package com.omahelfer.app.ui.admin

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omahelfer.app.contacts.ContactRepository
import com.omahelfer.app.core.AdminAlert
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import com.omahelfer.app.core.SettingsBackup
import com.omahelfer.app.core.SettingsBackupException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_IMPORT_CHARS = 2_000_000

private val HintColor = Color(0xFF475569)
private val ErrorColor = Color(0xFFB91C1C)

@Composable
internal fun AdminAlertSection(
    settings: AppSettings,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    canUseTelegram: Boolean,
    canUseEmail: Boolean,
    onSaveAll: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }

    AdminSectionCard("14. Meldung an dich, wenn etwas nicht klappt") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Bei Problemen melden", fontWeight = FontWeight.Medium)
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        val canAlert = canUseTelegram || canUseEmail
        Text(
            text = when {
                canUseTelegram && canUseEmail -> "Per Telegram, und falls das nicht geht, per E-Mail."
                canUseTelegram -> "Per Telegram (Einrichtung aus Abschnitt 5)."
                canUseEmail -> "Per E-Mail (Einrichtung aus Abschnitt 4)."
                else -> "Dafür muss der Versand per E-Mail (4) oder Telegram (5) eingerichtet und eingeschaltet sein."
            } + " Gemeldet werden Scans, die endgültig nicht ankommen, und Fehler bei „Frag die KI“ " +
                "(höchstens alle 12 Stunden, ohne den Inhalt der Frage).",
            fontSize = 12.sp,
            color = if (canAlert || !enabled) HintColor else ErrorColor
        )
        if (enabled && canAlert) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                enabled = !isSending,
                onClick = {
                    onSaveAll()
                    isSending = true
                    status = "Sende Testmeldung..."
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                AdminAlert.deliver(settings, "Testmeldung", "So sieht eine Meldung aus, wenn etwas nicht klappt.")
                            }
                        }
                        isSending = false
                        status = result.fold(
                            onSuccess = { "Testmeldung per $it gesendet." },
                            onFailure = { "Fehler: ${it.message}" }
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Testmeldung senden")
            }
            if (status.isNotBlank()) Text(status, fontSize = 13.sp, color = HintColor)
        }
    }
}

@Composable
internal fun SettingsBackupSection(
    settings: AppSettings,
    onSaveAll: () -> Unit,
    onImported: (message: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showExportDialog by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var importFileText by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var statusIsError by remember { mutableStateOf(false) }

    fun report(message: String, isError: Boolean) {
        status = message
        statusIsError = isError
        // Nach der Dateiauswahl kann die Seite nach oben springen, der Toast bleibt immer sichtbar
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val password = exportPassword
        exportPassword = ""
        if (uri == null) return@rememberLauncherForActivityResult
        isBusy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = SettingsBackup.encrypt(settings.exportValues(), password)
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error("Datei konnte nicht geöffnet werden.")
                    stream.bufferedWriter().use { it.write(text) }
                }
            }
            isBusy = false
            result.fold(
                onSuccess = {
                    AppLogger.info("Admin", "Einstellungen exportiert.")
                    report("Gespeichert. Ohne das Passwort lässt sich die Datei nicht mehr öffnen.", isError = false)
                },
                onFailure = {
                    AppLogger.error("Admin", "Export der Einstellungen fehlgeschlagen", it)
                    report("Export fehlgeschlagen: ${it.message}", isError = true)
                }
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error("Datei konnte nicht geöffnet werden.")
                    stream.bufferedReader().use { reader ->
                        val buffer = CharArray(8192)
                        val text = StringBuilder()
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            text.append(buffer, 0, count)
                            if (text.length > MAX_IMPORT_CHARS) error("Das ist keine Oma-Helfer-Einstellungsdatei.")
                        }
                        text.toString()
                    }
                }
            }
            result.fold(
                onSuccess = {
                    importError = ""
                    importFileText = it
                },
                onFailure = { report("Import fehlgeschlagen: ${it.message}", isError = true) }
            )
        }
    }

    fun import(fileText: String, password: String) {
        isBusy = true
        importError = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val values = SettingsBackup.decrypt(fileText, password)
                    val accounts = ContactRepository(context).discoverContactAccounts()
                    settings.importValues(values) { name, type -> accounts.any { it.name == name && it.type == type } }
                        .also { settings.migrateIfNeeded() }
                }
            }
            isBusy = false
            result.fold(
                onSuccess = { accountOk ->
                    importFileText = null
                    AppLogger.info("Admin", "Einstellungen importiert.")
                    val message = "Einstellungen importiert." +
                        if (accountOk) "" else " Das Kontakte-Zielkonto gibt es hier nicht, bitte in Abschnitt 11 neu wählen."
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    onImported(message)
                },
                onFailure = {
                    importError = if (it is SettingsBackupException) it.message.orEmpty() else "Import fehlgeschlagen: ${it.message}"
                }
            )
        }
    }

    AdminSectionCard("15. Einstellungen sichern & übertragen") {
        Text(
            text = "Speichert alle Einstellungen in einer verschlüsselten Datei, auch API-Keys, Passwörter und Admin-PIN. " +
                "Gespeicherte Scans und Kontakte sind nicht dabei.",
            fontSize = 12.sp,
            color = HintColor
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            enabled = !isBusy,
            onClick = {
                status = ""
                showExportDialog = true
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Einstellungen exportieren")
        }
        OutlinedButton(
            enabled = !isBusy,
            onClick = {
                status = ""
                // Dateimanager melden für die Datei unterschiedliche Typen, geprüft wird der Inhalt
                runCatching { importLauncher.launch(arrayOf("*/*")) }
                    .onFailure { report("Keine App zum Auswählen von Dateien gefunden.", isError = true) }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Einstellungen importieren")
        }
        if (status.isNotBlank()) {
            Text(status, fontSize = 13.sp, color = if (statusIsError) ErrorColor else HintColor)
        }
    }

    if (showExportDialog) {
        PasswordDialog(
            title = "Passwort für die Datei",
            message = "Mindestens ${SettingsBackup.MIN_PASSWORD_LENGTH} Zeichen. Es wird beim Import gebraucht und nirgends gespeichert.",
            confirmLabel = "Weiter",
            needsRepeat = true,
            error = "",
            isBusy = false,
            onConfirm = { password ->
                showExportDialog = false
                onSaveAll()
                exportPassword = password
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())
                runCatching { exportLauncher.launch("Oma-Helfer-Einstellungen-$date.json") }
                    .onFailure { report("Keine App zum Speichern von Dateien gefunden.", isError = true) }
            },
            onDismiss = { showExportDialog = false }
        )
    }

    importFileText?.let { fileText ->
        PasswordDialog(
            title = "Einstellungen importieren?",
            message = "Alle jetzigen Einstellungen auf diesem Handy werden ersetzt.",
            confirmLabel = "Ersetzen",
            needsRepeat = false,
            error = importError,
            isBusy = isBusy,
            onConfirm = { password -> import(fileText, password) },
            onDismiss = { if (!isBusy) importFileText = null }
        )
    }
}

@Composable
private fun PasswordDialog(
    title: String,
    message: String,
    confirmLabel: String,
    needsRepeat: Boolean,
    error: String,
    isBusy: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val isMismatch = needsRepeat && repeated.isNotEmpty() && repeated != password
    val isValid = if (needsRepeat) {
        password.length >= SettingsBackup.MIN_PASSWORD_LENGTH && repeated == password
    } else {
        password.isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                PasswordField("Passwort", password) { password = it }
                if (needsRepeat) PasswordField("Passwort wiederholen", repeated) { repeated = it }
                if (isMismatch) Text("Die Passwörter sind verschieden.", color = ErrorColor)
                if (error.isNotBlank()) Text(error, color = ErrorColor)
            }
        },
        confirmButton = {
            Button(enabled = isValid && !isBusy, onClick = { onConfirm(password) }) {
                Text(if (isBusy) "Moment..." else confirmLabel)
            }
        },
        dismissButton = {
            TextButton(enabled = !isBusy, onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}

@Composable
private fun PasswordField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
}
