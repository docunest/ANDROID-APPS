#!/bin/bash
# Try Dock on this Mac: a 1920×720 Android 11 emulator ("DockHeadUnit", same screen as the
# head unit, old WebView 83 like the car). Starts it if needed, installs the newest Dock
# release (or a given APK), grants what the car grants with root, opens the dock window.
#   dock/tools/emulator.sh              newest GitHub release
#   dock/tools/emulator.sh my.apk       a local build
# One-time setup (done 2026-12-20): sdkmanager "emulator" "system-images;android-30;google_apis;arm64-v8a"
# (Google services: Waze won't sign in without them, error 101; still rootable over adb),
# avdmanager create avd -n DockHeadUnit, then 1920×720 / 160 dpi in ~/.android/avd/DockHeadUnit.avd/config.ini.
set -euo pipefail
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$SDK/platform-tools/adb"
PKG=com.docunest.dock

if ! "$ADB" devices | grep -q '^emulator-'; then
  echo "Starting the DockHeadUnit emulator…"
  nohup "$SDK/emulator/emulator" -avd DockHeadUnit -no-boot-anim -no-snapshot-save -gpu host >/dev/null 2>&1 &
fi
"$ADB" wait-for-device
until [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
"$ADB" root >/dev/null 2>&1 || true
"$ADB" wait-for-device

APK="${1:-}"
if [ -z "$APK" ]; then
  tmp=$(mktemp -d)
  echo "Downloading the newest Dock release…"
  tag=$(gh release list -R docunest/ANDROID-APPS --limit 30 --json tagName --jq '[.[].tagName | select(startswith("dock-v"))][0]')
  gh release download "$tag" -R docunest/ANDROID-APPS -p dock.apk -D "$tmp"
  APK="$tmp/dock.apk"
fi
"$ADB" install -r -d "$APK" >/dev/null

# What the car's "Grant all with root" does.
"$ADB" shell appops set $PKG SYSTEM_ALERT_WINDOW allow
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do
  "$ADB" shell pm grant $PKG android.permission.$p 2>/dev/null || true
done
"$ADB" shell dumpsys deviceidle whitelist +$PKG >/dev/null
"$ADB" emu geo fix -9.14 38.72 >/dev/null 2>&1 || true   # Lisbon; change with: adb emu geo fix <lng> <lat>

# Waze (no Play Store here): the newest Waze APK in ~/Downloads, only if signed with Waze's own key.
WAZE_CERT=03637f6c5d8f604e6fdb79a6ffbfa578de4e318f8da22fc6106665247f8807d7
if ! "$ADB" shell pm path com.waze >/dev/null 2>&1; then
  BT=$(ls -d "$SDK"/build-tools/* | tail -1)
  waze=$(ls -t "$HOME"/Downloads/*[Ww]aze*.apk 2>/dev/null | head -1 || true)
  if [ -n "$waze" ] && "$BT/apksigner" verify --print-certs "$waze" 2>/dev/null | grep -q "SHA-256 digest: $WAZE_CERT"; then
    echo "Installing Waze from $(basename "$waze")…"
    "$ADB" install -r "$waze" >/dev/null
    for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION RECORD_AUDIO POST_NOTIFICATIONS; do
      "$ADB" shell pm grant com.waze android.permission.$p 2>/dev/null || true
    done
  else
    echo "No Waze-signed APK in ~/Downloads: Waze not installed."
  fi
fi

"$ADB" shell am start -n $PKG/.DockActivity >/dev/null
echo "Dock $("$ADB" shell dumpsys package $PKG | grep -m1 versionName | tr -d ' ') is open in the emulator."
