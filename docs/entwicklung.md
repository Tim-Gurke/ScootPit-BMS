# Entwicklung und dauerhafte Signierung

[← Übersicht](../README.md)

## Stand 1.6.15

`versionName` ist **1.6.15**, `versionCode` **49**. Die Versionsanzeige im Appkopf und am Ende der Einstellungen liest die installierte Paketversion aus. Die vorhandene App-ID und Release-Signatur werden für Updates weiterverwendet.

`TripStorage` legt neue Fahrten im internen App-Speicher ab. `TripFileMigration` kopiert alte app-eigene externe Dateien profilweise, verifiziert SHA-256, überschreibt keine abweichenden Dateien und löscht alte Kopien erst nach erfolgreicher Prüfung des zugehörigen Dateisatzes. Die Regressionstests prüfen Konflikte, Wiederaufnahme und fehlenden Zielspeicher; der Android-Test prüft die tatsächliche Dateimigration und Freigabe über den FileProvider. Automatische System-Backups und Geräteübertragungen sind durch Manifest und explizite Ausschlussregeln gesperrt. Der FileProvider ist auf Fahrtenordner begrenzt; interne Status-Broadcasts sind paketgebunden. Autorisierte Gegen-Apps werden weiterhin über die bestehende Paket-/Signaturprüfung zugelassen.

### Bestehende Funktionen aus 1.6.13

`AverageTracker.recordRideDelta` behandelt eine ausgeschlossene Pause ohne Zuwachs als vollständig, auch wenn das BMS gerade nicht erreichbar ist. Fortsetzen ergänzt keinen künstlichen Lückenmarker; Beenden aus der Pause wertet zuerst den eingefrorenen Stand aus. Alte Rohsummen bleiben erhalten. `energyIncomplete` und `recordedWhPerKm` erlauben die mit **≈** gekennzeichnete Anzeige erfasster Energie je Strecke. Der Java-Regressionstest deckt Pause, Persistenz, Fortsetzen, Beenden aus Pause und eine echte Messlücke ab.

`BmsShareProvider` stellt gültige Basisframes ausschließlich der lokalen offiziellen Watt’n’Pit-App bereit; Paketname und Signatur werden geprüft. Der Provider bietet keine MOS-Schaltmethode. `BmsLinkLease` koordiniert den BLE-Besitz mit ScootPit-Vorrang, Trennpausen und Ablauf einer verwaisten Fremdbelegung. Gerätekennung und Zeitstempel dienen der Zuordnung und Aktualitätsprüfung. GPS und Fahrtdateien sind nicht Teil des Protokolls. `BmsLinkLeaseTest` prüft Besitzwechsel, Fristen, Token und Interesse am passenden Gerät. [Bedienung und Hardware-Prüfung](watt-n-pit.md).

Der Screenshot-Modus erzeugt zusätzlich ein Cockpit mit einer ausdrücklich simulierten alten Messlücke sowie die Appinfo am Ende der Einstellungen. Diese Beispiele entstehen im Test-APK. Ein Emulator bestätigt weder reale Bluetooth-Übergabe noch den MOS-Schaltvorgang am Roller.

## Dauerhafte APK-Signatur

Für dieses Projekt ist ein dauerhafter Release-Schlüssel eingerichtet. Die private Schlüsselsicherung separat und sicher aufbewahren. Für alle kommenden Updates denselben Schlüssel verwenden; ein neuer Schlüssel würde die Installation als Update verhindern. Niemals Keystore oder Passwörter ins Repository oder als öffentliches Build-Artefakt legen. Unter **Settings → Secrets and variables → Actions** sind vier Repository-Secrets hinterlegt:

| Secret | Inhalt |
| --- | --- |
| `APP_KEYSTORE_BASE64` | Base64-Inhalt des eigenen Keystores |
| `APP_KEYSTORE_PASSWORD` | Keystore-Passwort |
| `APP_KEY_ALIAS` | Alias des Release-Schlüssels |
| `APP_KEY_PASSWORD` | Passwort dieses Schlüssels |

Base64 ist lediglich ein Transportformat. Der Workflow schreibt den Keystore nur vorübergehend auf den Runner, baut die signierte Release-APK und entfernt die Datei wieder. Für offizielle Veröffentlichungen müssen alle vier Secrets eingerichtet sein; fehlende oder unvollständige Signierung führt zu einem Fehler. Das Artefakt enthält den Signiermodus in `signing-mode.txt`. Release-APKs werden vor Veröffentlichung mit der bekannten Zertifikat-SHA-256 von 1.1.1 verglichen: `c58abf26de59344a21efbc0576e391a36b6179724a0b4fad27a35de03de184fb`. Eine anders signierte Debug-APK ist kein kompatibles Update.

## Offizielle Version

Die öffentliche Version heißt **1.6.15**. Android verwendet intern **versionCode 49**, damit das Update über bereits installierte Versionen funktioniert. Die Versionsbezeichnung kann öffentlich neu beginnen; der interne Code muss bei jedem Update weiter steigen. App-ID und Signierschlüssel bleiben erhalten.

