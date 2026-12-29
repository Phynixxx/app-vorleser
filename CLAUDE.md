# App-Vorleser

Android-App, die Benachrichtigungen ausgewählter Apps per Sprachausgabe vorliest. Privates Projekt von Yorrick,
läuft auf seinem Google Pixel 8 Pro. Kein Play Store.

## Grundsatz
Das Projekt ist komplett kostenlos. Keine Dienste, Bibliotheken oder Modelle, die Geld kosten oder eine
Zahlungsart verlangen. Kostenlose Stufen sind okay (z. B. Gemini API Free Tier, GitHub Actions bei öffentlichem Repo).

## Zusammenarbeit
- Antworten an Yorrick auf Deutsch, in kurzen Sätzen. Texte in der App richten sich an ihre Nutzer.
- „Fertig“ oder „live“ heißt: geprüft, mit Beleg. Nenne, was geprüft wurde, das Ergebnis und was offen ist.
- Befunde von Subagenten, aus Notizen oder aus Übergaben am Code prüfen, bevor sie übernommen werden.
- Messen statt raten. Was nicht gemessen ist, heißt Vermutung. Eigene Fehler offen nennen.
- Auf Yorricks PC pusht nur Yorrick. Cloud-Sitzungen pushen nur Feature-Branches, siehe „GitHub, Versionen und Updates“.
- Dieses Repo ist öffentlich. Nichts Privates hineinschreiben, auch nicht in Commits oder die Übergabe.

## Stack
- Kotlin 2.0.21, Jetpack Compose (BOM 2024.12.01), Material 3 (Terrakotta, Dynamic Color per Schalter)
- AGP 8.7.3, Gradle 8.14.3 über den Wrapper, JDK 17+
- compileSdk und targetSdk 35, minSdk 29
- Paket und applicationId: `de.yorrick.appvorleser`
- Einstellungen in SharedPreferences (`Prefs.kt`), keine Datenbank

## Dateien
- `VorleserService.kt` – NotificationListenerService, filtert und entscheidet, ob vorgelesen wird
- `Ansage.kt` – einfache Ansage ohne KI, Erkennung von Rückfrage (über „?“, bei Claude nur im Text), Freigabe und Fertig im Fallback ohne KI (Stichwörter nur im Text, Verneinung nur bei Fertig), Leermeldungen werden nur über die KI erkannt und still, ohne KI werden sie als „Hinweis von Claude.“ angesagt (nie still, bei eindeutigen Sätzen wie „nichts für dich zu tun“ auch nicht „fertig“; reine Logik, hat Unit-Tests). Ist auch der Fallback.
- `KiDeutung.kt` – deutet Benachrichtigungen über die kostenlose Gemini API (Modell gemini-3.1-flash-lite,
  Ersatz gemini-3.5-flash) und liefert Art (sieben: FREIGABE, RUECKFRAGE, ERINNERUNG, NACHRICHT, FERTIG, HINWEIS, LEERLAUF) plus Ansage und Feld `thema` als JSON
- `Regeln.kt` – feste Regeln für typische Erinnerungen (Wasser, Essen, Medikamente), greifen vor der KI
- `Sammelansage.kt` – fasst mehrere Benachrichtigungen zu einer Ansage zusammen (reine Logik, hat Unit-Tests)
- `Ruhezeit.kt` – prüft, ob gerade Ruhezeit ist, auch über Mitternacht, berechnet Ruhezeit-Ende und Verfall (reine Logik, hat Unit-Tests)
- `Ruhezeitspeicher.kt` – merkt Rückfragen, Freigaben, Erinnerungen und Claudes Fertigmeldungen der Ruhezeit (App, Art, Zeit; eigene SharedPreferences, höchstens 50)
- `Morgenberichtspeicher.kt` – merkt Claude-Meldungen der Ruhezeit mit Titel und Text für den Morgenbericht und baut die KI-Eingabe (eigene SharedPreferences, höchstens 30; hat Unit-Tests)
- `RuhezeitReceiver.kt` – Alarm-Empfänger zum Ruhezeit-Ende, weckt die Zusammenfassung im Dienst und hält dabei höchstens 25 s wach (`goAsync`)
- `Speaker.kt` – Sprachausgabe auf Deutsch, senkt währenddessen andere Audio-Wiedergabe ab, spielt optional einen Gong
  vor der Ansage (MediaPlayer im eigenen Prozess) und bricht die Ansage ab, wenn das Handy mit dem Display nach unten hingelegt wird
