# App-Vorleser

Android-App (Kotlin, Jetpack Compose, Material 3), die Benachrichtigungen ausgewählter Apps vorliest.
Claude (`com.anthropic.claude`) ist standardmäßig ausgewählt.

## Funktionen
- Haken pro App: welche Apps vorgelesen werden
- „Nur wenn Ton an ist“: still bei Lautlos, Vibration und während Anrufen. „Bitte nicht stören“ bzw. Schlafenszeitmodus halten nicht auf, still ist sonst nur die Ruhezeit.
- Kurzhinweis („Claude braucht deine Freigabe.“, „Claude hat eine Rückfrage.“, „Claude ist fertig.“ oder „Hinweis von Claude.“, optional mit Thema) oder auf Wunsch mit Inhalt
- KI-Deutung über die kostenlose Gemini API (eigener Schlüssel, wird nur auf dem Handy gespeichert)
- KI nur für freigegebene Apps (Haken „KI“ in der App-Liste, Standard nur Claude)
- Feste Regeln für Erinnerungen wie Wasser trinken, ganz ohne KI
- Ruhezeiten mit Von/Bis
- Zusammenfassung nach der Ruhezeit: Freigaben, Rückfragen, Erinnerungen und Claudes Fertigmeldungen werden gemerkt und einmal angesagt (beim Ende oder beim nächsten Entsperren)
- Morgenbericht von Claude (braucht KI): kurz erzählt, was auf dich wartet, was erledigt ist und was ansteht. Die Claude-Texte werden nur in der Ruhezeit lokal gemerkt und danach gelöscht. Eigener Schalter, im Verlauf stehen davon nur Zahlen
- Mehrere Benachrichtigungen kurz hintereinander werden zu einer Ansage zusammengefasst
- Wählbare Sprach-Engine, Stimme und Sprechtempo
- Update-Knopf für neue Versionen aus den GitHub-Releases, mit Fortschrittsbalken
- Schnellschalter-Kachel in den Schnelleinstellungen
- Musik wird während der Ansage kurz leiser gestellt
- Doppelte Ansagen bei Updates derselben Benachrichtigung werden unterdrückt

## Bauen
Voraussetzung: Android SDK (z. B. über Android Studio), JDK 17+.

```
gradlew.bat assembleDebug
gradlew.bat testDebugUnitTest
```

Die APK liegt danach unter `app/build/outputs/apk/debug/app-debug.apk`.

## Updates
Jeder Push auf `main` baut die App auf GitHub und veröffentlicht sie als Release.
In der App erscheint dann „Neue Version verfügbar“ mit einem Knopf zum Aktualisieren und einem Fortschrittsbalken.
Beim ersten Mal fragt Android, ob App-Vorleser Apps installieren darf. Schlägt Google Play Protect einen Scan vor,
„App scannen“ wählen.

## Installieren ohne USB
APK aufs Handy bringen (z. B. Google Drive oder Chat-Download), antippen, Installation aus dieser Quelle erlauben.
Alternativ per WLAN-Debugging (PC per LAN am selben Router reicht): Entwickleroptionen → Kabelloses Debugging →
„Gerät über Kopplungscode koppeln“, dann am PC `adb pair <IP:Port>`, `adb connect <IP:Port>` und `adb install app-debug.apk`.

## Erster Start
1. „Zugriff erlauben“ tippen und den Schalter für App-Vorleser aktivieren.
2. Ist der Schalter ausgegraut (bei per Datei installierten Apps üblich): App-Info öffnen → ⋮ → „Eingeschränkte Einstellungen zulassen“, dann nochmal.
3. „Test-Ansage“ tippen.

## Aufbau
- `VorleserService.kt` – NotificationListenerService, filtert und entscheidet, ob vorgelesen wird
- `Ansage.kt` – baut den Ansagesatz (Rückfrage-Erkennung über „?“)
- `Speaker.kt` – Sprachausgabe (Deutsch) mit Audio-Ducking
- `Prefs.kt` – Einstellungen (SharedPreferences)
- `MainActivity.kt` – Einstellungsbildschirm

## Ideen für später
- Offline-Stimme SherpaTTS (Piper „thorsten“) als Standardempfehlung testen
