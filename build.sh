#!/usr/bin/env bash
# Orange Arcade — núcleo arcade libre MAME 2003-Plus (libretro),
# licencia MAME no comercial: app gratis, no se vende.
# Fuente: https://github.com/libretro/mame2003-plus-libretro
# Requiere JDK 17, Android SDK 35/build-tools 35 y NDK r26.
set -euo pipefail
cd "$(dirname "$0")"; ROOT="$PWD"; WORK="${WORK:-$ROOT/.build}"; mkdir -p "$WORK"
export PATH="$JAVA_HOME/bin:$PATH"
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64 x86}"
MAME_COMMIT="a5b964d727f9079fa15f1e86d4d24fa5e245d094" # antes de #2247, que rompe la compilación

# 0) Pruebas de lógica en JVM (respaldos, sets, salas): si fallan, no se compila
if [ -d tests ] && command -v javac >/dev/null; then
  echo "=== Pruebas de lógica (JVM) ==="
  rm -rf "$WORK/tests"; mkdir -p "$WORK/tests/src/com/zakponeck/orangearcade"
  cp app/src/main/java/com/zakponeck/orangearcade/Seguro.java \
     app/src/main/java/com/zakponeck/orangearcade/Respaldo.java \
     app/src/main/java/com/zakponeck/orangearcade/RomCheck.java \
     app/src/main/java/com/zakponeck/orangearcade/NetPlay.java \
     app/src/main/java/com/zakponeck/orangearcade/ArcadePlus.java \
     app/src/main/java/com/zakponeck/orangearcade/PadHidden.java \
     tests/ArcadeLogicTest.java "$WORK/tests/src/com/zakponeck/orangearcade/"
  javac -encoding UTF-8 -d "$WORK/tests/out" "$WORK/tests/src/com/zakponeck/orangearcade/"*.java
  java -cp "$WORK/tests/out" com.zakponeck.orangearcade.ArcadeLogicTest
fi

# 1) Núcleo (fuente pública, licencia en docs/LICENCIAS.md y assets)
if [ ! -d "$WORK/mame/.git" ]; then
  git clone https://github.com/libretro/mame2003-plus-libretro.git "$WORK/mame"
  git -C "$WORK/mame" checkout -q "$MAME_COMMIT"
fi
echo "MAME 2003-Plus $(git -C "$WORK/mame" rev-parse HEAD)"
cp "$WORK/mame/LICENSE.md" app/src/main/assets/LICENSE-MAME2003-Plus.txt
# armeabi-v7a: el CRC32 por hardware (target crc) truena el backend de clang;
# se desactiva esa ruta y usa tabla (idempotente)
sed -i 's/defined(__ARM_ARCH) && __ARM_ARCH >= 7/defined(__ARM_ARCH) \&\& __ARM_ARCH >= 99/' \
  "$WORK/mame/src/libretro-common/encodings/encoding_crc32.c" || true

# REUSE_LIBS=1: reutiliza libmame/liborange ya compiladas en .build/apk/lib
# (recompilar MAME satura una máquina compartida); sin eso, compila como siempre.
if [ "${REUSE_LIBS:-}" = "1" ]; then
  for ABI in $ABIS; do
    [ -f "$WORK/apk/lib/$ABI/libmame.so" ] && [ -f "$WORK/apk/lib/$ABI/liborange.so" ] || {
      echo "REUSE_LIBS=1 pero faltan librerías de $ABI en $WORK/apk/lib"; exit 1; }
  done
  echo "Reutilizando libmame/liborange existentes (sin recompilar MAME)"
