package app.kavach.guard.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.core.Protection

/** Read-only access to the parent's contacts (ContactsContract). */
object Contacts {
    data class Contact(val name: String, val number: String)

    private fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun all(context: Context): List<Contact> {
        if (!allowed(context)) return emptyList()
        val out = ArrayList<Contact>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                out += Contact(name, num)
            }
        }
        return out.distinctBy { it.name + PhoneNumbers.tail(it.number) }
    }

    /**
     * Normalised numbers of all contacts. If contacts can't be read, returns an empty set,
     * which means every incoming call counts as unknown (safer than protecting nothing).
     */
    fun numberSet(context: Context): Set<String> = Protection.contactSet(all(context).map { it.number })

    fun nameFor(context: Context, number: String): String? {
        if (!allowed(context) || number.isBlank()) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) { null }
    }
}
