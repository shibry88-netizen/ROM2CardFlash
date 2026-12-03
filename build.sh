#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/android-sdk}
BT=$SDK/build-tools/34.0.0
PLAT=$SDK/platforms/android-34/android.jar
# 纯 Java 的 zstd 解码（super.img.zst），已裁剪到只含 zstd 与基础类
AC=libs/aircompressor-zstd.jar
# 卡刷包的 system.new.dat.br 需要的纯 Java brotli 解码器（约 96KB）
BR=libs/brotli-dec.jar
rm -rf build
mkdir -p build/classes build/dex build/gen
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLAT" --manifest app/src/main/AndroidManifest.xml -R build/res.zip --auto-add-overlay --java build/gen
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$PLAT" -cp "$AC:$BR" -d build/classes $(find app/src/main/java build/gen -name '*.java')
jar cf build/classes.jar -C build/classes .
"$BT/d8" --lib "$PLAT" --min-api 24 --output build/dex build/classes.jar "$AC" "$BR"
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -X ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
# 签名密钥不入库：默认放 $HOME/.rom2card/release.keystore，可用 ROM2CARD_KEYSTORE 覆盖。
# 不要重新生成密钥——签名变了，已安装的 v3.0/v3.1/v3.2 都无法覆盖升级。
KS=${ROM2CARD_KEYSTORE:-$HOME/.rom2card/release.keystore}
KS_PASS=${ROM2CARD_KS_PASS:-android}
KEY_PASS=${ROM2CARD_KEY_PASS:-android}
if [ ! -f "$KS" ]; then
  echo "缺少签名密钥: $KS" >&2
  echo "请把 release.keystore 放到该路径，或用 ROM2CARD_KEYSTORE=/path/to/release.keystore 指定。" >&2
  exit 1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:"$KS_PASS" --key-pass pass:"$KEY_PASS" \
  --out build/ROM2CardFlash.apk build/aligned.apk
"$BT/apksigner" verify build/ROM2CardFlash.apk
echo "OK: $PWD/build/ROM2CardFlash.apk"
