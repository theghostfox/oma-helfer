package com.omahelfer.app.contacts

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings

sealed class WhatsAppOpenResult {
    data object Success : WhatsAppOpenResult()
    data class Error(val omaMessage: String) : WhatsAppOpenResult()
}

object WhatsAppLauncher {

    private val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")

    /**
     * Wandelt typische Telefonnummern (z.B. "0171 1234567", "+49 (0) 171 1234567", "0049 171...")
     * in das von WhatsApp benötigte reine Ziffernformat ohne '+' (z.B. "491711234567") um.
     */
    fun normalizeForWhatsApp(rawPhone: String, defaultCountryCode: String = "49"): String {
        val trimmed = rawPhone.trim()
        if (trimmed.isBlank()) return ""

        val cc = defaultCountryCode.filter { it.isDigit() }.ifBlank { "49" }
        val hasPlus = trimmed.startsWith("+")
        val cleanedTrunk = if (hasPlus || trimmed.startsWith("00")) {
            trimmed.replace(Regex("\\(\\s*0\\s*\\)"), "")
        } else {
            trimmed
        }

        val digits = cleanedTrunk.filter { it.isDigit() }
        if (digits.isBlank()) return ""

        val normalized = when {
            hasPlus -> digits
            digits.startsWith("00") -> digits.substring(2)
            digits.startsWith("0") -> cc + digits.substring(1)
            else -> digits
        }
        return if (normalized.length >= 6) normalized else ""
    }

    fun openChat(
        context: Context,
        contactName: String,
        rawPhone: String,
        settings: AppSettings
    ): WhatsAppOpenResult {
        val digits = normalizeForWhatsApp(rawPhone, settings.whatsAppCountryCode)
        if (digits.isBlank()) {
            AppLogger.warn("WhatsApp", "Ungültige Telefonnummer für '$contactName': '$rawPhone'")
            return WhatsAppOpenResult.Error("Die Telefonnummer ist ungültig.")
        }

        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$digits")

        for (pkg in WHATSAPP_PACKAGES) {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(pkg)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            try {
                context.startActivity(intent)
                AppLogger.info("WhatsApp", "Chat geöffnet für '$contactName' ($digits) via $pkg")
                return WhatsAppOpenResult.Success
            } catch (_: ActivityNotFoundException) {
                // Nächstes Paket versuchen (z.B. WhatsApp Business)
            } catch (e: Exception) {
                AppLogger.error("WhatsApp", "Fehler beim Öffnen von $pkg für '$contactName'", e)
                return WhatsAppOpenResult.Error("WhatsApp konnte nicht geöffnet werden.")
            }
        }

        AppLogger.warn("WhatsApp", "Kein WhatsApp installiert (weder com.whatsapp noch com.whatsapp.w4b).")
        return WhatsAppOpenResult.Error("WhatsApp ist nicht installiert.")
    }
}
