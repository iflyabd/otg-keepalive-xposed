package dev.iflyabd.otgkeepalive

import android.content.Context
import android.content.Intent
import android.provider.Settings
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * PixelOS 17 (AOSP) / LineageOS 23 integration for OPlus devices.
 *
 * PixelOS ships OplusParts (org.lineageos.settings) with a Force OTG switch
 * and QS tile that write /sys/class/oplus_chg/usb/otg_switch. Hook it so the
 * module's "Keep OTG on" toggle keeps OTG forced on, survives boot, and
 * cannot be turned off by the stock Force OTG tile while keepalive is on.
 */
object OtgPixelOsHook {
    private const val FORCE_OTG_UTILS = "org.lineageos.settings.otg.ForceOtgUtils"
    private const val BOOT_RECEIVER = "org.lineageos.settings.BootCompletedReceiver"

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cl = lpparam.classLoader
        hookSetForceOtgEnabled(cl)
        hookRestoreForceOtg(cl)
        hookBootReceiver(cl)
    }

    private fun hookSetForceOtgEnabled(cl: ClassLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                FORCE_OTG_UTILS, cl, "setForceOtgEnabled",
                Context::class.java, Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val ctx = param.args.getOrNull(0) as? Context ?: return
                        val enabled = param.args.getOrNull(1) as? Boolean ?: return
                        if (!enabled && OtgHelper.isKeepaliveEnabled(ctx)) {
                            param.setResult(true)
                            OtgHelper.writeOtgSwitch(true)
                            XposedBridge.log(
                                "OtgKeepalive: blocked Force OTG off (Keep OTG on)",
                            )
                        }
                    }
                },
            )
            XposedBridge.log("OtgKeepalive: hooked ForceOtgUtils.setForceOtgEnabled")
        } catch (t: Throwable) {
            XposedBridge.log("OtgKeepalive: setForceOtgEnabled hook failed: $t")
        }
    }

    private fun hookRestoreForceOtg(cl: ClassLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                FORCE_OTG_UTILS, cl, "restoreForceOtg", Context::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val ctx = param.args.getOrNull(0) as? Context ?: return
                        applyBootKeepalive(ctx, "restoreForceOtg")
                    }
                },
            )
            XposedBridge.log("OtgKeepalive: hooked ForceOtgUtils.restoreForceOtg")
        } catch (t: Throwable) {
            XposedBridge.log("OtgKeepalive: restoreForceOtg hook failed: $t")
        }
    }

    private fun hookBootReceiver(cl: ClassLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                BOOT_RECEIVER, cl, "onReceive",
                Context::class.java, Intent::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val ctx = param.args.getOrNull(0) as? Context ?: return
                        applyBootKeepalive(ctx, "BootCompletedReceiver")
                    }
                },
            )
            XposedBridge.log("OtgKeepalive: hooked BootCompletedReceiver.onReceive")
        } catch (t: Throwable) {
            XposedBridge.log("OtgKeepalive: BootCompletedReceiver hook failed: $t")
        }
    }

    private fun applyBootKeepalive(ctx: Context, source: String) {
        val keepalive = OtgHelper.isKeepaliveEnabled(ctx)
        val onboot = OtgHelper.isOnbootEnabled(ctx)
        if (!keepalive && !onboot) return

        if (onboot && !keepalive) {
            try {
                Settings.Global.putInt(ctx.contentResolver, OtgHelper.KEY_KEEPALIVE, 1)
            } catch (t: Throwable) {
                XposedBridge.log("OtgKeepalive: boot keepalive persist failed: $t")
            }
        }

        if (OtgHelper.readOtgSwitch() == "1") {
            XposedBridge.log(
                "OtgKeepalive: boot($source) OTG already on (keepalive=$keepalive onboot=$onboot)",
            )
        } else {
            val ok = OtgHelper.writeOtgSwitch(true)
            XposedBridge.log(
                "OtgKeepalive: boot($source) force OTG on ok=$ok (keepalive=$keepalive onboot=$onboot)",
            )
        }

        try {
            val sp = XposedHelpers.findClass("android.os.SystemProperties", ctx.classLoader)
            XposedHelpers.callStaticMethod(sp, "set", "persist.sys.oplus.otg_support", "1")
        } catch (_: Throwable) {
        }
    }
}
