#!/system/bin/sh
# A2ROOT Quest 2 stage. Runs as uid 0 through the temporary Mochi root shell.
# Loads the bundled Quest 2 KernelSU module and the SukiSU post stage.
STAGE=/data/local/tmp/.tiramisu
export TIRAMISU_STAGE_DIR="$STAGE"
export PATH="/system/bin:/system/xbin:/vendor/bin:$PATH"
echo "[a2root] Quest 2 KernelSU module + post stage"
cp -f "$STAGE/sukisu-q2.apk" "$STAGE/SukiSU_Nova.apk" 2>/dev/null

echo "[a2root] module phase"
TIRAMISU_STAGE_PHASE=module "$STAGE/tiramisu-root"
rc=$?
if [ $rc -ne 0 ]; then echo "A2_STAGE_FAIL module rc=$rc"; exit 10; fi

echo "[a2root] post phase"
TIRAMISU_STAGE_PHASE=post "$STAGE/tiramisu-root"
rc=$?
if [ $rc -ne 0 ]; then echo "A2_STAGE_FAIL post rc=$rc"; exit 11; fi
echo "A2_STAGE_OK"
