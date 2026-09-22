# OTG Keepalive (LSPosed)

LSPosed module that adds **1 toggle** — **Keep OTG on** — directly below the stock
OTG switch in Settings, to disable the 10-minute OTG auto-off on OnePlus/Oppo (OOS).

- Toggle OFF (default): stock behavior, OTG auto-closes after ~10 min idle.
- Toggle ON: blocks the OTG auto-close alarm (`otg_auto_close_after_ten_min`),
  forces the `isOtgAutoCloseAlarmDisable` kill-switch, and refuses
  `persist.sys.oplus.otg_support -> 0` writes in system_server.

Toggle is stored in `Settings.Global.otg_keepalive_disable_auto_close` so every
hooked process (Settings, SystemUI, system_server) reads the same value.

## Scope (LSPosed)

- `com.android.settings`
- `com.android.systemui`
- `android` (system_server)

## Build

Pushes to `main` build a debug APK via GitHub Actions (artifact
`otg-keepalive-debug-apk`). Tags `v*` create a GitHub release with the APK.

## Test

1. Enable module in LSPosed for Settings + SystemUI + System.
2. Reboot (ask before rebooting).
3. Settings search "OTG" -> enable OTG, then enable "Keep OTG on" below it.
4. Leave OTG idle 10+ min with nothing connected -> should stay on.
   Check LSPosed logs for `OtgKeepalive`.
