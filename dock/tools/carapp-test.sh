#!/bin/bash
# The Car app on the Android 10 emulator, right after handover-test.sh (Car home is installed and has root): the car's controller
# messages are written into the log as KSW does. Drive → GPS gone → the position goes on → GPS back → refuel → the car's clock.
set -uo pipefail
H=com.docunest.dock.home; fails=0
adb() { command timeout ${LIMIT:-40} adb "$@"; }
sh_() { adb shell "$@" | tr -d '\r'; }
core() { sh_ content call --uri content://$H.core --method "$@" 2>&1; }
check() { if [ "$2" = 0 ]; then echo "✓ $1"; else echo "✗ $1"; fails=$((fails+1)); fi; }
until_() { local t=$1; shift; local t0=$SECONDS; while [ $((SECONDS-t0)) -lt "$t" ]; do if "$@" >/dev/null 2>&1; then echo "  (after ~$((SECONDS-t0)) s)"; return 0; fi; sleep 1; done; return 1; }
python3 "$(dirname "$0")/fake-adbd.py" 6555 & FAKE=$!
adb reverse tcp:5555 tcp:6555 >/dev/null
sh_ iptables -S OUTPUT | grep -q "dport 443" || { echo "the emulator isn't cut off: stopping"; kill $FAKE; exit 1; }

# One message a second, by a loop on the device; speed, rpm and fuel come from a file.
car() { sh_ "echo '$(printf '%02X-%02X-%02X-%02X-%02X' "$1" $(($2/256)) $(($2%256)) 0 "$3")' > /data/local/tmp/car"; }
car 72 1800 20
LOOP=$(mktemp); cat > "$LOOP" <<'LOOPEND'
while true; do
  log -p i -t KswMcuListener "cmdType:A1 - data:19-02-00-00-40-00-32-00-$(cat /data/local/tmp/car)-00-82-00"
  log -p i -t KswMcuListener "cmdType:A1 - data:10-08-04"
  sleep 1
done
LOOPEND
adb push "$LOOP" /data/local/tmp/carloop.sh >/dev/null
adb shell 'nohup sh /data/local/tmp/carloop.sh >/dev/null 2>&1 &'
json() { core car --arg "${1:-live}"; } # `content` refuses an empty argument
pids() { echo "pids: system $(sh_ pidof system_server) · background part $(sh_ pidof $H:core) · screen $(sh_ pidof $H)"; }
in_log() { sh_ "cat /data/data/$H/files/core/debug/*" | grep -q "$1"; }
core_pid() { sh_ pidof $H:core; }
json_has() { json "${2:-live}" | grep -q "$1"; }
until_ 40 json_has '"live":true'; check "car messages are read" $?
json | grep -o '"speed":[0-9]*,"rpm":[0-9]*,"fuelL":[0-9]*'; json_has '"speed":72'; check "speed" $?

# North at 72 km/h (20 m/s): 80 s, long enough for the tank level too.
lat() { python3 -c "print(40 + $1*20/111195)"; }
for i in $(seq 1 80); do adb emu geo fix -4.0 "$(lat "$i")" 600 >/dev/null; sleep 1; done
gps() { sh_ dumpsys location | grep -m1 -E '^ *gps: Location\[gps'; }
echo "GPS: $(gps)"; json | grep -o '"gps":{[^}]*}'; json_has '"state":"REAL"'; check "good GPS: nothing is changed" $?
S=$(sh_ getprop | grep -oE 'init\.svc\.[a-z.]*gnss[^]]*' | sed 's/init.svc.//' | head -1); echo "GPS service: $S"
A=$(gps | grep -oE '[0-9]+\.[0-9]+,-?[0-9.]+' | head -1)
pids; P0=$(core_pid)
# The emulator repeats its last fix by itself, so its GPS service goes off. Android 10 waits for that service and restarted itself
# after about a minute without it (also when our backup was off); while it's away its location thread seems stuck and shows apps no
# position at all. So the service is back as soon as the backup has taken over (the real GPS stays paused then).
T0=$SECONDS; sh_ stop "$S"
until_ 12 json_has '"state":"TUNNEL"'; check "GPS gone at 72 km/h: position from speed" $?
sh_ start "$S"; echo "GPS service was off for $((SECONDS-T0)) s"
sleep 8; G=$(gps); [ -n "$G" ] || sh_ dumpsys location | grep -iE "Location\[|gps|mock|enabled" | head -40; B=$(echo "$G" | grep -oE '[0-9]+\.[0-9]+,-?[0-9.]+' | head -1); echo "$A → $B  $G"
echo "$G" | grep -q mock; check "Android gives apps our position" $?
python3 -c "
a,b=[list(map(float,x.split(','))) for x in ('$A','$B')]; m=(b[0]-a[0])*111195; print('moved north %.0f m, east %.0f m'%(m,(b[1]-a[1])*85180)); raise SystemExit(not(100<m<800 and abs(b[1]-a[1])*85180<60))"; check "it moved on in the driving direction" $?
until_ 20 in_log 'TUNNEL → LOOKING'; check "it lets the real GPS look" $?
ok=1; for i in $(seq 100 170); do adb emu geo fix -4.0 "$(lat "$i")" 600 >/dev/null; sleep 1; json_has '"state":"REAL"' && { ok=0; break; }; done; check "handed back to the real GPS" $ok
sleep 3; json_has '"state":"REAL"'; check "and it stays there" $?; pids
[ "$(core_pid)" = "$P0" ]; check "the background part ran on through it" $?
adb logcat -d | grep -E "am_proc_died|WATCHDOG KILLING|Fatal signal" | tail -8

for m in KSW BMW AUTO; do core carDo --arg "'{\"do\":\"source\",\"source\":\"$m\"}'" >/dev/null; sleep 2; json_has "\"source\":\"$m\",\"state\":\"REAL\""; check "GPS choice $m (no car GPS here: the unit's)" $?; done

car 0 0 45; sleep 3; json_has '"fuelL":45'; check "the values change" $?
until_ 60 json_has '"ask":{'; check "25 l more after a stop: asks" $?
json | grep -o '"ask":{[^}]*}'; ID=$(json | grep -o '"ask":{[^}]*}' | grep -oE '"id":[0-9]+' | cut -d: -f2)
core carDo --arg "'{\"do\":\"fill\",\"id\":$ID,\"price\":1.5,\"total\":36}'" | grep -q "ok=true"; check "price and total go in" $?
json_has '"litres":24' fuel; check "litres worked out" $?
sh_ "cat /data/data/$H/files/core/drives/*.log" > drive.log; wc -l < drive.log; [ "$(grep -c ",GPS," drive.log)" -gt 40 ] && grep -q ",A1,19-" drive.log; check "drive recorder: messages and positions" $?
sh_ "wc -l /data/data/$H/files/core/car/*.csv"; json_has '"speed":\[' "'chart 30'"; check "history and chart" $?
car 40 1500 45; sleep 3; core carDo --arg "'{\"do\":\"awake\"}'" | grep -q "ok=false"; check "awake check refused in D" $?

T=$(( $(date +%s) + 7200 )); TZ_=$(sh_ getprop persist.sys.timezone); X=$(TZ=${TZ_:-GMT} date -d "@$T" '+%y %m %d %H %M %S' | awk '{printf "%02X-%02X-%02X-%02X-%02X-%02X",$1,$2,$3,$4,$5,$6}')
sh_ "log -p i -t KswMcuListener 'cmdType:A1 - data:18-$X-01'"; sleep 6; N=$(sh_ date +%s); echo "unit's clock is $((N-T)) s from the car's (web or GPS time confirmed before: then it stays)"
adb logcat -d | grep -cE "car clock|car's clock" | sed 's/^/clock lines in the log: /'

adb logcat -d | grep -E "CARAPP|BACKUP|AndroidRuntime" | tail -60 > carapp.txt
sh_ "tail -c 200000 /data/data/$H/files/core/debug/* 2>/dev/null | grep -E 'CARAPP|BACKUP|car clock|car.s clock'" | tail -60 | tee -a carapp.txt
echo "--- crashes in Java"; adb logcat -b crash -d | grep -A25 "FATAL EXCEPTION" | cut -c1-240 | head -70; sh_ "grep -h ' CRASH ' /data/data/$H/files/core/debug/*" | tail -40
echo "--- native crashes of Car home"; adb logcat -b crash -d | grep -A40 ">>> $H" | grep -E "Abort message|name:|#[0-9]" | cut -c1-220 | head -40
adb logcat -d | grep -E " (E|F|W) .*(chromium|cr_|EGL|GLES|emuglGL|OpenGLRenderer|Gralloc)" | grep -v "CONSOLE" | tail -25 | cut -c1-220; echo ---
adb logcat -b crash -d | grep -q "Process: $H"; [ $? != 0 ]; check "no crashes" $?
kill $FAKE
echo; [ $fails = 0 ] && echo "CAR APP GOOD" || echo "$fails FAILED"; exit $((fails>0))
