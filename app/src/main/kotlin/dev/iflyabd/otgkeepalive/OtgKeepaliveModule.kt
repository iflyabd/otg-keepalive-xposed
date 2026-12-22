package dev.iflyabd.otgkeepalive

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

class OtgKeepaliveModule : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        XposedBridge.log("OtgKeepalive: ${lpparam.packageName} / ${lpparam.processName}")
        when (lpparam.packageName) {
            "com.android.settings" -> {
                OtgSettingsHook.init(lpparam)
                OtgFrameworkHook.init(lpparam)
            }
            "com.android.systemui", "android" -> {
                OtgFrameworkHook.init(lpparam)
            }
            "org.lineageos.settings" -> {
                OtgPixelOsHook.init(lpparam)
            }
        }
    }
}
