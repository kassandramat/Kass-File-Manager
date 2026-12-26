#!/usr/bin/env python3
"""Bedient die App auf einem simulierten Gerät wie ein Mensch und prüft, ob die Seitenleiste tut, was sie soll.

Bildschirmfotos landen in testbilder/. Mit der Umgebungsvariable BILDER_IM_PROTOKOLL=1 stehen sie zusätzlich als Text
im Protokoll, weil sich die Artifacts von GitHub nicht von überall herunterladen lassen.
"""
import base64
import io
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "io.github.kassandramat.filemanager"
KNOPF = "Seitenleiste ein- oder ausblenden"
fehler = []


def adb(*befehl, pruefen=True, roh=False, zeit=90):
    for versuch in range(3):
        ergebnis = subprocess.run(["adb", *befehl], capture_output=True, timeout=zeit)
        if ergebnis.returncode == 0 or not pruefen:
            break
        time.sleep(3)
    if pruefen and ergebnis.returncode != 0:
        raise RuntimeError(f"adb {' '.join(befehl)}: {ergebnis.stderr.decode()} {ergebnis.stdout.decode()}")
    return ergebnis.stdout if roh else ergebnis.stdout.decode(errors="replace").replace("\r", "")


def shell(befehl, **optionen):
    return adb("shell", befehl, **optionen)


class Element:
    def __init__(self, knoten):
        self.text = knoten.get("text", "")
        self.beschreibung = knoten.get("content-desc", "")
        self.kennung = knoten.get("resource-id", "").split("/")[-1]
        self.ausgewaehlt = knoten.get("selected") == "true"
        self.links, self.oben, self.rechts, self.unten = map(int, re.findall(r"-?\d+", knoten.get("bounds")))

    def tippen(self, lang=False):
        x, y = (self.links + self.rechts) // 2, (self.oben + self.unten) // 2
        shell(f"input swipe {x} {y} {x} {y} {900 if lang else 60}")
        time.sleep(0.8)

    def __repr__(self):
        return f"{self.kennung}:{self.text or self.beschreibung}"


def bildschirm():
    for _ in range(5):
        shell("rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml", pruefen=False)
        inhalt = shell("cat /data/local/tmp/ui.xml", pruefen=False)
        if inhalt.startswith("<?xml"):
            return [Element(k) for k in ET.fromstring(inhalt).iter("node")]
        time.sleep(1)
    raise RuntimeError("Der Bildschirminhalt ließ sich nicht lesen")


def finde(text=None, beschreibung=None, kennung=None, enthaelt=None, elemente=None):
    for element in elemente if elemente is not None else bildschirm():
        if text is not None and element.text != text:
            continue
        if beschreibung is not None and element.beschreibung != beschreibung:
            continue
        if kennung is not None and element.kennung != kennung:
            continue
        if enthaelt is not None and enthaelt not in element.text:
            continue
        return element
    return None


def warte_auf(sekunden=15, **merkmale):
    ende = time.time() + sekunden
    while True:
        element = finde(**merkmale)
        if element or time.time() > ende:
            return element
        time.sleep(0.7)


def tippe(lang=False, **merkmale):
    element = warte_auf(**merkmale)
    if not element:
        foto("nicht-gefunden")
        raise RuntimeError(f"Nicht gefunden: {merkmale}\nSichtbar: {[e for e in bildschirm() if e.text or e.beschreibung]}")
    element.tippen(lang)


def pruefe(name, ergebnis, info=""):
    print(f"{'ok    ' if ergebnis else 'FEHLER'}  {name}{'' if ergebnis else f'  -> {info}'}", flush=True)
    if not ergebnis:
        fehler.append(name)
        foto("fehler-" + re.sub(r"\W+", "-", name.lower())[:40])


