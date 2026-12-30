#!/system/bin/sh
# AEROROOT charging rainbow. Cycles the Quest 2 side RGB LEDs while charging.
# Runs as root from /data/local/tmp/.aeroroot. Restores the stock LED state when
# charging stops or when the watcher is stopped.
BASE=/data/local/tmp/.aeroroot
ON="$BASE/light.on"
STATUS="$BASE/light.status"
PIDFILE="$BASE/light.watch.pid"
LOG="$BASE/light.log"
SAVED="$BASE/light.saved"

RP=""
GP=""
BP=""
MAXR=255
MAXG=255
MAXB=255

log() {
  printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >> "$LOG" 2>/dev/null
}

find_led() {
  _fl_want=$1
  if [ -d "/sys/class/leds/$_fl_want" ]; then printf '%s\n' "/sys/class/leds/$_fl_want"; return 0; fi
  for _fl_d in /sys/class/leds/*; do
    [ -d "$_fl_d" ] || continue
    _fl_b=$(basename "$_fl_d" 2>/dev/null | tr 'A-Z' 'a-z')
    case "$_fl_b" in
      *"$_fl_want"*) printf '%s\n' "$_fl_d"; return 0 ;;
    esac
  done
  return 1
}

max_of() {
  _mo=$(cat "$1/max_brightness" 2>/dev/null | tr -dc '0-9')
  case "$_mo" in ''|0) _mo=255 ;; esac
  printf '%s\n' "$_mo"
}

active_trigger() {
  _at=$(cat "$1/trigger" 2>/dev/null | tr ' ' '\n' | grep -o '\[[^]]*\]' | head -n 1 | tr -d '[]')
  [ -n "$_at" ] || _at=none
  printf '%s\n' "$_at"
}

save_state() {
  : > "$SAVED"
  for _ss_i in red green blue; do
    case "$_ss_i" in
      red) _ss_p="$RP" ;;
      green) _ss_p="$GP" ;;
      blue) _ss_p="$BP" ;;
    esac
    [ -n "$_ss_p" ] && [ -d "$_ss_p" ] || continue
    _ss_b=$(cat "$_ss_p/brightness" 2>/dev/null | tr -dc '0-9')
    _ss_t=$(active_trigger "$_ss_p")
    printf '%s %s %s %s\n' "$_ss_i" "$_ss_p" "${_ss_b:-0}" "$_ss_t" >> "$SAVED"
  done
}

restore_state() {
  [ -f "$SAVED" ] || return 0
  while read -r _rs_n _rs_p _rs_b _rs_t; do
    [ -n "$_rs_p" ] && [ -d "$_rs_p" ] || continue
    [ -n "$_rs_t" ] && echo "$_rs_t" > "$_rs_p/trigger" 2>/dev/null
    [ -n "$_rs_b" ] && echo "$_rs_b" > "$_rs_p/brightness" 2>/dev/null
  done < "$SAVED"
}

set_leds_free() {
  [ -n "$RP" ] && echo none > "$RP/trigger" 2>/dev/null
  [ -n "$GP" ] && echo none > "$GP/trigger" 2>/dev/null
  [ -n "$BP" ] && echo none > "$BP/trigger" 2>/dev/null
}

write_channel() {
  _wc_val=$1
  _wc_max=$2
  _wc_path=$3
  [ -n "$_wc_path" ] && [ -d "$_wc_path" ] || return 0
  _wc_out=$(( (_wc_val * _wc_max + 127) / 255 ))
  echo "$_wc_out" > "$_wc_path/brightness" 2>/dev/null
}

write_rgb() {
  write_channel "$1" "$MAXR" "$RP"
  write_channel "$2" "$MAXG" "$GP"
  write_channel "$3" "$MAXB" "$BP"
}

is_charging() {
  for _ic_s in /sys/class/power_supply/*/status; do
    [ -r "$_ic_s" ] || continue
    _ic_v=$(cat "$_ic_s" 2>/dev/null | tr -d '\r')
    case "$_ic_v" in
      Charging|Full) return 0 ;;
    esac
  done
  return 1
}

