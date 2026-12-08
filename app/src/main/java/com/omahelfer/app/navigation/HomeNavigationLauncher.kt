package com.omahelfer.app.navigation

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings

sealed class HomeNavigationResult {
    data object Success : HomeNavigationResult()
    data class Error(val omaMessage: String) : HomeNavigationResult()
}

/**
 * Startet die Nach-Hause-Navigation über Google Maps (mit Fallback auf andere Karten-Apps / Browser).
 *
 * - Für Zu Fuß (w), Auto (d) und Fahrrad (b) unterstützt Google Maps über `google.navigation:`
 *   den sofortigen Turn-by-Turn-Navigationsstart ohne Bestätigungstippen.
 * - Für ÖPNV (transit) gibt es bei Google Maps keinen automatischen Turn-by-Turn-Start,
 *   daher wird direkt die ÖPNV-Verbindungsübersicht in Google Maps geöffnet.
 */
object HomeNavigationLauncher {

    private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

    fun startNavigation(context: Context, settings: AppSettings): HomeNavigationResult {
        val address = settings.homeAddress.trim()
        if (address.isBlank()) {
            AppLogger.warn("Navigation", "Heimadresse ist leer.")
            return HomeNavigationResult.Error("Heimadresse ist noch nicht eingerichtet.")
        }

        val mode = settings.homeNavMode
        val encodedDest = Uri.encode(address)
        val useDirectStart = settings.homeNavDirectStart && mode.googleNavMode != null

        if (useDirectStart) {
            val navUri = Uri.parse("google.navigation:q=$encodedDest&mode=${mode.googleNavMode}")
            // 1. Direkter Turn-by-Turn-Start in Google Maps
            if (tryStartView(context, navUri, GOOGLE_MAPS_PACKAGE)) {
                AppLogger.info("Navigation", "Direkt-Navigation gestartet (${mode.displayName}) nach '$address' via Google Maps")
                return HomeNavigationResult.Success
            }
            // 2. Fallback: andere installierte Navi-App, die google.navigation: unterstützt
            if (tryStartView(context, navUri, null)) {
                AppLogger.info("Navigation", "Direkt-Navigation gestartet (${mode.displayName}) nach '$address' via System-Handler")
                return HomeNavigationResult.Success
            }
        }

        // Routenansicht (Standard für ÖPNV, wenn Direktstart aus ist, oder wenn Google Maps fehlt)
        val dirUri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1&destination=$encodedDest&travelmode=${mode.webDirMode}"
        )
        if (tryStartView(context, dirUri, GOOGLE_MAPS_PACKAGE)) {
            AppLogger.info("Navigation", "Route geöffnet (${mode.displayName}) nach '$address' via Google Maps")
            return HomeNavigationResult.Success
        }
        if (tryStartView(context, dirUri, null)) {
            AppLogger.info("Navigation", "Route geöffnet (${mode.displayName}) nach '$address' via Browser/Karten-App")
            return HomeNavigationResult.Success
        }

        // Letzter Fallback: allgemeines geo:-URI (z.B. für Offline-Karten-Apps)
        val geoUri = Uri.parse("geo:0,0?q=$encodedDest")
        if (tryStartView(context, geoUri, null)) {
            AppLogger.info("Navigation", "Ziel geöffnet via geo:-URI für '$address'")
            return HomeNavigationResult.Success
        }

        AppLogger.error("Navigation", "Keine Karten-App oder Browser gefunden für '$address'")
        return HomeNavigationResult.Error("Navigation konnte nicht gestartet werden.")
    }

    private fun tryStartView(context: Context, uri: Uri, packageName: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            if (!packageName.isNullOrBlank()) {
                setPackage(packageName)
            }
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (e: Exception) {
            AppLogger.warn("Navigation", "Intent-Start fehlgeschlagen (${packageName ?: "auto"}): ${e.message}")
            false
        }
    }
}