def foto(name):
    """Nimmt den Bildschirm von außen auf, weil "screencap" am Grafiktreiber des simulierten Android 17 scheitert."""
    ordner = os.path.abspath("testbilder")
    os.makedirs(ordner, exist_ok=True)
    vorher = set(os.listdir(ordner))
    adb("emu", "screenrecord", "screenshot", ordner, pruefen=False)
    neu = []
    for _ in range(10):
        neu = sorted(set(os.listdir(ordner)) - vorher)
        if neu:
            break
        time.sleep(0.5)
    if not neu:
        print("Kein Bildschirmfoto:", name)
        return
    time.sleep(0.5)
    datei = f"{ordner}/{name}.png"
    os.replace(f"{ordner}/{neu[-1]}", datei)
    if os.environ.get("BILDER_IM_PROTOKOLL") == "1":
        from PIL import Image
        bild = Image.open(datei).convert("RGB")
        bild.thumbnail((1280, 1280))
        puffer = io.BytesIO()
        bild.save(puffer, "WEBP", quality=60)
        text = base64.b64encode(puffer.getvalue()).decode()
        print(f"BILD {name}")
        for anfang in range(0, len(text), 400):
            print("B64 " + text[anfang:anfang + 400])
        print("BILDENDE", flush=True)


def seitenleiste(elemente=None):
    """Titel und Untertitel der Einträge, dazu der markierte Eintrag."""
    elemente = elemente if elemente is not None else bildschirm()
    titel = [e for e in elemente if e.kennung == "side_panel_entry_title"]
    zeilen = {}
    for element in titel:
        zusatz = [e for e in elemente if e.kennung == "side_panel_entry_subtitle" and 0 <= e.oben - element.oben < 120]
        zeilen[element.text] = zusatz[0].text if zusatz else ""
    markiert = [
        t.text for t in titel for e in elemente
        if e.kennung == "side_panel_entry" and e.ausgewaehlt and e.oben <= t.oben <= e.unten
    ]
    return zeilen, markiert


def pfad():
    return " > ".join(e.text for e in bildschirm() if e.kennung == "breadcrumb_text")


def warte_auf_pfad(erwartet, sekunden=12):
    ende = time.time() + sekunden
    while pfad() != erwartet and time.time() < ende:
        time.sleep(0.7)
    return pfad()


def starte_app(warten=True):
    # Ohne Umweg über den Startbildschirm, denn dort stürzt die Anzeige im Simulator manchmal ab.
    shell(f"am start -S -n {APP}/{APP}.activities.SplashActivity.Green")
    time.sleep(3)
    if warten and not warte_auf(kennung="breadcrumb_text", sekunden=60):
        foto("start-haengt")
        print("Sichtbar:", [e for e in bildschirm() if e.text or e.beschreibung])


def existiert(datei):
    return "ja" in shell(f"[ -e '{datei}' ] && echo ja || echo nein")


