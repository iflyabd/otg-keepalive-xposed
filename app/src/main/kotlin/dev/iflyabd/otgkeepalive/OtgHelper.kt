package dev.iflyabd.otgkeepalive

import android.content.Context
import android.provider.Settings
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.io.FileOutputStream

/** Reads the module toggle from Settings.Global so every hooked process sees the same value. */
object OtgHelper {
    const val KEY_KEEPALIVE = "otg_keepalive_disable_auto_close"
    const val KEY_ONBOOT = "otg_keepalive_onboot"

    /**
     * OPlus/PixelOS force-OTG node. PixelOS 17 (OplusParts) writes this node
     * from the Force OTG QS tile / Settings switch on system_app.
     */
    const val OTG_SWITCH_NODE = "/sys/class/oplus_chg/usb/otg_switch"

    fun isKeepaliveEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, KEY_KEEPALIVE, 0) == 1
        } catch (_: Throwable) {
            false
        }
    }

    fun setKeepaliveEnabled(context: Context, enabled: Boolean) {
        Settings.Global.putInt(context.contentResolver, KEY_KEEPALIVE, if (enabled) 1 else 0)
    }

    fun isOnbootEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, KEY_ONBOOT, 0) == 1
        } catch (_: Throwable) {
            false
        }
    }

    fun setOnbootEnabled(context: Context, enabled: Boolean) {
        Settings.Global.putInt(context.contentResolver, KEY_ONBOOT, if (enabled) 1 else 0)
    }

    fun isOplusOtgNodeSupported(): Boolean {
        return try {
            val node = File(OTG_SWITCH_NODE)
            node.exists() && node.canRead()
        } catch (_: Throwable) {
            false
        }
    }

    fun readOtgSwitch(): String? {
        return try {
            File(OTG_SWITCH_NODE).readText().trim()
        } catch (_: Throwable) {
            null
        }
    }

    fun writeOtgSwitch(enabled: Boolean): Boolean {
        return try {
            val node = File(OTG_SWITCH_NODE)
            if (!node.exists()) {
                XposedBridge.log("OtgKeepalive: OTG node not present: $OTG_SWITCH_NODE")
                return false
            }
            val value = if (enabled) "1" else "0"
            FileOutputStream(node, false).use { it.write(value.toByteArray()) }
            XposedBridge.log("OtgKeepalive: wrote $OTG_SWITCH_NODE -> $value")
            true
        } catch (t: Throwable) {
            XposedBridge.log("OtgKeepalive: failed to write $OTG_SWITCH_NODE: $t")
            false
        }
    }

    /** Used by the AOSP/PixelOS Settings UI path. No-op if the OPlus node is absent. */
    fun syncAospOtgNode(enabled: Boolean) {
        if (isOplusOtgNodeSupported()) {
            writeOtgSwitch(enabled)
        }
    }
}