- `tools/toene.py` – erzeugt die vier Gong-Töne selbst (numpy, ffmpeg); Ergebnis: `res/raw/gong_*.ogg`
- `Absturz.kt` – Diagnose: Handler für ungefangene Ausnahmen (schreibt „Absturz“ synchron in den Verlauf) und Protokoll früherer Prozessenden (`getHistoricalProcessExitReasons`, ab API 30)
- `Prefs.kt` – Einstellungen
- `Updater.kt` – liest das neueste GitHub-Release, lädt die APK mit Fortschritt und übergibt sie an den Android-Installer
- `UpdateController.kt` – prozessweiter Zustand des Updates (Prüfen, Laden, Bereit, Fehler), überlebt das Neuöffnen der App
- `VorleserTile.kt` – Schnellschalter-Kachel, schaltet den Vorleser an und aus
- `MainActivity.kt` – Activity (Lebenszyklus, Speaker, Update-Anbindung, Berechtigungen) und Navigation zwischen Start und den Unterseiten
- `Farben.kt` – Farbschema Terrakotta (hell und dunkel), Standard der App
- `SettingsState.kt` – beobachtbarer Spiegel der Einstellungen für alle Ansichten, schreibt Änderungen sofort in `Prefs`
- `Komponenten.kt` – gemeinsame Bausteine: gruppierte Listenzeilen, Gerüst der Unterseiten, Abschnittstitel, App-Symbol, Zeit- und Auswahldialog
- `StartScreen.kt` – Übersicht mit Statuskarte, Test-Ansage, Zugriffs- und Update-Karte, letztem Verlaufseintrag und den Zeilen zu den Unterseiten
- `AnsagenScreen.kt` – Seite „Ansagen“: wann und was vorgelesen wird, Beispielsätze
- `RuhezeitScreen.kt` – Seite „Ruhezeit & Morgenbericht“
- `StimmeScreen.kt` – Seite „Stimme & Gong“: Engine, Stimme, Tempo, Gong
- `SystemScreen.kt` – Seite „System“: Farben, Zugriff, Schnellschalter, Verlauf, Version und Updates
- `AppsScreen.kt` – Seite „Apps“ mit Suche, Haken pro App und KI-Haken
- `KiScreen.kt` – Seite „KI-Deutung“ mit Schalter, Schlüssel, Beispielen und Apps mit KI
- `Verlauf.kt` – Verlauf der letzten 30 Benachrichtigungen angehakter Apps mit Ergebnis (eigene SharedPreferences, ohne Titel und Text; gespeichert wird nur der gesprochene Satz, der mit „Inhalt mit vorlesen“ bzw. „Thema nennen“ Inhalt bzw. Thema enthalten kann; beim Morgenbericht nur Metadaten, nie sein Text; zu jeder Deutung wird als Metadatum die Quelle gespeichert: Regel, KI, KI (Zwischenspeicher) oder ohne KI mit Grund; Ringpuffer hat Unit-Tests)
- `VerlaufScreen.kt` – Seite „Letzte Benachrichtigungen“ mit dem Verlauf, neueste zuerst

## GitHub, Versionen und Updates
- Repo: https://github.com/Phynixxx/app-vorleser (öffentlich, Quelle der Wahrheit)
- Jeder Push startet `.github/workflows/release.yml`: Unit-Tests, Build und Signaturprüfung.
  Nur auf `main` entsteht danach ein GitHub-Release mit der APK, das die App über den Update-Knopf anbietet.
