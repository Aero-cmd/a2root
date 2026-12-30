#!/system/bin/sh
# Runs as uid 0 in the KernelSU domain via /system/bin/su from the ADB shell,
# after q2_stage.sh has loaded the Quest 2 KernelSU module and SukiSU post stage.
KSUD=/data/adb/ksud
STAGE=/data/local/tmp/.tiramisu
SHIM_DIR=/data/local/tmp/.rioroot
if [ ! -x "$KSUD" ]; then
  echo "AEROROOT_KSU_FIX_FAIL no ksud"
  exit 20
fi

# 1. RAM-only app_process64 shim: Quest's binary rejects libsu's --nice-name,
#    which otherwise makes SukiSU's RootService exit before scanning apps.
if ! grep -q ' /system/bin/app_process64 ' /proc/mounts 2>/dev/null; then
  mkdir -p "$SHIM_DIR"
  if ! cp -f /system/bin/app_process64 "$SHIM_DIR/app_process64.real"; then
    echo "AEROROOT_KSU_FIX_FAIL real copy"
    exit 25
  fi
  chmod 755 "$SHIM_DIR/app_process64.real"
  if ! "$STAGE/bind_mount_app_process" "$STAGE/app_process64_shim"; then
    echo "AEROROOT_KSU_FIX_FAIL shim mount"
    exit 26
  fi
else
  echo "[aeroroot] app_process64 shim already mounted"
  if [ ! -f "$SHIM_DIR/app_process64.real" ]; then
    echo "AEROROOT_KSU_FIX_FAIL real missing"
    exit 25
  fi
fi

# 2. The Quest 2 KernelSU v30000 policy lacks the binder allows libsu's
#    RootService needs to receive service binders and talk to the manager.
#    One rule per invocation: ksud's batch parser silently drops bad lines.
fails=0
for rule in \
  "allow domain ksu binder call;" \
  "allow domain ksu binder transfer;" \
  "allow domain ksu fd use;" \
  "allow servicemanager ksu binder call;" \
  "allow servicemanager ksu binder transfer;"; do
  "$KSUD" sepolicy patch "$rule" >/dev/null 2>&1
  rc=$?
  if [ $rc -ne 0 ]; then
    echo "[aeroroot] sepolicy patch failed rc=$rc: $rule"
    fails=$((fails + 1))
  fi
done
if [ $fails -ne 0 ]; then echo "AEROROOT_KSU_FIX_FAIL sepolicy"; exit 21; fi

# 3. Grant AEROROOT and the manager superuser through the kernel driver.
MGR=$(stat -c %u /data/user/0/com.sukisu.nova 2>/dev/null)
SELF=$(stat -c %u /data/user/0/com.a2studio.aeroroot 2>/dev/null)
if [ -z "$MGR" ] || [ -z "$SELF" ]; then
  echo "AEROROOT_KSU_FIX_FAIL uid mgr=$MGR self=$SELF"
  exit 22
fi
set -- "$MGR" "$SELF" com.a2studio.aeroroot "$MGR" com.sukisu.nova
TIR=$(stat -c %u /data/user/0/tir.am.isu 2>/dev/null)
if [ -n "$TIR" ]; then
  set -- "$@" "$TIR" tir.am.isu
fi
"$STAGE/ksu_grant" "$@" 2>&1
rc=$?
if [ $rc -ne 0 ]; then echo "AEROROOT_KSU_FIX_FAIL grant rc=$rc"; exit 23; fi

# 4. Verify the direct su route answers uid 0.
if ! /system/bin/su -c 'id' 2>&1 | grep -q 'uid=0'; then
  echo "AEROROOT_KSU_FIX_FAIL verify"
  exit 24
fi
echo "AEROROOT_KSU_FIX_OK"
