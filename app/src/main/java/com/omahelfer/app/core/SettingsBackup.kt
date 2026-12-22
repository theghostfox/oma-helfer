package com.omahelfer.app.core

import android.util.Base64
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class SettingsBackupException(message: String) : Exception(message)

/**
 * Verschlüsselt alle Admin-Einstellungen mit einem Passwort (AES-256-GCM, Schlüssel per PBKDF2),
 * weil die Datei API-Keys, das E-Mail-Passwort und den Telegram-Token enthält.
 */
object SettingsBackup {

    const val MIN_PASSWORD_LENGTH = 8

    private const val FORMAT = "oma-helfer-settings"
    private const val VERSION = 1
    private const val ITERATIONS = 310_000
    private const val MAX_ITERATIONS = 2_000_000

    fun encrypt(values: Map<String, Any?>, password: String): String {
        require(password.length >= MIN_PASSWORD_LENGTH)
        val payload = JSONObject()
        values.forEach { (key, value) ->
            val type = when (value) {
                is String -> "s"
                is Boolean -> "b"
                is Int -> "i"
                is Long -> "l"
                is Float -> "f"
                else -> return@forEach
            }
            payload.put(key, JSONObject().put("t", type).put("v", value.toString()))
        }

        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))

        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("iterations", ITERATIONS)
            .put("salt", encode(salt))
            .put("iv", encode(iv))
            .put("data", encode(data))
            .toString(2)
    }

    fun decrypt(fileText: String, password: String): Map<String, Any> {
        val root = runCatching { JSONObject(fileText) }.getOrNull()
        if (root == null || root.optString("format") != FORMAT) {
            throw SettingsBackupException("Das ist keine Oma-Helfer-Einstellungsdatei.")
        }
        if (root.optInt("version") > VERSION) {
            throw SettingsBackupException("Die Datei stammt aus einer neueren App-Version. Bitte zuerst die App aktualisieren.")
        }
        val iterations = root.optInt("iterations")
        if (iterations !in 1..MAX_ITERATIONS) throw SettingsBackupException("Die Datei ist beschädigt.")

        val payload = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, decode(root.getString("salt")), iterations),
                GCMParameterSpec(128, decode(root.getString("iv")))
            )
            JSONObject(String(cipher.doFinal(decode(root.getString("data"))), Charsets.UTF_8))
        } catch (_: AEADBadTagException) {
            throw SettingsBackupException("Das Passwort stimmt nicht oder die Datei ist beschädigt.")
        } catch (_: GeneralSecurityException) {
            throw SettingsBackupException("Die Datei konnte nicht entschlüsselt werden.")
        } catch (_: Exception) {
            throw SettingsBackupException("Die Datei ist beschädigt.")
        }

        val result = mutableMapOf<String, Any>()
        payload.keys().forEach { key ->
            val entry = payload.optJSONObject(key) ?: return@forEach
            val raw = entry.optString("v")
            val value: Any? = when (entry.optString("t")) {
                "s" -> raw
                "b" -> raw.toBooleanStrictOrNull()
                "i" -> raw.toIntOrNull()
                "l" -> raw.toLongOrNull()
                "f" -> raw.toFloatOrNull()
                else -> null
            }
            if (value != null) result[key] = value
        }
        return result
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        try {
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(key, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
}
