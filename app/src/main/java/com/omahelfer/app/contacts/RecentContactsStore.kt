package com.omahelfer.app.contacts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class RecentContact(
    val id: String,
    val name: String,
    val phone: String,
    val createdAtMillis: Long
)

/**
 * Speichert die über Oma-Helfer angelegten Kontakte (mit Telefonnummer),
 * damit die WhatsApp-Kachel sofort den neuesten Kontakt oder eine Auswahlliste öffnen kann.
 */
class RecentContactsStore(context: Context) {

    private val storeFile: File =
        File(File(context.filesDir, "contacts").apply { mkdirs() }, "recent_contacts.json")

    companion object {
        private val lock = Any()
        private const val MAX_ENTRIES = 50
    }

    fun getAll(): List<RecentContact> {
        synchronized(lock) {
            if (!storeFile.exists()) return emptyList()
            return try {
                val arr = JSONArray(storeFile.readText())
                val list = mutableListOf<RecentContact>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val name = o.optString("name", "").trim()
                    val phone = o.optString("phone", "").trim()
                    if (name.isNotBlank() && phone.isNotBlank()) {
                        list.add(
                            RecentContact(
                                id = o.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                                name = name,
                                phone = phone,
                                createdAtMillis = o.optLong("createdAtMillis", 0L)
                            )
                        )
                    }
                }
                list.sortedByDescending { it.createdAtMillis }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun getRecent(limit: Int = MAX_ENTRIES): List<RecentContact> {
        return getAll().take(limit.coerceIn(1, MAX_ENTRIES))
    }

    fun getLatest(): RecentContact? {
        return getAll().firstOrNull()
    }

    fun add(name: String, phone: String) {
        val cleanName = name.trim()
        val cleanPhone = phone.trim()
        val digitCount = cleanPhone.count { it.isDigit() }
        if (cleanName.isBlank() || digitCount < 3) return

        synchronized(lock) {
            val newDigits = cleanPhone.filter { it.isDigit() }
            val existing = getAll().filterNot { it.phone.filter { c -> c.isDigit() } == newDigits }
            val updated = mutableListOf(
                RecentContact(
                    id = UUID.randomUUID().toString(),
                    name = cleanName,
                    phone = cleanPhone,
                    createdAtMillis = System.currentTimeMillis()
                )
            )
            updated.addAll(existing)
            saveAll(updated.take(MAX_ENTRIES))
        }
    }

    fun clear() {
        synchronized(lock) {
            try {
                if (storeFile.exists()) storeFile.writeText("[]")
            } catch (_: Exception) {
            }
        }
    }

    private fun saveAll(records: List<RecentContact>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("phone", r.phone)
                    .put("createdAtMillis", r.createdAtMillis)
            )
        }
        storeFile.writeText(arr.toString(2))
    }
}
