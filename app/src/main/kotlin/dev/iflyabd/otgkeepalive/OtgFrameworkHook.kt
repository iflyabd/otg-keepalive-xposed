package dev.iflyabd.otgkeepalive

import android.app.AlarmManager
import android.content.Context
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Blocks the 10-minute OTG auto-close when the toggle is ON.
 *
 * Layers (all gated by Settings.Global "otg_keepalive_disable_auto_close"):
 * 1. Force the OPlus kill-switch "isOtgAutoCloseAlarmDisable" to true in every
 *    process (Settings + SystemUI). Stock string resources reference
 *    "com.android.systemui.otg_auto_close_alarm_disable" and
 *    "APP_FEATURE_OTG_AUTO_CLOSE_ALARM_DISABLE".
 * 2. Block AlarmManager alarms whose operation/tag mentions OTG in the
 *    Settings and SystemUI processes (the auto-close is alarm-driven:
 *    "otg_auto_close_after_ten_min").
 * 3. In system_server ("android"), block SystemProperties writes that turn
 *    "persist.sys.oplus.otg_support" back to 0.
 */
object OtgFrameworkHook {

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        hookOtgAutoCloseFlag(lpparam)
        hookOtgAlarms(lpparam)
        if (lpparam.packageName == "android") {
            hookOtgSystemProperty(lpparam)
        }
    }

    private fun currentApp(): Context? {
        return try {
            val at = Class.forName("android.app.ActivityThread")
            at.getMethod("currentApplication").invoke(null) as? Context
        } catch (_: Throwable) {
            null
        }
    }

    private fun isOn(): Boolean {
        val ctx = currentApp() ?: return false
        return try {
            android.provider.Settings.Global.getInt(
                ctx.contentResolver, OtgHelper.KEY_KEEPALIVE, 0,
            ) == 1
        } catch (_: Throwable) {
            false
        }
    }

    /** 1. Known OPlus entry points that expose the auto-close disable flag. */
    private fun hookOtgAutoCloseFlag(lpparam: XC_LoadPackage.LoadPackageParam) {
        val candidates = listOf(
            "com.oplus.settings.romupdate.OtgSwitchParser",
            "com.oplus.settings.feature.spfunction.OtgConnectionPreferenceController",
            "com.oplus.settings.feature.spfunction.OtgConnectionOpenedPreferenceController",
        )
        for (className in candidates) {
            try {
                val clazz = XposedHelpers.findClass(className, lpparam.classLoader)
                for (m in clazz.declaredMethods) {
                    if (m.name == "isOtgAutoCloseAlarmDisable" ||
                        m.name == "isOtgEntryDisabled"
                    ) {
                        XposedBridge.hookMethod(m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                if (isOn() && param.result == false) {
                                    param.result = true
                                    XposedBridge.log("OtgKeepalive: forced ${m.name} -> true")
                                }
                            }
                        })
                        XposedBridge.log("OtgKeepalive: hooked $className.${m.name}")
                    }
                }
            } catch (_: Throwable) {
            }
        }
        // Generic: any class in this process exposing isOtgAutoCloseAlarmDisable.
        // We cannot enumerate all classes cheaply, so also try the SystemUI OTG controller
        // by name pattern if present.
        for (className in listOf(
            "com.android.systemui.usb.OtgAutoCloseController",
            "com.oplus.systemui.usb.OtgController",
        )) {
            try {
                XposedHelpers.findAndHookMethod(
                    className, lpparam.classLoader, "isOtgAutoCloseAlarmDisable",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (isOn()) param.result = true
                        }
                    },
                )
                XposedBridge.log("OtgKeepalive: hooked $className")
            } catch (_: Throwable) {
            }
        }
    }

    /** 2. Drop OTG auto-close alarms scheduled via AlarmManager. */
    private fun hookOtgAlarms(lpparam: XC_LoadPackage.LoadPackageParam) {
        val hook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!isOn()) return
                for (arg in param.args) {
                    val s = arg?.toString() ?: continue
                    if (s.contains("otg", ignoreCase = true)) {
                        XposedBridge.log("OtgKeepalive: blocked OTG alarm via ${param.method.name}: $s")
                        param.result = null
                        return
                    }
                }
                // Also inspect the PendingIntent creator package/action via toString fallback.
                val trace = Thread.currentThread().stackTrace.take(12).joinToString("|") { it.toString() }
                if (trace.contains("Otg", ignoreCase = true) && trace.contains("Alarm", ignoreCase = true)) {
                    XposedBridge.log("OtgKeepalive: blocked OTG alarm via stack: ${param.method.name}")
                    param.result = null
                }
            }
        }
        val methods = listOf("set", "setExact", "setAndAllowWhileIdle", "setExactAndAllowWhileIdle", "setAlarmClock", "setRepeating")
        for (name in methods) {
            try {
                XposedBridge.hookAllMethods(AlarmManager::class.java, name, hook)
            } catch (e: Throwable) {
                XposedBridge.log("OtgKeepalive: AlarmManager.$name hook failed: $e")
            }
        }
        XposedBridge.log("OtgKeepalive: AlarmManager OTG guards installed in ${lpparam.packageName}")
    }

    /** 3. system_server: refuse to switch persist.sys.oplus.otg_support back to 0. */
    private fun hookOtgSystemProperty(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.findAndHookMethod(
                "android.os.SystemProperties",
                lpparam.classLoader,
                "set",
                String::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val key = param.args[0] as? String ?: return
                        val value = param.args[1] as? String ?: return
                        if (!key.contains("otg", ignoreCase = true)) return
                        if (!isOn()) return
                        // Turning OTG support off while keepalive is on -> block.
                        if (value == "0" || value.equals("false", ignoreCase = true)) {
                            XposedBridge.log("OtgKeepalive: blocked SystemProperties $key -> $value")
                            param.result = null
                        }
                    }
                },
            )
            XposedBridge.log("OtgKeepalive: SystemProperties OTG guard installed")
        } catch (e: Throwable) {
            XposedBridge.log("OtgKeepalive: SystemProperties hook failed: $e")
        }
    }
}
