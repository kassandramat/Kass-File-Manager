#!/usr/bin/env bash
# Prüft eine fertige APK-Datei: Sie darf nur die Berechtigungen aus erlaubte-berechtigungen.txt haben. Vor allem darf
# keine für den Netzwerkzugriff dazukommen, auch nicht unbemerkt durch eine neue Version einer Bibliothek.
set -euo pipefail
cd "$(dirname "$0")/.."

apk="$1"
android="${ANDROID_HOME:?}"
werkzeuge="$(ls -d "$android"/build-tools/* | sort -V | tail -1)"

echo "== App"
"$werkzeuge/aapt2" dump badging "$apk" | grep -E "^(package|application-label:|application-label-de:|launchable-activity|minSdk|targetSdk)"

echo "== Berechtigungen"
"$werkzeuge/aapt2" dump permissions "$apk" | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | sort -u | tee /tmp/berechtigungen.txt
if ! unerlaubt="$(comm -23 /tmp/berechtigungen.txt <(sort -u tools/erlaubte-berechtigungen.txt))" || [ -n "$unerlaubt" ]; then
    echo "::error::Die App hat unerwartete Berechtigungen: $(echo $unerlaubt)"
    exit 1
fi

echo "== Kein Backup durch Android"
"$werkzeuge/aapt2" dump xmltree --file AndroidManifest.xml "$apk" | grep -E "allowBackup|fullBackupContent|dataExtractionRules"
"$werkzeuge/aapt2" dump xmltree --file AndroidManifest.xml "$apk" | grep -q "allowBackup(0x01010280)=false"

echo "== Angepasste App-Kennung in der Bibliothek"
unzip -p "$apk" "classes*.dex" > /tmp/classes.dex
if grep -aq "yfissof" /tmp/classes.dex; then
    echo "::error::Die Bibliothek prüft noch auf die Kennung von Fossify, siehe AppIdVisitorFactory in app/build.gradle.kts"
    exit 1
fi
echo "ok"

echo "== Signatur"
"$werkzeuge/apksigner" verify --print-certs "$apk" | grep -E "DN|SHA-256" | tee /tmp/signatur.txt
if [[ "$apk" == *-TEST.apk ]]; then
    echo "Testversion mit Wegwerfschlüssel"
else
    # nur mit dem Schlüssel zu diesem Zertifikat nimmt Android die Datei als Update an
    erwartet="$(openssl x509 -in tools/signatur.crt -outform DER | sha256sum | cut -d ' ' -f 1)"
    if ! grep -q "$erwartet" /tmp/signatur.txt; then
        echo "::error::Die App ist nicht mit dem Schlüssel zu tools/signatur.crt signiert"
        exit 1
    fi
    echo "ok, passt zu tools/signatur.crt"
fi
sha256sum "$apk"