def vorbereiten(apk):
    for name in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        shell(f"settings put global {name} 0")
    shell("settings put secure immersive_mode_confirmations confirmed")
    shell("settings put system screen_off_timeout 1800000")
    adb("install", apk, zeit=300)
    shell(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    shell(f"cmd locale set-app-locales {APP} --locales de-DE", pruefen=False)
    shell(f"appops set --uid {APP} MANAGE_EXTERNAL_STORAGE allow")

    karte = ""
    for _ in range(40):
        orte = re.findall(r"public\S*\s+mounted\s+(\S+-\S+)", shell("sm list-volumes public"))
        if orte:
            karte = "/storage/" + orte[0]
            break
        time.sleep(2)
    print("Speicherkarte:", karte or "keine", "|", shell("sm list-volumes all").replace("\n", " ; "))
    if not karte:
        print(shell("logcat -d | grep -iE 'vold|StorageManagerService|sdcard|vdf' | tail -80", pruefen=False))
        raise SystemExit("Die SD-Karte des simulierten Geräts fehlt")
    for ordner in ("Download", "Documents/Rechnungen", "DCIM/Urlaub", "Music"):
        shell(f"mkdir -p '/sdcard/{ordner}'")
    shell("echo Hallo > /sdcard/Download/Brief.txt; echo Notiz > /sdcard/Documents/Notiz.txt")
    shell(f"mkdir -p {karte}/Alben/Jazz {karte}/Belege; echo Lied > {karte}/Alben/Lied.txt")
    return karte


def geraet(breite, hoehe, dichte):
    shell(f"wm size {breite}x{hoehe}; wm density {dichte}")
    time.sleep(4)


def teste_tablet(karte):
    print("\n=== Tablet, quer")
    geraet(2560, 1600, 320)
    starte_app()
    time.sleep(2)
    elemente = bildschirm()
    zeilen, markiert = seitenleiste(elemente)
    print("Seitenleiste:", zeilen, "markiert:", markiert)
    foto("01-tablet-start")
    pruefe("Leiste ist auf dem Tablet sofort sichtbar", finde(kennung="side_panel_list", elemente=elemente))
    pruefe("Interner Speicher mit freiem Platz", "frei von" in zeilen.get("Interner Speicher", ""), zeilen)
    pruefe("SD-Karte mit freiem Platz", "frei von" in zeilen.get("SD-Karte", ""), zeilen)
    pruefe("Hinweis, solange es keine Favoriten gibt", finde(enthaelt="Noch keine Favoriten", elemente=elemente))
    pruefe("Aktueller Speicher ist markiert", markiert == ["Interner Speicher"], markiert)

    tippe(text="SD-Karte", kennung="side_panel_entry_title")
    pruefe("Tippen auf SD-Karte öffnet sie", warte_auf_pfad("SD-Karte") == "SD-Karte", pfad())
    pruefe("Inhalt der SD-Karte ist zu sehen", warte_auf(text="Alben", kennung="item_name"))
    pruefe("SD-Karte ist markiert", seitenleiste()[1] == ["SD-Karte"], seitenleiste())

    tippe(text="Alben", kennung="item_name")
    warte_auf_pfad("SD-Karte > Alben")
    tippe(beschreibung="Zu Favoriten hinzufügen")
    time.sleep(1)
    zeilen, markiert = seitenleiste()
    pruefe("Neuer Favorit erscheint mit seinem Ort", zeilen.get("Alben") == "SD-Karte", zeilen)
    pruefe("Favorit ist markiert", markiert == ["Alben"], markiert)
    foto("02-tablet-favorit")

    tippe(text="Interner Speicher", kennung="side_panel_entry_title")
    pruefe("Tippen auf internen Speicher öffnet ihn", warte_auf_pfad("Intern") == "Intern", pfad())
    for ordner in ("Download", "Documents"):
        tippe(text=ordner, kennung="item_name")
        warte_auf_pfad(f"Intern > {ordner}")
        tippe(beschreibung="Zu Favoriten hinzufügen")
        time.sleep(1)
        tippe(text="Interner Speicher", kennung="side_panel_entry_title")
        warte_auf_pfad("Intern")
    namen = list(seitenleiste()[0])
    pruefe("Favoriten sind alphabetisch sortiert", namen[:3] == ["Alben", "Documents", "Download"], namen)
    tippe(text="Alben", kennung="side_panel_entry_title")
    pruefe("Tippen auf den Favoriten öffnet ihn", warte_auf_pfad("SD-Karte > Alben") == "SD-Karte > Alben", pfad())

    tippe(kennung="side_panel_favorites_header")
    pruefe("Favoriten lassen sich zuklappen", "Alben" not in seitenleiste()[0], seitenleiste())
    tippe(kennung="side_panel_favorites_header")
    pruefe("Favoriten lassen sich aufklappen", "Alben" in seitenleiste()[0], seitenleiste())

    tippe(beschreibung=KNOPF)
    pruefe("Knopf blendet die Leiste aus", not finde(kennung="side_panel_list"))
    foto("03-tablet-ohne-leiste")
    tippe(beschreibung=KNOPF)
    pruefe("Knopf blendet die Leiste ein", finde(kennung="side_panel_list"))

    tippe(kennung="top_toolbar_search")
    time.sleep(1)
    pruefe("Knopf macht bei der Suche Platz", not finde(beschreibung=KNOPF))
    shell("input keyevent BACK")
    time.sleep(1)
    if not finde(beschreibung=KNOPF):
        shell("input keyevent BACK")
    pruefe("Knopf ist nach der Suche wieder da", warte_auf(beschreibung=KNOPF))

    print("\n=== Tablet, hoch")
    geraet(1600, 2560, 320)
    warte_auf(kennung="side_panel_list")
    pruefe("Leiste ist auch im Hochformat fest", finde(kennung="side_panel_list"))
    pruefe("Ordner bleibt beim Drehen offen", warte_auf_pfad("SD-Karte > Alben") == "SD-Karte > Alben", pfad())
    foto("04-tablet-hochformat")
    geraet(2560, 1600, 320)


def kopiere_nach(speicher, ordner, bilder=False):
    """Kopiert die ausgewählte Datei in einen Ordner auf einem anderen Speicher."""
    if not finde(beschreibung="Kopieren nach") and not finde(text="Kopieren nach"):
        tippe(beschreibung="Weitere Optionen")
    (finde(beschreibung="Kopieren nach") or finde(text="Kopieren nach")).tippen()
    warte_auf(text="Ordner auswählen")
    if bilder:
        foto("05-kopieren-ziel")
    # das Fenster liegt über der Hauptansicht, seine Pfadleiste ist die einzige lesbare
    next(e for e in bildschirm() if e.kennung == "breadcrumb_text").tippen()
    auswahl = warte_auf(enthaelt=speicher)
    if bilder:
        foto("06-speicher-auswahl")
        pruefe("Speicherauswahl zeigt den freien Platz", auswahl and "frei)" in auswahl.text, bildschirm())
    auswahl.tippen()
    tippe(text=ordner, kennung="list_item_name")
    time.sleep(1)
    tippe(text="OK")
    time.sleep(4)


def teste_dateien(karte):
    print("\n=== Kopieren und Löschen")
    starte_app()
    tippe(text="Interner Speicher", kennung="side_panel_entry_title")
    tippe(text="Download", kennung="item_name")
    warte_auf_pfad("Intern > Download")
    tippe(text="Brief.txt", kennung="item_name", lang=True)
    kopiere_nach("SD-Karte (", "Belege", bilder=True)
    pruefe("Datei ist auf die SD-Karte kopiert", existiert(f"{karte}/Belege/Brief.txt"), shell(f"ls -R {karte}/Belege"))
    pruefe("Original ist noch da", existiert("/sdcard/Download/Brief.txt"))

    tippe(text="SD-Karte", kennung="side_panel_entry_title")
    tippe(text="Belege", kennung="item_name")
    warte_auf_pfad("SD-Karte > Belege")
    tippe(text="Brief.txt", kennung="item_name", lang=True)
    tippe(beschreibung="Löschen")
    foto("07-loeschen")
    tippe(text="Ja")
    time.sleep(3)
    pruefe("Datei auf der SD-Karte ist gelöscht", not existiert(f"{karte}/Belege/Brief.txt"))


def teste_fenster():
    print("\n=== Info-Fenster und Farben")
    starte_app()
    tippe(beschreibung="Weitere Optionen")
    tippe(text="Über")
    pruefe("Eigenes Info-Fenster", warte_auf(enthaelt="Fossify File Manager 1.6.5"))
    foto("08-info")
    tippe(text="LIZENZEN") if finde(text="LIZENZEN") else tippe(text="Lizenzen")
    time.sleep(2)
    foto("09-lizenzen")
    shell("input keyevent BACK")
    time.sleep(1)
    tippe(kennung="side_panel_favorites_edit")
    pruefe("Stift öffnet die Favoritenverwaltung", warte_auf(kennung="manage_favorite_title"))
    foto("10-favoriten-verwalten")
    shell("input keyevent BACK")
    shell("cmd uimode night yes")
    time.sleep(3)
    starte_app()
    foto("11-tablet-dunkel")
    shell("cmd uimode night no")


def teste_handy():
    print("\n=== Handy")
    geraet(1080, 2340, 420)
    starte_app()
    foto("12-handy-start")
    pruefe("Leiste ist auf dem Handy erst eingeklappt", not finde(kennung="side_panel_entry_title"))
    tippe(beschreibung=KNOPF)
    zeilen, _ = seitenleiste()
    foto("13-handy-leiste")
    pruefe("Leiste klappt aus", {"Alben", "Interner Speicher", "SD-Karte"} <= set(zeilen), zeilen)
    shell("input keyevent BACK")
    time.sleep(1.5)
    pruefe("Zurück klappt sie ein", not finde(kennung="side_panel_entry_title"))
    tippe(beschreibung=KNOPF)
    tippe(text="Alben", kennung="side_panel_entry_title")
    pruefe("Favorit öffnet sich", warte_auf_pfad("SD-Karte > Alben") == "SD-Karte > Alben", pfad())
    pruefe("Leiste klappt nach der Wahl ein", not finde(kennung="side_panel_entry_title"))
    foto("14-handy-favorit")

    print("\n=== Handy, quer")
    geraet(2340, 1080, 420)
    pruefe("Leiste bleibt im Querformat eingeklappt", not finde(kennung="side_panel_entry_title"))
    tippe(beschreibung=KNOPF)
    foto("15-handy-quer")


def teste_usb():
    print("\n=== USB-Stick")
    geraet(2560, 1600, 320)
    starte_app()
    nummer = os.environ.get("USB_NUMMER", "99")
    ausgabe = shell(
        f"/data/local/tmp/loop_anlegen {nummer}; sleep 2; ls -l /dev/block/loop{nummer}; "
        f"losetup /dev/block/loop{nummer} /data/local/tmp/usb.img; sleep 8; sm list-disks; sm list-volumes public",
        pruefen=False
    )
    print(ausgabe)
    ordner = shell("ls /mnt/media_rw", pruefen=False).split()
    print("Eingehängt:", ordner)
    eintrag = None
    ende = time.time() + 25
    while not eintrag and time.time() < ende:
        eintrag = next((titel for titel in seitenleiste()[0] if titel.startswith("USB")), None)
        time.sleep(1)
    print("Seitenleiste:", seitenleiste())
    foto("16-usb-leiste")
    if not eintrag:
        print(shell("logcat -d -s vold StorageManagerService | tail -40", pruefen=False))
    pruefe("USB-Stick erscheint von selbst", eintrag, seitenleiste())
    pruefe("USB-Stick mit freiem Platz", "frei von" in seitenleiste()[0].get(eintrag, ""), seitenleiste())
    kennung = re.findall(r"public:7,\S*\s+mounted\s+(\S+)", shell("sm list-volumes public"))[0]
    stick = f"/mnt/media_rw/{kennung}"
    shell(f"mkdir -p {stick}/Fotos; echo Bild > {stick}/Fotos/Sonne.txt")

    tippe(text=eintrag, kennung="side_panel_entry_title")
    time.sleep(2)
    foto("17-usb-offen")
    pruefe("USB-Stick öffnet sich direkt", warte_auf_pfad("USB") == "USB", (pfad(), bildschirm()))
    tippe(text="Fotos", kennung="item_name")
    pruefe("Ordner auf dem Stick", warte_auf_pfad("USB > Fotos") == "USB > Fotos", pfad())

    tippe(text="Sonne.txt", kennung="item_name", lang=True)
    kopiere_nach("Interner Speicher (", "Download")
    pruefe("Vom Stick kopieren", existiert("/sdcard/Download/Sonne.txt"))

    tippe(text="Interner Speicher", kennung="side_panel_entry_title")
    tippe(text="Documents", kennung="item_name")
    warte_auf_pfad("Intern > Documents")
    tippe(text="Notiz.txt", kennung="item_name", lang=True)
    kopiere_nach("USB", "Fotos")
    pruefe("Auf den Stick kopieren", existiert(f"{stick}/Fotos/Notiz.txt"), shell(f"ls -lR {stick}"))

    tippe(text=eintrag, kennung="side_panel_entry_title")
    tippe(text="Fotos", kennung="item_name")
    warte_auf_pfad("USB > Fotos")
    tippe(beschreibung="Zu Favoriten hinzufügen")
    tippe(text="Notiz.txt", kennung="item_name", lang=True)
    tippe(beschreibung="Löschen")
    tippe(text="Ja")
    time.sleep(3)
    pruefe("Auf dem Stick löschen", not existiert(f"{stick}/Fotos/Notiz.txt"))
    foto("18-usb-favorit")

    shell("sm unmount " + re.findall(r"(public:7,\S*)", shell("sm list-volumes public"))[0])
    pruefe("Nach dem Abziehen zeigt die App den internen Speicher", warte_auf_pfad("Intern", 20) == "Intern", pfad())
    pruefe("USB-Stick verschwindet aus der Leiste", eintrag not in seitenleiste()[0], seitenleiste())
    pruefe("Favorit zeigt, dass der Stick fehlt", seitenleiste()[0].get("Fotos") == "Nicht angeschlossen", seitenleiste())
    tippe(text="Fotos", kennung="side_panel_entry_title")
    time.sleep(1)
    foto("19-usb-entfernt")
    pruefe("Fehlender Ordner wechselt nicht die Ansicht", pfad() == "Intern", pfad())
    starte_app()
    pruefe("Favorit auf dem Stick bleibt erhalten", "Fotos" in seitenleiste()[0], seitenleiste())


def teste_ersten_start():
    print("\n=== Erster Start ohne Berechtigung, mit eingestecktem USB-Stick")
    shell("sm mount " + re.findall(r"(public:7,\S*)", shell("sm list-volumes public"))[0], pruefen=False)
    shell(f"am force-stop {APP}; pm clear {APP}; appops set --uid {APP} MANAGE_EXTERNAL_STORAGE default")
    shell(f"cmd locale set-app-locales {APP} --locales de-DE", pruefen=False)
    starte_app(warten=False)
    foto("20-erster-start")
    tippe(text="OK")
    time.sleep(3)
    foto("21-einstellungen")
    schalter = finde(enthaelt="manage all files") or finde(enthaelt="Dateien verwalten")
    pruefe("Android fragt nach dem Zugriff auf alle Dateien", schalter, bildschirm())
    schalter.tippen()
    time.sleep(1)
    shell("input keyevent BACK")
    pruefe("Danach sind die Dateien zu sehen", warte_auf(text="Download", kennung="item_name", sekunden=20), bildschirm())
    foto("22-nach-erlaubnis")
    stick = next((titel for titel in seitenleiste()[0] if titel.startswith("USB")), None)
    pruefe("USB-Stick ist aufgeführt", stick, seitenleiste())
    tippe(text=stick, kennung="side_panel_entry_title")
    pruefe("Hinweis auf den nötigen Neustart", warte_auf(enthaelt="erst beim Start der App frei"), bildschirm())
    foto("23-neustart")
    tippe(text="OK")
    time.sleep(4)
    pruefe("Nach dem Neustart ist der Stick offen", warte_auf_pfad("USB", 25) == "USB", (pfad(), bildschirm()))
    foto("24-nach-neustart")


def anzeige():
    return shell("pidof surfaceflinger; pidof system_server", pruefen=False).split()


def pruefe_abstuerze():
    protokoll = re.sub(r"^\S+ \S+ +\d+ +\d+ ", "", shell("logcat -d -b crash", pruefen=False), flags=re.M)
    bloecke = re.split(r"(?=^E AndroidRuntime: FATAL EXCEPTION|^F DEBUG +: \*\*\* \*\*\*)", protokoll, flags=re.M)
    eigene = [b for b in bloecke if f"Process: {APP}" in b or f">>> {APP}" in b]
    # stürzt das simulierte System ab, reißt es auch die App mit
    eigene = [b for b in eigene if "DeadSystem" not in b and "DeadObjectException" not in b]
    pruefe("Keine Abstürze der App", not eigene, "\n".join(eigene)[:5000])
    for zeile in sorted(set(re.findall(r"Abort message: .*|>>> \S+ <<<", protokoll))):
        print("  im Simulator:", zeile)
    for block in [b for b in bloecke if ">>> system_server" in b][:1]:
        print("\n".join(z for z in block.splitlines() if re.search(r"signal|Abort|name:| #\d\d ", z))[:5000])


def zeige_systemfehler():
    print("== Absturzprotokoll")
    print(shell("logcat -d -b crash | tail -80", pruefen=False)[:9000])


def main():
    try:
        karte = vorbereiten(sys.argv[1])
    except BaseException:
        zeige_systemfehler()
        raise

    tests = {
        "oberflaeche": (lambda: teste_tablet(karte), lambda: teste_dateien(karte), teste_fenster, teste_handy),
        "usb": (teste_usb, teste_ersten_start),
    }
    for test in tests[sys.argv[2]]:
        for versuch in (1, 2):
            fehler_vorher, anzeige_vorher = len(fehler), anzeige()
            try:
                test()
            except Exception as ausnahme:  # der nächste Teil soll trotzdem laufen
                print("FEHLER ", repr(ausnahme)[:3000], flush=True)
                fehler.append(str(ausnahme)[:200])
                foto(f"abbruch-{len(fehler)}")
            if len(fehler) == fehler_vorher or anzeige() == anzeige_vorher or versuch == 2:
                break
            print("Die Anzeige des simulierten Geräts ist abgestürzt, dieser Teil läuft noch einmal")
            del fehler[fehler_vorher:]
            time.sleep(60)

    pruefe_abstuerze()
    print("\nERGEBNIS:", "alles in Ordnung" if not fehler else f"{len(fehler)} Fehler: {fehler}")
    sys.exit(1 if fehler else 0)


if __name__ == "__main__":
    main()