else
rm -rf "$WORK/apk"; mkdir -p "$WORK/apk/lib"
for ABI in $ABIS; do
  echo "=== MAME 2003-Plus $ABI ==="
  EXTRA=""
  # armeabi-v7a: clang activa CRC32 ARMv8 y el backend truena; sin él usa tabla
  (cd "$WORK/mame/jni" && "$ANDROID_NDK_HOME/ndk-build" -j"$(nproc)" \
     APP_ABI="$ABI" APP_PLATFORM=android-24 APP_OPTIM=release NDK_PROJECT_PATH=. \
     APP_BUILD_SCRIPT=./Android.mk NDK_APPLICATION_MK=./Application.mk $EXTRA)
  mkdir -p "$WORK/apk/lib/$ABI"
  cp "$(find "$WORK/mame/jni/libs/$ABI" -name '*.so' | head -1)" "$WORK/apk/lib/$ABI/libmame.so"

  echo "=== Puente Orange $ABI ==="
  case "$ABI" in
    arm64-v8a) TRIPLE=aarch64-linux-android24;;
    armeabi-v7a) TRIPLE=armv7a-linux-androideabi24;;
    x86_64) TRIPLE=x86_64-linux-android24;;
    x86) TRIPLE=i686-linux-android24;;
  esac
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target="$TRIPLE" -O3 -DNDEBUG -fPIC -shared -Wl,-z,max-page-size=16384 \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    app/src/main/cpp/orange_bridge.c -o "$WORK/apk/lib/$ABI/liborange.so" -ldl -llog
  for so in "$WORK/apk/lib/$ABI"/*.so; do
    "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$so" || true
  done
done
fi

# FBNeo de verdad (arm64-v8a y armeabi-v7a): núcleo libretro oficial de
# libretro (buildbot), licencia no comercial en assets/LICENSE-FBNeo.txt.
# Se descarga por defecto (FBNEO=0 lo salta); si ya está en .build/fbneo-libs se reutiliza.
# En x86/x86_64 no entra (tamaño) y la app usa MAME sin ofrecer FBNeo.
if [ "${FBNEO:-1}" = "1" ]; then
  for ABI in arm64-v8a armeabi-v7a; do
    if [ ! -f "$WORK/fbneo-libs/$ABI/libfbneo.so" ]; then
      mkdir -p "$WORK/fbneo-libs/$ABI"
      echo "Descargando FBNeo $ABI (buildbot libretro)…"
      curl -fsSL -o "$WORK/fbneo-$ABI.zip" \
        "https://buildbot.libretro.com/nightly/android/latest/$ABI/fbneo_libretro_android.so.zip"
      python3 - "$WORK/fbneo-$ABI.zip" "$WORK/fbneo-libs/$ABI/libfbneo.so" <<'PYEOF'
import zipfile,sys,shutil
z=zipfile.ZipFile(sys.argv[1])
name=[n for n in z.namelist() if n.endswith(".so")][0]
with z.open(name) as src, open(sys.argv[2],"wb") as dst: shutil.copyfileobj(src,dst)
PYEOF
    fi
  done
  if [ ! -f "$WORK/fbneo-libs/LICENSE.md" ]; then
    curl -fsSL -o "$WORK/fbneo-libs/LICENSE.md" \
      "https://raw.githubusercontent.com/finalburnneo/FBNeo/master/src/license.txt" || true
  fi
fi
for ABI in $ABIS; do
  if [ -f "$WORK/fbneo-libs/$ABI/libfbneo.so" ]; then
    cp "$WORK/fbneo-libs/$ABI/libfbneo.so" "$WORK/apk/lib/$ABI/libfbneo.so"
    echo "FBNeo incluido en $ABI"
  fi
done
if [ -f "$WORK/fbneo-libs/LICENSE.md" ]; then
  cp "$WORK/fbneo-libs/LICENSE.md" app/src/main/assets/LICENSE-FBNeo.txt || true
fi

# 7z: Commons Compress + XZ (Apache-2.0 / dominio público XZ), solo importar .7z
mkdir -p "$WORK/jars"
[ -f "$WORK/jars/commons-compress.jar" ] || curl -fsSL -o "$WORK/jars/commons-compress.jar" \
  https://repo1.maven.org/maven2/org/apache/commons/commons-compress/1.26.2/commons-compress-1.26.2.jar
[ -f "$WORK/jars/xz.jar" ] || curl -fsSL -o "$WORK/jars/xz.jar" \
  https://repo1.maven.org/maven2/org/tukaani/xz/1.9/xz-1.9.jar

# 2) Recursos + Java -> dex
BT="$ANDROID_HOME/build-tools/35.0.0"; PLATFORM="$ANDROID_HOME/platforms/android-35/android.jar"
rm -rf "$WORK/classes" "$WORK/gen"; mkdir -p "$WORK/classes"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$PLATFORM" \
  --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets "$WORK/res.zip" \
  --java "$WORK/gen" --min-sdk-version 24 --target-sdk-version 35
find app/src/main/java "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM:$WORK/jars/commons-compress.jar:$WORK/jars/xz.jar" -d "$WORK/classes" @"$WORK/sources.txt"
"$BT/d8" --lib "$PLATFORM" --min-api 24 --output "$WORK" $(find "$WORK/classes" -name '*.class') "$WORK/jars/commons-compress.jar" "$WORK/jars/xz.jar"

# 3) Empaquetar (resources.arsc sin comprimir; .so comprimidas y extraídas
#    al instalar con extractNativeLibs=true), alinear y firmar
cp "$WORK/unsigned.apk" "$WORK/orange.apk"
(cd "$WORK" && zip -q orange.apk classes.dex && zip -q -r orange.apk apk/lib)
python3 - "$WORK" <<'PY'
import zipfile, shutil, sys, os
os.chdir(sys.argv[1])
src=zipfile.ZipFile('orange.apk'); out=zipfile.ZipFile('orange2.apk','w',zipfile.ZIP_DEFLATED)
for item in src.infolist():
    name=item.filename[4:] if item.filename.startswith('apk/') else item.filename
    comp=zipfile.ZIP_STORED if name=='resources.arsc' else zipfile.ZIP_DEFLATED
    lvl=9 if name.endswith('.so') else 6
    out.writestr(zipfile.ZipInfo(name),src.read(item.filename),compress_type=comp,compresslevel=lvl)
out.close(); src.close(); shutil.move('orange2.apk','orange.apk')
PY
"$BT/zipalign" -f -p 4 "$WORK/orange.apk" "$WORK/orange-aligned.apk"
KEYSTORE="${ORANGE_KEYSTORE:-$HOME/workspace/orange-arcade-signing/orange-arcade.p12}"
if [ -n "${ORANGE_KEYSTORE_PASSWORD:-}" ]; then PASS="$ORANGE_KEYSTORE_PASSWORD"
else PASS="$(cat "$HOME/workspace/orange-arcade-signing/password.txt")"; fi
VERSION="$(grep -o 'android:versionName="[^"]*"' app/src/main/AndroidManifest.xml | cut -d'"' -f2)"
OUT="$ROOT/Orange-Arcade-v$VERSION.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-type PKCS12 --ks-pass "pass:$PASS" \
  --out "$OUT" "$WORK/orange-aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT" | head -3
ls -la "$OUT"
unzip -l "$OUT" | grep -E "lib/.*\.so" || true
echo "OK $OUT"
