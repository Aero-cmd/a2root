#!/system/bin/sh
# A2ROOT Game Shield. Runs as root from /data/local/tmp/.a2root/shield.
# Hides root from Meta App Safety with Frida. It does not touch any game file.
STAGE=/data/local/tmp/.a2root/shield
BASE=/data/local/tmp/.a2root
ON="$BASE/shield.on"
STATUS="$BASE/shield.status"
PIDFILE="$BASE/shield.watch.pid"
LOG="$BASE/shield.log"
OUT="$BASE/shield.out"
APPSAFETY=com.oculus.appsafety
INJ="$STAGE/frida_injector"
JS="$STAGE/rootbypass.js"
LAST_PID=""

log() {
  printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >> "$LOG" 2>/dev/null
}

rb_pid() {
  _rp=$(pidof "$APPSAFETY" 2>/dev/null | tr ' ' '\n' | sed -n '1p' | tr -d '\r')
  if [ -n "$_rp" ]; then printf '%s\n' "$_rp"; return 0; fi
  for _rd in /proc/[0-9]*; do
    [ -r "$_rd/cmdline" ] || continue
    _rc=$(tr '\0' '\n' < "$_rd/cmdline" 2>/dev/null | sed -n '1p')
    if [ "$_rc" = "$APPSAFETY" ]; then printf '%s\n' "${_rd#/proc/}"; return 0; fi
  done
  return 1
}

rb_start() {
  _rsa=""
  if command -v cmd >/dev/null 2>&1; then
    _rsa=$(cmd package resolve-activity --brief "$APPSAFETY" 2>/dev/null | grep '/' | tail -n 1 | tr -d '\r')
  fi
  if [ -n "$_rsa" ] && command -v am >/dev/null 2>&1; then
    am start -n "$_rsa" >/dev/null 2>&1
  fi
  if command -v monkey >/dev/null 2>&1; then
    monkey -p "$APPSAFETY" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  fi
  if command -v am >/dev/null 2>&1; then
    am broadcast -a android.intent.action.BOOT_COMPLETED -p "$APPSAFETY" >/dev/null 2>&1
  fi
  return 0
}

inject_once() {
  [ -f "$ON" ] || return 0
  if [ ! -x "$INJ" ] || [ ! -f "$JS" ]; then
    echo "error · shield engine missing" > "$STATUS"
    return 1
  fi
  _p=$(rb_pid 2>/dev/null) || _p=""
  if [ -z "$_p" ]; then
    log "App Safety is not running; starting it"
    rb_start
    _w=0
    while [ $_w -lt 6 ]; do
      sleep 1
      _w=$((_w + 1))
      _p=$(rb_pid 2>/dev/null) || _p=""
      [ -n "$_p" ] && break
    done
  fi
  if [ -z "$_p" ]; then
    echo "waiting · App Safety is not running" > "$STATUS"
    LAST_PID=""
    return 1
  fi
  if [ -n "$LAST_PID" ] && [ "$_p" = "$LAST_PID" ] && [ -f "$STATUS" ] && grep -q '^active' "$STATUS" 2>/dev/null; then
    return 0
  fi
  echo "busy · injecting App Safety (PID $_p)" > "$STATUS"
  rm -f "$OUT" 2>/dev/null
  "$INJ" -p "$_p" -s "$JS" -R qjs -e > "$OUT" 2>&1
  _rc=$?
  _hooks=0
  if [ $_rc -eq 0 ] && grep -q 'all hooks active' "$OUT" 2>/dev/null; then
    _hooks=1
  fi
  if [ $_hooks -eq 1 ]; then
    LAST_PID="$_p"
    echo "active $_p $(date +%s) hooks=1" > "$STATUS"
    log "root bypass: rc=$_rc hooks_active=1 pid=$_p"
  else
    LAST_PID=""
    _tail=$(tail -n 2 "$OUT" 2>/dev/null | tr '\r\n' '  ' | cut -c1-130)
    echo "error rc=$_rc hooks=0 · $_tail" > "$STATUS"
    log "root bypass: rc=$_rc hooks_active=0 · $_tail"
  fi
  if [ -s "$OUT" ]; then
    sed 's/^/  injector: /' "$OUT" >> "$LOG" 2>/dev/null
  fi
  return 0
}

watch() {
  echo 1 > "$ON"
  echo $$ > "$PIDFILE"
  log "watcher start pid=$$"
  while [ -f "$ON" ]; do
    inject_once
    sleep 2
  done
  rm -f "$PIDFILE" 2>/dev/null
  echo "off" > "$STATUS" 2>/dev/null
  log "watcher stop"
}

