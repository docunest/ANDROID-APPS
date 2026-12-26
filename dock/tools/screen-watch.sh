#!/bin/bash
# After handover-test.sh: leaves Car home's screen alone for 4 minutes and says whether its process died, and in which WebView.
# With the workflow's "home_ref" this shows whether an older version does the same (2026-12-26: Chrome_InProcGp aborts on the emulator).
H=com.docunest.dock.home; L=""; died=0
sh_() { timeout 40 adb shell "$@" | tr -d '\r'; }
sh_ dumpsys package com.android.webview | grep -m1 versionName
sh_ am start -n $H/.HomeActivity >/dev/null
for i in $(seq 1 24); do P=$(sh_ pidof $H); [ "$P" = "$L" ] || echo "$((i*10)) s: screen process '${L}' → '${P}'"; [ -n "$L" ] && [ "$P" != "$L" ] && died=$((died+1)); L=$P; sleep 10; done
adb logcat -b crash -d | grep -E "Fatal signal|Abort message" | cut -c1-200
echo "SCREEN DIED $died times"
