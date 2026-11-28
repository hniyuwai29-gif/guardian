package com.sunny.guardian.child.blocking

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.core.firebase.RuleRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val BLOCKING_CONSENT = "app_blocking_consent"

private val SYSTEM_PACKAGES = setOf("android", "com.android.systemui", "com.android.settings")

class AppBlockingService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences by lazy { FamilyPreferences.preferences(this) }
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val homeIntent get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    private var familyId: String? = null
    private var ruleJob: Job? = null
    private var blockedApps = emptySet<String>()
    private var foregroundPackage: String? = null
    private var lockScreen: View? = null
    private var dismissJob: Job? = null

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        observePairedFamily()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        observePairedFamily()
    }

    private fun observePairedFamily() {
        val pairedId = FamilyPreferences.getFamilyId(this)
            ?.takeIf { it.isNotBlank() && preferences.getBoolean(BLOCKING_CONSENT, false) }
        if (familyId == pairedId) return

        ruleJob?.cancel()
        blockedApps = emptySet()
        dismissLockScreen()
        familyId = pairedId
        if (pairedId == null) {
            foregroundPackage = null
            return
        }

        ruleJob = scope.launch {
            while (isActive) {
                try {
                    PairingRepository().ensureAnonymousSignIn()
                    RuleRepository().ruleUpdates(pairedId).collect { rule ->
                        blockedApps = rule?.blockedApps.orEmpty().toSet()
                        enforceRule()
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
        foregroundPackage = event.packageName?.toString() ?: return
        enforceRule()
    }

    private fun enforceRule() {
        val app = foregroundPackage ?: return
        if (app !in blockedApps || app == packageName || app in SYSTEM_PACKAGES) {
            return
        }
        val homeApps = packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        if (homeApps.any { it.activityInfo.packageName == app }) return

        showLockScreen()
        goHome()
    }

    private fun goHome() {
        if (!performGlobalAction(GLOBAL_ACTION_HOME)) {
            startActivity(homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun showLockScreen() {
        if (lockScreen == null) {
            val inset = (24 * resources.displayMetrics.density).toInt()
            val view = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(inset, inset, inset, inset)
                setBackgroundColor(0xFFF7F7FF.toInt())
                addView(TextView(context).apply {
                    setText(R.string.app_blocking_locked)
                    textSize = 24f
                    gravity = Gravity.CENTER
                    setTextColor(0xFF202124.toInt())
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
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
                return
            }
        }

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
    }

    override fun onInterrupt() {
        dismissLockScreen()
    }

    override fun onDestroy() {
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        scope.cancel()
        dismissLockScreen()
        super.onDestroy()
    }
}
