package com.omahelfer.app.scans

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ScanHistoryStore(context: Context) {

    private val storeFile: File = File(File(context.filesDir, "scans").apply { mkdirs() }, "history.json")

    companion object {
        private val lock = Any()
    }

    fun getAll(): List<ScanRecord> {
        synchronized(lock) {
            if (!storeFile.exists()) return emptyList()
            return try {
                val arr = JSONArray(storeFile.readText())
                val list = mutableListOf<ScanRecord>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        ScanRecord(
                            id = o.optString("id", ""),
                            mode = ScanMode.fromId(o.optString("mode", ScanMode.RECIPE.id)),
                            createdAtMillis = o.optLong("createdAtMillis", 0L),
                            title = o.optString("title", "Dokument"),
                            status = runCatching {
                                ScanJobStatus.valueOf(o.optString("status", "PENDING"))
                            }.getOrDefault(ScanJobStatus.PENDING),
                            pdfPath = o.optString("pdfPath", ""),
                            photoPath = o.optString("photoPath", ""),
                            deliveryInfo = o.optString("deliveryInfo", ""),
                            errorDetails = o.optString("errorDetails", ""),
                            deliveredChannels = o.optString("deliveredChannels", "")
                                .split(",")
                                .mapNotNull(DeliveryChannel::fromId)
                                .toSet()
                        )
                    )
                }
                list.sortedByDescending { it.createdAtMillis }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun getById(id: String): ScanRecord? = getAll().firstOrNull { it.id == id }

    fun upsert(record: ScanRecord) {
        synchronized(lock) {
            val current = getAll().filterNot { it.id == record.id }.toMutableList()
            current.add(0, record)
            saveAll(current.take(120))
        }
    }

    fun updateById(id: String, transform: (ScanRecord) -> ScanRecord) {
        synchronized(lock) {
            val current = getAll().map { if (it.id == id) transform(it) else it }
            saveAll(current)
        }
    }

    private fun saveAll(records: List<ScanRecord>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("mode", r.mode.id)
                    .put("createdAtMillis", r.createdAtMillis)
                    .put("title", r.title)
                    .put("status", r.status.name)
                    .put("pdfPath", r.pdfPath)
                    .put("photoPath", r.photoPath)
                    .put("deliveryInfo", r.deliveryInfo)
                    .put("errorDetails", r.errorDetails)
                    .put("deliveredChannels", r.deliveredChannels.joinToString(",") { it.id })
            )
        }
        storeFile.writeText(arr.toString(2))
    }
}
