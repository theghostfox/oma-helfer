package com.omahelfer.app.contacts

import android.content.ContentProviderOperation
import android.content.Context
import android.provider.ContactsContract
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings

data class ContactAccount(
    val name: String,
    val type: String
) {
    val displayLabel: String
        get() = if (name.isBlank()) "Standard (Gerät)" else "$name ($type)"
}

data class SimpleContactInput(
    val name: String,
    val phone: String,
    val email: String,
    val address: String
)

sealed class ContactSaveResult {
    data object Success : ContactSaveResult()
    data class Error(val omaMessage: String) : ContactSaveResult()
}

class ContactRepository(private val context: Context) {

    fun saveContact(input: SimpleContactInput, settings: AppSettings): ContactSaveResult {
        val cleanName = input.name.trim()
        val cleanPhone = input.phone.trim()
        val cleanEmail = input.email.trim()
        val cleanAddress = input.address.trim()

        if (cleanName.isBlank()) {
            return ContactSaveResult.Error("Bitte einen Namen eingeben.")
        }

        val accountName = settings.contactAccountName.ifBlank { null }
        val accountType = settings.contactAccountType.ifBlank { null }

        val ops = ArrayList<ContentProviderOperation>()

        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, accountType)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, accountName)
                .build()
        )

        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                )
                .withValue(
                    ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                    cleanName
                )
                .build()
        )

        if (cleanPhone.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, cleanPhone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
        }

        if (cleanEmail.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, cleanEmail)
                    .withValue(
                        ContactsContract.CommonDataKinds.Email.TYPE,
                        ContactsContract.CommonDataKinds.Email.TYPE_HOME
                    )
                    .build()
            )
        }

        if (cleanAddress.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS,
                        cleanAddress
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredPostal.TYPE,
                        ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME
                    )
                    .build()
            )
        }

        return try {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            if (cleanPhone.isNotBlank()) {
                RecentContactsStore(context).add(cleanName, cleanPhone)
            }
            AppLogger.info(
                "Kontakte",
                "Kontakt gespeichert: '$cleanName' (Tel=${cleanPhone.isNotBlank()}, Mail=${cleanEmail.isNotBlank()}, Adr=${cleanAddress.isNotBlank()}, Konto=${accountName ?: "Standard"})"
            )
            ContactSaveResult.Success
        } catch (se: SecurityException) {
            AppLogger.error("Kontakte", "Fehlende Berechtigung beim Speichern von '$cleanName'", se)
            ContactSaveResult.Error("Kontakte sind nicht freigegeben.")
        } catch (e: Exception) {
            AppLogger.error("Kontakte", "Fehler beim Speichern von '$cleanName'", e)
            ContactSaveResult.Error("Speichern hat nicht geklappt.")
        }
    }

    fun discoverContactAccounts(): List<ContactAccount> {
        val result = linkedSetOf(ContactAccount("", ""))
        try {
            val projection = arrayOf(
                ContactsContract.RawContacts.ACCOUNT_NAME,
                ContactsContract.RawContacts.ACCOUNT_TYPE
            )
            context.contentResolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
                val typeIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val type = if (typeIdx >= 0) cursor.getString(typeIdx) else null
                    if (!name.isNullOrBlank() && !type.isNullOrBlank()) {
                        result.add(ContactAccount(name, type))
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.warn("Kontakte", "Konten konnten nicht gelesen werden: ${e.message}")
        }
        return result.toList()
    }
}
