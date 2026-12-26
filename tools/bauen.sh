#!/usr/bin/env bash
# Baut die App und legt sie als ausgabe/Kass-Dateimanager-<Version>.apk ab.
#
# Android nimmt ein Update nur an, wenn es mit demselben Schlüssel signiert ist wie die installierte App. Der private
# Schlüssel steht deshalb nicht hier, sondern als Geheimnis SIGNING_KEY in den Einstellungen des Projekts. Fehlt er,
# entsteht nur eine Testversion mit einem Wegwerfschlüssel.
set -euo pipefail
cd "$(dirname "$0")/.."

arbeitsordner="$(mktemp -d)"
trap 'rm -rf "$arbeitsordner"' EXIT

export SIGNING_KEY_ALIAS="kass"
export SIGNING_STORE_FILE="$arbeitsordner/signatur.p12"
SIGNING_STORE_PASSWORD="$(openssl rand -hex 24)"
SIGNING_KEY_PASSWORD="$SIGNING_STORE_PASSWORD"
export SIGNING_STORE_PASSWORD SIGNING_KEY_PASSWORD

if [ -n "${SIGNING_KEY:-}" ]; then
    zusatz=""
    base64 --decode <<< "$SIGNING_KEY" > "$arbeitsordner/schluessel.der"
    openssl pkcs8 -inform DER -nocrypt -in "$arbeitsordner/schluessel.der" -out "$arbeitsordner/schluessel.pem"
    openssl pkcs12 -export -name "$SIGNING_KEY_ALIAS" -inkey "$arbeitsordner/schluessel.pem" \
        -in tools/signatur.crt -out "$SIGNING_STORE_FILE" -passout env:SIGNING_STORE_PASSWORD
else
    zusatz="-TEST"
    echo "::warning::Das Geheimnis SIGNING_KEY fehlt. Diese APK-Datei ist nur zum Testen gedacht."
    keytool -genkeypair -alias "$SIGNING_KEY_ALIAS" -keyalg EC -groupname secp256r1 -validity 30 \
        -dname "CN=Testversion" -storetype PKCS12 -keystore "$SIGNING_STORE_FILE" \
        -storepass:env SIGNING_STORE_PASSWORD
fi
unset SIGNING_KEY

# die Tests arbeiten mit Dateinamen, die Umlaute und andere Sonderzeichen enthalten
export LC_ALL=C.UTF-8
./gradlew --no-daemon --stacktrace testFossReleaseUnitTest assembleFossRelease

echo "== Tests ohne Gerät"
grep -hoE '<testsuite [^>]*' app/build/test-results/testFossReleaseUnitTest/*.xml \
    | sed -E 's/.* name="([^"]*)" tests="([^"]*)" skipped="([^"]*)" failures="([^"]*)" errors="([^"]*)".*/\1: \2 Tests, \4 Fehler/'

version="$(sed -n 's/^VERSION_NAME=//p' gradle.properties)"
mkdir -p ausgabe
cp app/build/outputs/apk/foss/release/*.apk "ausgabe/Kass-Dateimanager-$version$zusatz.apk"