- **Cloud-Sitzungen** dürfen Feature-Branches pushen und Pull Requests öffnen. Nach `main` bringt nur Yorrick etwas:
  Cloud-Sitzungen pushen nie auf `main` und führen keinen Pull Request zusammen.
  Grund: Jeder Push auf `main` baut ein Release, das die App als Update anbietet, auch bei reinen Doku-Änderungen.
- Größere Änderungen erst auf einem Branch bauen lassen, dann per `git merge --ff-only` nach `main`
  (kein Merge-Commit, sonst steht „Merge branch …“ als Release-Text in der App).
- Die Release-Beschreibung ist die Commit-Nachricht. Erste Zeile kurz und auf Deutsch, die App zeigt sie an.
- versionCode = Minuten seit 1.1.2026 (UTC), lokal und auf GitHub gleich berechnet, damit jeder neue Build ein Update ist.
- Signatur: GitHub nutzt Yorricks Android-Studio-Debug-Schlüssel aus dem Secret `DEBUG_KEYSTORE_B64`.
  Nie einen Schlüssel ins Repo legen. Wechselt der Schlüssel, passen Updates nicht mehr über die installierte App.

## Befehle (Windows)
- Bauen: `gradlew.bat assembleDebug` → `app\build\outputs\apk\debug\app-debug.apk`
- Unit-Tests: `gradlew.bat testDebugUnitTest`
- Lint: `gradlew.bat lintDebug`
- Aufs Handy: `gradlew.bat installDebug` (vorher `adb devices` prüfen)

## Gerät und Installation
- Der PC hat keinen USB-C-Anschluss und hängt per LAN am Router. Das Handy wird über WLAN-Debugging verbunden
  (`adb pair <IP:Port>`, dann `adb connect <IP:Port>`), PC und Handy hängen am selben Router.
- Per adb installierte Builds sind in der Regel nicht von der Android-Sperre „Eingeschränkte Einstellungen“ betroffen.
  Per APK-Datei installierte schon: dann App-Info → ⋮ → „Eingeschränkte Einstellungen zulassen“.

## Festgelegtes Verhalten (nicht ohne Rückfrage ändern)
- Vorgelesen werden nur angehakte Apps, Claude (`com.anthropic.claude`) ist standardmäßig angehakt
- „Nur wenn Ton an ist“: still bei Lautlos, Vibration und während Anrufen (echter Anruf oder laufende Sprach-App, nicht schon bei hängendem Gesprächsmodus). „Bitte nicht stören“ bzw. Schlafenszeitmodus halten nicht auf (Entscheidung Yorrick), still ist sonst nur die Ruhezeit.
- Standard ist ein Kurzhinweis. Bei Claude ohne „Inhalt mit vorlesen“ nur einer von vier festen Sätzen:
  „Claude braucht deine Freigabe.“, „Claude hat eine Rückfrage.“, „Claude ist fertig.“ oder „Hinweis von Claude.“.
  Ohne Chattitel, außer mit Schalter „Thema nennen“ (Standard aus, Entscheidung Yorrick). Der Inhalt kommt nur mit Schalter.
  Bewusste Ausnahme ist der Morgenbericht: Er nennt Inhalte und hat dafür seinen eigenen Schalter.
- Claude-Meldungen ohne Neuigkeit oder Aufgabe (nichts zu tun, nächster Check später) werden nicht vorgelesen,
  nur im Verlauf (Entscheidung Yorrick). Rückfragen und Freigaben haben Vorrang.
  Leermeldungen werden nur über die KI erkannt und still. Ohne KI werden sie als „Hinweis von Claude.“ angesagt
  (nie still, nicht „fertig“; erkannt an eindeutigen Sätzen wie „nichts für dich zu tun“).
