#!/bin/bash
# 不用 Gradle 的打包流程：aapt2 -> javac(R) -> kotlinc -> R8 -> zip -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"

SDK=${SDK:-/opt/android-sdk}
BT=$SDK/build-tools/35.0.0
KOTLINC=${KOTLINC:-/opt/kotlinc}
JAR=$SDK/platforms/android-35/android.jar
RESJAR=${RESJAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
OUT=$(pwd)/build_manual

for f in "$JAR" "$BT/lib/d8.jar" "$KOTLINC/bin/kotlinc"; do
    [ -e "$f" ] || { echo "缺少 $f"; exit 1; }
done

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/flat"

echo "[1/6] 编译资源"
aapt2 compile --dir app/src/main/res -o "$OUT/flat"
aapt2 link -o "$OUT/base.apk" \
    -I "$RESJAR" \
    --manifest app/src/main/AndroidManifest.xml \
    "$OUT"/flat/*.flat \
    --java "$OUT/gen" \
    --min-sdk-version 30 --target-sdk-version 34 \
    --version-code 5 --version-name 1.4

echo "[2/6] 编译 R.java"
find "$OUT/gen" -name '*.java' > "$OUT/r.txt"
javac -nowarn -Xlint:-options -source 17 -target 17 -classpath "$JAR" \
    -d "$OUT/classes" "@$OUT/r.txt"

echo "[3/6] 编译 Kotlin"
"$KOTLINC/bin/kotlinc" \
    -classpath "$JAR:$OUT/classes" \
    -jvm-target 17 \
    -nowarn \
    -d "$OUT/classes" \
    app/src/main/java/com/janus/lanfile/MainActivity.kt

echo "[4/6] dex（R8 收缩）"
CLS=$(find "$OUT/classes" -name '*.class')
java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 \
    --release --min-api 30 --lib "$JAR"\
    --output "$OUT/dex" \
    --pg-conf app/proguard-rules.pro \
    $CLS "$KOTLINC/lib/kotlin-stdlib.jar"

echo "[5/6] 组装 APK"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)
/usr/bin/zipalign -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[6/6] 签名"
KS=debug.keystore
if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -alias androiddebugkey \
        -storepass android -keypass android -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
rm -f "$OUT/final.apk"
java -jar "$BT/lib/apksigner.jar" sign \
    --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --v1-signing-enabled false --v2-signing-enabled true --out "$OUT/final.apk" "$OUT/aligned.apk"
java -jar "$BT/lib/apksigner.jar" verify "$OUT/final.apk"

echo
echo "产物：$OUT/final.apk"
ls -l "$OUT/final.apk" | awk '{printf "体积：%.1f KB\n", $5/1024}'
