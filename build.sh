#!/usr/bin/env bash
# OxFlow Android build without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"
TOOLS="${OXFLOW_TOOLS:-$HOME/workspace/private-dashboard-app/tools}"
JAVA_HOME="$TOOLS/jdk-17.0.21.1+2"
SDK="$TOOLS/android-sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
VER="${1:-1.1.6}"
VC="${2:-17}"


# fetch dependency binaries from Maven Central if missing
mkdir -p deps
M=https://repo1.maven.org/maven2
fetch(){ [ -f "deps/$1" ] || curl -fsSL -o "deps/$1" "$2"; }
for a in library ffmpeg common; do
  fetch "$a-0.18.1.aar" "$M/io/github/junkfood02/youtubedl-android/$a/0.18.1/$a-0.18.1.aar"
done
fetch kotlin-stdlib-1.7.22.jar "$M/org/jetbrains/kotlin/kotlin-stdlib/1.7.22/kotlin-stdlib-1.7.22.jar"
for j in core databind annotations; do
  fetch "jackson-$j-2.11.1.jar" "$M/com/fasterxml/jackson/core/jackson-$j/2.11.1/jackson-$j-2.11.1.jar"
done
fetch commons-io-2.5.jar "$M/commons-io/commons-io/2.5/commons-io-2.5.jar"
fetch commons-compress-1.12.jar "$M/org/apache/commons/commons-compress/1.12/commons-compress-1.12.jar"

# bundled engine: pinned yt-dlp release (public content, no login)
YTDLP_VER=2026.12.12
YTDLP_SHA=64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf
if [ ! -f app/res/raw/ytdlp ] || [ "$(sha256sum app/res/raw/ytdlp | cut -d' ' -f1)" != "$YTDLP_SHA" ]; then
  mkdir -p app/res/raw
  curl -fsSL -o app/res/raw/ytdlp "https://github.com/yt-dlp/yt-dlp/releases/download/$YTDLP_VER/yt-dlp"
  [ "$(sha256sum app/res/raw/ytdlp | cut -d' ' -f1)" = "$YTDLP_SHA" ] || { echo "yt-dlp hash mismatch"; exit 1; }
fi

rm -rf build && mkdir -p build/classes build/dex build/gen dist build/aar
for a in library ffmpeg common; do unzip -oq deps/$a-0.18.1.aar -d build/aar/$a; done

echo "== resources =="
"$BT/aapt2" compile --dir app/res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
  --manifest app/AndroidManifest.xml --java build/gen \
  --extra-packages com.yausername.youtubedl_android:com.yausername.ffmpeg \
  --version-code "$VC" --version-name "$VER" build/res.zip

echo "== compile =="
CP="build/aar/library/classes.jar:build/aar/ffmpeg/classes.jar:build/aar/common/classes.jar:deps/kotlin-stdlib-1.7.22.jar:deps/jackson-databind-2.11.1.jar:deps/jackson-core-2.11.1.jar:deps/jackson-annotations-2.11.1.jar:deps/commons-io-2.5.jar:deps/commons-compress-1.12.jar"
javac -source 8 -target 8 -cp "$ANDROID_JAR:$CP" -encoding UTF-8 \
  -d build/classes $(find build/gen -name '*.java') app/src/com/oxflow/android/MainActivity.java app/src/com/oxflow/android/DownloadService.java app/src/com/oxflow/android/MotionLogic.java app/src/com/oxflow/android/AnonymousStats.java

echo "== dex =="
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') \
  build/aar/library/classes.jar build/aar/ffmpeg/classes.jar build/aar/common/classes.jar \
  deps/kotlin-stdlib-1.7.22.jar deps/jackson-databind-2.11.1.jar \
  deps/jackson-core-2.11.1.jar deps/jackson-annotations-2.11.1.jar deps/commons-io-2.5.jar deps/commons-compress-1.12.jar

echo "== native libs (arm64 only) + dex into apk =="
mkdir -p build/pkg/lib/arm64-v8a
cp build/aar/library/jni/arm64-v8a/*.so build/pkg/lib/arm64-v8a/
cp build/aar/ffmpeg/jni/arm64-v8a/*.so build/pkg/lib/arm64-v8a/
cp build/dex/classes*.dex build/pkg/
cd build/pkg && zip -q -r ../unsigned.apk classes*.dex lib && cd ../..

"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
if [ ! -f oxflow-android.keystore ]; then
  PASS=$(head -c 24 /dev/urandom | base64 | tr -d '/+=')
  printf %s "$PASS" > .keystore-pass && chmod 600 .keystore-pass
  keytool -genkeypair -keystore oxflow-android.keystore -alias oxflow \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=OxFlow Android" >/dev/null 2>&1
fi
PASS="$(cat .keystore-pass)"
"$BT/apksigner" sign --ks oxflow-android.keystore --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --out "dist/OxFlow-Android-v$VER.apk" build/aligned.apk
"$BT/apksigner" verify --verbose "dist/OxFlow-Android-v$VER.apk" | head -4 || true
"$BT/aapt2" dump badging "dist/OxFlow-Android-v$VER.apk" | head -6 || true
ls -lh "dist/OxFlow-Android-v$VER.apk"; sha256sum "dist/OxFlow-Android-v$VER.apk"
