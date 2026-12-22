[![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md) · [Übersicht](README_de.md)

# Betriebshandbuch

Alle Befehle im JAdventure-Verzeichnis mit `pom.xml` und `Spielen.command` ausführen. Ein vertrauenswürdiger Mac betreibt einen Server ohne Oberfläche und bis zu zwei lokale Fenster. Port privat halten. Weder Profilname noch gesperrter Browser-Origin sind eine Authentifizierung.

Die [Lizenzhinweise](RIGHTS_de.md) gelten auch für Testpakete. Das geprüfte App-Image enthält seine Desktopbibliotheken. Zum Start der App ist Homebrew entbehrlich. App und Server bis zur gesonderten Freigabe nur lokal verwenden.

## Inhalt

1. [Installation](#installation)
2. [Start](#start)
3. [Getrennte Prozesse](#getrennte-prozesse)
4. [Frische Welt](#frische-welt)
5. [Funktionsprüfung](#funktionsprüfung)
6. [Spielstand und Wiederherstellung](#spielstand-und-wiederherstellung)
7. [Fehlersuche](#fehlersuche)

## Installation

1. In einen beschreibbaren Ordner außerhalb bestehender Installationen entpacken. Verstecktes `.mvn/` und das ganze Serververzeichnis erhalten. Geprüft wurden macOS 27.2.1 arm64, Eclipse Temurin 25.0.5.1+2, JavaFX 27.0.1.1 und Quarkus 3.40.2.1. Der Client braucht eine grafische Sitzung mit JavaFX-3D-Unterstützung. Der Server benötigt kein Display.
2. Im Quellprojekt das [Installationsskript](../scripts/install-temurin) starten. Es lädt beim ersten Mal das festgelegte macOS-arm64-JDK von Eclipse Adoptium, prüft SHA-256 und Codesignatur und installiert es unter `~/.local/share/jadventure/temurin-25.0.5.1+2`. Das System-JDK bleibt unverändert. Für eine vorhandene Kopie `JADV_JAVA_HOME` auf deren `Contents/Home` setzen und die Installation überspringen. In jedem Terminal für direkte Java-Aufrufe die Auswahl laden.

```sh
bash scripts/install-temurin
. .mvn/temurin.sh
./mvnw -version
java -version
jpackage --version
```

Maven muss Eclipse Adoptium nennen, Java Temurin 25.0.5.1+2 und jpackage die Version 25.0.5.1. Bei falscher Auswahl `JADV_JAVA_HOME` prüfen oder die Variable entfernen. Für die Rücknahme nur das dedizierte JDK-Verzeichnis verschieben und ein neues Terminal öffnen. Beim **gebauten Paket** beide folgenden Pfade prüfen. Die Anwendung enthält ihre JavaFX-Laufzeit. Der Serverstarter benötigt weiterhin das installierte JDK. Bei **reinen Quellen** zuerst [bauen](DEVELOPMENT_de.md#bauen). Maven lädt beim ersten Online-Bau Abhängigkeiten nach. Separate Datenbank, Maven-Installation und JavaFX-SDK entfallen.

```sh
test -f server/target/quarkus-app/quarkus-run.jar && echo "Server OK"
test -x client/target/app/JAdventure.app/Contents/MacOS/JAdventure && echo "Client OK"
```

Falls beim Entpacken Ausführungsrechte verloren gingen, diese bei vertrauenswürdigen Quellen mit `chmod +x mvnw Spielen.command "Zu zweit.command" scripts/check-play scripts/check-no-brew` wiederherstellen. Bei beschädigtem App-Paket aus Quellen neu bauen. macOS-Sicherheitsprüfungen aktiviert lassen.

## Start

[Spielen.command](../Spielen.command) öffnet die Profilauswahl, [Zu zweit.command](../Zu%20zweit.command) meldet Robin und Mira automatisch an. Der folgende Terminalbefehl startet ebenfalls beide. Je Welt nur einen Starter verwenden.

```sh
./Spielen.command --two
```

Der Starter wechselt in sein Verzeichnis, baut fehlende Pakete oder ersetzt ein Image mit fehlendem oder veraltetem Temurin-Hinweis, startet den Server und wartet bis etwa 15 Sekunden auf `Listening on:`. Terminal offen lassen. Das Serverprotokoll liegt vorübergehend als `jadventure.*` im temporären Systemverzeichnis. Beim Ende gibt der Starter es aus und entfernt die Datei. Abmelden lässt den Client offen. Alle gemeinsam gestarteten Fenster schließen, um den Server zu beenden. Separat geöffnete Clients verlängern die Lebensdauer des Starters nicht.

**Editor.** Nach der Installation [Editor.command](../Editor.command) öffnen. Der Starter öffnet die Desktop-App mit `--editor` und der [Mühlenweg-Vorlage](examples/muehlenweg.json). Er baut ein fehlendes Editor-Image. Nach Quelländerungen ausdrücklich neu bauen. Zum Bearbeiten ist kein laufender Server nötig. Über **Speichern unter** vertrauenswürdige Welten getrennt von Spielständen ablegen. Zum Beispiel `welt.json` im Projektverzeichnis speichern und die Level-ID `gesperrt` beibehalten. Der erste Befehl öffnet sie erneut. Nach dem Schließen des Editors mit dem zweiten eine Testpartie mit frischem Spielstand starten.

```sh
./Editor.command welt.json
JADV_WORLD="$PWD/welt.json" JADV_LEVEL=gesperrt JADV_PORT=8878 \
  JADV_SAVE="$(mktemp -d)" ./Spielen.command --two
```

Für ein neues Level `gesperrt` durch dessen ID ersetzen. Eine Datei jeweils in nur einem Editor bearbeiten. Vor dem Überschreiben JSON sichern. Für die Fortsetzung einer unveränderten Partie die vorherige Datei wiederherstellen. Bei Speicherfehler den Editor offen lassen, die Statusmeldung prüfen und einen beschreibbaren lokalen Ordner versuchen. Siehe [Bedienung](USER_GUIDE_de.md#welteditor).

**Bauteileditor aktualisieren.** Server stoppen, Weltdatei und Spielstand getrennt sichern. Beide Anwendungen mit `./mvnw clean verify` neu bauen. Bestehende Teile mit Schema 1 lassen sich weiter öffnen. Für Dateien mit optionalen `items` zueinander passende Versionen verwenden. Eine Kopie im Editor öffnen und bei Änderungen am aufgelösten Level mit einem frischen Spielstand testen.

## Getrennte Prozesse

Für dauerhafte Protokolle und unabhängige Clients Server in Terminal A starten. Auf `Listening on: http://127.0.0.1:8787` warten. Dieses Terminal für Strg+C offen lassen. Relative Verzeichnisse beziehen sich auf das Arbeitsverzeichnis des Prozesses.

```sh
mkdir -p saves
java "-Djadv.save=$PWD/saves" -Dquarkus.http.port=8787 \
  -jar server/target/quarkus-app/quarkus-run.jar 2>&1 | tee -a saves/server.log
```

In Terminal B einen oder beide Clients öffnen. Ohne `--player` erscheint die manuelle Auswahl. Ein weiteres Fenster kann kein belegtes Profil steuern. Zum Beenden Clients schließen und dann in Terminal A den Server unterbrechen. Auf `server stopped` achten.

```sh
open -n client/target/app/JAdventure.app --args --server=ws://127.0.0.1:8787 --player=Robin
open -n client/target/app/JAdventure.app --args --server=ws://127.0.0.1:8787 --player=Mira
```

| Einstellung | Vorgabe | Geltung |
| --- | --- | --- |
| `JADV_PORT` / `-Dquarkus.http.port` | 8787 | Starter / Server. Bei getrenntem Start Client-URL mitändern. |
| `JADV_SAVE` / `-Djadv.save` | `saves` | Starter / Server. Ein Verzeichnis je Welt. |
| `-Djadv.seed` | 1937 | Server. Startwert für die Drachenbewegung. |
| `-Djadv.spawns` | eingebaut | Server. Lokale JSON-Datei als vollständiger Ersatz der Fundstellen. |
| `-Djadv.models` | — | Client-JVM. [Lokale Grafikänderung](DEVELOPMENT_de.md#farbe-ohne-neubau-ändern). |
| `JADV_TEST_PORT` | 18787 | Nur [check-play](../scripts/check-play). |

## Frische Welt

Für jeden isolierten Versuch Folgendes ausführen. Gedrucktes Verzeichnis für eine Fortsetzung aufheben. Nach dem Beenden in derselben Shell nur die Zeile ab `JADV_SAVE` wiederholen, um fortzusetzen. Für einen Reset ein weiteres Verzeichnis wählen. Den normalen Spielstand aufbewahren.

```sh
world=$(mktemp -d)
echo "$world"
JADV_SAVE="$world" JADV_PORT=8877 ./Spielen.command --two
```

**Zwei Schilde ausprobieren.** Nach dem Bau [Nachschub.command](../Nachschub.command) öffnen, um beide Clients mit einer neuen temporären Welt zu starten. Für den manuellen Start im Projektstamm Folgendes ausführen. Pfad aufheben. Robin und Mira wie bei [getrennten Prozessen](#getrennte-prozesse) mit Port 8877 verbinden.

```sh
world=$(mktemp -d)
echo "$world"
java "-Djadv.save=$world" "-Djadv.spawns=$PWD/docs/examples/spawns.json" \
  -Dquarkus.http.port=8877 -jar server/target/quarkus-app/quarkus-run.jar
```

Der [westliche Schild](examples/spawns.json) erscheint nach drei Sekunden wieder. Der östliche bleibt einmalig. Die Datei ersetzt die Vorgaben. Bei jedem Neustart und jeder Wiederherstellung dieselben Definitionen verwenden. Bei Abweichung stoppt der Start. Die Konfiguration mit sichern. Für Änderungen einen frischen Ordner wählen. Ohne die Option gelten für neue Spiele die Vorgaben.

**Level auswählen.** [Muehlenweg.command](../Muehlenweg.command) verwendet bei jedem Start einen neuen temporären Ordner. Für eine fortsetzbare Partie einmal bauen und dann im Projektverzeichnis ausführen. Die Weltdatei mit dem Spielstand sichern. Für `frei` den ersten Server beenden und Level sowie Verzeichnis ändern. Beim Kopieren eines Spielstands wird seine Kennung mitkopiert.

```sh
JADV_WORLD="$PWD/docs/examples/muehlenweg.json" JADV_LEVEL=gesperrt \
  JADV_PORT=8878 JADV_SAVE="$PWD/saves/mill-1" ./Spielen.command --two
```

Dem Server `-Djadv.world=…` und `-Djadv.level=…` gemeinsam ohne `jadv.spawns` übergeben. Die letzte Option dient eigenen Fundstellen auf der Drachenwiese. Ohne Auswahl startet die Drachenwiese. Bei geänderter aufgelöster Definition einschließlich Titel oder verborgener Sperren verweigert der Server die Wiederaufnahme. Original wiederherstellen oder in einem leeren Verzeichnis beginnen.

## Funktionsprüfung

Bei zwei offenen Testfenstern in einem weiteren Terminal Folgendes ausführen. Im Normalbetrieb 8787 einsetzen. Es gibt keinen gesonderten Health-Endpunkt. Ein offener Port allein belegt keine funktionierende Simulation.

```sh
lsof -nP -iTCP:8877
```

- [ ] Ein lokaler Listener und zwei verbundene Paare. Vier Zeilen mit `ESTABLISHED` sind normal, weil beide Enden lokal sind.
- [ ] Beide Fenster zeigen „2 von 2 online“, unterschiedliche Profilnamen und einen bewegten Drachen. In der frischen Welt liegen fünf Stücke. Zum Teich gehen und das andere Fenster beobachten.
- [ ] Schild holen, anlegen, Fenster schließen und mit demselben Verzeichnis neu starten. Der Schild muss angelegt bleiben und am Boden fehlen. Nach Abschaltung darf kein Listener verbleiben. Vollständige Prüfung unter [P1–P11](ACCEPTANCE_de.md).

## Spielstand und Wiederherstellung

`drachenwiese.json` enthält den gültigen Stand. `drachenwiese.lock` ist die Sperrdatei und kann nach regulärem Ende liegen bleiben. Ihre Existenz allein bedeutet keine aktive Sperre. `drachenwiese.tmp` ist ein laufender Schreibvorgang. Diese Datei nicht an die Stelle des Spielstands setzen und die Sperrdatei nicht zum Umgehen eines zweiten Schreibers löschen. [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) schreibt die temporäre Datei auf den Datenträger und benennt sie im gleichen Ordner atomar um. Ein beschreibbares lokales Dateisystem mit Dateisperren und atomarem Umbenennen verwenden.

Der Anfangsstand wird sofort gespeichert. Änderungen an Stücken, Antworten, fällige Termine, Abmeldung und Stoppen lösen Sicherungen aus. Bei Absturz droht ein Rücksprung seit der letzten Sicherung. Platz für wachsende Antwortdaten überwachen. Vor dem ersten Wechsel Server stoppen und Verzeichnis sichern. Beim Öffnen eines gültigen [Wiesenspielstands](ARCHITECTURE_de.md#speicherformat) mit Standardfunden bei Schema 1 oder passenden Fundstellen bei Schema 2 bewahrt der Server das Original vor dem Wechsel zu Schema 3 als `drachenwiese.schema1.json` oder `drachenwiese.schema2.json` auf. Eine abweichende Sicherung stoppt die Umstellung. Zur Rückkehr das Original als `drachenwiese.json` in einen frischen Ordner kopieren und den alten Bau verwenden. Spätere Änderungen fehlen dann.

Zuerst Server anhalten. `src` auf das tatsächliche Spielstandverzeichnis setzen. Folgende Befehle erhalten das Original und starten eine Kopie. Die Sicherung bei Bedarf auf einen dauerhaften Datenträger übertragen. Das Wiederherstellungsverzeichnis ist temporär.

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
  JADV_SAVE="$restored" JADV_PORT=8877 ./Spielen.command --two
)
```

Beide Profile, Ausrüstung, Inventare und verbliebene Bodenstücke vergleichen. Positionen unter Berücksichtigung belegter Einstiegspunkte kontrollieren. Für den Weiterbetrieb nach erfolgreicher Prüfung ein dauerhaftes Verzeichnis wählen. Beim Update alte Programme und Spielstand zusammen aufbewahren, neue Programme mit einer Kopie prüfen, erst dann wechseln. Für die Rückkehr neuen Server stoppen und altes Paket mit seiner unberührten Sicherung wählen. Seither erzielter Fortschritt fehlt dann.

## Fehlersuche

| Symptom | Prüfen und beheben |
| --- | --- |
| Kein Start oder kein 3D | Beide Versionsbefehle, Rechte, grafische Sitzung und Starterausgabe prüfen. Unvollständige Pakete neu bauen. |
| Adresse belegt / Spielstand in Benutzung | Mit `lsof` laufenden Prozess ermitteln. Ihm beitreten oder anderen Port **und** anderes Verzeichnis wählen. |
| Verbindung verweigert / Profil belegt | Basis-URI, Port und Server prüfen. Andere Sitzung abmelden oder zweiten Namen wählen. |
| Versionskonflikt | Beide Seiten aus demselben Stand bauen. Inhalt, Karte und Katalog vergleichen. Alten Spielstand aufbewahren. |
| Gegenstand fehlt | Anderes Profil auch bei Abwesenheit prüfen. Ablegen gibt das Stück dorthin zurück. Mit frischer Welt vergleichen. |
| Speicherfehler / unlesbare Datei | Platz, Rechte, Schema, Inhalt und Serverausgabe prüfen. Anhalten, Ordner erhalten und kompatible Kopie in neuem Verzeichnis wiederherstellen. |

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md)
