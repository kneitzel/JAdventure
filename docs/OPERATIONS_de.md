[![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md) · [Übersicht](README_de.md)

# Betriebshandbuch

Die lokale Wiese unterstützt Einzel- und Doppelstart mit einem JSON-Spielstand. Für das Kontoabenteuer einen eigenen Server mit Datenbank betreiben. Die [Nachweise](VERIFICATION_de.md) nennen die Grenzen des privaten Quellbaus. Last- und Dauertests des Servers sind ausgesetzt.

Die [Lizenzhinweise](RIGHTS_de.md) gelten auch für Testpakete. Das geprüfte Spiel enthält seine Desktopbibliotheken. Zum Start der App ist Homebrew entbehrlich. Spiel, Editor und Server bis zur gesonderten Freigabe nur lokal verwenden.

## Inhalt

1. [Installation](#installation)
2. [Start](#start)
3. [Getrennte Prozesse](#getrennte-prozesse)
4. [Frische Welt](#frische-welt)
5. [Funktionsprüfung](#funktionsprüfung)
6. [Spielstand und Wiederherstellung](#spielstand-und-wiederherstellung)
7. [Fehlersuche](#fehlersuche)
8. [Datenbankprofile](#datenbankprofile)
9. [Überwachung und Wiederherstellung](#überwachung-und-wiederherstellung)
10. [Vorhandene Präsentationsdaten auswerten](#vorhandene-präsentationsdaten-auswerten)
11. [Private Weltfreigaben](#private-weltfreigaben)
12. [Compose-Welt lokal betreiben](#compose-welt-lokal-betreiben)

## Installation

**Eigenständiges Spiel.** Archiv für die eigene Plattform vollständig entpacken und den Ordner zusammenlassen. Unter macOS arm64 **JAdventure.app** öffnen, unter Windows x64 **JAdventure.exe** starten und unter Linux x64 **bin/JAdventure** aus dem entpackten Spielordner in einer grafischen Sitzung aufrufen. Das enthaltene Java wird automatisch verwendet. Der Editor bleibt eine separate Installation. Der gewöhnliche lokale Spielstand liegt unter `~/.jadventure/meadow`. Für einen anderen bekannten Spielstand `JADV_SAVE` ausdrücklich setzen. Das Spiel wählt standardmäßig einen freien Loopback-Port. Ist ein mit `JADV_PORT` gesetzter Port belegt, den anderen Prozess beenden oder einen anderen Port wählen.

| Plattform | Archiv | Doppelstart aus dem entpackten Ordner im Terminal |
| --- | --- | --- |
| macOS arm64 | `JAdventure-macos-arm64.zip` | `./JAdventure.app/Contents/MacOS/JAdventure --two` |
| Windows x64 | `JAdventure-windows-x64.zip` | `& '.\JAdventure\JAdventure.exe' --two` |
| Linux x64 | `JAdventure-linux-x64.tar.gz` | `./JAdventure/bin/JAdventure --two` |

**Startfehler prüfen.** Vor dem Entpacken Betriebssystem und Architektur vergleichen. Das Betriebssystem kann eine unpassende Startdatei bereits vor Java abweisen. Archiv und entpackten Ordner über die Paketliste gemäß [P61](ACCEPTANCE_de.md#p61-lokaler-betrieb) vergleichen. Mit `--check-package --check-output=<neue Datei>` schreibt ein intaktes Abbild `PACKAGE_OK` in die Ergebnisdatei. Die Meldung benennt fehlende oder veränderte Bibliotheken. Nach einem gewöhnlichen Fehlstart auf dem Desktop die aktuelle Diagnose in `~/.jadventure/package-start.txt` lesen. Ein vollständig geprüftes Archiv in einen frischen Ordner entpacken. Den Spielstand außerhalb des Abbilds behalten, damit ein Paketwechsel ihn erhält.

**Windows-Grafik.** Das Spiel benötigt einen Treiber mit OpenGL-Core-Profil ab 3.2. Falls der Starter vor dem Öffnen des Fensters endet, steht die Diagnose in `%USERPROFILE%/.jadventure/package-start.txt`. Die Meldung zum OpenGL-Profil bezieht sich auf den in der aktuellen Windows-Sitzung verfügbaren Treiber.

**Linux-Grafik.** Den Starter auf einem lokalen X11- oder Wayland-Desktop mit OpenGL ab 3.2 öffnen. Kann SDL keine Anzeige öffnen, endet der normale Paketstarter mit Status 4. In `~/.jadventure/package-start.txt` steht `Keine grafische Sitzung erreichbar`. Aus einer grafischen Sitzung erneut starten. Für X11 `DISPLAY`, die X11-Systembibliotheken und einen OpenGL-Treiber mit GLX prüfen. Unter nativem Wayland den Socket des Compositors, die Wayland-Systembibliotheken und einen OpenGL-Treiber mit EGL prüfen. Ein Compositor kann seinen Standardsocket in `XDG_RUNTIME_DIR` bereitstellen.

**Quellbaum.** Zum Bauen oder Ändern der Software wie folgt vorgehen.

1. Unter macOS arm64 einen beschreibbaren Quellbaum, Python ab 3.11, JDK 25 und eine grafische Sitzung mit Desktop-OpenGL für jME verwenden. Der separate Offline-Editor nutzt JavaFX. Der Server braucht keine Anzeige.
2. Im Quellprojekt das [Installationsskript](../scripts/install-temurin) starten. Es lädt beim ersten Mal das festgelegte macOS-arm64-JDK von Eclipse Adoptium, prüft SHA-256 und Codesignatur und installiert es unter `~/.local/share/jadventure/temurin-25.0.5.1+2`. Das System-JDK bleibt unverändert. Für eine vorhandene Kopie `JADV_JAVA_HOME` auf deren `Contents/Home` setzen und die Installation überspringen. In jedem Terminal für direkte Java-Aufrufe die Auswahl laden.

```sh
bash scripts/install-temurin
. .mvn/temurin.sh
./mvnw -version
java -version
jpackage --version
```

Temurin 25.0.5.1+2 prüfen. Bei Abweichung `JADV_JAVA_HOME` berichtigen oder entfernen. Der [Gesamtbau](DEVELOPMENT_de.md#bauen) erfordert Netzzugang für fehlende Abhängigkeiten. Er erzeugt Server, Editorabbild, Spielabbild und Entwicklungs-Klassenpfad. Diese Pfade prüfen.

```sh
test -f server/target/quarkus-app/quarkus-run.jar && echo "Server OK"
test -d client/target/lib && echo "Client libraries OK"
test -x editor/target/app/JAdventureEditor.app/Contents/MacOS/JAdventureEditor && echo "Editor OK"
```

Falls beim Entpacken Ausführungsrechte verloren gingen, diese bei vertrauenswürdigen Quellen mit `chmod +x mvnw Editor.command scripts/check-editor Spielen.command "Zu zweit.command" Nachschub.command Muehlenweg.command scripts/check-no-brew` wiederherstellen. Bei beschädigtem App-Paket aus Quellen neu bauen. macOS-Sicherheitsprüfungen aktiviert lassen.

## Start

Im Projektstamm Spiel und Server gemeinsam bauen. Nach Quelländerungen den Bau wiederholen. [Spielen.command](../Spielen.command) ruft [start-game.py](../scripts/start-game.py) auf. Der Starter baut fehlende Laufzeitbibliotheken und bei Bedarf den fehlenden Server. Er prüft die Spielbibliotheken bei jedem Start. Bei Abweichung die [geprüften Eingaben](RIGHTS_de.md) vergleichen und aus passenden Quellen neu bauen. Keine Prüfsummen zur Fehlerumgehung ersetzen.

Die folgenden Starts sind Alternativen. Vor dem Wechsel alle Fenster des vorigen Starts schließen. Für Tests zuerst eine [frische Welt](#frische-welt) wählen.

```sh
./mvnw -B -ntp -pl client,server -am clean package
./Spielen.command
./Spielen.command --meadow
./Spielen.command --player=Robin
./Spielen.command --player=Mira
"./Zu zweit.command"
```

**Einzelstart.** Das Hauptmenü markiert **Kontoabenteuer**, mit `--meadow` stattdessen **Drachenwiese**. Erst die Wahl von Robin oder Mira fordert den lokalen Server an. Mit `--player` startet die gewählte Figur nach einer möglichen Layoutfrage direkt auf der Wiese. Für eine [eigene Modellvariante](DEVELOPMENT_de.md#farbe-ohne-neubau-ändern) beim Einzelstart `--models=/absoluter/Ordner` ergänzen.

**Doppelstart.** [Zu zweit.command](../Zu%20zweit.command) übergibt je Prozess `--pair=true` und einen eigenen `--player`. Die Paaroption allein ist ungültig. Beide Fenster teilen einen Server. Nur ein Fenster fragt gegebenenfalls nach alten Anordnungen. **Welt verlassen** beendet die Sitzung dieser Figur. Der Server bleibt bis zum Schließen des letzten Fensters dieses Starts aktiv.

**Lokaler Server.** In einer sauberen Shell ohne `JADV_DB_*`, `JADV_ACCOUNT_LEVEL`, `JADV_CONFIG` und weitere Kontoeinstellungen starten. `JADV_MODE` weglassen oder `DEMO` wählen. Der Starter gibt den Spielstandordner und die gebundene Adresse aus. Das Serverprotokoll ist temporär. Für dauerhafte Protokolle den Server getrennt starten. Die Vorgaben sind `JADV_SAVE=saves` relativ zum Projektstamm und `JADV_PORT=8787` auf `127.0.0.1`. Mit `JADV_PORT=0` einen freien Port wählen lassen. Vor dem ersten Start mit einem vorhandenen Spielstand eine [Sicherung](#spielstand-und-wiederherstellung) anlegen. Für eine zweite unabhängige Partie sowohl Ordner als auch Port wechseln.

**Vorhandener Server.** Mit `--server=ws://127.0.0.1:8787` einem [laufenden Server beitreten](#getrennte-prozesse). Der Starter öffnet dann keinen eigenen Server und beendet den vorhandenen auch nicht. Nur die Basisadresse ohne Zugangsdaten, Pfad oder Abfrage übergeben. Unverschlüsseltes WebSocket nur auf Loopback verwenden. Bei einem belegten Port gibt es keinen automatischen Beitritt.

**Kontoabenteuer.** Den [Datenbankserver](#datenbankprofile) getrennt starten. Die angegebene Adresse hat Vorrang vor der letzten Kontoanmeldung. Nur erfolgreiche Adressen stehen in `~/.jadventure/servers.txt`. Keine Passwörter in Argumenten oder Protokollen. Mit `"./Zu zweit.command" --check-start` nur den Start in Wegwerfprofilen prüfen. [P18](ACCEPTANCE_de.md#p18-jme) prüft den Einstieg, die [Funktionsprüfung](#funktionsprüfung) das lokale Spiel.

**Figur oder Vorschau fehlt.** Vor dem Aktualisieren der Liste Serveradresse und Konto prüfen. Bei unklarer Antwort zuerst die Liste lesen. Anlage und Löschung nie auf Verdacht wiederholen. Die Figuren gehören zur Datenbanksicherung des Servers. Farbe und Pose sind vorübergehend. Bei „Vorschau nicht verfügbar“ im passenden Bau `python3 scripts/check-rights.py packages` prüfen und P27 wiederholen. Bei Bedarf den passenden Client wiederherstellen.

**Kleidung fehlt.** Zuerst die Proberüstung ablegen. Im Projektstamm `python3 scripts/check-rights.py inputs` und dann `python3 scripts/check-rights.py packages` ausführen. Bei Abweichung die geprüfte Fassung mit beiden GLB-Dateien und ihren JSON-Zuordnungen wiederherstellen, mit `./mvnw clean package` neu bauen und neu starten. P6 wiederholen. Die Anprobe braucht weder eine Rücksicherung der Datenbank noch Blender.

**Drache im Kontoabenteuer bleibt in der Luft.** Zuerst den Landeplatz räumen. Bei einer Abweichung zwischen gemeldeter Phase und Bild die Stände von Spiel und Server zusammen prüfen. GLB und JSON des Jungdrachen mit beiden obigen Rechteprüfungen kontrollieren. Die Belegung mit [P32](ACCEPTANCE_de.md#p32-landung) und die Anzeige mit [P3](ACCEPTANCE_de.md#p3-drache) prüfen. Keine Figur versetzen oder den Spielstand ändern, um eine Landung zu erzwingen.

**Modell abgelehnt.** Nach zehn Sekunden den Hinweis mit F6 erneut anzeigen. F7 stellt das Paket im Spiel wieder her. Eine offene Layoutfrage zuerst schließen. Absoluten lokalen Pfad zu einem vertrauenswürdigen Ordner und direkt darin liegende reguläre Dateien verwenden. Schreibweise, Zugriffsrechte und [Formatgrenzen](DEVELOPMENT_de.md#modelle-und-materialien) prüfen. Vor F8 das Kopieren abschließen. Originale getrennt sichern. Server und Spielstand bleiben unverändert.

**Modellqualität wiederherstellen.** Bei geschlossenem Spiel `~/.jadventure/jme/model-quality.txt` sichern. Die einzelne ASCII-Zeile enthält `HIGH`, `BALANCED` oder `SIMPLE`. Für **Ausgewogen** die Datei beiseitelegen oder die Sicherung vor dem Start zurückkopieren. Wenn das Speichern fehlschlägt, Rechte und Platz wie bei Fenstereinstellungen prüfen. Fällt eine Stufe auf das Paket zurück, unter F6 ihren Basisnamen prüfen. F8 lädt den gewählten Ordner neu.

**Animationsqualität wiederherstellen.** Schließe das Spiel. Sichere `~/.jadventure/jme/animation-quality.txt` und verschiebe die Datei, damit der nächste Start **Ausgewogen** verwendet. Die Datei enthält eine Zeile mit `HIGH`, `BALANCED` oder `SIMPLE`. Spiele die Sicherung bei geschlossenem Spiel zurück. Bei fehlgeschlagenem Speichern meldet das Terminal `Animationsqualität konnte nicht gespeichert werden.` und die aktuelle Auswahl gilt bis zum Ende des Spiels.

**Grafikautomatik wiederherstellen.** Bei beendetem Spiel die Datei `~/.jadventure/jme/automatic-graphics.txt` sichern und für die Standardeinstellung beiseitelegen. Eine Zeile mit `on` aktiviert, `off` deaktiviert die Anpassung. Das Spiel speichert nur ausdrückliche Änderungen. Wirksame Stufen werden beim Neustart aus den gespeicherten Obergrenzen übernommen. In der Grafikdiagnose sind CPU-Zeit, Posenarbeit und GPU-Zeit getrennt. Fehlender Fokus, Laden und Wiederanschluss können die Messung unterbrechen. Ein unbekannter Wert erfordert keine Profiländerung.

**Weltansicht im Kontoabenteuer fehlt.** Serverwahl und Verfügbarkeit des Dienstes prüfen. Während des Neuaufbaus bleibt die alte Szene ausgeblendet. Bei Verbindungsverlust bis zu 30 Sekunden für die Wiederaufnahme abwarten. Bei aktivem Zugang vor einem erneuten Versuch **Welt verlassen** wählen. Bei lokalem Grafikfehler Spielarchiv prüfen und [P28](ACCEPTANCE_de.md#p28-weltbeitritt) mit einem Wegwerfkonto wiederholen. Die Datenbank unverändert lassen. Einen Auftrag mit unklarem Beleg nicht wiederholen.

**Inventarergebnis fehlt.** Wiederanschluss und persönliche Änderung abwarten. Im Stand **Inventar → Neu** wählen. **Gepäck**, beim Dorfschmied **Lager** und **Ausrüstung** prüfen. Bei unklarem Ausgang keine weitere Übertragung auslösen. Prüfen, ob Client und Server aus demselben Bau stammen. Auftrags- und Stückkennungen, Mengen und Zugangsdaten aus öffentlichen Berichten heraushalten. Keine neuen Dateien oder Datenbankumstellung.

**Anzeige sichern.** Schließe alle Spielprozesse. Sichere `~/.jadventure/jme/` vor einer Aktualisierung. Bei `Anordnung konnte nicht gespeichert werden.` oder `Fenstereinstellungen konnten nicht gespeichert werden.` im Terminal die Schreibrechte und den freien Platz prüfen. Verschiebe nur `window-v1.txt` zur Seite, um wieder im Vollbild mit 100 % zu starten. Wähle für eine Werkzeuganordnung zuerst [Standardlayout](USER_GUIDE_de.md#werkzeuge-anordnen). Für die Rückkehr zum gesicherten Stand das Spiel schließen, die [passende Datei](ARCHITECTURE_de.md#prozesse-und-zuständigkeit) unter demselben Namen zurückkopieren und P23 wiederholen. Keine Verknüpfungen einsetzen.

**Alte Anordnungen sichern.** Wähle im Zweifel **Behalten** und schließe beide Fenster. Prüfe direkt in `~/.jadventure/` die Dateien `layout-game.json`, `layout-game-<UUID>.json` mit vollständiger Figuren-UUID und `layout-wizard.json`. Sichere benötigte Originale außerhalb des Profils, bevor du über die [Bereinigung](USER_GUIDE_de.md#einsteigen) entscheidest. Nur eine eigene Sicherung erlaubt die Wiederherstellung gelöschter Dateien. Kopiere sie bei beendetem Spiel unter dem ursprünglichen Namen zurück, ohne vorhandene Dateien zu überschreiben. Die neue Ansicht bleibt davon unabhängig.

Bleibt eine Datei erhalten, prüfe die Meldung und den Pfad im Terminal. Mit **Weiter** siehst du weitere betroffene Pfade. Erhalte bei einem Konflikt auch die gemeldete Datei unter `.layout-check-…`, bis du sie gesichert hast. Kontrolliere Eigentümer, Zugriffsrechte und zwischenzeitliche Änderungen. Veröffentliche Pfade mit Kennungen nicht. Das Spiel bleibt nutzbar. Löse nach der Klärung **Jetzt prüfen** aus. Unter `jme/layout-prompt-v1.txt` unterdrückt `off` die Nachfrage. Über **Wieder fragen** stellst du `on` ein.

**Editor.** [Editor.command](../Editor.command) öffnen, die [Vorlage](examples/muehlenweg.json) als `welt.json` im Projektstamm speichern und schließen. Mit dem ersten Befehl erneut öffnen. Nach dem Schließen mit dem zweiten das Laden allein im Server prüfen.

```sh
./Editor.command welt.json
java "-Djadv.save=$(mktemp -d)" "-Djadv.world=$PWD/welt.json" -Djadv.level=gesperrt -Dquarkus.http.port=8878 -jar server/target/quarkus-app/quarkus-run.jar

```

Für ein neues Level `gesperrt` durch dessen ID ersetzen. Eine Datei jeweils in nur einem Editor bearbeiten. Vor dem Überschreiben JSON sichern. Für die Fortsetzung einer unveränderten Partie die vorherige Datei wiederherstellen. Bei Speicherfehler den Editor offen lassen, die Statusmeldung prüfen und einen beschreibbaren lokalen Ordner versuchen. Siehe [Bedienung](USER_GUIDE_de.md#welteditor).

**Bauteileditor aktualisieren.** Server stoppen, Weltdatei und Spielstand getrennt sichern. Beide Anwendungen mit `./mvnw clean verify` neu bauen. Bestehende Teile mit Schema 1 lassen sich weiter öffnen. Für Dateien mit optionalen `items` zueinander passende Versionen verwenden. Eine Kopie im Editor öffnen und bei Änderungen am aufgelösten Level mit einem frischen Spielstand testen.

## Getrennte Prozesse

**V2-Entwicklungsserver · JADV-206.** Im Projektverzeichnis mit `./mvnw -B -ntp -pl game-server-v2 -am package` bauen und `java -jar game-server-v2/target/quarkus-app/quarkus-run.jar` ausführen. Quarkus lauscht auf `127.0.0.1:8790`. Startmeldung prüfen und mit Strg+C beenden. `GET /`, `/account` und `/play/Robin` liefern in diesem Stand HTTP 404. Bei belegtem Port `-Dquarkus.http.port=0` vor `-jar` setzen und den gewählten Port aus der Startmeldung lesen. Dieser Prozess verwendet weder Datenbank noch Spielstandverzeichnis. Spielbare Welten wie bisher im bestehenden Spiel starten. [V2-Spielvertrag](ARCHITECTURE_de.md#v2-spielvertrag)

Für dauerhafte Protokolle und unabhängige Clients Server in Terminal A starten. Auf `Listening on: http://127.0.0.1:8787` warten. Dieses Terminal für Strg+C offen lassen. Relative Verzeichnisse beziehen sich auf das Arbeitsverzeichnis des Prozesses.

```sh
mkdir -p saves
java "-Djadv.save=$PWD/saves" -Dquarkus.http.port=8787 \
  -jar server/target/quarkus-app/quarkus-run.jar 2>&1 | tee -a saves/server.log
```

Im Projektstamm in Terminal B Robin, in Terminal C Mira verbinden. Für ein gemeinsames Fensterpaar stattdessen nur den dritten Befehl ausführen. Für einen Testserver den Port jeweils durch den tatsächlich gebundenen Port ersetzen.

```sh
./Spielen.command --player=Robin --server=ws://127.0.0.1:8787
./Spielen.command --player=Mira --server=ws://127.0.0.1:8787
"./Zu zweit.command" --server=ws://127.0.0.1:8787
```

Jeder Name kann auf derselben Wiese nur einmal aktiv sein. Bei einer Doppelanmeldung bleibt die erste Sitzung bestehen. Zuerst beide Sitzungen verlassen und dann den Server in Terminal A mit Strg+C beenden. Bei einem vom Starter betriebenen Server beendet das letzte zum Starter gehörende Fenster auch den Server für später beigetretene Gäste.

| Einstellung | Vorgabe | Geltung |
| --- | --- | --- |
| `-Dquarkus.http.port` | 8787 | Server |
| `-Djadv.save` | `saves` | Server |
| `-Djadv.seed` | 1937 | Server. Startwert für die Drachenbewegung. |
| `-Djadv.spawns` | eingebaut | Server. Lokale JSON-Datei als vollständiger Ersatz der Fundstellen. |

## Frische Welt

**Mit dem Starter.** Pro Test ein eigenes Profil und einen eigenen Spielstand verwenden. Die folgenden Befehle nach dem gemeinsamen Bau einzeln ausführen. Vor dem nächsten Start beide Fenster schließen. Für die Wiederaufnahme den ersten Spielbefehl mit demselben `trial` wiederholen.

```sh
trial=$(mktemp -d)
echo "${trial:?}"
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" JADV_SAVE="${trial:?}/save" JADV_PORT=0 "./Zu zweit.command"
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" ./Nachschub.command
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" ./Muehlenweg.command gesperrt
JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" ./Muehlenweg.command frei
```

[Nachschub.command](../Nachschub.command) nutzt standardmäßig Port 8877, [Muehlenweg.command](../Muehlenweg.command) Port 8878 und ohne Argument `gesperrt`. Beide Beispiele öffnen zwei Fenster und verwenden bei jedem Start einen neuen temporären Spielstand. Sie ersetzen geerbte Werte für `JADV_SAVE`, `JADV_SPAWNS`, `JADV_WORLD` und `JADV_LEVEL` durch ihre eigenen Vorgaben. `JADV_PORT` kann den Port ändern. Bei regulärem Ende entfernt der Starter die Beispielspielstände. Die Anordnungen bleiben im angegebenen Benutzerprofil. [Beispiele spielen](USER_GUIDE_de.md#weiterspielen)

**Mit getrenntem Server.** Pro Test ein temporäres Verzeichnis verwenden. In einem zweiten Terminal nach der Startmeldung `trial=$(mktemp -d)` und anschließend `JAVA_TOOL_OPTIONS="-Duser.home=${trial:?}" "./Zu zweit.command" --server=ws://127.0.0.1:8877` ausführen. Für den Mühlenweg Port 8878 verwenden. Zum Beenden beide Fenster schließen und den Server mit Strg+C anhalten. Den ausgegebenen Pfad beim Neustart wiederverwenden.

```sh
world=$(mktemp -d)
echo "$world"
java "-Djadv.save=${world:?}" -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
```

**Zwei Schilde.** Beispiel auf einem getrennten Server laden.

```sh
world=$(mktemp -d)
echo "$world"
java "-Djadv.save=${world:?}" "-Djadv.spawns=$PWD/docs/examples/spawns.json" \
  -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
```

Mit dem normalen Starter `JADV_SPAWNS` auf den absoluten Dateipfad setzen und einen neuen Ordner in `JADV_SAVE` wählen. Der [westliche Schild](examples/spawns.json) erscheint nach drei Sekunden wieder. Der östliche bleibt einmalig. Die Datei ersetzt die Vorgaben. Bei jedem Neustart und jeder Wiederherstellung dieselben Definitionen verwenden. Bei Abweichung stoppt der Start. Die Konfiguration mit sichern. Für Änderungen einen frischen Ordner wählen. Ohne die Option gelten für neue Spiele die Vorgaben.

**Level wählen.** `gesperrt` und `frei` in frischen Verzeichnissen vergleichen.

```sh
java "-Djadv.save=$(mktemp -d)" "-Djadv.world=$PWD/docs/examples/muehlenweg.json" -Djadv.level=gesperrt -Dquarkus.http.port=8878 -jar server/target/quarkus-app/quarkus-run.jar

```

Mit dem normalen Starter `JADV_WORLD` und `JADV_LEVEL` zusammen mit einem neuen `JADV_SAVE` setzen und `JADV_SPAWNS` weglassen. Dem Server `-Djadv.world=…` und `-Djadv.level=…` gemeinsam ohne `jadv.spawns` übergeben. Die letzte Option dient eigenen Fundstellen auf der Drachenwiese. Ohne Auswahl startet die Drachenwiese. Bei geänderter aufgelöster Definition einschließlich Titel oder verborgener Sperren verweigert der Server die Wiederaufnahme. Original wiederherstellen oder in einem leeren Verzeichnis beginnen.

**Questphase lokal erproben.** `JADV_WORLD`, `JADV_LEVEL` und einen frischen `JADV_SAVE` wie oben setzen. `JADV_QUEST_PREVIEW=Robin=blumenweg:sammeln` ergänzen. Kommagetrennte Einträge können Robin und Mira vorbereiten. Ein Profil ohne passende Phase sieht keine Blume. Ein Neustart der Vorschau setzt ihren Fortschritt zurück.

**Hofprobe vorbereiten.** [hofanlage.json](examples/hofanlage.json) enthält `hof` und `verlies`. Das Level `hof` als öffentliche Map `hof` mit Ursprung `drachenwiese` bei 17,5 / 20 freigeben. Das Level `verlies` als private Map `hof-verlies` mit dem öffentlichen Ursprung `hof` bei 9,5 / 11,5 freigeben. Die stabile Kante `verliestuer` benutzt den einmalig verbrauchten verzierten Schlüssel. Je einen Spieler als Mensch und Ork mit zwei verschiedenen Klassen anlegen. Die Quest **Blumenweg** lässt jeden Teilnehmer an denselben beiden Stellen eigene Blumen sammeln.

## Funktionsprüfung

Für die [gemeinsame Spielwelt](SPECIFICATION_de.md#gemeinsame-spielwelt) mit frischem Spielstand den Port in einem zweiten Terminal prüfen.

```sh
lsof -nP -iTCP:8877
```

- [ ] Auf dem getrennt gestarteten Server einen lokalen Listener erwarten. Das Hauptmenü allein verbindet sich nicht. Beide Profile verbinden und **2 von 2 online** prüfen. Robin verlässt die Welt. Mira bleibt online. Robin tritt wieder bei. Beide Fenster schließen, Server mit Strg+C stoppen und freien Port prüfen.

**Automatische Spielprobe.** Nach dem gemeinsamen Bau im Projektstamm jede Variante einzeln in einer grafischen Sitzung ausführen. Eine saubere Umgebung ohne `JADV_MODE`, Kontoeinstellungen und andere `JADV_TEST_*` verwenden. Der Portwert 0 fordert einen freien Port an.

```sh
JADV_TEST_PORT=0 scripts/check-play
JADV_TEST_PORT=0 JADV_TEST_RESPAWN=1 scripts/check-play
JADV_TEST_PORT=0 JADV_TEST_LEVEL=gesperrt scripts/check-play
JADV_TEST_PORT=0 JADV_TEST_LEVEL=frei scripts/check-play
```

Jeweils Status 0 erwarten. Bei Fehlern Terminalausgabe prüfen und den betroffenen Weg in einer frischen Welt nach [P1 bis P9](ACCEPTANCE_de.md#p1-verbindung) nachvollziehen. Diese Funktionsproben messen keine Grafikleistung.

## Spielstand und Wiederherstellung

`drachenwiese.json` enthält den gültigen Stand. `drachenwiese.lock` ist die Sperrdatei und kann nach regulärem Ende liegen bleiben. Ihre Existenz allein bedeutet keine aktive Sperre. `drachenwiese.tmp` ist ein laufender Schreibvorgang. Diese Datei nicht an die Stelle des Spielstands setzen und die Sperrdatei nicht zum Umgehen eines zweiten Schreibers löschen. [SaveStore](../world/src/main/java/de/jadventure/world/adapter/file/SaveStore.java) schreibt die temporäre Datei auf den Datenträger und benennt sie im gleichen Ordner atomar um. Ein beschreibbares lokales Dateisystem mit Dateisperren und atomarem Umbenennen verwenden.

Der Anfangsstand wird sofort gespeichert. Änderungen an Stücken, Antworten, fällige Termine, Abmeldung und Stoppen lösen Sicherungen aus. Bei Absturz droht ein Rücksprung seit der letzten Sicherung. Platz für wachsende Antwortdaten überwachen. Vor dem ersten Wechsel Server stoppen und Verzeichnis sichern. Beim Öffnen eines gültigen [Wiesenspielstands](ARCHITECTURE_de.md#speicherformat) mit Standardfunden bei Schema 1 oder passenden Fundstellen bei Schema 2 bewahrt der Server das Original vor dem Wechsel zu Schema 3 als `drachenwiese.schema1.json` oder `drachenwiese.schema2.json` auf. Eine abweichende Sicherung stoppt die Umstellung. Zur Rückkehr das Original als `drachenwiese.json` in einen frischen Ordner kopieren und den alten Bau verwenden. Spätere Änderungen fehlen dann.

Zuerst alle Fenster des Starters schließen oder den getrennten Server anhalten. `src` auf das tatsächliche Spielstandverzeichnis setzen. Folgende Befehle erhalten das Original und starten eine Kopie. Die Sicherung bei Bedarf auf einen dauerhaften Datenträger übertragen. Das Wiederherstellungsverzeichnis ist temporär.

```sh
(
  set -eu
  src="$PWD/saves"
  test -s "$src/drachenwiese.json"
  mkdir -p "$HOME/JAdventure-Backups"
  backup=$(mktemp -d "$HOME/JAdventure-Backups/world-XXXXXX")
  restored=$(mktemp -d)
  cp "$src/drachenwiese.json" "$backup/"
  cp "$backup/drachenwiese.json" "$restored/"
  cmp "$src/drachenwiese.json" "$restored/drachenwiese.json"
  echo "$backup"
  echo "$restored"
  java "-Djadv.save=$restored" -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
)
```

Beide Profile, Ausrüstung, Inventare und verbliebene Bodenstücke vergleichen. Positionen unter Berücksichtigung belegter Einstiegspunkte kontrollieren. Für den Weiterbetrieb nach erfolgreicher Prüfung ein dauerhaftes Verzeichnis wählen. Beim Update alte Programme und Spielstand zusammen aufbewahren, neue Programme mit einer Kopie prüfen, erst dann wechseln. Für die Rückkehr neuen Server stoppen und altes Paket mit seiner unberührten Sicherung wählen. Seither erzielter Fortschritt fehlt dann.

## Fehlersuche

| Symptom | Prüfen und beheben |
| --- | --- |
| Kein Start oder kein 3D | Beide Versionsbefehle, Rechte, grafische Sitzung und Starterausgabe prüfen. Unvollständige Pakete neu bauen. |
| Adresse belegt / Spielstand in Benutzung | Mit `lsof` laufenden Prozess ermitteln. Ihm beitreten oder anderen Port **und** anderes Verzeichnis wählen. |
| Verbindung verweigert / Profil belegt | Basis-URI, Port und Server prüfen. Andere Sitzung abmelden oder zweiten Namen wählen. |
| Lokaler Serverstart fehlgeschlagen | Meldung im Terminal lesen. Spielstand, Level und Port prüfen. Alle Fenster dieses Starts schließen und mit bereinigten Einstellungen neu starten. |
| Versionskonflikt | Beide Seiten aus demselben Stand bauen. Inhalt, Karte und Katalog vergleichen. Alten Spielstand aufbewahren. |
| Gegenstand fehlt | Anderes Profil auch bei Abwesenheit prüfen. Ablegen gibt das Stück dorthin zurück. Mit frischer Welt vergleichen. |
| Speicherfehler / unlesbare Datei | Platz, Rechte, Schema, Inhalt und Serverausgabe prüfen. Anhalten, Ordner erhalten und kompatible Kopie in neuem Verzeichnis wiederherstellen. |

## Datenbankprofile

**Privaten Durchlauf neu aufbauen.** Vor einer neuen Freigabe jede Kennung beibehalten oder zuordnen, die ein gültiger Durchlauf erreichen kann. Das gilt auch für noch geladene ältere Fassungen. Für jeden notwendigen Weg mit verbrauchtem Schlüssel eine Etappe prüfen, die beim Wiederaufbau seine Tür öffnet. Zuordnungen und gemeinsamen Etappenstand zusammen mit Bindungen und Reisebelegen in dieselbe Datenbanksicherung aufnehmen.

**Map-Freigabe.** Auf einem Kontoeinzelserver der zuständigen Person Magierrechte geben. Der Browser akzeptiert bis zu 48.000 Byte Offline-JSON, mit getrennter Prüfung und ausdrücklicher Freigabe. Mit dem bestehenden Sicherungsverfahren `game_world.map_release` und `game_world.map_stock` zusammen mit dem Bestand sichern. Eine neue Fassung zuerst mit lokalem Spielstand prüfen. Eine öffentliche Aktivierung behält ihre geladene Version, bis der Server sie neu lädt. Eine abgewiesene Prüfung oder Freigabe lässt die aktive Fassung bestehen. [Welteditor und Freigabe](USER_GUIDE_de.md#welteditor)

**JADV-72 · Besitzbelege.** Inventaraufträge und Speicherrückstand ms beobachten. Bei 32 Aufträgen werden weitere Übertragungen abgelehnt. Eine Speicherstörung sperrt Anmeldungen und neue Übertragungen. Eine fehlgeschlagene asynchrone Sicherung, eine volle Schreibwarteschlange oder verlorenes Schreibrecht pausieren das Spiel sofort. Bleibt die periodische Sicherung aus, pausiert es bei 30 Sekunden ungesichertem Stand. Nach einer Sekunde mit den weiterhin offenen Seiten erneut sichern. Bei anderen synchronen Speicherfehlern gelten bis zu 30 Sekunden bis zur Pause. Datenbankzugriff wiederherstellen und nach erfolgreicher Sicherung Rückstand null prüfen. Unklare Ausgänge nie mit neuem Schlüssel wiederholen. Bei JA006 stoppen und Beleg samt Figur mit einer konsistenten Sicherung vergleichen. Für den Rückbau Datenbank und Programm gemeinsam wiederherstellen.

**Migration der Körperform · JADV-166.** Vor dem Upgrade alle schreibenden Prozesse beenden und die gesamte Datenbank sichern. Bestehende Figuren erhalten die bisherige Menschengestalt `human-male`. Der Rassenkatalog ergänzt Ork mit den vorhandenen Spielwerten der Menschen. Nach dem Neustart die zuvor gewählte Figur und die vier Optionen unter **Gestalt** prüfen. Scheitert die Migration, das vorige Paket mit seiner passenden vollständigen Sicherung in einer separaten Datenbank wiederherstellen.

**JADV-71 · Bestandsmigration.** Vor der Installation an einer isolierten Kopie Schreibzugriffe stoppen und die gesamte Datenbank sichern. Schema 13 führte die Bestandstabelle ein. Den aktuellen Schemastand aus der Migrationsvorprüfung und eine Zeile für `SELECT version FROM game_world.item_state` erwarten. Direkt nach dem Import `SELECT id,owner_id,equipped FROM game_world.item_location` mit den ursprünglichen UUIDs abgleichen. Nur ein neues Schema ohne Bestandszeile legt frische Stücke an. JA005 meldet widersprüchlichen Bestand. Anhalten, Fehlerkopie aufbewahren und altes Programm samt Sicherung wiederherstellen. Für einen Neuanfang eine eindeutig benannte eigene leere Testdatenbank verwenden. Niemals Historienzeilen bearbeiten oder aus der veralteten Bestandszeile wiederherstellen.

**JADV-70 · Eigenschaftsversionen.** Vor dem Upgrade anhalten und die gesamte Datenbank sichern. Beim ersten Start übernimmt der Server Gegenstandsnamen aus dem mitgelieferten Katalog. Für `SELECT edition FROM game_world.catalog_head` genau eine Zeile erwarten. Bei JA003 Katalog und Eigenschaftszeilen an einer wiederhergestellten Kopie prüfen. JA004 meldet eine veraltete Revision. Vor erneuter Änderung neu laden. Zum Rückbau vorherige Datenbank und Programm gemeinsam wiederherstellen. Referenzierte Versionen nie entfernen.

**Installierter Dienst · JADV-41.** Nach dem Bau im Projektstamm in einem sauberen interaktiven Terminal starten. Das temporäre Verzeichnis nur für diesen Versuch behalten. Für eine Installation ein privates dauerhaftes Verzeichnis verwenden und die gültige Konfiguration vor Änderungen sichern. Zuerst gelten Vorgaben, dann die optionale Datei, zuletzt die Umgebung. Die Anzeige nennt 12 aus der Umgebung statt 8 aus der Datei oder der Vorgabe 6. Nur die Vorprüfung verwendet 12. Die vier folgenden Aufrufe sehen 8. Bei einem Fehler abbrechen. Terminal privat halten und Erstpasswort sofort ändern.

```sh
. .mvn/temurin.sh
umask 077
trial=$(mktemp -d) || exit 1
export JADV_CONFIG="$trial/service.conf"
cat > "$JADV_CONFIG" <<EOF
JADV_CONFIG_VERSION=1
JADV_MODE=STANDALONE
JADV_DB_PROFILE=h2
JADV_DB_PATH=$trial/accounts
JADV_DB_POOL_SIZE=8
EOF
jar=server/target/quarkus-app/quarkus-run.jar
JADV_DB_POOL_SIZE=12 java -jar "$jar" --check-config
java -jar "$jar" --migrate &&
java -jar "$jar" --initialize &&
java -jar "$jar" --check-ready &&
java -jar "$jar"
```

Für PostgreSQL die Datei vollständig durch den folgenden Inhalt ersetzen. JADV_DB_USER und JADV_DB_PASSWORD aus der geschützten Dienstumgebung bereitstellen. Ab der Vorprüfung dieselben Befehle verwenden.

```text
JADV_CONFIG_VERSION=1
JADV_MODE=STANDALONE
JADV_DB_PROFILE=postgresql
JADV_DB_URL=jdbc:postgresql://127.0.0.1:5432/jadventure
```

Mit `--check-config` offline prüfen. Pfade, Adressen und Zugangsdaten erscheinen als `***`. Vor `--migrate` alle Schreiber stoppen und Sicherung prüfen. Die Migration je physischem Ziel einmal ausführen. Nur für die Erstinstallation `--initialize` verwenden. Nur das erfolgreiche Terminal erhält das Erstpasswort. Vor dem Neustart ohne Argumente den vorhandenen Bestand mit `--check-ready` prüfen. Für exklusiven Dateizugriff den H2-Server zuerst stoppen. Die Prüfung gilt für den Speicher. Beide Netzwerkdienste nach dem Start getrennt kontrollieren. Fehlt bei bestehenden Konten ein Administrator, Ursache untersuchen und geprüfte vollständige Sicherung mit kompatiblem Programm wiederherstellen. Keine Historie für eine erneute Kontoanlage zurücksetzen. Für die lokalen Starter JADV_CONFIG und Dienstvariablen entfernen.

**JADV-138 · Feste PostgreSQL-Zonen.** Alle Schreiber stoppen. Kontodatenbank und Registry gemeinsam sichern. Auf beiden Servern dasselbe JADV_ACCOUNT_LEVEL verwenden. Unterschiedliche dauerhafte UUIDs wählen und den internen Port vor öffentlichem Zugriff schützen. Je Server einen privaten PKCS12-Schlüssel unter seiner UUID hinterlegen. In den gemeinsamen PKCS12-Vertrauensspeicher genau ein eigenes Endzertifikat je UUID unter diesem Alias aufnehmen. Den internen Host im Zertifikat angeben. JADV_INTERNAL_KEY_PASSWORD und JADV_INTERNAL_TRUST_PASSWORD zusammen mit den Datenbankzugängen über die geschützte Umgebung setzen. Abweichende Registry-Zugänge als JADV_REGISTRY_USER und JADV_REGISTRY_PASSWORD gemeinsam mit expliziter Registry-URL setzen. Ohne diese URL gilt die Buchungsdatenbank. Das lokale Beispiel nutzt zwei Datenbanken.

```text
JADV_CONFIG_VERSION=1
JADV_MODE=CLUSTER
JADV_ROLES=LOGIN,PLAYERS,REGISTRY,SIMULATION
JADV_PORT=8787
JADV_WEB_PORT=8788
JADV_DB_PROFILE=postgresql
JADV_DB_URL=jdbc:postgresql://127.0.0.1:5432/jadventure
JADV_REGISTRY_URL=jdbc:postgresql://127.0.0.1:5432/registry
JADV_FIXED_ZONES=drachenwiese,730ea72a-89b7-40e6-a33b-115d47e040b7,ws://127.0.0.1:8787,https://127.0.0.1:8790;grenzland,47cb4302-2225-44bc-8ab6-a1c55ce4585a,ws://127.0.0.1:8887,https://127.0.0.1:8890
JADV_SERVER_ID=730ea72a-89b7-40e6-a33b-115d47e040b7
JADV_SERVER_NAME=Drachenwiese
JADV_INTERNAL_KEY=/private/meadow.p12
JADV_INTERNAL_TRUST=/private/peers.p12
```

Auf dem zweiten Server LOGIN,PLAYERS,SIMULATION, Ports 8887 und 8888, zweite UUID, Namen Grenzland und eigenen Schlüssel einsetzen. Die Routen identisch lassen. LOGIN öffnet den Spielzugang, PLAYERS den Webdienst. Auf dem REGISTRY-Server `--migrate` mit allen Routen ausführen, bei Erstanlage danach `--initialize`. Beide mit `--check-ready` prüfen und jeweils ohne Argument starten. Beide Dienste und READY in zone_registry.zone prüfen. boot, activation, term, revision, reported, players, reserved, heap, cpu, step_ns und behind vergleichen. Negative CPU bedeutet unbekannt. Spieler zum gespeicherten Gebiet schicken. Nur offene Reisen vermitteln einen direkten Wiederanschluss.

**JADV-154 · Ersatzserver zulassen.** Zuerst wartende Server und automatische Neustarts stoppen. Dann die aktiven Instanzen auslaufen lassen und alle Prozesse beenden. Nur bei geklärtem STOPPED aller Routen eine gemeinsame Sicherung erstellen und die identische Richtlinie auf allen Servern ergänzen. Das Beispiel erweitert die beiden festen Adressen oben. Weitere Einträge durch Semikolon trennen. Bis zu 16 Server und zehn Routen einschließlich der öffentlichen sind möglich.

```text
JADV_REPLICAS=grenzland,88a73a14-8e51-439a-b4f3-025226327311,ws://127.0.0.1:8987,https://127.0.0.1:8990
JADV_RESIDENTS=drachenwiese/west@auto:drachenwiese,grenzland/east@auto:grenzland
```

Die Angabe hinter `auto:` bezeichnet die ursprüngliche öffentliche Zuordnung. Für bestehende Routen diese Wahl beibehalten. Beim Rückweg `auto:` entfernen und die ursprüngliche feste Wahl stehen lassen. Im Beispiel wird so aus `grenzland/east@auto:grenzland` wieder `grenzland/east@grenzland`.

Für den Ersatz die neue UUID als JADV_SERVER_ID, den Port 8987, einen eigenen Webport, Namen und privaten Schlüssel setzen. Seinen Zertifikatseintrag in alle Vertrauensspeicher aufnehmen. Öffentliche Bewerber benötigen LOGIN und SIMULATION. Je Server gibt es einen öffentlichen Platz und einen zusätzlichen automatisch gewählten Platz ohne Spielzugang. Die benannten Zusatzrouten bleiben getrennte Instanzen. Auch leere Instanzen behalten ihren Platz. Bei mehr automatischen Zusatzrouten als aktiven geeigneten Prozessen warten überzählige Routen unter Umständen unbegrenzt. In der Registry die READY-Zeile je benötigter Route prüfen und bei Bedarf die Zahl der Zusatzrouten vor der ersten Einrichtung verringern. Für eine feste Zusatzroute nur einen festen öffentlichen Server verwenden. Ohne JADV_REPLICAS bleibt die öffentliche Wahl fest. Im Stillstand mit der Rolle REGISTRY und der vollständigen Konfiguration `--migrate` ausführen. zone_registry 3, zone_store 2 und zone_data 1 prüfen. Beim Wechsel von Registry 2 müssen alle alten Routen sauber gestoppt sein. Beide physischen Besitzstände gegen die Registry prüfen. Eine unmittelbar nach einem Umzug noch unbenutzte Inhaltszeile kann die Nummer null tragen. Erst die geprüfte Kopie mit der Vorgängerversion einmal starten und geordnet stoppen. Bei ungeklärtem Rückstand die zusammengehörige Sicherung prüfen. Auf jedem Prozess `--check-ready` ausführen, danach ohne Argument starten. Ein wartender Prozess belegt eine bestehende Poolverbindung zur Registry, um Offline-Arbeiten auszuschließen. Bei Verlust dieses Schutzes den Prozess neu starten. Für eine öffentliche Bewerbung muss die eigene Spieladresse aus dem Servernetz per WebSocket samt konfiguriertem TLS erreichbar sein. Der Prozess sendet beim Verbindungsaufbau zu `/account` einen einmaligen UUID-Header an sich selbst, etwa `X-JAdventure-Probe: 25efa4dc-568b-4622-9464-0bce1129b2ee`. Einen vorgeschalteten Proxy so einstellen, dass der Header dieselbe JVM erreicht. Sie verbraucht den Wert vor der Anmeldung und schließt mit Code 1000 ohne Spielsitzung. Bei fehlender Bestätigung nimmt der Prozess an dieser Wahl nicht teil. Den internen Namen und das Zertifikat prüfen. Ein wartender Prozess kann erreichbar sein, während der Spieleintritt geschlossen bleibt.

```sql
SELECT zone, server, boot, activation, phase, term, booking_term, data_term,
       target, revision, reported, renewed, deadline, players, reserved, behind
FROM zone_registry.zone ORDER BY zone;
```

Erst bei READY, drei gleichen Besitznummern, gültiger Frist und einer Meldung jünger als 15 Sekunden die freigegebene Adresse des aktuellen Besitzers verwenden. Lastmeldungen und neue Angebote erfolgen alle fünf Sekunden. renewed kennzeichnet die letzte von beiden Speichern bestätigte Verlängerung. Die 30 Sekunden Recht nach zehn Sekunden erneuern. Bei Unsicherheit endet die lokale Ausführung nach spätestens 25 Sekunden. Bei fehlender Registry keine neue Verteilung. Bei Ausfall des Buchungsspeichers anhalten. Fällt nur db2 aus, dessen Instanzen sperren und unabhängige prüfen. Bei STARTING mit nur einer bestätigten Nummer zuerst beide Speicher wiederherstellen und die Frist abwarten. Keine Frist verkürzen und keine Ersatzdaten anlegen. Für den Rückweg alle Kandidaten und Besitzer wie oben stoppen, feste Routen ohne Ersatz konfigurieren, erneut migrieren und prüfen.

Für die lokale Abfrage je Prozess einen freien JADV_STATUS_PORT wählen oder den geloggten Port ablesen. Beispielsweise bei 8791 mit `nc 127.0.0.1 8791` einmal verbinden. ALIVE zeigt nur die Antwort des Prozesses. Danach folgen UTC-Millisekunden und eine Zeile je Instanz. WAITING bezeichnet den Bewerber. UNKNOWN bezeichnet fehlende oder mindestens eine Sekunde alte Beobachtungen. Die Abfrage liest alle 100 ms unabhängig vom Spiel. Prüfe Verwaltungsdetails nur als Administrator.

```text
ALIVE
1800000000000
SIMULATION=LEASED LOGIN=READY PLAYERS=OFF WORK=IDLE REPORT=CURRENT
```

LEASED zeigt das lokale Recht, STOPPED dessen Ende. OFF bedeutet unbesetzt, CLOSED derzeit keine Aufnahme und READY eine offene Rolle. Plätze und Zugang werden beim Eintritt erneut geprüft. IDLE bezeichnet einen leeren Takt, MOVING einen abgeschlossenen Spieltakt, DUE eine fällige Aufgabe und STALLED zehn verstrichene Takte ohne Abschluss. REPORT=UNKNOWN sperrt die Zuteilung. Allein eine gestörte Anzeige überträgt keinen Besitz.

**JADV-156 · Wartung ansetzen.** Unter **Benutzerverwaltung → Verbund, Warnungen und Eingriffe** eine frische Meldung auswählen. **Wartung von … aus planen** öffnen. Für eine Zusatzinstanz **Diese Instanz** wählen. Hat die Hauptinstanz weitere Instanzen, **Dieser Server mit Zusatzinstanzen** verwenden. Bei kompatiblen Änderungen kann ein anderer geeigneter Server im Rahmen der eingerichteten Ersatzzuteilung übernehmen. Für Änderungen an gemeinsamen Formaten, Umzüge und Sicherungen **Gesamter Verbund einschließlich Ersatz** wählen. 600 Sekunden Vorlauf sind voreingestellt. Erlaubt sind 1 bis 86400. Das Spiel erinnert bei fünf Minuten und einer Minute Restzeit. Bei kürzerem Vorlauf beginnt die aktuell zutreffende Warnung. Vorlauf und Erinnerungen können um die Prüfzeit verzögert sein.

Anlass eintragen, **Wartung prüfen**, Bereich und Termin kontrollieren und binnen 60 Sekunden bestätigen. Die Auftrags-UUID als `plan` festhalten. Während eines Starts oder bei veralteter Vorschau die Ansicht erneut laden. Ab Ankündigung sind neue Zuteilungen und Eintritte im betroffenen Bereich gesperrt. Wiederaufnahme und reservierte Ankünfte vor dem Termin abschließen. Ab dem Termin auf Belegprüfung, Rückkehr überfälliger Reisen, Kampfende und letzte Speicherung warten. Bei BEENDET wurde ein älterer flüchtiger Eingriff ohne Bestätigung der ursprünglichen Aktivierung beendet. Die Wirkung endet spätestens mit der Aktivierung. Den Auftrag nicht erneut ausführen. Bei FEHLGESCHLAGEN oder fehlender Bestätigung weder den Dienst gewaltsam beenden noch die Sperre löschen. Speicherzugriff wiederherstellen und die automatische Wiederholung abwarten. Bei unklarer Zuständigkeit abgeschirmt lassen. Nur GESICHERT für alle betroffenen Aktivierungen und bestätigtes Prozessende beziehungsweise STOPPED für die einzelne Instanz erlauben weitere Schritte.

**Gemeinsamen Satz anlegen.** Vor Schemawechseln, Umzügen und inkompatiblen Änderungen sowie im Testbetrieb zum Tagesabschluss einen vollständigen Satz anlegen. Für den ersten Wechsel auf Schema 41 zunächst mit der bisherigen Version alle Schreiber stoppen, eine Offline-Kopie aller Datenbanken und des zugehörigen Pakets getrennt prüfen. Danach den neuen Stand migrieren. Ab Schema 41 für das gesamte Verfahren ausdrücklich STANDALONE oder CLUSTER mit REGISTRY wählen. Mit passender Konfiguration im Projektstamm arbeiten. Im Verbund alle Zuweisungen und Profile einschließlich eines ungenutzten db2 angeben. Für einen vollständigen Satz auf allen Schreibern und beim Sichern dasselbe unveränderte Paket und dieselben Spiel-, Speicher- und Aufbewahrungseinstellungen verwenden. H2 schließen. Für PostgreSQL 17 vertrauenswürdige pg_dump und pg_restore im PATH, direkte Datenbankadresse und Rechte auf den vollständigen Bestand bereitstellen. Externe Schreiber, automatische Neustarts, Verbindungsdienste und weitere Sitzungen sperren. In der Registry jede Zeile auf STOPPED prüfen. `SELECT destination,state,observed FROM accounts.shutdown_record WHERE plan=(SELECT plan FROM accounts.maintenance WHERE id=1)` auf db1 ausführen. Die einfache Stoppfunktion ohne bestätigten Plan genügt hier nicht.

JADV_RECOVERY_USER und JADV_RECOVERY_PASSWORD über die geschützte Prozessumgebung eines aktiven Administrators setzen. Niemals in JADV_CONFIG eintragen. Das private Elternverzeichnis vorab anlegen. Für jeden Lauf einen neuen Namen außerhalb des Serverpakets wählen.

```sh
umask 077
jar=server/target/quarkus-app/quarkus-run.jar
setdir="$HOME/backup/jadv-001"
java -jar "$jar" --backup="$setdir" &&
java -jar "$jar" --verify-set="$setdir"
```

Nur nach Erfolg den Satz mit Manifest, COMPLETE, runtime und allen Mitgliedern geschlossen aufbewahren. Zugangsdaten, Zertifikate, Schlüssel und Installation getrennt sichern. Die Datenbanken enthalten persönliche Daten und Passwortprüfwerte. Zugriff und Aufbewahrung entsprechend beschränken. Prüfsummen erkennen Beschädigungen. Herkunft und Unveränderlichkeit separat absichern. Nur eigene vertrauenswürdige Archive und Programme verwenden. Einen abgebrochenen Satz verwerfen. Keine Mitglieder ersetzen.

**Isoliert prüfen.** Originale gesperrt lassen. In einer getrennten Umgebung die identische Installation und Regelkonfiguration verwenden. `jar` und `setdir` dort auf Paket und schreibgeschützten Satz setzen. Datenbankadressen, technische Zugänge und Schlüssel durch getrennte Werte ersetzen. Im abgeschotteten Netz die registrierten Server-IDs, Richtlinien, Spieladressen und internen Endpunkte exakt nachbilden. Für Wiederherstellung und Zustimmung einen aktiven Administrator mit dem Kennwort aus dem gesicherten Stand verwenden. Für H2 einen neuen absoluten Dateistamm angeben, für PostgreSQL leere eigene Datenbanken mit gleicher Aufteilung, Sortierung und Zeichencodierung. Alle Verbindungen zum ursprünglichen Netz verhindern. Auch der Pfad des H2-Dateistamms muss sich vom Original unterscheiden. Ausgehende Wirkungen und Anmeldung abschirmen.

```sh
java -jar "$jar" --verify-set="$setdir" &&
java -jar "$jar" --restore="$setdir"
```

„Isoliert geprüft“ bedeutet weiterhin Aufnahmesperre. Bei fehlender Datei, abweichender Implementierung oder Fehler die Teilkopie isolieren und auf neuen Zielen beginnen. Satz-UUID, UTC-Zeitpunkt, Dauer, Alter, mögliche Verlustspanne, offene Fälle und Ergebnis festhalten. Beträge und Stücke, Käufe, Beute, Rückkauf, abgelaufene Fristen, Todesfälle und Reisebelege gegen das Protokoll prüfen. Keine offene Reise, doppelte Verwahrung oder ungeklärte Zustellung zulassen. Frühere externe Folgen vom Sicherungszeitpunkt bis zur Freigabe mit den externen Belegen abgleichen. Keine Wirkung blind wiederholen. Die gemessene Zeit ist keine Zusicherung einer maximalen Ausfall- oder Verlustzeit.

**Genau eine Umgebung freigeben.** Vor Freigabe alle früheren Prozesse und konkurrierenden Kopien dauerhaft vom produktiven Zugriff ausschließen. Die Werkzeuge koordinieren getrennte Netze nicht. JADV_RECOVERY_REASON als kurzen Prüfvermerk ohne persönliche Daten oder Geheimnisse mit höchstens 160 Zeichen setzen. Als Administrator für die geprüfte Kopie zusätzlich JADV_RECOVERY_APPROVAL auf die angezeigte Satz-UUID setzen.

```sh
java -jar "$jar" --approve="$setdir"
```

Nach Erfolg die JADV_RECOVERY_* Variablen entfernen und `java -jar "$jar" --check-ready` je regulärem Dienstprofil ausführen. Im Verbund SIMULATION und bei automatischer öffentlicher Route auch LOGIN verwenden. REGISTRY allein genügt nur für den Offline-Befehl. Erst bei erfolgreicher Prüfung starten. Neue Anmeldungen, Besitznummern, Positionen und Belege prüfen. accounts.restore_record enthält Sicherungszeit, Prüfzeit und Freigabe in UTC-Millisekunden. Die Differenz von approved und captured ist die obere Grenze des möglichen Verlustzeitraums bis zur Zustimmung. Für den Rückweg zur unveränderten Quelle zuerst die Kopie sperren, Zuordnungen, Rechte und alle zwischenzeitlichen Schreibvorgänge prüfen. In der ursprünglichen Umgebung mit Prüfvermerk und der bestätigten Auftrags-UUID in `plan` ausschließlich `java -jar "$jar" --reopen="$plan"` ausführen. Dasselbe Verfahren beendet eine Teilwartung. accounts.reopen_record dokumentiert die Entscheidung. Keine manuelle Tabellenänderung. Bei einem gewöhnlichen Prozessausfall mit aktuellem Bestand stattdessen JADV-154 anwenden.

**JADV-155 · Verbund prüfen.** Vor dem Wechsel alle Schreiber stoppen, eine zusammengehörige Sicherung erstellen und db1 auf den Schemastand des eingesetzten Pakets migrieren. Das Verfahren wurde mit Schema 41 eingeführt. Die Rolle PLAYERS stellt die Webverwaltung bereit. Als aktiver Administrator nach Passwortwechsel **Benutzerverwaltung → Verbund, Warnungen und Eingriffe** öffnen. Das Magierflag erlaubt keine Betriebsänderung. Das Adminflag erlaubt keine Weltänderung.

1. Übersicht aktualisieren. Server, Start, Rolle, freie und reservierte Plätze sowie Instanzschlüssel vergleichen. Eine Probe ist nach 15 Sekunden unbekannt. Fehlt eine Meldung, die lokale Prozessabfrage und die Registry getrennt prüfen. Aus der Anzeige allein nie Besitz ableiten.
2. Anlass ohne persönliche Daten angeben. **Messwerte und Verlauf** zeigt die letzte Probe und bis zu 180 Einträge in 15 Minuten. Für die vollständigen Messwerte eines früheren Zeitpunkts die Probennummer aus dem Verlauf mit dem Anlass eingeben. Abgelaufene Nummern werden abgewiesen. Messungen je Aktivierung lesen. Für p95 und p99 die jeweilige Stichprobe verwenden. Perzentile nie mitteln. Bei unbekannten Werten auf die nächste Probe warten. CPU als Anteil lesen, GC als kumulierte Millisekunden. Schrittdauer, Taktabstand, Phasen, Sicht und Wegsuche mit Netzalter und Poolwartezeit vergleichen. Ein langsamer Empfänger verursacht keine allgemeine Pause.
3. Unter Warnungen Einheit, Beginn und Ursache prüfen. Bei db1 das Sicherungsalter für fünf und zehn Sekunden sowie offene Belege und Folgeaufträge kontrollieren. Im Abschnitt Warnungen die Warnungs-ID und den Anlass eintragen. Bei einer fehlenden Probe kann ein anderer aktiver Prozess die Lücke feststellen und die Bestätigung annehmen. Die Behebung folgt erst auf eine fehlerfreie Messung. Im Betriebsprotokoll nach alert und activation suchen. Bei einer Probenlücke im lokalen Protokoll nach STORAGE mit state=STOP suchen. target benennt das betroffene Ziel. CONTENT betrifft den Instanzinhalt, BOOKING die Buchungen. LEASE mit state=STOP zeigt das Ende der lokalen Ausführungsberechtigung. Bei der primären Route endet der Prozess. Bei einer Zusatzinstanz hält nur diese an. Eine Lücke allein zeigt die Ursache nicht.
4. Unter **Laufzeitwerte** die vollständige Fassung prüfen. Zum Beispiel schließt `true,false,35` die Aufnahme, sperrt temporäre Diagnosen und setzt die Warnschwelle auf 35 ms. Standard ist `false,false,35`. Vor dem Bestätigen alte Werte, Zielprozesse und Basis notieren. Bei Konflikt neu laden. Ausstehende Prozesse nach Wiederanlauf prüfen. Zur Rücknahme die früheren Werte als neue Revision vorlegen. Ports, Rollen des Prozesses, Datenbankprofile und Poolgrenzen beim Neustart ändern.
5. Für einen Eingriff etwa `grenzland@1` aus der aktuellen Meldung übernehmen. Eine Pause stoppt Schritte und verwirft wartende Eingaben. Fortsetzen hebt keine Schutzsperre auf. Bei unsicherer Antwort den Beleg mit der Vorgangs-ID prüfen. Nach 60 Sekunden verfällt die Freigabe. UNGEKLÄRT kann eine Wirkung ohne bestätigten Abschluss bedeuten. Den Zustand der ursprünglichen Aktivierung prüfen und keinen zweiten Eingriff auslösen. **Offene Belege erneut prüfen** beschleunigt anstehende Nachfragen ohne zweite Buchung. Eine Zuordnung mit `grenzland@1/werkstatt` sperren. Pflichtbedingungen bleiben geschlossen. Vor erneuter Freigabe Version und Fehler prüfen. Die Steuerungsrevision ändert sich auch bei automatischer Quarantäne. In diesem Fall die gesperrte Zuordnung und ihre Version erneut prüfen und eine neue Vorschau anfordern.
6. Für eine Diagnose die zweite Einstellung auf true setzen. Instanz, Zuordnung oder Instanz mit /# und Auftrags-ID auswählen. Der erste Grenzwert beendet die Aufnahme nach fünf Minuten oder 10000 Entscheidungen. Für einen früheren Abschluss die Diagnose-ID einsetzen. Den Ursachenbaum nur bei Bedarf mit eigenem Anlass herunterladen. Lücken bedeuten fehlende Ursachen oder einen Aufzeichnungsrand. Diagnosefreigabe wieder zurücknehmen. Technische Diagnosen 14 Tage, Vorgangsprotokolle 90 Tage. Die Chatprotokollierung bleibt unabhängig und standardmäßig aus.

**JADV-140 · Grenzland getrennt speichern.** In CLUSTER ist db1 die obige Buchungsdatenbank. Soll die Registry dort liegen, JADV_REGISTRY_URL und deren Zugangsdaten weglassen. Für eine zweite PostgreSQL-Datenbank die folgenden Angaben auf beiden Servern ergänzen. JADV_DB2_USER und JADV_DB2_PASSWORD ausschließlich über die geschützte Umgebung setzen. Getrennte Anmelderollen ohne Verwaltungsrechte verwenden. Geerbte und öffentliche Zugriffe auf die fremde Datenbank entziehen. Verbindung und Erstellen der erforderlichen Schemata jeweils in der eigenen Datenbank erlauben. Vor dem Einlass P136 prüfen.

```text
JADV_DB2_URL=jdbc:postgresql://127.0.0.1:5432/areas
JADV_DB_POOL_SIZE=6
JADV_POOL_BUDGET=8
JADV_TARGET_DEFAULT=db1
JADV_TARGET_LEVELS=grenzland=db1
JADV_TARGET_INSTANCES=grenzland/public=db2
```

Bei der ersten Einrichtung gewinnt die letzte Angabe vor Level und Standard. Mehrere Zuordnungen mit Kommas trennen. Nur die öffentliche Route jedes konfigurierten Levels nimmt Spieler auf. Für weitere Simulationen vor Einrichtung auf beiden Servern `JADV_RESIDENTS=drachenwiese/west@drachenwiese,grenzland/east@drachenwiese` setzen. Die beiden benannten Instanzen laufen im Wiesenprozess ohne zusätzliche öffentliche Ports oder Einlass. Für beide Grenzlandrouten `JADV_TARGET_LEVELS=grenzland=db2` setzen. Jeweils eigene READY-Meldung und positive step_ns prüfen. Bei ausgefallener Zusatzinstanz Fehlermeldung prüfen und diese Instanz bis zur Wiederherstellung gesperrt lassen. Registrierte Routen konfiguriert lassen. Höchstens zehn Routen insgesamt. Wirksame Vorgaben und Herkunft mit `--check-config` prüfen. Je unterschiedlichem Zusatzprofil zwei Plätze einplanen. Bei einem dritten Profil für die Registry die Grenze auf zehn erhöhen. JADV_POOL_BUDGET hat Vorgabe und Höchstwert 36. Die Pools aller Server je Ziel addieren und Verbindungen für Prüfungen und Wartung freihalten. Übergreifende Grenzen in PostgreSQL durchsetzen. Profile offline mit `--migrate` eintragen. Wiederholung verschiebt kein vorhandenes Gebiet. Neue Adresse oder neue Zugangsdaten erlauben keinen Wechsel der physischen Datenbankkennung.

**Bestehende Registry aktualisieren.** Alle Server stoppen und beteiligte Datenbanken zusammen sichern. Mit bisherigen Servern und Endpunkten `--migrate` ausführen. Registry-Version 2 erhält Instanzkennungen, db1-Ziele, Besitznummern und Revisionen aus Version 1. Sie ergänzt eine Wartungssperre und erlaubt zusätzliche Routen. Vor der Markierung installed je Route die erste Gebietsfassung installieren. Bei Unterbrechung alle physischen Kennungen prüfen und denselben Befehl wiederholen. Jede installed-Markierung, Schreiberrevisionen und gespeicherte Fassung prüfen. P134–P136 auf isolierter Kopie ausführen. Für einen Rückbau alle Schreiber stoppen und die gemeinsame Sicherung vor der Aktualisierung mit passenden Programmen wiederherstellen. Spätere Belege vorher abgleichen.

**Vorhandene Instanz umziehen.** Zuerst offene Käufe und Reisen klären. Alle Prozesse leeren und beenden, automatischen Wiederanlauf unterbinden und überall STOPPED prüfen. Alle Datenbanken erreichbar halten. Registry, db1, db2 und passende Inhalte gemeinsam sichern. Revisionen und physische Kennungen vergleichen. Konfiguration mit REGISTRY verwenden. JADV_MOVE_USER und JADV_MOVE_PASSWORD nur in der geschützten Befehlsumgebung für einen aktiven Spieladministrator ohne ausstehenden Passwortwechsel setzen. Folgendes Beispiel im Projektstamm gilt für Grenzland auf db1 mit Revision 1. JAR wie oben setzen.

```sh
java -jar "$jar" --stage-zone=grenzland:1:db2
```

```sql
SELECT zone, instance, target, revision, phase FROM zone_registry.zone;
SELECT instance, revision, target, decision, loads, digest FROM zone_registry.maintenance;
SELECT instance, zone, revision, loads, digest FROM zone_data.area;
```

Die ersten beiden Abfragen in der Registry ausführen, die dritte in jedem Speicher. Instanz, Zähler und Prüfsumme müssen übereinstimmen, die Zielrevision ist −2. Negative Revisionen sperren das Laden. Mit `java -jar "$jar" --finish-zone=grenzland:1:db2` abschließen. Vor der Entscheidung MOVE ist stattdessen `java -jar "$jar" --cancel-zone=grenzland:1:db2` möglich. Beide Wege veröffentlichen Revision 2. Beide Administrationsvariablen entfernen. In der Wartungszeile muss instance leer sein. Nur das ausgewählte Ziel darf die positive Revision haben. Nach MOVE oder CANCEL Zuordnungen, Rechte und zwischenzeitliche Schreibvorgänge prüfen. Den ursprünglichen Wartungsplan wie in JADV-156 mit `java -jar "$jar" --reopen="$plan"` beenden. Auf beiden Servern `--check-ready` prüfen und dann starten. Nächsten Ladezähler und eindeutige Buchungszuständigkeit kontrollieren.

Nach einem unterbrochenen Befehl die Wartungszeile lesen. Bei gesetzter Sperre ohne Entscheidung erneut vorbereiten oder abbrechen. Bei MOVE oder CANCEL nur den passenden Abschlussbefehl mit ursprünglicher Revision wiederholen. Weder Sperre bearbeiten noch eine frühere Quelle isoliert zurückspielen. Nach Freigabe auf db2 für den Rückweg das gesamte Verfahren mit `grenzland:2:db1` ausführen. Fällt nur db2 aus, dieses Gebiet gesperrt lassen. Bei intakter Registry und Buchung auf db1 kann die Wiese weiterlaufen. Gewählte Datenbank wiederherstellen und Kennungen, Fristen, Belege und Fassung vor dem Neustart prüfen. Keinen leeren Ersatz anlegen.

**JADV-139 · Blockierte Reisen klären.** zone_store auf db1 offline auf Version 2 migrieren. zone_registry 3 und zone_data 1 voraussetzen. Beide HTTPS-Wege und öffentliche Spieladressen prüfen. Je Übergang wird ein Kupfer fällig. In der Betriebsansicht der Quelle offene Reisen und höchstes Alter in Sekunden prüfen. Streitfälle auf db1 nur lesend nachschlagen.

Bei **Reise unbestätigt** an der Quelle die ursprüngliche Buchung prüfen. Bei **Ankunft unbestätigt** schlägt der Client die freigegebene Zieladresse vor. Nach Wiederherstellung des Diensts die Anmeldung mit demselben Konto ermöglichen. Bestätigtes Gebiet und ursprüngliche Buchung vor Eingriffen vergleichen. Abbrechen nach der Bestätigung beendet das Warten. Belastung, Ankunft oder Erstattung folgen weiterhin der ursprünglichen Buchung. Eingerichtete Adressen und Revisionen beider Dienste zur Diagnose festhalten, ohne Zugangsdaten oder Ankunftsnachweise in Protokolle aufzunehmen.

Bei „Zuständigkeit verloren. Handelsbeleg nach Wiederanlauf prüfen.“ den Einlass gesperrt lassen und alle Ausführungsrechte ablaufen lassen. Keine Besitzzeile entfernen und den Kauf nicht erneut auslösen. Zugeordneten Dienst neu starten und aktuelle Besitznummer prüfen. Im geöffnet gebliebenen Client am selben Server mit dem ursprünglichen Konto anmelden und mit derselben Figur eintreten, um die Belegabfrage wieder zu öffnen. Ein Neustart löscht die Kennung aus dem Speicher. Ist sie nicht verfügbar, die folgenden privaten Prüfungen zu Besitzer und Auftrag nutzen.

Ab Schema 38 erfasst die Zuteilungsabfrage Warenkörbe mit gemeinsamer Ware oder Auffüllplätzen. Ältere Zuteilungen haben keine hinterlegten Bedingungen. Bei rein persönlichen Warenkörben game_world.item_receipt nach hero_id und der aus cart- und ursprünglicher UUID gebildeten request_id prüfen. Für einen berechtigten Lesezugriff auf db1 psql in einem geschützten Terminal verwenden. Mit `\set character Hedda` den tatsächlichen Figurennamen einsetzen. Die folgende Transaktion starten und die erste Abfrage ausführen. Figur prüfen, ihre UUID mit `\set hero '…'` und die ursprüngliche Warenkorb-UUID ohne das Präfix cart- mit `\set cart '…'` setzen. Fehlt die Kennung, mit `\set cart ''` die möglichen Aufträge dieser Figur anzeigen. Die übrigen Anweisungen in derselben Transaktion ausführen.

```sql
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT id FROM game_world.hero WHERE name = :'character';
SELECT a.request_id, a.shop, d.state, d.at_ms, t.payload = d.payload AS terms_match,
       d.payload = i.payload AS effect_match, r.revision, to_timestamp(r.at_ms / 1000.0) AS booked,
       r.result::jsonb ->> 'message' AS summary,
       r.result::jsonb -> 'amounts' AS quantities,
       r.result::jsonb -> 'owned' AS inventory
FROM game_world.cart_allocation a
LEFT JOIN game_world.cart_terms t USING (hero_id,request_id)
LEFT JOIN game_world.cart_delivery d USING (hero_id,request_id)
LEFT JOIN game_world.cart_received i USING (hero_id,request_id)
LEFT JOIN game_world.item_receipt r
  ON r.hero_id = a.hero_id AND r.request_id = 'cart-' || a.request_id::text
WHERE a.hero_id = :'hero'::uuid
  AND (:'cart' = '' OR a.request_id = NULLIF(:'cart', '')::uuid)
ORDER BY r.revision DESC NULLS FIRST, a.request_id;
SELECT balance, revision FROM game_world.wallet WHERE hero_id = :'hero'::uuid;
SELECT l.id, b.template, COALESCE(m.units, 1) AS units
FROM game_world.item_location l JOIN game_world.binding b ON b.id = l.id
LEFT JOIN game_world.item_lot m ON m.id = l.id
WHERE l.owner_id = :'hero'::uuid ORDER BY l.id;
COMMIT;
```

Händler, Zeitpunkt, Ware und Saldoänderung mit dem bestätigten Warenkorb abgleichen. Eine Zuteilung allein bestätigt noch keine Zahlung. Beleg mit heutigem Guthaben und Stückkennungen vergleichen und spätere Belege und Reisen berücksichtigen. Ungeklärte Fälle einschließlich fehlender oder mehrdeutiger Zuordnung gesperrt lassen und ohne manuelle Gutschrift prüfen. Eine offene Reise übersteht den Stopp beider Zonen. Nach Neustart vor Aktivierung einen neuen Eintrittsnachweis anfordern.

```sql
SELECT origin, destination, status, arrival, hero, request
FROM zone_store.passage WHERE status = 'PENDING' ORDER BY arrival;
```

Auftrag und Figur mit game_world.journey und aktuellem Standort abgleichen. Kennungen vertraulich behandeln. Spalten proof und resume nie exportieren. Zuerst das berechtigte Ziel wiederherstellen. Ab 60 Sekunden nach geplanter Ankunft prüft die Quelle sekündlich bis zu 32 überfällige Reisen. Rechte, Platz, Leben und Zutritt am Übergang und am Ersatzpunkt prüfen. Ohne sichere Landung offenlassen. Bei erzwungenem Passwortwechsel unterwegs die Rückkehr abwarten. Für den Rückweg neue Reisen stoppen, jeden Beleg klären, beide Zonen leeren und den geprüften Bestand bewahren. Keine Figur durch Kopieren oder pauschale Rückzahlung reaktivieren.

Bei ausbleibenden Meldungen Eintritt schließen, beide Datenbanken und Uhrabgleich prüfen. Besitznummer nie zurücksetzen und Schreiberzeile nie löschen. Für den Rückweg beide Prozesse stoppen, Fristablauf an beiden Zielen prüfen und nur eine zusammengehörige geprüfte Installation wiederherstellen. Jede Zuordnung und einen neuen Start mit höherer Besitznummer vor Freigabe prüfen. Auf einem zugeordneten Ziel kein STANDALONE starten.

**Lokale Kompatibilität.** Ohne Betriebsart, Datei oder Kontoeinstellungen startet die lokale Wiese. Im Datenbankbetrieb bereitet der Server den Speicher vor und weist Wiesenprofile ab. Eine leere Datenbank am interaktiven Terminal starten. Nur dort erscheint das Erstpasswort für `admin`. Ersten Start weder aufzeichnen noch umleiten. Passwort bis zum Wechsel sicher verwahren. Ohne Terminal scheitert die Erstanlage vor dem Einfügen. Folgestarts geben keine Zugangsdaten aus und ersetzen bei vorhandenen Konten keinen fehlenden Administrator. Port privat halten. Nach dem Bau im Projektverzeichnis für H2 ein eigenes, privat beschreibbares Verzeichnis verwenden. In der Verwaltung alle Spieler trennen und **Speichern und Server beenden** wählen. Sicherungsbestätigung und Prozessende abwarten, dann mit demselben Pfad wiederholen. JA015 bedeutet, dass die erste H2-Kontotabelle ohne Versionsnachweis vorliegt. Server gestoppt lassen, Datei sichern und geprüfte Sicherung wiederherstellen. Bei unbenutzter Neuinstallation einen neuen leeren Pfad wählen. Keine Version von Hand eintragen.

Falls das Anlegen des Verzeichnisses oder das Einschränken der Zugriffsrechte fehlschlägt, abbrechen und den Fehler vor dem Serverstart beheben.

```sh
(
  . .mvn/temurin.sh &&
  umask 077 &&
  mkdir -p "$HOME/.jadventure/db" &&
  chmod 700 "$HOME/.jadventure/db" &&
  JADV_DB_PROFILE=h2 JADV_DB_PATH="$HOME/.jadventure/db/local" \
    java -jar server/target/quarkus-app/quarkus-run.jar
)
```

Die Datei heißt `local.mv.db`. Basispfad ohne Endung oder JDBC-Optionen angeben. Für PostgreSQL eine eigene Datenbank und eine Rolle mit Recht zur Schemaerstellung und Eigentum an beiden Schemas verwenden. `JADV_DB_PASSWORD` über die Geheimnisverwaltung in die Prozessumgebung setzen. Keine Zugangsdaten in URL oder Shellverlauf. Das Beispiel nutzt einen lokalen Dienst.

```sh
. .mvn/temurin.sh &&
JADV_DB_PROFILE=postgresql JADV_DB_USER=jadv \
  JADV_DB_URL=jdbc:postgresql://127.0.0.1:5432/jadventure \
  java -jar server/target/quarkus-app/quarkus-run.jar
```

`user`, `password` und `connectTimeout` aus der JDBC-Adresse heraushalten. Die getrennten Anmeldedaten verwenden. Die Verbindungsfrist beträgt fünf Sekunden. Parameternamen für TLS unkodiert angeben.

Erwartet wird `JAdventure DB · Schema` mit der installierten Version vor `Listening on:`. Die Historienabfrage muss die Versionen von 1 bis zu diesem Stand jeweils genau einmal liefern. Bei Fehlern Variablennamen, Dateirechte, Erreichbarkeit und Rolle prüfen. SQLState `JA001` meldet eine inkompatible Historie. Niemals Versionszeilen für einen erneuten Versuch löschen. Nur für die lokale Wiese die Datenbankvariablen entfernen. Version 4 ergänzt game_world.location. Vor dem Stoppen über das Spielmenü zurückkehren. Bei Absturz können Bewegungen seit der letzten bestätigten Sicherung fehlen. Beide Schemata zusammen wiederherstellen. Bei langsamer Protokollsuche zuerst in Schema 41 den Index chat_record_sent_id auf accounts.chat_record(sent,id) prüfen.

Für einen eigenen Referenzserver JADV_ACCOUNT_LEVEL=grenzland vor den jeweiligen Datenbankbefehl setzen und einen neuen H2-Pfad oder eine leere PostgreSQL-Datenbank wählen. Standard ist drachenwiese. Version 6 hält die Auswahl in game_world.realm fest. Ältere Datenbanken mit Bestand oder Positionen gehören zur Wiese. SQLState JA002 zeigt einen Widerspruch an. Ursprüngliche Auswahl wiederherstellen oder eine andere Datenbank verwenden. Die Zeile niemals für eine Konvertierung überschreiben. Vor Rückkehr zum älteren Server die Sicherung vor der Migration einspielen.

Version 5 ergänzt game_world.stock und game_world.item_action. Nur einen schreibenden Prozess betreiben. Bestand, Auftragskennungen und Figuren gemeinsam sichern. Bei Schreibfehlern Datenbank prüfen und Inventar vor einem weiteren Versuch neu laden. Wachstum des Bestands und der Auftragstabelle überwachen.

Version 7 ergänzt game_world.knowledge für festes Gelände je Figur, Level und Seite. Bestehende Figuren starten ohne frühere Entdeckungen. Diese Zeilen mit den Positionen sichern. Bei Absturz können auch Entdeckungen seit dem letzten Prüfpunkt fehlen. Nach Wiederherstellung mit derselben Figur einen besuchten Ort prüfen. Löschen der Figur entfernt die Seiten.

Version 8 ergänzt game_world.intervention und game_world.patrol. Beide gemeinsam sichern. Letzte Eingriffe mit SELECT at_ms,account_id,operation,subject,old_x,old_y,new_x,new_y,old_type,new_type FROM game_world.intervention ORDER BY at_ms DESC prüfen. Zeitangaben sind UTC-Millisekunden seit der Epoche. Kontobezüge und Positionen vertraulich behandeln. Nach Abbruch vor erneutem Eingriff den Stand prüfen. Sonst kann ein Gegenstand mehrfach entstehen.

Version 9 ergänzt game_world.revision. Den vollständigen geordneten Verlauf mit Welt und Konten sichern. SELECT version,author FROM game_world.revision ORDER BY version zeigt die Urheber anhand ihrer Kontokennung. Die vertraulichen Vergleiche in content mitsichern. Keine einzelnen Zeilen löschen. Ein Neustart lädt dieselbe Instanz und alle vier Ebenen.

Version 10 ergänzt game_world.surface. Alle Versionen mit dem Verlauf und den persönlichen Beobachtungen sichern. SELECT family,edition,code FROM game_world.surface ORDER BY code zeigt vergebene Kennungen. Keine Nummer wiederverwenden, selbst wenn aktuelle Platzierungen nicht mehr darauf verweisen.

Version 11 ergänzt game_world.texture. Die gesamte Tabelle mit den Typen sichern. In dieser Tabelle digest, author, at_ms, origin, rights, width und height prüfen. Zugang zu den privaten Nachweisen beschränken. Identische Bytes behalten den ersten Beleg. Die Rechteangabe ist eine Erklärung und muss vor Verwendung eigenständig geprüft werden. Nur vertrauenswürdigen Autoren Magierzugriff geben. Vor Leeren von ~/.jadventure/textures den Client schließen. Fehlende oder beschädigte Einträge werden bei Bedarf neu geladen.

Eine bestätigte Löschung lässt sich nicht widerrufen. Benutzerliste zur Prüfung neu laden. Zur Wiederherstellung zuerst eine konsistente Sicherung isoliert prüfen. Ein älterer Stand betrifft alle Konten und kann Namenskonflikte verursachen.

Vor Updates alle Dienste stoppen und ab Schema 41 das Satzverfahren unter JADV-156 verwenden. Für frühere Einzelstände die geschlossene H2-Datei sichern oder die gesamte PostgreSQL-Datenbank mit `pg_dump -Fc` sichern. Kopie unter anderem Basispfad testen oder mit `pg_restore` in eine leere Datenbank einspielen. Bei gescheiterter Migration den vorherigen Bau mit der vorherigen Sicherung starten. Keine ältere Version mit neueren Daten öffnen. [Speicherdetails](ARCHITECTURE_de.md#datenbankspeicher).

```sql
SELECT version FROM accounts.schema_history ORDER BY version;
```

**Browserzugang.** Im Datenbankbetrieb direkt auf dem Serverrechner `http://127.0.0.1:8788/` öffnen und das Erstpasswort ändern. Vor der Eingabe von Zugangsdaten auf einem anderen Rechner HTTPS einrichten und das Zertifikat prüfen. `JADV_WEB_HOST` und `JADV_WEB_PORT` getrennt vom Spiel setzen. Außerhalb von Loopback ist `JADV_WEB_KEYSTORE` als Pfad zur PKCS12-Datei mit privatem Schlüssel und Zertifikat erforderlich. `JADV_WEB_KEYSTORE_PASSWORD` vertraulich übergeben. Passendes Zertifikat und HTTPS verwenden. Bei Startfehlern Adresse, Port und Dateirechte prüfen. Nach Änderungen neu starten. Entwicklungsstand privat halten. Vor dem ersten Start des JDK-HTTP-Servers setzt das Spiel standardmäßig sun.net.httpserver.maxReqTime auf 10 (Sekunden im festgelegten Temurin-Build, geprüft durch AccountWebTest.incompleteForm) und jdk.httpserver.maxConnections auf 64. Vorhandene Einstellungen gelten weiter. Host und Protokoll des Browsers beibehalten. Formulare nach der Anmeldung neu laden. Für sun.net.httpserver.maxRspTime gelten ebenfalls zehn Sekunden als Vorgabe. Beide Werte bei Anpassungen positiv halten. Die periodische Prüfung kann langsame Verbindungen später schließen.

**Benutzerverwaltung.** Nach dem Erstwechsel **Benutzerverwaltung** öffnen. Nach Login suchen oder **Alle anzeigen** wählen. **Konto anlegen** zeigt einmalig ein Startpasswort zur vertraulichen Übergabe. Zum Sperren **Aktiv** abwählen. **Admin** erlaubt Webverwaltung, **Magier** vollständige Einsicht ins Spiel. Am betreffenden Konto **Speichern** drücken. Ein aktiver Administrator muss verbleiben. **Sitzung beenden** trennt einen Zugang. **Passwort zurücksetzen** mit anschließender Bestätigung entwertet alle Sitzungen des Kontos. Vor Verlassen der Konsole zur Kontoseite zurückkehren. Die Registrierungssperre gilt für beide Zugänge. Unter **Figuren** öffentliche Namen und Rassen oder **Keine Figuren** prüfen. Nach Anlage neu laden. Diese Ansicht erlaubt keinen Weltbeitritt.

**Magierrecht.** Dieses Flag nur Personen geben, die alle Platzierungen auf dem Server kennen dürfen. Mit Entfernen des Flags und Speichern endet der Sonderzugriff sofort. Erneute Vergabe erfordert erneutes Einschalten. Bereits eingesehene Daten kann ein Rechteentzug nicht zurückholen. Um die gesamte Sitzung zu sperren, **Aktiv** abwählen.

**Spielverbindung.** Standardadresse für Konten ist `ws://127.0.0.1:8787`. Unverschlüsseltes `ws://` nur auf der lokalen Loopback-Adresse verwenden. Vor einer Kontoanmeldung von einem anderen Rechner `wss://` mit vertrauenswürdigem, zum Servernamen passendem Zertifikat verlangen. Für private TLS-Tests `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_FILE`, `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_PASSWORD`, `QUARKUS_HTTP_SSL_PORT` und `QUARKUS_HTTP_INSECURE_REQUESTS=disabled` setzen. Vertrauenswürdiges Zertifikat passend zum Host und `wss://` verwenden. Der Webport bleibt getrennt. Lokale Wiese nie extern freigeben.

Eine entzogene Sitzung verschwindet aus der Verwaltung. Das Menü kann sie nicht fortsetzen. Alle bisherigen Nutzereinstellungen einschließlich der Dateien in `~/.jadventure/` behalten. Nur die [ausdrückliche Bestätigung beim Start oder bei der manuellen Prüfung](USER_GUIDE_de.md#einsteigen) erlaubt das Entfernen alter Anordnungen.

Häufige vollständige Spielstände während eines Besuchs weisen auf fehlende Bestätigungen oder Neuverbindungen hin. Folge und Basis je Verbindung vergleichen. Keine Nachrichteninhalte protokollieren. Kontoclient und Server gemeinsam aktualisieren.

P35 misst kurze Wege mit bis zu 100 lokalen Verbindungen. Die Kontovorbereitung läuft getrennt. Daraus ergibt sich keine Kapazitätsgarantie für Dauerbetrieb, große Welten oder entfernte Netze. Für diese Prüfung nur eine kurzlebige lokale Instanz verwenden.

Die H2-Datei bleibt auch ohne Spieler geöffnet. Vor dem Kopieren oder Öffnen mit einem anderen Prozess den Dienst stoppen und auf sein Ende warten. Keine JDBC-Optionen an JADV_DB_PATH anhängen.

**Verbindungspool.** Im Datenbankbetrieb vor dem Start optional `export JADV_DB_POOL_SIZE=6` setzen. Zulässig sind 2 bis 32. Ungültige Werte verhindern den Start. Je Server so viele Arbeitsverbindungen vorsehen. Im Einzelbetrieb kommt eine Verbindung hinzu. Sie hält bei H2 die Datei offen und bei PostgreSQL die exklusive Dienstsperre. Im Einzelbetrieb immer nur einen Dienst je Datenbank im Betriebssystem freischalten. Die Dienstverbindung regelmäßig prüfen lassen. Bei Verlust den Prozess vollständig beenden. Die Datenbank verwehrt einem alten Prozess nach einem neuen Start weitere Buchungen. Automatische Ausfallübernahme benötigt CLUSTER. In der Benutzerverwaltung zeigt Pool die aktiven Ausleihen, frei die verfügbaren offenen Verbindungen, Maximum die eingestellte Grenze und Wartende die wartenden Anfragen. Die Zahlen können sich zwischen Ablesungen ändern. Sind alle Plätze belegt, wartet eine Ausleihe bis zu zwei Sekunden. Vor einer Erhöhung lange Transaktionen und Datenbankzustand prüfen. Vor Wiederholung einer fehlgeschlagenen Aktion den letzten Stand prüfen. Mit geänderter Einstellung neu starten. Mit `unset JADV_DB_POOL_SIZE` gilt wieder der Dateiwert, ohne Dateieintrag die Vorgabe.

Eine feste Zone teilt den Buchungspool bei gleicher URL, Kennung und gleichem Passwort. Für ein abweichendes Registry-Profil zwei zusätzliche Verbindungen je Server einplanen. Zum Beenden von Sitzungen und für Passwortänderungen am zuständigen Server anmelden. Die Sitzungsliste gilt dort. Rollen und Gruppenplätze gelten im Verbund.

Passende Server- und Clientstände zusammen einsetzen. Grenzland nur im vertrauten Testnetz betreiben. Jedes Fenster verwendet nun persönliches Kartenwissen. Den lokalen Profildienst getrennt halten. Er überträgt eine vollständige Karte ohne Erkundungsfilter.

### Import eines Autorenstands nach H2

Verwende für die Ersteinrichtung eine neue lokale H2-Datei in einem eigenen Testverzeichnis. Richte den Administrator im interaktiven Terminal ein und bewahre das Einmalpasswort sicher auf. Führe die Befehle im Projektverzeichnis aus. Vor der Übernahme müssen die Weltdefinition, beide Rassenstarts, ihre öffentlichen Level, ihre kleinen Karten und die referenzierten Inhalte geprüft sein. Übernimm ein Vollpaket oder einen Autorenordner. Sind Laufzeitmedien erforderlich, setze `JADV_WORLD_MEDIA_APPROVALS` auf die separat geprüfte JSON-Datei mit Pfaden und Prüfsummen.

```sh
export JADV_MODE=STANDALONE JADV_DB_PROFILE=h2 JADV_ACCOUNT_LEVEL=jadventure
export JADV_DB_PATH=/tmp/jadv-first-import/world
java -jar server/target/quarkus-app/quarkus-run.jar --migrate
java -jar server/target/quarkus-app/quarkus-run.jar --initialize
java -jar server/target/quarkus-app/quarkus-run.jar --import-world=/tmp/jadv-world-package
java -jar server/target/quarkus-app/quarkus-run.jar --check-world
java -jar server/target/quarkus-app/quarkus-run.jar --check-ready
java -jar server/target/quarkus-app/quarkus-run.jar --export-world=/tmp/jadv-world-restored
```

Lege die Elternverzeichnisse für Datenbank und Export vorher an. `--check-world` prüft die gespeicherte Inhaltsfassung. Ein identischer erneuter Import bestätigt die bestehende Fassung. Bei Fehlern erst die Quellen prüfen und korrigieren, dann den Import wiederholen. Der Export übernimmt die gespeicherten Dateibytes und hält Konten und Spielstände getrennt. Nutze `content/JAdventure` für die mitgelieferte Probe. Nach erfolgreicher Bereitschaftsprüfung starte den Server mit denselben Variablen und ohne Argumente. Menschen und Orks betreten die zwei importierten flachen Testlevel. Tierplatzierungen und Zonenübergänge folgen getrennt.

### Lokale Autorenprojekte bearbeiten

Baue den Client mit `./mvnw -pl client -am -DskipTests package` und starte `scripts/world-editor`. Öffne einen Projektordner oder dessen `World.json`. Lege bei Bedarf eine neue Welt oder eine getrennte Arbeitskopie an. Für einen freigegebenen Voll-Export wählst du den Export und einen neuen Arbeitsordner. Die Projektliste im Editorprofil führt die letzten zehn noch erreichbaren Projekte.

Öffne mehrere Dateien im Projektbaum. Ihre Kennzeichnung zeigt ausstehende Änderungen. Wechsle zwischen den Reitern, um Definitionen gemeinsam zu bearbeiten. Rückgängig und Wiederholen gelten im gesamten Projekt. Prüfe Probleme vor dem Speichern. Bei externer Änderung während eigener Eingaben zeigt der Editor die betroffenen Pfade an. Vergleiche zuerst den Dateistand mit den Entwürfen. Lade nur dann neu, wenn du deine lokalen Bearbeitungen verwerfen möchtest. Die bisherigen Welt- und Bauteileditoren bleiben unter [Editor.command](../Editor.command) erreichbar.

Wähle eine Definition und öffne **Felder**. Das Feld zeigt den wirksamen Wert und die Herkunft. Gib einen lokalen JSON-Wert ein und wähle **Übernehmen**. Bei einer Liste gibst du die Werte in der gewünschten Reihenfolge ein. Übersetzungen kannst du pro Sprache bearbeiten. Prüfe insbesondere den Text der Standardsprache. Entferne einen lokalen Wert über **Zurücksetzen**, um wieder die Vererbung oder den Grundwert zu verwenden. Die Suche findet Felder und Verwendungen. Ein Eintrag **Verwendet in** öffnet die Quelldefinition.

Wähle für **Umbenennen** einen vollständigen Projektpfad in derselben Definitionsart, etwa `NPCs/Settlements/Hase.json`. Prüfe vor dem Speichern die aktualisierten Verweise. Bei **Löschen** sperrt der Editor eine Definition, die eine andere Datei verwendet.

Wähle unter **Einzelimport** ein geprüftes Exportverzeichnis und eine Definition über ihren Pfad oder ihre UUID. Gib die geprüften Prüfsummen für zusätzliche Medien ein. Prüfe die Vorschau der Abhängigkeiten und eventuelle Konflikte. Nach dem Übernehmen gehört die Auswahl zum gemeinsamen Entwurf. Speichere, um die Definitionsdateien und benötigten Medien zu übernehmen. [P199](ACCEPTANCE_de.md#p199-definitionen-und-ihre-verwendungen-prüfen).

### Kartenebenen und NPC-Korrekturen bearbeiten

Öffne einen Levelreiter und wähle **Karte**. Auge und Schloss pro Ebene schalten Sichtbarkeit und Bearbeitbarkeit unabhängig. Wähle eine Gegnerfläche, Form und Platzierungswerte. Die Karte zeichnet die vorgeschlagenen Plätze. Prüfe die Befunde und übernimm eine gültige Vorschau in den Entwurf. Der Geländepinsel bearbeitet das gewählte Feld im zugehörigen Chunk. Speichere wie bei den übrigen Projektdokumenten.

Betritt für einen Stundenbericht den betreffenden Autorenlevel mit einer Magierfigur. Führe `scripts/world-content release ADRESSE LOGIN FIGUR corrections BERICHT.json` im Terminal aus. Öffne den Bericht im Bereich **Korrekturen** der Karte. Die Stunden beginnen bei null und folgen der Simulationszeit der laufenden Aktivierung. Der Bericht hält die laufende und vorige Stunde fest. Summen pro Feld und Stunde zählen gelungene Korrekturen. Die Zahl der NPCs eines Levels dedupliziert Wiederholungen und zählt keine Kennungen auf.

### Questabläufe prüfen und bearbeiten

Öffne im Quest-Reiter **Questablauf**. Der Ablauf zeigt den aktuellen Probezustand im geöffneten Reiter. Nimm das Angebot an, markiere die Sammelziele für die Probe als erfüllt und prüfe Abgabe oder Abbruch. Unter **Ziele**, **Gespräche** und **Lohn** bearbeitest du die Quellen, die lokalen Dialogtexte und den Lohn. Schicke geänderte Felder mit **In Vorschau** in den lokalen Entwurf.

Prüfe die Vorschau und wähle **Übernehmen** erst nach erfolgreichen Prüfungen. Quest und Dialogdateien werden gemeinsam übernommen. **Rückgängig** stellt alle betroffenen Entwürfe gemeinsam wieder her. Erst **Speichern** schreibt den gemeinsam übernommenen Entwurf in das Projekt.

### Eine Spielprobe aus dem Entwurf starten

Wähle in der Levelkarte einen Punkt und klicke **Hier spielen**. Stelle Rasse, Klasse, Stufe und die Startausrüstung ein. Die Probe öffnet die aktuelle Entwurfskopie mit einem eigenen lokalen Kontobestand und einem gewöhnlichen Spielfenster. Schließe das Spielfenster oder wähle **Spielprobe beenden**. Der Editor hält den Entwurf geöffnet.

Wähle **Modellvorschau** in einem NPC- oder Modellreiter. Die Vorschau zeigt die Zustand-Clips, das Terrainreferenzniveau, die Kollisionsgrenze und den Trefferzeitpunkt. Mit **Trefferphase** und den Einzelschritten prüfst du eine Pose. Bei Modelldefinitionen übernimmt **Zuordnung übernehmen** deine Clipauswahl in den Projektentwurf.

### Einen Weltbestand im laufenden Kontodienst freigeben

Exportiere die aktive Fassung bei angehaltenem lokalen H2-Dienst. Erzeuge daraus die vollständige Paketfassung mit `scripts/world-content export` und dem Export als `--base`. Baue den Server mit dem zum Client passenden Stand und starte den Dienst. Melde dich über einen vorhandenen Charakter mit Magierrecht an. Das Terminal fragt das Passwort interaktiv ab. `publish` zeigt zunächst die Vorschau. Bestätige im Terminal mit `freigeben`. Vorgeschlagene Entfernungen brauchen zusätzlich `entfernen`.

Für die gebündelte Startwelt sind die vier Tier-GLBs an ihre geprüften Pfade und Prüfsummen gebunden. Die Vorschau weist fehlende oder veränderte Dateien ab. Neue passende Exemplare verwenden die wirksame Fassung. Bereits lebende Exemplare behalten ihre Daten. Medien anderer Autorenwelten benötigen ihre eigene Freigabe. Die Clientdateien werden mit dem Clientpaket bereitgestellt.

```sh
scripts/world-content release 127.0.0.1:8787 wizard CHARACTER status
scripts/world-content release 127.0.0.1:8787 wizard CHARACTER publish PACKAGE
scripts/world-content release 127.0.0.1:8787 wizard CHARACTER rollback REVISION
```

Ersetze Konto, Charakter, Paketpfad und Revisionsnummer durch die Werte deiner Welt. Lies im Status die wirksame Revisionsnummer für die Rücknahme. Bei einer veralteten Basis exportiere die neue aktive Fassung und prüfe den Entwurf erneut. Freigegebene Karten wechseln erst beim nächsten sicheren Laden. Eine bereits geladene Karte wird weiter in ihrer gewählten Fassung verwendet. Der gemeinsame Neustart übernimmt freigegebene Bewertungsfaktoren. Die [Aktivierungsprobe](ACCEPTANCE_de.md#p168-aktivierungsplan-prüfen) verwendet einen H2-Testbestand.

Lies bei einer Faktorfreigabe die Folgen für Ausrüstung vor der Bestätigung. Das Terminal zeigt tatsächliche Bestände nach Ort, geänderte Werte nach Klasse und getrennt Altstücke ohne Punktdaten. Lies die Blockreferenz und die Jagderträge bei der Vorschau derselben Paketfassung. Die bestätigten Faktoren warten auf den gemeinsamen Neustart. Der derzeit unterstützte H2-Stand hält dafür einen Einzelserver je Datenbank. Beim Start prüft der Server die Verträglichkeit mit dem aktuellen Bestand erneut. Ist das Paket unverträglich, prüfe die Vorschau gegen den neuen Stand. Bestätige zur Rücknahme die ursprüngliche Revision und starte mit der neuen Rücknahmefassung.

Simuliere unveränderte Autorenquellen mit `java -jar server/target/quarkus-app/quarkus-run.jar --simulate-world=content/JAdventure`. Das Programm gibt einen JSON-Bericht aus und verwendet weder eine Kontodatenbank noch eine Spielsitzung. Im Magierkanal zeigt `scripts/world-content release 127.0.0.1:8787 wizard CHARACTER preview-fights PACKAGE` den Bericht zu einem zu prüfenden Paket. `publish` liest den fertigen Bericht einer kampfrelevanten Fassung vor der Bestätigung. Warte bei der Vorschau auf die Auswertung und prüfe die Warnungen. Der Bericht kann auch während einer vorübergehenden Wartezeit des Spieltakts abgerufen werden. Die Bestätigung erfolgt erst im laufenden Spiel. Eine Sperre enthält die Ursache und lässt die bisherige Fassung wirksam.

### Lokale Versuche starten

Gehe im Terminal in das Projektverzeichnis. Der [Starter](../scripts/world-local) verwendet für jede Welt und für das Testprofil getrennte Verzeichnisse. Ohne Argumente setzt er den letzten JAdventure-Versuch fort. Für einen frischen Bestand verwende `--new`. Der Starter zeigt den verwendeten Pfad. Der Client verbindet sich für JAdventure mit `127.0.0.1:8787`. Wähle im Client den Kontospielmodus. Verwende für die isolierte Testwelt `127.0.0.1:18787`. Wähle `--world=drachenwiese`, `--world=grenzland` oder `--world=demo` für die bisherigen Profile.

```sh
scripts/world-local
scripts/world-local --new
scripts/world-local --world=grenzland
scripts/world-local --test --new
```

Der ausdrücklich vorbereitete Versuch enthält sechs Spielerkonten ohne Figuren, ein Administratorkonto und ein separates Konto mit Bearbeitungsrechten. Die Einmalerzeugung der Zugangsdatei `access.json` erfolgt im privaten Versuchsordner. Halte den Server an, bevor du den [isolierten Szenariolauf](ACCEPTANCE_de.md#p167-lokale-versuche-und-testbetrieb-prüfen) startest. Eine wiederaufgenommene Testwelt verwendet ihre vorhandenen Konten.

## Überwachung und Wiederherstellung

[Aktionen und Bedingungen](#aktionen-und-bedingungen) · [Inventar und Effekte](#inventar-und-effekte) · [Gruppen und Bewegung](#gruppen-und-bewegung) · [Kampf und Gegner](#kampf-und-gegner) · [Wiederbelebung und Vergütung](#wiederbelebung-und-vergütung) · [Charakterentwicklung](#charakterentwicklung) · [Wirtschaft und Handwerk](#wirtschaft-und-handwerk) · [Ruf und Aufträge](#ruf-und-aufträge) · [Inhaltsbearbeitung](#inhaltsbearbeitung) · [Referenzspiel und Prüfungen](#referenzspiel-und-prüfungen) · [Server betreiben](#server-betreiben)

### Aktionen und Bedingungen

**JADV-73 · Privater Neuabgleich.** Bei Protokollwarnung vor Prüfung der Zugangsdaten die Kontoversionen vergleichen. Lücken mit derselben Figur beheben. Eine überholte Verbindung muss abgewiesen werden. Empfängerdaten nur in isolierten Tests prüfen. Weder vollständige private Ansicht noch Wiederanmeldeschlüssel protokollieren.

**JADV-152 · Abgebrochene Reise prüfen.** Im Instanzbericht die Differenz von Wegknoten, Prüfungen, Warteschritten, Umplanungen und Suchgrenzen für normale Kontowege vergleichen. Gezählt werden Kandidaten, Freiraumprüfungen, aktive Warteschritte, Versuche nach gescheitertem Schritt und ausgeschöpfte Suchen. Wege misst Zeiten im Prozess. Vor dem Vergleich Aktivierung und Zeitfenster prüfen. Bei wiederholter Erschöpfung ein näheres Zwischenziel wählen und mit P148 nachstellen. Keine Änderung an Datenbank oder Protokoll erforderlich.

**JADV-151 · Fehlgeschlagene Zustellung prüfen.** Für Kontonachrichten gelten 4.096 Byte bei Anfragen und 262.144 bei Antworten. Ein Transportblock enthält höchstens 32.768 Byte. Größen und Abbrüche ohne Aufzeichnung von Zugangsdaten oder Nachrichteninhalt prüfen. Nach einer Trennung auf die neue freigegebene Ansicht warten und offene Belege unter der ursprünglichen Kennung prüfen. Bei steigenden Zuweisungen und gleicher Größe P147 wiederholen. Der Zähler des Plattformthreads erfasst keine virtuellen Socketarbeiter. Pausen und tatsächliche Anfragezeiten in P128 getrennt vergleichen.

**JADV-150 · Verzögerte Sicht wiederherstellen.** Ausgaben, persönliche Neuaufbauten, Wartezeiten und Simulationsdauer in P129 vergleichen. Verpasst nur ein Beobachter mehr als die 4.096 gespeicherten Orte, für ihn eine neue Basis liefern. Die Instanz weiterlaufen lassen. Das Versandfenster erlaubt höchstens vier offene Änderungen und 512 KiB. Nach zwei Sekunden ohne Fortschritt verfällt die betroffene Freigabe. Einen offenen Beleg über die ursprüngliche Kennung prüfen. Bei wiederholten Verlusten vor dem Neustart Ausführungszeit und Rückstau der Verbindung untersuchen. Der Verlauf wird nicht aus der Datenbank wiederhergestellt.

**JADV-149 · Objektübertragung umstellen.** Alle Clients und Server gemeinsam aktualisieren. Protokoll 3 verlangt vor der Anmeldung zusätzlich Merkmal 32. Das Schema bleibt gleich. Bei einer Lücke die gefilterte Antwort mit Basis null prüfen. Vor weiteren Aktionen den ursprünglichen Beleg lesen. P145 vor dem Wiederöffnen mit einer Wegwerfdatenbank erproben.

**JADV-148 · Geländeübertragung aktualisieren.** Sitzungen beenden und Protokoll 3 auf Clients und Servern installieren. P144 vor Freigabe der Anmeldung prüfen. Scheitert die Begrüßung mit Version 2 oder fehlt Merkmal 16, passende Installationen herstellen. Bei einer einzelnen Lücke genügt eine neu freigegebene Ansicht für diese Verbindung. Erkundungsdatenbank erhalten.

Im CLUSTER automatische Neustarts sperren, alle Knoten stoppen und Registry, db1, db2 und passende Inhalte gemeinsam sichern. In der Registry `SELECT zone, instance, revision, target, phase, protocol FROM zone_registry.zone ORDER BY zone` ausführen. Für alle Zeilen STOPPED und einheitlich das bisherige Protokoll 2 erwarten. Zuordnungen unverändert lassen. Am REGISTRY-Knoten `java -jar "$jar" --migrate` ausführen. Dieselbe Abfrage muss jetzt Protokoll 3 bei gleichen Instanzen, Revisionen und Zielen zeigen. Auf jedem Knoten `java -jar "$jar" --check-ready` ausführen. Bei Abweichung Zugang geschlossen lassen. Für den Rückweg vor der Wiederöffnung die gemeinsame Sicherung und die passenden früheren Client- und Serverstände wiederherstellen. Versionsstände niemals von Hand bearbeiten.

**JADV-147 · Dunkle Karte.** Das nächste freigegebene Fenster abwarten und die Kamera zur Figur zurückholen. Bleiben beide Ansichten nach erneuter Verbindung leer, Server, Figur und Instanz prüfen. Den Erkundungsspeicher erhalten. Vor erneuter Öffnung eines Levels mit widersprüchlichen Ansichten P143 wiederholen. Nach vollständigem Bau `python3 -B scripts/check-accounts.py --frontier` prüfen. Bleiben nur eigene Geländetypen dunkel, den Aufenthalt und die Freigabe für die passende Version prüfen. Fehlende Freigaben nie durch Editorinhalte ersetzen.

**Nach einem fehlenden Bild.** In den flow-Zeilen aus [P128](ACCEPTANCE_de.md#p128-lastmessung-im-rollenspiel) je Treiber die übernommenen Bilder (applied), Lückenmeldungen (rebuilds) und Freigabewechsel (withdrawals) über Wiederverbindungen hinweg vergleichen. Eine Lücke erfordert einen neuen gefilterten Anfangsstand. Bei fremden privaten Daten die Zustellung anhalten, nur technische Zähler festhalten und vor Wiederaufnahme beide Profile erneut prüfen.

**JADV-146 · Sichtkosten prüfen.** Sichtlinien bei gleicher Bewegung und Hindernisfolge vergleichen. Der Zähler umfasst genaue Objekt- und Geländeprüfungen. Ein niedriger Wert allein belegt keine richtige Sicht. Bei Abweichungen das betroffene Level geschlossen halten. Ein gemäß P142 neu gebautes Paket ohne Abkürzung verwenden. Vor dem Zutritt das betroffene persönliche Fenster vergleichen.

**JADV-145 · Seitendruck prüfen.** Seiten, Verdrängt und Erzeugt mit Bereiche aktiv vergleichen. Bezüge zählt Rückverweise, Grob die vollständig zu entwertenden Beobachtungen. Ein leerer Bereich kann Seiten halten. Auch auf einer Nachbarseite läuft die Patrouille alle 50 ms. Unter Last entfällt das optionale Vorausladen. Nach 40 Schritten ohne Bedarf bleiben nur Fristen. Die Aktivierung wird unabhängig davon entladen. Bei Ladefehlern den Eintritt gesperrt lassen und dieselbe Version wiederherstellen. Zur Reparatur des Zwischenspeichers niemals persönliche Erkundung löschen.

**JADV-144 · Störung einer Erweiterung eingrenzen.** In der Zeile Ereignisse des Levels Empfänger, Aufrufe, Spitze, Timer und Über 5 ms prüfen (A-116). Bei kontrollierter Wiederholung im Debugger `events.trace.tree(origin)` ansehen. Über Elternkennung, Schritt, Phase, Zuordnung, Implementierungsversion, Entscheidung und Nanosekunden die Ursache verfolgen. Entscheidungen getrennt von Zeiten vergleichen. Spielerdaten weglassen. Bei fehlender Aktion P140 prüfen. Eine Kette endet bei Tiefe 16 oder 256 Folgen, eine Zustellung bei 256 Antworten und ein Verteiler bei 4.096 offenen Weckern.

Nach drei Fehlern oder einem Aufruf über 50 ms verliert die Zuordnung ihre Wecker. Bei 500 ms Blockade wird die Aktivierung gesperrt. Gesperrt lassen. Offene Aufträge per Beleg klären, Dienst geordnet leeren, installierten Code korrigieren und mit kompatibler Freigabe neu starten. Alle noch gebundenen Versionen vorhalten. Ein Aufruf, der Unterbrechungen ignoriert, kann bis zum Prozessende bestehen bleiben.

**JADV-74 · Serverereignisse.** Im Verwaltungsbericht Ereignisse, Fehler, Timer und Laufzeit ns prüfen. Bei Fehler Zuordnung, genaue Vertragsversion und Kategorie prüfen. Letzten kompatiblen Server und Zuordnungskonfiguration wiederherstellen und Welt neu laden. Im Prozess laufende Aufrufe lassen sich nicht sicher zwangsweise beenden. Die Zustellung erzeugt weder Clientmeldung noch dauerhaften NPC-Zustand.

**JADV-75 · Besucherbedingungen.** Fehlt ein Angebot, ausgewählte Figur, Richtung, aktuelle Zeit, Vertragsversion, typisierte Eigenschaftsdefinitionen und vorhandenen Wurf prüfen. Ein deaktivierter bekannter Wert unterscheidet sich von einem unbekannten Schlüssel. Serverseitig prüfen. Geheime Bedingungen und Angaben anderer Besucher aus Spielermeldungen heraushalten. Kein Datenbank- oder Protokollwechsel nötig.

**JADV-76 · Dorfschmied.** Bei ausbleibendem Gespräch Kontowiese, Abstand, Sichtlinie und Schreibfreigabe prüfen. Abgelaufene Angebote neu öffnen. Vor Aktualisierung die gesamte Datenbank sichern. Für die Rücknahme Sicherung mit passendem Programmstand wiederherstellen. Kontakte niemals zwischen Figuren kopieren.

### Inventar und Effekte

**JADV-77 · Mengenstapel.** Vor der Installation die Datenbank samt Bindungen sichern. Bei Mengenabweichungen item_lot, item_location und historischen Beleg in einer wiederhergestellten Kopie abgleichen. Nach Zusammenführung kann die eingehende UUID fehlen. Kein erneutes Senden unter neuem Schlüssel. Zur Rücknahme die vollständige Sicherung und passenden Programme wiederherstellen.

**JADV-78 · Taschen und Ausrüstungssätze.** Bei abgelehntem Satz Figur, konkrete UUIDs, konkurrierende Plätze, gefüllte Taschen und freie direkte Plätze in einer isolierten Kopie prüfen. Ein baugleiches Stück mit anderer UUID ersetzt keinen gespeicherten Verweis. Vor Aktualisierung die gesamte Datenbank sichern und zum Wiederherstellen den passenden Programmstand verwenden. Keine einzelne Platzzuordnung manuell ändern.

**JADV-79 · Wirksame Werte.** Bei fehlendem Bonus Quelle, wirksamen Ort, Mehrfachregel und aktuelles Maximum prüfen. Die zugrunde liegenden Stücke neu laden. Keine abgeleiteten Ergebnisse in die dauerhafte Entwicklung schreiben. Verborgene Ursachen nur mit geprüfter Berechtigung einsehen. Bei Zyklus, unvereinbaren Gruppenregeln oder Überlauf die Definition korrigieren.

**JADV-80 · Befristete Effekte.** Bei scheinbar fehlenden Impulsen Zeitbasis, Immunität, Quelle, aktive Instanz und ursprünglichen nächsten Termin prüfen. Während einer Speicherpause verstreicht nur Echtzeit. Ursache wiederherstellen und ausgefallene Schritte verfallen lassen. Die Momentaufnahme ist hier eine Speicherschnittstelle. Beim Anmelden wird noch keine dauerhafte Zauberliste geladen.

**JADV-81 · Gegenstandsvarianten.** Vor der Aktualisierung die gesamte Datenbank sichern. Bei fehlenden Vorteilen Verschleiß, Zeitbasis, Ort und Bindung an einer wiederhergestellten Kopie prüfen. Reparatur stellt nur die Haltbarkeit wieder her. Echtzeit verwendet UTC, aktive Uhren die geladene Sitzung oder Instanz. Keine einzelnen Zeilen zwischen Freigaben übertragen. Passenden Programmstand und vollständige Sicherung zusammen wiederherstellen.

**JADV-82 · Boden und Lager.** Vor der Migration die gesamte Datenbank sichern. Uhr, Levelkennung und beide Termine auf einer wiederhergestellten Kopie prüfen. Ein öffentliches Stück bleibt einzigartig. Weder am Erzeugungspunkt ersetzen noch den Ablauf beim Neustart verschieben. Bei fehlendem Gewicht oder fehlender Wirkung zuerst den Lagerort prüfen.

**JADV-83 · Persönliche Werkzeuge.** Bei abgewiesener Bewegung Werkzeug neu öffnen, Gewicht, Platz, Kontakt und letzte Bestätigung vor dem nächsten Versuch prüfen. Lokale Belegungen liegen als shortcuts-UUID.properties im Benutzerordner .jadventure. Nur die betroffene Figurendatei abgemeldet wiederherstellen. Zurücksetzen der Fenster erhält die Belegung. Lokale Verweise verleihen keine Berechtigung. Unter `~/.jadventure/` schaltet nur eine leere Datei `attack-friendly-<UUID>.enabled` den Schutz ab. Nach einem Schreibfehler bleibt der aktuelle Aufenthalt geschützt. Beim Wiedereintritt die gespeicherte Wahl prüfen. Vor Wiederherstellung eines Backups andere Sitzungen schließen. Konflikte in `.character-*/previous` vor dem Wiederherstellen vertraulich prüfen. Schreiben erfordert Hardlinks. Zuerst Verzeichnisrechte und Dateisystem prüfen.

### Gruppen und Bewegung

**Fristen privater Durchläufe.** Die Veröffentlichung übernimmt Leerlauf, Ausstieg und optionales Zeitlimit in Minuten. Lässt du die Felder frei, gelten eine Stunde Leerlauf und 15 Minuten Ausstieg ohne Zeitlimit. Neue Werte gelten für danach eröffnete Durchläufe. Leerlauf beginnt, wenn der letzte aktive oder zur Wiederverbindung reservierte Platz frei ist. Diese Fristen laufen in Echtzeit weiter, auch wenn der Dienst nicht erreichbar ist.

**Private Map freigeben.** Unter **Offline-Map freigeben** die Zugangsart **Private Durchläufe** wählen. Das freie Platzfeld verwendet die konfigurierte volle Gruppengröße. Eine eingetragene positive Anzahl gilt für neu eröffnete Durchläufe. Öffentliche und private Zugänge benötigen getrennte stabile Map-Kennungen. Die Prüfung vor Freigabe zeigt Zugangsart und Kapazität. [MapReleases](../server/src/main/java/org/jadv/server/content/release/MapReleases.java).

**JADV-204 · Private Autorenbegegnung prüfen.** Veröffentliche den geprüften `Levels.encounters`-Verweis mit der Platzierung des Bosses. Ein Autorengebiet mit `visibility: PRIVATE` benötigt einen geprüften eigenen Übergang. Der Durchlauf verwendet die konfigurierte Gruppengröße. Eine aktive Bereichs- oder Instanzsperre betrifft genau die konfigurierte Stelle. Derselbe reservierte Aufenthalt kann wieder verbunden werden. Prüfe bei einem fehlenden Sieg die bestätigten Etappenbelege und den gegenwärtigen Versuch separat. [P207](ACCEPTANCE_de.md#p207-bossversuch-zutritt-und-rücksetzung-prüfen)

**JADV-84 · Abenteuergruppen.** JADV_GROUP_SIZE vor dem Serverstart setzen. Werte außerhalb von 2 bis 6 verhindern den Start. Bei abgewiesenem Beitritt Sitzungszeit, Leitung, laufende Angebote, aktiven Austritt und alte Kampfsperren prüfen. Im Einzelbetrieb verwirft ein Neustart alle Gruppen. In CLUSTER entfallen beim Abgleich die Mitglieder abgelaufener Aktivierungen. Gruppen überlebender Server mit mindestens zwei Mitgliedern bleiben bestehen. Nach vollständigem Ausfall keine Gruppen wiederherstellen. JADV_GROUP_SIZE auf allen Prozessen gleich setzen. Vor Änderung alle Spieler abmelden, alle Schreiber beenden und deren Fristen abwarten. Sobald keine der alten Aktivierungen mehr gilt, darf die neue Größe den leeren Stand ersetzen.

**JADV-85 · Gruppensicht.** Beim Start den eingestellten Abstand prüfen. Endet das Folgen, Gruppe, Verbindung, Erkennung und laufende Effekte prüfen. Hinweise benötigen keine dauerhafte Bereinigung. Fehlende Rechte niemals durch Kopieren einer fremden Karte ersetzen.

**JADV-86 · Livechat.** Vor der Migration die gesamte Datenbank sichern. JADV_CHAT_GROUP, JADV_CHAT_SYSTEM, JADV_CHAT_SAY und JADV_CHAT_WHISPER vor dem Start unabhängig auf OFF, META oder CONTENT setzen. Vorgabe OFF. JADV_CHAT_CONTENT_DAYS beginnt bei 7, JADV_CHAT_META_DAYS bei 14. Jeweils 1 bis 365 Tage einstellen. Sobald ein Kanal CONTENT verwendet, darf die Textfrist höchstens der Metadatenfrist entsprechen. Bei ausschließlich META oder OFF entfällt dieser Vergleich. Hinweis vor der Eingabe. Erste Bereinigung mit der Sitzungsprüfung, dann stündlich. Bei Fehler nach einer Minute erneut versuchen. Abgelaufene Inhalte sofort von der Ausgabe ausschließen. Nach Abschaltung laufen bestehende Einträge weiter ab. Beim ersten Abruf Fortsetzung leer lassen. Nach 100 Zeilen das Paar Zeitstempel/UUID aus Fortsetzung in das Formular kopieren und mit gleichem Zeitraum und Anlass erneut abrufen. Jede Seite erzeugt einen eigenen Zugriffsnachweis. Nach einer vollen letzten Seite kann eine leere folgen. Für eine Liveprüfung mit Tests bauen und `python3 -B scripts/check-accounts.py --social` am lokalen Bildschirm ausführen. Nach dem kontrollierten Fehler zwei erfolgreiche Prozessenden erwarten. Vor dem Einladen den Hinweis mit einem Wegwerfkonto prüfen. Ist die Unterhaltung nach Wiederverbindung leer, eine neue Nachricht testen. Keine Texte, Namen oder Zugangsdaten in Supportprotokolle übernehmen.

**JADV-87 · Lokale Reisen.** Vor der Migration alle Tabellen sichern. JADV_ACCOUNT_LEVEL bestimmt weiterhin die ursprüngliche Serverwelt. JADV_LEVEL_CAPACITY auf eine positive Höchstzahl je Karte setzen. Bei verlorener Bestätigung letzten Beleg und eindeutigen aktuellen Standort vor Eingriffen prüfen. Dauerhafte Magieränderungen sind auf das Startgebiet begrenzt. Das andere Gebiet lässt sich untersuchen. Aktive Sperren verhindern den Eintritt. Ein fehlgeschlagener Sicherungslauf verzögert das Entladen. Bei unklarer Reise warten beide Level. Nach der ersten Rückfrage folgt höchstens ein Versuch je Sekunde. Datenbankzugriff wiederherstellen und den Belegabgleich abwarten, bevor Figuren bewegt werden. Nach der Wiederanschlussfrist von 30 Sekunden neu anmelden. Für waiting und resync Client und Server gemeinsam aktualisieren. Kein Schemawechsel. Konto und aktive Figurenübersicht vor dem Kennungswechsel laden. Ein vorübergehender Lesefehler erhält das Angebot oder die Wiederaufnahme bis zur bisherigen Frist. Bewegung und Angriffe stoppen ohne Warten auf einen Wiederbelebungsbeleg. Nach fehlgeschlagenem Ausbildungsabruf bleiben weder Körper noch Kraftwert zurück. Der Eintritt lässt sich sofort wiederholen.

Im Projektstamm in einer grafischen Sitzung `./mvnw -DskipTests package` und `python3 -B scripts/check-accounts.py --travel` ausführen. Die Probe legt einen temporären H2-Speicher und ein Wegwerfprofil an und schließt den Client nach beiden Übergängen. Erwartet wird `OK: real portal in both directions and private inventory`. Bei Fehlern den laufenden Server und die lokalen Profile erhalten. Mit dem Spielbau desselben Quellstands wiederholen und den ausgegebenen Fehlerschritt prüfen. Bei einem Fehler im laufenden Spiel Quelle, erwartetes Gebiet, Uhrzeit und bestätigten Aufenthalt dokumentieren, ohne den Spielstand zu kopieren.

**JADV-134 · Leere Gebiete (A-105).** In der Konfigurationsdatei der Kontowelt JADV_IDLE_SECONDS=15 setzen und den isolierten Dienst neu starten. Zulässig sind 1 bis 86400 Sekunden. Ein Umgebungswert hat Vorrang. Den Eintrag an beiden Stellen entfernen und für die Vorgabe von 60 Sekunden neu starten. Im Serverbericht Aktivierungen, Aufenthalte, Inventare, Levelversionen, Bereiche, Timer und Abonnements vor und nach der letzten Abreise vergleichen. Vor Eingriffen Reise offen und Belege offen prüfen. Speicherung wiederherstellen und Bestätigung abwarten. Bei Zeitüberschreitung keine Freigabe erzwingen. Vor einem Befund zu gehaltenem Speicher mehrere gleiche Runden gemäß P130 vergleichen. JADV_EXPLORATION_PAGES legt die Zahl gesicherter Seiten je Aufenthalt zwischen 16 und 16384 fest (Vorgabe 128, A-106). Erkundungsseiten ist die Summe über alle Aufenthalte und reservierten Ankünfte. Einzelne Besuche können bis zur erfolgreichen Sicherung über der Grenze liegen. Das Nachladen wartet derzeit auf die Datenbank.

**JADV-153 · Ein überlastetes Level untersuchen.** Im Levelbericht Laststufe, CPU ns und Messungen zusammen lesen. Schritte ohne CPU-Uhr des Threads zählen nicht mit. Eingangsalter ns beschreibt den ältesten jetzt wartenden Auftrag. Maximum bei Schritt ns gibt das größte an einer Eingabegrenze beobachtete Alter an. Schrittdauer mit Startverzug vergleichen. Eine langsame Verbindung verwendet ihr eigenes Kontingent. Vor einer Änderung der Threadzahl Wartezeit und Aufbauzeit dieses Gastes vergleichen. Eine große Welle kann die Wartezeit trotz kurzer Berechnung erhöhen. Auch Startverzug und Pausen prüfen. Nur zwei Ansichten je Schreiber konkurrieren unmittelbar um die Sperre.

**JADV-188 · Wiederholte Positionskorrekturen prüfen.** Die Magieransicht für das betroffene Level öffnen. Ort, Bewegung und Ergebnis aus der laufenden und der vorherigen Simulationsminute vergleichen. Eine hohe Zahl bei einem einzelnen NPC zeigt wiederholte Versuche in demselben Feld. Der Entwicklungsbericht zeigt die entsprechenden Zeilen je Level ohne einzelne NPC-Kennungen. Eine fehlgeschlagene Platzierung mit der Karte und den Zugangsregeln derselben Aktivierung nachstellen.

**JADV-176 · Persönliche Tierbeute prüfen.** Bei Platzmangel in **Persönliche Abholung** denselben Stückanspruch weiterverwenden. Bei Antwortverlust den ursprünglichen Auftrag über die Belegabfrage prüfen. Ein danach verschwundener Tierkörper kann abgeholte Gegenstände weder zurücksetzen noch neue Ansprüche erzeugen. Bei einer Störung Empfang und Buchung anhand des Siegversuchs und der laufenden Figur prüfen. Persönliche Werte werden nur im eindeutig zugeordneten Spielkonto angezeigt.

**JADV-192 · Privaten Siegbeleg prüfen.** Nutze die Versuchskennung und die betroffene Figur. Der Siegbeleg hält die Empfänger des Todeszeitpunkts fest. Prüfe bei offener Reklamation den ursprünglichen Beleg, die veröffentlichte Berechtigung und die bestätigte Lage im Gebiet.

**JADV-177 · Örtliche Händlerbuchung prüfen.** Bei unterbrochener Bestätigung den ursprünglichen Beleg über **Buchung prüfen** abrufen. Ist eine neue Vorschau nötig, den konkreten örtlichen Händler erneut ansprechen. Die Anzeige zur Eignung gilt für die Figur, die das Angebot geöffnet hat.

**JADV-181 · Dialogfreigabe prüfen.** Öffne nach der bestätigten Freigabe mit einem regulären Konto ein neues Gespräch beim betroffenen Koch. Der passende Status wechselt von wartend auf wirksam. Gehaltene Angebote behalten ihre ursprüngliche Fassung. Verwende die beiden Aufenthalte aus [P183](ACCEPTANCE_de.md#p183-köche-und-questdurchlauf-prüfen).

**JADV-178 · Questentscheidung abgleichen.** Den ursprünglichen Beleg im Journal oder Gespräch abrufen. Dafür dieselbe Figur und dieselbe Entscheidungskennung verwenden. Prüfen, dass der Durchlauf einmal beendet wurde und dass Guthaben und Erfahrung dem bestätigten Ergebnis entsprechen. [P186](ACCEPTANCE_de.md#p186-questabgabe-und-abbruch-prüfen)

**JADV-191 · Angeheftetes Ziel wiederfinden.** Melde dieselbe Figur erneut an und öffne **Ansicht → Angeheftet**. Vergleiche den Zähler mit den tatsächlich abgeholten Stücken im Journal. Beim Figurenwechsel muss die alte Anheftung verschwinden. [P187](ACCEPTANCE_de.md#p187-persönliches-questbuch-und-anheftung-prüfen)

**Erste spielbare Welt prüfen.** Starte einen leeren H2-Spielstand mit der mitgelieferten Fassung. Wiederhole die Rollen-, Kontinuitäts- und Clientproben aus [P188](ACCEPTANCE_de.md#p188-erste-spielbare-welt-abnehmen). Starte die lokale native Probe über `python3 scripts/check-accounts.py --m1-native /tmp/jadv-m1-evidence`.

Die Lastgrenze betrifft neue Eintritte. Gebuchte Ankunft und Erstattung prüfen weiter Zuständigkeit und Sicherheit. Vor dem Stopp Inventar offen und das Alter des ältesten Schreibauftrags prüfen. Bei verlorener Bestätigung die Reservierung erhalten. Mit demselben Schlüssel erneut den Beleg prüfen. Vor einem Rückbau offene Aufträge abschließen. Ein Bestandskonflikt kann eine weitere synchrone Änderung vorübergehend abweisen. Nach Abschluss der ersten Buchung erneut versuchen. Todesbuchung und Nachschub erhalten nach anhaltenden Konflikten Vorrang. Ein fehlender Inventarzähler nutzt das gemeinsame Lesekontingent. Er kann zwei Sekunden auf Annahme und acht Sekunden auf sein Ergebnis warten. Auch in der Sicherungspause holt der Server ausstehende Todesbuchungen nach. Erst weiterspielen, wenn Buchung und Sicherung abgeschlossen sind.

NORMAL erlaubt vorsorgliche Geländezugriffe alle 250 ms, REDUCED alle 500 ms und ESSENTIAL nur erforderliche Zugriffe. Beim Aufholen entfällt das Vorladen. Drei aufeinanderfolgende Einsekundenfenster mit seriellem p95 über 35 ms oder wachsendem zusätzlichem Rückstand drosseln um eine Stufe. Zehn aufeinanderfolgende Fenster unter 25 ms ohne zusätzlichen Rückstand verbessern die Stufe um eins. Eine leere Sekunde unterbricht beide Folgen. Bei ESSENTIAL und vier fälligen Schritten können neue Ankünfte „Gebiet ausgelastet.“ melden. Erholung abwarten und erneut versuchen. Laufende Kämpfe, Entzug und gebuchte Aktionen behalten Vorrang. Die sofortige Pause bei zehn fälligen Schritten gilt weiterhin. Keinen ausstehenden Beleg zur Entlastung der Warteschlange verwerfen.

**JADV-135 · Takt der Level.** JADV_SIMULATION_THREADS=2 in der Konfiguration der Kontowelt setzen und neu starten. Für den seriellen Vergleich 1 verwenden, höchstens 16 (A-107). Ausgesetzt zählt verweigerte Schritte ohne Zeitfortschritt. Taktabstand, Startverzug, Schrittdauer, Bildwartezeit und Bildaufbau je Level ablesen. Die sechs Phasenmessungen mit dem Richtwert von 35 ms Arbeit und 15 ms Reserve vergleichen. Vor Kapazitätserhöhungen Eingang, Spitze und Rückstand prüfen. Höchstens zwei Schritte je 50 ms nachholen. Ab zehn fälligen Schritten pausiert das betroffene Level und lehnt neue Aktionen ab. Ein rechtzeitiger Weckruf setzt das Raster neu. Bleibt Beendet auf true, die betroffene Aktivierung isolieren, offene Belege prüfen und einen konsistenten Zustand wiederherstellen. Einen Kauf nicht unter anderer Kennung wiederholen. Der Wert max gilt seit Start der Messreihe, bei 15s für die letzten 15 Sekunden innerhalb der jüngsten 6000 Werte.

**JADV-143 · Unerwartete Überlast prüfen.** Nach erneuter Anmeldung aktuelle Kraft, Restlaufzeit der Ausrüstung und mitgeführte Stücke vergleichen. Lager und Rückkauf ausnehmen. Vor einer Regelkorrektur den Fall isoliert mit P139 nachstellen. Beim Laden bildet der Server die persönlichen Sichten neu. Dafür ist keine eigene Migration oder Reparatur nötig.

**JADV-142 · Bestand nach Verbindungsverlust prüfen.** Vor Migration 39 alle Schreiber stoppen und den Verbund sichern. Alle Schreiber gemeinsam aktualisieren. Frühere Server pflegen stock_version nicht. Zur Rückkehr vollständige Sicherung und passende Programme wiederherstellen. Keine einzelnen Marken löschen. Bei geschlossener Annahme ursprünglichen Beleg und mögliche Zustellung wie oben prüfen. Bei rückläufigen Versionen Dienst stoppen und Datenbankidentität und Sicherung vor Neustart prüfen.

Den internen Bericht vor und nach denselben Vorgängen vergleichen. Vollbestand zählt alle Aufrufe von ItemLedger.load innerhalb von Database.transaction. Handelsbestand misst persönliche Abfragen. Bestandswiederverwendung zählt geprüfte Treffer. Bestandsabgleich misst das Nachladen geänderter Bestände. Handelsdauer erfasst die Ausführung einschließlich Zahlung und sofortiger Zustellung. Zeitreihen nennen Anzahl und Millisekunden seit Start sowie für die letzten 15 Sekunden. Auf einem sonst ruhenden Dienst sollten zwei Vorschauen keine Vollabfrage auslösen. Start getrennt messen.

**JADV-141 · Zustellung wiederaufnehmen.** Vor Migration 38 Schreiber stoppen, gesamten Verbund sichern und passende Programme aufbewahren. Im Bericht unter Folgeaufträge Zahl offener Aufträge, höchstes Alter in Millisekunden und Klärung prüfen. Ungeklärt meldet eine gescheiterte Prüfung. Bei Zustellung ausstehend mit Zahlen bleibt die Warteschlange lesbar. Das Löschen einer Figur muss auf offene Zustellungen warten. db1 und Schreibrecht prüfen. Bei wachsendem Alter keine weiteren betroffenen Aufträge annehmen. Obige lesende Zuteilungsabfrage nutzen. PENDING mit übereinstimmender Wirkung wartet auf Bestätigung. Fehlt die Wirkung, kompatiblen Empfänger wiederherstellen und nächsten Durchgang abwarten. DONE verlangt passende Bedingungen und Wirkung. Bei REVIEW, widersprüchlichen Nachweisen oder fehlendem persönlichem Beleg den Vorgang isolieren und Originalnachweise in geschützter Kopie abgleichen. Kennungen, Salden, Sperren und Belege erhalten. Alter und fehlende Antwort erlauben keine Freigabe. Nach Klärung mit kompatiblem Empfänger fortfahren. Programme für Schema 37 nie auf neue Aufträge anwenden.

Bei einem Widerspruch nach bestätigter Figurenlöschung kann der Name neu vergeben sein. Persönlicher Beleg und Zuteilungszeile entfallen beim Löschen. Offene Aufträge mit berechtigtem Lesezugriff auf db1 direkt anhand der ursprünglichen UUIDs prüfen. Fehlen persönliche Nachweise ohne belegte Löschung, bleibt der Fall zu klären.

```sql
SELECT d.hero_id, d.request_id, d.state, d.at_ms,
       t.payload = d.payload AS terms_match, i.payload = d.payload AS effect_match
FROM game_world.cart_delivery d
JOIN game_world.cart_terms t USING (hero_id,request_id)
LEFT JOIN game_world.cart_received i USING (hero_id,request_id)
WHERE d.state IN ('PENDING','REVIEW')
ORDER BY d.at_ms, d.hero_id, d.request_id;
```

**JADV-136 · Offene Schreibaufträge.** Vor Migration 37 beide Schemata sichern. Aufnahme misst das Warten auf Ausführung, Ausleihe den Verbindungsbezug, Sperrzeit die erfassten Sperren innerhalb von SQL, SQL den Transaktionsinhalt einschließlich Aufbereitung, Commit den Abschluss und Rückmeldung die Übergabeverzögerung. Überlappende Messungen nicht addieren. Ältester mit Sicherungsalter vergleichen. Im Normalbetrieb gelten fünf Sekunden für Ressourcen und Wirkungen, zehn für Position und Erkundung. Bei Sicherung pausiert auf Überlast, fehlgeschlagene Aufnahme und verlorenes Schreibrecht prüfen. Speicherzugriff für einen neuen asynchronen Versuch wiederherstellen. Bei Schreibrecht verloren größer null den Schreiber isolieren und vor Neustart den gültigen Aufenthalt klären. Versetzung offen kennzeichnet ausstehende Prüfungen des Teleportprotokolls. Handel offen und Belegprüfung beobachten. Nach acht Sekunden endet das Warten des Aufrufers. Angenommene Arbeit bleibt bestehen. Speicherzugriff wiederherstellen und Belege abwarten, dann einen abgewiesenen administrativen Stopp wiederholen. Ein Stopp mit ungeklärten Vorgängen gilt als fehlgeschlagen. Den vorigen Schreiber nie auf laufenden Daten starten. Beide Schreibwege anhalten und eine passende Sicherung mit zugehöriger Serverversion wiederherstellen.

**JADV-137 · Versionswechsel.** Verbindungen auslaufen lassen, offene Belege abgleichen und Desktop und Server gemeinsam umstellen. Neue Sitzungen mit neuer Begrüßung beginnen. Zum Rückwechsel dieselben Schritte mit dem vorherigen Paar wiederholen. Am Proxy 4160 Byte zum Server und 256 KiB zum Client erlauben. Bei wiederholtem Bildverlust Entzüge, Neuaufbauten, Wartezeit am Sender und belegte Bytes mit A-109 vergleichen. Belegkennungen erhalten. Keine Käufe zur Verbindungsprüfung wiederholen.

**JADV-88 · Stopp prüfen.** Im Testkonto W halten, Fenster wechseln und zurückkehren. Standort prüfen und vor einem neuen Auftrag die Bestätigung abwarten. Bei Ablehnung des Stopps schließt die Verbindung. Serversitzung prüfen und vor weiteren Aktionen wiederanschließen. Beim Wiedereintritt den lokalen Schutzschalter dieser Figur prüfen. [Werkzeuganordnungen](#start) separat sichern.

### Kampf und Gegner

**JADV-89 · Waffenintervall.** Vor einem erneuten Wechsel Phase und letzte bestätigte Ausrüstungsversion prüfen. Bei unterbrochener Speicherung endet der anstehende Wechsel ohne Übernahme. Im Stand fallen keine Kosten an.

**JADV-90 · Fähigkeitsquellen.** Vor der Migration die Datenbank sichern. Beide Fähigkeitstabellen mit der Figur wiederherstellen. Eine abgebrochene Vorbereitung gibt die Reservierung frei. Bei verlorener Antwort den Beleg mit demselben Auftrag und derselben Auswahl prüfen. Die Echtzeitfrist vor der Bewertung einer ausbleibenden Aktion kontrollieren.

**JADV-91 · Schadensanteile.** Bei abweichendem Wert serverseitige Wurffolge und Ausrüstung festhalten. Persönliche Rechnung getrennt von der endgültigen Lebensänderung prüfen. Vollständige Immunität kann null ergeben. Ungültige Eingaben auf einer Testkarte nachstellen.

**JADV-92 · Gleichzeitige Heilung.** Angebote, Zurechnung und Schildstände desselben Schritts vergleichen. Absorption zählt für ihren Urheber. Für Bedrohung die wirksame Heilung verwenden. Bei einer Übernahme beide Empfänger prüfen.

**JADV-93 · Zauberauslösung.** Erlernte Quelle und Echtzeitfrist prüfen, danach Bewegung während der Vorbereitung, Schweigen und Wirkungslinie. Der sichtbare Einschlag braucht keine weitere Nachricht. Vorübergehende Begleiter aus dem dauerhaften Figurenstand heraushalten.

**JADV-94 · Kampfbeteiligung.** Bei abgewiesenem Übergang den Ausgang, eine aktive Sperre und das Ziel prüfen. Gewöhnliche Ausgänge bleiben im Kampf benutzbar. Die zehn Sekunden Wartezeit gelten für die Abmeldung. Der besondere Rückteleport nach Gruppenaustritt verlangt das Ende des Kampfstatus. Verbindungsverlust beendet freiwillige Bewegung. Nach den 30 Sekunden zur Wiederaufnahme bleibt die kämpfende Figur bis zum Ende des Nachlaufs oder bis zum Tod erhalten. Eine neue Anmeldung darf übernehmen. Bei gesperrtem Platz die ursprüngliche Leitung prüfen.

**JADV-95 · NPC und Bedrohung.** Bei Verfolgung aktive Beteiligte und Ausgangspunkt prüfen. Anonyme Geräusche und gewöhnliche Passanten hinterlassen keine Historie. Der NPC führt keine dauerhafte Spielerakte. Frühere Gegner begründen keinen Belohnungsanspruch.

**JADV-96 · Bossversuche.** Vor dem Laden des Grenzlands JADV_FRONTIER_BOSS=true setzen, um alle einzubeziehen. Standardmäßig bleibt die Begegnung offen. Eine gesperrte Instanz verweigert normalen Eintritt, Reise und Verlassen. Nach Ablauf der Wiederaufnahme die authentifizierte Übernahme verwenden. Ein berechtigter Administrator kann im Sitzungsdienst den genauen Versuch abbrechen. Für diesen internen Eingriff gibt es keinen Webknopf. Ein Neustart verwirft unvollendete Versuche.

**JADV-97 · Kampfanzeige.** Bei verschwundenem Ziel zuerst die Sichtbarkeit prüfen. Eine Geste allein bestätigt keinen Schaden. Bei zwei geschlossenen Werkzeugen ruhen diese Abfragen, sofern Platz 5 frei ist. Bei gesperrtem Rang die ursprüngliche Quelle, Abklingzeit und Reservierung prüfen. Eine Anwendung nie automatisch wiederholen. Im persönlichen Protokoll öffentliche Gesten von bestätigten Treffern unterscheiden. Mit der Spielansicht endet der lokale Verlauf. Nach Antwortverlust sind je Wiederanschluss bis zu fünf reine Belegabfragen auch bei geschlossenen Reitern möglich. Ein fehlender Beleg lässt den Ausgang offen. Vor einem neuen Versuch Vorräte und persönliche Ereignisse prüfen.

### Wiederbelebung und Vergütung

**Etappenansprüche nach einem Ausfall.** Stelle die vollständige Spielweltdatenbank wieder her. Sie enthält Etappenbelege, offene Stücke, Abholquittungen und die gespielte Zeit je Figur. Nach dem Neustart kann die berechtigte Figur ihren offenen Anspruch auch außerhalb der Ursprungsinstanz einlösen. Der Server rechnet keine Ausfallzeit hinzu.

**JADV-98 · Tod und Wiederkehr.** Im gesperrten Versuch ist nur interne Kampfrettung verfügbar. Bei Antwortverlust Lebensstand prüfen und dieselbe Wahl wiederholen. Gewöhnliche Rückkehr schützt drei Sekunden bis zur eigenen feindlichen Handlung und senkt ausgehenden Schaden und Heilung 60 Sekunden lang um 20 %. Auch ohne Instanzsperre den Startpunkt erst nach Ende der persönlichen Kampfbindung anbieten.

**JADV-99 · Beiträge und Beuterecht.** Weitere berechtigte Gruppen können bis einschließlich Schritt 19 des Kampfes Beuterecht erwerben. Ab Schritt 20 benötigen sie dafür JADV_OPEN_DRAGON_LOOT=true. Zutrittssperren der Instanz bleiben wirksam. Standardmäßig aus. Der Schmied kehrt nach 30 Sekunden zurück, der Drache nach 180 Sekunden bei freiem Platz. Nach Neustart gibt es für unvollendete Versuche keine Belohnung. Bei fehlenden Auszahlungen zuerst den Siegbeleg prüfen. Endgültig gelöschte Figuren haben keinen neuen Anteil. Ihre Geldbeutel nie manuell neu anlegen. Wirksame Provokation ist ein feindlicher Beitrag und kann wie Schaden das einsekündige Zeitfenster eröffnen. Erfolglose Versuche zählen nicht.

**JADV-100 · Persönlicher Aufstieg.** Vor Wiederholung Figur und Ursache prüfen. Tabellenversion und Eingabe beibehalten. Bei höherer Grenze Fähigkeitspunkte erhalten und nur die restliche Erfahrung für normale Aufstiege verwenden. Fähigkeitspunkte sind vorerst nicht ausgebbar.

**JADV-101 · Qualität und Verzicht.** Für jede Klasse positive Abdeckung erhalten. Eine fehlende goldene Magiervariante sperrt die Tabelle. Gewöhnlich gelten 20/30/10/4/0,9/0,1 Prozent. Mit 35 Prozent fällt keine Ausrüstung an. Beim Abschlussboss gelten 0/0/50/35/14/1 Prozent. Nullgewicht erhält keinen Bonus.

**JADV-102 · Sieg und Abholung.** Nach Unterbrechung ursprünglichen Versuch und persönliche Historie prüfen. Nie neu würfeln oder einen fehlenden Hinweis als neue Belohnung buchen. Das Fenster zeigt die letzten 30 Entscheidungen und bis zu 100 offene Positionen. Bei vollem Rucksack bleibt die Auswahl erhalten. Ein fehlender Hinweis rechtfertigt keine manuelle Gutschrift. Vor Eingriffen Beleg und Saldo vergleichen. Bei unbestätigter Abholung aktuelles Guthaben und ursprünglichen Beleg prüfen. Ein fehlender Beleg lässt den Ausgang offen. Belege nie zwischen Figuren übertragen. Beim Austritt verfällt die lokale Kopie. Die Besitzbuchung bleibt im Bestandsnachweis erhalten.

### Charakterentwicklung

**JADV-103 · Klassenwahl und Wachstum.** Bei Antwortverlust zuerst Liste, Klasse und persönliche Ansprüche prüfen. Für einen Richtungswechsel keinen Klasseneintrag löschen. Editorrecht separat verwalten. Fehlt die Bestätigung eines Punkts oder Richtungswechsels, öffne **Entwicklung** erneut und vergleiche aktuellen Wert und Richtung vor weiterer Bestätigung. Der Client sendet jeden Punkt- oder Richtungsauftrag einmal. Eine unlesbare Antwort bestätigt ihn nicht. Bei fehlgeschlagener Vorschau entfallen ihre Bestätigungsaktionen.

**JADV-104 · Krieger im Kampf.** Bei fehlendem Angriff Deckung, Waffe, persönliches Ziel, Schutzbereich und Frist prüfen. Bewachen pausiert außerhalb von zehn Metern. Abfangen bis 15 Meter aktivieren. Während der folgenden acht Sekunden ruht der Schutz außerhalb von zehn Metern. Tod und Austritt lösen temporäre Verbindungen. Jede Waffe mit eigenem Typ und Attributbonus würfeln. Nur den Nebenhandanteil einmal halbieren.

**JADV-105 · Schulen des Magiers.** Bei Ablehnung genauen Rang, Schule, eigenes Ziel und Manareservierung prüfen. Abbruch vor Auslösung kostet nichts. Schulsperre und Immunität unterscheiden. Ein fehlender Geist kann Tod, Ablauf oder Austritt bedeuten.

**JADV-106 · Priester und Rückruf.** Reguläre Priesterangebote geben 30 Prozent Leben und Ausdauer und 20 Prozent Mana mit 60 Sekunden Schwäche. Der Priesterrückruf RECALL gibt je 20 Prozent mit 30 Sekunden Schwäche. Der separate Weg COMBAT stellt 20 Prozent Leben und Ausdauer sowie 10 Prozent Mana wieder her. Fehlgeschlagene Speicherung, Ablauf und Ablehnung verbrauchen kein Gruppenkontingent. Eine angenommene Rückkehr nicht mit anderem Angebot wiederholen. Wirksame Unterstützung beim offenen Drachenversuch berechtigt den Helfer zum Kampfrückruf. Zuschauer bleiben ausgeschlossen.

**JADV-107 · Schurke und Munition.** Eine Dosis liefert 20 Ladungen für höchstens 30 Minuten. Nach Neustart die ursprüngliche Waffenkennung prüfen. Ein Schreibfehler bei Munition verhindert den Abschuss. Dieselbe Aktion mit derselben Auftragskennung wiederholen.

**JADV-108 · Paladin und Auren.** Ein Bund gilt acht Sekunden zu 30 Prozent. Das Gelöbnis erhöht innerhalb dieser Frist auf 45 Prozent. Bei ausbleibendem Schildverbrauch konkurrierendes Abfangen prüfen. Segen gelten fünf echte Minuten über einen Speicherpunkt hinweg.

**JADV-109 · Klassenvergleich.** Wiederholte relative Zielabweichungen über zehn Prozent prüfen. Lebensdefizit, verfügbare Zauber, Aktionswahl und Vorräte vor einer Anpassung untersuchen. Testausbildung bleibt isoliert. Keine automatische Änderung der Regeln.

### Wirtschaft und Handwerk

**JADV-110 · Preise und Geldbörse.** 100 Kupfer ergeben ein Silber und 100 Silber ein Gold. Ein unzulässiger Kontostand bricht die Buchung ab. Vor Wiederholung Guthaben neu lesen. Keine Schemaänderung.

**JADV-111 · Warenkorb beim Händler.** Schema 26 ergänzt merchant_stock. Vor Aktualisierung gesamte Datenbank sichern. Ein gemeinsames Schwert und fünf Pfeile werden bis zur Höchstmenge um eins pro Minute ergänzt. Händlergeld ist unbegrenzt. Fehlende Bestätigung mit demselben Schlüssel nachprüfen. Für Rückkehr passende Sicherung einspielen. Vor einem weiteren Warenkorb bei der ursprünglichen Figur **Buchung prüfen** verwenden. Vor der Prüfung von Bestand oder Guthaben den Abschluss der Buchung abwarten.

**JADV-112 · Persönlicher Rückkauf.** Schema 27 ergänzt buyback. Bestand und Ansprüche gemeinsam sichern. Ein Neustart verlängert die 60 echten Minuten nicht. Bei fehlenden Angeboten dauerhafte Händlerkennung und Verkäufer prüfen. Beim örtlichen Händler den Rückkaufanspruch über ursprünglichen Verkaufsbeleg, stabilen Händler und verkaufende Figur nachvollziehen. Vor einer Preisanpassung die Zeitgrenze mit [P184](ACCEPTANCE_de.md#p184-dauerhaften-rückkauf-prüfen) wiederholen.

**JADV-113 · Direkter Spielertausch.** Anschauen verlängert die Inaktivitätsfrist von 60 Sekunden nicht. Trennung, Abgang oder Kampf verwirft den laufenden Vorschlag. Nach Wiederverbindung Spielertausch für den letzten Beleg öffnen. Hält der Client noch die ursprüngliche Kennung, fragt **Tauschbeleg prüfen** genau diese Vereinbarung ab. Pending bedeutet, dass die Vereinbarung noch läuft. Absent liefert keinen Zahlungsbeleg für diese Kennung. Bei unklarem Ergebnis beide persönlichen Guthaben und Stück-IDs abgleichen.

**JADV-114 · Ausbildung und Sammeln.** Schema 28 ergänzt occupation und veröffentlicht fehlende Kontomaterialien. Vor Migration gesamte Datenbank sichern. Nach Neustart gespeichertes Buch nutzen und abgebrochene Vorbereitung neu beginnen.

**JADV-115 · Arbeit an der Schmiede.** Nach Zeitüberschreitung letzten Beleg an der Schmiede laden. Unbestätigte Reservierungen verfallen nach zwei Sekunden Vorbereitung und dreißig Sekunden Nachfrist oder bei Abgang. Ein bezahlter Beleg gibt auch nach verlorener Commit-Antwort nur die zugehörige Einheit oder Sammelarbeit frei. Ein fehlender Beleg lässt die Vorbereitung bestehen.

In **Ansicht → Werkstatt** zeigt **Abschluss prüfen** auch nach einer automatischen Wiederverbindung den ursprünglichen Auftrag der Figur. Nach abgelehntem Abbruch läuft die angezeigte Vorbereitung weiter. Bei unbestätigtem Ausgang zuerst den Beleg abfragen. Die beiden Listen im Werkstattmenü zeigen zuletzt gebuchte Berufsschritte und Schmiedeeinheiten. Sie liegen im Kontospeicher und bleiben beim Austausch des Clients erhalten.

**JADV-116 · Durchgängigkeit beim Besitzerwechsel.** Salden, gemeinsamen Bestand und persönlichen Rückkauf getrennt abgleichen. Nach Antwortverlust vor neuem Auftrag den ursprünglichen Beleg prüfen. Beide Besitzer und betroffene UUID zur Untersuchung erhalten.

### Ruf und Aufträge

**JADV-117 · Gerichteter Dienstzugang.** Schema 29 ergänzt allegiance und reputation. Beide zusammen sichern. Bei Preis- oder Beziehungswechsel erneut bestätigen. Nach Antwortverlust ursprünglichen Anlass verwenden.

**JADV-118 · Persönliche Questchronik.** Schema 30 umfasst story, quest und quest_event. Auch nach neuer Freigabe alle Versionen sichern. Bei Wiederherstellung die Originalfassung verwenden.

**JADV-119 · Gespräche mit dem Bauern.** Schema 31 ergänzt Antwortbelege. Mit dem Questverlauf sichern. Ein Neustart verwirft flüchtige Menüs. Für den aktuellen Schritt Gespräch neu öffnen.

**JADV-120 · Gemeinsame Entdeckungen.** Ereignisbelege mit Durchläufen wiederherstellen. Frühere Empfänger nie aus einer neu gebildeten Gruppe ableiten. Die zweite Bauernfassung ergänzt vor der persönlichen Wahl einen Hinweis.

**JADV-121 · Tägliche Lieferungen.** Schema 32 indiziert Fristen und ergänzt Brief und Eichel. Abholungen, ursprüngliche Durchlaufkennungen und Bestandsbelege gemeinsam wiederherstellen. Vor Fristentscheidung wirksame Übergabezeit prüfen.

**JADV-122 · Örtliche Wiedergutmachung.** Schema 33 speichert incident und reparation. Ursprüngliche UTC-Fristen wiederherstellen. Ablauf entfernt nur die vorübergehende Einschränkung. Bei weiterer Dienstverweigerung verbliebenen Ruf prüfen. Erst der bezeugte Angriff zählt als Vorfall dieser Figur in diesem Versuch. Frühere Heilung oder unbemerkter Schaden verhindern die Identifikation nicht. Eine erkannte wirksame Provokation zählt auch ohne Verletzung. Bei einem tödlichen ersten Treffer kann ein lebender Zeuge den Täter identifizieren. Persönliche Meldungen verlangen Identität, auch wenn für den Kampf das Aussehen genügt. Nach Speicherfehlern erneut versuchen. Einen wartenden Vorfall erst verwerfen, wenn die Datenbank die Löschung der Figur bestätigt.

**JADV-123 · Persönliches Questbuch.** Bei Fehler Kontakt, Frist, Herkunft der Stücke und Saldo prüfen. Vor Wiederholung persönliche Kapitel neu laden. Entfernen einer Markierung verändert keinen Durchlauf. Eine Seite der Chronik enthält bis zu 20 abgeschlossene Kapitel. Blättern erhält offene Aufgaben und Belege.

Im Projektstamm in einer grafischen Sitzung `./mvnw -DskipTests package` und danach `python3 -B scripts/check-accounts.py --story` ausführen. Die Probe startet zwei Wegwerfprofile und einen H2-Server. Für die Speicherprüfung `scripts/check-database --stories` mit temporärem PostgreSQL und Wegwerf-H2 verwenden. Bei strittigen Aktionen den Originalbeleg für dieselbe Figur prüfen. Nach Verbindungsverlust auf **Beleg prüfen** warten und den früheren Auftrag zur Klärung nicht erneut absenden. Standort, Gespräche und Ruf anderer Figuren aus Supportaufzeichnungen heraushalten.

**JADV-124 · Erlernen einer Spezialisierung.** Nach Neustart erlernte Richtungen und gespeicherte Sätze getrennt prüfen. Fehlversuch oder fehlendes Stück darf keine Ausbildung entfernen. Außerhalb des Kampfes beim Ausbilder neu beginnen.

### Inhaltsbearbeitung

**JADV-125 · Definitionen bearbeiten.** Magierflag nur vorgesehenen Autoren geben. Passwort, Adminrolle oder Spielfigur der Klasse Magier allein laden keine privilegierten Daten. Ausschalten verwirft den flüchtigen Entwurf. Das Magierkonto muss für **Inhalte** im Startgebiet sein. Beim Entzug der Freigabe schließt das Fenster und der Server löscht den vorläufigen Entwurf dieses Autors.

**JADV-126 · Verbundene Regelformulare.** Vor Veröffentlichung alle blockierenden Verweise korrigieren. Balance getrennt von Struktur prüfen. Auch ein gültiger Entwurf braucht eine eigene Freigabe. Wähle nach einer verbundenen Änderung **Verbund prüfen** und kontrolliere die Rückmeldung zum betroffenen Feld.

**JADV-127 · Isolierte Vorschau und Austausch.** Lokale Datei privat halten. Die Quellenangabe bezeichnet ein unterstütztes Format und belegt keine Urheberschaft. Externe Entwürfe und Rechte gesondert prüfen. Vor neuem Export vorhandene Kopien verschieben. Die Austauschdatei im Kontoprofil heißt `jme/spielinhalt.json`. Der Export legt ausschließlich eine neue Datei an. Die Vorschau verwendet künstliche UTC-Millisekunden, einen Seed und drei fiktive Besucher.

**JADV-128 · Gemeinsame Aktivierung und Rücknahme.** release_history mit story und quest sichern. Bei Konflikten lokale Kopie behalten, aktuellen Stand laden und erneut prüfen. Revision 0 bezeichnet das eingebaute Szenario. Wähle **Revision als Entwurf laden**, prüfe das Ergebnis und bestätige **Aktivieren** für die angezeigte Basis. Kontrolliere die bestätigte Revision vor weiteren Änderungen.

### Vorhandene Präsentationsdaten auswerten

Für einen gesondert freigegebenen Gerätevergleich pro Rechner, Figurenzahl, Modus und Wiederholung einen eigenen Mitschnitt und ein eigenes Geräteprotokoll führen. Nutze dieselbe Ausgangsszene und dieselbe Kamerafahrt. Erfasse nach 30 Sekunden Aufwärmen drei Durchgänge zu 120 Sekunden mit festen ausgewogenen Profilen und drei mit Automatik und denselben Obergrenzen. Auflösung in physischen Pixeln 1920 × 1080, mindestens 60 Hz tatsächliche Bildwiederholung und 60 FPS Begrenzung einstellen. Abweichende Aufbauten gesondert ausweisen. Trenne Referenzzustände und den späteren Vergleich mit einem echten Server.

1. Fülle die [Gerätevorlage](examples/presentation-device-template.json) mit Betriebssystem, CPU, GPU, RAM, Treiber, Grafikpfad, Version, Build, Profilgrenzen, Monitor, tatsächlicher Frequenz und VSync aus. Ergänze Mitschnittwerkzeug, Quelle der Präsentationsuhr, Revision der Referenzszene und die Durchgangsnummer 1–3. Verwende den Modus `fixed-balanced` oder `automatic-balanced`. Bei `live-server` ergänze `server_location`, `server_revision` und `network_conditions`. Setze `complete_capture` nur nach Prüfung aller Präsentationsereignisse auf `true`.
2. Weise jeden Zeitpunkt in der CSV der realen Bildschirmausgabe zu, sofern das Werkzeug sie belegen kann. Zeitstempel sind ganze Nanosekunden relativ zum Szenenstart nach dem Aufwärmen. Verwende die Spalten `timestamp_ns,source,event,focused,visible,uncovered,change`. `source` bleibt pro Datei gleich. `presentation` mit `presented` bedeutet nachgewiesene Ausgabe. `render-callback` mit `callback` hält nur einen Render-Rückruf fest. `synthetic` kennzeichnet alle Testdaten. Verwende `missing` für eine bekannte Datenlücke und `window` für eine Fensterbeobachtung. Die drei Zustände enthalten `yes`, `no` oder `unknown`. `change` kann den Grund eines Stufenwechsels festhalten.
3. Führe für bereits vorhandene Daten vom Projektstamm `python3 -B scripts/presentation_review.py capture.csv --device device.json` aus. Ein leeres oder unvollständiges Intervall bleibt unbekannt. Die Auswertung weist ungeeignete und lückenhafte Mitschnitte aus. Sie überbrückt weder Fokusverlust noch Verdeckung noch eine bekannte Lücke zwischen Präsentationen. Abschnittswerte umfassen nur vollständige Intervalle innerhalb von 0–40, 40–80 und 80–120 Sekunden.
4. Vergleiche je Durchgang arithmetisch nachvollziehbare mittlere FPS aus Intervallzahl und Dauer, minimale und maximale FPS mit den zugehörigen Intervallen, p95, Abschnitte unter 60 FPS und den Anteil über 33,3 ms. Der Bericht hält die Intervalle genau bei 33,3 ms getrennt. Ordne Auffälligkeiten und Wechsel den Abschnitten zu. Vergleiche feste und automatische Durchgänge nur bei übereinstimmenden Geräte- und Szenendaten. Bei 10 und 50 Figuren sind 60 FPS und höchstens 1 % lange Intervalle Wunschwerte. 100 Figuren dienen der Diagnose.

### Referenzspiel und Prüfungen

**JADV-129 · Das Abenteuer auf der Drachenwiese.** Standardwiese für den Weg nutzen. JADV_OPEN_DRAGON_LOOT nur für die offene Variante einschalten und JADV_FRONTIER_BOSS im Grenzland für einen gesonderten gesperrten Versuch. Lastdaten in getrennten Datenbanken halten.

**JADV-130 · Nachvollziehbare Gegenbuchungen.** JADV_DIAGNOSTIC_DAYS und JADV_OPERATION_DAYS auf 1 bis 3650 setzen. Die stündliche Bereinigung erhält die dauerhafte Gegenbuchung. Unter Belege und Korrekturen Figuren-UUID, Sieg-UUID und Anlass eingeben. Bestätigung für die Vorschau leer lassen und mit deren Kennung erneut senden. Gesperrte Besitzfälle manuell untersuchen. Chat gesondert mit Anlass und höchstens 24 Stunden in UTC-Millisekunden abfragen. Keine Zugangsdaten oder Chattexte als Grund eintragen.

**JADV-131 · Kontrollierter Stopp und Wiederanlauf.** Ab Schema 41 den gemeinsamen Satz gemäß JADV-156 erstellen und prüfen. Bei Fehler Dienst abschirmen und die Ursache beheben. Passenden Server, freigegebene Ressourcen und Originalnachweise erhalten. An getrenntem Ort wiederherstellen, Versionen, Guthaben, offene Stücke, Positionen und Restfristen prüfen. Fehlerhafte Migrationskopie zur Diagnose erhalten. Beim Start niemals Original ersetzen.

**JADV-132 · Lasttests ausgesetzt.** Frühere Ergebnisse getrennt erhalten. Der frühere grafische Treiber fehlt. Folgende Parameter nur zur Wiederherstellung der Szenarien nutzen.

Für den Regelbetrieb `--players 10` und für den erhöhten Betrieb `--players 50` wählen. Für beide gelten dieselben Servergrenzen. `--players 100` prüft wie in den folgenden Belastungsbeispielen Stabilität und Datenintegrität. Auch bei guten Zeiten Abbrüche festhalten und bestätigte Aktionen nach erneutem Eintritt prüfen. Die unabhängige Vordergrundmessung mit ihren Grafikzielwerten nach [P128](ACCEPTANCE_de.md#p128-lastmessung-im-rollenspiel) ausweisen.

Für den Abrufvergleich `--pull` ergänzen. Ohne diese Option verwendet `--rpg-load` den selbstständigen Versand. Dann beziehen sich `checks/s` und `observations` auf lokale Prüfungen der verfügbaren Ansicht. Auch ein vollständiges Raster bedeutet keine zwanzig Lieferungen je Sekunde. Unter `flow` tatsächliche Anfragen, übernommene Ansichten, Bytes, Aktionsdauer ab Versand und Solltermin und Alter seit lokalem Aufbau prüfen. Beide Verfahren erfassen das Alter vor jeder Beobachtung. Es kann auch bei unveränderter Welt steigen. `--delay` getrennt ausführen. Den letzten Treiber um 350 ms verzögern und im Sendebetrieb zusätzlich seinen ersten Empfang einer Änderung 350 ms anhalten. readerNs mit credits und unacknowledged in Byte vergleichen. visibleMoveNs misst zwei Eingaben vor dem Lastfenster vom Absenden bis zum ersten sichtbaren Zeichendurchlauf nach passender Bestätigung. Desktopmessung getrennt von simulierten Clients auswerten.

Für eine kurze Gegenprobe an einen der beiden Aufrufe `--smoke --seconds 30 --delay` anhängen. Zehn Teilnehmer und Minderlast bei Guest9 erwarten. Ohne `--delay`, dann mit `--stagger` wiederholen. Für fünf Minuten `--seconds 300` verwenden. Die längeren Proben verlängern Bewegung, periodische Effekte, Magier- und Gruppenabfragen. Kauf, Konkurrenz, Questfolge und Wiederaufnahme bleiben einmalig. Die Ergebnisse für 15 Sekunden getrennt halten. Bei Treiberfehlern das Fenster verwerfen und mit frischem Profil neu starten. Mit PostgreSQL-17-Werkzeugen im PATH separat `scripts/check-database --roles` ausführen. Jede Anmeldung muss die eigene Datenbank erreichen und an der anderen scheitern. Die Probe prüft nur Datenbankrechte.

Die Einrichtungsrolle richtet die leeren Testziele ein. Der Spielbetrieb verwendet je Datenbank eine eingeschränkte Rolle. Bei split zusätzlich zwei ausdrücklich verweigerte Fremdzugriffe unter `roles` erwarten. Die Anfangs- und Schlusszähler je Dienst anhand von `counter interval seconds` vergleichen. Der Gesamtdurchsatz je Spieler addiert die Raten beider Dienste und teilt die Summe durch alle Teilnehmer. Lokale Level tragen getrennte Kandidatenzahlen bei. Die JVM zählt Sichtstrahlen gemeinsam. Beim Abbau `teardown` nach dem Verbindungsende prüfen, bevor die Server stoppen.

**JADV-133 · Lokale Gesamtabnahme offen.** Temporäre Speicher und Profile verwenden. Lokales Spiel, Kontoabenteuer, Server, Web und Offline-Editor getrennt prüfen.

### Server betreiben

**Serverbetrieb.** Nach Kontoanlage oder Zurücksetzen des Passworts das Einmalpasswort aus der Textantwort übernehmen und die Verwaltung erneut öffnen. Der Server sperrt alte Zugänge sofort und wiederholt ausstehende Sicherungen. Für eine ausstehende Sicherung das Passwort kein zweites Mal zurücksetzen. Nach dem Wechsel eines Einmalpassworts als Administrator die Benutzerverwaltung öffnen. Für eine Momentaufnahme neu laden. Verbindungen zählt offene Konto-WebSockets einschließlich Anmeldung, Spieler die aktiven Figuren, Pausiert die Figuren in der Rückkehrfrist, Magier die eingeschalteten Magiermodi. Instanzen zählt geladene Level mit je einer Instanz. Welt nennt das Startlevel der Installation. Bereiche summiert geladene Grundseiten aller Level und zählt jede zusammenhängende Karte einmal. Anfragen und Bytes erfassen binäre Anfrage-Antwort-Paare ohne Transportkopf. Heapbytes zeigt belegten JVM-Heap und Limit dessen Höchstwert. Schritte umfasst Sperrwartezeit, Fristprüfung, Simulation und Sicherung. Abstand misst das Intervall zwischen zwei Starts. Transaktionen schließt Verbindungsaufbau und Abschluss oder Rücknahme ein. Fehler zählt auch abgewiesene Transaktionen. Summen und Überschreitungen von 50 ms gelten seit dem Start. Die Perzentile in Millisekunden berücksichtigen je Reihe bis zu 6000 jüngste Messungen. Null ohne Messungen ist unbekannt. Im CLUSTER-Betrieb zählt Instanzen in der Webansicht nur den öffentlichen Dienst. Die Speicherprüfung mit `--check-ready` gilt ebenfalls nur für dessen primäre Zuordnung. Für jede Zusatzsimulation zone_registry.zone prüfen. Eigene Aktivierung, gemeinsame Start-ID, nur SIMULATION, Kapazität null und regelmäßige Meldungen erwarten. Bei Ausfall nach „Zusatzinstanz angehalten“ oder „Zusatzinstanz nicht verfügbar“ suchen. Unabhängige Routen bleiben nutzbar. Der Verlust des öffentlichen Speichers stoppt alle Dienste dieses Prozesses. Bei unvollständigem Stopp letzte Meldung und Frist in jedem Speicher prüfen. Gewählte Datenbank wiederherstellen, Fristen abwarten, zugeordneten Prozess neu starten und neue Besitznummer prüfen. Vor einem Umzug erneut kontrolliert beenden.

**Anmeldelast.** Anmeldungen zeigt die belegten Prüfplätze, Maximum die Grenze vier und Wartende die geschätzte Warteschlangenlänge. Browser und Spiel teilen diese Plätze über alle Konten. Der Dienst nimmt zugleich bis zu 128 Versuche einschließlich der laufenden Prüfungen an. Weitere Anfragen weist er sofort ab. In der Warteschlange stehen bis zu fünf Sekunden für einen Platz zur Verfügung. Der Browser kann HTTP 503 und das Spiel „Dienst nicht verfügbar“ melden. Vor einem neuen Versuch kurz warten. Bei Wiederholung CPU-Last, wartende Anmeldungen, Poolbelegung und Schrittdauer vergleichen. Mehr JDBC-Verbindungen erhöhen die Zahl der Prüfplätze nicht.

Bei Problemen mit der Desktopanmeldung nur Schritt und Fehlerkategorie festhalten. Den Spielzugang unabhängig vom Webport prüfen. Vor der Prüfung der Poolzähler WebSocket-Adresse und Zertifikat kontrollieren. Private Namen, Formulareingaben und Zugangsdaten aus Supportprotokollen heraushalten.

Für eine Sicherung ab Schema 41 die Wartung gemäß JADV-156 bestätigen. Der Dienst stoppt zum Termin selbst. Nur für einen einfachen manuellen Stopp ohne Wartungsplan „Speichern und Server beenden“ verwenden. Bei Speicherfehlern Datenbankzugriff, freien Platz und Protokoll prüfen und die Bestätigung abwarten. Nach dem Neustart neu anmelden.

Die 15s-Zeilen filtern dieselben begrenzten Messreihen nach Abschlusszeit. Wege umfasst die Planung einschließlich direkter Routen. Kandidaten zählt Eingaben in persönliche Ansichten samt Ausrüstung. Sichtbar zählt Figuren und dargestellte Bodenobjekte. Sichtlinien umfasst tatsächliche Strahlprüfungen einschließlich Gelände. NPC und Stücke beschreiben die geladene Instanz. Gesamtbestand zählt alle Stücke im gemeinsamen Bestand einschließlich der Inventare abgemeldeter Figuren. Bei ungeladenem oder ungewissem Stand erscheint -1. Der Bericht lädt den Bestand nicht nach. Vor dem ersten Eintritt kann der Bestand noch ungeladen sein. Für Intervallsummen zwei Ablesungen voneinander abziehen. Der lokale Lasttest nutzt einen sichtbaren Client und simulierte Gegenstellen. Vor Kapazitätserhöhungen auf der vorgesehenen Hardware wiederholen.

**Wiederherstellung üben.** Ab Schema 41 das Verfahren unter JADV-156 und P153 verwenden. Die folgenden drei Schritte gelten nur für die ältere Einzelinstallation mit passendem Paket. Dienst stoppen und Prozessende abwarten. Original und datierte Sicherung getrennt behalten. Zugriff auf alle Kopien einschließlich Passwortprüfwerten, persönlicher Erkundung, Eingriffsprotokollen und hochgeladenen Inhalten beschränken. Serverstand, Weltkennung, Schemastand und Sicherungszeit notieren. Auf einem privaten Rechner mit lokalen Schnittstellen und freien Ports arbeiten.

Für die Wiederherstellungsübung eine saubere Shell verwenden. Geerbte Dienst-, Datenbank-, HTTP- und PostgreSQL-Einstellungen einschließlich `PGHOSTADDR`, `PGSERVICE` und `PGSERVICEFILE` entfernen. Für den Testserver ausschließlich das isolierte Ziel einrichten. `QUARKUS_HTTP_HOST` und `JADV_WEB_HOST` auf `127.0.0.1` setzen und `QUARKUS_HTTP_PORT` und `JADV_WEB_PORT` zwei verschiedene freie Ports zuweisen. Vor der Anmeldung Ziel, Ports und Bindung an Loopback prüfen. Bei Verweisen auf die Quelle abbrechen.

1. Für H2 die geschlossene .mv.db an einen freien Pfad kopieren. `JADV_DB_PROFILE=h2` exportieren und JADV_DB_PATH auf den neuen Basisnamen ohne Endung setzen. Bei PostgreSQL die Kennungen von Quellcluster und isoliertem Ziel gegen Sicherungsprotokoll und Zielplanung prüfen. Rechner und Ports prüfen. SOURCE_DB auf den reinen Datenbanknamen aus dem Sicherungsprotokoll setzen. Vor der Sicherung Cluster, Datenbank und Eigentümer prüfen. Bei jeder Abweichung abbrechen. Keine Verbindungszeichenfolge übergeben. Vor der Sicherung `umask 077` setzen. Ein neues Verzeichnis nur für das Betriebskonto anlegen (Modus 700) und dorthin wechseln. Bei vorhandener backup.dump abbrechen. Mit `pg_dump -h "$SOURCE_HOST" -p "$SOURCE_PORT" -U "$SOURCE_USER" -Fc -f backup.dump --dbname="${SOURCE_DB:?}"` sichern. Bei einem Fehler oder einer leeren neuen Datei abbrechen. Für die Übung eine isolierte Anwendungsrolle `RESTORE_USER` ohne `CREATEDB` oder Superuser-Rechte verwenden. Die getrennte Rolle `PROVISION_USER` muss Datenbanken anlegen und der Anwendungsrolle als Eigentümerin zuweisen dürfen. Erst nach erfolgreicher Sicherung mit `createdb -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$PROVISION_USER" --owner="$RESTORE_USER" jadv_copy` eine neue Datenbank anlegen. Nur nach erfolgreicher Neuanlage `pg_restore -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$RESTORE_USER" --exit-on-error --single-transaction --no-owner --no-acl -d jadv_copy backup.dump` ausführen. Bei jedem Fehler abbrechen. Die isolierte Kopie gehört der Zielrolle und übernimmt keine ursprünglichen Rechtevergaben. `JADV_DB_PATH` entfernen. `JADV_DB_PROFILE=postgresql` und `JADV_DB_URL=jdbc:postgresql://<Zielrechner>:<Zielport>/jadv_copy` setzen. Für `JADV_DB_USER` die als `RESTORE_USER` eingesetzte eigene Anwendungsrolle verwenden. Deren Zielpasswort über die Geheimnisverwaltung als `JADV_DB_PASSWORD` bereitstellen. Vor dem Start mit diesen Zielzugangsdaten verbinden und Datenbank, Recht zur Schemaerstellung sowie Eigentum an beiden Schemas `accounts` und `game_world` und ihren Tabellen prüfen. Bei Abweichungen abbrechen.
2. Vor dem ersten Serverstart den dokumentierten Build und `SELECT version FROM accounts.schema_history ORDER BY version` der Kopie mit Sicherungsprotokoll und passender Version abgleichen. Nur lesend zugreifen. Bei Abweichungen oder fehlenden Belegen stoppen. Der Start kann Migrationen ausführen. Passenden Serverstand mit demselben JADV_ACCOUNT_LEVEL starten. Schemahistorie, Anmeldung, Rollen, Spielfigur, Ausrüstung, bekannte Felder und Fundfristen abgleichen. Ein neues Erstpasswort deutet auf einen falschen oder leeren Bestand hin. In diesem Fall stoppen und Pfade prüfen. Systemzeit vor dem Eintritt prüfen. Fällige Fundstellen liefern bei Rückkehr genau eine neue ID.
3. Das Original während der Prüfung außer Betrieb lassen. Im Ernstfall den akzeptierten Sicherungszeitpunkt dokumentieren und einen Server auf die geprüfte Kopie umstellen. Vorige Dateien bis zum erfolgreichen Abschluss aufheben. Für die Rückkehr zuerst stoppen und den erhaltenen Bestand mit passendem Serverstand auswählen. Spätere Änderungen müssen gesondert abgeglichen werden.

Falls die Datenbank eine Anfrage nicht bedienen kann, meldet die Weboberfläche HTTP 503. Bei Überlastung kann auch die Betriebsanzeige fehlen. Den Zugriff über eine gesonderte Datenbanksitzung prüfen. P60 prüft nach jedem Neustart beider Testprofile die eingestellte Grenze von zwei Plätzen.

Bei einem fehlgeschlagenen Gruppentest die erste Fehlermeldung und beide Prozessenden getrennt prüfen. Ein Fehler beim Beenden kann den ursprünglichen Fehler verdecken. Rohe VM-Berichte wegen möglicher Kontodaten und Umgebungseinstellungen lokal halten. P65 prüft diesen Pfad mit einem temporären Profil. Dafür kein produktives Konto verwenden.

### Balancing und private Bestandsberichte

Baue den lokalen Server mit `./mvnw -B -ntp -pl server -am -DskipTests package`. Öffne aus einer Balancing-, Gegenstands- oder NPC-Definition **Balancing**. **Kampfbericht → Entwurf simulieren** prüft eine temporäre Kopie des aktuellen Entwurfs. Derselbe Bericht erscheint mit `java -jar server/target/quarkus-app/quarkus-run.jar --simulate-world=PROJEKT`.

Exportiere für eine Bestandsprobe im Kontoeinzelserver ein Vollpaket zur aktuell aktiven Ausgangsfassung. Rufe in einem interaktiven Terminal als Magier `scripts/world-content release ADRESSE LOGIN FIGUR preview-items PAKET DATEI` auf. Gib eine neue lokale Zieldatei an. Medienfreigaben entsprechen der normalen Freigabevorschau. Lade diese Datei im passenden Projekt unter **Bestand**. Der Export identifiziert Ausgangs- und Kandidatenfassung und enthält zusammengefasste Orte, Klassen und die feste Referenz. Die Zahlen gelten zum Zeitpunkt der Bestandsabfrage. Wiederhole den Export bei geändertem Kandidaten oder für aktuelle Bestandszahlen. [P203](ACCEPTANCE_de.md#p203-balancing-entwurf-und-echten-bestand-prüfen).

## Private Weltfreigaben

Öffne im Magiermodus **Weltfreigaben**. Exportiere die aktive Fassung in einen neuen Ordner. Öffne ihn als Arbeitskopie im eigenständigen Welteditor und behalte den ursprünglichen Export. Gib im Magiermodus die Arbeitskopie als **Paket oder Projekt** und das Original als **Basisexport zum Projekt** an. Für ein fertiges Vergleichspaket genügt dessen Ordner. Wähle für jeden Konflikt einen Wert und bestätige jede gewünschte Entfernung. Übernimm den Vergleich für die reguläre Freigabevorschau. Prüfe vor dem Bestätigen aktive Fassung, betroffene Gruppen und Abhängigkeiten. Eine Rücknahme öffnet zuerst dieselbe Vorschau. Der bearbeitete Ordner bleibt lokal.

Der Magier-Upload akzeptiert bis zu 4 MiB JSON mit Base64-Dateiinhalten. Für Offlinevergleiche gelten dieselben Paket-, Medien- und Aktivierungsprüfungen.

Nach Rollenentzug oder Besuchsende öffnest du die Ansicht mit einem aktuellen Magierbesuch erneut. In den Statusdetails stehen die wirksame Revision, die Aktivierungsgrenze und mögliche Fehlerursachen. [P204](ACCEPTANCE_de.md#p204-private-weltfreigaben-im-magiermodus-prüfen)

## Compose-Welt lokal betreiben

Verwende Docker Engine mit Compose, Python 3 und die Java-Version des Projekts in einer Linux- oder macOS-Shell mit lokaler Docker-Verbindung. Führe im Projektordner `scripts/world-compose prepare` und danach `scripts/world-compose up -d` aus. Die Vorbereitung erzeugt ein privates Profil mit generierten Datenbank- und TLS-Zugangsdaten, einem eigenen Bauordner und dem Zertifikat `web.pem`. Der gewählte Weltordner ist im Dienst schreibgeschützt. Wähle bei Bedarf mit `--world ORDNER` einen anderen geprüften Weltordner. Stelle dessen getrennte Medienfreigaben mit `--media-approvals DATEI` bereit. Die lokalen Standardports sind 8787 für das Spiel und 8788 für die HTTPS-Verwaltung. Wähle bei belegten Ports ein anderes Paar während der Vorbereitung.

Mit `scripts/world-compose ps` und `scripts/world-compose logs game` prüfst du den Startzustand. Führe nach der Migration in einem interaktiven Terminal `scripts/world-compose exec game /opt/jadv/game-entrypoint initialize` aus. Bewahre das einmalige Administratorkennwort geschützt auf. Führe `scripts/world-compose exec game /opt/jadv/game-entrypoint import-world` und danach `scripts/world-compose exec game /opt/jadv/game-entrypoint check` aus. Starte den Client mit `./Spielen.command --server=wss://127.0.0.1:8787 --server-certificate=/absoluter/profilpfad/web.pem`. Verwende die öffentliche Datei `web.pem` aus der Vorbereitung des gewählten Profils. Der Client verwendet sie nur für diese Spieladresse. Öffne `https://127.0.0.1:8788` mit demselben Zertifikat und ändere das Einmalpasswort in der Kontoverwaltung. Der PostgreSQL-Port ist nur im internen Compose-Netz erreichbar.

Bei langsamem Datenbankstart warte auf die Bereitschaftsprüfung. Lehnt der Erstimport eine Definition oder ihre Medien ab, korrigiere den Quellordner und wiederhole `import-world` im gleichen Profil. Der Server wartet ohne Spielzutritt. Bearbeite nach dem Erstimport weitere Fassungen per regulärer Magierfreigabe. Der Wiederholungsimport identischer Eingaben erhält die aktive Fassung. Behalte die Volumes bei `up -d --force-recreate`.

Für entsorgbare Testkonten verwende `scripts/world-compose --test prepare` und führe dieselben Befehle mit `--test` aus. Verwende `test-accounts` anstelle von `initialize`. Lies die generierte Zugangsdatei nur im geschützten Testprofil. Die Standardports für dieses Profil sind 18787 und 18788. Nutze getrennte Volumes für normales Spiel und Test. Eine Testdatenbank ist für den gewöhnlichen Dienst gesperrt.

Plane für eine Sicherung die [Wartung im Datenbankprofil](#datenbankprofile) über die Verwaltung und warte, bis `game` bestätigt gesichert und beendet ist. Lass `db` laufen. Bewahre die Wartungsplan-UUID zum erneuten Öffnen des ursprünglichen Bestands nach der Prüfung auf. Führe `scripts/world-compose run --rm --no-deps game recovery backup /var/lib/jadv/backup/SATZ` aus. Gib die Administratorzugänge im vertrauenswürdigen Terminal ein. Bewahre den vollständigen Satz aus Manifest, Laufzeit und Datenbankarchiv zusammen auf. Das Archiv enthält aktiven Weltkopf, Inhaltsfassungen und Konten. Bereite zum Rückspielen ein getrenntes privates Profil mit leerer Datenbank vor. Lies im Quellprofil die lokale Image-ID mit `scripts/world-compose image-id`. Setze `JADV_COMPOSE_ROOT` für ein neues privates Profil und verwende `scripts/world-compose prepare --reuse-image IMAGE_ID` mit freien lokalen Ports. Dabei entstehen neue Datenbank- und TLS-Zugangsdaten, während dieselben Laufzeitbytes verwendet werden. Ein Neubau derselben Revision kann andere Archivbytes erzeugen. In diesem Fall verweigert die Wiederherstellungsprüfung das Öffnen des Satzes. Führe in diesem Zielprofil `scripts/world-compose up -d --wait db` und `scripts/world-compose create --no-build game` aus. Kopiere den vollständigen Satz nach `/var/lib/jadv/backup` des Zielcontainers und erhalte die Eigentümer. Übertrage ihn beispielsweise aus dem gestoppten Quellcontainer mit `docker cp QUELLE:/var/lib/jadv/backup/SATZ -` und in den getrennten Zielcontainer mit `docker cp -a - ZIEL:/var/lib/jadv/backup`. Verwende denselben Offlineaufruf mit `verify-set`, `restore` und anschließend `approve`. Prüfe den isolierten Satz und bestätige zur Freigabe seine UUID. Kontrolliere nach der Freigabe und `scripts/world-compose up -d --no-build` die Bereitschaft, die aktive Weltfassung und die wiederhergestellte Figur mit ihren Stücken. Um den ursprünglichen Bestand wieder zu öffnen, rufe davor offline `recovery reopen PLAN_UUID` mit dem aufgezeichneten Wartungsplan auf. [P205](ACCEPTANCE_de.md#p205-lokales-compose-und-postgresql-wiederherstellung-prüfen)


---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md)
