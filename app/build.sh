#!/usr/bin/env bash
# Build and sign the AEROROOT APK. Uses the local toolchain and libraries in .scratch.
set -euo pipefail

APP_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$APP_DIR/.." && pwd)"
cd "$ROOT"

JDK="$ROOT/.scratch/tools/jdk"
BT="$ROOT/.scratch/tools/android-14"
ANDROID="$ROOT/.scratch/tools/android-34/android.jar"
LIBS="$ROOT/.scratch/libs"
OUT="$ROOT/.scratch/build/app"
AAR="$OUT/aar"
KS="$ROOT/.scratch/keystore/aeroroot.jks"
ANNOTATION="$LIBS/annotation-jvm-1.9.1.jar"

for tool in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$JDK/bin/javac" "$JDK/bin/keytool" "$JDK/bin/jar"; do
    if [ ! -x "$tool" ]; then
        echo "Missing build tool: $tool" >&2
        exit 1
    fi
done
if [ ! -f "$ANDROID" ]; then
    echo "Missing Android platform jar: $ANDROID" >&2
    exit 1
fi
for dep in "$LIBS/conscrypt.aar" "$LIBS/annotation-jvm-1.9.1.jar" "$LIBS/bcprov.jar"; do
    if [ ! -f "$dep" ]; then
        echo "Missing dependency: $dep" >&2
        exit 1
    fi
done
if [ ! -d "$LIBS/libadb-android-3.1.1/libadb/src/main/java" ] || [ ! -d "$LIBS/spake2-java-2.2.1/android/src/main/java" ]; then
    echo "Missing libadb / spake2 source trees in .scratch/libs" >&2
    exit 1
fi

export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/gen" "$OUT/pkgroot/lib/arm64-v8a" "$ROOT/dist"
mkdir -p "$AAR/conscrypt" "$OUT/recomp/spake2" "$OUT/recomp/libadb"

unzip -o -q "$LIBS/conscrypt.aar" classes.jar -d "$AAR/conscrypt"
unzip -o -q "$LIBS/conscrypt.aar" jni/arm64-v8a/libconscrypt_jni.so -d "$AAR/conscrypt"
unzip -o -q "$LIBS/spake2.aar" jni/arm64-v8a/libspake2.so -d "$AAR/spake2"

# Recompile libadb and spake2 with this JDK. The prebuilt AAR enum classes trip
# the bundled d8 8.2.2 with an internal NullPointerException.
echo "[1/7] Recompiling libadb and spake2"
"$JDK/bin/javac" -source 8 -target 8 -encoding UTF-8 -Xlint:-options -nowarn \
    -cp "$ANDROID:$ANNOTATION" -d "$OUT/recomp/spake2" \
    $(find "$LIBS/spake2-java-2.2.1/android/src/main/java" -name '*.java')
(cd "$OUT/recomp/spake2" && "$JDK/bin/jar" cf "$OUT/recomp/spake2.jar" .)
"$JDK/bin/javac" -source 8 -target 8 -encoding UTF-8 -Xlint:-options -nowarn \
    -cp "$ANDROID:$LIBS/bcprov.jar:$ANNOTATION:$OUT/recomp/spake2.jar" -d "$OUT/recomp/libadb" \
    $(find "$LIBS/libadb-android-3.1.1/libadb/src/main/java" -name '*.java')
(cd "$OUT/recomp/libadb" && "$JDK/bin/jar" cf "$OUT/recomp/libadb.jar" .)

echo "[2/7] Compiling and linking resources + assets"
"$BT/aapt2" compile --dir "$APP_DIR/src/main/res" -o "$OUT/res.zip"
"$BT/aapt2" link \
    -o "$OUT/base.apk" \
    -I "$ANDROID" \
    --manifest "$APP_DIR/src/main/AndroidManifest.xml" \
    -A "$APP_DIR/src/main/assets" \
    --java "$OUT/gen" \
    --min-sdk-version 29 \
    --target-sdk-version 29 \
    --auto-add-overlay \
    "$OUT/res.zip"

echo "[3/7] Compiling app Java sources"
find "$APP_DIR/src/main/java" -name '*.java' | sort > "$OUT/sources.txt"
CP="$ANDROID:$OUT/recomp/libadb.jar:$OUT/recomp/spake2.jar:$AAR/conscrypt/classes.jar:$ANNOTATION:$LIBS/bcprov.jar"
"$JDK/bin/javac" -source 8 -target 8 -encoding UTF-8 -Xlint:-options -nowarn \
    -cp "$CP" -d "$OUT/classes" @"$OUT/sources.txt"
(cd "$OUT/classes" && "$JDK/bin/jar" cf "$OUT/app-classes.jar" .)

echo "[4/7] Dexing app and libraries"
"$BT/d8" --min-api 29 --release --lib "$ANDROID" --output "$OUT/dex" \
    "$OUT/app-classes.jar" \
    "$OUT/recomp/libadb.jar" \
    "$OUT/recomp/spake2.jar" \
    "$AAR/conscrypt/classes.jar" \
    "$ANNOTATION" \
    "$LIBS/bcprov.jar"

echo "[5/7] Packing APK"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes.dex)
cp "$AAR/conscrypt/jni/arm64-v8a/libconscrypt_jni.so" "$OUT/pkgroot/lib/arm64-v8a/"
cp "$AAR/spake2/jni/arm64-v8a/libspake2.so" "$OUT/pkgroot/lib/arm64-v8a/"
(cd "$OUT/pkgroot" && zip -q -0 -r "$OUT/unsigned.apk" lib)

echo "[6/7] Aligning"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[7/7] Signing"
if [ ! -f "$KS" ]; then
    mkdir -p "$(dirname "$KS")"
    "$JDK/bin/keytool" -genkeypair -keystore "$KS" \
        -storepass aeroroot123 -keypass aeroroot123 -alias aeroroot \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=AEROROOT Studio, O=AEROROOT, C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign \
    --ks "$KS" --ks-key-alias aeroroot \
    --ks-pass pass:aeroroot123 --key-pass pass:aeroroot123 \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
    --out "$ROOT/dist/AEROROOT.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$ROOT/dist/AEROROOT.apk"

mkdir -p "$ROOT/downloads"
cp "$ROOT/dist/AEROROOT.apk" "$ROOT/downloads/AEROROOT.apk"

ls -lh "$ROOT/dist/AEROROOT.apk" "$ROOT/downloads/AEROROOT.apk"
sha256sum "$ROOT/dist/AEROROOT.apk"
echo "Built $ROOT/dist/AEROROOT.apk"
echo "Published copy $ROOT/downloads/AEROROOT.apk"
