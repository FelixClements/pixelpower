# Pixel Power

A Pixel-style (Android 16) power menu for ColorOS phones, without root.

Pixel Power renders a Material You 2×2 power menu overlay with live frosted-glass blur and spring press morphing, and automatically intercepts and replaces ColorOS's full-screen slide-to-power-off dialog when enabled.

> Unofficial hobby project. Not affiliated with Google, OPPO, OnePlus or realme.
> Developed and tested on a realme 14 5G (RMX5070) running ColorOS 16 / Android 16 with a locked bootloader.
> Other ColorOS / Android 15+ devices may work but are untested.

## Screenshots

| Light theme | Dark theme | Confirm tap | Safe mode |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/light-menu.png" width="200" alt="Power menu in light theme"> | <img src="docs/screenshots/dark-menu.png" width="200" alt="Power menu in dark theme"> | <img src="docs/screenshots/confirm-armed.png" width="200" alt="Second-tap confirmation"> | <img src="docs/screenshots/safe-mode-confirm.png" width="200" alt="Reboot to safe mode dialog"> |

## Features

- **Android 16 Pixel look:** centered Material You rounded card (`28dp` corners) with a 2×2 grid of `96dp` circular buttons (**Emergency**, **Lockdown**, **Power off**, **Restart**), live frosted-glass background blur (`28dp`), light & dark dynamic wallpaper colours, and Material 3 Expressive spring press morphing (`circle -> squircle`). Adapts cleanly to landscape (1×4 row) and lock screen (hides Lockdown when already locked).
- **Actions:**
  - **Emergency:** launches the system Emergency Dialer (`TelecomManager.createLaunchEmergencyDialerIntent`, opening Google Personal Safety on ColorOS 16) without placing a call.
  - **Lockdown:** requires strong authentication via Shizuku (`ILockSettings.requireStrongAuth(STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN)` / `cmd lock_settings`) to disable biometrics and hide lock-screen notifications, then locks immediately (`IWindowManager.lockNow` with `GLOBAL_ACTION_LOCK_SCREEN` fallback).
  - **Power off:** shuts down via Shizuku (`IPowerManager.shutdown` / `svc power shutdown`).
  - **Restart:** restarts via Shizuku (`IPowerManager.reboot` / `svc power reboot`).
  - **Safe mode:** long-press **Power off** or **Restart** for a Material You "Reboot to safe mode" confirmation (`IPowerManager.rebootSafeMode`).
- **Optional second-tap confirmation:** off by default to match Pixel; enable **Confirm before Power off / Restart** in the app so the first tap arms the button (`Tap again`) for 3.5 seconds before running.
- **Dry-run mode:** toggle **Dry-run mode** to log commands (`Log.i("PixelPower", "DRY_RUN: ...")`) and display a pill banner instead of running destructive power/lockdown actions.
- **0ms Digital Assistant long-press Power trigger:** registers a lightweight `VoiceInteractionService` (`PowerAssistService` / `PowerAssistSessionService`). When enabled via **Long-press Power via Digital Assistant (0ms ColorOS)** in the app, holding the physical power button invokes Pixel Power directly — ColorOS's slide-to-power-off screen never opens at all (0ms flash, including on the lock screen). Long-press Home still forwards to Google Assistant / Gemini.
- **ColorOS replacement & fail-safe:** detects `OplusGlobalActionsDialog$ActionsDialog` via accessibility events (e.g. on **Power + Volume Up** or when using ColorOS's Power menu setting), dismisses it immediately via `ACTION_CLOSE_SYSTEM_DIALOGS(reason="dream")` (`completeDismiss()` fast path, skipping ColorOS's ~140ms fade-out), and opens Pixel Power. Nothing in ColorOS is disabled or modified — turn off the switches or stop the app and ColorOS's native power screen works again immediately.

## Triggers & External Integration

