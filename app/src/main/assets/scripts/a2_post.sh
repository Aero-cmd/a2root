#!/system/bin/sh
# A2ROOT Quest 2 post stage. Runs as uid 0 in the KernelSU domain via /system/bin/su.
# Grants A2ROOT and the SukiSU manager, then verifies the direct su route.
KSUD=/data/adb/ksud
STAGE=/data/local/tmp/.tiramisu
MGRPKG=com.sukisu.nova
SELFPKG=com.a2studio.aurora
if [ ! -x "$KSUD" ]; then
  echo "A2_POST_FAIL no_ksud"
  exit 20
fi
MGR=$(stat -c %u /data/user/0/$MGRPKG 2>/dev/null)
SELF_UID=$(stat -c %u /data/user/0/$SELFPKG 2>/dev/null)
if [ -z "$SELF_UID" ]; then
  SELF_UID=$(dumpsys package $SELFPKG 2>/dev/null | grep -m1 'userId=' | sed 's/.*userId=\([0-9]*\).*/\1/')
fi
if [ -z "$MGR" ] || [ -z "$SELF_UID" ]; then
  echo "A2_POST_FAIL uid mgr=$MGR self=$SELF_UID"
  exit 22
fi
set -- "$MGR" "$SELF_UID" "$SELFPKG" "$MGR" "$MGRPKG"
TIR=$(stat -c %u /data/user/0/tir.am.isu 2>/dev/null)
if [ -n "$TIR" ]; then
  set -- "$@" "$TIR" tir.am.isu
fi
"$STAGE/ksu_grant" "$@" 2>&1
rc=$?
if [ $rc -ne 0 ]; then echo "A2_POST_FAIL grant rc=$rc"; exit 23; fi
if ! /system/bin/su -c 'id' 2>&1 | grep -q 'uid=0'; then
  echo "A2_POST_FAIL verify"
  exit 24
fi
echo "A2_POST_OK enforce=$(getenforce 2>/dev/null)"
