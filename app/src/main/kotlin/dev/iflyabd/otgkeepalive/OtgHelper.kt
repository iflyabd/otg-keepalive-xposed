package dev.iflyabd.otgkeepalive

import android.content.Context
import android.provider.Settings

/** Reads the module toggle from Settings.Global so every hooked process sees the same value. */
object OtgHelper {
    const val KEY_KEEPALIVE = "otg_keepalive_disable_auto_close"
    const val KEY_ONBOOT = "otg_keepalive_onboot"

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
}
