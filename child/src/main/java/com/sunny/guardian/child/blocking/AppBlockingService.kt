package com.sunny.guardian.child.blocking

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.DailyAppUsage
import com.sunny.guardian.child.locking.MANUAL_LOCK_FAMILY
import com.sunny.guardian.child.locking.MANUAL_LOCK_UNTIL
import com.sunny.guardian.child.locking.isActiveAt
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.core.firebase.RuleRepository
import com.sunny.guardian.core.firebase.ScheduleRepository
import com.sunny.guardian.core.models.AppSchedule
import com.sunny.guardian.core.models.SHARED_GAMES
import com.sunny.guardian.core.models.Rule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZonedDateTime

internal const val BLOCKING_CONSENT = "app_blocking_consent"

private val SYSTEM_PACKAGES = setOf("android", "com.android.systemui", "com.android.settings")

class AppBlockingService : AccessibilityService() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — AppBlockingService")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences by lazy { FamilyPreferences.preferences(this) }
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val homeIntent get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    private var familyId: String? = null
    private var ruleJob: Job? = null
    private var policyJob: Job? = null
    private var rule: Rule? = null
    private var usageDate: LocalDate? = null
    private var usage = emptyMap<String, Long>()
    private var schedules = emptyMap<String, AppSchedule>()
    private var scheduleJob: Job? = null
    private var grants = AccessGrants()
    private var grantsJob: Job? = null
    private var phoneLocked = false
    private val dailyUsage by lazy { DailyAppUsage(this) { !isExemptFromPhoneLock(it) } }
    private var foregroundPackage: String? = null
    private var lockScreen: View? = null
    private var lockTitle: TextView? = null
    private var dismissJob: Job? = null

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        observePairedFamily()
        enforceRule()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        observePairedFamily()
        connectedService = this
    }

    private fun observePairedFamily() {
        val pairedId = FamilyPreferences.getFamilyId(this)
            ?.takeIf { it.isNotBlank() && preferences.getBoolean(BLOCKING_CONSENT, false) }
        if (familyId == pairedId) return

        ruleJob?.cancel()
        policyJob?.cancel()
        rule = null
        usageDate = null
        grantsJob?.cancel()
        grants = AccessGrants()
        scheduleJob?.cancel()
        schedules = emptyMap()
        usage = emptyMap()
        phoneLocked = false
        dismissLockScreen()
        familyId = pairedId
        if (pairedId == null) {
            foregroundPackage = null
            return
        }

        refreshPolicy()
        grantsJob = scope.launch {
            while (isActive) {
                try {
                    PairingRepository().ensureAnonymousSignIn()
                    val uid = requireNotNull(com.sunny.guardian.core.firebase.FirebaseServices.auth.currentUser?.uid)
                    accessGrants(pairedId, uid).collect {
                        grants = it
                        dismissLockScreen()
                        enforceRule()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    delay(5_000)
                }
            }
        }
        scheduleJob = scope.launch {
            while (isActive) {
                try {
                    PairingRepository().ensureAnonymousSignIn()
                    ScheduleRepository().updates(pairedId).collect {
                        schedules = it
                        refreshPolicy()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    delay(5_000)
                }
            }
        }
        ruleJob = scope.launch {
            while (isActive) {
                try {
                    PairingRepository().ensureAnonymousSignIn()
                    RuleRepository().ruleUpdates(pairedId).collect { rule ->
                        this@AppBlockingService.rule = rule
                        refreshPolicy()
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    delay(5_000)
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (familyId == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }
        val app = event.packageName?.toString() ?: return
        if (app == packageName && lockScreen != null &&
            event.className?.startsWith("$packageName.") != true
        ) return
        val entered = foregroundPackage != app
        foregroundPackage = app
        enforceRule(entered)
    }

    private fun refreshPolicy() {
        policyJob?.cancel()
        enforceRule()
        policyJob = scope.launch {
            while (isActive) {
                val now = ZonedDateTime.now()
                if ((rule?.dailyLimitMinutes ?: 0) > 0 || schedules.values.any { it.dailyLimitMinutes > 0 }) {
                    val measuredUsage = withContext(Dispatchers.IO) {
                        try {
                            dailyUsage.millisecondsAt(now)
                        } catch (_: SecurityException) {
                            emptyMap()
                        }
                    }
                    if (measuredUsage != null) {
                        usage = measuredUsage
                        usageDate = now.toLocalDate()
                    }
                }

                if (schedules.isNotEmpty() || grants.approvals.isNotEmpty() || phoneLocked != isPhoneLocked(ZonedDateTime.now())) enforceRule()
                delay(5_000)
            }
        }
    }

    private fun isPhoneLocked(now: ZonedDateTime): Boolean {
        val limit = rule?.dailyLimitMinutes ?: 0
        val reachedLimit = limit > 0 && usageDate == now.toLocalDate() &&
            usage.values.sum() >= (limit + grants.bonus(now)) * 60_000L
        val manual = preferences.getString(MANUAL_LOCK_FAMILY, null) == familyId &&
            preferences.getLong(MANUAL_LOCK_UNTIL, 0) > now.toInstant().toEpochMilli()
        return familyId != null && (manual || reachedLimit ||
            (rule?.downtimeSchedule?.isActiveAt(now.toLocalTime()) == true && downtimeAppliesHere(now)))
    }

    private fun downtimeAppliesHere(now: ZonedDateTime): Boolean {
        if (grants.downtimeZone.isEmpty()) return true
        val family = familyId ?: return false
        val uid = com.sunny.guardian.core.firebase.FirebaseServices.auth.currentUser?.uid ?: return false
        return com.sunny.guardian.child.location.GeofenceMonitor.recentlyInside(
            this, family, uid, grants.downtimeZone, now.toInstant().toEpochMilli()
        )
    }

    private fun enforceRule(entered: Boolean = false) {
        val now = ZonedDateTime.now()
        val locked = isPhoneLocked(now)
        val justLocked = locked && !phoneLocked
        if (locked != phoneLocked) dismissLockScreen()
        phoneLocked = locked

        val app = foregroundPackage
        if (app == packageName || app in grants.allowed ||
            (app != null && grants.unlocked(app, now.toInstant().toEpochMilli()))) return
        if (app != null && app !in SYSTEM_PACKAGES) {
            val blockPhone = locked && !isExemptFromPhoneLock(app)
            val blockApp = app != packageName && app in rule?.blockedApps.orEmpty() && !isHomeApp(app)
            val blockPending = app != packageName && app in grants.pending && !isHomeApp(app)
            val reason = when {
                blockPhone -> R.string.phone_time_up
                blockPending -> R.string.new_app_blocked
                blockApp -> R.string.app_blocking_locked
                else -> scheduleReason(app, now)
            }
            if (reason != null) {
                if (entered) countBlockedEntry(now.toLocalDate())
                showLockScreen(reason)
                goHome()
                return
            }
        }

        if (justLocked &&
            getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            showLockScreen(R.string.phone_time_up)
        }
    }

    private fun countBlockedEntry(day: LocalDate) {
        val family = familyId ?: return
        try {
            val ref = com.sunny.guardian.core.firebase.FirebaseServices.firestore.collection("families")
                .document(family).collection("blockedAttemptDays").document(day.toString())
            ref.set(mapOf("count" to com.google.firebase.firestore.FieldValue.increment(1L)),
                com.google.firebase.firestore.SetOptions.merge()).addOnFailureListener {
                DeviceDiagnostics.record(this, "ပိတ်ဆို့မှု အရေအတွက် သိမ်း၍ မရပါ")
            }
        } catch (_: IllegalStateException) {
            DeviceDiagnostics.record(this, "ပိတ်ဆို့မှု အရေအတွက် သိမ်း၍ မရပါ")
        }
    }

    private fun scheduleReason(app: String, now: ZonedDateTime): Int? {
        val policy = schedules[app] ?: return null
        if (app == packageName || isExemptFromPhoneLock(app) || isHomeApp(app)) return null
        val today = if (usageDate == now.toLocalDate()) usage else emptyMap()
        val local = now.toLocalDateTime()
        val games = schedules[SHARED_GAMES]
        return when {
            policy.exhausted(today[app] ?: 0L) -> R.string.app_limit_reached
            policy.outside(local) -> R.string.outside_schedule
            policy.isGame && games != null && games.outside(local) -> R.string.outside_schedule
            policy.isGame && games != null && games.exhausted(today.entries.sumOf {
                if (schedules[it.key]?.isGame == true) it.value else 0L
            }) -> R.string.game_limit_reached
            else -> null
        }
    }

    private fun isHomeApp(app: String): Boolean =
        packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.packageName == app }

    private fun isExemptFromPhoneLock(app: String): Boolean =
        app in SYSTEM_PACKAGES || isSystemApp(app) ||
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == app

    private fun isSystemApp(app: String): Boolean =
        try {
            val flags = packageManager.getApplicationInfo(app, 0).flags
            flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    private fun goHome() {
        if (!performGlobalAction(GLOBAL_ACTION_HOME)) {
            startActivity(homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun showLockScreen(title: Int) {
        if (lockScreen == null) {
            val inset = (24 * resources.displayMetrics.density).toInt()
            val view = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(inset, inset, inset, inset)
                setBackgroundColor(0xFFF7F7FF.toInt())
                addView(TextView(context).apply {
                    setText(title)
                    textSize = 24f
                    gravity = Gravity.CENTER
                    setTextColor(0xFF202124.toInt())
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
                    lockTitle = this
                })
                addView(Button(context).apply {
                    setText(R.string.app_blocking_go_home)
                    setOnClickListener {
                        goHome()
                        dismissLockScreen()
                    }
                })
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.OPAQUE
            )
            try {
                windowManager.addView(view, params)
                lockScreen = view
            } catch (_: WindowManager.BadTokenException) {
                lockTitle = null
                return
            }
        }

        if (lockTitle?.text != getText(title)) lockTitle?.setText(title)
        dismissJob?.cancel()
        dismissJob = scope.launch {
            delay(3_000)
            dismissLockScreen()
        }
    }

    private fun dismissLockScreen() {
        dismissJob?.cancel()
        dismissJob = null
        lockScreen?.let(windowManager::removeViewImmediate)
        lockScreen = null
        lockTitle = null
    }

    override fun onInterrupt() {
        dismissLockScreen()
    }

    override fun onDestroy() {
        if (connectedService === this) connectedService = null
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        scope.cancel()
        dismissLockScreen()
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — AppBlockingService")
    }

    companion object {
        private var connectedService: AppBlockingService? = null

        internal fun lockNow(familyId: String): Boolean {
            val service = connectedService ?: return false
            if (service.familyId != familyId) return false
            val now = ZonedDateTime.now()
            val until = now.toLocalDate().plusDays(1)
                .atStartOfDay(now.zone).toInstant().toEpochMilli()
            return service.preferences.edit()
                .putString(MANUAL_LOCK_FAMILY, familyId)
                .putLong(MANUAL_LOCK_UNTIL, until)
                .commit()
        }

        /** Parent-requested unlock: clears the manual lock immediately. */
        internal fun unlockNow(familyId: String): Boolean {
            val service = connectedService ?: return false
            if (service.familyId != familyId) return false
            return service.preferences.edit()
                .remove(MANUAL_LOCK_FAMILY)
                .remove(MANUAL_LOCK_UNTIL)
                .commit()
        }
    }
}