watch() {
  trap '' HUP
  echo 1 > "$ON"
  echo $$ > "$PIDFILE"
  RP=$(find_led red 2>/dev/null) || RP=""
  GP=$(find_led green 2>/dev/null) || GP=""
  BP=$(find_led blue 2>/dev/null) || BP=""
  if [ -z "$RP" ] || [ -z "$GP" ] || [ -z "$BP" ]; then
    echo "error · red/green/blue LEDs not found in /sys/class/leds" > "$STATUS"
    log "LED paths missing; cannot start rainbow"
    rm -f "$ON" "$PIDFILE" 2>/dev/null
    return 0
  fi
  MAXR=$(max_of "$RP")
  MAXG=$(max_of "$GP")
  MAXB=$(max_of "$BP")
  save_state
  log "watcher start pid=$$ leds=$RP,$GP,$BP max=$MAXR/$MAXG/$MAXB"
  _w_was=0
  while [ -f "$ON" ]; do
    if is_charging; then
      if [ "$_w_was" -eq 0 ]; then
        save_state
        set_leds_free
        _w_was=1
        log "charging detected; rainbow on"
      fi
      echo "active charging" > "$STATUS"
      for _w_rgb in \
        "255 0 0" "255 64 0" "255 128 0" "255 192 0" "255 255 0" "160 255 0" \
        "64 255 0" "0 255 0" "0 255 96" "0 255 192" "0 255 255" "0 160 255" \
        "0 64 255" "0 0 255" "80 0 255" "160 0 255" "255 0 255" "255 0 160" \
        "255 0 64"; do
        [ -f "$ON" ] || break
        set -- $_w_rgb
        write_rgb "$1" "$2" "$3"
        sleep 0.12
      done
    else
      if [ "$_w_was" -eq 1 ]; then
        restore_state
        _w_was=0
        log "charging stopped; stock LED state restored"
      fi
      echo "waiting unplugged" > "$STATUS"
      sleep 1
    fi
  done
  if [ "$_w_was" -eq 1 ]; then restore_state; fi
  rm -f "$PIDFILE" "$SAVED" 2>/dev/null
  echo off > "$STATUS"
  log "watcher stop"
}

stop_light() {
  rm -f "$ON" 2>/dev/null
  if [ -f "$PIDFILE" ]; then
    _sl_p=$(cat "$PIDFILE" 2>/dev/null | tr -d '\r\n')
    if [ -n "$_sl_p" ] && [ "$_sl_p" != "$$" ]; then
      kill "$_sl_p" 2>/dev/null
      sleep 1
    fi
  fi
  RP=$(find_led red 2>/dev/null) || RP=""
  GP=$(find_led green 2>/dev/null) || GP=""
  BP=$(find_led blue 2>/dev/null) || BP=""
  restore_state
  rm -f "$PIDFILE" "$SAVED" 2>/dev/null
  echo off > "$STATUS"
  log "rainbow stopped by user"
}

case "$1" in
  watch) watch ;;
  stop) stop_light ;;
  status) if [ -f "$STATUS" ]; then cat "$STATUS"; else echo off; fi ;;
  probe)
    RP=$(find_led red 2>/dev/null) || RP=""
    GP=$(find_led green 2>/dev/null) || GP=""
    BP=$(find_led blue 2>/dev/null) || BP=""
    echo "red=${RP:-missing} max=$( [ -n "$RP" ] && max_of "$RP" || echo 0)"
    echo "green=${GP:-missing} max=$( [ -n "$GP" ] && max_of "$GP" || echo 0)"
    echo "blue=${BP:-missing} max=$( [ -n "$BP" ] && max_of "$BP" || echo 0)"
    for _p_s in /sys/class/power_supply/*/status; do
      [ -r "$_p_s" ] && echo "$_p_s=$(cat "$_p_s" 2>/dev/null | tr -d '\r')"
    done
    ;;
  *)
    echo "usage: rainbowled.sh watch|stop|status|probe"
    ;;
esac
