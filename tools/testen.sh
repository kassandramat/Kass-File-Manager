#!/usr/bin/env bash
# Startet ein simuliertes Android-Gerät mit SD-Karte und lässt darauf den Test aus testen.py laufen.
# Gedacht für die Rechner von GitHub (Linux mit KVM). Aufruf: testen.sh <APK-Datei>
set -euo pipefail
cd "$(dirname "$0")/.."

apk="$1"
export ANDROID_HOME="${ANDROID_HOME:?}"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME="${RUNNER_TEMP:-/tmp}/avd"
mkdir -p "$ANDROID_AVD_HOME" testbilder

# das neueste normale Systemabbild, damit der Test zu aktuellen Geräten passt
abbild="$(sdkmanager --list 2>/dev/null | grep -oE 'system-images;android-[0-9.]+;google_apis;x86_64' | sort -t- -k3 -V -u | tail -1)"
echo "Systemabbild: $abbild"
yes 2>/dev/null | sdkmanager --install emulator platform-tools "$abbild" > /dev/null || true
echo no | avdmanager create avd --force --name test --package "$abbild" --device pixel_tablet > /dev/null

mksdcard -l KARTE 1024M "$ANDROID_AVD_HOME/sd.img"
emulator -avd test -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect \
    -memory 4096 -cores 4 -writable-system -sdcard "$ANDROID_AVD_HOME/sd.img" > emulator.log 2>&1 &
trap 'adb emu kill > /dev/null 2>&1 || true; tail -5 emulator.log' EXIT

timeout 300 adb wait-for-device
timeout 420 bash -c 'until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]; do sleep 3; done'
echo "Android $(adb shell getprop ro.build.version.release) (API $(adb shell getprop ro.build.version.sdk)) ist gestartet"

python3 tools/testen.py "$apk"
