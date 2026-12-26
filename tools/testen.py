#!/usr/bin/env python3
"""Bedient die App auf einem simulierten Gerät wie ein Mensch und prüft, ob Leiste und Papierkorb tun, was sie sollen.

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
PAPIERKORB = ".KassPapierkorb"
TAG_MS = 24 * 60 * 60 * 1000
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
    for _ in range(8):
        shell("rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml", pruefen=False)
        inhalt = shell("cat /data/local/tmp/ui.xml", pruefen=False)
        if inhalt.startswith("<?xml"):
            elemente = [Element(k) for k in ET.fromstring(inhalt).iter("node")]
            if not schliesse_fremde_meldung(elemente):
                return elemente
        time.sleep(1)
    raise RuntimeError("Der Bildschirminhalt ließ sich nicht lesen")


def schliesse_fremde_meldung(elemente):
    """Auf langsamen Rechnern reagieren manchmal andere Apps des simulierten Geräts nicht, zum Beispiel der Startbildschirm."""
    knopf = next((e for e in elemente if e.kennung == "aerr_close"), None)
    titel = next((e.text for e in elemente if e.kennung == "alertTitle"), "")
    if not knopf or "Kass" in titel:
        return False
    print("Meldung einer anderen App:", titel)
    knopf.tippen()
    return True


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
    """Nimmt den Bildschirm von außen auf, denn "screencap" scheitert je nach Systemabbild am Grafiktreiber."""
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
        # als Handy nutzt das simulierte Gerät nur einen Teil seines Bildschirms, der Rest ist schwarz
        bild = bild.crop(bild.getbbox())
        bild.thumbnail((1280, 1280))
        puffer = io.BytesIO()
        bild.save(puffer, "WEBP", quality=60)
        text = base64.b64encode(puffer.getvalue()).decode()
        print(f"BILD {name}")
        for anfang in range(0, len(text), 400):
            print("B64 " + text[anfang:anfang + 400])
        print("BILDENDE", flush=True)


def seitenleiste(elemente=None):
    """Titel und Untertitel der Einträge, dazu die Namen der markierten Einträge und Ordner."""
    elemente = elemente if elemente is not None else bildschirm()
    zeilen = {}
    for element in elemente:
        if element.kennung == "side_panel_entry_title":
            zusatz = [e for e in elemente if e.kennung == "side_panel_entry_subtitle" and 0 <= e.oben - element.oben < 120]
            zeilen[element.text] = zusatz[0].text if zusatz else ""
    markiert = [
        titel.text for zeile in elemente for titel in elemente
        if zeile.kennung in ("side_panel_entry", "side_panel_folder") and zeile.ausgewaehlt
        and titel.kennung == f"{zeile.kennung}_title" and zeile.oben <= titel.oben <= zeile.unten
    ]
    return zeilen, markiert


def baum(elemente=None):
    """Die Ordner unter den Speicherorten von oben nach unten, jeweils mit ihrem Abstand zum Rand."""
    elemente = elemente if elemente is not None else bildschirm()
    return {e.text: e.links for e in elemente if e.kennung == "side_panel_folder_title"}


def warte_bis(bedingung, sekunden=12):
    ende = time.time() + sekunden
    while True:
        ergebnis = bedingung()
        if ergebnis or time.time() > ende:
            return ergebnis
        time.sleep(0.7)


def rolle_leiste(nach_unten):
    liste = finde(kennung="side_panel_list")
    x, viertel = (liste.links + liste.rechts) // 2, (liste.unten - liste.oben) // 4
    anfang, ende = liste.unten - viertel, liste.oben + viertel
    if not nach_unten:
        anfang, ende = ende, anfang
    shell(f"input swipe {x} {anfang} {x} {ende} 500")
    time.sleep(0.8)


def tippe_leiste(**merkmale):
    """Tippt auf etwas in der Leiste und rollt sie dafür, wenn es nötig ist."""
    if not finde(**merkmale):
        for _ in range(3):
            rolle_leiste(nach_unten=False)
        for _ in range(6):
            if finde(**merkmale):
                break
            rolle_leiste(nach_unten=True)
    tippe(**merkmale)


def pfad():
    return " > ".join(e.text for e in bildschirm() if e.kennung == "breadcrumb_text")


def warte_auf_pfad(erwartet, sekunden=12):
    ende = time.time() + sekunden
    while pfad() != erwartet and time.time() < ende:
        time.sleep(0.7)
    return pfad()


def starte_app(warten=True):
    for _ in range(3):
        vorher = anzeige()
        # Ohne Umweg über den Startbildschirm, denn dort stürzt die Anzeige im Simulator manchmal ab.
        shell(f"am start -S -n {APP}/{APP}.activities.SplashActivity.Green")
        time.sleep(3)
        if not warten or warte_auf(kennung="breadcrumb_text", sekunden=60):
            return
        if anzeige() == vorher:
            break
        warte_nach_absturz()
    foto("start-haengt")
    print("Sichtbar:", [e for e in bildschirm() if e.text or e.beschreibung])


def warte_nach_absturz():
    """Abstürze der App selbst fallen am Ende im Protokoll auf, hier geht es nur um die Anzeige des Simulators."""
    print("Die Anzeige des simulierten Geräts ist abgestürzt, die App startet noch einmal", flush=True)
    time.sleep(45)


def existiert(datei):
    return "ja" in shell(f"[ -e '{datei}' ] && echo ja || echo nein")


def vorbereiten(apk):
    for name in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        shell(f"settings put global {name} 0")
    shell("settings put secure immersive_mode_confirmations confirmed")
    shell("settings put global hide_error_dialogs 1")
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


def loesche(*namen, papierkorb=True, ueberspringen=False, bild=None):
    """Löscht Dateien im offenen Ordner und prüft, ob die Nachfrage zum Speicherort passt."""
    for nummer, name in enumerate(namen):
        tippe(text=name, kennung="item_name", lang=nummer == 0)
    tippe(beschreibung="Löschen")
    frage = warte_auf(kennung="delete_question")
    haken = finde(kennung="delete_skip_trash")
    if papierkorb:
        pruefe(f"Löschen von {namen[0]}: Nachfrage nennt den Papierkorb",
               "in den Papierkorb verschoben" in frage.text and haken and not finde(kennung="delete_warning"), bildschirm())
    else:
        pruefe(f"Löschen von {namen[0]}: Warnung, dass es endgültig ist",
               "gelöscht werden" in frage.text and not haken and finde(enthaelt="keinen Papierkorb"), bildschirm())
    if ueberspringen:
        haken.tippen()
        pruefe("Haken bei „Papierkorb überspringen“ zeigt die Warnung",
               finde(enthaelt="nicht rückgängig") and "gelöscht werden" in finde(kennung="delete_question").text, bildschirm())
    if bild:
        foto(bild)
    tippe(text="Ja")
    time.sleep(3)


def im_papierkorb(speicher="/sdcard"):
    """Namen der Dateien und Ordner im Papierkorb eines Speichers, das zuletzt Gelöschte am Ende."""
    ausgabe = shell(f"cd '{speicher}/{PAPIERKORB}' 2>/dev/null && for o in $(ls -d *-*/); do ls -A $o; done", pruefen=False)
    return ausgabe.splitlines()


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
    loesche("Brief.txt")
    pruefe("Datei auf der SD-Karte ist gelöscht", not existiert(f"{karte}/Belege/Brief.txt"))
    pruefe("Sie liegt im Papierkorb der SD-Karte", im_papierkorb(karte) == ["Brief.txt"], im_papierkorb(karte))


def teste_aussehen(karte):
    """Bilder in dunklen Farben, sie sind nur zum Ansehen."""
    print("\n=== Dunkle Farben")
    shell("mkdir -p /sdcard/Documents/Rechnungen/2026; echo Text > '/sdcard/Documents/Ein alter Brief.txt'")
    shell("cmd uimode night yes")
    time.sleep(3)
    starte_app()
    oeffne("Interner Speicher", "Documents")
    tippe(beschreibung="Zu Favoriten hinzufügen")
    loesche("Ein alter Brief.txt", bild="80-dunkel-frage")
    tippe_leiste(beschreibung="Ordner in Interner Speicher anzeigen")
    warte_bis(baum)
    foto("81-dunkel-baum")
    tippe_leiste(beschreibung="Ordner in Interner Speicher ausblenden")
    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    warte_auf(kennung="trash_item_name")
    foto("82-dunkel-papierkorb")
    shell("cmd uimode night no")


def rolle_zu(**merkmale):
    """Rollt im rechten Teil des Tablets nach unten, bis etwas ganz zu sehen ist, auch nicht unter der Taskleiste."""
    for _ in range(8):
        element = finde(**merkmale)
        if element and element.unten < 1400:
            return
        shell("input swipe 1700 1100 1700 600 500")
        time.sleep(1)


def teste_einstellungen():
    print("\n=== Einstellungen zum Papierkorb")
    geraet(2560, 1600, 320)
    shell(f"rm -rf /sdcard/{PAPIERKORB}; mkdir -p /sdcard/Documents; cd /sdcard/Documents; echo 1 > Eins.txt; echo 2 > Zwei.txt")
    starte_app()
    tippe(beschreibung="Weitere Optionen")
    tippe(text="Einstellungen")
    warte_auf(text="Einstellungen")
    rolle_zu(kennung="settings_skip_delete_confirmation")
    foto("90-einstellungen")
    tippe(kennung="settings_skip_delete_confirmation")
    shell("input keyevent BACK")
    warte_auf(kennung="side_panel_list")
    oeffne("Interner Speicher", "Documents")
    tippe(text="Eins.txt", kennung="item_name", lang=True)
    tippe(beschreibung="Löschen")
    pruefe("Ohne Nachfrage in den Papierkorb", warte_bis(lambda: im_papierkorb() == ["Eins.txt"]) and not finde(text="Ja"), im_papierkorb())

    print("\n=== Ohne Leiste")
    tippe(beschreibung="Weitere Optionen")
    pruefe("Der Papierkorb steht nicht doppelt im Menü", finde(text="Einstellungen") and not finde(text="Papierkorb", kennung="title"))
    tippe(text="Einstellungen")
    rolle_zu(text="Anzuzeigende Tabs festlegen")
    tippe(text="Anzuzeigende Tabs festlegen")
    tippe(kennung="manage_visible_tabs_files")
    tippe(text="OK")
    time.sleep(1)
    shell("input keyevent BACK")
    time.sleep(2)
    starte_app(warten=False)
    tippe(beschreibung="Weitere Optionen")
    pruefe("Ohne den Tab mit den Dateien gibt es keine Leiste", not finde(kennung="side_panel_list"))
    tippe(text="Papierkorb")
    pruefe("Der Papierkorb ist dann über das Menü erreichbar", warte_auf(text="Eins.txt", kennung="trash_item_name"), bildschirm())
    foto("91-papierkorb-ohne-leiste")
    tippe(text="Eins.txt", kennung="trash_item_name")
    tippe(text="Wiederherstellen")
    pruefe("Wiederherstellen klappt auch dort", warte_bis(lambda: existiert("/sdcard/Documents/Eins.txt")))
    shell("input keyevent BACK")
    time.sleep(1)
    pruefe("Zurück schließt ihn", not finde(kennung="trash_list") and warte_auf(beschreibung="Weitere Optionen"), bildschirm())


def teste_baum(karte):
    print("\n=== Ordnerbaum")
    shell(f"mkdir -p /sdcard/.versteckt /sdcard/Documents/Rechnungen/2026 {karte}/Alben/Jazz")
    starte_app()
    tippe_leiste(text="Interner Speicher", kennung="side_panel_entry_title")
    warte_auf_pfad("Intern")
    pruefe("Am Anfang sind keine Ordner aufgeklappt", not baum(), baum())

    tippe(beschreibung="Ordner in Interner Speicher anzeigen")
    ordner = warte_bis(baum)
    print("Ordner:", ordner)
    foto("30-baum-speicher")
    pruefe("Pfeil zeigt die Ordner", {"Documents", "Download", "Music"} <= set(ordner), ordner)
    pruefe("Ordner sind alphabetisch sortiert", list(ordner) == sorted(ordner, key=str.lower), ordner)
    pruefe("Versteckte Ordner und der Papierkorb fehlen", not [name for name in ordner if name.startswith(".")], ordner)
    pruefe("Aufklappen wechselt nicht den Ordner", pfad() == "Intern", pfad())
    pruefe("Kein Pfeil bei einem Ordner ohne Unterordner", not finde(beschreibung="Ordner in Music anzeigen"))

    tippe(beschreibung="Ordner in Documents anzeigen")
    ordner = warte_bis(lambda: "Rechnungen" in baum() and baum())
    pruefe("Unterordner erscheinen eingerückt", ordner and ordner["Rechnungen"] > ordner["Documents"], baum())
    tippe(beschreibung="Ordner in Rechnungen anzeigen")
    warte_bis(lambda: "2026" in baum())
    tippe(text="Rechnungen", kennung="side_panel_folder_title")
    pruefe("Tippen öffnet den Ordner", warte_auf_pfad("Intern > Documents > Rechnungen").endswith("Rechnungen"), pfad())
    pruefe("Der offene Ordner ist markiert", seitenleiste()[1] == ["Rechnungen"], seitenleiste()[1])
    foto("31-baum-unterordner")
    tippe(text="2026", kennung="item_name")
    pruefe("Markierung folgt der Dateiliste", warte_bis(lambda: seitenleiste()[1] == ["2026"]), seitenleiste()[1])

    tippe(beschreibung="Ordner in Documents ausblenden")
    pruefe("Zuklappen blendet die Unterordner aus", not {"Rechnungen", "2026"} & set(baum()), baum())
    pruefe("Danach ist der übergeordnete Ordner markiert", seitenleiste()[1] == ["Documents"], seitenleiste()[1])
    tippe(beschreibung="Ordner in Documents anzeigen")
    warte_bis(lambda: "Rechnungen" in baum())
    pruefe("Tiefere Ordner sind wieder zugeklappt", "2026" not in baum(), baum())

    shell("mkdir -p /sdcard/Documents/Verträge")
    pruefe("Neue Ordner anderer Apps erscheinen von selbst", warte_bis(lambda: "Verträge" in baum(), 15), baum())
    shell("rmdir /sdcard/Documents/Verträge")
    pruefe("Gelöschte Ordner verschwinden von selbst", warte_bis(lambda: "Verträge" not in baum(), 15), baum())

    tippe_leiste(beschreibung="Ordner in SD-Karte anzeigen")
    pruefe("Ordner der SD-Karte rollen in Sicht", warte_bis(lambda: {"Alben", "Belege"} <= set(baum())), baum())
    tippe_leiste(text="Alben", kennung="side_panel_folder_title")
    pruefe("Ordner der SD-Karte öffnet sich", warte_auf_pfad("SD-Karte > Alben") == "SD-Karte > Alben", pfad())
    foto("32-baum-sd-karte")

    starte_app()
    pruefe("Nach einem Neustart ist der Baum noch aufgeklappt", warte_bis(lambda: "Rechnungen" in baum()), baum())
    tippe(beschreibung="Ordner in Android anzeigen")
    warte_bis(lambda: "data" in baum())
    tippe(text="data", kennung="side_panel_folder_title")
    time.sleep(2)
    foto("33-baum-android")
    pruefe("Ordner der Apps: Android fragt nach der Erlaubnis", not finde(kennung="side_panel_list") or warte_auf(text="OK"), bildschirm())
    shell("input keyevent BACK")
    time.sleep(1)

    starte_app()
    tippe_leiste(beschreibung="Ordner in Interner Speicher ausblenden")
    tippe_leiste(beschreibung="Ordner in SD-Karte ausblenden")
    pruefe("Alles lässt sich wieder zuklappen", not baum(), baum())


def male_bilder():
    """Kleine Fotos, damit die Vorschaubilder im Papierkorb zu sehen sind."""
    from PIL import Image, ImageDraw
    for name, himmel, boden in (("Strand", "#5bb8f5", "#f3d9a4"), ("Abend", "#f28c4b", "#5b3a6e"), ("Wald", "#cfe8f7", "#3d7a46")):
        bild = Image.new("RGB", (800, 600), himmel)
        zeichnung = ImageDraw.Draw(bild)
        zeichnung.ellipse((520, 90, 660, 230), fill="#fff3c4")
        zeichnung.polygon([(0, 430), (260, 330), (520, 420), (800, 350), (800, 600), (0, 600)], fill=boden)
        bild.save(f"/tmp/{name}.jpg")
        adb("push", f"/tmp/{name}.jpg", "/sdcard/DCIM/Urlaub/")


def in_der_galerie():
    """Die Fotos aus dem Test, die Android anderen Apps als Bilder anbietet."""
    ausgabe = shell("content query --uri content://media/external/images/media --projection _data")
    return sorted(re.findall(r"(?:Strand|Abend|Wald)\.jpg", ausgabe))


def oeffne(speicher, *ordner):
    if not warte_auf(kennung="side_panel_list", sekunden=8):
        warte_nach_absturz()
        starte_app()
    tippe_leiste(text=speicher, kennung="side_panel_entry_title")
    ort = {"Interner Speicher": "Intern"}.get(speicher, speicher)
    warte_auf_pfad(ort)
    for name in ordner:
        tippe(text=name, kennung="item_name")
        ort += f" > {name}"
        warte_auf_pfad(ort)


def papierkorb_liste():
    return [e.text for e in bildschirm() if e.kennung == "trash_item_name"]


def papierkorb_anzeige():
    return seitenleiste()[0].get("Papierkorb")


def teste_papierkorb(karte):
    print("\n=== Papierkorb")
    geraet(2560, 1600, 320)
    shell(f"rm -rf /sdcard/{PAPIERKORB} {karte}/{PAPIERKORB} /sdcard/Download/* /sdcard/DCIM/Urlaub*; mkdir -p /sdcard/DCIM/Urlaub/Tag1")
    shell("echo Hallo > /sdcard/Download/Brief.txt; echo Zettel > /sdcard/Download/Zettel.txt; echo x > /sdcard/Download/x.txt")
    shell(f"echo Lied > {karte}/Alben/Lied.txt; echo Text > /sdcard/DCIM/Urlaub/Tag1/Tagebuch.txt")
    male_bilder()
    shell("content call --uri content://media/ --method scan_volume --arg external_primary", pruefen=False)
    pruefe("Die Galerie sieht die Fotos", warte_bis(lambda: len(in_der_galerie()) == 3), in_der_galerie())
    starte_app()
    pruefe("Leerer Papierkorb in der Leiste", warte_bis(lambda: papierkorb_anzeige() == "Leer"), seitenleiste())

    oeffne("Interner Speicher", "Download")
    loesche("Brief.txt", bild="40-papierkorb-frage")
    pruefe("Datei verschwindet aus dem Ordner", not existiert("/sdcard/Download/Brief.txt"))
    pruefe("Datei verschwindet aus der Liste", not finde(text="Brief.txt", kennung="item_name"))
    pruefe("Datei liegt im Papierkorb", im_papierkorb() == ["Brief.txt"], im_papierkorb())
    pruefe("Leiste zeigt Anzahl und Größe", warte_bis(lambda: papierkorb_anzeige() == "1 Element, 6 B"), papierkorb_anzeige())

    oeffne("Interner Speicher", "DCIM", "Urlaub")
    loesche("Strand.jpg", "Abend.jpg")
    oeffne("Interner Speicher", "DCIM")
    loesche("Urlaub")
    oeffne("SD-Karte", "Alben")
    loesche("Lied.txt")
    pruefe("Papierkorb der SD-Karte", im_papierkorb(karte) == ["Lied.txt"], im_papierkorb(karte))
    pruefe("Leiste zählt beide Papierkörbe zusammen", warte_bis(lambda: (papierkorb_anzeige() or "").startswith("5 Elemente")), papierkorb_anzeige())

    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    warte_auf(kennung="trash_item_name")
    foto("41-papierkorb")
    liste = papierkorb_liste()
    pruefe("Papierkorb zeigt alles, das Neueste zuerst", liste[:2] == ["Lied.txt", "Urlaub"] and set(liste) == {"Lied.txt", "Urlaub", "Strand.jpg", "Abend.jpg", "Brief.txt"}, liste)
    texte = [e.text for e in bildschirm()]
    pruefe("Ursprünglicher Ordner ist zu sehen", {"SD-Karte / Alben", "Intern / DCIM", "Intern / Download"} <= set(texte), texte)
    pruefe("Die Galerie sieht die gelöschten Fotos nicht", not in_der_galerie(), in_der_galerie())
    pruefe("Restliche Zeit ist zu sehen", [t for t in texte if t.endswith("noch 30 Tage")], texte)
    pruefe("Papierkorb ist in der Leiste markiert", seitenleiste()[1] == ["Papierkorb"], seitenleiste()[1])

    tippe(text="Brief.txt", kennung="trash_item_name")
    warte_auf(text="Wiederherstellen")
    foto("42-papierkorb-eintrag")
    tippe(text="Wiederherstellen")
    pruefe("Datei ist wiederhergestellt", warte_bis(lambda: existiert("/sdcard/Download/Brief.txt")))
    pruefe("Inhalt ist unverändert", shell("cat /sdcard/Download/Brief.txt") == "Hallo\n")
    pruefe("Datei verschwindet aus dem Papierkorb", warte_bis(lambda: "Brief.txt" not in papierkorb_liste()), papierkorb_liste())

    tippe(text="Strand.jpg", kennung="trash_item_name", lang=True)
    tippe(text="Abend.jpg", kennung="trash_item_name")
    foto("43-papierkorb-auswahl")
    tippe(beschreibung="Wiederherstellen")
    time.sleep(3)
    pruefe("Wiederhergestellte Fotos kennt auch die Galerie", in_der_galerie() == ["Abend.jpg", "Strand.jpg"], in_der_galerie())
    pruefe("Mehrere auf einmal, der gelöschte Ordner entsteht neu",
           existiert("/sdcard/DCIM/Urlaub/Strand.jpg") and existiert("/sdcard/DCIM/Urlaub/Abend.jpg"), shell("ls -R /sdcard/DCIM"))
    tippe(text="Urlaub", kennung="trash_item_name")
    tippe(text="Wiederherstellen")
    time.sleep(3)
    pruefe("Ein Ordner wird nicht mit einem anderen vermischt",
           existiert("/sdcard/DCIM/Urlaub (1)/Tag1/Tagebuch.txt") and existiert("/sdcard/DCIM/Urlaub (1)/Wald.jpg"), shell("ls -R /sdcard/DCIM"))

    print("\n=== Papierkorb: Drehen, Schließen, Endgültiges")
    geraet(1600, 2560, 320)
    pruefe("Papierkorb bleibt beim Drehen offen", warte_auf(text="Lied.txt", kennung="trash_item_name"))
    foto("44-papierkorb-hochformat")
    geraet(2560, 1600, 320)
    warte_auf(kennung="trash_item_name")
    shell("input keyevent BACK")
    time.sleep(1)
    pruefe("Zurück schließt den Papierkorb", not finde(kennung="trash_list") and pfad() == "SD-Karte > Alben", pfad())
    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    warte_auf(kennung="trash_list")
    oeffne("Interner Speicher", "Download")
    pruefe("Ein anderer Ort schließt den Papierkorb", not finde(kennung="trash_list"))

    loesche("Brief.txt")
    shell("echo Neuer Brief > /sdcard/Download/Brief.txt")
    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    tippe(text="Brief.txt", kennung="trash_item_name")
    tippe(text="Wiederherstellen")
    time.sleep(3)
    pruefe("Wiederherstellen überschreibt nichts",
           shell("cat /sdcard/Download/Brief.txt '/sdcard/Download/Brief (1).txt'", pruefen=False) == "Neuer Brief\nHallo\n", shell("ls /sdcard/Download"))

    tippe(text="Lied.txt", kennung="trash_item_name")
    tippe(text="Endgültig löschen")
    warte_auf(enthaelt="nicht rückgängig")
    foto("45-papierkorb-endgueltig")
    tippe(text="Ja")
    pruefe("Endgültig gelöscht", warte_bis(lambda: not im_papierkorb(karte)), im_papierkorb(karte))
    pruefe("Es ist auch nicht zurückgekommen", not existiert(f"{karte}/Alben/Lied.txt"))
    pruefe("Hinweis auf den leeren Papierkorb", warte_auf(text="Der Papierkorb ist leer"), bildschirm())
    foto("46-papierkorb-leer")

    oeffne("Interner Speicher", "Download")
    loesche("x.txt", ueberspringen=True, bild="47-papierkorb-ueberspringen")
    pruefe("Mit dem Haken landet nichts im Papierkorb", not existiert("/sdcard/Download/x.txt") and not im_papierkorb(), im_papierkorb())

    loesche("Brief.txt", "Zettel.txt")
    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    warte_auf(kennung="trash_item_name")
    tippe(text="Papierkorb leeren")
    warte_auf(enthaelt="unwiederbringlich")
    foto("48-papierkorb-leeren")
    tippe(text="Ja")
    pruefe("Papierkorb ist geleert", warte_bis(lambda: not im_papierkorb()), im_papierkorb())
    pruefe("Leiste zeigt wieder „Leer“", warte_bis(lambda: papierkorb_anzeige() == "Leer"), papierkorb_anzeige())
    pruefe("Andere Dateien sind noch da", existiert("/sdcard/Download/Brief (1).txt"), shell("ls /sdcard/Download"))

    print("\n=== Papierkorb: Ablauf, Suche, Schutz")
    oeffne("Interner Speicher", "DCIM", "Urlaub")
    loesche("Strand.jpg")
    loesche("Abend.jpg")
    alt, neu = [o.strip("/") for o in shell(f"cd /sdcard/{PAPIERKORB}; ls -d *-*/").split()]
    vor_31_tagen = f"{int(alt.split('-')[0]) - 31 * TAG_MS}-0"
    shell(f"am force-stop {APP}; cd /sdcard/{PAPIERKORB}; mv {alt} {vor_31_tagen}; mv {alt}.info {vor_31_tagen}.info")
    starte_app()
    pruefe("Nach 30 Tagen löscht die App von selbst", warte_bis(lambda: im_papierkorb() == ["Abend.jpg"]), im_papierkorb())

    oeffne("Interner Speicher")
    tippe(text="Android", kennung="item_name", lang=True)
    tippe(beschreibung="Löschen")
    time.sleep(1.5)
    foto("49-android-geschuetzt")
    pruefe("Der Ordner „Android“ ist geschützt", not finde(text="Ja") and existiert("/sdcard/Android/media"), bildschirm())
    shell("input keyevent BACK")

    shell("mkdir -p /sdcard/Belege/a; echo 1 > /sdcard/Belege/Beleg1.txt; echo 2 > /sdcard/Belege/a/Beleg2.txt")
    starte_app()
    oeffne("Interner Speicher", "Belege")
    tippe(kennung="top_toolbar_search")
    shell("input text Beleg")
    warte_auf(text="Beleg2.txt", kennung="item_name")
    shell("input keyevent BACK")  # nur die Tastatur
    time.sleep(1)
    loesche("Beleg1.txt", bild="50-papierkorb-suche")
    pruefe("Löschen in der Suche", im_papierkorb()[-1] == "Beleg1.txt" and existiert("/sdcard/Belege/a/Beleg2.txt"), im_papierkorb())
    pruefe("Suchergebnis bleibt stehen", finde(text="Beleg2.txt", kennung="item_name") and not finde(text="Beleg1.txt", kennung="item_name"))
    tippe(kennung="top_toolbar_search_icon")
    pruefe("Nach der Suche taucht das Gelöschte nicht wieder auf",
           warte_auf(text="a", kennung="item_name") and not finde(text="Beleg1.txt", kennung="item_name"), bildschirm())

    shell("mkdir -p /sdcard/Archiv; cd /sdcard/Archiv; for i in $(seq 1 400); do echo $i > Datei$i.txt; done", zeit=180)
    starte_app()
    oeffne("Interner Speicher", "Archiv")
    tippe(text="Datei1.txt", kennung="item_name", lang=True)
    if not finde(beschreibung="Alle auswählen"):
        tippe(beschreibung="Weitere Optionen")
    (finde(beschreibung="Alle auswählen") or finde(text="Alle auswählen")).tippen()
    tippe(beschreibung="Löschen")
    tippe(text="Ja")
    beginn = time.time()
    pruefe("400 Dateien auf einmal", warte_bis(lambda: len(im_papierkorb()) == 402, 90), len(im_papierkorb()))
    print(f"400 Dateien waren nach {time.time() - beginn:.0f} s im Papierkorb")
    pruefe("Leiste zählt sie", warte_bis(lambda: (papierkorb_anzeige() or "").startswith("402 Elemente"), 20), papierkorb_anzeige())
    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    warte_auf(kennung="trash_item_name")
    foto("51-papierkorb-viele")
    pruefe("Gleichzeitig Gelöschtes ist nach Namen sortiert", papierkorb_liste()[:3] == ["Datei1.txt", "Datei2.txt", "Datei3.txt"], papierkorb_liste())
    tippe(kennung="trash_item_name", lang=True)
    (finde(beschreibung="Alle auswählen") or finde(text="Alle auswählen")).tippen()
    tippe(beschreibung="Wiederherstellen")
    beginn = time.time()
    pruefe("Alle wiederherstellen", warte_bis(lambda: not im_papierkorb(), 90), len(im_papierkorb()))
    print(f"402 Einträge waren nach {time.time() - beginn:.0f} s wiederhergestellt")
    pruefe("Alle sind wieder da", shell("ls /sdcard/Archiv | wc -l").strip() == "400" and existiert("/sdcard/Belege/Beleg1.txt"), shell("ls /sdcard/Archiv | wc -l"))
    shell("rm -rf /sdcard/Archiv /sdcard/Belege '/sdcard/DCIM/Urlaub (1)'")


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
    tippe_leiste(beschreibung="Ordner in Interner Speicher anzeigen")
    pruefe("Ordnerbaum auf dem Handy", warte_bis(lambda: "Documents" in baum()), baum())
    foto("16-handy-baum")
    tippe(text="Documents", kennung="side_panel_folder_title")
    pruefe("Ordner im Baum öffnet sich", warte_auf_pfad("Intern > Documents") == "Intern > Documents", pfad())
    pruefe("Leiste klappt danach ein", not finde(kennung="side_panel_entry_title"))
    loesche("Notiz.txt")
    tippe(beschreibung=KNOPF)
    tippe_leiste(text="Papierkorb", kennung="side_panel_entry_title")
    warte_auf(text="Notiz.txt", kennung="trash_item_name")
    foto("17-handy-papierkorb")
    pruefe("Papierkorb füllt den Bildschirm", not finde(kennung="side_panel_entry_title") and not finde(kennung="breadcrumb_text"))
    tippe(text="Notiz.txt", kennung="trash_item_name")
    foto("18-handy-papierkorb-eintrag")
    tippe(text="Wiederherstellen")
    pruefe("Wiederherstellen auf dem Handy", warte_bis(lambda: existiert("/sdcard/Documents/Notiz.txt")))
    shell("input keyevent BACK")
    time.sleep(1)
    pruefe("Zurück schließt den Papierkorb", pfad() == "Intern > Documents", pfad())
    pruefe("Die wiederhergestellte Datei steht in der Liste", warte_auf(text="Notiz.txt", kennung="item_name"))

    tippe(beschreibung=KNOPF)
    shell("input keyevent BACK")
    time.sleep(1.5)
    pruefe("Zurück klappt sie ein", not finde(kennung="side_panel_entry_title"))
    tippe(beschreibung=KNOPF)
    tippe_leiste(text="Alben", kennung="side_panel_entry_title")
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
    foto("60-usb-leiste")
    if not eintrag:
        print(shell("logcat -d -s vold StorageManagerService | tail -40", pruefen=False))
    pruefe("USB-Stick erscheint von selbst", eintrag, seitenleiste())
    pruefe("USB-Stick mit freiem Platz", "frei von" in seitenleiste()[0].get(eintrag, ""), seitenleiste())
    kennung = re.findall(r"public:7,\S*\s+mounted\s+(\S+)", shell("sm list-volumes public"))[0]
    stick = f"/mnt/media_rw/{kennung}"
    shell(f"mkdir -p {stick}/Fotos; echo Bild > {stick}/Fotos/Sonne.txt")

    tippe(text=eintrag, kennung="side_panel_entry_title")
    time.sleep(2)
    foto("61-usb-offen")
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
    loesche("Notiz.txt", papierkorb=False, bild="64-usb-loeschen")
    pruefe("Auf dem Stick löschen", not existiert(f"{stick}/Fotos/Notiz.txt"))
    pruefe("Auf dem Stick entsteht kein Papierkorb", not existiert(f"{stick}/{PAPIERKORB}"), shell(f"ls -A {stick}"))
    tippe_leiste(beschreibung=f"Ordner in {eintrag} anzeigen")
    pruefe("Ordnerbaum des Sticks", warte_bis(lambda: "Fotos" in baum()) or rolle_leiste(nach_unten=True) or baum(), seitenleiste())
    foto("65-usb-baum")
    foto("62-usb-favorit")

    shell("sm unmount " + re.findall(r"(public:7,\S*)", shell("sm list-volumes public"))[0])
    pruefe("Nach dem Abziehen zeigt die App den internen Speicher", warte_auf_pfad("Intern", 20) == "Intern", pfad())
    pruefe("USB-Stick verschwindet aus der Leiste", eintrag not in seitenleiste()[0], seitenleiste())
    pruefe("Favorit zeigt, dass der Stick fehlt", seitenleiste()[0].get("Fotos") == "Nicht angeschlossen", seitenleiste())
    tippe(text="Fotos", kennung="side_panel_entry_title")
    time.sleep(1)
    foto("63-usb-entfernt")
    pruefe("Fehlender Ordner wechselt nicht die Ansicht", pfad() == "Intern", pfad())
    starte_app()
    pruefe("Favorit auf dem Stick bleibt erhalten", "Fotos" in seitenleiste()[0], seitenleiste())


def teste_ersten_start():
    print("\n=== Erster Start ohne Berechtigung, mit eingestecktem USB-Stick")
    shell("sm mount " + re.findall(r"(public:7,\S*)", shell("sm list-volumes public"))[0], pruefen=False)
    shell(f"am force-stop {APP}; pm clear {APP}; appops set --uid {APP} MANAGE_EXTERNAL_STORAGE default")
    shell(f"cmd locale set-app-locales {APP} --locales de-DE", pruefen=False)
    starte_app(warten=False)
    foto("70-erster-start")
    tippe(text="OK")
    time.sleep(3)
    foto("71-einstellungen")
    schalter = finde(enthaelt="manage all files") or finde(enthaelt="Dateien verwalten")
    pruefe("Android fragt nach dem Zugriff auf alle Dateien", schalter, bildschirm())
    schalter.tippen()
    time.sleep(1)
    shell("input keyevent BACK")
    pruefe("Danach sind die Dateien zu sehen", warte_auf(text="Download", kennung="item_name", sekunden=20), bildschirm())
    foto("72-nach-erlaubnis")
    stick = next((titel for titel in seitenleiste()[0] if titel.startswith("USB")), None)
    pruefe("USB-Stick ist aufgeführt", stick, seitenleiste())
    tippe(text=stick, kennung="side_panel_entry_title")
    pruefe("Hinweis auf den nötigen Neustart", warte_auf(enthaelt="erst beim Start der App frei"), bildschirm())
    foto("73-neustart")
    tippe(text="OK")
    time.sleep(4)
    pruefe("Nach dem Neustart ist der Stick offen", warte_auf_pfad("USB", 25) == "USB", (pfad(), bildschirm()))
    foto("74-nach-neustart")


def anzeige():
    return shell("pidof surfaceflinger; pidof system_server", pruefen=False).split()


def pruefe_abstuerze():
    protokoll = re.sub(r"^\S+ \S+ +\d+ +\d+ ", "", shell("logcat -d -b crash", pruefen=False), flags=re.M)
    bloecke = re.split(r"(?=^E AndroidRuntime: FATAL EXCEPTION|^F DEBUG +: \*\*\* \*\*\*)", protokoll, flags=re.M)
    eigene = [b for b in bloecke if f"Process: {APP}" in b or f">>> {APP}" in b]
    # stürzt das simulierte System ab, reißt es auch die App mit
    eigene = [b for b in eigene if "DeadSystem" not in b and "DeadObjectException" not in b]
    pruefe("Keine Abstürze der App", not eigene, "\n".join(eigene)[:5000])
    haenger = re.findall(rf"ANR in {re.escape(APP)}.*(?:\n.*){{0,12}}", shell("logcat -d -s ActivityManager", pruefen=False))
    pruefe("Die App hat immer reagiert", not haenger, "\n".join(haenger)[:5000])
    for zeile in sorted(set(re.findall(r"Abort message: .*|>>> \S+ <<<", protokoll))):
        print("  im Simulator:", zeile)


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
        "papierkorb": (
            lambda: teste_papierkorb(karte), lambda: teste_baum(karte), lambda: teste_aussehen(karte), teste_einstellungen
        ),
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
