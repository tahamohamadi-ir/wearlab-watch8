#!/usr/bin/env bash
# Backup of a device and the M0 display-off experiment, driven from the PC.
#   tools/m0.sh <watch ip:port> backup          everything the watch app stores: recordings AND everyday data
#   tools/m0.sh <phone ip:port> phone-backup    everything the phone app has received or stored
#   tools/m0.sh <watch ip:port> start|result    display-off experiment
# A backup is complete only when it ends with "BACKUP COMPLETE": every file was hashed on the device first and the copy on the
# PC has the same SHA-256. Stop recordings and all-day monitoring before it, so that no file changes meanwhile.
set -euo pipefail
export MSYS_NO_PATHCONV=1
ADB="${ADB:-$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe}"; D=$1; P=com.wearlab.watch; OUT="${WEARLAB_OUT:-D:/Project}/watch_backup"
HERE=$(cygpath -m "$(cd "$(dirname "$0")" && pwd)")
"$ADB" connect "$D" >/dev/null
LIST='find . -type f -exec sha256sum {} +'

copy() { # $1 = name   $2 = command that lists checksums   $3 = command that writes a tar to stdout
  B="$OUT/$1_$(date +%Y%m%d_%H%M%S)"; mkdir -p "$(cygpath -u "$B")/files"
  "$ADB" -s "$D" shell "$2" | tr -d '\r' > "$B/SHA256SUMS"
  local n; n=$(grep -cE '^[0-9a-f]{64} [ *]' "$B/SHA256SUMS" || true)
  if [ "$n" -eq 0 ] || [ "$n" -ne "$(wc -l < "$B/SHA256SUMS")" ]; then echo "BACKUP FAILED: could not list the files on the device:"; head -3 "$B/SHA256SUMS"; return 1; fi
  "$ADB" -s "$D" exec-out "$3" > "$B/files.tar"
  tar xf "$(cygpath -u "$B")/files.tar" -C "$(cygpath -u "$B")/files" || { echo "BACKUP FAILED: the archive is damaged"; return 1; }
  (cd "$(cygpath -u "$B")/files" && sha256sum --quiet -c ../SHA256SUMS) || { echo "BACKUP FAILED: the files above are missing or differ"; return 1; }
  echo "BACKUP COMPLETE: $n files, every checksum equal, in $B"
}
watch() { copy watch "run-as $P sh -c 'cd files && $LIST'" "run-as $P sh -c 'cd files && tar cf - .'"; }

case $2 in
  backup) watch; [ ! -d "$B/files/sessions" ] || python "$HERE/../analysis/preprocessing/verify_transfer.py" "$B/files/sessions" || echo "Note: a recording above does not match its own manifest. The copy equals the watch; look at it before deleting anything." ;;
  phone-backup) X=/sdcard/Android/data/$P/files; copy phone "cd $X && $LIST" "cd $X && tar cf - ." ;;
  start) "$ADB" -s "$D" shell rm -f /sdcard/screenoff_done; "$ADB" -s "$D" push "$HERE/screenoff_test_on_watch.sh" /sdcard/ >/dev/null
         "$ADB" -s "$D" shell "nohup sh /sdcard/screenoff_test_on_watch.sh ${3:-10} >/dev/null 2>&1 &"; echo started ;;
  result) "$ADB" -s "$D" shell ls /sdcard/screenoff_done; watch; python "$HERE/../analysis/preprocessing/screenoff_report.py" "$B"/files/sessions/*SCROFF* ;;
  *) echo "unknown command: $2"; exit 2 ;;
esac
