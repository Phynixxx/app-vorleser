# App-Vorleser: Übergabe

## Stand
- 29.12.2026, Branch `main`. Letzter veröffentlichter Commit: `816f161` (28.12.2026).
- Danach nur Regeln und Prüfagenten für Claude angepasst, kein App-Code.
- Alle Feature-Branches auf GitHub sind in `main` enthalten.

## Belegt
- GitHub-Lauf zu `816f161` auf `main`: erfolgreich (Unit-Tests, Build, Signaturprüfung, Release).
- 29.12.2026 lokal mit JDK 21: `gradlew testDebugUnitTest`, 83 Tests bestanden, EXIT=0.

## Offen
- Beim Anlegen dieser Datei waren keine offenen App-Punkte im Repo notiert. Yorrick ergänzt sie bei Bedarf.

## Nächster Schritt
- Noch keiner festgelegt.

## Fallstricke
- Jeder Push auf `main` veröffentlicht ein Release. Die Commit-Nachricht ist der Text, den die App anzeigt.
- Gradle 8.14 startet nicht mit Java 25, das neue Android-Studio-Versionen mitbringen. `JAVA_HOME` auf ein JDK 17 oder 21 setzen.
