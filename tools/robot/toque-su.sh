#!/system/bin/sh
# Written by Toque (tools/robot/setup-root.sh, or Toque itself when this file is missing or older):
# allows Toque in Magisk at every start, then opens Toque as soon as Android's home screen starts,
# without waiting for the boot-completed broadcast (it reaches Toque after about twenty other apps,
# some seconds after the stock app is on screen).
U=$(stat -c %u /data/data/app.toque 2>/dev/null)
[ -n "$U" ] || exit 0
# On a slow robot (Android 6), Magisk can still remove app permissions after this script has started,
# once the package manager is up; a root request of Toque then gets a prompt nobody sees, and its
# timeout is a refusal (#152, Locodice67). So the rule is written again every 5 s for 2 minutes, in
# the background. The uid is read again at every start: never one of an app installed since.
(
  n=0
  while [ $n -lt 25 ]; do
    magisk --sqlite "REPLACE INTO policies (uid,policy,until,logging,notification) VALUES($U,2,0,0,0)" >/dev/null 2>&1
    n=$((n + 1))
    [ $n -lt 25 ] && sleep 5
  done
) &
# ADB over Wi-Fi (#63): off after every restart, even if an earlier setup set persist.adb.tcp.port.
# Already off (the usual case): adbd is not restarted, a USB session is left alone.
S=$(getprop service.adb.tcp.port)
T=$(getprop persist.adb.tcp.port)
if { [ -n "$T" ] && [ "$T" != -1 ]; } || { [ -n "$S" ] && [ "$S" != -1 ]; }; then
  setprop persist.adb.tcp.port -1
  setprop service.adb.tcp.port -1
  stop adbd
  start adbd
fi
P=/data/data/app.toque/shared_prefs/toque.xml
# Toque's setting "open at start" switched off: leave the stock app alone.
grep -q 'name="bootLaunch" value="false"' $P 2>/dev/null && exit 0
V=$(sed -n 's/.*name="vendorPackage">\([^<]*\)<.*/\1/p' $P 2>/dev/null)
# Without a stock app set by hand: the one of the robot chosen in Toque (Smart or Connect).
R=$(sed -n 's/.*name="robotId">\([^<]*\)<.*/\1/p' $P 2>/dev/null)
[ -n "$V" ] || { [ "$R" = mc-smart ] && V=com.tecpal.device.mc30; }
[ -n "$V" ] || V=de.silpion.mc2
# "[d]e.silpion.mc2": the pattern does not match the grep that carries it.
PAT="[$(echo "$V" | cut -c1)]$(echo "$V" | cut -c2-)"
(
  n=0
  while [ $n -lt 240 ]; do
    # Already booted: Toque's own receiver opens it.
    [ "$(getprop sys.boot_completed)" = 1 ] && exit 0
    ps | grep -q "$PAT" && break
    n=$((n + 1))
    sleep 0.5 2>/dev/null || sleep 1
  done
  [ $n -lt 240 ] && /system/bin/am start -n app.toque/.ui.MainActivity >/dev/null 2>&1
) &
