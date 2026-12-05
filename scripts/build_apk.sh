#!/usr/bin/env bash
# Build the Hermes Mobile mod from a base APK you supply.
#
# This repo intentionally contains NO decompiled app code: you decode your own
# copy of the Hermes Mobile APK, the smali overlay in smali_patches/ is applied
# on top, and the mod dex is injected as classes4.dex.
#
#   BASE_APK=/path/to/hermes-mobile.apk HERMES_MOBILE_TTS_KEY=... scripts/build_apk.sh
#
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

BASE_APK="${BASE_APK:-}"
if [ -z "$BASE_APK" ] || [ ! -f "$BASE_APK" ]; then
  echo "BASE_APK must point at the Hermes Mobile APK (ai.nousresearch.hermes.mobile)." >&2
  echo "Download the official beta APK, then re-run with BASE_APK=/path/to/file.apk" >&2
  exit 1
fi

VERSION="${HERMES_MOD_VERSION:-$(tr -d " \n\r" < "$ROOT_DIR/VERSION")}"
[ -n "$VERSION" ] || { echo "Could not read VERSION file" >&2; exit 1; }
if [ ${#VERSION} -ne 5 ]; then
  echo "HERMES_MOD_VERSION must be exactly 5 characters (e.g. 1.7.7) — the manifest patch is byte-length sensitive." >&2
  exit 1
fi

APKTOOL_JAR="${APKTOOL_JAR:-$ROOT_DIR/apktool.jar}"
if [ ! -f "$APKTOOL_JAR" ]; then
  echo "Downloading apktool_3.0.3.jar..."
  curl -fsSL -L -o "$APKTOOL_JAR" \
    "https://github.com/iBotPeaches/Apktool/releases/download/v3.0.3/apktool_3.0.3.jar"
fi

ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"
PLATFORM_JAR="$(ls -1 "$ANDROID_SDK"/platforms/android-*/android.jar | sort -V | tail -n 1)"
BUILD_TOOLS_DIR="$(ls -1d "$ANDROID_SDK"/build-tools/* | sort -V | tail -n 1)"

echo "Using ANDROID_SDK=$ANDROID_SDK"
echo "Using PLATFORM_JAR=$PLATFORM_JAR"
echo "Using BUILD_TOOLS_DIR=$BUILD_TOOLS_DIR"

rm -rf "$ROOT_DIR/build" "$ROOT_DIR/smali_out"
mkdir -p "$ROOT_DIR/build/stubs" "$ROOT_DIR/build/classes" "$ROOT_DIR/build/dex" "$ROOT_DIR/build/gen"

# 0. Build-time config, so no secret lives in the tree
python3 - "$ROOT_DIR/build/gen/BuildConfig.java" <<'PYCFG'
import json, os, sys
open(sys.argv[1], "w").write(
    "public final class BuildConfig {\n"
    "    public static final String MOBILE_TTS_KEY = %s;\n"
    "}\n" % json.dumps(os.environ.get("HERMES_MOBILE_TTS_KEY", "")))
PYCFG

# 1. Decode the base APK, then apply our smali overlay on top
echo "Decoding base APK..."
java -Xmx4g -jar "$APKTOOL_JAR" d -f -o "$ROOT_DIR/smali_out" "$BASE_APK"

# The bundled apktool framework is older than API 37; aapt2 cannot link this
# attribute. Removing it only drops a VoiceInteractionService metadata flag.
find "$ROOT_DIR/smali_out/res" -type f -name '*.xml' -print0 | while IFS= read -r -d '' xml; do
  sed -i 's/ android:usesAssistStructureScreenContent="[^"]*"//' "$xml"
done

SOURCE_PATCHES_DIR="${SOURCE_PATCHES_DIR:-$ROOT_DIR/smali_patches}"
if [ ! -d "$SOURCE_PATCHES_DIR" ]; then
  echo "Smali patches not found (set SOURCE_PATCHES_DIR)." >&2
  exit 1
fi

echo "Applying smali overlay..."
cp -r "$SOURCE_PATCHES_DIR/." "$ROOT_DIR/smali_out/"

# 2. Split compile-time stubs into individual java files for javac
STUB_TMP="$ROOT_DIR/build/stub_src"
mkdir -p "$STUB_TMP/androidx/core/content"
cp "$ROOT_DIR/hermes_mod/stubs/androidx/core/content/FileProvider.java" "$STUB_TMP/androidx/core/content/"
for f in "$ROOT_DIR"/hermes_mod/stubs/*.java; do
  [ -f "$f" ] && cp "$f" "$STUB_TMP/"
done

javac --release 11 -cp "$PLATFORM_JAR" -d "$ROOT_DIR/build/stubs" $(find "$STUB_TMP" -name '*.java')
javac --release 11 -cp "$PLATFORM_JAR:$ROOT_DIR/build/stubs" -d "$ROOT_DIR/build/classes" \
  $(find "$ROOT_DIR/hermes_mod/src" -name '*.java') "$ROOT_DIR/build/gen/BuildConfig.java"

"$BUILD_TOOLS_DIR/d8" --min-api 28 --lib "$PLATFORM_JAR" --output "$ROOT_DIR/build/dex" \
  $(find "$ROOT_DIR/build/classes" -name '*.class')

# 3. Rebuild APK from the patched smali tree
java -Xmx4g -jar "$APKTOOL_JAR" b -f -o "$ROOT_DIR/build/unsigned.apk" "$ROOT_DIR/smali_out"

# 4. versionName patch — the binary string pool is byte-length sensitive, so the
#    replacement must be exactly as long as the version already in the manifest.
python3 - "$VERSION" << 'PYV'
import re, sys, zipfile
version = sys.argv[1]
src = "build/unsigned.apk"; dst = "build/unsigned_v.apk"
new = version.encode("utf-16-le")
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
    for item in zin.infolist():
        data = zin.read(item.filename)
        if item.filename == "AndroidManifest.xml":
            # Find the existing versionName inside the UTF-16LE string pool.
            # The pool stores "1.2.3" as 1\x002\x00.\x003\x00, so the pattern has
            # to match UTF-16 code units, not plain ASCII.
            pat = rb"\d\x00(?:\.\x00\d\x00){1,2}"
            cands = [m for m in re.finditer(pat, data) if len(m.group(0)) == len(new)]
            assert len(cands) == 1, (
                f"expected exactly one {len(new)}-byte version string in the manifest, "
                f"found {len(cands)}")
            m0 = cands[0]
            data = data[:m0.start()] + new + data[m0.end():]
        zout.writestr(item, data, compress_type=item.compress_type)
PYV

# 5. Inject compiled classes4.dex cleanly
python3 - << 'PY'
import zipfile
with zipfile.ZipFile("build/unsigned_v.apk", "r") as zin, zipfile.ZipFile("build/with_dex4.apk", "w") as zout:
    for item in zin.infolist():
        if item.filename == "classes4.dex":
            continue
        zout.writestr(item, zin.read(item.filename))
    zout.write("build/dex/classes.dex", "classes4.dex", compress_type=zipfile.ZIP_DEFLATED)
PY

# 6. Align, then sign only when a keystore and password are supplied
"$BUILD_TOOLS_DIR/zipalign" -p -f 4 "$ROOT_DIR/build/with_dex4.apk" "$ROOT_DIR/build/aligned.apk"

KEYSTORE="${HERMES_KEYSTORE:-$ROOT_DIR/keystore/hermesmod.jks}"
KS_PASS="${HERMES_KS_PASS:-}"
KEY_PASS="${HERMES_KEY_PASS:-$KS_PASS}"
KEY_ALIAS="${HERMES_KEY_ALIAS:-hermesmod}"

if [ -f "$KEYSTORE" ] && [ -n "$KS_PASS" ]; then
  OUT_APK="$ROOT_DIR/build/hermes-mobile-mod-$VERSION-signed.apk"
  "$BUILD_TOOLS_DIR/apksigner" sign \
    --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
    --out "$OUT_APK" "$ROOT_DIR/build/aligned.apk"
  "$BUILD_TOOLS_DIR/apksigner" verify --print-certs "$OUT_APK"
else
  OUT_APK="$ROOT_DIR/build/hermes-mobile-mod-$VERSION-unsigned.apk"
  cp "$ROOT_DIR/build/aligned.apk" "$OUT_APK"
  echo "No keystore or HERMES_KS_PASS set: wrote an unsigned APK." >&2
fi

# 7. Gate: the manifest must parse and the version must match what we asked for
BADGING="$("$BUILD_TOOLS_DIR/aapt2" dump badging "$OUT_APK" | sed -n '1p')"
echo "$BADGING"
case "$BADGING" in
  *"versionName='$VERSION'"*) ;;
  *) echo "Manifest version mismatch: expected '$VERSION' in: $BADGING" >&2; exit 1 ;;
esac

ls -lh "$OUT_APK"
echo "APK: $OUT_APK"
