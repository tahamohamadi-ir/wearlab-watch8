#!/usr/bin/env bash
# M0 display-off experiment, driven from the PC.   usage: tools/m0.sh <watch ip:port> backup|start|result
set -euo pipefail
export MSYS_NO_PATHCONV=1
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"; D=$1; P=com.wearlab.watch; OUT="${WEARLAB_OUT:-D:/Project}/watch_backup"
HERE=$(cygpath -m "$(cd "$(dirname "$0")" && pwd)")
"$ADB" connect "$D" >/dev/null
pull() { mkdir -p "$(cygpath -u "$OUT")"; "$ADB" -s "$D" exec-out run-as $P tar cf - files/sessions > "$OUT/sessions.tar"
  (cd "$(cygpath -u "$OUT")" && tar xf sessions.tar); python "$HERE/../analysis/preprocessing/verify_transfer.py" "$OUT/files/sessions"; }
case $2 in
  backup) pull ;;  # before the one-time uninstall that switches to the stable signing key
  start) "$ADB" -s "$D" shell rm -f /sdcard/screenoff_done; "$ADB" -s "$D" push "$HERE/screenoff_test_on_watch.sh" /sdcard/ >/dev/null
         "$ADB" -s "$D" shell "nohup sh /sdcard/screenoff_test_on_watch.sh ${3:-10} >/dev/null 2>&1 &"; echo started ;;
  result) "$ADB" -s "$D" shell ls /sdcard/screenoff_done; pull || true; python "$HERE/../analysis/preprocessing/screenoff_report.py" "$OUT"/files/sessions/*SCROFF* ;;
esac
