# Runs ON THE WATCH (survives Wi-Fi debugging drops): 2x2 test of display-off delivery, 10 min per condition, ~44 min.
# Order is counterbalanced for flush so that a slow drift is not mistaken for a flush effect.
P=com.wearlab.watch; BG="android.permission.BODY_SENSORS_BACKGROUND android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
MIN=${1:-10}
run() { # $1 = grant|revoke   $2 = flush seconds
  for x in $BG; do pm $1 $P $x 2>/dev/null; done
  am force-stop $P; sleep 3
  input keyevent KEYCODE_WAKEUP; sleep 1
  am start -n $P/.MainActivity --es start_session SCREENOFF_TEST --ei minutes $MIN --ei flush $2
  sleep 12; input keyevent KEYCODE_SLEEP
  sleep $((MIN * 60 + 25))
}
run revoke 0; run revoke 30; run grant 30; run grant 0
for x in $BG; do pm grant $P $x 2>/dev/null; done
echo finished > /sdcard/screenoff_done
