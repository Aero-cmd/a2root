#!/system/bin/sh
# AEROROOT Quest 2 stage: run as uid 0 from /data/local/tmp/su (Mochi root shell).
# Loads the bundled Quest 2 KernelSU module + SukiSU post stage.
STAGE=/data/local/tmp/.tiramisu
export TIRAMISU_STAGE_DIR="$STAGE"
export PATH="/system/bin:/system/xbin:/vendor/bin:$PATH"
echo "[aeroroot] Quest 2 SukiSU module+post"
# The bundled SukiSU v3.0.1 manager is used for both stage APK names.
cp -f "$STAGE/sukisu-q2.apk" "$STAGE/SukiSU_Nova.apk" 2>/dev/null

echo "[aeroroot] module phase"
TIRAMISU_STAGE_PHASE=module "$STAGE/tiramisu-root"
rc=$?
if [ $rc -ne 0 ]; then echo "AEROROOT_KSU_STAGE_FAIL module rc=$rc"; exit 10; fi

echo "[aeroroot] post phase"
TIRAMISU_STAGE_PHASE=post "$STAGE/tiramisu-root"
rc=$?
if [ $rc -ne 0 ]; then echo "AEROROOT_KSU_STAGE_FAIL post rc=$rc"; exit 11; fi
echo "AEROROOT_KSU_STAGE_OK"
