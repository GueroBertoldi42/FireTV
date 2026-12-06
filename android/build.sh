#!/bin/bash
# Compila la app "Inicio" sin Gradle: aapt2 → javac → d8 → zipalign → apksigner.
# Uso: android/build.sh [versión]      (ej. android/build.sh 1.0.1)
# Variables:
#   ANDROID_SDK  carpeta del SDK (por defecto ../../tools/android-sdk junto al repo)
#   JAVA_HOME    JDK 17
#   KEYSTORE     llave de firma (por defecto ../../tools/firetv-release.jks). ¡No se sube a git!
#   REMOTE_URL   dónde vive el diseño (GitHub Pages)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; REPO="$(dirname "$HERE")"
TOOLS="${TOOLS:-$(cd "$REPO/.." && pwd)/tools}"
SDK="${ANDROID_SDK:-$TOOLS/android-sdk}"
export JAVA_HOME="${JAVA_HOME:-$TOOLS/jdk/Contents/Home}"
BT="$SDK/build-tools/34.0.0"; JAR="$SDK/platforms/android-34/android.jar"
KEYSTORE="${KEYSTORE:-$TOOLS/firetv-release.jks}"; KSPASS_FILE="${KEYSTORE%.jks}.pass"
REMOTE_URL="${REMOTE_URL:-$(cat "$REPO/android/remote-url.txt")}"
VERSION="${1:-$(cat "$REPO/android/version.txt")}"
CODE=$(echo "$VERSION" | awk -F. '{printf "%d", $1*10000+$2*100+$3}')
OUT="$REPO/android/build"; rm -rf "$OUT"; mkdir -p "$OUT"/{gen,classes,src,assets/web}

# llave de firma: se crea una sola vez y se guarda FUERA del repo
if [ ! -f "$KEYSTORE" ]; then
  openssl rand -hex 16 > "$KSPASS_FILE"; chmod 600 "$KSPASS_FILE"
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -alias inicio -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$(cat "$KSPASS_FILE")" -keypass "$(cat "$KSPASS_FILE")" -dname "CN=Inicio Fire TV" >/dev/null
  chmod 600 "$KEYSTORE"; echo "• Llave nueva en $KEYSTORE (respáldala: sin ella no se puede actualizar la app)"
fi

# diseño incluido para cuando no hay internet
cp -R "$REPO/docs/index.html" "$REPO/docs/bg" "$OUT/assets/web/"

# fuentes con la URL y versión
cp -R "$HERE/src/." "$OUT/src/"
sed -i '' "s#@REMOTE_URL@#$REMOTE_URL#" "$OUT/src/app/firetv/home/MainActivity.java"
cat > "$OUT/src/app/firetv/home/BuildInfo.java" <<EOF
package app.firetv.home;
final class BuildInfo { static final String VERSION = "$VERSION"; }
EOF

"$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$JAR" --manifest "$HERE/AndroidManifest.xml" -R "$OUT/res.zip" -A "$OUT/assets" \
  --java "$OUT/gen" --min-sdk-version 25 --target-sdk-version 30 --version-code "$CODE" --version-name "$VERSION" --auto-add-overlay
find "$OUT/src" "$OUT/gen" -name '*.java' | sed 's/.*/"&"/' > "$OUT/sources.txt"
if ! "$JAVA_HOME/bin/javac" -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR" -d "$OUT/classes" "@$OUT/sources.txt" 2> "$OUT/javac.log"; then
  cat "$OUT/javac.log"; echo "✗ javac falló"; exit 1
fi
(cd "$OUT/classes" && zip -q -r ../classes.jar .)
"$BT/d8" --min-api 25 --lib "$JAR" --output "$OUT" "$OUT/classes.jar"
(cd "$OUT" && zip -q -j base.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$KSPASS_FILE" --out "$OUT/Inicio-$VERSION.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/Inicio-$VERSION.apk"
echo "✓ $OUT/Inicio-$VERSION.apk ($(du -h "$OUT/Inicio-$VERSION.apk" | cut -f1)) → $REMOTE_URL"
