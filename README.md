# OTG Keepalive (LSPosed)

LSPosed module that adds **2 toggles**:

1. **Keep OTG on** — disables OTG auto-off and keeps OTG forced on.
2. **Turn on OTG at boot** — automatically enables OTG after every reboot.

## Android 17 AOSP / PixelOS

Works on Android 17 (API 37) AOSP/PixelOS with OPlus hardware:

- Injects **OTG Keepalive** toggles into **Settings → Connected devices → USB
  preferences** (`com.android.settings.connecteddevice.usb.UsbDetailsFragment`)
  or open it from Settings search with "USB preferences".
- **Keep OTG on** forces `/sys/class/oplus_chg/usb/otg_switch` to `1` (the same
  node PixelOS 17 OplusParts uses for Force OTG) and blocks OplusParts's Force
  OTG tile/switch from turning it off while enabled.
- **Turn on OTG at boot** restores the forced OTG node on `BOOT_COMPLETED`
  (also keeps the previous OOS `persist.sys.oplus.otg_support` behavior).
- Toggle values are shared via `Settings.Global`:
  `otg_keepalive_disable_auto_close` and `otg_keepalive_onboot`.

## OnePlus/Oppo OOS (legacy)

- Injects **Keep OTG on** + **Turn on OTG at boot** directly below the stock
  OTG switch in Settings (keys `otg_connection` / `otg_connection_opened`).
- **Keep OTG on** blocks the OTG auto-close alarm
  (`otg_auto_close_after_ten_min`), forces the `isOtgAutoCloseAlarmDisable`
  kill-switch, and refuses `persist.sys.oplus.otg_support -> 0` writes in
  system_server.

## Scope (LSPosed)

- `com.android.settings`
- `com.android.systemui`
- `android` (system_server)
- `org.lineageos.settings` (PixelOS OplusParts Force OTG bridge)

## Build

Pushes to `main` build a debug APK via GitHub Actions (artifact
`otg-keepalive-debug-apk`). Tags `v*` create a GitHub release with the APK.

## Test

1. Enable module in LSPosed for Settings + SystemUI + System + OplusParts.
2. Reboot (ask before rebooting).
3. Android 17 AOSP/PixelOS: Settings search "USB preferences" (or Connected
   devices → USB preferences) → enable **Keep OTG on** and/or **Turn on OTG at
   boot**. Verify `cat /sys/class/oplus_chg/usb/otg_switch` is `1` when Keep OTG
   on is enabled.
4. Legacy OOS: Settings search "OTG" → enable **Keep OTG on** below the stock
   OTG switch.
5. Check LSPosed logs for `OtgKeepalive`.
