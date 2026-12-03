#!/usr/bin/env bash
# Bina File Viewer desktop: javac + jar + jpackage. Guna dalam CI Windows (Git Bash) atau Linux untuk ujian.
#   VERSION=1.0.N ./build.sh              -> dist/FileViewer (app-image) + FileViewer-Windows.zip
#   INSTALLER=1 VERSION=... ./build.sh    -> juga cuba bina FileViewer-Setup.exe (perlu WiX)
#   LOCAL_JARS="a.jar:b.jar"              -> guna jar tempatan dan bukan Maven Central (ujian sandbox)
set -euo pipefail
cd "$(dirname "$0")"
VERSION="${VERSION:-1.0.0}"
PDFBOX="${PDFBOX_VERSION:-2.0.27}"
OUT=build
rm -rf "$OUT" dist
mkdir -p "$OUT/classes" "$OUT/lib" dist

if [ -n "${LOCAL_JARS:-}" ]; then
  IFS=':' read -ra JARS <<< "$LOCAL_JARS"
  for j in "${JARS[@]}"; do cp "$j" "$OUT/lib/"; done
else
  M=https://repo1.maven.org/maven2
  curl -fsSL --retry 3 -o "$OUT/lib/pdfbox-$PDFBOX.jar"   "$M/org/apache/pdfbox/pdfbox/$PDFBOX/pdfbox-$PDFBOX.jar"
  curl -fsSL --retry 3 -o "$OUT/lib/fontbox-$PDFBOX.jar"  "$M/org/apache/pdfbox/fontbox/$PDFBOX/fontbox-$PDFBOX.jar"
  curl -fsSL --retry 3 -o "$OUT/lib/commons-logging-1.2.jar" "$M/commons-logging/commons-logging/1.2/commons-logging-1.2.jar"
fi

case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=';' ;; *) SEP=':' ;; esac
CP=$(ls "$OUT"/lib/*.jar | tr '\n' "$SEP")
javac -encoding UTF-8 -Xlint:-deprecation --release 17 -cp "$CP" -d "$OUT/classes" $(find src -name '*.java')
cp -r res/fonts "$OUT/classes/fonts"
cp res/icon.png "$OUT/classes/icon.png"
cp res/logo.png "$OUT/classes/logo.png"
echo "$VERSION" > "$OUT/classes/version.txt"

printf 'Main-Class: com.elena.fileviewer.Main\n' > "$OUT/manifest.txt"
jar --create --file "$OUT/lib/fileviewer.jar" --manifest "$OUT/manifest.txt" -C "$OUT/classes" .

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) ICON=res/icon.ico; WIN=1 ;;
  *) ICON=res/icon.png; WIN=0 ;;
esac

COMMON=(--name FileViewer --app-version "$VERSION" --vendor "Elena" --description "PDF viewer, editor and organizer"
        --input "$OUT/lib" --main-jar fileviewer.jar --main-class com.elena.fileviewer.Main
        --icon "$ICON" --java-options "-Xmx1536m" --java-options "-Dfile.encoding=UTF-8")

jpackage --type app-image "${COMMON[@]}" --dest dist
( cd dist && if [ "$WIN" = 1 ]; then powershell -NoProfile -Command "Compress-Archive -Path FileViewer -DestinationPath FileViewer-Windows.zip -Force"; else zip -qr FileViewer-Windows.zip FileViewer; fi )

if [ "${INSTALLER:-0}" = 1 ] && [ "$WIN" = 1 ]; then
  printf 'extension=pdf\nmime-type=application/pdf\ndescription=PDF Document\nicon=res/icon.ico\n' > "$OUT/pdf-assoc.properties"
  jpackage --type exe "${COMMON[@]}" --file-associations "$OUT/pdf-assoc.properties" --win-menu --win-shortcut --win-dir-chooser --win-per-user-install --dest dist-installer
  mv dist-installer/*.exe dist/FileViewer-Setup.exe
fi
ls -la dist