Build: Java 17, Gradle 8.9, Android SDK 35. Die Java-Tests decken Protokoll, Strom-Skalierung und sichere Lastausgangssteuerung mit direkter Stromprüfung, manuelle Fahrtpause mit automatischer Fortsetzung, Reichweite, Raster, Empfang, bestätigten Stillstand, Skalenfarbverläufe, Kontrast inaktiver Skalen im dunklen Design, umgekehrte Skalenrichtung, die Verbrauchsumrechnung pro 10 km, Durchschnittsfenster bis 100000 m, aktuelle Fahrt, unabhängige persistente Reset-Zähler und BMS-Messlücken, Statusposition im Querformatkopf, übernommene Layouts und scrollbare Untermenüs ab; Android Lint und Emulatorprüfungen unter Android 13/15 ergänzen die Prüfung. Die Offline-Höhenkorrektur wird zusätzlich unter Android 8 geprüft. Reales BLE/GPS und Samsung-Routinen müssen am eigenen Roller geprüft werden.



## Screenshots der Bedienungsanleitung

Der UI-Workflow erzeugt über den Modus `guide` des Android-Testläufers und die Aufnahmeroutine `GuideScreenshots` echte Appaufnahmen mit Beispielwerten. Die Beispiele bleiben ausschließlich im Test-APK; die ausgelieferte App enthält keinen simulierten BMS-Datenmodus. Geprüft werden außerdem die Übernahme des neuen Standardlayouts, der Erhalt persönlicher Anordnungen und ein Symbolkontrast von mindestens 4,5:1 im Pausenknopf beider Designs. Screenshots liegen im UI-Artefakt; geprüfte Aufnahmen sind unter `docs/assets/screenshots/anleitung-*.png` eingebunden.

## Höhenbezug und Verbindungsdiagnose in 1.6.10

`AltitudeReference` nutzt `androidx.core:core-location-altitude:1.0.0`. Die Bibliothek liefert die lokale Umrechnung von WGS84-Ellipsoid zu MSL und unterstützt ältere Android-Versionen. Die Berechnung läuft auf einem seriellen Worker; eintreffende Ergebnisse werden nur an dieselbe noch offene Fahrt übergeben. Der ursprüngliche `Location`-Höhenwert bleibt erhalten. Bei fehlgeschlagener Umrechnung wird keine rohe Höhe als MSL ausgegeben.

Aufzeichnungsdateien tragen ihren Höhenbezug; Import erhält ihn. `AltitudeCheck` prüft mit deaktiviertem Netzwerk positive und negative Geoidkorrekturen, fehlende Höhen, unveränderte Rohwerte und beide Export-/Importwege. Bestandsdateien bleiben erhalten. `ConnectionTraceTest` prüft die begrenzte Ereigniszahl, relative monotone Zeiten und das Zurücksetzen der Sitzung. Die Android-Prüfung öffnet außerdem den Diagnose-Dialog und erstellt eine Aufnahme mit einem ausdrücklich markierten Beispielablauf.

Release-Zweige werden vor der Übernahme nach `main` gebaut und geprüft. Nur `main` veröffentlicht ein Release; es bleiben die drei zuletzt veröffentlichten Releases verfügbar.

## Sperrfunktion in 1.6.12

Die in 1.6.11 weiterhin erforderliche Lernreferenz ist vollständig entfernt. `JbdControl.lowLoad` prüft `abs(current) + resolution / 2 < 0.15 A`. Der Dienst sammelt dafür fünf Sekunden frische Messungen und setzt das Zeitfenster bei höherer Last, einer Messlücke oder Verbindungsabbau zurück. Alte `display_current_*`-Einstellungen können zur Erhaltung vorhandener Sicherungen gespeichert bleiben, werden für die Schaltentscheidung aber nicht mehr gelesen. `JbdControlTest` prüft die Freigabe ohne vorherige Fahrt/Referenz, Restströme, Grenzen, grobe oder ungültige Auflösung, manuelle Pause, Bewegung, BMS-Frische und den Lade-MOS-Schutz.

Jeder Schaltversuch trägt eine Anforderungs-ID. Ablehnung, BLE-Fehler, BMS-Ablehnung, Timeout oder Verbindungsabbruch liefern ein zugeordnetes Ergebnis an die Oberfläche. Diese zeigt Fehler einmalig als Dialog und bestätigt Erfolg weiterhin erst nach BMS-ACK und passendem MOS-Readback. Die ausstehende ID übersteht einen Orientierungswechsel. Der Android-Test bestätigt einen Sperrversuch im Dialog und prüft die tatsächliche Ablehnung durch den Dienst ohne frische BLE-Verbindung, die einmalige Fehleranzeige, fremde Ergebnis-IDs, das Speichern einer ausstehenden Anfrage, die neue Warteerklärung und das Cockpit mit alten leeren Referenzwerten. Reales Schalten am BMS bleibt ein Gerätetest.
