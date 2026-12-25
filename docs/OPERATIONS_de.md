[![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md) · [Übersicht](README_de.md)

# Betriebshandbuch

Alle Befehle im JAdventure-Verzeichnis mit `pom.xml` und `Spielen.command` ausführen. Auf einem vertrauenswürdigen Mac zwischen lokaler Wiese mit zwei Testprofilen und Datenbankserver mit privaten Konten wählen. Der Standardstarter öffnet die lokale Wiese. Port privat halten. Weder Profilname noch gesperrter Browser-Origin sind eine Authentifizierung.

Die [Lizenzhinweise](RIGHTS_de.md) gelten auch für Testpakete. Das geprüfte App-Image enthält seine Desktopbibliotheken. Zum Start der App ist Homebrew entbehrlich. App und Server bis zur gesonderten Freigabe nur lokal verwenden.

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

In Terminal B einen oder beide Clients öffnen. Für die manuelle Profilauswahl `--player=Robin` durch `--meadow` ersetzen. Ohne beide Optionen erscheint die Kontoanmeldung. Ein weiteres Fenster kann kein belegtes Profil steuern. Zum Beenden Clients schließen und dann in Terminal A den Server unterbrechen. Auf `server stopped` achten.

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
- [ ] In beiden Fenstern **Charakter** öffnen. „2 von 2 online“, unterschiedliche Profilnamen und einen bewegten Drachen erwarten. In der frischen Welt liegen fünf Stücke. Zum Teich gehen und das andere Fenster beobachten.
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

## Datenbankprofile

**JADV-72 · Besitzbelege.** Inventaraufträge und Speicherrückstand ms beobachten. Bei 32 Aufträgen werden weitere Übertragungen abgelehnt. Nach einer fehlgeschlagenen Sicherung sperrt der Server Anmeldungen und neue Übertragungen, fasst Positionen und Erkundung zusammen und pausiert nach 30 Sekunden. Datenbankzugriff wiederherstellen und nach erfolgreicher Sicherung Rückstand null prüfen. Unklare Ausgänge nie mit neuem Schlüssel wiederholen. Bei JA006 stoppen und Beleg samt Figur mit einer konsistenten Sicherung vergleichen. Für den Rückbau Datenbank und Programm gemeinsam wiederherstellen.

**JADV-71 · Bestandsmigration.** Vor der Installation an einer isolierten Kopie Schreibzugriffe stoppen und die gesamte Datenbank sichern. Schema 13 führte die Bestandstabelle ein. Als Endstand Schema 36 und eine Zeile für `SELECT version FROM game_world.item_state` erwarten. Direkt nach dem Import `SELECT id,owner_id,equipped FROM game_world.item_location` mit den ursprünglichen UUIDs abgleichen. Nur ein neues Schema ohne Bestandszeile legt frische Stücke an. JA005 meldet widersprüchlichen Bestand. Anhalten, Fehlerkopie aufbewahren und altes Programm samt Sicherung wiederherstellen. Für einen Neuanfang eine eindeutig benannte eigene leere Testdatenbank verwenden. Niemals Historienzeilen bearbeiten oder aus der veralteten Bestandszeile wiederherstellen.

**JADV-70 · Eigenschaftsversionen.** Vor dem Upgrade anhalten und die gesamte Datenbank sichern. Beim ersten Start übernimmt der Server Gegenstandsnamen aus dem mitgelieferten Katalog. Für `SELECT edition FROM game_world.catalog_head` genau eine Zeile erwarten. Bei JA003 Katalog und Eigenschaftszeilen an einer wiederhergestellten Kopie prüfen. JA004 meldet eine veraltete Revision. Vor erneuter Änderung neu laden. Zum Rückbau vorherige Datenbank und Programm gemeinsam wiederherstellen. Referenzierte Versionen nie entfernen.

Ohne Umgebungsvariablen mit Präfix `JADV_DB_` startet die lokale Wiese. Im Datenbankbetrieb bereitet der Server den Speicher vor und weist Wiesenprofile ab. Eine leere Datenbank am interaktiven Terminal starten. Nur dort erscheint das Erstpasswort für `admin`. Ersten Start weder aufzeichnen noch umleiten. Passwort bis zum Wechsel sicher verwahren. Ohne Terminal scheitert die Erstanlage vor dem Einfügen. Folgestarts geben keine Zugangsdaten aus und ersetzen bei vorhandenen Konten keinen fehlenden Administrator. Port privat halten. Nach dem Bau im Projektverzeichnis für H2 ein eigenes, privat beschreibbares Verzeichnis verwenden. In der Verwaltung alle Spieler trennen und **Speichern und Server beenden** wählen. Sicherungsbestätigung und Prozessende abwarten, dann mit demselben Pfad wiederholen. JA015 bedeutet, dass die erste H2-Kontotabelle ohne Versionsnachweis vorliegt. Server gestoppt lassen, Datei sichern und geprüfte Sicherung wiederherstellen. Bei unbenutzter Neuinstallation einen neuen leeren Pfad wählen. Keine Version von Hand eintragen.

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

Erwartet werden `JAdventure DB · Schema 36` und dann `Listening on:`. Die Historienabfrage muss die Versionen 1 bis 36 jeweils genau einmal liefern. Bei Fehlern Variablennamen, Dateirechte, Erreichbarkeit und Rolle prüfen. SQLState `JA001` meldet eine inkompatible Historie. Niemals Versionszeilen für einen erneuten Versuch löschen. Nur für die lokale Wiese die Datenbankvariablen entfernen. Version 4 ergänzt game_world.location. Vor dem Stoppen über das Spielmenü zurückkehren. Bei Absturz können Bewegungen seit der letzten Zehnsekundensicherung fehlen. Beide Schemata zusammen wiederherstellen. Bei langsamer Protokollsuche zuerst in Schema 36 den Index chat_record_sent_id auf accounts.chat_record(sent,id) prüfen.

Für einen eigenen Referenzserver JADV_ACCOUNT_LEVEL=grenzland vor den jeweiligen Datenbankbefehl setzen und einen neuen H2-Pfad oder eine leere PostgreSQL-Datenbank wählen. Standard ist drachenwiese. Version 6 hält die Auswahl in game_world.realm fest. Ältere Datenbanken mit Bestand oder Positionen gehören zur Wiese. SQLState JA002 zeigt einen Widerspruch an. Ursprüngliche Auswahl wiederherstellen oder eine andere Datenbank verwenden. Die Zeile niemals für eine Konvertierung überschreiben. Vor Rückkehr zum älteren Server die Sicherung vor der Migration einspielen.

Version 5 ergänzt game_world.stock und game_world.item_action. Nur einen schreibenden Prozess betreiben. Bestand, Auftragskennungen und Figuren gemeinsam sichern. Bei Schreibfehlern Datenbank prüfen und Inventar vor einem weiteren Versuch neu laden. Wachstum des Bestands und der Auftragstabelle überwachen.

Version 7 ergänzt game_world.knowledge für festes Gelände je Figur, Level und Seite. Bestehende Figuren starten ohne frühere Entdeckungen. Diese Zeilen mit den Positionen sichern. Bei Absturz können auch Entdeckungen seit dem letzten Prüfpunkt fehlen. Nach Wiederherstellung mit derselben Figur einen besuchten Ort prüfen. Löschen der Figur entfernt die Seiten.

Version 8 ergänzt game_world.intervention und game_world.patrol. Beide gemeinsam sichern. Letzte Eingriffe mit SELECT at_ms,account_id,operation,subject,old_x,old_y,new_x,new_y,old_type,new_type FROM game_world.intervention ORDER BY at_ms DESC prüfen. Zeitangaben sind UTC-Millisekunden seit der Epoche. Kontobezüge und Positionen vertraulich behandeln. Nach Abbruch vor erneutem Eingriff den Stand prüfen. Sonst kann ein Gegenstand mehrfach entstehen.

Version 9 ergänzt game_world.revision. Den vollständigen geordneten Verlauf mit Welt und Konten sichern. SELECT version,author FROM game_world.revision ORDER BY version zeigt die Urheber anhand ihrer Kontokennung. Die vertraulichen Vergleiche in content mitsichern. Keine einzelnen Zeilen löschen. Ein Neustart lädt dieselbe Instanz und alle vier Ebenen.

Version 10 ergänzt game_world.surface. Alle Versionen mit dem Verlauf und den persönlichen Beobachtungen sichern. SELECT family,edition,code FROM game_world.surface ORDER BY code zeigt vergebene Kennungen. Keine Nummer wiederverwenden, selbst wenn aktuelle Platzierungen nicht mehr darauf verweisen.

Version 11 ergänzt game_world.texture. Die gesamte Tabelle mit den Typen sichern. In dieser Tabelle digest, author, at_ms, origin, rights, width und height prüfen. Zugang zu den privaten Nachweisen beschränken. Identische Bytes behalten den ersten Beleg. Die Rechteangabe ist eine Erklärung und muss vor Verwendung eigenständig geprüft werden. Nur vertrauenswürdigen Autoren Magierzugriff geben. Vor Leeren von ~/.jadventure/textures den Client schließen. Fehlende oder beschädigte Einträge werden bei Bedarf neu geladen.

Eine bestätigte Löschung lässt sich nicht widerrufen. Benutzerliste zur Prüfung neu laden. Zur Wiederherstellung zuerst eine konsistente Sicherung isoliert prüfen. Ein älterer Stand betrifft alle Konten und kann Namenskonflikte verursachen.

Vor Updates Server stoppen. Geschlossene H2-Datei sichern oder die gesamte PostgreSQL-Datenbank mit `pg_dump -Fc` sichern. Kopie unter anderem Basispfad testen oder mit `pg_restore` in eine leere Datenbank einspielen. Bei gescheiterter Migration den vorherigen Bau mit der vorherigen Sicherung starten. Keine ältere Version mit neueren Daten öffnen. [Speicherdetails](ARCHITECTURE_de.md#datenbankspeicher).

```sql
SELECT version FROM accounts.schema_history ORDER BY version;
```

**Browserzugang.** Im Datenbankbetrieb direkt auf dem Serverrechner `http://127.0.0.1:8788/` öffnen und das Erstpasswort ändern. Vor der Eingabe von Zugangsdaten auf einem anderen Rechner HTTPS einrichten und das Zertifikat prüfen. `JADV_WEB_HOST` und `JADV_WEB_PORT` getrennt vom Spiel setzen. Außerhalb von Loopback ist `JADV_WEB_KEYSTORE` als Pfad zur PKCS12-Datei mit privatem Schlüssel und Zertifikat erforderlich. `JADV_WEB_KEYSTORE_PASSWORD` vertraulich übergeben. Passendes Zertifikat und HTTPS verwenden. Bei Startfehlern Adresse, Port und Dateirechte prüfen. Nach Änderungen neu starten. Entwicklungsstand privat halten. Vor dem ersten Start des JDK-HTTP-Servers setzt das Spiel standardmäßig sun.net.httpserver.maxReqTime auf 10 (Sekunden im festgelegten Temurin-Build, geprüft durch AccountWebTest.incompleteForm) und jdk.httpserver.maxConnections auf 64. Vorhandene Einstellungen gelten weiter. Host und Protokoll des Browsers beibehalten. Formulare nach der Anmeldung neu laden. Für sun.net.httpserver.maxRspTime gelten ebenfalls zehn Sekunden als Vorgabe. Beide Werte bei Anpassungen positiv halten. Die periodische Prüfung kann langsame Verbindungen später schließen.

**Benutzerverwaltung.** Nach dem Erstwechsel **Benutzerverwaltung** öffnen. Nach Login suchen oder **Alle anzeigen** wählen. **Konto anlegen** zeigt einmalig ein Startpasswort zur vertraulichen Übergabe. Zum Sperren **Aktiv** abwählen. **Admin** erlaubt Webverwaltung, **Magier** vollständige Einsicht ins Spiel. Am betreffenden Konto **Speichern** drücken. Ein aktiver Administrator muss verbleiben. **Sitzung beenden** trennt einen Zugang. **Passwort zurücksetzen** mit anschließender Bestätigung entwertet alle Sitzungen des Kontos. Vor Verlassen der Konsole zur Kontoseite zurückkehren. Die Registrierungssperre gilt für beide Zugänge. Unter **Figuren** öffentliche Namen und Rassen oder **Keine Figuren** prüfen. Nach Anlage neu laden. Diese Ansicht erlaubt keinen Weltbeitritt.

**Magierrecht.** Dieses Flag nur Personen geben, die alle Platzierungen auf dem Server kennen dürfen. Mit Entfernen des Flags und Speichern endet der Sonderzugriff sofort. Erneute Vergabe erfordert erneutes Einschalten. Bereits eingesehene Daten kann ein Rechteentzug nicht zurückholen. Um die gesamte Sitzung zu sperren, **Aktiv** abwählen.

**Spielverbindung.** Standardadresse für Konten ist `ws://127.0.0.1:8787`. Unverschlüsseltes `ws://` nur auf der lokalen Loopback-Adresse verwenden. Vor einer Kontoanmeldung von einem anderen Rechner `wss://` mit vertrauenswürdigem, zum Servernamen passendem Zertifikat verlangen. Für private TLS-Tests `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_FILE`, `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_PASSWORD`, `QUARKUS_HTTP_SSL_PORT` und `QUARKUS_HTTP_INSECURE_REQUESTS=disabled` setzen. Vertrauenswürdiges Zertifikat passend zum Host und `wss://` verwenden. Der Webport bleibt getrennt. Lokale Wiese nie extern freigeben.

Eine beendete Spielsitzung verschwindet sofort aus der Verwaltung. Ein ruhender Client zeigt normalerweise nach der nächsten Prüfung die Anmeldung. Bei Netzausfall stoppt die Steuerung, sobald der Server die Trennung erkannt hat. Die 30 Sekunden des Servers können vor der lokalen Wartezeit ablaufen. Nach Serverneustart erneut anmelden.

Der erste Clientbau lädt NeitzelLib fx aus der im Client-POM angegebenen Gitea-Registry. Beide Docking-Abhängigkeiten bei der App belassen. Die Warnung über einen fehlenden SLF4J-Provider bedeutet, dass die Bibliothek keine Protokollausgabe hat. Fensterbewegungen gesondert prüfen.

Die lokale Datei `~/.jadventure/layout-game.json` gilt für lokale Testspiele desselben Betriebssystembenutzers. Kontospiele verwenden layout-game-UUID.json je Figur. Das zuletzt regulär geschlossene Fenster bestimmt den Stand. Bei geschlossenen Clients sichern, für einen Neustart beiseitelegen oder eine passende Sicherung zurückspielen. Bei beschädigter Datei erscheint die Vorgabe. Bei Schreibfehlern Verzeichnisrechte, freien Platz und atomare Umbenennung prüfen. Das Magierfenster verwendet unabhängig davon `layout-wizard.json` im selben Verzeichnis. Die Wiederherstellung erfolgt auf dieselbe Weise.

Bei einem verschwundenen Werkzeug zuerst **Ansicht → Standardlayout** versuchen. Nach einem Monitorwechsel die Erreichbarkeit mit [P24](ACCEPTANCE_de.md#p24-bildschirme) prüfen. Der Server besitzt keine Kopie der lokalen Fensterpositionen.

Häufige vollständige Spielstände während eines Besuchs weisen auf fehlende Bestätigungen oder Neuverbindungen hin. Folge und Basis je Verbindung vergleichen. Keine Nachrichteninhalte protokollieren. Kontoclient und Server gemeinsam aktualisieren.

P35 misst kurze Wege mit bis zu 100 lokalen Verbindungen. Die Kontovorbereitung läuft getrennt. Daraus ergibt sich keine Kapazitätsgarantie für Dauerbetrieb, große Welten oder entfernte Netze. Für diese Prüfung nur eine kurzlebige lokale Instanz verwenden.

Die H2-Datei bleibt auch ohne Spieler geöffnet. Vor dem Kopieren oder Öffnen mit einem anderen Prozess den Dienst stoppen und auf sein Ende warten. Keine JDBC-Optionen an JADV_DB_PATH anhängen.

**Verbindungspool.** Im Datenbankbetrieb vor dem Start optional `export JADV_DB_POOL_SIZE=6` setzen. Zulässig sind 2 bis 32. Ungültige Werte verhindern den Start. Je Server so viele Arbeitsverbindungen vorsehen, bei H2 zusätzlich eine für die Datei. In der Benutzerverwaltung zeigt Pool die aktiven Ausleihen, frei die verfügbaren offenen Verbindungen, Maximum die eingestellte Grenze und Wartende die wartenden Anfragen. Die Zahlen können sich zwischen Ablesungen ändern. Sind alle Plätze belegt, wartet eine Ausleihe bis zu zwei Sekunden. Vor einer Erhöhung lange Transaktionen und Datenbankzustand prüfen. Vor Wiederholung einer fehlgeschlagenen Aktion den letzten Stand prüfen. Mit geänderter Einstellung neu starten. Für den Standard oder vor dem Start der lokalen Wiese `unset JADV_DB_POOL_SIZE` verwenden.

Passende Server- und Clientstände zusammen einsetzen. Grenzland nur im vertrauten Testnetz betreiben. Jedes Fenster verwendet nun persönliches Kartenwissen. Den lokalen Profildienst getrennt halten. Er überträgt eine vollständige Karte ohne Erkundungsfilter.

## Überwachung und Wiederherstellung

[Aktionen und Bedingungen](#aktionen-und-bedingungen) · [Inventar und Effekte](#inventar-und-effekte) · [Gruppen und Bewegung](#gruppen-und-bewegung) · [Kampf und Gegner](#kampf-und-gegner) · [Wiederbelebung und Vergütung](#wiederbelebung-und-vergütung) · [Charakterentwicklung](#charakterentwicklung) · [Wirtschaft und Handwerk](#wirtschaft-und-handwerk) · [Ruf und Aufträge](#ruf-und-aufträge) · [Inhaltsbearbeitung](#inhaltsbearbeitung) · [Referenzspiel und Prüfungen](#referenzspiel-und-prüfungen) · [Server betreiben](#server-betreiben)

### Aktionen und Bedingungen

**JADV-73 · Privater Neuabgleich.** Bei Protokollwarnung vor Prüfung der Zugangsdaten die Kontoversionen vergleichen. Lücken mit derselben Figur beheben. Eine überholte Verbindung muss abgewiesen werden. Empfängerdaten nur in isolierten Tests prüfen. Weder vollständige private Ansicht noch Wiederanmeldeschlüssel protokollieren.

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

**JADV-83 · Persönliche Werkzeuge.** Bei abgewiesener Bewegung Werkzeug neu öffnen, Gewicht, Platz, Kontakt und letzte Bestätigung vor dem nächsten Versuch prüfen. Lokale Belegungen liegen als shortcuts-UUID.properties im Benutzerordner .jadventure. Nur die betroffene Figurendatei abgemeldet wiederherstellen. Zurücksetzen der Fenster erhält die Belegung. Lokale Verweise verleihen keine Berechtigung.

### Gruppen und Bewegung

**JADV-84 · Abenteuergruppen.** JADV_GROUP_SIZE vor dem Serverstart setzen. Werte außerhalb von 2 bis 6 verhindern den Start. Bei abgewiesenem Beitritt Sitzungszeit, Leitung, laufende Angebote, aktiven Austritt und alte Kampfsperren prüfen. Ein Neustart beendet alle Gruppen. Dafür ist keine Wiederherstellung aus der Datenbank nötig.

**JADV-85 · Gruppensicht.** Beim Start den eingestellten Abstand prüfen. Endet das Folgen, Gruppe, Verbindung, Erkennung und laufende Effekte prüfen. Hinweise benötigen keine dauerhafte Bereinigung. Fehlende Rechte niemals durch Kopieren einer fremden Karte ersetzen.

**JADV-86 · Livechat.** Vor der Migration die gesamte Datenbank sichern. JADV_CHAT_GROUP, JADV_CHAT_SYSTEM, JADV_CHAT_SAY und JADV_CHAT_WHISPER vor dem Start unabhängig auf OFF, META oder CONTENT setzen. Vorgabe OFF. JADV_CHAT_CONTENT_DAYS beginnt bei 7, JADV_CHAT_META_DAYS bei 14. Jeweils 1 bis 365 Tage einstellen. Sobald ein Kanal CONTENT verwendet, darf die Textfrist höchstens der Metadatenfrist entsprechen. Bei ausschließlich META oder OFF entfällt dieser Vergleich. Hinweis vor der Eingabe. Erste Bereinigung mit der Sitzungsprüfung, dann stündlich. Bei Fehler nach einer Minute erneut versuchen. Abgelaufene Inhalte sofort von der Ausgabe ausschließen. Nach Abschaltung laufen bestehende Einträge weiter ab. Beim ersten Abruf Fortsetzung leer lassen. Nach 100 Zeilen das Paar Zeitstempel/UUID aus Fortsetzung in das Formular kopieren und mit gleichem Zeitraum und Anlass erneut abrufen. Jede Seite erzeugt einen eigenen Zugriffsnachweis. Nach einer vollen letzten Seite kann eine leere folgen.

**JADV-87 · Lokale Reisen.** Vor der Migration alle Tabellen sichern. JADV_ACCOUNT_LEVEL bestimmt weiterhin die ursprüngliche Serverwelt. JADV_LEVEL_CAPACITY auf eine positive Höchstzahl je Karte setzen. Bei verlorener Bestätigung letzten Beleg und eindeutigen aktuellen Standort vor Eingriffen prüfen. Dauerhafte Magieränderungen sind auf das Startgebiet begrenzt. Das andere Gebiet lässt sich untersuchen. Aktive Sperren verhindern den Eintritt. Ein fehlgeschlagener Sicherungslauf verzögert das Entladen. Bei unklarer Reise warten beide Level. Nach der ersten Rückfrage folgt höchstens ein Versuch je Sekunde. Datenbankzugriff wiederherstellen und den Belegabgleich abwarten, bevor Figuren bewegt werden. Nach der Wiederanschlussfrist von 30 Sekunden neu anmelden. Für waiting und resync Client und Server gemeinsam aktualisieren. Kein Schemawechsel. Konto und aktive Figurenübersicht vor dem Kennungswechsel laden. Ein vorübergehender Lesefehler erhält das Angebot oder die Wiederaufnahme bis zur bisherigen Frist. Bewegung und Angriffe stoppen ohne Warten auf einen Wiederbelebungsbeleg. Nach fehlgeschlagenem Ausbildungsabruf bleiben weder Körper noch Kraftwert zurück. Der Eintritt lässt sich sofort wiederholen.

**JADV-88 · Ziel und Fokus.** Vor dem Verschieben von layout-game-UUID.json aus dem Profilordner den Client schließen. Das Entfernen von attack-friendly-UUID.enabled stellt den Angriffsschutz bei der nächsten Anmeldung wieder her. Fehlt die Datei, ist der Schutz aktiv. Bei Speicherfehlern die Schreibrechte prüfen.

### Kampf und Gegner

**JADV-89 · Waffenintervall.** Vor einem erneuten Wechsel Phase und letzte bestätigte Ausrüstungsversion prüfen. Bei unterbrochener Speicherung endet der anstehende Wechsel ohne Übernahme. Im Stand fallen keine Kosten an.

**JADV-90 · Fähigkeitsquellen.** Vor der Migration die Datenbank sichern. Beide Fähigkeitstabellen mit der Figur wiederherstellen. Eine abgebrochene Vorbereitung gibt die Reservierung frei. Bei verlorener Antwort den Beleg mit demselben Auftrag und derselben Auswahl prüfen. Die Echtzeitfrist vor der Bewertung einer ausbleibenden Aktion kontrollieren.

**JADV-91 · Schadensanteile.** Bei abweichendem Wert serverseitige Wurffolge und Ausrüstung festhalten. Persönliche Rechnung getrennt von der endgültigen Lebensänderung prüfen. Vollständige Immunität kann null ergeben. Ungültige Eingaben auf einer Testkarte nachstellen.

**JADV-92 · Gleichzeitige Heilung.** Angebote, Zurechnung und Schildstände desselben Schritts vergleichen. Absorption zählt für ihren Urheber. Für Bedrohung die wirksame Heilung verwenden. Bei einer Übernahme beide Empfänger prüfen.

**JADV-93 · Zauberauslösung.** Erlernte Quelle und Echtzeitfrist prüfen, danach Bewegung während der Vorbereitung, Schweigen und Wirkungslinie. Der sichtbare Einschlag braucht keine weitere Nachricht. Vorübergehende Begleiter aus dem dauerhaften Figurenstand heraushalten.

**JADV-94 · Kampfbeteiligung.** Bei abgewiesenem Verlassen die letzte Kampfhandlung prüfen. Im Kampf verlangt reguläres Verlassen zehn ruhige Sekunden. Verbindungsverlust beendet freiwillige Bewegung. Nach den 30 Sekunden zur Wiederaufnahme bleibt die kämpfende Figur bis zum Ende des Nachlaufs oder bis zum Tod erhalten. Eine neue Anmeldung darf übernehmen. Bei gesperrtem Platz die ursprüngliche Leitung prüfen.

**JADV-95 · NPC und Bedrohung.** Bei Verfolgung aktive Beteiligte und Ausgangspunkt prüfen. Anonyme Geräusche und gewöhnliche Passanten hinterlassen keine Historie. Der NPC führt keine dauerhafte Spielerakte. Frühere Gegner begründen keinen Belohnungsanspruch.

**JADV-96 · Bossversuche.** Vor dem Laden des Grenzlands JADV_FRONTIER_BOSS=true setzen, um alle einzubeziehen. Standardmäßig bleibt die Begegnung offen. Eine gesperrte Instanz verweigert normalen Eintritt, Reise und Verlassen. Nach Ablauf der Wiederaufnahme die authentifizierte Übernahme verwenden. Ein berechtigter Administrator kann im Sitzungsdienst den genauen Versuch abbrechen. Für diesen internen Eingriff gibt es keinen Webknopf. Ein Neustart verwirft unvollendete Versuche.

**JADV-97 · Kampfanzeige.** Bei verschwundenem Ziel zuerst die Sichtbarkeit prüfen. Eine Geste allein bestätigt keinen Schaden. Bei zwei aus der Szene entfernten Werkzeugen ruhen Abfragen. Mit der Spielansicht endet der lokale Verlauf.

### Wiederbelebung und Vergütung

**JADV-98 · Tod und Wiederkehr.** Im gesperrten Versuch ist nur interne Kampfrettung verfügbar. Bei Antwortverlust Lebensstand prüfen und dieselbe Wahl wiederholen. Gewöhnliche Rückkehr schützt drei Sekunden bis zur eigenen feindlichen Handlung und senkt ausgehenden Schaden und Heilung 60 Sekunden lang um 20 %. Auch ohne Instanzsperre den Startpunkt erst nach Ende der persönlichen Kampfbindung anbieten.

**JADV-99 · Beiträge und Beuterecht.** Weitere berechtigte Gruppen können bis einschließlich Schritt 19 des Kampfes Beuterecht erwerben. Ab Schritt 20 benötigen sie dafür JADV_OPEN_DRAGON_LOOT=true. Zutrittssperren der Instanz bleiben wirksam. Standardmäßig aus. Der Schmied kehrt nach 30 Sekunden zurück, der Drache nach 180 Sekunden bei freiem Platz. Nach Neustart gibt es für unvollendete Versuche keine Belohnung. Bei fehlenden Auszahlungen zuerst den Siegbeleg prüfen. Endgültig gelöschte Figuren haben keinen neuen Anteil. Ihre Geldbeutel nie manuell neu anlegen. Wirksame Provokation ist ein feindlicher Beitrag und kann wie Schaden das einsekündige Zeitfenster eröffnen. Erfolglose Versuche zählen nicht.

**JADV-100 · Persönlicher Aufstieg.** Vor Wiederholung Figur und Ursache prüfen. Tabellenversion und Eingabe beibehalten. Bei höherer Grenze Fähigkeitspunkte erhalten und nur die restliche Erfahrung für normale Aufstiege verwenden. Fähigkeitspunkte sind vorerst nicht ausgebbar.

**JADV-101 · Qualität und Verzicht.** Für jede Klasse positive Abdeckung erhalten. Eine fehlende goldene Magiervariante sperrt die Tabelle. Gewöhnlich gelten 20/30/10/4/0,9/0,1 Prozent. Mit 35 Prozent fällt keine Ausrüstung an. Beim Abschlussboss gelten 0/0/50/35/14/1 Prozent. Nullgewicht erhält keinen Bonus.

**JADV-102 · Sieg und Abholung.** Nach Unterbrechung ursprünglichen Versuch und persönliche Historie prüfen. Nie neu würfeln oder einen fehlenden Hinweis als neue Belohnung buchen. Das Fenster zeigt die letzten 30 Entscheidungen und bis zu 100 offene Positionen. Bei vollem Rucksack bleibt die Auswahl erhalten. Ein fehlender Hinweis rechtfertigt keine manuelle Gutschrift. Vor Eingriffen Beleg und Saldo vergleichen.

### Charakterentwicklung

**JADV-103 · Klassenwahl und Wachstum.** Bei Antwortverlust zuerst Liste, Klasse und persönliche Ansprüche prüfen. Für einen Richtungswechsel keinen Klasseneintrag löschen. Editorrecht separat verwalten.

**JADV-104 · Krieger im Kampf.** Bei fehlendem Angriff Deckung, Waffe, persönliches Ziel, Schutzbereich und Frist prüfen. Bewachen pausiert außerhalb von zehn Metern. Abfangen bis 15 Meter aktivieren. Während der folgenden acht Sekunden ruht der Schutz außerhalb von zehn Metern. Tod und Austritt lösen temporäre Verbindungen. Jede Waffe mit eigenem Typ und Attributbonus würfeln. Nur den Nebenhandanteil einmal halbieren.

**JADV-105 · Schulen des Magiers.** Bei Ablehnung genauen Rang, Schule, eigenes Ziel und Manareservierung prüfen. Abbruch vor Auslösung kostet nichts. Schulsperre und Immunität unterscheiden. Ein fehlender Geist kann Tod, Ablauf oder Austritt bedeuten.

**JADV-106 · Priester und Rückruf.** Reguläre Priesterangebote geben 30 Prozent Leben und Ausdauer und 20 Prozent Mana mit 60 Sekunden Schwäche. Der Priesterrückruf RECALL gibt je 20 Prozent mit 30 Sekunden Schwäche. Der separate Weg COMBAT stellt 20 Prozent Leben und Ausdauer sowie 10 Prozent Mana wieder her. Fehlgeschlagene Speicherung, Ablauf und Ablehnung verbrauchen kein Gruppenkontingent. Eine angenommene Rückkehr nicht mit anderem Angebot wiederholen. Wirksame Unterstützung beim offenen Drachenversuch berechtigt den Helfer zum Kampfrückruf. Zuschauer bleiben ausgeschlossen.

**JADV-107 · Schurke und Munition.** Eine Dosis liefert 20 Ladungen für höchstens 30 Minuten. Nach Neustart die ursprüngliche Waffenkennung prüfen. Ein Schreibfehler bei Munition verhindert den Abschuss. Dieselbe Aktion mit derselben Auftragskennung wiederholen.

**JADV-108 · Paladin und Auren.** Ein Bund gilt acht Sekunden zu 30 Prozent. Das Gelöbnis erhöht innerhalb dieser Frist auf 45 Prozent. Bei ausbleibendem Schildverbrauch konkurrierendes Abfangen prüfen. Segen gelten fünf echte Minuten über einen Speicherpunkt hinweg.

**JADV-109 · Klassenvergleich.** Wiederholte relative Zielabweichungen über zehn Prozent prüfen. Lebensdefizit, verfügbare Zauber, Aktionswahl und Vorräte vor einer Anpassung untersuchen. Testausbildung bleibt isoliert. Keine automatische Änderung der Regeln.

### Wirtschaft und Handwerk

**JADV-110 · Preise und Geldbörse.** 100 Kupfer ergeben ein Silber und 100 Silber ein Gold. Ein unzulässiger Kontostand bricht die Buchung ab. Vor Wiederholung Guthaben neu lesen. Keine Schemaänderung.

**JADV-111 · Warenkorb beim Händler.** Schema 26 ergänzt merchant_stock. Vor Aktualisierung gesamte Datenbank sichern. Ein gemeinsames Schwert und fünf Pfeile werden bis zur Höchstmenge um eins pro Minute ergänzt. Händlergeld ist unbegrenzt. Fehlende Bestätigung mit demselben Schlüssel nachprüfen. Für Rückkehr passende Sicherung einspielen.

**JADV-112 · Persönlicher Rückkauf.** Schema 27 ergänzt buyback. Bestand und Ansprüche gemeinsam sichern. Ein Neustart verlängert die 60 echten Minuten nicht. Bei fehlenden Angeboten dauerhafte Händlerkennung und Verkäufer prüfen.

**JADV-113 · Direkter Spielertausch.** Anschauen verlängert die Inaktivitätsfrist von 60 Sekunden nicht. Trennung, Abgang oder Kampf verwirft den laufenden Vorschlag. Nach Wiederverbindung Spielertausch für den letzten Beleg öffnen.

**JADV-114 · Ausbildung und Sammeln.** Schema 28 ergänzt occupation und veröffentlicht fehlende Kontomaterialien. Vor Migration gesamte Datenbank sichern. Nach Neustart gespeichertes Buch nutzen und abgebrochene Vorbereitung neu beginnen.

**JADV-115 · Arbeit an der Schmiede.** Nach Zeitüberschreitung letzten Beleg an der Schmiede laden. Unbestätigte Reservierungen verfallen nach zwei Sekunden Vorbereitung und dreißig Sekunden Nachfrist oder bei Abgang. Ein bezahlter Beleg gibt auch nach verlorener Commit-Antwort nur die zugehörige Einheit oder Sammelarbeit frei. Ein fehlender Beleg lässt die Vorbereitung bestehen.

**JADV-116 · Durchgängigkeit beim Besitzerwechsel.** Salden, gemeinsamen Bestand und persönlichen Rückkauf getrennt abgleichen. Nach Antwortverlust vor neuem Auftrag den ursprünglichen Beleg prüfen. Beide Besitzer und betroffene UUID zur Untersuchung erhalten.

### Ruf und Aufträge

**JADV-117 · Gerichteter Dienstzugang.** Schema 29 ergänzt allegiance und reputation. Beide zusammen sichern. Bei Preis- oder Beziehungswechsel erneut bestätigen. Nach Antwortverlust ursprünglichen Anlass verwenden.

**JADV-118 · Persönliche Questchronik.** Schema 30 umfasst story, quest und quest_event. Auch nach neuer Freigabe alle Versionen sichern. Bei Wiederherstellung die Originalfassung verwenden.

**JADV-119 · Gespräche mit dem Bauern.** Schema 31 ergänzt Antwortbelege. Mit dem Questverlauf sichern. Ein Neustart verwirft flüchtige Menüs. Für den aktuellen Schritt Gespräch neu öffnen.

**JADV-120 · Gemeinsame Entdeckungen.** Ereignisbelege mit Durchläufen wiederherstellen. Frühere Empfänger nie aus einer neu gebildeten Gruppe ableiten. Die zweite Bauernfassung ergänzt vor der persönlichen Wahl einen Hinweis.

**JADV-121 · Tägliche Lieferungen.** Schema 32 indiziert Fristen und ergänzt Brief und Eichel. Abholungen, ursprüngliche Durchlaufkennungen und Bestandsbelege gemeinsam wiederherstellen. Vor Fristentscheidung wirksame Übergabezeit prüfen.

**JADV-122 · Örtliche Wiedergutmachung.** Schema 33 speichert incident und reparation. Ursprüngliche UTC-Fristen wiederherstellen. Ablauf entfernt nur die vorübergehende Einschränkung. Bei weiterer Dienstverweigerung verbliebenen Ruf prüfen. Erst der bezeugte Angriff zählt als Vorfall dieser Figur in diesem Versuch. Frühere Heilung oder unbemerkter Schaden verhindern die Identifikation nicht. Eine erkannte wirksame Provokation zählt auch ohne Verletzung. Bei einem tödlichen ersten Treffer kann ein lebender Zeuge den Täter identifizieren. Persönliche Meldungen verlangen Identität, auch wenn für den Kampf das Aussehen genügt. Nach Speicherfehlern erneut versuchen. Einen wartenden Vorfall erst verwerfen, wenn die Datenbank die Löschung der Figur bestätigt.

**JADV-123 · Persönliches Questbuch.** Bei Fehler Kontakt, Frist, Herkunft der Stücke und Saldo prüfen. Vor Wiederholung persönliche Kapitel neu laden. Entfernen einer Markierung verändert keinen Durchlauf. Eine Seite der Chronik enthält bis zu 20 abgeschlossene Kapitel. Blättern erhält offene Aufgaben und Belege.

**JADV-124 · Erlernen einer Spezialisierung.** Nach Neustart erlernte Richtungen und gespeicherte Sätze getrennt prüfen. Fehlversuch oder fehlendes Stück darf keine Ausbildung entfernen. Außerhalb des Kampfes beim Ausbilder neu beginnen.

### Inhaltsbearbeitung

**JADV-125 · Definitionen bearbeiten.** Magierflag nur vorgesehenen Autoren geben. Passwort, Adminrolle oder Spielfigur der Klasse Magier allein laden keine privilegierten Daten. Ausschalten verwirft den flüchtigen Entwurf.

**JADV-126 · Verbundene Regelformulare.** Vor Veröffentlichung alle blockierenden Verweise korrigieren. Balance getrennt von Struktur prüfen. Auch ein gültiger Entwurf braucht eine eigene Freigabe.

**JADV-127 · Isolierte Vorschau und Austausch.** Lokale Datei privat halten. Die Quellenangabe bezeichnet ein unterstütztes Format und belegt keine Urheberschaft. Externe Entwürfe und Rechte gesondert prüfen. Vor neuem Export vorhandene Kopien verschieben.

**JADV-128 · Gemeinsame Aktivierung und Rücknahme.** release_history mit story und quest sichern. Bei Konflikten lokale Kopie behalten, aktuellen Stand laden und erneut prüfen. Revision 0 bezeichnet das eingebaute Szenario.

### Referenzspiel und Prüfungen

**JADV-129 · Das Abenteuer auf der Drachenwiese.** Standardwiese für den Weg nutzen. JADV_OPEN_DRAGON_LOOT nur für die offene Variante einschalten und JADV_FRONTIER_BOSS im Grenzland für einen gesonderten gesperrten Versuch. Lastdaten in getrennten Datenbanken halten.

**JADV-130 · Nachvollziehbare Gegenbuchungen.** JADV_DIAGNOSTIC_DAYS und JADV_OPERATION_DAYS auf 1 bis 3650 setzen. Die stündliche Bereinigung erhält die dauerhafte Gegenbuchung. Unter Belege und Korrekturen Figuren-UUID, Sieg-UUID und Anlass eingeben. Bestätigung für die Vorschau leer lassen und mit deren Kennung erneut senden. Gesperrte Besitzfälle manuell untersuchen. Chat gesondert mit Anlass und höchstens 24 Stunden in UTC-Millisekunden abfragen. Keine Zugangsdaten oder Chattexte als Grund eintragen.

**JADV-131 · Kontrollierter Stopp und Wiederanlauf.** Über die Verwaltung stoppen. Bei Fehler Dienst abschirmen, Ursache beheben und vor Kopie der geschlossenen H2-Datei oder PostgreSQL-Dump erneut stoppen. Passenden Server, freigegebene Ressourcen und Originalnachweise erhalten. An getrenntem Ort wiederherstellen, Versionen, Guthaben, offene Stücke, Positionen und Restfristen prüfen. Fehlerhafte Migrationskopie zur Diagnose erhalten. Beim Start niemals Original ersetzen.

**JADV-132 · Lastmessung im Rollenspiel.** Nach dem Paketbau python3 -B scripts/check-accounts.py --rpg-load und scripts/check-database --rpg-load getrennt in sichtbarer Desktopsitzung starten. Client sichtbar halten. Einrichtung, Passwortprüfungen und Stopp liegen außerhalb des 15-Sekunden-Fensters. Testkopie getrennt von echten Spielerdaten halten. Jede Treiberzeile prüfen. Schon eine Wiederverbindung kann einen Termin kosten. Bei `workload=REDUCED` vor der Auswertung der Antwortzeiten die tatsächlichen `polls/s` und `reducedDevices` vergleichen. Nur `FULL` erreicht auf jeder simulierten Verbindung 20 Hz. Den sichtbaren Client getrennt messen.

**JADV-133 · Lokale Gesamtabnahme.** Getrennte Testordner, lokale Zugänge und pro Durchgang eine neue Datenbank verwenden. Zweitmonitorprüfung, Plattformabnahmen und Veröffentlichung gesondert beurteilen. Kapazität vor Festlegung einer Betriebsgrenze auf der Zielhardware messen. scripts/check-play in einer Shell ohne JADV_DB_* oder JADV_ACCOUNT_LEVEL starten. Exit 2 schützt Kontodaten. Für PostgreSQL mit scripts/check-database einen frischen Cluster anlegen. Zugangsdaten eines fehlgeschlagenen Laufs nicht wiederverwenden. Bei unbestätigtem Prozessende den Zugriff auf das erhaltene Testprofil beschränken. Bei unbestätigtem Ende steht der Pfad des erhaltenen Testprofils im Fehlerkanal. Erst alle Testprozesse prüfen und nach deren Ende ausschließlich diesen Testordner entfernen. Jeden für die Layoutprüfung gestarteten Prozess von außen auf 60 Sekunden begrenzen und beide Terminaldeskriptoren auch bei fehlgeschlagenem Start schließen.

### Server betreiben

**Serverbetrieb.** Nach Kontoanlage oder Zurücksetzen des Passworts das Einmalpasswort aus der Textantwort übernehmen und die Verwaltung erneut öffnen. Der Server sperrt alte Zugänge sofort und wiederholt ausstehende Sicherungen. Für eine ausstehende Sicherung das Passwort kein zweites Mal zurücksetzen. Nach dem Wechsel eines Einmalpassworts als Administrator die Benutzerverwaltung öffnen. Für eine Momentaufnahme neu laden. Verbindungen zählt offene Konto-WebSockets einschließlich Anmeldung, Spieler die aktiven Figuren, Pausiert die Figuren in der Rückkehrfrist, Magier die eingeschalteten Magiermodi. Instanzen zählt geladene Level mit je einer Instanz. Welt nennt das Startlevel der Installation. Bereiche summiert geladene Grundseiten aller Level und zählt jede zusammenhängende Karte einmal. Anfragen und Bytes erfassen binäre Anfrage-Antwort-Paare ohne Transportkopf. Heapbytes zeigt belegten JVM-Heap und Limit dessen Höchstwert. Schritte umfasst Sperrwartezeit, Fristprüfung, Simulation und Sicherung. Abstand misst das Intervall zwischen zwei Starts. Transaktionen schließt Verbindungsaufbau und Abschluss oder Rücknahme ein. Fehler zählt auch abgewiesene Transaktionen. Summen und Überschreitungen von 50 ms gelten seit dem Start. Die Perzentile in Millisekunden berücksichtigen je Reihe bis zu 6000 jüngste Messungen. Null ohne Messungen ist unbekannt.

**Anmeldelast.** Anmeldungen zeigt die belegten Prüfplätze, Maximum die Grenze vier und Wartende die geschätzte Warteschlangenlänge. Browser und Spiel teilen diese Plätze über alle Konten. Der Dienst nimmt zugleich bis zu 128 Versuche einschließlich der laufenden Prüfungen an. Weitere Anfragen weist er sofort ab. In der Warteschlange stehen bis zu fünf Sekunden für einen Platz zur Verfügung. Der Browser kann HTTP 503 und das Spiel „Dienst nicht verfügbar“ melden. Vor einem neuen Versuch kurz warten. Bei Wiederholung CPU-Last, wartende Anmeldungen, Poolbelegung und Schrittdauer vergleichen. Mehr JDBC-Verbindungen erhöhen die Zahl der Prüfplätze nicht.

Bei Problemen mit der Desktopanmeldung nur Schritt und Fehlerkategorie festhalten. Den Spielzugang unabhängig vom Webport prüfen. Vor der Prüfung der Poolzähler WebSocket-Adresse und Zertifikat kontrollieren. Private Namen, Formulareingaben und Zugangsdaten aus Supportprotokollen heraushalten.

Vor dem Stopp Wartung ankündigen, „Alle Spieler trennen“ auswählen und „Speichern und Server beenden“ drücken. Vor dem Kopieren der Daten Sicherungsbestätigung und Prozessende abwarten. Bei Speicherfehlern Datenbankzugriff, freien Platz und Protokoll prüfen, dann erneut versuchen. Nach dem Neustart ist eine neue Anmeldung nötig.

Die 15s-Zeilen filtern dieselben begrenzten Messreihen nach Abschlusszeit. Wege umfasst die Planung einschließlich direkter Routen. Kandidaten zählt Eingaben in persönliche Ansichten samt Ausrüstung. Sichtbar zählt Figuren und dargestellte Bodenobjekte. Sichtlinien umfasst tatsächliche Strahlprüfungen einschließlich Gelände. NPC und Stücke beschreiben die geladene Instanz. Vor dem ersten Eintritt kann der Bestand noch ungeladen sein. Für Intervallsummen zwei Ablesungen voneinander abziehen. Der lokale Lasttest nutzt einen sichtbaren Client und simulierte Gegenstellen. Vor Kapazitätserhöhungen auf der vorgesehenen Hardware wiederholen.

**Wiederherstellung üben.** Dienst stoppen und Prozessende abwarten. Original und datierte Sicherung getrennt behalten. Zugriff auf alle Kopien einschließlich Passwortprüfwerten, persönlicher Erkundung, Eingriffsprotokollen und hochgeladenen Inhalten beschränken. Serverstand, Weltkennung, Schemastand und Sicherungszeit notieren. Auf einem privaten Rechner mit lokalen Schnittstellen und freien Ports arbeiten.

Für die Wiederherstellungsübung eine saubere Shell verwenden. Geerbte Dienst-, Datenbank-, HTTP- und PostgreSQL-Einstellungen einschließlich `PGHOSTADDR`, `PGSERVICE` und `PGSERVICEFILE` entfernen. Für den Testserver ausschließlich das isolierte Ziel einrichten. `QUARKUS_HTTP_HOST` und `JADV_WEB_HOST` auf `127.0.0.1` setzen und `QUARKUS_HTTP_PORT` und `JADV_WEB_PORT` zwei verschiedene freie Ports zuweisen. Vor der Anmeldung Ziel, Ports und Bindung an Loopback prüfen. Bei Verweisen auf die Quelle abbrechen.

1. Für H2 die geschlossene .mv.db an einen freien Pfad kopieren. `JADV_DB_PROFILE=h2` exportieren und JADV_DB_PATH auf den neuen Basisnamen ohne Endung setzen. Bei PostgreSQL die Kennungen von Quellcluster und isoliertem Ziel gegen Sicherungsprotokoll und Zielplanung prüfen. Rechner und Ports prüfen. SOURCE_DB auf den reinen Datenbanknamen aus dem Sicherungsprotokoll setzen. Vor der Sicherung Cluster, Datenbank und Eigentümer prüfen. Bei jeder Abweichung abbrechen. Keine Verbindungszeichenfolge übergeben. Vor der Sicherung `umask 077` setzen. Ein neues Verzeichnis nur für das Betriebskonto anlegen (Modus 700) und dorthin wechseln. Bei vorhandener backup.dump abbrechen. Mit `pg_dump -h "$SOURCE_HOST" -p "$SOURCE_PORT" -U "$SOURCE_USER" -Fc -f backup.dump --dbname="${SOURCE_DB:?}"` sichern. Bei einem Fehler oder einer leeren neuen Datei abbrechen. Für die Übung eine isolierte Anwendungsrolle `RESTORE_USER` ohne `CREATEDB` oder Superuser-Rechte verwenden. Die getrennte Rolle `PROVISION_USER` muss Datenbanken anlegen und der Anwendungsrolle als Eigentümerin zuweisen dürfen. Erst nach erfolgreicher Sicherung mit `createdb -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$PROVISION_USER" --owner="$RESTORE_USER" jadv_copy` eine neue Datenbank anlegen. Nur nach erfolgreicher Neuanlage `pg_restore -h "$RESTORE_HOST" -p "$RESTORE_PORT" -U "$RESTORE_USER" --exit-on-error --single-transaction --no-owner --no-acl -d jadv_copy backup.dump` ausführen. Bei jedem Fehler abbrechen. Die isolierte Kopie gehört der Zielrolle und übernimmt keine ursprünglichen Rechtevergaben. `JADV_DB_PATH` entfernen. `JADV_DB_PROFILE=postgresql` und `JADV_DB_URL=jdbc:postgresql://<Zielrechner>:<Zielport>/jadv_copy` setzen. Für `JADV_DB_USER` die als `RESTORE_USER` eingesetzte eigene Anwendungsrolle verwenden. Deren Zielpasswort über die Geheimnisverwaltung als `JADV_DB_PASSWORD` bereitstellen. Vor dem Start mit diesen Zielzugangsdaten verbinden und Datenbank, Recht zur Schemaerstellung sowie Eigentum an beiden Schemas `accounts` und `game_world` und ihren Tabellen prüfen. Bei Abweichungen abbrechen.
2. Vor dem ersten Serverstart den dokumentierten Build und `SELECT version FROM accounts.schema_history ORDER BY version` der Kopie mit Sicherungsprotokoll und passender Version abgleichen. Nur lesend zugreifen. Bei Abweichungen oder fehlenden Belegen stoppen. Der Start kann Migrationen ausführen. Passenden Serverstand mit demselben JADV_ACCOUNT_LEVEL starten. Schemahistorie, Anmeldung, Rollen, Spielfigur, Ausrüstung, bekannte Felder und Fundfristen abgleichen. Ein neues Erstpasswort deutet auf einen falschen oder leeren Bestand hin. In diesem Fall stoppen und Pfade prüfen. Systemzeit vor dem Eintritt prüfen. Fällige Fundstellen liefern bei Rückkehr genau eine neue ID.
3. Das Original während der Prüfung außer Betrieb lassen. Im Ernstfall den akzeptierten Sicherungszeitpunkt dokumentieren und einen Server auf die geprüfte Kopie umstellen. Vorige Dateien bis zum erfolgreichen Abschluss aufheben. Für die Rückkehr zuerst stoppen und den erhaltenen Bestand mit passendem Serverstand auswählen. Spätere Änderungen müssen gesondert abgeglichen werden.

Falls die Datenbank eine Anfrage nicht bedienen kann, meldet die Weboberfläche HTTP 503. Bei Überlastung kann auch die Betriebsanzeige fehlen. Den Zugriff über eine gesonderte Datenbanksitzung prüfen. P60 prüft nach jedem Neustart beider Testprofile die eingestellte Grenze von zwei Plätzen.

Bei einem fehlgeschlagenen Gruppentest die erste Fehlermeldung und beide Prozessenden getrennt prüfen. Ein Fehler beim Beenden kann den ursprünglichen Fehler verdecken. Rohe VM-Berichte wegen möglicher Kontodaten und Umgebungseinstellungen lokal halten. P65 prüft diesen Pfad mit einem temporären Profil. Dafür kein produktives Konto verwenden.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](OPERATIONS.md) · [![DE](images/de.png) Deutsch](OPERATIONS_de.md)
