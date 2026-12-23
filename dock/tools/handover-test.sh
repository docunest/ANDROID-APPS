#!/bin/bash
# The move from the old Dock to Car home's own background part, on an Android 10 emulator (.github/workflows/dock-handover.yml):
# old Dock works → new Dock → Car home takes over with Dock's data → Car home gone: Dock works again → Car home back → restart.
#   handover-test.sh <old dock.apk> <new dock.apk> <car home.apk (x86_64)>
set -uo pipefail
OLD=$1 NEW=$2 HOME_APK=$3; D=com.docunest.dock; H=com.docunest.dock.home; fails=0
# Nothing may hang: every adb call has a limit.
adb() { command timeout ${LIMIT:-40} adb "$@"; }
say() { echo "[$(date +%T)] $*"; }
sh_() { adb shell "$@" | tr -d '\r'; }
core() { sh_ content call --uri content://$H.core --method "$@" 2>&1; }
dock() { sh_ content call --uri content://$D.homelink --method "$@" 2>&1; }
check() { if [ "$2" = 0 ]; then say "✓ $1"; else say "✗ $1"; fails=$((fails+1)); fi; }
until_() { local t=$1; shift; local t0=$SECONDS; while [ $((SECONDS-t0)) -lt "$t" ]; do if "$@" >/dev/null 2>&1; then echo "  (after ~$((SECONDS-t0)) s)"; return 0; fi; sleep 1; done; return 1; }
core_up() { core ping | grep -q "started=true"; }
dock_works() { dock standby | grep -q "standby=false"; }
dock_still() { dock standby | grep -q "standby=true"; }
root() { adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; }
grants() { for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION; do sh_ pm grant $1 android.permission.$p; done; sh_ appops set $1 SYSTEM_ALERT_WINDOW allow; }

# The apps' root is the unit's own adb on 127.0.0.1:5555. An emulator's adbd has no such port: fake-adbd.py stands in for it.
python3 "$(dirname "$0")/fake-adbd.py" 6555 & FAKE=$!; trap 'kill $FAKE' EXIT
port() { adb reverse tcp:5555 tcp:6555 >/dev/null; }
# Never the owner's real server (the car's places, taste, logs, remote commands), nor GitHub's releases.
offline() { sh_ "iptables -I OUTPUT ! -o lo -p tcp --dport 443 -j REJECT; ip6tables -I OUTPUT ! -o lo -p tcp --dport 443 -j REJECT"; }
root; adb logcat -G 8M; port; offline
sh_ iptables -S OUTPUT | grep -q "dport 443" || { echo "can't cut the emulator off: stopping"; exit 1; }
adb reverse --list | grep -q 5555; check "a debugging port like the car's" $?
LIMIT=120 adb install -r "$OLD" >/dev/null; grants $D; sh_ am start -n $D/.DockActivity >/dev/null; sleep 25
sh_ am force-stop $D
sh_ "sed -i 's#</map>#<string name=\"marker\">from-dock</string></map>#' /data/data/$D/shared_prefs/dock.xml; echo hello > /data/data/$D/files/marker.txt"
LIMIT=120 adb install -r "$NEW" >/dev/null; sh_ am start -n $D/.DockActivity >/dev/null
until_ 60 dock_works; check "new Dock works while Car home isn't there" $?
until_ 60 sh -c "timeout 20 adb shell content call --uri content://$D.homelink --method status | grep -q 'rootVia=adb (root)'"; check "Dock has root" $?

LIMIT=120 adb install -r "$HOME_APK" | tail -1; grants $H; sh_ am start -n $H/.HomeActivity >/dev/null
until_ 120 core_up; check "Car home's background part took over" $?
until_ 30 dock_still; check "Dock is on standby" $?
sh_ grep -c from-dock /data/data/$H/shared_prefs/core_dock.xml | grep -q '^1'; check "Dock's settings came along" $?
sh_ cat /data/data/$H/files/core/marker.txt | grep -q hello; check "Dock's files came along" $?
[ "$(sh_ sha1sum /data/data/$D/files/adb/adbkey | cut -c1-40)" = "$(sh_ sha1sum /data/data/$H/files/core/adb/adbkey | cut -c1-40)" ]; check "the same root key" $?
until_ 60 sh -c "timeout 20 adb shell content call --uri content://$H.core --method status | grep -q 'rootVia=adb (root)'"; check "Car home has root of its own" $?
core root --arg "'am stack list'" | grep -q "ok=true"; check "a root command" $?
core root --arg "'reboot'" | grep -q "ok=false"; check "a command that isn't on the list is refused" $?
for m in status trip places gps wifi tasks cpu ownApps packs api frozen carRead; do core $m | grep -q "Bundle\["; check "answers: $m" $?; done
sleep 15; adb exec-out screencap -p > handover-home.png
[ "$(sh_ dumpsys activity services $D/.DockService | grep -c 'ServiceRecord{')" -le 1 ]; check "Dock has one quiet service" $?

home_front() { adb shell dumpsys activity activities | grep mResumedActivity | grep -q "$H/"; }
until_ 60 sh -c "timeout 20 adb shell dumpsys package $H | grep -q 'READ_LOGS: granted=true'"; sh_ am force-stop $H; sh_ am start -n $H/.HomeActivity >/dev/null; until_ 60 core_up; sleep 20 # the log permission counts from a start
sh_ am start -a android.settings.SETTINGS >/dev/null; sleep 4; ! home_front; check "another app is in front" $?
sh_ "log -p i -t KswMcuListener 'cmdType:A1 - data:17-08-01'"; until_ 8 home_front; check "the car's home button brings Car home to the front" $?
sh_ pm enable $H/$H.Launcher >/dev/null; sh_ cmd package set-home-activity $H/$H.Launcher >/dev/null; sleep 3
sh_ am start -a android.settings.SETTINGS >/dev/null; sleep 4; sh_ input keyevent 3; until_ 8 home_front; check "the Home key too" $?

LIMIT=120 adb install -r "$HOME_APK" >/dev/null; until_ 60 core_up; check "back after an update of Car home" $?
dock_still; check "Dock kept still during the update" $?

sh_ pm disable-user --user 0 $H >/dev/null; sleep 60; dock standby; dock_still; check "Car home gone for 1 min: Dock waits" $?
until_ 200 dock_works; R=$?; check "gone for 3 min: Dock works again" $R
[ $R = 0 ] || { dock standby; sh_ dumpsys activity services $D | head -30; adb logcat -d | grep -E "docunest.dock/|DockStandby|Start proc.*docunest|Killing.*docunest" | tail -40; }
sh_ pm enable $H >/dev/null; sh_ am start -n $H/.HomeActivity >/dev/null
until_ 120 core_up; check "Car home is back and works" $?; until_ 30 dock_still; check "Dock stepped back" $?

sleep 20; sh_ sync # Android writes "enabled again" to disk up to 10 s later; `adb reboot` doesn't wait for it
adb reboot; sleep 10; LIMIT=180 adb wait-for-device; until_ 240 sh -c "timeout 20 adb shell getprop sys.boot_completed | grep -q 1"; root; offline; port
sh_ pm list packages -d | grep -q "$H$"; [ $? != 0 ]; check "Car home is still switched on" $?
until_ 120 core_up; check "after a restart of the unit: Car home works by itself" $?; dock_still; check "and Dock is on standby" $?
until_ 90 sh -c "timeout 20 adb shell dumpsys activity activities | grep mResumedActivity | grep -q $H"; check "Car home is on the screen after the restart" $?
sleep 5; adb logcat -b crash -d > crash.txt; grep -E "docunest|FATAL" crash.txt | head -20; ! grep -q "Process: com.docunest" crash.txt; check "no crashes since the restart" $?
adb logcat -d | grep -E "CarHome |E AndroidRuntime|home button|Start proc.*docunest" | tail -80 > carhome.txt
echo; [ $fails = 0 ] && echo "ALL GOOD" || echo "$fails FAILED"; exit $((fails>0))
