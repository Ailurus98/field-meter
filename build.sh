#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME to the Android SDK}}
tools="$sdk/build-tools/${BUILD_TOOLS_VERSION:-36.0.0}"
platform="$sdk/platforms/android-35/android.jar"
mkdir -p build
work=$(mktemp -d build/unsigned.XXXXXXXX)
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/dex"
"$tools/aapt2" compile --dir app/res -o "$work/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest app/AndroidManifest.xml \
    -o "$work/base.apk" "$work/resources.zip"
javac -encoding UTF-8 --release 8 -classpath "$platform" -d "$work/classes" app/src/*.java
java -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --lib "$platform" \
    --min-api 23 --output "$work/dex" "$work"/classes/app/fieldmeter/tools/*.class
jar uf "$work/base.apk" -C "$work/dex" classes.dex
"$tools/zipalign" -f -p 4 "$work/base.apk" build/Field-Meter-unsigned.apk
