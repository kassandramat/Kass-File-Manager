#!/usr/bin/env bash
# Startet ein simuliertes Android-Gerät mit SD-Karte und lässt darauf den Test aus testen.py laufen.
# Gedacht für die Rechner von GitHub (Linux mit KVM). Aufruf: testen.sh <APK-Datei> <oberflaeche|papierkorb|usb>
set -euo pipefail
cd "$(dirname "$0")/.."

apk="$1"
teil="$2"
export ANDROID_HOME="${ANDROID_HOME:?}"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME="${RUNNER_TEMP:-/tmp}/avd"
export USB_NUMMER=99
mkdir -p "$ANDROID_AVD_HOME" testbilder

warte_auf_start() {
    timeout 300 adb wait-for-device
    timeout 420 bash -c 'until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]; do sleep 3; done'
    # Bei neueren Systemabbildern stürzt die Anzeige ab, wenn die Gestensteuerung die Farbe des Hintergrunds misst.
    # Mit den drei Tasten am unteren Rand passiert das nicht. Bis dahin starten Teile des Systems immer wieder neu.
    local ruhig=0 anzeige="" vorher="" tasten="com.android.internal.systemui.navbar.threebutton"
    for _ in $(seq 100); do
        sleep 2
        anzeige="$(adb shell pidof surfaceflinger 2>/dev/null | tr -d '\r' || true)"
        if ! adb shell cmd overlay list 2>/dev/null | grep -qF "[x] $tasten"; then
            adb shell cmd overlay enable "$tasten" > /dev/null 2>&1 || true
            ruhig=0
        elif [ -n "$anzeige" ] && [ "$anzeige" = "$vorher" ] \
            && adb shell "settings get global device_name && pm path android && sm list-volumes" > /dev/null 2>&1; then
            ruhig=$((ruhig + 1))
        else
            ruhig=0
        fi
        vorher="$anzeige"
        if [ "$ruhig" -ge 15 ]; then
            return 0
        fi
    done
    echo "::warning::Das simulierte Gerät läuft nicht stabil"
}

# Nach einem Neustart bricht die Verbindung manchmal noch einmal ab.
als_root() {
    for _ in $(seq 10); do
        timeout 60 adb wait-for-device || true
        adb root > /dev/null 2>&1 || true
        sleep 4
        timeout 60 adb wait-for-device || true
        if [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ]; then
            return 0
        fi
    done
    echo "::warning::Kein Root-Zugriff auf das simulierte Gerät"
}

neu_starten() {
    for _ in $(seq 5); do
        if adb reboot; then
            break
        fi
        sleep 5
    done
    sleep 10
    warte_auf_start
}

# Android behandelt nur Laufwerke als USB-Stick, die in dieser Liste stehen. Das simulierte Gerät hat keinen Eintrag
# dafür, deshalb kommt einer für ein virtuelles Laufwerk dazu. Es wird erst im Test angeschlossen.
usb_vorbereiten() {
    als_root
    adb remount || true
    neu_starten
    als_root
    adb remount || true
    local liste
    liste="$(adb shell 'ls /vendor/etc/fstab.ranchu /vendor/etc/fstab.* 2>/dev/null | head -1' | tr -d '\r')"
    adb shell "echo '/devices/virtual/block/loop$USB_NUMMER auto auto defaults voldmanaged=usb:auto' >> $liste; tail -4 $liste"
    neu_starten
    als_root
    adb shell setenforce 0

    cat > /tmp/loop_anlegen.c <<'C'
#include <fcntl.h>
#include <linux/loop.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
int main(int argc, char **argv) {
    int fd = open("/dev/loop-control", O_RDWR);
    int nummer = ioctl(fd, LOOP_CTL_ADD, atoi(argv[1]));
    if (nummer < 0) perror("loop");
    return nummer < 0;
}
C
    gcc -static -o /tmp/loop_anlegen /tmp/loop_anlegen.c
    truncate -s 64M /tmp/usb.img
    mkfs.vfat -n STICK /tmp/usb.img > /dev/null
    adb push /tmp/loop_anlegen /tmp/usb.img /data/local/tmp/
    adb shell chmod 755 /data/local/tmp/loop_anlegen
}

# Unter Android 17 (android-37.0) besteht die App dieselben Prüfungen, aber der Simulator stürzt beim Wechsel zu einem
# zweiten Bildschirm ab: Sein Grafiktreiber bricht ab, sobald Android ein Vorschaubild der verlassenen App speichert.
abbild="${ABBILD:-system-images;android-36;google_apis;x86_64}"
yes 2>/dev/null | sdkmanager --install emulator platform-tools "$abbild" > /dev/null || true
echo "Systemabbild: $abbild"
echo no | avdmanager create avd --force --name test --package "$abbild" --device pixel_tablet > /dev/null

# der voreingestellte Speicher ist schon mit dem System fast voll
einstellungen="$ANDROID_AVD_HOME/test.avd/config.ini"
sed -i '/^disk.dataPartition.size/d' "$einstellungen"
echo "disk.dataPartition.size=8G" >> "$einstellungen"

mksdcard -l KARTE 1024M "$ANDROID_AVD_HOME/sd.img"
emulator -avd test -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader_indirect \
    -memory 4096 -cores 4 -writable-system -sdcard "$ANDROID_AVD_HOME/sd.img" > emulator.log 2>&1 &
trap 'adb emu kill > /dev/null 2>&1 || true; tail -40 emulator.log | cut -c1-300' EXIT

warte_auf_start
echo "Android $(adb shell getprop ro.build.version.release) (API $(adb shell getprop ro.build.version.sdk)) ist gestartet"
adb shell "sm list-disks; sm list-volumes all"
if [ "$teil" = usb ]; then
    usb_vorbereiten
    adb shell "sm list-disks; sm list-volumes all"
fi

python3 tools/testen.py "$apk" "$teil"
