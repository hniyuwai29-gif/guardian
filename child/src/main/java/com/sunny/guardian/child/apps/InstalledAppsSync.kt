package com.sunny.guardian.child.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.parity.InstalledAppsPolicy
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

/**
 * Keeps families/{id}/installedApps in sync with the apps on this phone
 * and, when the parent enables settings/autoBlockNewApps, records newly
 * installed apps in families/{id}/pendingApps. AppBlockingService blocks
 * pending packages until the parent allows them (deleting the pending
 * document) or moves them to the blocked list.
 */
internal object InstalledAppsSync {

    private const val PREFS = "guardian_installed_apps"
    private const val WORK_NAME = "guardian-installed-apps"
    private val PACKAGE_PATTERN = Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+")

    fun schedule(context: Context) {
        if (FamilyPreferences.getFamilyId(context).isNullOrBlank()) return
        val work = PeriodicWorkRequestBuilder<InstalledAppsSyncWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    /** Launchable or user-installed apps (excluding Guardian itself). */
    fun currentApps(context: Context): Map<String, String> {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val installed = pm.getInstalledApplications(0)
        val result = sortedMapOf<String, String>()
        for (app in installed) {
            val pkg = app.packageName
            if (pkg == context.packageName || pkg.length > 255 || !PACKAGE_PATTERN.matches(pkg)) continue
            val system = app.flags and ApplicationInfo.FLAG_SYSTEM != 0
            if (system && pm.getLaunchIntentForPackage(pkg) == null) continue
            result[pkg] = app.loadLabel(pm).toString().ifBlank { pkg }.take(256)
        }
        return result
    }

    /** Only genuinely new user apps can become pending; system apps and the launcher never do. */
    fun isBlockableCandidate(context: Context, pkg: String): Boolean {
        if (pkg == context.packageName) return false
        val pm = context.packageManager
        val info = try {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(pkg, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return false
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        if (pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
                .any { it.activityInfo.packageName == pkg }
        ) return false
        return pm.getLaunchIntentForPackage(pkg) != null
    }

    suspend fun autoBlockEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val familyId = FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() }
            ?: return prefs.getBoolean("auto_block", false)
        return try {
            if (FirebaseServices.auth.currentUser == null) return prefs.getBoolean("auto_block", false)
            val enabled = FirebaseServices.firestore.collection("families").document(familyId)
                .collection("settings").document("autoBlockNewApps").get().await()
                .getBoolean("enabled") ?: false
            prefs.edit().putBoolean("auto_block", enabled).apply()
            enabled
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            prefs.getBoolean("auto_block", false)
        }
    }

    suspend fun onPackageAdded(context: Context, pkg: String, replacing: Boolean) {
        val family = familyRef(context) ?: return
        val label = currentApps(context)[pkg] ?: labelOf(context, pkg)
        family.collection("installedApps").document(pkg).set(
            mapOf("label" to label, "updatedAt" to FieldValue.serverTimestamp())
        ).await()
        if (!replacing && autoBlockEnabled(context) && isBlockableCandidate(context, pkg)) {
            createPending(context, pkg, label)
        }
        updateKnown(context, family.id) { it + pkg }
    }

    suspend fun onPackageRemoved(context: Context, pkg: String) {
        val family = familyRef(context) ?: return
        family.collection("installedApps").document(pkg).delete().await()
        family.collection("pendingApps").document(pkg).delete().await()
        updateKnown(context, family.id) { it - pkg }
    }

    suspend fun createPending(context: Context, pkg: String, label: String) {
        val family = familyRef(context) ?: return
        try {
            family.collection("pendingApps").document(pkg).set(
                mapOf("label" to label.take(256), "installedAt" to FieldValue.serverTimestamp())
            ).await()
        } catch (error: FirebaseFirestoreException) {
            // Create-only rule: an already-pending package stays pending.
            if (error.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw error
        }
    }

    internal fun knownPackages(context: Context, familyId: String): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet("known_$familyId", emptySet()).orEmpty()

    internal fun baselineEstablished(context: Context, familyId: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("baseline_$familyId", false)

    internal fun saveKnown(context: Context, familyId: String, packages: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet("known_$familyId", packages)
            .putBoolean("baseline_$familyId", true)
            .apply()
    }

    private fun updateKnown(context: Context, familyId: String, change: (Set<String>) -> Set<String>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val known = prefs.getStringSet("known_$familyId", emptySet()).orEmpty()
        prefs.edit().putStringSet("known_$familyId", change(known)).apply()
    }

    private fun labelOf(context: Context, pkg: String): String = try {
        @Suppress("DEPRECATION")
        context.packageManager.getApplicationInfo(pkg, 0)
            .loadLabel(context.packageManager).toString().ifBlank { pkg }.take(256)
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun familyRef(context: Context) =
        FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() }?.let { familyId ->
            if (FirebaseServices.auth.currentUser == null) null
            else FirebaseServices.firestore.collection("families").document(familyId)
        }
}

class InstalledAppsSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val familyId = FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        return try {
            if (FirebaseServices.auth.currentUser == null) return Result.retry()
            val family = FirebaseServices.firestore.collection("families").document(familyId)
            val apps = InstalledAppsSync.currentApps(context)
            val installed = family.collection("installedApps")
            val existing = installed.get().await().documents
                .associate { it.id to it.getString("label") }
            for ((pkg, label) in apps) {
                if (existing[pkg] != label) {
                    installed.document(pkg).set(
                        mapOf("label" to label, "updatedAt" to FieldValue.serverTimestamp())
                    ).await()
                }
            }
            for (pkg in existing.keys - apps.keys) {
                installed.document(pkg).delete().await()
            }

            val pending = family.collection("pendingApps")
            val pendingIds = pending.get().await().documents.map { it.id }.toSet()
            for (pkg in pendingIds - apps.keys) {
                pending.document(pkg).delete().await()
            }

            val fresh = InstalledAppsPolicy.newPackages(
                InstalledAppsSync.knownPackages(context, familyId),
                apps.keys,
                InstalledAppsSync.baselineEstablished(context, familyId)
            )
            if (fresh.isNotEmpty() && InstalledAppsSync.autoBlockEnabled(context)) {
                for (pkg in fresh) {
                    if (InstalledAppsSync.isBlockableCandidate(context, pkg)) {
                        InstalledAppsSync.createPending(context, pkg, apps.getValue(pkg))
                    }
                }
            }
            InstalledAppsSync.saveKnown(context, familyId, apps.keys)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
