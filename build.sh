#!/usr/bin/env bash
# Build the Android app without Gradle.
set -euo pipefail
cd "$(dirname "$0")"

sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/android-sdk}}"
build_tools="$sdk/build-tools/${ANDROID_BUILD_TOOLS:-37.0.0}"
platform="${ANDROID_PLATFORM:-}"
if [[ -z "$platform" ]]; then
    platform=$(find "$sdk/platforms" -maxdepth 1 -type d -name 'android-37*' -printf '%f\n' |
        grep -E '^android-37(\.[0-9]+)?$' | sort -V | tail -1) || true
fi
jar="$sdk/platforms/$platform/android.jar"
if [[ ! -f "$jar" || ! -x "$build_tools/aapt2" || ! -x "$build_tools/d8" || ! -x "$build_tools/zipalign" ]]; then
    echo "Android SDK Platform 37 and Build Tools 37.0.0 are required." >&2
    exit 1
fi

mkdir -p build
work=$(mktemp -d build/mochi.XXXXXX)
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/classes" "$work/dex" "$work/gen"

"$build_tools/aapt2" compile --dir app/res -o "$work/resources.zip"
"$build_tools/aapt2" link -o "$work/app.apk" -I "$jar" --manifest app/AndroidManifest.xml \
    -A app/assets --min-sdk-version 33 --target-sdk-version 37 --java "$work/gen" "$work/resources.zip"
mapfile -d '' -t sources < <(find app/src "$work/gen" -type f -name '*.java' -print0)
javac -encoding UTF-8 --release 17 -classpath "$jar" -d "$work/classes" "${sources[@]}"
mapfile -d '' -t classes < <(find "$work/classes" -type f -name '*.class' -print0)
"$build_tools/d8" --min-api 33 --release --lib "$jar" --output "$work/dex" "${classes[@]}"
python3 - "$work/app.apk" "$work/dex" <<'PYTHON'
from pathlib import Path
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as apk:
    for dex in sorted(Path(sys.argv[2]).glob("classes*.dex")):
        apk.write(dex, dex.name)
PYTHON
version=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' app/AndroidManifest.xml)
output="build/MochiHomeRestore-$version-unsigned.apk"
"$build_tools/zipalign" -f -p 4 "$work/app.apk" "$output"
printf '%s\n' "$output"
