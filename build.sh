#!/bin/zsh
set -euo pipefail

ROOT="$HOME/ShiyinAndroid"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
AAPT2="$BT/aapt2"
D8="$BT/d8"
ZIPALIGN="$BT/zipalign"
APKSIGNER="$BT/apksigner"
KEYSTORE="$ROOT/keystore/shiyin.jks"
STOREPASS="shiyin123456"

if [[ ! -x "$AAPT2" ]]; then
  echo "找不到 Android build-tools: $BT" >&2
  exit 1
fi

rm -rf "$ROOT/build"
mkdir -p "$ROOT/build/gen" "$ROOT/build/classes" "$ROOT/build/dex" "$ROOT/build/lib"

echo "==> 编译资源"
"$AAPT2" compile --dir "$ROOT/app/res" -o "$ROOT/build/resources.zip"

echo "==> 链接资源"
"$AAPT2" link \
  -o "$ROOT/build/app-unsigned.apk" \
  -I "$PLATFORM" \
  --manifest "$ROOT/app/AndroidManifest.xml" \
  -R "$ROOT/build/resources.zip" \
  --java "$ROOT/build/gen" \
  --min-sdk-version 29 \
  --target-sdk-version 34 \
  --version-code 1 \
  --version-name 1.0 \
  --auto-add-overlay

echo "==> 编译 Java"
find "$ROOT/app/src" "$ROOT/build/gen" -name '*.java' > "$ROOT/build/sources.txt"
javac -encoding UTF-8 -source 11 -target 11 -Xlint:-options \
  -cp "$PLATFORM:$ROOT/libs/lamejni.jar" \
  -d "$ROOT/build/classes" \
  @"$ROOT/build/sources.txt"

jar --create --file "$ROOT/build/classes.jar" -C "$ROOT/build/classes" .

echo "==> D8 生成 dex"
"$D8" --min-api 29 --lib "$PLATFORM" --output "$ROOT/build/dex" \
  "$ROOT/build/classes.jar" "$ROOT/libs/lamejni.jar"

echo "==> 打包 APK"
cp "$ROOT/build/app-unsigned.apk" "$ROOT/build/app.apk"
( cd "$ROOT/build/dex" && zip -q ../app.apk classes.dex )

for abi in arm64-v8a armeabi-v7a x86 x86_64; do
  mkdir -p "$ROOT/build/lib/$abi"
  cp "$ROOT/native/$abi/liblamejni.so" "$ROOT/build/lib/$abi/"
  cp "$ROOT/native/$abi/liblame.so" "$ROOT/build/lib/$abi/"
done
( cd "$ROOT/build" && zip -q app.apk lib/arm64-v8a/liblamejni.so lib/arm64-v8a/liblame.so \
    lib/armeabi-v7a/liblamejni.so lib/armeabi-v7a/liblame.so \
    lib/x86/liblamejni.so lib/x86/liblame.so \
    lib/x86_64/liblamejni.so lib/x86_64/liblame.so )

"$ZIPALIGN" -f -p 4 "$ROOT/build/app.apk" "$ROOT/build/app-aligned.apk"

if [[ ! -f "$KEYSTORE" ]]; then
  echo "==> 生成签名证书"
  mkdir -p "$ROOT/keystore"
  keytool -genkeypair -v -keystore "$KEYSTORE" -alias shiyin \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$STOREPASS" -keypass "$STOREPASS" \
    -dname "CN=Shiyin, OU=Personal, O=Shiyin, L=Beijing, ST=Beijing, C=CN" >/dev/null
fi

echo "==> 签名 APK"
"$APKSIGNER" sign \
  --ks "$KEYSTORE" --ks-key-alias shiyin \
  --ks-pass "pass:$STOREPASS" --key-pass "pass:$STOREPASS" \
  --out "$ROOT/拾音.apk" \
  "$ROOT/build/app-aligned.apk"

"$APKSIGNER" verify --print-certs "$ROOT/拾音.apk" >/dev/null
echo "==> 完成：$ROOT/拾音.apk"
ls -lh "$ROOT/拾音.apk"
#by caleb qq：3366179529 欢迎修改