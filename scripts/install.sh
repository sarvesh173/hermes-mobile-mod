#!/usr/bin/env bash
# One-step install: scripts/install.sh [apk-path | release-tag]
# No argument = newest build/*-signed.apk or ./*-signed.apk in the repo.
set -euo pipefail

PKG=ai.nousresearch.hermes.mobile
REPO=${HERMES_MOD_REPO:-}
arg=${1:-}
if [ -n "$arg" ] && [ -f "$arg" ]; then arg=$(realpath "$arg"); fi  # survives the cd below
cd "$(dirname "$0")/.."

if [ -n "$arg" ]; then
  case $arg in
    *.apk|*/*) [ -f "$arg" ] || { echo "APK not found: $arg" >&2; exit 1; }; apk=$arg ;;
    *)
      command -v gh >/dev/null 2>&1 || { echo "Need 'gh' to fetch release $arg (or pass a local .apk path)." >&2; exit 1; }
      [ -n "$REPO" ] || { echo "Set HERMES_MOD_REPO=owner/repo to fetch a release tag." >&2; exit 1; }
      tmp=$(mktemp -d)
      trap 'rm -rf "$tmp"' EXIT
      gh release download "$arg" --repo "$REPO" --pattern '*-signed.apk' --dir "$tmp" --clobber >&2 || {
        echo "Release '$arg' has no *-signed.apk asset (list them: gh release list --repo $REPO)." >&2
        exit 1
      }
      apk=$(find "$tmp" -name '*-signed.apk' | head -n1) ;;
  esac
else
  apk=$(ls -1 build/*-signed.apk ./*-signed.apk 2>/dev/null | sort -V | tail -n1 || true)
  [ -n "$apk" ] || { echo "usage: $0 [apk-path | release-tag]  (no build/*-signed.apk found)" >&2; exit 1; }
fi

[ -f "$apk" ] || { echo "APK not found: $apk" >&2; exit 1; }
unzip -tqq "$apk" >/dev/null 2>&1 || { echo "Corrupt or incomplete APK: $apk — download it again." >&2; exit 1; }

ver=$(aapt2 dump badging "$apk" 2>/dev/null | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" | head -n1 || true)
echo "APK: $apk${ver:+  (versionName $ver)}"

n=$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device"{c++} END{print c+0}')
if [ "$n" -eq 0 ]; then
  echo "No adb device found. Enable Developer options -> USB debugging, plug in (or 'adb connect <ip>:5555')," >&2
  echo "then 'adb devices' must list one 'device' — not 'unauthorized' or 'offline'." >&2
  exit 2
fi
if [ "$n" -gt 1 ] && [ -z "${ANDROID_SERIAL:-}" ]; then
  echo "More than one device attached; pick one: ANDROID_SERIAL=<serial> $0 ${arg:-}" >&2
  adb devices >&2
  exit 2
fi

installed=$(adb shell dumpsys package "$PKG" 2>/dev/null | grep -E 'versionName|signatures' || true)
if [ -n "$installed" ]; then
  echo "Currently installed:"
  echo "$installed"
  echo "If that signature differs from this APK's key, '-r' fails with UPDATE_INCOMPATIBLE."
fi

if out=$(adb install -r "$apk" 2>&1); then
  echo "$out"
  exit 0
fi

echo "$out" >&2
case $out in
  *INSTALL_FAILED_OLDER_SDK*)
    echo "Remedy: the phone is below Android 10 (minSdk 29). Install on an Android 10+ device; no older-SDK build exists." >&2 ;;
  *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
    echo "Remedy: the installed app uses a different signing key. Back up app data, then:" >&2
    echo "  adb uninstall $PKG   &&   $0 $apk" >&2 ;;
esac
exit 1