- Native Optik: Material 3, keine Web-Optik. Standard ist die App-Farbe Terrakotta, Dynamic Color (Farben vom Hintergrundbild) per Schalter.
- KI-Deutung: Bei Claude klar unterscheiden zwischen „Claude braucht deine Freigabe“ (wartet auf Erlaubnis),
  „Claude hat eine Rückfrage“ (nachschauen), „Claude ist fertig“ (Aufgabe erledigt) und „Hinweis von Claude“ (nur Info).
  Freigabe und Fertig gibt es nur bei Claude; bei anderen Apps werden sie Rückfrage und Hinweis. Erinnerungen anderer Apps (z. B. Yazio, Wasser) als freundliche Erinnerung.
  Leermeldung gibt es nur bei Claude, sie wird nie gesprochen. Die KI-Sicherung macht daraus bei einem
  Freigabe-Wort FREIGABE (außer es ist verneint und im selben Satzteil mit „offen“, „nötig“ o. Ä. beschrieben, z. B.
  „keine Freigabe nötig“), bei „?“ im Text RUECKFRAGE.
  RUECKFRAGE nur, wenn Claude den Nutzer selbst fragt oder ausdrücklich eine Antwort oder Entscheidung von ihm
  braucht, nicht bei „von dir brauche ich nichts“, reinen Berichten oder wenn andere warten. Der Chattitel zählt nicht.
  Ohne Internet, ohne Schlüssel oder bei Fehlern immer die einfache Ansage aus `Ansage.kt`.
- Der Gemini-Schlüssel liegt nur in den SharedPreferences auf dem Handy, nie im Code oder Repo.
- KI nur für Apps mit KI-Haken (Standard: nur Claude). Andere Apps gehen nie an Google, solange der Haken fehlt.
- Reihenfolge der Deutung: feste Regeln, dann KI (falls für die App erlaubt, mit 24-Stunden-Zwischenspeicher),
  sonst die einfache Ansage. Regeln gelten nie für Chat-Nachrichten und nie für Claude.
- Ruhezeiten (Von/Bis, Standard aus, 22:00 bis 07:00): in dieser Zeit wird nie vorgelesen.
  Rückfragen, Freigaben und Erinnerungen werden gemerkt und nach dem Ende einmal zusammengefasst (Schalter, Standard an),
  beim Ende oder spätestens beim nächsten Entsperren. Bei Claude zählen auch Fertigmeldungen.
  Leermeldungen zählen weder für die Zusammenfassung noch für den Morgenbericht.
  Optionaler Morgenbericht von Claude (Schalter, Standard an, braucht KI-Haken): dafür werden Claude-Texte NUR in der
  Ruhezeit lokal gemerkt und nach dem Bericht gelöscht. Gemerkt wird nur, wenn KI, Schlüssel und KI-Haken da sind.
  Im Verlauf stehen vom Bericht nur Metadaten (Anzahl Meldungen und Wörter). Scheitert die KI beim Alarm
  vorübergehend (oder fehlt das Netz), wird einmal bis zum Entsperren verschoben (bei eingeschaltetem Bildschirm stattdessen ein neuer Versuch nach 60 s),
  sonst kommt die kurze Zusammenfassung.
  Claudes Rückfragen und Freigaben dürfen nie untergehen: nennt der Bericht sie nicht, wird ein fester Satz angehängt.
- Sammelansage (Standard an): Benachrichtigungen innerhalb von 3 Sekunden ergeben eine gemeinsame Ansage,
  Freigaben und Rückfragen werden zuerst genannt. Eine einzelne Benachrichtigung wird normal angesagt.
- Gemini Nano auf dem Gerät scheidet aus: Pixel 8 Pro nicht unterstützt, Hintergrundnutzung blockiert.
- Gong vor der Ansage: Standard aus, vier selbst erzeugte Töne zur Auswahl,
  optional nur bei Rückfragen und Freigaben (Schalter, Standard aus).
