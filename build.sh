#!/bin/sh
set -e
ROOT=/workspace/DateWeatherWidget
PROTO=$ROOT/proto
BUILD=$ROOT/build
JAVA_HOME=/usr/lib/jvm/java-25-openjdk-arm64
export JAVA_HOME
export PATH=$JAVA_HOME/bin:$PATH
AAPT2=/root/.gradle/caches/9.9.3/transforms/306ae06c3b28c720f63a9699b0e21021/transformed/aapt2-9.5.3-16666295-linux_arm64/aapt2
ANDROID_JAR=/workspace/android-sdk/platforms/android-35/android.jar
D8_JAR=/opt/android-sdk/build-tools/36.0.0/lib/d8.jar
APKSIGNER_JAR=/opt/android-sdk/build-tools/36.0.0/lib/apksigner.jar
KEYSTORE=$ROOT/debug.keystore

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo "[1/6] aapt2 compile"
"$AAPT2" compile --dir "$PROTO/res" -o "$BUILD/res.zip"

echo "[2/6] aapt2 link"
"$AAPT2" link -I "$ANDROID_JAR" --manifest "$PROTO/AndroidManifest.xml" \
  --java "$BUILD/gen" -o "$BUILD/unsigned.apk" "$BUILD/res.zip"

echo "[3/6] javac"
javac -source 8 -target 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d "$BUILD/classes" \
  "$BUILD/gen/com/eta/dateweather/R.java" \
  "$PROTO"/src/com/eta/dateweather/*.java

echo "[4/6] d8"
java -Xmx1g -cp "$D8_JAR" com.android.tools.r8.D8 --lib "$ANDROID_JAR" --min-api 28 \
  --output "$BUILD/dex" "$BUILD"/classes/com/eta/dateweather/*.class

echo "[5/6] package dex"
cp "$BUILD/unsigned.apk" "$BUILD/unsigned_with_dex.apk"
(cd "$BUILD/dex" && zip -q -u "$BUILD/unsigned_with_dex.apk" classes.dex)

if [ ! -f "$KEYSTORE" ]; then
  echo "[6/6] generate debug keystore"
  keytool -genkeypair -keystore "$KEYSTORE" -alias debug -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass android -keypass android \
    -dname "CN=DateWeatherWidget Debug,O=Eta,C=CN" >/dev/null 2>&1
fi

echo "[6/6] apksigner sign"
java -jar "$APKSIGNER_JAR" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$ROOT/DateWeatherWidget.apk" "$BUILD/unsigned_with_dex.apk"

echo "[verify]"
java -jar "$APKSIGNER_JAR" verify --verbose "$ROOT/DateWeatherWidget.apk"
ls -la "$ROOT/DateWeatherWidget.apk"
