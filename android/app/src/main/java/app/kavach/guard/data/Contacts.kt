package app.kavach.guard.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.core.Protection

/** The parent's contacts (ContactsContract). Kavach only ever changes the favourite star. */
object Contacts {
    data class Contact(val name: String, val number: String)

    /** One person with all their numbers. */
    data class Person(val id: Long, val name: String, val numbers: List<String>, val starred: Boolean, val photo: String?)

    private fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun all(context: Context): List<Contact> =
        people(context).flatMap { p -> p.numbers.map { Contact(p.name, it) } }

    fun people(context: Context): List<Person> {
        if (!allowed(context)) return emptyList()
        val out = LinkedHashMap<Long, Person>()
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        context.contentResolver.query(
            phone,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED,
                ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
            ),
            null, null, ContactsContract.CommonDataKinds.Phone.SORT_KEY_PRIMARY + " ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val number = c.getString(2) ?: continue
                val name = c.getString(1) ?: number
                val had = out[id]
                if (had == null) out[id] = Person(id, name, listOf(number), c.getInt(3) == 1, c.getString(4))
                else if (had.numbers.none { PhoneNumbers.tail(it) == PhoneNumbers.tail(number) }) out[id] = had.copy(numbers = had.numbers + number)
            }
        }
        return out.values.toList()
    }

    fun uri(id: Long): Uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)

    fun setStarred(context: Context, id: Long, starred: Boolean): Boolean = try {
        val v = ContentValues().apply { put(ContactsContract.Contacts.STARRED, if (starred) 1 else 0) }
        context.contentResolver.update(uri(id), v, null, null) > 0
    } catch (e: SecurityException) {
        DebugLog.log("contacts: cannot change favourite: ${e.message}")
        false
    }

    /**
     * Normalised numbers of all contacts. If contacts can't be read, returns an empty set,
     * which means every incoming call counts as unknown (safer than protecting nothing).
     */
    fun numberSet(context: Context): Set<String> = Protection.contactSet(all(context).map { it.number })

    fun nameFor(context: Context, number: String): String? = lookup(context, number, ContactsContract.PhoneLookup.DISPLAY_NAME)

    fun photoFor(context: Context, number: String): String? = lookup(context, number, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI)

    private fun lookup(context: Context, number: String, column: String): String? {
        if (!allowed(context) || number.isBlank()) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return try {
            context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) { null }
    }
}