- Umdrehen stoppt die Ansage: Standard an, wirkt nur auf eine laufende Ansage, nie auf künftige.
- Stimme: wählbare Sprach-Engine (z. B. SherpaTTS mit Piper-Stimme „thorsten“, kostenlos und offline) und Stimme.

## Subagenten in diesem Projekt

In `.claude/agents/` liegen kuratierte Subagenten. Sie sind bewusst so
konfiguriert und dürfen nicht „vereinfacht" werden:

- `minimal-change-engineer` (sonnet) — baut. Liefert den kleinstmöglichen Diff
  und listet die Follow-ups auf, die er bewusst nicht gemacht hat.
- `code-reviewer` (opus) — prüft Diffs. Bewusst **ohne** `Edit`/`Write`.
- `reality-checker` (opus) — Gate vor der Installation aufs Handy. Bewusst **ohne** `Edit`/`Write`.
  In dieser Projektkopie ist sein Prüfablauf auf Android und Gradle umgestellt.

Ein Gate-Agent, der schreiben darf, prüft seine eigene Arbeit. Ergänze bei diesen
beiden niemals `Edit` oder `Write` in der Tool-Allowlist.

### Arbeitsweise

Der Prüfumfang folgt der Änderung. Im Zweifel gilt die höhere Stufe.

| Änderung | Umsetzung und Prüfung |
|---|---|
| Texte, Farben, Abstände, Doku | Selbst umsetzen, betroffene Stelle prüfen, bei Code zusätzlich bauen |
| Normale Logik | Selbst umsetzen, Unit-Tests und Build, danach einmal `code-reviewer` |
| Vorlesen oder Schweigen, Ruhezeit, KI-Deutung und Datenschutz, gespeicherte Einstellungen, Berechtigungen, Dienst, Updater, Signatur, Workflow | Volle Kette: `minimal-change-engineer`, `code-reviewer`, `reality-checker` |

Die volle Kette hat höchstens zwei Reparaturrunden. Was danach noch auffällt, geht als Befund an Yorrick.
Jeder Schritt der Kette ist ein eigener Auftrag, damit niemand die eigene Arbeit prüft.

### Umgang mit den Ergebnissen

- Der `code-reviewer` neigt dazu, zu milde zu gewichten. Prüfe bei „Blocker:
  keine" nach, ob unter den Suggestions etwas steht, das einen Absturz, verlorene
  Einstellungen oder einen dauerhaft stummen Dienst ermöglicht. Sowas ist ein Blocker.
- `NEEDS WORK` vom `reality-checker` ist eine Information, keine Sperre. Es
  bedeutet, dass Belege fehlen — nicht, dass nicht installiert werden darf. Die
  Entscheidung trifft Yorrick.
- Erfinde niemals Evidenz, um ein PASS zu erreichen. Fehlende Belege werden
  benannt, nicht ersetzt.

### Scope-Disziplin

Wenn ein Auftrag ausdrücklich Punkte ausschließt, sind das bewusste
Entscheidungen und keine Versäumnisse. Erledige sie nicht „bei der Gelegenheit"
mit. Melde stattdessen, was dir aufgefallen ist, und lass es entscheiden.

## Übergabe zwischen Sitzungen

Der Stand steht in `SESSION_HANDOFF.md`. Das ist die einzige Übergabe, für PC und Cloud gleich.

- **Am Anfang:** Datei lesen und mit `git status` und `git log -5` vergleichen. Weicht beides ab, gilt das Repo.
- **Am Ende:** Datei aktualisieren, unter 150 Zeilen: Stand, Belegt, Offen, Nächster Schritt, Fallstricke.
  Dauerhafte Regeln gehören in diese Datei hier. Älteres wörtlich nach `archiv/` verschieben, nichts löschen.
- Die Übergabe kommt in denselben Commit wie die Änderung. Ein eigener Commit auf `main` würde beim Push
  ein neues Release auslösen, mit der Übergabe als Text in der App.
