package com.sunny.guardian.child.boot

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Step 29: manufacturer-specific guidance for the background-start
 * permissions some OEMs add on top of Android (autostart lists, sleeping
 * apps). The button intent opens the OEM screen where a known one exists
 * and falls back to the app's system settings page; the caller also
 * falls back if the OEM screen is missing on a given ROM.
 */
internal object OemGuidance {

    fun manufacturerLabel(): String =
        Build.MANUFACTURER.ifBlank { Build.BRAND }.ifBlank { "Android" }

    private fun isXiaomi(): Boolean {
        val name = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return "xiaomi" in name || "redmi" in name || "poco" in name
    }

    private fun isOppoFamily(): Boolean {
        val name = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return "oppo" in name || "realme" in name || "oneplus" in name
    }

    private fun isVivo(): Boolean {
        val name = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return "vivo" in name || "iqoo" in name
    }

    private fun isSamsung(): Boolean =
        "samsung" in "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()

    private fun isHuawei(): Boolean {
        val name = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return "huawei" in name || "honor" in name
    }

    fun steps(): String = when {
        isXiaomi() ->
            "Xiaomi/Redmi/POCO: Settings → Apps → Manage apps → WiFi → Autostart ကို ဖွင့်ပါ။ " +
                "ပြီးလျှင် Battery saver တွင် No restrictions ကို ရွေးပါ။"
        isOppoFamily() ->
            "OPPO/realme/OnePlus: Settings → Apps → Startup management တွင် WiFi ကို ခွင့်ပြုပါ။ " +
                "Battery ဆက်တင်တွင်လည်း နောက်ခံတွင် အလုပ်လုပ်ခွင့် ပေးပါ။"
        isVivo() ->
            "vivo/iQOO: Settings → Apps → Autostart တွင် WiFi ကို ဖွင့်ပါ။ " +
                "Battery ဆက်တင်တွင် နောက်ခံ အသုံးပြုမှုကို ခွင့်ပြုပါ။"
        isSamsung() ->
            "Samsung: Settings → Battery → Background usage limits → Never sleeping apps " +
                "တွင် WiFi ကို ထည့်ပါ။"
        isHuawei() ->
            "Huawei/Honor: Settings → Apps → App launch တွင် WiFi ကို Manage manually " +
                "ပြောင်းပြီး Auto-launch နှင့် Run in background ကို ဖွင့်ပါ။"
        else ->
            "ဤဖုန်း၏ Battery ဆက်တင်တွင် WiFi app ကို နောက်ခံတွင် အလုပ်လုပ်ခွင့် ပေးထားပါ။ " +
                "Autostart စာရင်း ရှိပါက WiFi ကို ထည့်ထားပါ။"
    }

    fun autostartIntent(context: Context): Intent {
        val component = when {
            isXiaomi() -> ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
            isOppoFamily() -> ComponentName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.startupapp.StartupAppListActivity"
            )
            isVivo() -> ComponentName(
                "com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
            )
            isHuawei() -> ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            )
            else -> null
        }
        if (component != null) return Intent().setComponent(component)
        if (isSamsung()) return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
    }
}
