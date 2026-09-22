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
 * Injects two SwitchPreferences directly below the stock OTG toggle
 * (key "otg_connection"):
 *
 * 1. "Keep OTG on"           -> Settings.Global otg_keepalive_disable_auto_close
 * 2. "Turn on OTG at boot"   -> Settings.Global otg_keepalive_onboot
 *
 * OPlus location (verified on OnePlus 11R / OOS 16): res/xml/special_feature.xml
 * keys "otg_connection" + "otg_connection_opened", controller
 * com.oplus.settings.feature.spfunction.OtgConnectionPreferenceController.
 * We inject whenever the OTG key is present, so it survives OOS refactors, and
 * hook both DashboardFragment and PreferenceFragmentCompat so OPlus custom
 * fragment base classes are covered too.
 */
object OtgSettingsHook {
    private const val OTG_KEYS = "otg_connection"
    private const val OUR_KEY = "otg_keepalive_disable_auto_close"
    private const val ONBOOT_KEY = "otg_keepalive_onboot"
    private const val OBSERVER_TAG = "otg_keepalive_observer"

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        val injectHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    maybeInject(param.thisObject, lpparam)
                } catch (e: Throwable) {
                    XposedBridge.log("OtgKeepalive: inject failed: $e")
                }
            }
        }
        val cleanupHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                cleanup(param.thisObject)
            }
        }
        // Primary: OOS Settings fragments extend DashboardFragment.
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.settings.dashboard.DashboardFragment",
                lpparam.classLoader,
                "onStart",
                injectHook,
            )
        } catch (e: Throwable) {
            XposedBridge.log("OtgKeepalive: DashboardFragment hook failed: $e")
        }
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.settings.dashboard.DashboardFragment",
                lpparam.classLoader,
                "onStop",
                cleanupHook,
            )
        } catch (_: Throwable) {
        }
        // Fallback: OPlus custom fragments may only extend PreferenceFragmentCompat.
        // maybeInject is idempotent, so double-invocation is harmless.
        try {
            XposedHelpers.findAndHookMethod(
                "androidx.preference.PreferenceFragmentCompat",
                lpparam.classLoader,
                "onStart",
                injectHook,
            )
            XposedBridge.log("OtgKeepalive: PreferenceFragmentCompat fallback hook installed")
        } catch (e: Throwable) {
            XposedBridge.log("OtgKeepalive: PreferenceFragmentCompat hook failed: $e")
        }
        try {
            XposedHelpers.findAndHookMethod(
                "androidx.preference.PreferenceFragmentCompat",
                lpparam.classLoader,
                "onStop",
                cleanupHook,
            )
        } catch (_: Throwable) {
        }
    }

    private fun maybeInject(fragment: Any, lpparam: XC_LoadPackage.LoadPackageParam) {
        val screen = XposedHelpers.callMethod(fragment, "getPreferenceScreen") ?: return
        // Only on the screen that hosts the OTG toggle.
        if (XposedHelpers.callMethod(screen, "findPreference", OTG_KEYS) == null) return
        val context = XposedHelpers.callMethod(screen, "getContext") as Context

        var added = 0
        if (XposedHelpers.callMethod(screen, "findPreference", OUR_KEY) == null) {
            addSwitch(
                lpparam, screen, context,
                OUR_KEY,
                "Keep OTG on",
                "Disable the 10-minute OTG auto-off",
                OtgHelper.isKeepaliveEnabled(context),
                OtgHelper::setKeepaliveEnabled,
            )
            added++
        }
        if (XposedHelpers.callMethod(screen, "findPreference", ONBOOT_KEY) == null) {
            addSwitch(
                lpparam, screen, context,
                ONBOOT_KEY,
                "Turn on OTG at boot",
                "Automatically enable OTG after every reboot",
                OtgHelper.isOnbootEnabled(context),
                OtgHelper::setOnbootEnabled,
            )
            added++
        }
        if (added == 0) {
            refreshChecked(fragment, screen)
            return
        }

        // Place both directly below the OTG toggle.
        val count = XposedHelpers.callMethod(screen, "getPreferenceCount") as Int
        var otgIndex = count
        var anchorOrder = Int.MAX_VALUE
        for (i in 0 until count) {
            val p = XposedHelpers.callMethod(screen, "getPreference", i)
            if ((XposedHelpers.callMethod(p, "getKey") as? String) == OTG_KEYS) {
                otgIndex = i
                anchorOrder = XposedHelpers.callMethod(p, "getOrder") as Int
                break
            }
        }
        for (i in 0 until count) {
            val p = XposedHelpers.callMethod(screen, "getPreference", i)
            val key = XposedHelpers.callMethod(p, "getKey") as? String
            if (key == OUR_KEY || key == ONBOOT_KEY) continue
            val order = XposedHelpers.callMethod(p, "getOrder") as Int
            if (order > anchorOrder) XposedHelpers.callMethod(p, "setOrder", order + 2)
        }
        (XposedHelpers.callMethod(screen, "findPreference", OUR_KEY))?.let {
            XposedHelpers.callMethod(it, "setOrder", anchorOrder + 1)
        }
        (XposedHelpers.callMethod(screen, "findPreference", ONBOOT_KEY))?.let {
            XposedHelpers.callMethod(it, "setOrder", anchorOrder + 2)
        }
        // Fallback when orders are all default (0): rely on insertion order.
        XposedBridge.log("OtgKeepalive: injected Keep OTG on + boot toggles (otgIndex=$otgIndex)")

        if (XposedHelpers.getAdditionalInstanceField(fragment, OBSERVER_TAG) == null) {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    refreshChecked(fragment, screen)
                }
            }
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(OtgHelper.KEY_KEEPALIVE), false, observer,
            )
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(OtgHelper.KEY_ONBOOT), false, observer,
            )
            XposedHelpers.setAdditionalInstanceField(fragment, OBSERVER_TAG, observer)
        }
    }

    private fun addSwitch(
        lpparam: XC_LoadPackage.LoadPackageParam,
        screen: Any,
        context: Context,
        key: String,
        title: String,
        summary: String,
        checked: Boolean,
        persist: (Context, Boolean) -> Unit,
    ) {
        val switchClass = XposedHelpers.findClass(
            "androidx.preference.SwitchPreferenceCompat",
            lpparam.classLoader,
        )
        val pref = switchClass.getConstructor(Context::class.java).newInstance(context)
        XposedHelpers.callMethod(pref, "setKey", key)
        XposedHelpers.callMethod(pref, "setTitle", title)
        XposedHelpers.callMethod(pref, "setSummary", summary)
        XposedHelpers.callMethod(pref, "setChecked", checked)

        val listenerClass = XposedHelpers.findClass(
            "androidx.preference.Preference\$OnPreferenceChangeListener",
            lpparam.classLoader,
        )
        val proxy = java.lang.reflect.Proxy.newProxyInstance(
            lpparam.classLoader,
            arrayOf(listenerClass),
        ) { _, _, args ->
            val newValue = args!![1] as Boolean
            persist(context, newValue)
            XposedBridge.log("OtgKeepalive: $key -> $newValue")
            true
        }
        XposedHelpers.callMethod(pref, "setOnPreferenceChangeListener", proxy)
        XposedHelpers.callMethod(screen, "addPreference", pref)
    }

    private fun refreshChecked(fragment: Any, screen: Any) {
        try {
            val context = XposedHelpers.callMethod(screen, "getContext") as Context
            (XposedHelpers.callMethod(screen, "findPreference", OUR_KEY))?.let {
                XposedHelpers.callMethod(it, "setChecked", OtgHelper.isKeepaliveEnabled(context))
            }
            (XposedHelpers.callMethod(screen, "findPreference", ONBOOT_KEY))?.let {
                XposedHelpers.callMethod(it, "setChecked", OtgHelper.isOnbootEnabled(context))
            }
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
