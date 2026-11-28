package com.sunny.guardian.child.communications

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class CommunicationsReceipts(context: Context) :
    SQLiteOpenHelper(context, "guardian_communications_receipts.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE receipts (
                scope TEXT NOT NULL,
                document_id TEXT NOT NULL,
                PRIMARY KEY (scope, document_id)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun uploaded(scope: String): Set<String> =
        readableDatabase.query("receipts", arrayOf("document_id"), "scope = ?", arrayOf(scope), null, null, null)
            .use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    fun record(scope: String, documentId: String) {
        val values = ContentValues().apply {
            put("scope", scope)
            put("document_id", documentId)
        }
        writableDatabase.insertWithOnConflict("receipts", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }
}
