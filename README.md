# Kass Dateimanager

Ein Dateimanager für Android-Tablets und -Handys, der rein lokal arbeitet: Er hat keine Berechtigung für den Internetzugriff.

> **Veränderte Version:** Diese App beruht auf [Fossify File Manager](https://github.com/FossifyOrg/File-Manager) 1.6.5 und wurde ab Dezember 2026 verändert. Fossify hat mit dieser Version nichts zu tun. Bitte melde Probleme nicht dort.
>
> *This is a modified version of [Fossify File Manager](https://github.com/FossifyOrg/File-Manager) 1.6.5, changed since December 2026. It is not affiliated with Fossify. Please do not report problems there.*

## Was ist anders als im Original?

- **Seitenleiste** mit den Favoriten, dem internen Speicher, SD-Karten und USB-Laufwerken, jeweils mit freiem Platz. Auf dem Tablet steht sie fest, auf dem Handy klappt sie aus.
- **Ordnerbaum:** Die Speicherorte und ihre Ordner lassen sich in der Leiste mit einem Pfeil aufklappen.
- **Papierkorb** für den internen Speicher und SD-Karten. Gelöschtes lässt sich 30 Tage lang wiederherstellen, dabei wird nie eine andere Datei überschrieben. USB-Laufwerke haben keinen Papierkorb, dort warnt die App vor dem endgültigen Löschen.
- **USB-Laufwerke** öffnen sich direkt, ohne den Umweg über das Auswahlfenster von Android. Auch beim Kopieren und Verschieben stehen sie als Ziel zur Wahl.
- **Kein Netzwerkzugriff:** Die Berechtigungen dafür sind ausdrücklich ausgeschlossen. Jeder Bau schlägt fehl, wenn eine unerwartete Berechtigung auftaucht ([Liste](tools/erlaubte-berechtigungen.txt)).
- **Kein Android-Backup:** Die Einstellungen der App landen weder in der Cloud noch auf anderen Geräten.
- Favoriten auf SD-Karten und USB-Laufwerken bleiben erhalten, wenn das Laufwerk gerade fehlt.
- Eigener Name, eigenes Symbol, eigene App-Kennung und ein eigenes Info-Fenster. Der Spendenaufruf von Fossify erscheint nicht. Wer das Projekt unterstützen möchte, findet es auf [fossify.org](https://www.fossify.org).
- Die Bibliothek „Fossify Commons“ hält Apps mit fremder Kennung für Fälschungen, zeigt dann Warnungen und schaltet Funktionen ab. Beim Bauen wird diese Prüfung auf die Kennung dieser App umgestellt (`AppIdVisitorFactory` in [`app/build.gradle.kts`](app/build.gradle.kts)).

## Wo liegt der Papierkorb?

Gelöschtes bleibt auf demselben Speicher, im versteckten Ordner `.KassPapierkorb` auf der obersten Ebene. Es belegt also weiter Platz, bis der Papierkorb geleert wird oder die 30 Tage um sind. Die App räumt nur auf, wenn sie gestartet wird.

Beim Deinstallieren der App bleibt der Ordner liegen. Wer ihn nicht mehr braucht, leert vorher den Papierkorb.

## Wie entsteht die App?

Der Ablauf [`app-bauen.yml`](.github/workflows/app-bauen.yml) baut sie bei jeder Änderung auf den Rechnern von GitHub. Die fertige APK-Datei steht danach auf der Seite des Durchlaufs unter „Artifacts“. Beim Bauen laufen [Tests](app/src/test/kotlin/org/fossify/filemanager/helpers) für Papierkorb, Ordnerbaum und Leiste. Zum Schluss bedient ein automatischer Test die App auf einem simulierten Tablet und Handy mit SD-Karte und USB-Stick.

Auf einem eigenen Rechner mit installiertem Android SDK geht es mit `./gradlew assembleFossRelease`.

## Versionen

- **2.0.0** (Dezember 2026): Papierkorb und Ordnerbaum
- **1.0.0** (Dezember 2026): Seitenleiste, direkter Zugriff auf USB-Laufwerke, kein Netzwerkzugriff, eigener Name und eigenes Symbol

## Lizenz

Copyright © Fossify und Mitwirkende, Änderungen © 2026 kassandramat

Freie Software unter der [GNU General Public License, Version 3](LICENSE), ohne jede Gewährleistung.