1. **Exported Intent (for Pixel Shade footer button, shortcuts, automation, or adb):**
   - Action: `app.pixelpower.SHOW`
   - Component: `app.pixelpower/.ShowPowerMenuActivity`
   - Optional boolean extra: `dry_run` (`true` forces dry-run mode for that session)

   ```sh
   adb shell am start -a app.pixelpower.SHOW
   # Dry-run preview:
   adb shell am start -a app.pixelpower.SHOW --ez dry_run true
   ```

   From another Android app (e.g. Pixel Shade's power button):

   ```java
   startActivity(new Intent("app.pixelpower.SHOW").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   ```

2. **Hardware buttons:**
   - **Long-press Power (0ms, recommended):** enable **Long-press Power via Digital Assistant (0ms ColorOS)** in the app (sets Pixel Power as the `ASSISTANT` role holder and switches ColorOS long-press Power to Voice Assistant so ColorOS's power screen never opens at all). Toggling it off restores your previous assistant automatically.
   - **Power + Volume Up (or ColorOS Power menu setting):** automatically intercepted and replaced by `PowerService` (also acts as the fail-safe if Pixel Power is stopped).
3. **Quick Settings tile:** add the **Power menu** tile (`PowerTileService`) in Quick Settings.
4. **Launcher shortcut:** long-press the **Pixel Power** app icon → **Power menu**.

## Install

1. Download `PixelPower-0.1.apk` from [Releases](https://github.com/FelixClements/pixelpower/releases) and install it.
2. Follow [Setup](#setup) below.

## Requirements

- Android 15+ (`minSdk 35`, `targetSdk 36`).
- [Shizuku](https://github.com/RikkaApps/Shizuku) running (required for Power off, Restart, Safe mode, Lockdown, instant dismissal of ColorOS's dialog, and one-tap Digital Assistant setup).

## Build

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Requires JDK 17+ (tested with JDK 21) and Android SDK 36 (`sdk.dir` in `local.properties`).

To sign release builds, add `release.signing=/path/to/signing.properties` to `local.properties` (containing `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`) and run `./gradlew assembleRelease`. Without it, `assembleRelease` produces an unsigned APK.

## Setup

1. Ensure Shizuku is running.
2. Open **Pixel Power**, tap **Grant Shizuku access**, then **Finish setup with Shizuku** (appends `PowerService` to `enabled_accessibility_services` without disturbing existing services and whitelists battery optimization).
3. Keep **Replace ColorOS power menu** enabled (or turn it off anytime to revert immediately to ColorOS's menu).

## ADB Test Hooks (`DUMP` permission only)

```sh
adb shell am broadcast -a app.pixelpower.TEST_SHOW -n app.pixelpower/.TestReceiver --ez dry_run true
adb shell am broadcast -a app.pixelpower.TEST_HIDE -n app.pixelpower/.TestReceiver
adb shell am broadcast -a app.pixelpower.TEST_TRIGGER_COLOROS -n app.pixelpower/.TestReceiver
adb shell am broadcast -a app.pixelpower.TEST_SET_DRY_RUN -n app.pixelpower/.TestReceiver --ez on true
adb shell am broadcast -a app.pixelpower.TEST_SET_CONFIRM -n app.pixelpower/.TestReceiver --ez on true
adb shell am broadcast -a app.pixelpower.TEST_SET_ENABLED -n app.pixelpower/.TestReceiver --ez on true
```

## How to Turn Off

- **Temporarily:** open **Pixel Power** and toggle off **Long-press Power via Digital Assistant (0ms ColorOS)** (restores Google Assistant and Power menu) and/or **Replace ColorOS power menu**.
- **Completely:** disable **Pixel Power** in **Settings → Accessibility**, or uninstall `app.pixelpower`. Because ColorOS is never modified, the native power menu returns immediately.

## License

MIT, see [LICENSE](LICENSE).

## Credits

Layout dimensions, colours, and vector icons follow AOSP SystemUI (`GlobalActionsDialogLite`), © The Android Open Source Project, under the Apache License 2.0.
