[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Dokumentation](README_de.md)

# Betrieb

## Inhalt

1. [Server lokal starten](#server-lokal-starten)
2. [Snapshot-Verzeichnis](#snapshot-verzeichnis)
3. [Desktop-Vorschau öffnen](#desktop-vorschau-öffnen)
4. [Offline-Weltwerkzeug ausführen](#offline-weltwerkzeug-ausführen)
5. [Einen Weltentwurf im Terminal bearbeiten](#einen-weltentwurf-im-terminal-bearbeiten)
6. [Einen Weltentwurf grafisch bearbeiten](#einen-weltentwurf-grafisch-bearbeiten)
7. [Mit zwei Profilen auf der Fundwiese spielen](#mit-zwei-profilen-auf-der-fundwiese-spielen)
8. [Entpacktes Desktop-Paket starten](#entpacktes-desktop-paket-starten)
9. [Lokale Konten nutzen](#lokale-konten-nutzen)
10. [Persönliche Sicht im Kontofenster öffnen](#persönliche-sicht-im-kontofenster-öffnen)
11. [Gruppen und Chat nutzen](#gruppen-und-chat-nutzen)
12. [Persönliche Quests auf dem lokalen Server prüfen](#persönliche-quests-auf-dem-lokalen-server-prüfen)
13. [Taschen, persönliches Lager und Ablagen verwalten](#taschen-persönliches-lager-und-ablagen-verwalten)
14. [Private Durchläufe lokal prüfen](#private-durchläufe-lokal-prüfen)
15. [Einzelserver mit Datenbank betreiben](#einzelserver-mit-datenbank-betreiben)
16. [Klasse, Ausbildung und persönliche Beute öffnen](#klasse-ausbildung-und-persönliche-beute-öffnen)
17. [Bestätigten Kampf verwenden](#bestätigten-kampf-verwenden)
18. [Referenzwelten lokal prüfen](#referenzwelten-lokal-prüfen)
19. [Verbundmodus auf PostgreSQL betreiben](#verbundmodus-auf-postgresql-betreiben)
20. [Weltstand veröffentlichen und Magierwerkzeuge nutzen](#weltstand-veröffentlichen-und-magierwerkzeuge-nutzen)
21. [Originalmodelle im Spiel prüfen](#originalmodelle-im-spiel-prüfen)

## Server lokal starten

JDK 25 verwenden. Auf macOS arm64 wählt der Wrapper das konfigurierte
Temurin 25.0.5.1+2. Im Projektverzeichnis ausführen.

```sh
./mvnw -B -ntp clean package
java -jar server/target/quarkus-app/quarkus-run.jar
```

Den Listener unter `127.0.0.1:8790` mit `curl -i http://127.0.0.1:8790/`
prüfen. HTTP 404 zeigt an, dass der Listener läuft. Bei belegtem Port den
Java-Aufruf mit `-Dquarkus.http.port=8791` vor `-jar` starten. Mit
Strg+C den eigenen Prozess beenden.

## Snapshot-Verzeichnis

Für lokale Dateizugriffe beim Java-Start
`-Djadventure.v2.persistence.directory=/pfad/zu/snapshots` vor `-jar`
setzen und das beschreibbare Verzeichnis vorab anlegen. Den Ordner zum
Sichern beim gestoppten Server kopieren. Für Tests ein leeres
temporäres Verzeichnis verwenden.

Besitzbuchungen verwenden zusätzlich die Datei `.possessions.json`. Darin liegen nach einer Handelsbuchung auch die bestätigten Wallet-, Markt- und Belegdaten sowie die Zuordnung zum ursprünglichen Auftrag.
Ein Snapshot-Verzeichnis immer als Ganzes sichern und wiederherstellen,
einschließlich dieser versteckten Datei. Den Server vor dem Kopieren
anhalten. Ein lokaler Serverprozess verwendet das Verzeichnis auf
einem Dateisystem, das atomare Dateiersetzung unterstützt. Einen
Schreibfehler über den ursprünglichen Auftrag mit derselben UUID
prüfen oder wiederholen. Einen bereits bestätigten Stand über den
ursprünglichen Beleg abgleichen. Die Prüfung deckt den Prozessneustart
ab. Wiederherstellung nach Strom- oder Hostausfall erfordert eigene Tests.
[P227](ACCEPTANCE_de.md#p227-besitzbuchung-prüfen)

## Desktop-Vorschau öffnen

Das konfigurierte JDK 25 in einer angemeldeten grafischen Sitzung auf
macOS arm64 verwenden. Im Projektverzeichnis den Client und die gemeinsame
Protokollbibliothek bauen und anschließend das Spielfenster öffnen.

```sh
./mvnw -B -ntp -pl client -am clean package
scripts/client-preview
```

Mit dem Mausrad zoomen, zum Verschieben die rechte Maustaste gedrückt
halten und ziehen, mit Pos1 die Ansicht wieder auf den Ausgangspunkt
zentrieren und mit Esc das Fenster schließen. Das Skript prüft die
Archive und verwendet ein temporäres Verzeichnis für das Profil und die
extrahierten nativen Bibliotheken. Konto- und Spielstanddateien fallen
hier nicht an. Wenn der Grafikkontext fehlschlägt, denselben Befehl in
einem Desktop-Terminal ausführen und seine Ausgabe prüfen.
[P229](ACCEPTANCE_de.md#p229-v1-desktop-vorschau-prüfen)

## Offline-Weltwerkzeug ausführen

Den Server im Projektverzeichnis mit JDK 25 paketieren. Auf einem
POSIX-System verwendet das Skript `scripts/world-folder` auf macOS
arm64 das konfigurierte Temurin. Auf anderen Systemen verwendet es ein
ausführbares `JAVA_HOME/bin/java` oder `java` aus `PATH`. Dort JDK 25
bereitstellen. Das Skript ruft das Werkzeug aus dem Serverpaket auf, ohne
den Listener zu starten.

```sh
./mvnw -B -ntp -pl server -am package
scripts/world-folder validate server/src/test/resources/world-folder
```

Für Schreibbefehle ein unbenutztes Verzeichnis außerhalb der Eingabewelten
wählen. Das Dateisystem seines Elternverzeichnisses muss atomares
Ersetzen von Verzeichnissen unterstützen. Bei einem Fehler nennt das
Werkzeug Pfad, ungültigen Bezug oder Größengrenze. Die Eingabewelten als
Sicherung behalten und die Ausgabekopie vor ihrer Übernahme vergleichen.
[P246](ACCEPTANCE_de.md#p246-offline-weltordner-prüfen)

## Einen Weltentwurf im Terminal bearbeiten

Baue aus dem Projektstamm zuerst das Server- und Clientpaket. Verwende dann
im Terminal zum Beispiel `scripts/world-folder edit server/src/test/resources/editor-world`.
`list`, `show ID` und `view map:river-yard 0 0` zeigen Definitionen, lokale und
wirksame Attribute, Gelände und Platzierungen. `apply server/src/test/resources/editor-changes.json`
übernimmt die geprüften Beispieländerungen. `undo` und `redo` bewegen den
Entwurf durch gespeicherte Bearbeitungsschritte. Ein abgelehnter Schritt
lässt die letzte gültige Fassung zur weiteren Bearbeitung geöffnet.
`save /path/to/candidate` schreibt einen neuen Ordner außerhalb der Eingaben.
`quit` beendet die Sitzung. Öffne den gespeicherten Ordner oder seine
`World.json` anschließend erneut. `world-folder new NEW_WORLD map:KEY WIDTH HEIGHT`
legt einen leeren Kartenentwurf an.

```sh
scripts/world-folder balance server/src/test/resources/editor-world /path/to/candidate
scripts/world-folder fight /path/to/candidate map:river-yard lookout fox 5 770 1 item:practice-blade
scripts/world-folder preview /path/to/candidate map:river-yard lookout 8793
```

Öffne anschließend `scripts/client-account 8793`. Für das native Fenster
starte `JADV_DESKTOP_PREFERENCES=/path/to/preview/desktop.properties scripts/client-account 8793 --personal`
mit dem in der Probe genannten temporären Verzeichnis. Schließe das Fenster
vor dem Probeprozess. Registriere eine Testfigur und tritt bei `lookout` ein. Die auf dem Terminal genannte Adminpasswortdatei gehört
zum separaten Probeprozess. Beende ihn mit Ctrl+C. Ein belegter Port oder
versperrter Einstieg wird gemeldet. Wähle dafür einen freien Port oder
korrigiere den Einstieg im Entwurf. Der Prozess räumt seinen temporären
Stand beim regulären Beenden auf. Inhalte werden weiterhin gesondert offline
freigegeben. [P247](ACCEPTANCE_de.md#p247-den-welteditor-und-die-isolierte-spielprobe-prüfen)

## Einen Weltentwurf grafisch bearbeiten

Starte das Offline-Werkzeug des gebauten Servers im Projektstamm in
einer grafischen Sitzung.

```sh
scripts/world-folder graphical server/src/test/resources/graphical-world
```

Öffne über **Open world…** einen Weltordner oder dessen `World.json`.
Wähle die Karte und ein Bauteil. Mit **Place stock piece** platzierst du es
auf der angeklickten Rasterzelle. Wähle mit **Select cell** eine Zelle und
dann den Eintrag in der Platzierungsliste. Drehe oder entferne ihn oder
wähle **Move selected piece** und klicke auf die Zielzelle. **Paint terrain**
ändert ein Rechteck von Ecke zu Ecke mit einem geprüften Arbeitsschritt.
Chunkgrenzen und die Statuszeile zeigen die genauen Koordinaten.

**Show** blendet die Ebene ein oder aus. **Lock** schützt sie bei direkten
Rasteränderungen. Ein Geländepinsel wirkt auf die Bewegung. Dafür müssen
**Terrain** und **Collision** entsperrt sein. Die Katalogteile bestimmen
das Aussehen. Die Kollisionsanzeige unterscheidet versperrtes Gelände, fehlende
Chunks und bei einer frischen Probe geschlossene Tore. **Apply definition edits…** akzeptiert
die Bearbeitungsdatei des Terminalwerkzeugs für andere Definitionen als
Karten. **Import checked world…**, **Undo** und **Redo** verwenden den
gemeinsamen Projektverlauf. Abgelehnte Änderungen erhalten den letzten
geprüften Entwurf.

Wähle **Export copy…** und gib einen neuen Ordner außerhalb der Eingaben
an. Öffne diese Kopie erneut und prüfe das gespeicherte Raster. Für die
Spielprobe des zuletzt geöffneten oder exportierten Ordners wähle
Einstieg und freien Port und danach **Start saved preview**. Folge den Hinweisen im Terminal und öffne den
regulären Client wie bei der Terminalprobe. Alternativ starte
`scripts/world-folder preview` mit der exportierten Kopie.
**Stop preview** räumt die temporären Daten auf. Die Aktivierung erfolgt
über die separate Offline-Freigabe.
[P260](ACCEPTANCE_de.md#p260-den-grafischen-welteditor-prüfen)

Zeige die zwei reproduzierbaren Bewegungsszenarien mit `scripts/world-folder movement` an. Wiederhole einen gewählten Fall mit derselben Figur und demselben Seed, um die bestätigten Zellen zu vergleichen. Jeder Lauf startet eine eigene isolierte Welt. [P264](ACCEPTANCE_de.md#p264-lokale-bewegungsszenarien-wiederholen)

Öffne **Definitions and balancing…** und wähle im Projektbaum den
Definitionstyp. Öffne eine Vorlage im Reiter. **Open linked definition**
öffnet aus einem geerbten Feld oder der Zeile **extends** die Elternvorlage
in einem zweiten Reiter. Der Vergleich zeigt lokales und wirksames JSON,
die Adresse der zuständigen Definition und ihre Herkunft. **Reset local
value** stellt bei gültigem Ergebnis den geerbten Wert wieder her.
**Rename…** aktualisiert typisierte Verweise in einem rücknehmbaren
Schritt. Im Feld **definitions** des Questkatalogs stehen Quest- und
Dialogdaten zur Bearbeitung bereit.

Öffne bei einem NPC **Balance and preview…**. Sperre feste Achsen, ändere
einen ganzzahligen Wert innerhalb seiner Grenzen und wähle **Apply checked
allocation**. Die Anwendung prüft Grenzen und Kosten des registrierten
Verhaltens, bevor sie den Entwurf übernimmt. **Reload checked allocation**
verwirft einen ausstehenden Vorschlag. Wähle Begegnung, Einstieg, Klasse,
Ausrüstung, Stufe und Seed für **Run isolated trial**. Der Bericht
zeigt die mit der Ausrüstung aufgelöste Technik und die bestätigten
Ausführungen. **class-starter** lädt die tatsächliche Klassenausrüstung.
**Open native animal preview** öffnet mit dem gebauten Client die
gewählte Animationsphase samt Fortschritt, Bodenlinie, Kollisionsgrenze
einer Zelle und in **HIT** dem Treffermarker. Eine fehlende Zuordnung
nennt Tierart und Phase.

Ändert sich die geöffnete Welt oder ein im aktuellen Entwurf verwendeter
Import von außen,
meldet **Export copy…** die Quelle und bricht den Export ab. Der geprüfte
Entwurf und sein Verlauf bleiben verfügbar. Die Rücknahme eines Imports
entfernt die zugehörige Versionsprüfung. Der Ordner bleibt vor Exporten
geschützt. Stelle eine benötigte Quelle für einen
erneuten Export wieder her oder gleiche die Fassungen mit dem
Terminalwerkzeug ab.
[P262](ACCEPTANCE_de.md#p262-grafische-definitionen-und-balancing-prüfen)

## Mit zwei Profilen auf der Fundwiese spielen

JDK 25 und eine angemeldete grafische Sitzung unter macOS arm64 verwenden.
Zum ersten Start ein leeres, beschreibbares Verzeichnis für die Fundwiese
anlegen. Nach dem Paketieren den Server in einem Terminal starten.

```sh
./mvnw -B -ntp clean package
meadow=$(mktemp -d)
java -Djadventure.v2.meadow.enabled=true -Djadventure.v2.persistence.directory="$meadow" \
  -jar server/target/quarkus-app/quarkus-run.jar
```

Robin und Mira in jeweils einem weiteren Terminal öffnen.

```sh
scripts/client-preview --meadow Robin 8790
scripts/client-preview --meadow Mira 8790
```

Robin ist türkis, Mira magenta. Orange Markierungen zeigen Schilde auf
dem Boden oder am Arm. Auf freie Felder links klicken, um dorthin zu
gehen. Auf ein Bodenstück links klicken, um es aus der eigenen Zelle
oder über eine Zellkante aufzunehmen. Mit E den ersten getragenen Schild
ausrüsten. Mausrad, rechte Maustaste mit Ziehen und Pos1 steuern die
Kamera. Der Fenstertitel meldet Profil und Auftragsstatus. Mit Esc den
bestätigten Aufenthalt beenden. Nach dem Serverstopp beim nächsten
Start erneut denselben Snapshot-Pfad setzen, um die Partie fortzusetzen.

[P230](ACCEPTANCE_de.md#p230-zwei-lokale-desktopprofile-prüfen)


## Entpacktes Desktop-Paket starten

Entpacke das Archiv für macOS arm64, Linux x64 oder Windows x64. Lasse
Starter, `app`, `runtime` und `server` zusammen. Starte im entpackten
Ordner unter macOS oder Linux `./jadventure --account 8790`, unter Windows
`jadventure.cmd --account 8790`. Der Starter verwendet das beigefügte
Java und verbindet sich mit dem separat aktivierten lokalen Kontoserver.
Ein Profilpfad nach der Portnummer wählt eine separate Einstellungsdatei
für die Probe.

`./jadventure --meadow` beziehungsweise `jadventure.cmd --meadow` öffnet
einen temporären Loopback-Server und zwei lokale Figuren. Nach dem
Schließen beider Fenster werden Server und temporärer Spielstand
freigegeben. Starte unter Linux aus einer erreichbaren X11- oder
Wayland-Sitzung. [P268](ACCEPTANCE_de.md#p268-portable-desktop-pakete-prüfen)

## Lokale Konten nutzen

Erstelle ein privates Snapshot-Verzeichnis mit Modus `0700` und eine reguläre Datei mit Modus `0600` für das erste Admin-Passwort. Schreibe 12 bis 128 Zeichen als einzelne Zeile hinein. Starte den gebauten Server mit diesen zusätzlichen Eigenschaften.

```sh
java -Djadventure.v2.accounts.enabled=true \
  -Djadventure.v2.accounts.bootstrap-file=/private/jadv/initial-password \
  -Djadventure.v2.persistence.directory=/private/jadv/snapshots \
  -jar server/target/quarkus-app/quarkus-run.jar
```

Öffne `http://127.0.0.1:8790/account`, melde dich als `admin` an und ändere das erste Passwort. Sobald der Server das Kontoregister angelegt hat, kannst du die Initialdatei entfernen und den nächsten Start ohne diese Dateieigenschaft konfigurieren. Verwende den Browser für die Kontoverwaltung und `scripts/client-account 8790` für die Spielverbindung. Sicherungen des privaten Verzeichnisses umfassen Konten, Figuren und Besitzbelege. Betreibe diesen HTTP-Modus unmittelbar auf IPv4-Loopback mit deaktiviertem Vorführmodus.

Für die Beispielreise öffne die Spielverbindung, wähle deine Figur und betrete die Fundwiese. Navigiere mit `move` zu Zelle `5,1`. Gib nach bestätigter Bewegung `travel` und dann `zone:fundwiese/zum-uebungsplatz` ein. Bewahre die angezeigte UUID bei einem Antwortverlust auf. Nach Wiederverbindung liefert `travel-receipt` den ursprünglichen Beleg. Sichere das Reisejournal zusammen mit der restlichen Snapshot-Ablage. Wenn ein Zieltor nach einem Neustart geschlossen ist, kann der Server die Figur auf einer geprüften freien Zelle derselben Zone aufnehmen. Der Beleg zeigt weiterhin die ursprünglich bestätigte Ankunft.

Verlasse im Einzelserverbetrieb mit der Figur zuerst die Welt. Wähle im Browser „Löschen vormerken“ und danach „Endgültig löschen“ für dieselbe Figur. Die Konsole zeigt nach `delete-preview` die Auftrags-UUID an. Gib bei `delete-confirm` dieselbe Figuren-UUID und die angezeigte Auftrags-UUID an. Für eine erneute Abfrage nach unterbrochener Bestätigung verwende dieselben IDs. Die Sicherung muss `.possessions.json` umfassen. Diese Datei enthält auch die dauerhaft wirksamen Löschmarken und Belege.

[P240](ACCEPTANCE_de.md#p240-öffentliche-übergänge-prüfen) · [P231](ACCEPTANCE_de.md#p231-lokale-konten-und-sitzungen-prüfen) · [P255](ACCEPTANCE_de.md#p255-figurenlöschung-und-sitzungsbereinigung-prüfen)

### Sammelstellen und Schmiedeserien prüfen

Am erreichbaren öffentlichen Kontakt meldet **SITE** die Fassung der
Sammelstelle, Werkzeug, Material und gemeinsamen Restbestand. Im
mitgelieferten Beispiel liegt `erzader` bei **schmiede** in
`zone:uebungsplatz`. Ein **GATHER**-Auftrag verwendet diese Fassung,
die genaue Kennung des getragenen Werkzeugs und die aktuelle
Inventarrevision. Figuren können die letzte Einheit vorbereiten.
Der erste gültige Abschluss erhält sie.

Eine Serie beginnt mit Rezept, ausgewähltem Werkzeug, neuer Serien-UUID
und der ersten Ordnungsnummer. Jede weitere Einheit braucht einen neuen
Auftrag und die aktuelle Inventarrevision. Schließe ab der gemeldeten
Fälligkeit ab. Eine verfrühte Anfrage erhält die Reservierung. Ein Abbruch
muss Auftrag, Serie, Einheit und Gesamtzahl treffen. Bereite nach einem
Abbruch dieselbe Einheit mit einem neuen Auftrag vor. Frage bei
Antwortverlust zuerst den Originalbeleg ab. Prüfe bei neuer Fassung
oder fehlender Erfahrung das aktuelle Rezept.
[P267](ACCEPTANCE_de.md#p267-sammelstellen-und-schmiedeserien-prüfen)

## Persönliche Sicht im Kontofenster öffnen

Starte den lokalen Kontomodus wie oben beschrieben. Öffne anschließend
in einer grafischen macOS-arm64-Sitzung ein Terminal.

```sh
scripts/client-account 8790 --personal
```

Melde dich im nativen Fenster an. **Verbinden** prüft einen lokalen Port,
`localhost:PORT` oder `127.0.0.1:PORT`. Bei Adress-, Verbindungs- und
Anmeldefehlern bleibt der registrierte Server ausgewählt.
**Registrierten Server wechseln** blättert durch registrierte Server.

Wähle eine Figur, betrachte ihre drehende 3D-Vorschau und wähle
**Mit … eintreten**. **Neue Figur** zeigt männliche und weibliche Formen
für Mensch und Ork. Über **Registrieren** legst du bei geöffneter
Registrierung ein lokales Konto an. In der eigenen Figurenwahl stehen
**Passwort ändern** und **Abmelden** bereit. **Kontoverwaltung** öffnet
für Administratoren eine separate Auskunft. Gib den Kontonamen für die
Anzeige der verfügbaren Figurennamen und Rassen ein.

Bei bestehender Verbindung bestätigst du das konkrete Angebot über
**Diese Sitzung übernehmen**. Nach Verbindungsverlust zeigt der Desktop
den Wiederaufnahmeversuch und die verbleibenden Sekunden. Bei Erfolg
öffnet er dieselbe Figur. **Abbrechen und neu anmelden** beendet den
Versuch. Bei einem endgültigen Fehler kehrt der Desktop zur Anmeldung
am ausgewählten Server zurück. Wenn die Antwort auf einen bestätigten
Spielauftrag fehlt, frage seinen Originalbeleg ab.

Klicke auf eine identifizierte Figur, um sie auszuwählen. Ein Klick
oder ein Rechtsklick ohne Ziehen auf überlagerte Figuren öffnet die
Auswahl. Klicke auf eine Zeile oder wähle sie mit den Pfeiltasten und
Eingabe. Zeilennummern unterscheiden gleichnamige Figuren. Der
Zielring markiert die hervorgehobene Figur. Escape schließt die Auswahl.
Tab wechselt zwischen aktuell
identifizierten Zielen. Mit A oder **Annähern** näherst du dich dem
gewählten Ziel. Klicke auf freien Boden zum Gehen oder auf ein sichtbares
Stück zum Aufnehmen. G spielt eine lokale Kampfgeste ab.

Öffne **Karte** über **Ansicht**. Die Karte hebt die bestätigte Figur
hervor. Aktuell beobachtete Felder sind farbig, erinnerte Felder grau
und unbekannte oder verdrängte Felder dunkel. Ein Klick auf ein bekanntes
Feld setzt den Kamerablick dorthin. Rechtsziehen im Spielfeld schwenkt
den Blick. Pos1 oder **Zur Figur** nimmt den Folgemodus wieder auf.
Das Mausrad zoomt von 50 bis 150 Prozent im Folgemodus um die Figur
und in freier Ansicht um den Bodenpunkt am Zeiger. Kamerabedienung
erhält den bestätigten Laufweg und die Erkundung der Figur. Nach einem
Sichtverlust stellt die nächste gefilterte Basis die Karte wieder her.
Wähle ein Ziel anschließend erneut.

Eingaben in Werkzeugen bleiben dort. Außerhalb der Auswahl schließt
Escape zuerst **Ansicht**, löst dann den Werkzeugfokus oder öffnet die
Figurenwahl. **Zur Figurenwahl** kehrt direkt zurück. Die
Schließen-Schaltfläche beendet die Verbindung.

Öffne **Ansicht**, um Werkzeuge einzeln zu öffnen, zu fokussieren oder
zu schließen. **Charakter** zeigt die eigene bestätigte Figur,
**Umgebung** deren aktuell sichtbare Objekte und **Ereignisse** die
letzten Rückmeldungen des aktuellen Besuchs. Diese Werkzeuge und
**Ausrüstung** und **Karte** sind zunächst ausgeblendet. Setze den
Fokus für **Inventar**, **Ziel**, **Status** und **Ausrüstung** über
**Ansicht**. Scrolle für weitere getragene Stücke in **Inventar**.
**Anlegen** schickt einen Ausrüstungsauftrag. **Ausrüstung** zeigt die
bestätigten Plätze und die Kurzkennungen der angelegten Stücke. Lege
Stiefel, Reisemantel oder Robe über **Inventar** oder **Taschen** an.
Der Server belegt **Füße**, **Rücken** oder **Brust**. Beim Austausch
kehrt das vorherige Kleidungsstück ins Inventar zurück.

Figurenwahl und Spielfeld zeigen die bestätigte Körperform von Mensch
oder Ork und das dauerhafte Klassenmerkmal. Dolch und Robe zeigen
Qualitätsdetails, wenn die persönliche Sicht sie freigibt. Ohne
verwendbares Modelldetail hat ein sichtbarer Fund weiterhin seine
Grundform und lässt sich wie gewohnt aufnehmen.

Wähle **Links**, **Rechts** oder **Unten** zum Andocken. Wähle **Frei**
und ziehe den Titel, um das Werkzeug über dem Spielfeld abzulegen.
Über **Ansicht** änderst du Größe oder Deckkraft, klappst ein Werkzeug
ein oder gruppierst Werkzeuge an derselben Seite. Wähle einen Reiter,
um das Werkzeug einer Gruppe zu wechseln. Angedockte Werkzeuge
verkleinern die Kamerafläche. Frei platzierte Werkzeuge erhalten sie
und fangen auch bei geringer Deckkraft Zeigereingaben in ihrer eigenen
Fläche ab. Wird das Fenster kleiner, bleiben ihre Titel erreichbar.

**Zurücksetzen** stellt die Anordnung des ausgewählten Servers und
der Figur wieder her. Sichere `$HOME/.config/jadventure-v2/desktop.properties`
bei geschlossenen Clients, um alle Anordnungen zu behalten. Mit
`JADV_DESKTOP_PREFERENCES` wählst du eine separate Datei. Fenster
derselben Datei führen Profiländerungen unter der benachbarten
`.lock`-Datei zusammen. Zugangsdaten bleiben im Arbeitsspeicher. Sichere
`exploration~*.json` bei gestopptem Server, um die Erkundung zu behalten.

Nach dem Eintritt empfängt der Desktop auch im Stand persönliche
Sichtänderungen des Servers. Bei Verlust der aktuellen Basis bleibt
die Sicht leer, bis der Server eine neue gefilterte Basis sendet.
Ältere Kontoprofile fragen ihre Sichten weiterhin ab.

[P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen) · [P232](ACCEPTANCE_de.md#p232-persönliche-sicht-und-neuabgleich-prüfen) · [P259](ACCEPTANCE_de.md#p259-serverseitig-zugestellte-persönliche-sichten-prüfen)

## Gruppen und Chat nutzen

Im [persönlichen Kontofenster](#persönliche-sicht-im-kontofenster-öffnen)
steht **Gruppe** bei neuen Profilen links und der kompakte **Chat**
unten. Bestehende Profile behalten ihre Anordnung. Über **Ansicht**
kannst du beide Werkzeuge einzeln öffnen, verschieben und schließen.

Gib in **Gruppe** einen vollständigen Figurennamen ein und wähle
**Einladen**. Die eingeladene Figur kann das aktuelle Angebot
**Annehmen** oder **Ablehnen**. Wähle **Verlassen**, um aus deiner
Gruppe auszutreten. Bei Entzug oder fehlgeschlagener Aktualisierung
verschwinden alte Angebote und Gruppenaktionen bis zur nächsten
freigegebenen Ansicht.

Wähle im **Chat** den Kanal **Lokal**, **Gruppe** oder **Direkt**.
Gib bei **Direkt** in **Empfänger** den vollständigen Figurennamen ein.
Schreibe in **Nachricht** und drücke die Eingabetaste oder wähle
**Senden**. Tab wechselt zwischen sichtbaren Textfeldern. Escape
verlässt das Textfeld ohne zu senden. Während der Texteingabe bleiben
Spielkürzel inaktiv. Scrolle für frühere Meldungen desselben Besuchs.
Der Desktop zeigt Zeichen außerhalb seines Schriftatlas als Punkte an.
Beim Versand bleibt der eingegebene Text erhalten.

Wähle **Ignorieren** für den genauen Namen in **Empfänger**.
**Erlauben** hebt die gespeicherte Sperre auf. Vergrößere den Chat
über **Ansicht**, wenn die Breite dafür nicht ausreicht. Der Server berücksichtigt
die Ignorierliste bei der Zustellung. Die eigene Nachricht im Chat
bestätigt die Annahme durch den Server. Ein Empfänger, der die Figur
ignoriert, erhält keine Kopie. Ist die Warteschlange voll oder lehnt
der Server die Eingabe ab, lies die Rückmeldung und sende den
erhaltenen Entwurf bei Bedarf erneut. Nach erneutem Eintritt oder
Wiederaufnahme ist die Unterhaltung leer. Die Ignorierliste wirkt weiter.

Wähle für den Ablauf am Terminal `social` in der Kontokonsole. Mit `invite` und einem vollständigen Figurennamen erzeugst du ein Angebot. Die eingeladene Figur liest es mit `read` und bestätigt die angezeigte UUID mit `accept`. Gib die Position mit `share` frei, damit ein Mitglied mit `follow` folgen kann. `unshare` widerruft den Hinweis und die Bewegung. `chat` öffnet die Kanalauswahl und den Nachrichtentext. Wähle `read` zum Abruf neu eingegangener Meldungen. `retry` wiederholt einen im Client verbliebenen Entwurf. Sichere das Snapshot-Verzeichnis, um die Ignorierliste der Figur zu behalten.

[P239](ACCEPTANCE_de.md#p239-gruppen-und-chat-prüfen)

## Persönliche Quests auf dem lokalen Server prüfen

Wähle im [persönlichen Kontofenster](#persönliche-sicht-im-kontofenster-öffnen)
eine persönlich identifizierte Nichtspielerfigur und klicke in
ihrer Nähe auf **Sprechen**. Wähle eine Antwort für die Vorschau.
Prüfe Aufgabe oder Abgabe, Frist und Folgen vor **Bestätigen**.
**Verwerfen** beendet einen unbestätigten Vorschlag. Wähle nach
einem Lesefehler oder Kontaktwechsel die aktuelle Figur erneut.

Öffne **Journal**, **Aufgaben** und **Fraktionen** einzeln über
**Ansicht**. Das **Journal** zeigt bestätigten Fortschritt und
Fristen. **Anheften** und **Lösen** gelten für den ausgewählten
Durchlauf. Prüfe vor dem **Abbruch** die Vorschau. **Aufgaben**
zeigt nach der Anmeldung deine angehefteten Ziele und grobe
Hinweise als Text. In **Fraktionen** kannst du durch den
bekannten Ruf blättern.

Gibt der Server eine genaue, im persönlichen Kartenausschnitt
bekannte Zelle frei, markiert **Karte** sie mit einer Raute. Ein
eigener goldener Ring kennzeichnet persönlich identifizierte
Lieferanten für unerfüllte Ziele. Bei Entzug des Hinweises oder der
Sicht verschwinden die Markierungen. Geht eine Bestätigung verloren,
behalte ihre Auftrags-UUID. Öffne **Beleg suchen**, trage sie unter
**Belegkennung** ein und wähle **Beleg lesen**. Nach Wiederverbindung
kann dieselbe Figur den Originalbeleg lesen.

Mitgliedsrang und Fraktionsruf bestimmen, welche Optionen ein Kontakt anbietet. Die Abgabe in Erlenbrunn bestätigt Mitgliedsrang eins für die anwesende Figur und schaltet den Mitgliederpreis des Übungsschilds frei.
Öffne nach einer Änderung Dialog oder Warenkorb erneut und prüfe den aktuellen
Preis. Ein örtlicher Vorfall kann Handel und Dialoge bei der beteiligten
Fraktion sperren. Über den privaten Marktvertrag lässt sich der genaue Vorfall
ermitteln und bei einem erreichbaren Händler der Fraktion eine Vorschau für den
Ausgleich anfordern. Die Zahlung beendet den ausgewählten Vorfall. Der
Originalbeleg lässt sich über seine Auftrags-UUID lesen.
[P265](ACCEPTANCE_de.md#p265-fraktionsbedingungen-preise-und-ausgleich-prüfen)

Starte die separate Prüfprobe aus dem Projektordner. Sie verwendet einen
freien Loopback-Port und ein eigenes Snapshot-Verzeichnis.

```sh
./mvnw -o -B -ntp clean package
scripts/check-quest-account
scripts/check-quest-account --desktop
```

Erwarte `QUEST_ACCOUNT_P244_OK` und `QUEST_ACCOUNT_RESTART_OK`. Sichere
Quests, Fraktionsruf und Erfahrung mit dem vollständigen Snapshot-Ordner
bei gestopptem Server. Dazu gehört `.possessions.json`. Der Server verwendet den gebündelten
Questkatalog. Ein vorhandener `quest-catalog~world.json` kann ihn
bei gestopptem Server für einen Durchlauf ersetzen. Der Prüfablauf installiert seine
synthetischen Definitionen ausschließlich im temporären Verzeichnis.

[P244](ACCEPTANCE_de.md#p244-persönliche-quests-prüfen)

## Taschen, persönliches Lager und Ablagen verwalten

Öffne im [persönlichen Kontofenster](#persönliche-sicht-im-kontofenster-öffnen)
**Taschen**, **Werte**, **Effekte** oder **Kurzbefehle** einzeln über
**Ansicht**. Mit **Weiter** erreichst du die nächste Werkzeuggruppe.
Die vier Werkzeuge öffnen zuerst frei verschiebbar. **Taschen** zeigt
den bestätigten Bestand, die angelegten
Behälter und die aktuelle Traglast. Eine freigegebene Qualität hat
einen Namen, eine Farbe und eine römische Ziffer. **Werte** zeigt
eigene Ressourcen und effektive Attribute. **Effekte** zeigt eigene
aktuelle Effekte, Restdauer und freigegebene Quellen.

Wähle in **Taschen** eine genaue Stückzeile oder ziehe das Stück mit
gedrückter linker Maustaste zum Ziel. Fokussiere für die Tastatur
**Taschen** und wähle Stück und Ziel mit Pfeiltasten, Tab und Eingabe.
Beide Wege verwenden die Revision vom Beginn der Auswahl. Ändert sie
sich, wähle das aktuelle Stück erneut. **Ablegen** und **Zerstören**
verlangen eine gesonderte Bestätigung.

Wähle in **Kurzbefehle** eine Taste von F1 bis F12 und ein Stück.
**Stück** hinterlegt die genaue UUID. **Typ** erlaubt ausdrücklich
das Anlegen eines passenden eigenen Stücks, das aktuell angelegt werden
kann. **Lösen** entfernt die Bindung. Jede Figur hat
je Server eine eigene gespeicherte Belegung. Ein verlorenes Einzelstück
bleibt als unverfügbar sichtbar. Während der Texteingabe lösen
Funktionstasten keinen Kurzbefehl aus.

Starte bei laufendem lokalen Kontomodus die Konsole mit
`scripts/client-account 8790`. Melde dich an, wähle deine Figur und
betritt das Spiel. `inventory` zeigt die bestätigte Inventarversion,
Gewicht, Lagerzugang, Stück-UUIDs, Tascheninhalte und Ausrüstungssätze.
Gib die angezeigte Version beim Ändern an. Hat eine andere Buchung die
Version geändert, rufe erneut `inventory` auf.

Verwende `equipBag` mit der UUID einer mitgeführten Tasche und einem
Platz von `BAG_1` bis `BAG_4`. Gib beim Ein- und Auspacken mit
`pack` und `unpack` Stück-UUID und angelegte Taschen-UUID an. Leere
die Tasche vor `unequipBag`. Ein Köcher nimmt Munition auf. Ein
Tragepack reduziert die Masse seiner einzelnen Inhalte. Mit `store`
und `retrieve` verwendest du das persönliche Lager außerhalb des
Kampfes höchstens ein Feld vom offenen Lagerkontakt entfernt. Auf der
Fundwiese gibt es am Start einen Kontakt.

An einem erreichbaren Lagerkontakt speichert `gearSave` die aktuell
angelegten Stücke unter einem Namen. `gearApply` wechselt außerhalb
des Kampfes zu diesem Satz. Fehlende Stücke oder unvereinbare Plätze
verhindern den Wechsel. `inventory` markiert passende Sätze als
angelegt.

Wähle `drop` oder `destroy` und bestätige den möglichen Verlust mit
`ja`. `receipt` liest über die ursprüngliche Auftrags-UUID die
bestätigte Entscheidung. Eine freiwillige Ablage ist 30 Sekunden lang
nur für den Eigentümer, dann bis 15 Minuten nach der Ablage öffentlich
verfügbar. Beide Fristen überdauern einen Neustart. Abgelaufene Stücke
verschwinden sofort aus der Sicht und werden im aktiven Bereich
dauerhaft entfernt. Sichere bei gestopptem Server das ganze private
Snapshot-Verzeichnis, um Inventare und Bodenfristen zu erhalten.

[P253](ACCEPTANCE_de.md#p253-traglast-lager-und-ablageschutz-prüfen)

### Handel, Werkstatt und Reise

Wähle einen sichtbaren Händler und öffne **Handel**. Wähle einen Kauf,
Rückkauf oder ein Stück aus **Verkaufen**. Der Server zeigt den Preis für
das genaue Stück. Prüfe den Preis und wähle **Bestätigen**. Wähle eine
andere sichtbare Figur für **Tausch**. Die Gegenseite öffnet **Tausch**,
um den Vorschlag zu lesen. Wähle deine Stücke und Münzen und speichere das
Angebot. Beide stimmen derselben Revision zu. Danach kann einer von beiden
buchen. Ein neues Angebot zieht beide Zustimmungen zurück.

Öffne **Werkstatt** an der Arbeitsstelle und prüfe das benannte Rezept
oder die Sammelstelle. Lies das Material, das Werkzeug und die Mindestübung.
Wähle das genaue Werkzeug und bestätige erst nach Ablauf der angezeigten
Wartezeit. **Abbrechen** zieht die offene Vorbereitung zurück. Bei **Reise**
wählst du den verfügbaren Ausgang an deinem Standort. Prüfe Zielzelle und
Preis vor der Bestätigung. Während der Reise warten Spielfeld und Figurenwahl
auf die bestätigte Ankunft. Liefert der Server den endgültigen Beleg ohne
aktiven Besuch, zeigt das Werkzeug den Originalbeleg und gibt über
**Zur Figurenwahl** die angemeldete Auswahl wieder frei.

Unter **Belege** wählst du den Vorgang und liest den Originalbeleg mit der
Auftrags-ID. Das Fenster merkt sich die letzte ID je Figur und Vorgang.

### Aufwertungen und Gegenstände vergleichen

Die Konto-Konsole nimmt über `play` die generierten Werkstattbefehle an.
`craft { operation: COMPARE piece: "<Stück-ID>" }` prüft eigene Stücke.
Für andere Angebote verwende die ausgeschriebene Quelle und Kennung aus
deren bestätigter Ansicht. Vergleiche beide Ringplätze und die Plätze, die
beim Wechsel gemeinsam belegt werden. Eine ruhende Verzauberung zeigt
ihre Stufen- und Attributbedingung. Waffe und eingesetzter Stein bleiben als genaue Stücke identifizierbar.

Fordere bei Steinwahl oder Austausch mit `UPGRADE_PREVIEW` eine Vorschau
an. Übermittle bei `BEGIN` dieselben Eingaben und `upgrade_preview`.
Beim Wechsel kehrt der ursprüngliche Stein ins Inventar zurück. Der
Rückkauf erhält die Waffe zusammen mit dem eingesetzten Stein. Privat
zugesagter Questlohn erscheint nach erfolgreicher Abgabe im Beutefach.
Ändere die Wertetabelle offline und aktiviere sie mit dem nächsten Start.


## Private Durchläufe lokal prüfen


Starte die Prüfprobe für den Einzelserver aus dem Projektordner. Sie verwendet
einen freien Loopback-Port, eigene Testkonten und einen temporären Weltordner.

```sh
./mvnw -o -B -ntp clean package
scripts/check-private-run-account
```

Erwarte `RUN_ACCOUNT_P241_OK` und `RUN_ACCOUNT_RESTART_OK`. Sichere den
gesamten Snapshot-Ordner mit angehaltenem Server, einschließlich
`.possessions.json`. Diese Datei enthält bestätigte Bindungen, letzte
öffentliche Rückkehrorte, Endmarker und atomare Etappenbuchungen. Ein
vorhandener Instanz-Snapshot erlaubt allein keinen Wiedereintritt.
Ein abgelaufener Lauf gibt den Zugang frei. Bei der nächsten autorisierten
Weltaktion oder Wiederanmeldung erhält die Figur den eigenen Rückkehrort.

[P241](ACCEPTANCE_de.md#p241-private-durchläufe-prüfen)

## Einzelserver mit Datenbank betreiben

Wähle `h2` mit einem absoluten lokalen Datenbankpfad oder `postgresql`
mit einer Adresse der Form `127.0.0.1:55432/jadventure`. Lege das
Datenbankkennwort in einer getrennten Datei ab. Setze `JADV_DB_ENGINE`,
`JADV_DB_LOCATION`, `JADV_DB_USER` und `JADV_DB_PASSWORD_FILE`.
Für einen isolierten Versuch setze zusätzlich `JADV_DB_TEMPORARY=true`
und verwende einen neuen Pfad oder eine eigene PostgreSQL-Datenbank.

```sh
scripts/world-database migrate
scripts/world-database import /absolute/path/to/world
scripts/world-database diagnose
```

Die Diagnose prüft die Inhaltskennung lesend. Für den Kontostart verwende
dieselben Werte in `JADVENTURE_V2_PERSISTENCE_BACKEND` und den Variablen
`JADVENTURE_V2_PERSISTENCE_DATABASE_LOCATION`,
`JADVENTURE_V2_PERSISTENCE_DATABASE_USER`,
`JADVENTURE_V2_PERSISTENCE_DATABASE_PASSWORD_FILE` und optional
`JADVENTURE_V2_PERSISTENCE_DATABASE_TEMPORARY`. Setze
`JADVENTURE_V2_ACCOUNTS_ENABLED=true` und für die erste Einrichtung
`JADVENTURE_V2_ACCOUNTS_BOOTSTRAP_FILE` auf die private Admin-Datei.
Starte das gepackte Server-JAR wie üblich. Fehlt eine passende Datenbank
oder der installierte Weltstand, endet der Start mit einem Fehler.

Für PostgreSQL in Compose setze zusätzlich `JADV_COMPOSE_OWNER_FILE`
auf die getrennte PostgreSQL-Verwaltungsdatei. `docker compose up -d --wait`
startet die Datenbank auf `127.0.0.1:55432`. Der Server läuft auf dem Host
und greift mit der Rolle `jadventure` auf sie zu. `docker compose down`
lässt das persistente Volume bestehen. Der Probelauf aus P250 verwendet
ein eigenes kurzlebiges Volume.

Für eine Sicherung verwende `scripts/world-database backup /pfad/stand.json`.
Behalte den zugehörigen geprüften Weltordner. Stelle in einer getrennten,
leeren und bereits migrierten Datenbank mit `scripts/world-database restore /pfad/stand.json`
wieder her. `diagnose` zeigt die wiederhergestellte Inhaltskennung.

[P250](ACCEPTANCE_de.md#p250-datenbankprofile-und-sicherung-prüfen)

### Geschütztes lokales Kontoprofil starten

Verwende `scripts/local-play` nach dem Paketbau. Setze `JADV_LOCAL_WORLD`
auf den geprüften Weltordner, `JADV_LOCAL_CERTIFICATE` auf das lokale
X.509-Server-Endzertifikat im PEM-Format und `JADV_LOCAL_KEY` auf die
getrennte PEM-Schlüsseldatei. Bewahre Schlüssel, `JADV_DB_PASSWORD_FILE`,
die getrennte `JADV_COMPOSE_OWNER_FILE` und eine anfängliche
`JADVENTURE_V2_ACCOUNTS_BOOTSTRAP_FILE` außerhalb von Projekt und Weltordner auf.

Der Starter startet PostgreSQL in Compose, migriert mit der Anwendungsrolle
und vergleicht die installierte Inhaltskennung vor dem Öffnen des sicheren
Zugangs. Der TLS-Port ist standardmäßig 8791. `JADV_LOCAL_TLS_PORT` ändert
ihn. Öffne `https://127.0.0.1:8791/account` mit dem ausgewählten,
vertrauenswürdigen Zertifikat für die Verwaltung. Starte den Desktop mit
`jadventure --account-tls 127.0.0.1 8791 pfad/zum/server.pem`. Wähle ein
Zertifikat mit einem passenden alternativen Namen. Der Desktop verwendet
seine eigene Zertifikatsauswahl und lässt den allgemeinen Truststore
unverändert.

Stoppe den Hostprozess vor dem Austausch des Datenbankcontainers und
behalte das Volume. Migriere und befülle zur Wiederherstellung eine
getrennte leere PostgreSQL-Datenbank. Setze `JADV_DB_LOCATION` auf deren
lokale Adresse und verwende `scripts/local-play --restored-from /pfad/zur/originalsicherung.json`
mit demselben geprüften Weltordner.
Der Starter vergleicht den wiederhergestellten Stand vor Freigabe mit der vollständigen Originalsicherung.
[P277](ACCEPTANCE_de.md#p277-geschütztes-lokales-postgresql-profil-prüfen)

## Klasse, Ausbildung und persönliche Beute öffnen

Öffne im Aufenthalt deiner Figur **Klasse** über **Ansicht**. Wähle eine
Klasse, um ihre Startausrüstung und Richtungen zu sehen. **Klasse bestätigen**
legt die Klasse dauerhaft fest. Danach zeigt das Werkzeug die bestätigte
Stufe, freie Punkte, angelegte Originalstücke und die aktive Richtung.
Wähle bei einem erreichbaren Trainer **+ 1** am Attribut oder eine Richtung.
Eine zeitgebundene Übung zeigt das aktuelle Ziel und seine Phase. Nutze die
angezeigte Aktion, wenn sie freigegeben wird. Die Ausbildung speichert die
gelernte Richtung. **Aktivieren** stellt einen getrennten Auftrag. Nach einer
abgelehnten alten Vorschau lädt **Neu laden** den aktuellen bestätigten Stand.

Öffne **Beute** über **Ansicht**. Die persönliche Liste zeigt bestätigte
Ansprüche, Kupfer und Erfahrung. Hole einen gewählten Anspruch mit
**Anspruch abholen** ab oder verwende **Sammelvorschau** und dann
**Bis zu 10 abholen**. Der bestätigte Resthinweis bleibt bei weiterhin offenen
Ansprüchen sichtbar. **Originalbeleg** liest den ursprünglichen Auftrag der
Figur. Fehlt bei der Abholung die Bestätigung, prüfe den Beleg oder wähle
**Denselben Auftrag wiederholen**. Der Originalbeleg gehört der aktuellen Figur.
[P281](ACCEPTANCE_de.md#p281-desktop-klasse-ausbildung-und-persönliche-beute-prüfen)

## Bestätigten Kampf verwenden

Wähle mit Tab einen sichtbaren Gegner. **Ziel** zeigt die normale
Angriffsaktion, ihre Reichweite und den Schutz für diesen identifizierten
Gegner. Wähle nach einem Entzug ein neues Ziel. Der laufende private
Bossversuch erscheint am sichtbaren Boss. Die Leertaste meldet einen
normalen Angriff an. F meldet den Folgeangriff an oder ersetzt den
wartenden Auftrag. C beantragt den Abbruch des jüngsten bestätigten
offenen Auftrags, einschließlich eines wartenden Folgeangriffs.

**Status** zeigt eigene Lebenspunkte und den Klassenressourcenvorrat.
Bestätigte Phasen erscheinen zusammen mit den zugehörigen Warnungen bis
zum Ende der Phase. Wähle **Wiederkehren** oder R, wenn der Server
das genaue Angebot freigibt. **Effekte** zeigt die persönlichen
Effekte in einem separaten Werkzeug.

Öffne **Ereignisse** über **Ansicht** für die letzten Rückmeldungen
aus deinem Aufenthalt. Die Filterpfeile wählen Auslösungen, Abbrüche,
Treffer, Heilungen oder Fehlschläge. Ein Treffer erscheint nach
Serverbestätigung. Scrolle mit dem Mausrad oder mit Auf und Ab im
fokussierten Werkzeug. G spielt eine lokale Geste ab.

Gehe auf der Drachenwiese in Sichtweite des Drachen. Er kann gehen,
laufen, fliegen, landen und im Stand harmlos Feuer speien. Wer während
eines Flugs hinzukommt, sieht den bereits laufenden Flug. Ein bestätigter
Biss kann die Feuerpose unterbrechen. Hinter einem Hindernis oder
außerhalb der Sichtweite verschwinden Drachenpose, Warnung und Zielwahl.
Die lokale Geste ändert den Kampfzustand des Servers nicht.

Ein angelegter Bogen verwendet zuerst einen passenden Stapel im Köcher,
danach passende lose Pfeile. Der Pfeil wird bei Auslösung gebucht. Die
regulären Inventarabläufe behalten die Identitäten angelegter Stücke bei.

Öffne **Werte**, um dein bestätigtes Waffenkönnen zu sehen. Ein wirksamer
normaler Waffeneinsatz an einem berechtigten Gegner kann die Waffenart um ein
Zehntel verbessern. **Status** zeigt die verfügbare Waffenaktion und primäre
Klassentechnik mit Quelle und Rang. Wähle **1 belegen** oder **2 belegen**.
Die zugehörige Zahlentaste oder **nutzen** löst die gebundene Aktion aus.
Wähle für eine feindliche Fähigkeit ein aktuelles Ziel. Heilfähigkeiten
können die eigene Figur als Ziel nehmen. Wenn sich der Rang oder die
erforderliche Quelle ändert, belege den Schnellplatz erneut. Beim Speichern
und Wiederkehren bleibt das bestätigte Waffenkönnen der Figur erhalten.
[P263](ACCEPTANCE_de.md#p263-waffenübung-und-ranggebundene-schnellplätze-prüfen)

Magier können mit `combat-action:frost-field` ein Feld um einen erkannten
Gegner auslösen oder mit `combat-action:life-drain` Schaden und gleichzeitige
Heilung anfordern. Priester können mit `combat-action:healing-field` um eine
erkannte lebende Figur oder um sich selbst heilen und
`combat-action:staff-restoration` mit einem nutzbaren angelegten Stab auf sich
wirken. Sende einen generierten `combat_order` mit `operation: SUBMIT`, einer
ursprünglichen UUID in `order_id`, dem Aktionsschlüssel in `technique` und
der aktuellen persönlichen Zielreferenz eines erkannten Empfängers. Lasse bei
einer zulässigen Selbstwirkung das Ziel weg.

Ein ausgelöstes Feld bleibt auf der ursprünglichen Zelle. Jeder Puls prüft die
aktuellen Empfänger. **Effekte** zeigt die freigegebenen Quellen.
**Unterdrückt** kennzeichnet eine Quelle, deren Pulse aktuell durch eine
stärkere Quelle verdrängt werden. Das Ablegen des Stabs entzieht dessen
Quelle. **Ereignisse** zeigt wirksamen Schaden und wirksame Heilung.
[P266](ACCEPTANCE_de.md#p266-felder-lebensraub-und-auraquellen-prüfen)

[P254](ACCEPTANCE_de.md#p254-waffenphasen-und-effekte-prüfen)

## Referenzwelten lokal prüfen

Starte das Paket wie bei den lokalen Konten beschrieben. Auf der Fundwiese
liegt der Ausgang `zur-drachenwiese`. Von dort gelangst du nach Grenzland
und dann nach Erlenbrunn oder Lehmspeer. Die Prüfroutine startet mit einem
leeren lokalen Snapshot-Verzeichnis und holt sämtliche Weltdefinitionen
aus dem Paket. Nach dem Neustart benutzt sie dasselbe Verzeichnis.

```sh
./mvnw -o -B -ntp clean package
scripts/check-reference-world
```

Mit `scripts/client-account 8790 --personal-console` öffnest du die lokale Konsole.
`frame` gibt die beobachteten Figurenreferenzen aus. Wähle `play` und
gib einen erzeugten Protobuf-Befehl in einer Zeile ein. Ersetze die
Beispielreferenz durch die aus der aktuellen eigenen Sicht.

```text
action: "quest" quest { command: TALK speaker: 123 }
loot { command: LIST }
market { command: BROWSE merchant: 123 }
```

[P245](ACCEPTANCE_de.md#p245-referenzwelten-prüfen)

## Verbundmodus auf PostgreSQL betreiben

Importiere zuerst einen geprüften Weltordner in die ausdrücklich gewählte
PostgreSQL-Datenbank. Die Datenbankbefehle lesen die Zugangsdaten aus der
für P250 eingerichteten lokalen Passwortdatei. Weise vorhandene Zonen oder
gespeicherte Instanzen einer stabilen Knotenkennung zu. Der Wert `0`
bezeichnet eine bisher fehlende Zuordnung. Prüfe bei jeder weiteren
Änderung die zuletzt bestätigte Revision.

```sh
scripts/world-database cluster-prepare
scripts/world-database cluster-assign zone:west-bank west 0
scripts/world-database cluster-status zone:west-bank
```

Starte jeden Prozess mit `jadventure.v2.server.mode=cluster`,
`jadventure.v2.cluster.node` und der kommaseparierten
`jadventure.v2.cluster.areas` sowie dem bestehenden PostgreSQL-Profil.
Der erste zugewiesene öffentliche Bereich dient als Start für neue Figuren.
Die Figurenlöschung verwendet den Einzelserverbetrieb. Gespeicherte
Instanzen lassen sich im Verbund per ID zuweisen. Freigeschaltete Knoten
nehmen auch neue private Durchläufe an.

Verliert ein Prozess seine PostgreSQL-Schreibsitzung, kann seine bisherige
Aktivierung im Zuordnungsregister stehen bleiben. Lies die aktuelle Revision
mit `cluster-status`. Rufe `cluster-assign` mit Gebiet-ID, gewähltem Knoten
und dieser Revision auf. Starte den gewählten Prozess mit der festen
Konfiguration für das Gebiet. Er lädt den bestätigten Stand und nimmt
Buchungen an, sobald `cluster-status` den Eintrag `ACTIVE` meldet.
Die übrigen Knoten bedienen ihre Gebiete weiterhin.

Für eine bezahlte Reise bestätigt der Spieler die Vorschau über ein Kupfer
und behält die Auftrags-UUID. Melde dich am Ziel mit demselben Konto an
und betritt die Welt mit derselben Figur. Wiederaufnahmeticket und
Verbindungsübernahme gelten am jeweiligen Knoten. Eine Passwortänderung
widerruft ältere Kontositzungen im ganzen Verbund. Am Ziel tritt die Figur
am vorgesehenen oder einem geprüften freien Feld desselben Gebiets ein.
Nach Abschluss zeigt `travel-receipt` die gebuchte Auftrags-ID und die
tatsächlich bestätigte Position.

Solange die Reise offen ist, bleibt das vorgesehene Zielfeld 30 Sekunden
für andere Reisebuchungen gesperrt. Das Ziel kann die Ankunft bis vor Ablauf
von 60 Sekunden ab Buchung bestätigen. Ab 60 Sekunden meldet sich der
Kontoinhaber am aktuell zuständigen Quellknoten an und tritt mit derselben
Figur ein. Der Eintritt bestätigt einmal die Erstattung des ursprünglichen
Kupfers. Ist der ursprüngliche Quellplatz belegt, kann die Figur ein geprüftes
freies Feld im Quellgebiet beziehen. Beide Fristen folgen der PostgreSQL-Uhr.

Kläre offene Reisen und stoppe anschließend alle Aktivierungen für die
Sicherung. Eine offene Reise blockiert `cluster-backup` auch nach Ablauf
ihrer Frist. Bitte den Kontoinhaber vor der Sicherung um den Eintritt am
zuständigen Knoten. Danach schreibt `cluster-backup` die Welt,
Zuordnungen und Originalbelege. `cluster-restore` verlangt eine getrennte
leere migrierte PostgreSQL-Datenbank.

[P251](ACCEPTANCE_de.md#p251-mehrserverbetrieb-mit-postgresql-prüfen)

### Privaten Knotenlistener konfigurieren

Verwende je beteiligtem Verbundknoten eine getrennte private IP-Adresse und
einen eigenen Port. Setze `JADVENTURE_V2_CLUSTER_CONTROL_CONFIG` auf eine
lokale Properties-Datei wie im folgenden Beispiel für den Knoten `west`.

```properties
bind=127.0.0.1
port=9790
peers=east
keyStore=west.p12
keyPasswordFile=west-pass
trustStore=trusted-peers.p12
trustPasswordFile=trust-pass
```

Relative Pfade beziehen sich auf das Verzeichnis der Properties-Datei.
Beschränke den Zugriff auf Schlüssel- und Passwortdateien auf den
Laufzeitbenutzer. Der PKCS12-Schlüsselspeicher enthält einen privaten
Schlüssel mit Zertifikatskette. Das Knotenzertifikat enthält genau einen
Knoten-URI-SAN wie `urn:jadventure:node:west`, den IP-SAN der von den Peers
verwendeten Adresse und die TLS-Verwendungszwecke für Server und Client.
Der Vertrauensspeicher enthält die ausstellende CA oder ausdrücklich
vertraute Peer-Zertifikate. Der Listener gleicht den authentifizierten
Knotennamen mit `peers` ab.

Verbinde die beteiligten Knoten mit derselben PostgreSQL-Datenbank und
dieser dedizierten Anmelderolle ohne Superuser-Rechte, zum Beispiel
`jadventure`. Setze `JADVENTURE_V2_PERSISTENCE_DATABASE_USER` auf jedem Knoten auf
diese Rolle. Damit kann der Zielknoten den Startzeitpunkt der ursprünglichen
Quellsitzung sehen und ihre Sitzungssperre mit den vorhandenen Datenbankrechten
prüfen. Bei getrennten Anmelderollen gilt eine nicht sichtbare ursprüngliche
Sitzung als veraltet.

Verwende dieselbe stabile Identität im
Zertifikat und in `JADVENTURE_V2_CLUSTER_NODE`. Beschränke den
Steuerport im privaten Netz auf die vorgesehenen Peers. Der Kontolistener
verwendet seine bestehenden Einstellungen.

Frage den anderen Knoten von einem eingerichteten Peer ab.

```sh
scripts/node-control /path/to/east.properties 127.0.0.1 9790 west status zone:west-bank
```

Vergleiche Version, Knoten, Aktivierung, Bereitschaft und Gebietsrevision.
Ohne Gebietsangabe kommt eine begrenzte Übersicht. Verwende bei einer
bekannten bezahlten Reise den Originalauftrag und beide aktuell bestätigten
Zuordnungen.

```text
scripts/node-control WEST_CONFIG EAST_IP EAST_PORT east reserve ORDER SOURCE_AREA SOURCE_REV SOURCE_ACTIVATION DEST_AREA DEST_REV DEST_ACTIVATION
```

Eine erfolgreiche Wiederholung liefert denselben Beleg mit ursprünglicher
Zelle und Frist. Ein alter Bericht dient der Diagnose. Nach Verlust einer
Datenbanksitzung verwende den vorhandenen Betreiberbefehl zur Zuordnung
mit der aktuellen gespeicherten Revision und aktiviere den Knoten erneut.

Hinterlege beim Zertifikatswechsel zuerst die neue CA oder das neue
Peer-Zertifikat am anderen Ende. Behalte Knoten-URI und IP-SAN bei.
Starte den Knoten neu, damit er die vorbereiteten Dateien lädt. Prüfe Status
und Datenbankzuordnung, bevor du den alten Vertrauenseintrag entfernst.
Ein abgebrochener Handshake weist auf Adresse, Zertifikat, Vertrauen oder
Peer-Liste. Nach erfolgreicher Anmeldung wird eine veraltete Zuordnung
gesondert gemeldet. Wechsle lokale Dateipasswörter über denselben
kontrollierten Neustart. Passwortwerte gehören ausschließlich in die
lokalen Dateien.
[P269](ACCEPTANCE_de.md#p269-authentifizierte-knotensteuerung-prüfen)


### Private Gruppendurchläufe im Verbund freigeben

Richte auf jedem beteiligten Knoten den [privaten Knotenlistener](#privaten-knotenlistener-konfigurieren) ein.
Setze `JADVENTURE_V2_CLUSTER_RUN_CAPACITY` auf die Höchstzahl offener privater
Instanzen. Ohne Kapazitätswert oder bei null bleibt die Funktion auf dem
Knoten aus. `JADVENTURE_V2_CLUSTER_RUN_STARTS` begrenzt ausstehende Starts.
`JADVENTURE_V2_CLUSTER_RUN_GROUPS` begrenzt Gruppen mit ungenutzten reservierten
Plätzen. Die Vorgaben sind eins beziehungsweise vier. Die Grenze für
ausstehende Starts darf die Instanzkapazität nicht überschreiten.

Sende den privaten Eintritt am berechtigten öffentlichen Ausgang mit einer
stabilen Auftrags-ID. `RUN_STARTING` nennt die ausstehende Instanz und den
Zielknoten. Der bisherige Besuch bleibt gültig. Wiederhole denselben Auftrag.
`RUN_DEPARTED` bestätigt die Abreise. Melde dich auf dem angegebenen Knoten
an und tritt mit der ursprünglichen Figur ein. Beim Rückweg nennt der Server
den Knoten des gespeicherten öffentlichen Eingangs.

Prüfe nach Verlust der PostgreSQL-Sitzung die exakte Instanz-ID mit
`cluster-status`. Weise die gespeicherte Instanz mit `cluster-assign` und der
aktuellen Revision einem freigeschalteten Knoten zu. Tritt dort nach `ACTIVE`
mit dem ursprünglichen Konto ein. Falls auf dem Ziel eine frühere Verbindung
noch die Kontositzung hält, bestätige dort die übliche Kontoübernahme.
[P271](ACCEPTANCE_de.md#p271-private-durchläufe-im-verbund-prüfen)

### Wartung ankündigen und rücksicherbar speichern

Verwende für die Betreiberbefehle dieselbe Datenbankkonfiguration wie für
`cluster-prepare`. Gib eine zukünftige Zeit nach RFC 3339 mit explizitem
UTC-Offset an. Mit `now` beginnt die Wartung sofort.

```sh
scripts/world-database cluster-maintenance-announce 2030-01-02T18:00:00Z
scripts/world-database cluster-maintenance-status
```

Bewahre die ausgegebene Wartungs-ID auf. Verbundene Spieler erhalten eine
Systemmeldung bei Ankündigung und Beginn. Der private Knotenstatus meldet
dieselbe Wartung. Ab Beginn sind neue Reisen, Käufe, Tausche,
Ausgleichszahlungen und private Eintritte gesperrt. Ursprüngliche Belege
bleiben abrufbar. Lass gebuchte Reisen ankommen oder erstatten und stoppe
alle Knoten. `STOP_INCOMPLETE` führt Knotensitzungen, aktive oder
veraltete Zuordnungen und offene Reisen getrennt auf. Prüfe und kläre laufende
Buchungen mit ihrer ursprünglichen ID. Starte die zuständigen Knoten bei
Bedarf mit weiter gültiger Wartungssperre neu, um offene Aufträge abzuschließen.

Sobald der Status `STOPPED` lautet, erstelle mit
`scripts/world-database cluster-backup backup.json` eine Sicherung. Verwende
`scripts/world-database cluster-restore backup.json` für eine leere
PostgreSQL-Datenbank. Prüfe vor Freigabe den Weltstand sowie ursprüngliche
Reise- und Handelsbelege, Bestand und Besitz der Figur. Öffne neue Buchungen
im ausgewählten Profil mit
`scripts/world-database cluster-maintenance-clear WARTUNGS_ID`. Der Befehl prüft
die genaue ID der aktiven Wartung.

### Ein gestopptes Gebiet in ein anderes Profil übernehmen

Bereite den Zielverbund mit demselben geprüften Weltordner vor. Lies dort mit
`scripts/world-database cluster-transfer-profile` Profil-ID und Inhaltskennung aus.
Stoppe das Quellgebiet nach Abschluss offener Reisen. Alle gespeicherten
Figuren müssen es über den normalen Spielbetrieb verlassen haben. Lies die
aktuelle Revision mit `cluster-status` aus.

```sh
scripts/world-database cluster-area-export zone:vault-bank SOURCE_REVISION TARGET_ID FINGERPRINT area.json
scripts/world-database cluster-area-import area.json TARGET_NODE
```

Führe den Export an der Quelle und den Import am Ziel aus. Schütze die Datei
wie eine Sicherung. Importiere nur in das angegebene Profil mit passendem
Weltstand. Der Export versiegelt die Zuordnung an der Quelle sofort. Der
ursprüngliche Attributzustand bleibt lesbar. Wenn Schreiben oder Übergabe
unterbrochen werden, wiederhole den Export mit ursprünglicher Revision und
Ziel-ID in eine neue Datei. Ein wiederholter Import liefert den ursprünglichen
Zuordnungsbeleg. Starte die neue Zuordnung am Ziel und prüfe vor Freigabe den
gespeicherten Gebietszustand.
[P276](ACCEPTANCE_de.md#p276-wartung-und-wiederanlauf-im-verbund-prüfen)

## Weltstand veröffentlichen und Magierwerkzeuge nutzen

Verwenden Sie getrennte vorhandene Verzeichnisse für `REGISTRY` und
`SNAPSHOTS`. Vergleichen Sie die gesicherte Ausgangsfassung mit der
wirksamen Welt und dem neuen Kandidaten. Bei einem Feldkonflikt entscheiden
Sie über die betreffende Änderung im Entwurf und prüfen erneut.

```sh
scripts/world-folder reconcile BASE ACTIVE CANDIDATE MERGED
scripts/world-folder status REGISTRY
scripts/world-folder install REGISTRY SNAPSHOTS MERGED ACTIVATION
```

Stoppen Sie den Server vor `install` oder `rollback`. Ersetzen Sie
`ACTIVATION` durch den Schlüssel aus `status`. Vor der ersten Freigabe
lautet er `none`. `install` liefert die neue Aktivierung und die Kennung
der gesicherten Fassung. Konfigurieren Sie den Serverstart mit
`-Djadventure.v2.world.registry=REGISTRY` und
`-Djadventure.v2.persistence.directory=SNAPSHOTS`. Rücknahme wählt eine
frühere Archivkennung nach erneuter Prüfung der derzeitigen Spielstände.

```sh
scripts/world-folder rollback REGISTRY SNAPSHOTS ARCHIVED_RELEASE ACTIVATION
scripts/world-folder import-v1 SELECTED_V1_AUTHOR_FOLDER NEW_V2_CANDIDATE
```

Der Import erwartet einen gewählten Autorenordner im Format 1. Er liefert
einmetrige Karten mit einheitlichem Gelände und benannten öffentlichen
Einstiegen für die weitere V2-Prüfung. Bei einer inkompatiblen Quelle
meldet das Werkzeug die Datei oder Referenz und lässt die Quelle unverändert.
Überprüfen Sie die Rechte des konkreten Materials separat vor der Weitergabe.

Eine Kontoverwaltung kann die aktive Magierrolle in `/account` vergeben.
Starte den nativen Client mit `scripts/client-account PORT --personal`,
betritt den Bereich mit einer eigenen Figur und öffne **Magier**.
Verschiebe die private Kachelansicht zum gewünschten Ausschnitt des
aktuellen Bereichs. Wähle eine Kachel als Zielposition oder ein loses
Bodenobjekt, um dessen eingebettetes Stück, Vorlage und Menge anzusehen.
Trage unter **Vorlage** eine vorhandene Gegenstandsvorlage ein,
im Flusshof-Beispiel etwa `item:practice-blade`.

Wähle **Erstellen** für die Position, **Verschieben** für das Stück und
die Zielposition, **Vorlage ändern** für das Stück und die neue Vorlage
oder **Löschen** für das Stück. Prüfe den konkreten Eingriff und den
betroffenen Bereich vor **Bestätigen** oder **Verwerfen**. Der Server
speichert bestätigte Änderungen in diesem Bereich. Administratives
Löschen vergibt keine Beute und keine Erfahrungspunkte. Notiere die
ursprüngliche Kennung, um das Ergebnis nach einem Neustart im selben
Bereich unter **Beleg-ID** abzurufen. Besuchsende oder Rollenentzug
schließt die privilegierte Ansicht. Map-Änderungen werden über die
obigen Offline-Befehle freigegeben.

Im Terminal-Client öffnet `wizard` die Befehle `inspect`, `region`
und `corrections`. `prepare` zeigt die konkrete Änderung, `confirm UUID`
bestätigt sie innerhalb von 30 Sekunden, und `receipt UUID` liest ihren
Originalbeleg. Unterstützt sind Versetzen der eigenen Figur und von
ruhenden NPCs, lose Bodenstücke sowie Auffüllen einer wartenden Fundstelle.
`cancel` verwirft die Vorschau. Ein Ende des Aufenthalts oder der Entzug
der Rolle sperrt den privilegierten Zugriff.
[JADV-241](SPECIFICATION_de.md#v2-servergrundlage) · [P249](ACCEPTANCE_de.md#p249-magierwerkzeuge-und-weltfreigabe-prüfen)

## Originalmodelle im Spiel prüfen

Öffne im Kontoclient die Drachenwiese und gehe zur Mühle.
Die **Ratte am Mühlenrad** ist an ihrem langen Schwanz und kleinen
Ohren zu erkennen. Über die Fundwiese erreichst du den Übungsplatz
mit den Hofbauteilen und dem Nordtor. Brust- und Beinkleidung lassen
sich unter **Ausrüstung** den Plätzen **Brust** und **Beine** zuordnen.
Ist ein Modell beschädigt, prüfe das vollständige Clientpaket mit
[P257](ACCEPTANCE_de.md#p257-originalmodelle-und-hofbaukasten-prüfen).

---

[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Dokumentation](README_de.md)
