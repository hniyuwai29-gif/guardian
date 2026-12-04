package com.sunny.guardian.child.webfilter

import android.content.Context
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.core.firebase.DomainHistory
import com.sunny.guardian.core.firebase.FirebaseServices
import java.util.ArrayDeque
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Batches DNS decisions from the web filter VPN into Firestore so the parent
 * can review recent domains. Repeated lookups of the same domain with the
 * same outcome inside a minute collapse into one entry.
 */
internal object DomainHistoryRecorder {
    private const val TAG = "GuardianDomainHistory"
    private const val FLUSH_INTERVAL_MS = 5 * 60_000L
    private const val FLUSH_BATCH_SIZE = 50
    private const val MAX_QUEUE = 200
    private const val DEDUPE_WINDOW_MS = 60_000L
    private const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000

    private data class Entry(val domain: String, val blocked: Boolean)

    private val lock = Any()
    private val queue = ArrayDeque<Entry>()
    private val lastRecorded = mutableMapOf<String, Pair<Boolean, Long>>()
    private var scope: CoroutineScope? = null
    private var flushJob: Job? = null
    private var application: Context? = null

    // Mirrors the Firestore rules validation so one odd DNS name cannot fail a batch.
    private val domainPattern = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*")

    fun start(context: Context) {
        synchronized(lock) {
            application = context.applicationContext
            if (flushJob?.isActive == true) return
            val next = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = next
            flushJob = next.launch {
                while (isActive) {
                    delay(FLUSH_INTERVAL_MS)
                    flush()
                }
            }
        }
    }

    fun stop() {
        val current = synchronized(lock) {
            val running = scope
            scope = null
            flushJob = null
            running
        }
        current?.launch {
            try {
                flush()
            } finally {
                current.cancel()
            }
        }
    }

    fun record(domain: String, blocked: Boolean) {
        if (domain.length !in 1..253 || !domainPattern.matches(domain)) return
        val now = System.currentTimeMillis()
        val shouldFlush = synchronized(lock) {
            val last = lastRecorded[domain]
            if (last != null && last.first == blocked && now - last.second < DEDUPE_WINDOW_MS) {
                return
            }
            lastRecorded[domain] = blocked to now
            if (lastRecorded.size > 500) {
                lastRecorded.entries.removeIf { now - it.value.second > DEDUPE_WINDOW_MS }
            }
            queue.addLast(Entry(domain, blocked))
            while (queue.size > MAX_QUEUE) queue.removeFirst()
            queue.size >= FLUSH_BATCH_SIZE
        }
        if (shouldFlush) scope?.launch { flush() }
    }

    private suspend fun flush() {
        val context = application ?: return
        val familyId = FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() } ?: return
        if (FirebaseServices.auth.currentUser == null) return
        val entries = synchronized(lock) {
            val drained = queue.toList()
            queue.clear()
            drained
        }
        if (entries.isEmpty()) return
        try {
            val collection = DomainHistory.collection(familyId)
            val batch = FirebaseServices.firestore.batch()
            entries.forEach { entry ->
                batch.set(collection.document(), mapOf(
                    "domain" to entry.domain,
                    "blocked" to entry.blocked,
                    "timestamp" to FieldValue.serverTimestamp()
                ))
            }
            batch.commit().await()
            cleanup(familyId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Could not save domain history", error)
        }
    }

    private suspend fun cleanup(familyId: String) {
        try {
            val cutoff = Timestamp(Date(System.currentTimeMillis() - RETENTION_MS))
            val stale = DomainHistory.collection(familyId)
                .whereLessThan("timestamp", cutoff)
                .limit(100)
                .get().await()
            if (stale.isEmpty) return
            val batch = FirebaseServices.firestore.batch()
            stale.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Could not clean old domain history", error)
        }
    }
}
