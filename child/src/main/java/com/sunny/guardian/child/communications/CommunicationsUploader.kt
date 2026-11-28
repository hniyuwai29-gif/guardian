package com.sunny.guardian.child.communications

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

internal class CommunicationsUploader(projectId: String, familyId: String, private val token: String) {
    private val baseUrl =
        "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/families/$familyId"

    fun create(collection: String, id: String, record: CommunicationsRecord) {
        val fields = JSONObject()
            .put("address", JSONObject().put("stringValue", record.address))
            .put("displayName", JSONObject().put("stringValue", record.displayName))
            .put("direction", JSONObject().put("stringValue", record.direction))
            .put("timestamp", JSONObject().put("timestampValue", Instant.ofEpochMilli(record.timestamp).toString()))
        record.durationSeconds?.let { fields.put("durationSeconds", JSONObject().put("integerValue", it.toString())) }
        record.body?.let { fields.put("body", JSONObject().put("stringValue", it)) }

        // The create endpoint distinguishes a committed retry from other failures
        // without giving the child permission to read or update uploaded records.
        val connection = URL("$baseUrl/$collection?documentId=$id").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(JSONObject().put("fields", fields).toString().toByteArray()) }
            val status = connection.responseCode
            if (status in 200..299) return
            if (status == HttpURLConnection.HTTP_CONFLICT) {
                val error = connection.errorStream?.bufferedReader()?.use { it.readText() }
                if (error != null && JSONObject(error).optJSONObject("error")?.optString("status") == "ALREADY_EXISTS") return
            }
            throw IOException("Firestore create failed with HTTP $status")
        } finally {
            connection.disconnect()
        }
    }
}
