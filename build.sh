#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/android-sdk}
BT=$SDK/build-tools/34.0.0
PLAT=$SDK/platforms/android-34/android.jar
# 纯 Java 的 zstd 解码（super.img.zst），已裁剪到只含 zstd 与基础类
AC=libs/aircompressor-zstd.jar
rm -rf build
mkdir -p build/classes build/dex build/gen
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLAT" --manifest app/src/main/AndroidManifest.xml -R build/res.zip --auto-add-overlay --java build/gen
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$PLAT" -cp "$AC" -d build/classes $(find app/src/main/java build/gen -name '*.java')
jar cf build/classes.jar -C build/classes .
"$BT/d8" --lib "$PLAT" --min-api 24 --output build/dex build/classes.jar "$AC"
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -X ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
# 签名密钥放在 build/ 之外，保证每次构建签名一致，可直接覆盖升级安装
mkdir -p keystore
if [ ! -f keystore/release.keystore ]; then
  keytool -genkeypair -keystore keystore/release.keystore -storepass android -keypass android \
    -alias rom2card -dname "CN=ROM2CardFlash,O=ROM2CardFlash,C=CN" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null
fi
"$BT/apksigner" sign --ks keystore/release.keystore --ks-pass pass:android --key-pass pass:android \
  --out build/ROM2CardFlash.apk build/aligned.apk
"$BT/apksigner" verify build/ROM2CardFlash.apk
echo "OK: $PWD/build/ROM2CardFlash.apk"
