package com.sunny.guardian.child.communications

import android.Manifest
import android.content.Context
import android.net.Uri
import android.provider.CallLog.Calls
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.TextBasedSmsColumns
import android.provider.Telephony.Sms
import java.io.IOException

internal data class CommunicationsRecord(
    val id: String,
    val timestamp: Long,
    val address: String,
    val displayName: String,
    val direction: String,
    val durationSeconds: Long? = null,
    val body: String? = null
)

internal enum class CommunicationsSource(
    val collection: String,
    val permission: String,
    private val uri: Uri,
    private val projection: Array<String>
) {
    CALLS(
        "calls", Manifest.permission.READ_CALL_LOG, Calls.CONTENT_URI,
        arrayOf(Calls._ID, Calls.DATE, Calls.NUMBER, Calls.TYPE, Calls.CACHED_NAME, Calls.DURATION)
    ),
    SMS(
        "sms", Manifest.permission.READ_SMS, Sms.CONTENT_URI,
        arrayOf(Sms._ID, Sms.DATE, Sms.ADDRESS, Sms.TYPE, Sms.BODY)
    );

    fun read(
        context: Context,
        uploaded: Set<String>,
        visibleAndAuthorized: () -> Boolean
    ): List<CommunicationsRecord> {
        val resolver = context.contentResolver
        val contacts = mutableMapOf<String, String>()
        val calls = this == CALLS
        val selection = if (calls) null else "type IN (?, ?)"
        val args = if (calls) null else arrayOf(
            TextBasedSmsColumns.MESSAGE_TYPE_INBOX.toString(),
            TextBasedSmsColumns.MESSAGE_TYPE_SENT.toString()
        )
        val cursor = resolver.query(uri, projection, selection, args, "_id ASC")
            ?: throw IOException("Communications provider unavailable")
        return cursor.use {
            buildList {
                while (size < 100 && cursor.moveToNext()) {
                    val rowId = cursor.getLong(0)
                    val timestamp = cursor.getLong(1)
                    val type = cursor.getInt(3)
                    val direction = if (calls) callDirection(type) else
                        if (type == TextBasedSmsColumns.MESSAGE_TYPE_INBOX) "received" else "sent"
                    val id = "${rowId}_${timestamp}_$direction"
                    if (id in uploaded) continue
                    if (!visibleAndAuthorized()) break
                    val address = cursor.getString(2).orEmpty()
                    val cachedName = if (calls) cursor.getString(4).orEmpty() else ""
                    val name = cachedName.ifBlank {
                        contacts.getOrPut(address) { findContact(context, address) }
                    }
                    add(
                        CommunicationsRecord(
                            id = id,
                            timestamp = timestamp,
                            address = address,
                            displayName = name,
                            direction = direction,
                            durationSeconds = if (calls) cursor.getLong(5).coerceAtLeast(0) else null,
                            body = if (calls) null else cursor.getString(4).orEmpty()
                        )
                    )
                }
            }
        }
    }

    private fun callDirection(type: Int): String = when (type) {
        Calls.INCOMING_TYPE -> "incoming"
        Calls.OUTGOING_TYPE -> "outgoing"
        Calls.MISSED_TYPE -> "missed"
        Calls.REJECTED_TYPE -> "rejected"
        Calls.BLOCKED_TYPE -> "blocked"
        Calls.VOICEMAIL_TYPE -> "voicemail"
        Calls.ANSWERED_EXTERNALLY_TYPE -> "answered_externally"
        else -> "other"
    }

    private fun findContact(context: Context, address: String): String {
        if (address.isBlank() || !hasPermission(context, Manifest.permission.READ_CONTACTS)) return ""
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
        return try {
            context.contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0).orEmpty() else "" }.orEmpty()
        } catch (_: SecurityException) {
            ""
        }
    }
}
