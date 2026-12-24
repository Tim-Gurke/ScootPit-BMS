# ScootPit BMS 1.6.15 – Datenschutz- und Sicherheitsupdate

**Für alle, die ihren Roller überwachen wollen, ohne selbst überwacht zu werden.**

- Fahrtdateien (CSV, GPX und Metadaten) in den internen App-Speicher verschoben. Die Übernahme vorhandener Dateien ist wiederholbar, prüft die Inhalte per SHA-256 und überschreibt keine abweichenden Zieldateien. Eigene Sicherungs- und Exportordner bleiben unverändert.
- Automatische Android-Cloud-Backups und System-Geräteübertragungen der App-Daten durch Manifest und Ausschlussregeln deaktiviert.
- Dateifreigabe auf Fahrtdateiordner begrenzt, interne BMS-Statusmeldungen auf ScootPit beschränkt, potenziell persönliche Angaben in Logs reduziert und Diagnose-Zwischenablage als sensibel markiert.
- Unverschlüsselte HTTP-Verbindungen ausdrücklich deaktiviert. Freiwillige Wetter- und Kartenzugriffe über HTTPS bleiben verfügbar.
- MobSF-Befunde für vermeintlich fest hinterlegte Geheimnisse der Version 1.6.14 geprüft: ein öffentlicher Zertifikatsfingerabdruck für die Gegen-App-Prüfung und zwei Datenbank-Schema-Prüfwerte der AndroidX-Bibliothek, keine privaten Schlüssel oder Zugangsdaten.

## Update

Als Update über die vorhandene App installieren, nicht deinstallieren. App-ID `de.wortmonster.jbdtrigger`, Release-Signatur und bisherige BMS-Kopplung bleiben erhalten; versionCode 49. Persönliche Einstellungen und Layouts werden nicht auf neue Standards zurückgesetzt. Bei einer Warnung über unvollständige Übernahme unter **Einstellungen → Speicherorte** erneut versuchen. Konfliktdateien bleiben erhalten. Vor Gerätewechsel oder Deinstallation vollständige bewusste Sicherungen der Einstellungen und Fahrten in selbst gewählten Ordnern anlegen.

Kernfunktionen bleiben lokal, ohne Kontozwang. Die optionalen Wetter- und Kartenfunktionen benötigen Internet; der Datenumfang ist im [Datenschutzabschnitt](README.md#datenschutz) beschrieben. Alte bereits beim System oder einem selbst gewählten Anbieter vorhandene Sicherungen löscht dieses Update nicht.

## Prüfungen

Java-Regressionsprüfungen, Android-Build/Lint, signierte APK und Android-Emulatorprüfungen sind Teil des Release-Ablaufs. Reale BLE-/GPS-/MOS-Steuerung und die physische BMS-Übergabe an die Gegen-App müssen weiterhin am Roller geprüft werden. Keine Änderung der Sperrlogik, der Fahrten-Automatik oder des Cockpitdesigns.

Vorhandene Screenshots der Anleitung zeigen weiterhin die jeweils angegebenen früheren Versionen beziehungsweise Emulator-Beispiele. Ein neuer Screenshot wurde für dieses reine Sicherheitsupdate nicht bereitgestellt.
