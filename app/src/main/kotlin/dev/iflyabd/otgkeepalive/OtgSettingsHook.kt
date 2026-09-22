package dev.iflyabd.otgkeepalive

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Injects one SwitchPreference ("Keep OTG on") directly below the stock OTG
 * toggle (key "otg_connection") in Settings.
 *
 * OPlus location (verified on OnePlus 11R / OOS 16): res/xml/special_feature.xml
 * keys "otg_connection" + "otg_connection_opened", controller
 * com.oplus.settings.feature.spfunction.OtgConnectionPreferenceController.
 * We hook DashboardFragment.onStart and inject whenever the OTG key is present,
 * so it survives OOS refactors.
 */
object OtgSettingsHook {
    private const val OTG_KEYS = "otg_connection"
    private const val OUR_KEY = "otg_keepalive_disable_auto_close"
    private const val OBSERVER_TAG = "otg_keepalive_observer"

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.settings.dashboard.DashboardFragment",
                lpparam.classLoader,
                "onStart",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            maybeInject(param.thisObject, lpparam)
                        } catch (e: Throwable) {
                            XposedBridge.log("OtgKeepalive: inject failed: $e")
                        }
                    }
                },
            )
        } catch (e: Throwable) {
            XposedBridge.log("OtgKeepalive: DashboardFragment hook failed: $e")
        }
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.settings.dashboard.DashboardFragment",
                lpparam.classLoader,
                "onStop",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        cleanup(param.thisObject)
                    }
                },
            )
        } catch (_: Throwable) {
        }
    }

    private fun maybeInject(fragment: Any, lpparam: XC_LoadPackage.LoadPackageParam) {
        val screen = XposedHelpers.callMethod(fragment, "getPreferenceScreen") ?: return
        // Only on the screen that hosts the OTG toggle.
        if (XposedHelpers.callMethod(screen, "findPreference", OTG_KEYS) == null) return
        if (XposedHelpers.callMethod(screen, "findPreference", OUR_KEY) != null) {
            // Refresh state in case it changed in another process.
            refreshChecked(fragment, screen)
            return
        }
        val context = XposedHelpers.callMethod(screen, "getContext") as Context

        val switchClass = XposedHelpers.findClass(
            "androidx.preference.SwitchPreferenceCompat",
            lpparam.classLoader,
        )
        val pref = switchClass.getConstructor(Context::class.java).newInstance(context)
        XposedHelpers.callMethod(pref, "setKey", OUR_KEY)
        XposedHelpers.callMethod(pref, "setTitle", "Keep OTG on")
        XposedHelpers.callMethod(
            pref,
            "setSummary",
            "Disable the 10-minute OTG auto-off",
        )
        XposedHelpers.callMethod(pref, "setChecked", OtgHelper.isKeepaliveEnabled(context))

        val listenerClass = XposedHelpers.findClass(
            "androidx.preference.Preference\$OnPreferenceChangeListener",
            lpparam.classLoader,
        )
        val proxy = java.lang.reflect.Proxy.newProxyInstance(
            lpparam.classLoader,
            arrayOf(listenerClass),
        ) { _, _, args ->
            val newValue = args!![1] as Boolean
            OtgHelper.setKeepaliveEnabled(context, newValue)
            XposedBridge.log("OtgKeepalive: toggle -> $newValue")
            true
        }
        XposedHelpers.callMethod(pref, "setOnPreferenceChangeListener", proxy)

        // Place directly below the OTG toggle.
        val count = XposedHelpers.callMethod(screen, "getPreferenceCount") as Int
        var otgIndex = count
        for (i in 0 until count) {
            val p = XposedHelpers.callMethod(screen, "getPreference", i)
            if ((XposedHelpers.callMethod(p, "getKey") as? String) == OTG_KEYS) {
                otgIndex = i
                break
            }
        }
        for (i in 0 until count) {
            val p = XposedHelpers.callMethod(screen, "getPreference", i)
            if (i > otgIndex) XposedHelpers.callMethod(p, "setOrder", i + 1)
        }
        XposedHelpers.callMethod(pref, "setOrder", otgIndex + 1)
        XposedHelpers.callMethod(screen, "addPreference", pref)

        if (XposedHelpers.getAdditionalInstanceField(fragment, OBSERVER_TAG) == null) {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    refreshChecked(fragment, screen)
                }
            }
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(OtgHelper.KEY_KEEPALIVE), false, observer,
            )
            XposedHelpers.setAdditionalInstanceField(fragment, OBSERVER_TAG, observer)
        }
        XposedBridge.log("OtgKeepalive: injected Keep OTG on toggle below OTG switch")
    }

    private fun refreshChecked(fragment: Any, screen: Any) {
        try {
            val pref = XposedHelpers.callMethod(screen, "findPreference", OUR_KEY) ?: return
            val context = XposedHelpers.callMethod(screen, "getContext") as Context
            XposedHelpers.callMethod(pref, "setChecked", OtgHelper.isKeepaliveEnabled(context))
        } catch (e: Throwable) {
            XposedBridge.log("OtgKeepalive: refresh failed: $e")
        }
    }

    private fun cleanup(fragment: Any) {
        val observer = XposedHelpers.getAdditionalInstanceField(fragment, OBSERVER_TAG)
            as? ContentObserver ?: return
        try {
            val context = XposedHelpers.callMethod(fragment, "getContext") as? Context
            context?.contentResolver?.unregisterContentObserver(observer)
        } catch (_: Throwable) {
        }
        XposedHelpers.removeAdditionalInstanceField(fragment, OBSERVER_TAG)
    }
}
