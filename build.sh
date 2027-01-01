#!/usr/bin/env bash
# Portable debug APK build using Android SDK command-line tools.
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
bt=${BT:-"$sdk/build-tools/35.0.0"}
jar=${ANDROID_JAR:-"$sdk/platforms/android-35/android.jar"}
export PATH="$bt:$PATH"
mkdir -p build
bash tools/prepare.sh
rm -rf build/classes build/dex
mkdir -p build/classes build/dex
aapt2 compile --dir res -o build/res.zip
aapt2 link -0 cpio -0 wasm -I "$jar" --manifest AndroidManifest.xml -A assets -o build/app.apk build/res.zip
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -source 8 -target 8 -bootclasspath "$jar" -classpath "$bt/core-lambda-stubs.jar" -d build/classes src/*.java
d8 --min-api 28 --lib "$jar" --output build/dex build/classes/dev/foldcruft/slate/*.class
zip -qj build/app.apk build/dex/classes.dex
zipalign -f 4 build/app.apk build/aligned.apk
key=${DEBUG_KEYSTORE:-build/debug.jks}
if [[ ! -f $key ]]; then
 keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Slate Debug"
fi
apksigner sign --ks "$key" --ks-pass pass:android --out build/Slate-0.3.0.apk build/aligned.apk
apksigner verify --verbose build/Slate-0.3.0.apk