stop_shield() {
  rm -f "$ON" 2>/dev/null
  if [ -f "$PIDFILE" ]; then
    _wp=$(cat "$PIDFILE" 2>/dev/null | tr -d '\r\n')
    if [ -n "$_wp" ] && [ "$_wp" != "$$" ]; then
      kill "$_wp" 2>/dev/null
    fi
  fi
  pkill -x frida_injector 2>/dev/null
  rm -f "$PIDFILE" 2>/dev/null
  echo "off" > "$STATUS"
  log "shield stopped by user"
}

game_pid() {
  _gp=$(pidof "$1" 2>/dev/null | tr ' ' '\n' | sed -n '1p' | tr -d '\r')
  if [ -n "$_gp" ]; then printf '%s\n' "$_gp"; return 0; fi
  for _gd in /proc/[0-9]*; do
    [ -r "$_gd/cmdline" ] || continue
    _gc=$(tr '\0' '\n' < "$_gd/cmdline" 2>/dev/null | sed -n '1p')
    if [ "$_gc" = "$1" ]; then printf '%s\n' "${_gd#/proc/}"; return 0; fi
  done
  return 1
}

wait_for_game() {
  _wg_n=$1
  while [ "$_wg_n" -gt 0 ]; do
    game_pid "$2" >/dev/null 2>&1 && return 0
    sleep 1
    _wg_n=$((_wg_n - 1))
  done
  game_pid "$2" >/dev/null 2>&1
}

launch_game() {
  _pkg=$1
  if [ -z "$_pkg" ]; then echo "No package given."; return 2; fi
  if [ -f "$ON" ]; then inject_once; fi
  _user=$(am get-current-user 2>/dev/null | tr -d '\r\n')
  [ -n "$_user" ] || _user=0
  _lid=$(cat /proc/sys/kernel/random/uuid 2>/dev/null | tr -d '\r\n')
  [ -n "$_lid" ] || _lid="$(date +%s)-$$"
  log "launch $_pkg user=$_user"
  am broadcast --user "$_user" -a com.oculus.vrshell.intent.action.LAUNCH -f 0x02000000 \
    -n com.oculus.vrshell/com.oculus.vrshell.ShellControlBroadcastReceiver \
    --es intent_pkg com.oculus.panelapp.library --es launchId "$_lid" \
    --es intent_data "$_pkg" --es uri null --el timestamp "$(date +%s)000" >> "$LOG" 2>&1
  if wait_for_game 6 "$_pkg"; then
    echo "launched $_pkg pid=$(game_pid "$_pkg")"
    return 0
  fi
  am start --user "$_user" -a com.oculus.vrshell.intent.action.LAUNCH \
    -c android.intent.category.LAUNCHER -d "apk://$_pkg" \
    -n com.oculus.vrshell/com.oculus.vrshell.MainActivity >> "$LOG" 2>&1
  if wait_for_game 5 "$_pkg"; then
    echo "launched $_pkg pid=$(game_pid "$_pkg")"
    return 0
  fi
  _act=$(cmd package resolve-activity --user "$_user" --brief -a android.intent.action.MAIN \
    -c android.intent.category.LAUNCHER -c com.oculus.intent.category.VR -p "$_pkg" 2>/dev/null \
    | grep "$_pkg/" | tail -n 1 | tr -d '\r')
  if [ -n "$_act" ]; then
    am start --user "$_user" -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
      -c com.oculus.intent.category.VR -n "$_act" >> "$LOG" 2>&1
    if wait_for_game 5 "$_pkg"; then
      echo "launched $_pkg pid=$(game_pid "$_pkg")"
      return 0
    fi
  fi
  monkey -p "$_pkg" -c android.intent.category.LAUNCHER 1 >> "$LOG" 2>&1
  if wait_for_game 5 "$_pkg"; then
    echo "launched $_pkg pid=$(game_pid "$_pkg")"
    return 0
  fi
  echo "Launch failed for $_pkg. Open it from the Quest library. See Console."
  log "launch failed $_pkg"
  return 1
}

case "$1" in
  watch)
    trap '' HUP
    watch
    ;;
  stop)
    stop_shield
    ;;
  inject)
    inject_once
    ;;
  launch)
    shift
    launch_game "$1"
    ;;
  status)
    if [ -f "$STATUS" ]; then cat "$STATUS"; else echo "off"; fi
    ;;
  *)
    echo "usage: gameshield.sh watch|stop|launch <pkg>|inject|status"
    ;;
esac
