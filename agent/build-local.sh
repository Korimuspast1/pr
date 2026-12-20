#!/usr/bin/env bash
# Dependency-free local release build. See README.md for toolchain setup.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
SRC="$ROOT/app/src/main"
BUILD="$ROOT/.build"
OUT="$ROOT/release/PhoneAgent-release.apk"

# These can be supplied as environment variables on any machine.
ANDROID_JAR="${ANDROID_JAR:-/tmp/android/android-35.jar}"
KOTLIN_HOME="${KOTLIN_HOME:-/tmp/kc19/package}"
KOTLINC="${KOTLINC:-$KOTLIN_HOME/bin/kotlinc}"
D8_JAR="${D8_JAR:-/tmp/android/d8.jar}"
AAPT2="${AAPT2:-/tmp/tools/aapt/package/bin/x64/linux/aapt2}"
APKSIGNER_JAR="${APKSIGNER_JAR:-/tmp/android/apksigner.jar}"
JAVA_HOME="${JAVA_HOME:-/tmp/kc/venv/lib/python3.11/site-packages/jdk4py/java-runtime}"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

for file in "$ANDROID_JAR" "$KOTLINC" "$D8_JAR" "$AAPT2" "$APKSIGNER_JAR" "$KOTLIN_HOME/lib/kotlin-stdlib.jar"; do
    if [[ ! -e "$file" ]]; then
        echo "Missing build input: $file" >&2
        echo "Set ANDROID_JAR, KOTLINC, D8_JAR, AAPT2, APKSIGNER_JAR and KOTLIN_HOME." >&2
        exit 1
    fi
done

rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen" "$ROOT/release"

"$AAPT2" compile --dir "$SRC/res" -o "$BUILD/res.zip"
# AGP uses namespace=... and does not allow a package attribute in the source manifest.
# aapt2 still requires it, so add it only to this temporary build copy.
python3 - "$SRC/AndroidManifest.xml" "$BUILD/AndroidManifest.xml" <<'PY'
import sys
source, target = sys.argv[1:]
text = open(source, encoding="utf-8").read()
if "package=" not in text.split(">", 1)[0]:
    text = text.replace("<manifest ", '<manifest package="com.korimus.agent" ', 1)
open(target, "w", encoding="utf-8").write(text)
PY
"$AAPT2" link -I "$ANDROID_JAR" --manifest "$BUILD/AndroidManifest.xml" \
    --java "$BUILD/gen" -o "$BUILD/base.apk" "$BUILD/res.zip" \
    --min-sdk-version 26 --target-sdk-version 35 --version-code 1 --version-name 1.0
R_JAVA="$(find "$BUILD/gen" -name R.java -print -quit)"
if [[ -z "$R_JAVA" ]]; then
    echo "aapt2 did not generate R.java" >&2
    exit 1
fi
python3 "$ROOT/tools/r_java_to_kotlin.py" "$R_JAVA" "$BUILD/gen/R.kt"

STDLIB="$KOTLIN_HOME/lib/kotlin-stdlib.jar"
STDLIB7="$KOTLIN_HOME/lib/kotlin-stdlib-jdk7.jar"
STDLIB8="$KOTLIN_HOME/lib/kotlin-stdlib-jdk8.jar"
ANNOTATIONS="$KOTLIN_HOME/lib/annotations-13.0.jar"
mapfile -t KOTLIN_SOURCES < <(find "$SRC/java" -name '*.kt' -type f | sort)
"$KOTLINC" -classpath "$ANDROID_JAR:$STDLIB:$STDLIB7:$STDLIB8" \
    -d "$BUILD/classes" "${KOTLIN_SOURCES[@]}" "$BUILD/gen/R.kt"

mapfile -t CLASS_FILES < <(find "$BUILD/classes" -name '*.class' -type f | sort)
if ! java -cp "$D8_JAR" com.android.tools.r8.D8 --min-api 26 --lib "$ANDROID_JAR" \
    --output "$BUILD/dex" "${CLASS_FILES[@]}" "$STDLIB" "$STDLIB7" "$STDLIB8" "$ANNOTATIONS" \
    >"$BUILD/d8.log" 2>&1; then
    tail -100 "$BUILD/d8.log" >&2
    exit 1
fi
echo "D8 completed (details: $BUILD/d8.log)"

cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
python3 - "$BUILD/unsigned.apk" "$BUILD/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1:]
with zipfile.ZipFile(apk, "a", compression=zipfile.ZIP_DEFLATED) as archive:
    archive.write(dex, "classes.dex")
PY

if [[ -n "${ZIPALIGN:-}" ]]; then
    "$ZIPALIGN" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
    mv "$BUILD/aligned.apk" "$BUILD/unsigned.apk"
fi

if [[ -n "${KEYSTORE_PATH:-}" ]]; then
    KEYSTORE="$KEYSTORE_PATH"
    STORE_PASS="${KEYSTORE_PASS:?Set KEYSTORE_PASS}"
    KEY_ALIAS="${KEY_ALIAS:?Set KEY_ALIAS}"
    KEY_PASS="${KEY_PASS:-$STORE_PASS}"
else
    SIGNING_DIR="$ROOT/.signing"
    mkdir -p "$SIGNING_DIR"
    KEYSTORE="$SIGNING_DIR/release.jks"
    STORE_PASS="android"
    KEY_ALIAS="phoneagent"
    KEY_PASS="android"
    if [[ ! -f "$KEYSTORE" ]]; then
        keytool -genkeypair -keystore "$KEYSTORE" -storepass "$STORE_PASS" \
            -alias "$KEY_ALIAS" -keypass "$KEY_PASS" -keyalg RSA -keysize 2048 \
            -validity 10000 -dname "CN=Phone Agent,O=Local Build,C=DE" >/dev/null 2>&1
    fi
fi

java -jar "$APKSIGNER_JAR" sign --ks "$KEYSTORE" --ks-pass "pass:$STORE_PASS" \
    --ks-key-alias "$KEY_ALIAS" --key-pass "pass:$KEY_PASS" --out "$OUT" "$BUILD/unsigned.apk"
java -jar "$APKSIGNER_JAR" verify --print-certs "$OUT" >"$BUILD/signature.txt"
head -8 "$BUILD/signature.txt"
"$AAPT2" dump badging "$OUT" >"$BUILD/badging.txt"
head -8 "$BUILD/badging.txt"
sha256sum "$OUT"
echo "Release APK: $OUT"
