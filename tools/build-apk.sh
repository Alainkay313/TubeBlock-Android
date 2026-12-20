#!/usr/bin/env bash
# Build with already-installed Android tools; never fetch dependencies or replace signing keys.
set -euo pipefail
tube_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
: "${TUBEBLOCK_BUILD_TOOLS:?Set this to your installed Android build-tools directory}"
: "${TUBEBLOCK_ANDROID_JAR:?Set this to platforms/android-35/android.jar}"
: "${TUBEBLOCK_KEYSTORE:?Use the existing signing key to retain update compatibility}"
: "${TUBEBLOCK_STORE_PASSWORD:?Set the signing store password}"
: "${TUBEBLOCK_KEY_PASSWORD:?Set the signing key password}"
tube_alias="${TUBEBLOCK_KEY_ALIAS:-tubeblock}"
tube_version="$(sed -n "s/.*versionName '\([^']*\)'.*/\1/p" "$tube_root/app/build.gradle")"
tube_code="$(sed -n 's/.*versionCode \([0-9]*\).*/\1/p' "$tube_root/app/build.gradle")"
test -n "$tube_version"
test -n "$tube_code"
test -f "$TUBEBLOCK_ANDROID_JAR"
test -f "$TUBEBLOCK_KEYSTORE"
mkdir -p "$tube_root/build"
tube_out="$(mktemp -d "$tube_root/build/local-build-XXXXXX")"
mkdir -p "$tube_out/compiled" "$tube_out/gen" "$tube_out/classes" "$tube_out/dex" "$tube_out/tests"
python3 "$tube_root/tools/dependencies.py" > "$tube_out/dependency-paths.txt"
mapfile -t tube_dependencies < "$tube_out/dependency-paths.txt"
tube_classpath="$(IFS=:; printf '%s' "${tube_dependencies[*]}")"
tube_libs="$tube_root/build/dependencies"
python3 "$tube_root/tools/test.py"
java "$tube_root/tools/PrepareManifest.java" \
    "$tube_root/app/src/main/AndroidManifest.xml" "$tube_out/AndroidManifest.xml"
"$TUBEBLOCK_BUILD_TOOLS/aapt2" compile --dir "$tube_root/app/src/main/res" -o "$tube_out/compiled/resources.zip"
"$TUBEBLOCK_BUILD_TOOLS/aapt2" link -o "$tube_out/unsigned.apk" -I "$TUBEBLOCK_ANDROID_JAR" \
    --manifest "$tube_out/AndroidManifest.xml" --java "$tube_out/gen" \
    --min-sdk-version 26 --target-sdk-version 35 --version-code "$tube_code" --version-name "$tube_version" \
    --auto-add-overlay -A "$tube_root/app/src/main/assets" "$tube_out/compiled/resources.zip"
mapfile -d '' tube_sources < <(find "$tube_root/app/src/main/java" "$tube_out/gen" -name '*.java' -print0)
java -m jdk.compiler/com.sun.tools.javac.Main --release 17 -encoding UTF-8 -Xlint:all \
    -classpath "$TUBEBLOCK_ANDROID_JAR:$tube_classpath" -d "$tube_out/classes" "${tube_sources[@]}"
java -m jdk.jartool/sun.tools.jar.Main --create --file "$tube_out/classes.jar" -C "$tube_out/classes" .
unzip -p "$tube_libs/desugar_jdk_libs_configuration_nio-2.1.5.jar" META-INF/desugar/d8/desugar.json > "$tube_out/desugar.json"
"$TUBEBLOCK_BUILD_TOOLS/d8" --release --min-api 26 --lib "$TUBEBLOCK_ANDROID_JAR" \
    --desugared-lib "$tube_out/desugar.json" --output "$tube_out/dex" \
    "$tube_out/classes.jar" "${tube_dependencies[@]}"
mkdir -p "$tube_out/desugar-dex"
java -cp "$TUBEBLOCK_BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.L8 --release --min-api 26 \
    --lib "$TUBEBLOCK_ANDROID_JAR" --desugared-lib "$tube_out/desugar.json" \
    --output "$tube_out/desugar-dex" "$tube_libs/desugar_jdk_libs_nio-2.1.5.jar" \
    "$tube_libs/desugar_jdk_libs_configuration_nio-2.1.5.jar"
# Android 8+ loads all classes*.dex files natively. Keep L8 code in a separate DEX.
python3 "$tube_root/tools/pack-dex.py" "$tube_out/unsigned.apk" "$tube_out/dex" "$tube_out/desugar-dex"
python3 "$tube_root/tools/pack-jar-resources.py" "$tube_out/unsigned.apk" "${tube_dependencies[@]}"
"$TUBEBLOCK_BUILD_TOOLS/zipalign" -p 4 "$tube_out/unsigned.apk" "$tube_out/aligned.apk"
"$TUBEBLOCK_BUILD_TOOLS/apksigner" sign --ks "$TUBEBLOCK_KEYSTORE" --ks-key-alias "$tube_alias" \
    --ks-pass env:TUBEBLOCK_STORE_PASSWORD --key-pass env:TUBEBLOCK_KEY_PASSWORD \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
    --v4-signing-enabled false --out "$tube_out/TubeBlock-v$tube_version.apk" "$tube_out/aligned.apk"
"$TUBEBLOCK_BUILD_TOOLS/zipalign" -c 4 "$tube_out/TubeBlock-v$tube_version.apk"
"$TUBEBLOCK_BUILD_TOOLS/apksigner" verify --verbose "$tube_out/TubeBlock-v$tube_version.apk"
"$TUBEBLOCK_BUILD_TOOLS/aapt2" dump badging "$tube_out/TubeBlock-v$tube_version.apk"
unzip -tq "$tube_out/TubeBlock-v$tube_version.apk"
sha256sum "$tube_out/TubeBlock-v$tube_version.apk"
printf 'APK: %s\n' "$tube_out/TubeBlock-v$tube_version.apk"
