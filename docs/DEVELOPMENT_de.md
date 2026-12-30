[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Dokumentation](README_de.md)

# Entwicklung

## Inhalt

1. [Build und Protokollgenerierung](#build-und-protokollgenerierung)
2. [Spieler und Inventar als JSON speichern](#spieler-und-inventar-als-json-speichern)
3. [Spielobjekt im Speicher kopieren](#spielobjekt-im-speicher-kopieren)
4. [Spielobjekt oder Spieler mit Builder erstellen](#spielobjekt-oder-spieler-mit-builder-erstellen)
5. [Gespeichertes Spielobjekt referenzieren](#gespeichertes-spielobjekt-referenzieren)
6. [Zone oder Instanz öffnen](#zone-oder-instanz-öffnen)
7. [NPCs aus einer Vorlage erzeugen](#npcs-aus-einer-vorlage-erzeugen)
8. [NPC-Platzierungen in einer Map definieren](#npc-platzierungen-in-einer-map-definieren)
9. [Spieler in einem Bereich aufnehmen](#spieler-in-einem-bereich-aufnehmen)
10. [Registriertes NPC-Verhalten konfigurieren](#registriertes-npc-verhalten-konfigurieren)
11. [Spieler serverseitig bewegen](#spieler-serverseitig-bewegen)
12. [Portable Desktop-Pakete bauen](#portable-desktop-pakete-bauen)
13. [Grenze des Desktop-Clients](#grenze-des-desktop-clients)
14. [Gelände, Einstiege und Schutzzonen definieren](#gelände-einstiege-und-schutzzonen-definieren)
15. [Bodenstücke platzieren und erneuern](#bodenstücke-platzieren-und-erneuern)
16. [Besitz dauerhaft buchen](#besitz-dauerhaft-buchen)
17. [Offline-Weltordner pflegen](#offline-weltordner-pflegen)
18. [Lokale Fundwiese anbinden](#lokale-fundwiese-anbinden)
19. [Kampfschritte simulieren](#kampfschritte-simulieren)
20. [Lokale Konten und Sitzungen anbinden](#lokale-konten-und-sitzungen-anbinden)
21. [NPC-Reviere und Wiederkehr einrichten](#npc-reviere-und-wiederkehr-einrichten)
22. [Persönliche Sicht synchronisieren](#persönliche-sicht-synchronisieren)
23. [Persönliche Siege bestätigen](#persönliche-siege-bestätigen)
24. [Öffentliche Übergänge definieren](#öffentliche-übergänge-definieren)
25. [Handel und Tausch buchen](#handel-und-tausch-buchen)
26. [Nativen Kontoclient pflegen](#nativen-kontoclient-pflegen)
27. [Gruppen und privaten Chat anbinden](#gruppen-und-privaten-chat-anbinden)
28. [Klassen und Ausbildung anbinden](#klassen-und-ausbildung-anbinden)
29. [Persönliche Quests anbinden](#persönliche-quests-anbinden)
30. [Verwahrung und Traglast konfigurieren](#verwahrung-und-traglast-konfigurieren)
31. [Werkstatt und Bewertung anbinden](#werkstatt-und-bewertung-anbinden)
32. [Private Instanzen einrichten](#private-instanzen-einrichten)
33. [Weltentwürfe bearbeiten und balancieren](#weltentwürfe-bearbeiten-und-balancieren)
34. [Waffenphasen und Effekte anbinden](#waffenphasen-und-effekte-anbinden)
35. [Referenzwelten pflegen](#referenzwelten-pflegen)
36. [Getrennt zugeordnete Knoten prüfen](#getrennt-zugeordnete-knoten-prüfen)
37. [Privates Knotenprotokoll verwenden](#privates-knotenprotokoll-verwenden)
38. [Magierbefehle und Weltfreigabe anbinden](#magierbefehle-und-weltfreigabe-anbinden)
39. [Last persönlicher Sicht messen](#last-persönlicher-sicht-messen)
40. [Prüfungen](#prüfungen)
41. [Originalmodelle und Hofbaukasten pflegen](#originalmodelle-und-hofbaukasten-pflegen)

## Build und Protokollgenerierung

Im Projektverzeichnis
`./mvnw -B -ntp clean package` ausführen.
[`account.proto`](../protocol/src/main/resources/account.proto)
beschreibt das Konto- und Spielprotokoll. Maven führt `protoc` in `protocol`
aus und schreibt die Java-Quellen nach `protocol/target/generated-sources/protobuf`.
Die generierten Klassen liegen im Java-Paket `de.jadventure.facade.game.client.protocol`.
Desktop-Client und Server binden dieselbe Maven-Abhängigkeit ein,
`de.jadventure:protocol:2.0.0-SNAPSHOT`. Die Bibliothek bringt die
Protobuf-Laufzeit mit. Das Protobuf-Paket `org.jadv.protocol` und die
Drahtversion 3 sind vom Java-Paket und der Maven-Version unabhängig.

Die [binären Referenztests](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java)
lesen mit `AccountPacket` und `Wire` aus V1 erzeugte Beispiele. Sie prüfen
ein vorhandenes leeres `Play`, `enter` mit Heldenauswahl und Beruf,
`move` mit Basis-Sequenz und Zielkoordinaten sowie `take` mit expliziter
Inventarrevision `0` und einem separaten Besitzbeleg. Der V1- und der
generierte Encoder können Felder in unterschiedlicher Reihenfolge schreiben.
Das Beispiel mit leerem `Play` prüft zusätzlich Bytegleichheit. Die Tests
prüfen die Nachrichten. Der lokale HTTP-Listener bietet bei normalem Start
keine Spielendpunkte. Der Demo-Pfad der Fundwiese wird eigens aktiviert.

Die generierten Nachrichten übernehmen Kodierung, Lesen und Feldpräsenz.
Bei der Übernahme von Client- oder Serververhalten bleiben Sitzungsprüfungen
aus V1 wie Aushandlung beim Verbindungsaufbau, Größen- und Duplikatprüfungen,
Freigaben pro Besuch und Release sowie Fragment- und Transferbehandlung an
der Transportgrenze. Die zugehörigen Adapter oder Anwendungsdienste
interpretieren Geländemasken und Erinnerungsanfragen, wenden Deltas an und
prüfen Inventarbelege und die Regeln für `Struct`-Operationen. Freigaben
und Spielregeln gelten vor der Übergabe eines Befehls an die Fachlogik.
[JADV-206](SPECIFICATION_de.md#v2-servergrundlage)

Auf GitHub führt [Build and verify](../.github/workflows/build.yml) den
Maven-Reaktor auf macOS ARM64 für Pull Requests und Pushes auf `main` aus.
Die Prüfung umfasst beide Dokumentationsfassungen, die versionierten
Rechteeingaben und die Hinweise in Server- und Clientpaket. Vor Maven wählt
sie die festgelegte Temurin-Fassung. Der getrennte [Sol-Review](../.github/workflows/codex-review.yml)
prüft Pull Requests über den vorhandenen Repository-Workflow.

### Lokale Maven-Site erzeugen

Wähle im Projektstamm das vorgesehene JDK und aktiviere das Dokumentationsprofil.

```sh
. .mvn/temurin.sh
./mvnw -B -ntp -Pdocumentation test-compile site
```

Öffne `target/site/index.html`. Die Startseite verlinkt JavaDoc und
Projektinformationen aller Module. Die Protokollreferenz enthält die
generierten Nachrichtentypen. Für die Serverreferenz wird Lombok in einem
temporären Quellbaum expandiert, damit die API auch die Builder zeigt.
Server und Client haben zusätzlich eine separate Testreferenz. Der
Dokumentationslauf kompiliert die benötigten Quellen bis einschließlich
Testkompilierung.

Aktualisiere das englische JavaDoc zusammen mit den Java-Änderungen.
Erkläre die Nutzung des Typs und beschreibe Garantien am zuständigen Typ.
Verlinke ihn von den aufrufenden Typen. Halte die Beispiele mit den
tatsächlichen Einstiegspunkten und Tests in Einklang.
[P258](ACCEPTANCE_de.md#p258-lokale-maven-site-prüfen)

## Spieler und Inventar als JSON speichern


Der [Spieler](../server/src/main/java/de/jadventure/business/world/player/Player.java)
erbt `name` und die optionale `stackSize` von
[GameObject](../server/src/main/java/de/jadventure/business/world/GameObject.java).
Ein Stapel verwendet `count/maxCount` mit einem positiven Maximum.
Das [Inventar](../server/src/main/java/de/jadventure/business/world/player/Inventory.java)
enthält geordnete Spielobjekte und speichert deren Maps in `elements`.
Jede [Attribut-Map](../server/src/main/java/de/jadventure/model/world/AttributeMap.java)
enthält den konkreten Java-Klassennamen in `class`.

Die [Persistenz](../server/src/main/java/de/jadventure/application/world/Persistence.java)
wählt die generierte Ladefunktion für den gespeicherten Klassennamen.
Der konkrete Typ muss zum erwarteten Typ passen. Die Funktion verarbeitet
die [`Attributes`](../server/src/main/java/de/jadventure/model/world/Attributes.java),
ruft den ausgewählten Konstruktor direkt auf und prüft das vollständige
Objekt. Inventar und Einträge verwenden dieselbe Registrierung. Eine
umbenannte Klasse braucht eine Zuordnung für ihren bisherigen Namen.

In einer CDI-Bean `Persistence` als Konstruktorparameter verwenden.
Ihr eigener Konstruktor erhält den `Store` vom
[Producer](../server/src/main/java/de/jadventure/bootstrap/PersistenceBeans.java).
Für den Dateiadapter
`jadventure.v2.persistence.directory` auf ein vorhandenes beschreibbares
Verzeichnis setzen. Ohne die Einstellung startet der HTTP-Listener und
eine Dateioperation meldet das fehlende Verzeichnis. Nach Änderungen
an der Verdrahtung [P220](ACCEPTANCE_de.md#p220-konstruktor-injection-prüfen) ausführen.

`persistence.save(player)` leitet die Snapshot-ID aus dem Spieler ab.
Die [Enum `PersistenceId`](../server/src/main/java/de/jadventure/application/world/PersistenceId.java)
ordnet Klassen ID-Funktionen zu. Der erste passende Eintrag gilt für
die Klasse und ihre Unterklassen. `Player` und seine Unterklassen verwenden
`player/` und den mit `Locale.ROOT` kleingeschriebenen Namen. Fehlt ein
passender Eintrag, löst Speichern `IllegalArgumentException` mit
`Object cannot be saved` aus. Eingebettete Inventargegenstände nutzen
ihre Attribut-Maps und brauchen keine eigene ID-Regel.

`GameObject pangadil = persistence.load("player/pangadil")` lädt diese
Adresse. Der gespeicherte Klassenname bestimmt weiterhin den konkreten
Typ. Java prüft Zuweisungen an einen engeren Typ. Neue Spielersnapshots
kommen ohne separates `id`-Feld aus. Ein `id`-Feld in einem älteren
Snapshot wird ignoriert. Die Datei bleibt unter ihrer bisherigen Adresse lesbar.

Der [JSON-Dateiadapter](../server/src/main/java/de/jadventure/data/world/JsonAttributeStore.java)
bildet kleingeschriebene IDs der Form `typ/name[#nummer]` auf Dateien im
gewählten Verzeichnis ab. `player/pangadil` ergibt zum Beispiel
`player~pangadil.json`. Speichern ersetzt die Datei auf einem geeigneten
Dateisystem atomar. Der [Beispieltest](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java)
speichert einen Spieler mit einem Trank und `stackSize` von `3/20`
und lädt den Spieler über die abgeleitete ID. Einen Inventaruntertyp
stellt er anhand seines vollständigen Klassennamens wieder her. Zum Ausprobieren
einer anderen Stapelgröße den Wert im Beispiel und in den Prüfungen
ändern, [P215](ACCEPTANCE_de.md#p215-spieler-json-rundlauf-prüfen)
ausführen und die ursprünglichen Werte wiederherstellen. Der Test
verwendet ein temporäres Verzeichnis ohne Serverstart.


## Spielobjekt im Speicher kopieren

Mit `Player copy = persistence.copy(player)` den aktuellen Zustand des
Spielers kopieren. Die Persistenz liest seine Attribut-Map und ruft dieselben
Attributkonstruktoren wie beim Laden aus einer Datei auf. Sie verwendet
weder die Snapshot-ID-Regeln noch den Dateispeicher. Jedes eingebettete
Objekt in der Map wird neu erzeugt. Neue Felder, die beim Kopieren erhalten
bleiben sollen, in die Map schreiben und im Attributkonstruktor lesen.
Eine ungültige Map oder eine Klasse ohne den erforderlichen öffentlichen
Konstruktor führt zu einer `IllegalArgumentException`.

[P216](ACCEPTANCE_de.md#p216-kopie-im-speicher-prüfen) prüft einen Spieler
mit einem Stapel und einem Heiltrank. Zum Ausprobieren eines anderen
Effekts den Trankeffekt und die passende Prüfung im Beispieltest ändern,
P216 ausführen und beide Werte wiederherstellen.
[JADV-210](SPECIFICATION_de.md#v2-servergrundlage)

## Spielobjekt oder Spieler mit Builder erstellen

```java
GameObject potion = GameObject.builder().name("Trank").stackSize("3/20").build();
Player player = Player.builder().name("Pangadil").inventory(new Inventory(List.of(potion))).build();
```

Lombok `@SuperBuilder` stellt die geerbten Felder im Spieler-Builder bereit.
Eine mit `@SuperBuilder` annotierte Unterklasse kann eigene Builder-Felder ergänzen.
Ohne `stackSize` entsteht ein Einzelobjekt. Der Builder prüft Name, Stapel
und Inventar nach denselben Regeln wie bei direkter Erstellung. Das Laden
sowie die Kopie im Speicher verwenden die registrierte Ladefunktion.
[JADV-211](SPECIFICATION_de.md#v2-servergrundlage) · [P217](ACCEPTANCE_de.md#p217-builder-für-spielobjekte-prüfen)

## Gespeichertes Spielobjekt referenzieren

[ObjectManagement](../server/src/main/java/de/jadventure/application/world/ObjectManagement.java)
in den Servercode injizieren. Mit `Id<Player> link = management.id("player:pangadil", Player.class)`
eine ID halten, ohne die Datei zu lesen. `link.get()` aufrufen, sobald
ein Vorgang den Spieler braucht. Zwischen Vorgängen die ID halten, damit
die Verwaltung das Objekt freigeben kann. In Attributen die Adresse aus
`link.id()` speichern. Nach dem Lesen die ID über die Verwaltung erneut
erzeugen. Die ID akzeptiert auch die bisherige Schreibweise
`player/pangadil` und verwendet die bestehenden Snapshot-Dateien.

`management.load(address, Player.class)` lädt sofort und liefert die aus
dem geladenen Objekt abgeleitete ID. Solange das Objekt aktiv ist, verwenden
die Ladeadresse und die abgeleitete ID dieselbe Referenz. Eine aufgelöste
ID kann sich die ursprüngliche Snapshot-Adresse für ein erneutes Laden
merken, falls die Datei unter der eigenen ID fehlt. Für einen über einen
Neustart auflösbaren Verweis eine Adresse mit vorhandenem Snapshot
speichern oder das Objekt zuerst unter seiner eigenen ID speichern.
Laden und Entladen schreiben keine Dateien.

`management.unload(link.id())` leert die gemeinsame Referenz und entfernt
ihre Adressen. Das nächste `get()` kann den gespeicherten Zustand erneut
lesen. Datei- und Wiederherstellungsfehler werden als `IOException`
weitergegeben. Ein unpassender erwarteter Typ führt zu
`ClassCastException`. Nach Beheben der Ursache kann ein weiterer Aufruf
erneut laden. [JADV-212](SPECIFICATION_de.md#v2-servergrundlage) · [P218](ACCEPTANCE_de.md#p218-verwaltete-objektreferenzen-prüfen)

Der [Attributvertrag](GameObject_de.md) beschreibt generierte Ladefunktionen,
Defaults und Validierung. Die [Objektverwaltung](ObjectManagement_de.md) zeigt
die Auflösung und den Lebenszyklus der Handles im Detail.

## Zone oder Instanz öffnen

[WorldMaps](../server/src/main/java/de/jadventure/application/world/WorldMaps.java)
injizieren. Die Übungs-Map hat ein Raster mit 6 × 4 Feldern, einen Start bei
`(1, 1)` und das Tor `nordtor` bei `(4, 3)`. Spalten und Zeilen zählen
ab null. Mit `worldMaps.openZone("map:uebungsplatz")` die gemeinsame Zone
öffnen oder mit `worldMaps.createInstance("map:uebungsplatz")` einen neuen
Durchlauf erzeugen. `instance.setGateOpen("nordtor", true)` ändert den
Zustand dieses Durchlaufs. Bereiche können ohne Snapshot-Verzeichnis
laufen. Bei konfiguriertem Verzeichnis schreibt `persistence.save(instance)`
den Zustand ausdrücklich.

`Map` ist ebenfalls ein `GameObject`. `persistence.save(map)` schreibt
ihre Attribute als `map~uebungsplatz.json` ins Snapshot-Verzeichnis.
Wenn diese Datei fehlt, liest der Speicher die
[mitgelieferte Übungs-Map](../server/src/main/resources/maps/uebungsplatz.json)
mit demselben Attribut-Decoder. Für eine andere Torposition den Server
stoppen, die mitgelieferte Datei als `map~uebungsplatz.json` ins
konfigurierte Snapshot-Verzeichnis kopieren, die Koordinaten von
`nordtor` ändern und den Server starten. Die Tor-ID beibehalten, damit
gespeicherte Bereiche den Torzustand zuordnen können. Zum Rückgängigmachen
bei gestopptem Server die vorige Datei wiederherstellen und neu starten.

```json
{
  "class": "de.jadventure.business.world.area.Instance",
  "name": "uebungsplatz",
  "map": "map:uebungsplatz",
  "openGates": ["nordtor"],
  "instanceId": "fba06f6c-871c-42d2-8b5a-598ad7065894"
}
```

Den gespeicherten Durchlauf über die Objektverwaltung unter
`instance:<uuid>` entladen und erneut laden. Beim Öffnen von
`zone:uebungsplatz` über WorldMaps wird die aktive Zone geteilt oder
ihr gespeicherter Zustand geladen. Neue und wiederhergestellte Bereiche
verwenden nach dem Neustart die aktuelle Map-Definition. Bei älteren
Snapshots werden ihre Map-ID und ihr Torzustand gelesen. Das frühere
Feld `mapRevision` bleibt ohne Wirkung und entfällt beim Speichern.
[JADV-213](SPECIFICATION_de.md#v2-servergrundlage) · [P219](ACCEPTANCE_de.md#p219-bereichszustand-nach-einer-map-änderung-prüfen)

## NPCs aus einer Vorlage erzeugen

Der [mitgelieferte Ork-Soldat](../server/src/main/resources/npcs/ork-soldat.json)
ist ein gewöhnlicher `NpcTemplate`-Snapshot. Bei konfiguriertem
Snapshot-Verzeichnis schreibt `persistence.save(template)` die Datei
`npc~ork-soldat.json`. Der Speicher verwendet die mitgelieferten
Attribute, wenn keine Datei zu dieser ID vorhanden ist. Eine lokale
Vorlage kann bei gleichem Schlüssel einen anderen Anzeigenamen verwenden.

```java
Instance first = worldMaps.createInstance("map:uebungsplatz");
Instance second = worldMaps.createInstance("map:uebungsplatz");
Npc firstOrc = first.npcs().getFirst();
Npc secondOrc = second.npcs().getFirst();
firstOrc.setHealth(12);
```

Beide Orks starten mit 30 maximalen Lebenspunkten aus der Vorlage.
Nach der letzten Zeile hat nur der erste Ork 12 Lebenspunkte. Beim
Speichern einer Instanz werden ihre NPC-Attribute zusammen mit dem
übrigen Zustand eingebettet. Um die Beispielvorlage zu ändern, den
Server stoppen, `maxHealth` im lokalen Snapshot ändern und neu
starten. Neue NPCs übernehmen dieses Maximum. Gespeicherte NPCs
behalten ihre eigenen Werte. Zum Rückgängigmachen den vorherigen
Snapshot bei gestopptem Server wiederherstellen.
[JADV-214](SPECIFICATION_de.md#v2-servergrundlage) · [P221](ACCEPTANCE_de.md#p221-npc-vorlage-und-getrennte-instanzen-prüfen)

## NPC-Platzierungen in einer Map definieren

[Die Übungs-Map](../server/src/main/resources/maps/uebungsplatz.json)
platziert die Wache am Nordtor. In `npcPlacements` stehen die eindeutige
`id`, die `position` mit `x` und `y` innerhalb der Map und die
Vorlagen-ID `template`. `WorldMaps.createInstance` erzeugt diese NPCs
automatisch. Gespeicherte Instanzen behalten ihre Exemplare. Beim Offline-Ändern
der Map müssen referenzierte Platzierungs-IDs und gespeicherte Zellen
gültig bleiben. Verschieben der Startzelle ändert nur neue Instanzen.
[JADV-215](SPECIFICATION_de.md#v2-servergrundlage) · [P222](ACCEPTANCE_de.md#p222-npc-platzierungen-prüfen)

## Spieler in einem Bereich aufnehmen

`PlayerVisits` per Konstruktor in Servercode injizieren. Mit einem
Snapshot-Verzeichnis und einem Spieler namens `Erin` den Einstieg `start`
der Übungs-Map wie folgt verwenden.

```java
AreaId zone = new AreaId("zone:uebungsplatz");
PlayerVisits.Visit visit = playerVisits.enter(player, zone, "start");
persistence.save(player);
playerVisits.leave(visit);
Player restored = persistence.load("player/erin");
PlayerVisits.Visit current = playerVisits.restore(restored);
```

```json
{"location": {"area": "zone:uebungsplatz", "x": 1, "y": 1}}
```

Das JSON-Beispiel zeigt den Standort im Spieler-Snapshot für die
mitgelieferte Map. Die Rasterkoordinaten beginnen bei null. `x` steht
für die Spalte und `y` für die Zeile. `Player` liest das optionale Feld
`location` über `Attributes`. Bei älteren Snapshots bleibt der Standort
leer. `AreaId` akzeptiert die kanonischen Adressen `zone:<map-key>` und
`instance:<uuid>`. Derselbe Aufruf von `enter` mit einer Instanz-ID wählt
einen bestimmten Durchlauf aus. Nach dem Entladen muss der Snapshot
einer Instanz zur Wiederherstellung verfügbar sein. Ein entladener,
ungespeicherter Durchlauf ist nicht mehr verfügbar. Das endgültige
Beenden eines gespeicherten Durchlaufs gehört zum Instanzlebenszyklus.

Der Einstieg `start` verwendet die Startzelle der Map. Ein unbekannter
Einstieg, ein geschlossenes Tor sowie fehlendes, gesperrtes oder außerhalb
der Map liegendes Gelände verhindern den Eintritt. Scheitert `restore`, kann der
Aufrufer mit `enter` ein bekanntes Ziel wählen. Ein erfolgreicher
Eintritt ersetzt den bisherigen Aufenthalt. Den zurückgegebenen Bezug
serverseitig für `requireCurrent` und `leave` halten. Für eine Prüfung
der Offline-Änderung den Server anhalten, `start` im lokalen Map-Snapshot
innerhalb der Grenzen verschieben und neu starten. Ein neuer Eintritt
verwendet die neue Zelle. Ein wiederhergestellter Aufenthalt behält seine
gespeicherte Zelle, sofern sie weiterhin benutzbar ist. Für die Rücknahme
die vorherige Datei bei angehaltenem Server wiederherstellen.
[JADV-216](SPECIFICATION_de.md#v2-servergrundlage) · [P223](ACCEPTANCE_de.md#p223-spielereintritt-und-wiederherstellung-prüfen)

## Registriertes NPC-Verhalten konfigurieren

Die [Vorlage des Ork-Soldaten](../server/src/main/resources/npcs/ork-soldat.json)
wählt die Torwache über ihre `npc-behavior:`-ID aus. Das optionale Attribut
`behavior` der Vorlage enthält Kennung und Parameter. Der Parameter
`checksBeforeAlert` ist eine positive 32-Bit-Ganzzahl in Beobachtungen.

```json
{"behavior": {"id": "npc-behavior:gate-watch", "parameters": {"checksBeforeAlert": 2}}}
```

```java
Instance run = worldMaps.createInstance("map:uebungsplatz");
Npc guard = run.npcs().getFirst();
run.setGateOpen("nordtor", true);
NpcBehaviorRegistry behaviors = NpcBehaviorRegistry.builtIns();
guard.observeGate(behaviors, run.isGateOpen("nordtor"));
```

```json
{
  "behavior": {
    "reference": {"id": "npc-behavior:gate-watch", "parameters": {"checksBeforeAlert": 2}},
    "state": {"openChecks": 1}
  }
}
```

Vorlagenausschnitt, Serveraufruf und Ausschnitt aus dem NPC-Snapshot
zeigen eine Beobachtung des geöffneten Tors. `openChecks` beginnt bei null,
erreicht nach aufeinanderfolgenden Beobachtungen eines geöffneten Tors
die konfigurierte Schwelle und geht bei einem geschlossenen Tor auf null
zurück. Der Aufrufer liefert den Torzustand. Beim Laden prüft der Server
die Daten und erhält den gespeicherten Zähler. Fehlt `behavior` in einer
älteren Vorlage oder einem NPC-Snapshot, fehlt das Feld auch beim
erneuten Speichern.

Für einen anderen Schwellwert den Server mit konfiguriertem
Snapshot-Verzeichnis anhalten und `checksBeforeAlert` in einer
gespeicherten `npc~ork-soldat.json` ändern. Danach starten und eine neue
Instanz der Übungs-Map erzeugen. Bereits gespeicherte NPCs behalten
Schwellwert und Zähler aus ihrem eigenen Snapshot. Zur Rücknahme bei
angehaltenem Server die vorherige Vorlagendatei wiederherstellen. Um die
Implementierung zu tauschen, eine kompilierte Implementierung unter
derselben ID in `NpcBehaviorRegistry` registrieren und neu bauen. Damit
gespeicherte Wachen lesbar bleiben, gilt der bisherige Parameter- und
Zustandsvertrag weiter.
[JADV-217](SPECIFICATION_de.md#v2-servergrundlage) · [P234](ACCEPTANCE_de.md#p234-registriertes-npc-verhalten-prüfen)

## Spieler serverseitig bewegen

Im Servercode den aktuellen Aufenthaltsbezug von `PlayerVisits` und
einen monotonen Zeitwert in Nanosekunden verwenden. `Cell` ist
`Map.Cell`, die Gangart `GridMovement.Gait`. Aus dem üblichen Einstieg
`(1, 1)` der Übungs-Map wird mit diesem Aufruf ein Schritt nach
`(2, 1)` angefordert. Der Aufrufer treibt die Schritte mit `advance`.

```java
long start = System.nanoTime();
if (playerVisits.requestMove(visit, new Cell(2, 1), Gait.WALK, start) == PlayerVisits.MoveResult.ACCEPTED) {
    PlayerLocation confirmed = playerVisits.advance(visit, System.nanoTime());
}
```

Um die Position im Beispiel zu beobachten, `advance` beim ersten
fälligen Takt mindestens 500 Millisekunden nach der Anfrage aufrufen.
Vorher liefert es `(1, 1)`. Zum Anhalten `playerVisits.stop(visit)`
aufrufen. Ein neues Ziel oder eine andere Gangart durch einen neuen
`requestMove`-Aufruf setzen. Bei `UNREACHABLE` bleibt die Figur stehen.
`SEARCH_LIMIT` meldet, dass die Suche ihr Budget von 16.384 besuchten
Zellen aufgebraucht hat. In beiden Fällen kann der Aufrufer ein anderes
Ziel anfordern.

Zum Prüfen der Kartenabhängigkeit die Übungs-Map bei gestopptem Server
in einem lokalen Snapshot-Verzeichnis ablegen, `nordtor` auf `(2, 1)`
verschieben und den Server starten. Solange das Tor in der Zone
geschlossen ist, weist `requestMove` dieses Ziel ab. Die frühere
Map-Datei offline wiederherstellen und P224 ausführen, um den
ursprünglichen Stand zu prüfen.
[JADV-219](SPECIFICATION_de.md#v2-servergrundlage) · [P224](ACCEPTANCE_de.md#p224-serverseitige-bewegung-prüfen)

## Portable Desktop-Pakete bauen

Erstelle zuerst die regulären Maven-Pakete. `scripts/build-desktop-image`
verbindet die geprüften Client- und Serverpakete mit den festgelegten
LWJGL-Archiven der Zielplattform und der unveränderten Temurin-Laufzeit
des Herstellers. Der Paketbau läuft auf Entwicklungsplattformen mit
Python ab 3.12. `--cache` verwendet vorhandene geprüfte Eingaben. Das
Archiv hat eine SHA-256-Begleitdatei und enthält `FILES.sha256`, die
Herkunftsliste und die Originalhinweise. `--verify IMAGE` prüft die
benötigten Archive, Originalhinweise und die vollständige geprüfte
JRE-Dateiliste unabhängig von `FILES.sha256`. Die [Desktop-Herkunft](../legal/desktop/sources.tsv)
nennt das genaue Temurin-Quellarchiv für jedes Ziel.

[DesktopLaunch](../client/src/main/java/de/jadventure/client/DesktopLaunch.java)
startet jeden Kindprozess mit der beigefügten Laufzeit. Das macOS-Fenster
verwendet den Start auf dem ersten Thread. `PreviewClient` prüft unter
Linux X11 oder Wayland vor dem Start der Ereignisschleife.
[P268](ACCEPTANCE_de.md#p268-portable-desktop-pakete-prüfen)

## Grenze des Desktop-Clients

Das [Client-Modul](../client/pom.xml) baut das aus V1 abgeleitete Fenster
und zeigt ein lokales Beispiel. Das Laufzeitpaket liegt unter `client/target/app`.

| Gruppe | Übernahme und Adaptergrenze |
| --- | --- |
| Start und Fenster | [PreviewClient](../client/src/main/java/de/jadventure/client/PreviewClient.java) verwendet den jME-Start und die SDL-Ereignisroute aus dem V1-`Launcher`. V1-Kontozugang, Fensterprofile und der Start paketierter Dienste haben eigene Abhängigkeiten. |
| Szene und Darstellung | [MeadowScene](../client/src/main/java/de/jadventure/client/MeadowScene.java) behält die prozedurale V1-Miniatur. Persönliche Sicht und Wände benötigen gefiltertes Gelände, Figuren, Gegenstände und geprüfte Modelle. |
| Kamera und Eingabe | [CameraRig](../client/src/main/java/de/jadventure/client/CameraRig.java) übernimmt Projektion, Schwenken und Zoom aus V1. Die Vorschau adaptiert die Kamerasteuerung aus V1-`DeskInput`. Lokale Werte für Position und Ansichtsbereich ersetzen die V1-Typen für Figuren, Geländeausschnitt und Werkzeuge. |
| Arbeitsfläche, Wizard und Autorenwerkzeuge | Andockbare Werkzeuge, Inventar, Wizard und Autorenansichten benötigen bestätigte Aktionen, Sitzungsfreigaben und Profilverwaltung an ihren Adaptern. |
| Welt und Transport | [PreviewFrame](../client/src/main/java/de/jadventure/client/PreviewFrame.java) verwendet generierte `Transport`-, `VisibleActor`- und `TerrainDelta`-Typen. Die lokale Figurenposition verwendet Meter nach Osten und Norden. Die Ausdehnung speichert Breite minus eins in den unteren 15 Bit und Höhe minus eins darüber. Das V1-Weltmodul und seine Sitzungscodecs bleiben außerhalb der Vorschau. Ein Netzadapter benötigt Freigaben, Aushandlung und die Rekonstruktion der Ansicht. |

Die synthetische Figurenposition und die zugehörige Blickposition in
`PreviewFrame.example` ändern, neu bauen und die Tests erneut ausführen.
Der im Projektionstest erwartete Mittelpunkt muss zur Änderung passen.
Zum Wiederherstellen des Ausgangspunkts die Änderung am Beispiel
zurücknehmen und neu bauen. Die native Probe schickt beim Start eine
Ziehbewegung mit der rechten Maustaste. Die Position muss sich vor dem ersten
Frame-Update ändern. Das folgende SDL-Mausradereignis prüft das Sichtvolumen
der Kamera im dargestellten Fenster.
[P229](ACCEPTANCE_de.md#p229-v1-desktop-vorschau-prüfen)

## Gelände, Einstiege und Schutzzonen definieren

Im lokalen Snapshot-Verzeichnis bei angehaltenem Server eine
Map-Definition wie `map/ufer` speichern. Dieses vollständige Beispiel
erzeugt eine Map mit einem 32×1- und einem 1×1-Chunk.

```json
{
  "class": "de.jadventure.business.world.area.Map",
  "name": "ufer",
  "width": 33,
  "height": 1,
  "start": {"x": 31, "y": 0},
  "gates": {},
  "terrain": [
    {"x": 0, "y": 0, "rows": ["................................"]},
    {"x": 1, "y": 0, "rows": ["."]}
  ],
  "entries": {"east": {"x": 32, "y": 0}},
  "protectionZones": [{"x": 31, "y": 0, "width": 1, "height": 1}]
}
```

Die Map-Achsen zählen Zellen ab null. Bei `terrain` bezeichnen `x` und
`y` dagegen die nullbasierten Chunk-Indizes. Ein Punkt steht für
begehbaren Boden, `#` für eine gesperrte Zelle. Jeder Chunk enthält
genau die Anzahl Zeilen und Spalten, die innerhalb der Map liegen.
Vorhandene Definitionen ohne das Attribut `terrain` behalten ihren
impliziten Boden. Eine explizit leere Liste gibt keine Zelle frei.
`entries` enthält weitere Einstiege mit Namen aus Kleinbuchstaben,
Ziffern, Unterstrich und Bindestrich; das erste Zeichen muss ein
Kleinbuchstabe oder eine Ziffer sein. `start` bleibt reserviert.

Nach dem Serverstart mit `PlayerVisits.enter(player, new
AreaId("zone:ufer"), "start")` eintreten und von `(31, 0)` nach
`(32, 0)` gehen. Alternativ dieselbe Zone am Einstieg `east` betreten.
`Map.isProtected` erkennt `(31, 0)` als geschützt. `Map.allowsHarm`
verlangt begehbare Endpunkte und prüft das geradlinige Segment zwischen
den Zellmitten. Auch die Berührung des Rechteckrandes sperrt die Aktion. Zum Prüfen
einer fehlenden Seite den Chunk `(1, 0)` offline entfernen und neu
starten. Der Einstieg `east` und die Bewegung dorthin werden
abgewiesen. Den Chunk offline wieder einsetzen, neu starten und
P225 ausführen.
[JADV-220](SPECIFICATION_de.md#v2-servergrundlage) · [P225](ACCEPTANCE_de.md#p225-gelände-und-bereichstrennung-prüfen)

## Bodenstücke platzieren und erneuern

Auf der [Fundwiese](../server/src/main/resources/maps/fundwiese.json)
liegen zwei Schilde und ein Stapel aus drei Kieseln. Die Map-Einträge
geben lokale ID, nullbasierte Zelle, Vorlagenadresse und Nachschubdauer
in Sekunden an. [Schild](../server/src/main/resources/items/uebungsschild.json)
und [Kiesel](../server/src/main/resources/items/flusskiesel.json) sind
separat gespeicherte Vorlagen. Änderungen daran wirken auf neue Stücke.

```java
var zone = worldMaps.openZone("map:fundwiese");
var piece = zone.findSites().getFirst().piece().orElseThrow();
var now = Instant.parse("2026-01-01T10:00:00Z");
var handle = objects.load("zone:fundwiese", Area.class).reference().orElseThrow();
var removed = worldMaps.takeGroundPiece(handle, piece.pieceId(), now).orElseThrow();
persistence.save(zone);
worldMaps.refillGroundItems(new AreaId("zone:fundwiese"), now.plusSeconds(30));
persistence.save(zone);
```

Servercode gibt die Zeit vor und ruft den Nachschub auch nach Neustarts
ausdrücklich auf. Der Aufruf prüft den aktiven oder wiederhergestellten
Bereich anhand seiner ID. Er löst Vorlagen für fällige Fundstellen auf,
bevor er Ersatzstücke einsetzt. Ein entladener Bereichshandle kann kein Stück entnehmen. Der Aufrufer speichert den Bereich, wenn
der neue Zustand dauerhaft werden soll. Die Entnahme gibt das Stück mit
seiner ursprünglichen Identität und seinen Attributen zurück. Ein
Inventarvorgang muss den Besitzwechsel noch bestätigen.

Der Fundstellen-Snapshot speichert die Platzierungs-ID in `name` und das
eingebettete Stück oder den UTC-Zeitpunkt `refillAt` mit `replacementId`.
Das Stück hat kein Ortsattribut. Ein Bereich ohne gespeicherte
Fundstellen behält eine leere Liste. Position oder Dauer in einer
lokalen Map-Definition bei gestopptem Server ändern und neu starten.
Bestehende Fundstellen verwenden Ort und künftige Dauer aus der aktuellen
Map. Eine laufende Frist und die Attribute eines vorhandenen Stücks
bleiben im Snapshot erhalten. Entfernen einer noch gespeicherten
Platzierungs-ID verhindert das Wiederherstellen. Zum Rückgängigmachen
bei gestopptem Server die vorherige Map-Datei wiederherstellen.
[P226](ACCEPTANCE_de.md#p226-bodenstücke-und-nachschub-prüfen)

## Besitz dauerhaft buchen

Den injizierten `PossessionService` mit einem aktuellen
`PlayerVisits.Visit` aufrufen. Auf der Fundwiese liegt am Einstieg ein
erreichbarer Schild. `shieldId` stammt aus `Area.findSites()`.
`now` ist die kontrollierte UTC-Zeit des Servers. Bei verlorener
Antwort dieselbe Auftrags-UUID und dieselben Parameter senden.

```java
var pickup = new Order(orderId, Action.PICKUP, shieldId);
var receipt = possessionService.submit(visit, pickup, now);
if (receipt.result() == Result.APPLIED) {
    possessionService.submit(visit, new Order(equipId, Action.EQUIP, shieldId), now);
}
```

`Order`, `Action` und `Result` gehören zu `PossessionReceipt`.
`Player.inventory()` liefert alte Inventareinträge und neue getragene
Stücke. Bereits identifizierte alte Stücke wechseln mit ihrer UUID in
den buchbaren Besitz. Generische Altinventareinträge belegen reguläre
Plätze. Ihre alten Attribute enthalten keine Masse und zählen mit
null Gramm zur Traglast. `player.ownership().possessions().hands()` liefert
Handplätze mit konkreten Stück-IDs. Ein Zweihänder verwendet in beiden
Händen dieselbe ID. `SPLIT` verlangt eine positive Menge und `MERGE` einen
bestehenden kompatiblen Zielstapel. `STORE` und `RETRIEVE` wechseln
zwischen getragenem Inventar und persönlichem Lager.
`DROP` legt am bestätigten Standort ab. Eine später erfolgreiche
Aufnahme verwendet dieselbe UUID.

Optionales `unitGrams` in der Gegenstandsvorlage legt die positive Masse
je Einheit für neue Exemplare fest. Die Standardwerte sind 100 für
Material, 1.500 für ein Schwert, 3.000 für einen Schild und 4.000 für einen
Zweihänder. Eine Massenerhöhung über 37.500 Gramm lässt sich in einer
isolierten Vorlage bei gestopptem Server prüfen. Neue Exemplare sind
dann zu schwer. Die vorherige Vorlage offline wiederherstellen und
P227 erneut ausführen. Gespeicherte Exemplare behalten ihre Masse.
Der Buchungsdienst verarbeitet Boden und Spielersnapshot gemeinsam.
[JADV-222](SPECIFICATION_de.md#v2-servergrundlage) · [P227](ACCEPTANCE_de.md#p227-besitzbuchung-prüfen)

## Offline-Weltordner pflegen

Das [Beispielmanifest](../server/src/test/resources/world-folder/World.json)
deklariert Format `1`, die Welt-`uuid`, `definitions` und `media`.
Jede Definition nennt ihre `id`, stabile `uuid`, `origin`, `license`
und eine Liste benötigter Mediennamen. Die typisierte Adresse bestimmt die
Datei in `definitions/`. Beispielsweise verwendet `npc:wache` die Datei
`definitions/npc~wache.json`. Die Datei ist eine V2-Attribut-Map mit der
passenden konkreten `class`. Ihr `name` für Maps oder `key` für Vorlagen
muss zur Adresse passen. Jede lokale Mediendatei unter `media/` nennt
Dateiname, SHA-256, Herkunft, Lizenz und `scope: offline`. Der Leser
begrenzt Medien auf 16 MiB pro Datei und 64 MiB pro Paket, auch beim
Zusammenführen. Er prüft diese Grenzen beim Lesen der Bytes.

Der [Katalog](../server/src/main/java/de/jadventure/application/world/authoring/WorldCatalog.java)
löst `extends` nur zwischen Gegenstandsvorlagen beziehungsweise zwischen
NPC-Vorlagen auf. Eigene Attribute überschreiben die Werte der Elternvorlage.
Beispielsweise lässt sich `maxHealth` in einer Arbeitskopie der
[Elternvorlage für die Wache](../server/src/test/resources/world-folder/definitions/npc~wache.json)
ändern, prüfen und anschließend `map:uferprobe` öffnen. Die abgeleitete
Wache übernimmt die Lebenspunkte und behält ihren eigenen Namen. Zum
Rückgängigmachen die vorherige Eltern-Datei wiederherstellen. Zyklen
melden die Kette der Adressen. Der Server prüft explizite Chunk-Daten,
typisierte Platzierungen sowie Verhaltenskennung und Parameter über
die regulären Konstruktoren.

`rename` passt Adressen, typisierte Platzierungsverweise und Elternbezüge
an und nennt jede Änderung. Die Definitions-UUID bleibt erhalten.
`compare` ordnet Definitionen nach UUID zu und zeigt geänderte Attribut-
und Manifestfelder. Medien werden nach Dateiname und hinterlegtem Nachweis
verglichen. `export` kopiert alle geprüften Abhängigkeiten. `import` führt
zwei vollständige Pakete zusammen und behält die UUID der Zielwelt.
Konflikte bei Definitions-IDs, UUIDs oder Medien brechen den Vorgang ab.
Jeder Schreibbefehl stellt ein validiertes Paket in ein neues Verzeichnis
außerhalb aller Eingabewelten. Dabei gelten auch für symbolische Links
die tatsächlichen Verzeichnisse. Das Werkzeug bereitet das Paket im
Elternverzeichnis des Ziels vor. Unter Windows koordinieren sich die
Schreibbefehle über `.jadventure-world.lock` im Elternverzeichnis. Nach
jeder Veröffentlichung gibt das Betriebssystem die Sperre frei. Das
Werkzeug prüft den freien Zielnamen und verschiebt den vorbereiteten Baum
atomar dorthin. Unter POSIX ersetzt das atomare Verschieben die eigene
leere Zielreservierung. Ein fehlgeschlagener Vorgang räumt sein
Zwischenverzeichnis und eine unbenutzte eigene Reservierung auf.
Rechte und Herkunft für eine Übernahme oder Weitergabe separat prüfen.
Die [Rasteranbindung](../server/src/main/java/de/jadventure/application/world/authoring/MapDraft.java)
des grafischen Editors bearbeitet die regulären Kartenattribute. Ergänze
[SceneArtwork](../protocol/src/main/java/de/jadventure/facade/game/client/protocol/SceneArtwork.java)
für ein Aussehen, das der reguläre Client darstellen kann. Die
[Prüfung des grafischen Editors](ACCEPTANCE_de.md#p260-den-grafischen-welteditor-prüfen)
deckt geprüfte Platzierungsänderungen, Chunkkoordinaten, Export und die
Freigabe an den Client ab.

[P246](ACCEPTANCE_de.md#p246-offline-weltordner-prüfen)

[DefinitionDraft](../server/src/main/java/de/jadventure/application/world/authoring/DefinitionDraft.java)
zeigt auf Grundlage der geprüften Katalogvererbung die Herkunft jedes
Felds. Reiter folgen der UUID aus dem Manifest. Zurücksetzen entfernt den
lokalen Schlüssel auf der ersten Ebene. Umbenennen überlässt die
Aktualisierung der typisierten Verweise dem Weltkatalog. Vor dem
Offline-Export prüft der Editor geöffnete und importierte Kataloge erneut.
[WorldBalance](../server/src/main/java/de/jadventure/application/world/authoring/WorldBalance.java)
lädt die reguläre Klassenausrüstung und vergleicht die aufgelöste
Kampfregel mit bestätigten Ausführungen in einem frischen Speicher.
Mit einer Klasse als optionalem Schlussargument führt `world-folder fight`
denselben Einzelklassenbericht wie der grafische Editor aus.
[AnimalAuthorPreview](../client/src/main/java/de/jadventure/client/view/AnimalAuthorPreview.java)
zeigt beim gewählten Phasenfortschritt dieselben Originalmodelle wie
der reguläre Client. Der isolierte Server-NPC liefert den Kollisionswert.
[P262](ACCEPTANCE_de.md#p262-grafische-definitionen-und-balancing-prüfen)

## Lokale Fundwiese anbinden

Der Server registriert `/local/meadow` bei ausdrücklicher Aktivierung und
behandelt nur aus IPv4-Loopback eintreffende WebSockets mit entsprechendem
Host und ohne Browser-Origin. Pro Nachricht wird ein generierter
`Transport` binär übertragen. Der Demo-Gruß verwendet Version 3 und keine
optionalen Merkmale. Die Sitzung nutzt `enter`, `play` mit `move`,
`pickup` oder `equip` sowie `leave`. Der Eintritt erhält den Besuch und die
Freigabe 1. Jede Verbindung zählt ihre Anfragen getrennt.

Ein gemeinsamer Worker ruft `PlayerVisits` und `PossessionService` abseits
des HTTP-Eventloops auf. Ein gemeinsamer Abgabeschutz beendet beim
Serverstopp die Annahme weiterer Socket-Callbacks. Der Worker arbeitet
bereits angenommene Aufträge ab und speichert offene Besuche. Bei einem
Schreibfehler bestätigt der Server kein `LEFT`. Pro Verbindung sind
Nachrichtengröße, ausstehende Aufträge und Sendeaufgaben begrenzt.
Die Inventarrevision bezieht sich auf den bestätigten Besitz.
Der Worker bestätigt fällige Schritte und
liefert vollständige Rahmen bei Eintritt, Abgang und Änderungen.
Bodenstücke tragen Koordinaten. Eigene getragene Stücke erhalten
zusätzlich eine Typangabe ohne Koordinaten. Für fremd getragene
Ausrüstung wird nur die sichtbare Art freigegeben. Der Client übernimmt
Netzwerkereignisse im jME-Hauptthread, aktualisiert Figuren und
Schildmarkierungen und wendet die bestehende SDL-Eingabe und Kamera an.

[P230](ACCEPTANCE_de.md#p230-zwei-lokale-desktopprofile-prüfen)

## Kampfschritte simulieren

Der Serveraufrufer startet die Uhr eines Bereichs über
`CombatService.advance(visit, 0)`. Ein neu oder erneut belegter Bereich
startet beim aktuellen Weltschritt. Ein Bereich mit noch aktiven früheren
Aufenthalten holt jeden fälligen Schritt nach. Neue Aufträge und
Wiederbelebungen setzen den aktuellen Weltschritt voraus.
Beim Nachholen behalten bereits angenommene Aufträge ihre exakten Ziele.
Später eingetretene Spieler erhalten keine rückwirkenden Aktionen oder
Bewegungsschritte. Ihre aktuell belegten Zellen sperren weiter die Bewegung.
`inCombat(visit)` fragt die persönliche Frist auch in einer Zone ohne
gestartete Kampfuhr ab. Schritt 1 entspricht 50.000.000 Nanosekunden.
Bewegungsanforderungen verwenden dieselbe Zeitbasis. `submit(visit, order)`
bindet eine UUID des Auftrags, eine `CombatActionId` und eine `NpcTarget`- oder
`PlayerTarget`-Kennung. `Receipt` bestätigt Annahme oder Ablehnung. Die Liste
von `Release` liefert die Entscheidung bei Auslösung oder Unterbrechung.
Mit `cancel(visit, orderId)` kann nur der ursprüngliche aktive Aufenthalt
die noch wartende Phase dieses Auftrags beenden. Ein erneuter Abbruch
des bereits beendeten Auftrags verändert keine andere vorbereitete Aktion.

Für ein Beispiel in [CombatServiceTest](../server/src/test/java/de/jadventure/application/world/CombatServiceTest.java) den Schritt 17 und das
bestätigte Schwert verfolgen. Für eine Änderung die Reichweite des Zweihänders
in [CombatActions](../server/src/main/java/de/jadventure/business/world/combat/CombatActions.java) testweise von zwei auf eine Zelle senken.
Die Torprobe meldet aus zwei Zellen Entfernung `RANGE`. Den Wert zurücksetzen
und [P236](ACCEPTANCE_de.md#p236-kampfschritte-prüfen) ausführen. Beim Wiederherstellen eines [Players](../server/src/main/java/de/jadventure/business/world/player/Player.java) ohne
`combatVitals` gelten volle Ressourcen. Die normalen Speicheraufrufe übernehmen
bestätigten Zustand. Ein kanalisierter Zauber, eine Kampfquittung und ein
Wiederbelebungsangebot gelten für den laufenden Prozess.

[JADV-225](SPECIFICATION_de.md#v2-servergrundlage) · [P236](ACCEPTANCE_de.md#p236-kampfschritte-prüfen)

Der Kampfschritt leitet Waffenübung aus dem tatsächlichen Lebensverlust nach
Abwehr und Schadenszuordnung ab. Für jede Waffenart zählt im ursprünglichen
Auftrag die höchste Stufe eines berechtigten Gegners.
[WeaponPractice](../server/src/main/java/de/jadventure/business/world/combat/WeaponPractice.java)
verwaltet die Zehntelwerte und die Originalaufträge im Attribut. Beim Verlassen,
Reisen, Training und Buchen von Gegenständen speichert die Spielfigur dieses
Attribut mit. Die generierte private Kampfsicht überträgt Ränge und genaue
Fähigkeitsquellen. Autorisierte Sichtaktualisierungen verwalten die Schnellplätze
im Desktop. Eine zugeordnete Antwort liefert die Rückmeldung zum Auftrag.
[P263](ACCEPTANCE_de.md#p263-waffenübung-und-ranggebundene-schnellplätze-prüfen)


## Lokale Konten und Sitzungen anbinden

`AccountWire` vereinbart vor Zugangsdaten das lokale Protokollprofil v3 mit Korrelation und Freigabe. `AccountLink` verfolgt Request-ID, Besuch und Freigabe. Browserformulare und WebSocket rufen dieselbe Kontoverwaltung über den Account-Worker auf. `AccountWorld` übersetzt die gewählte Figuren-UUID in einen echten `PlayerVisits.Visit` und prüft diesen Besuch bei Spielaktionen und Belegabfragen. Antworttexte enthalten Statuscodes und freigegebene Spieldaten.

`Account.account_admin` meldet die aktuelle Kontorolle für die eigene
spielfähige Figurenliste. Außerhalb der Welt nimmt `admin-roster` den
Kontonamen entgegen und liefert `Account.admin_roster`. `LocalAccounts`
prüft die genaue Freigabegeneration und Rolle beim Lesen des Registers.
Das typisierte Ergebnis enthält nur Name und Rasse.

`delete-preview` und `delete-confirm` verwenden `Roster.selected` für die Figuren-UUID und `Account.replacement` für die bestätigte Auftrags-UUID. Die Browserformulare halten eine eigene Vormerkung. `LocalAccounts` veröffentlicht den neuen Registerstand nach dem atomaren Schreiben. `Store.saveAll` kann exakte Adressen gemeinsam mit den aktualisierten Snapshots sperren. Ein alter Spielstand am gesperrten Namen wird auch nach Neustart nicht geladen. `AccountSocket` wiederholt fehlgeschlagene Bereinigungen pro Figur. `CombatService` bestätigt die Freigabe erst nach der Ruhefrist.

[JADV-226](SPECIFICATION_de.md#v2-servergrundlage) · [P231](ACCEPTANCE_de.md#p231-lokale-konten-und-sitzungen-prüfen) · [P255](ACCEPTANCE_de.md#p255-figurenlöschung-und-sitzungsbereinigung-prüfen)

## NPC-Reviere und Wiederkehr einrichten

Eine NPC-Vorlage kann `npc-behavior:patrol-guard`, `npc-behavior:prey`,
`npc-behavior:pack`, `npc-behavior:alpha` oder `npc-behavior:dragon`
verwenden. `sight` misst Sichtweite in Rasterzellen. `interval` misst die
Kampfschritte zwischen Bewegungen. Die bisherigen Gate-Watch-Parameter
bleiben verwendbar. Das Element unter `npcPlacements` gibt Heimat,
Patrouillenpunkte, Revier und Wiederkehr an.

```json
{
  "id": "watch",
  "position": {"x": 2, "y": 2},
  "template": "npc:guard",
  "habitat": {
    "patrol": [{"x": 3, "y": 2}, {"x": 4, "y": 2}],
    "territoryRadius": 6,
    "minimumLevel": 2,
    "maximumLevel": 4,
    "respawn": {"kind": "FIXED", "seconds": 30}
  }
}
```

Füge bei einem budgetierten Wächter, Beutetier, Rudelmitglied oder Alpha
optional `behavior.parameters.hunt` hinzu. Das Beispiel verwendet die
Referenzverteilung und das registrierte Alpha-Verhalten.

```json
{"helpers":1,"callRadius":3,"returnSteps":15,"restSeconds":4,"regenSeconds":2,"regenPercent":40}
```

Ein Kampf gewinnt höchstens einmal bis zu `helpers` berechtigte Rudelhelfer.
Das Verhalten erlaubt null für Wächter und Beutetiere, einen für ein
Rudelmitglied und zwei für einen Alpha. Die optionale `callRadius` reicht
von 1 bis 8 Feldern und setzt einen zugelassenen Helfer voraus. Der Vorgabewert
ist 5. `returnSteps` reicht von 0 bis 100 und wirkt als Mindestabstand
zusätzlich zum normalen Bewegungstakt des NPCs. `restSeconds` und
`regenSeconds` reichen von 1 bis 30. Die Vorgaben sind 3 und 1.
`regenPercent` reicht von 0 bis 50 und ist mit 25 vorbelegt. Null deaktiviert
die Heimkehrheilung. Erst ein begehbares und freies Heimatfeld ermöglicht
vollständige Heilung und Ruhe. Beim Speichern des Bereichs trägt nur der
ursprüngliche NPC sein `huntTiming`. Die Frist trägt keine Zielbindung in
den nächsten Ladevorgang. Vergleiche das Budget und führe vor der Freigabe
[Prüfung P274](ACCEPTANCE_de.md#p274-autorisierte-npc-jagdprofile-prüfen) aus.
Stelle das frühere Profil im Offline-Entwurf wieder her, um es für neu
angelegte NPCs zurückzunehmen.

Für Jagdfristen `kind` auf `HUNT` setzen sowie `minimumSeconds` und eine
`huntArea` ergänzen. Gleich benannte Jagdgebiete teilen beobachtete
Jagdeinheiten innerhalb desselben geladenen Bereichs. Eine fehlende
`habitat`-Angabe behält die frühere stationäre Platzierung ohne automatische
Wiederkehr. Bereits vorhandene Bereichs-Snapshots laden ihre gespeicherte
NPC-Liste. Eine Zone mit leerer Altliste wird beim Laden nicht aufgefüllt.

Zum Prüfen die [Wachenprobe](../server/src/test/java/de/jadventure/application/world/NpcWorldTest.java) vorübergehend mit geschlossenem Tor
weiterfahren und die unveränderte bestätigte Position vergleichen.
Die Änderung zurücknehmen und [P235](ACCEPTANCE_de.md#p235-npc-verhalten-und-wiederkehr-prüfen) ausführen. Für Bereiche ohne Spieler
`CombatService.advance(areaId, step, now, groups)` mit bestätigten Gruppen
und derselben kontrollierten Simulationsuhr wie bei anderen Bereichen
aufrufen. Dieser Aufruf prüft auch Echtzeitfristen und liefert die
wirksame Abrechnung nach Freigabe der Weltmonitore. [JADV-228](SPECIFICATION_de.md#v2-servergrundlage)

## Persönliche Sicht synchronisieren

`PersonalViews.open(visit)` bindet eine Ansicht an den bereits autorisierten
Aufenthalt. Der Aufrufer hält den `Session`-Handle nur in der Verbindung,
die diesen Aufenthalt besitzt. `frame(session, base, rebuild)` bestätigt
Sicht sowie Erkundung. `walk` und `approach` prüfen freigegebene begehbare
Zellen. `groundTarget` löst nur eine vorher ausgegebene und noch sichtbare
Bodenreferenz auf. Die Aufnahme bleibt eine Besitzbuchung.

`TerrainSight` prüft die komplette Linie vom Mittelpunkt der bestätigten
Zelle. Ein geschlossenes Tor, eine undurchsichtige Zelle oder ein
fehlender Chunk stoppen den Strahl. Das undurchsichtige Zielfeld selbst
bleibt sichtbar. `~` in einer Geländezeile beschreibt ein transparentes
Hindernis. Es blockiert Bewegung, lässt aber Sicht durch.
`Exploration` speichert feste zuletzt selbst gesehene Symbole als eigenes
`GameObject` mit Figur- und Bereichs-ID. Nur tatsächlich sichtbare
Änderungen werden übernommen. Figuren, Gegenstände und aktuelle
Torzustände gelangen nicht in diese Datei.

Der generierte `Transport` führt Besuch und Freigabe. Die
`Account`-Operation `frame` transportiert `Play.sequence` und
`Play.base`. Basis 0 ersetzt eine Ansicht. Ausbleibendes Gelände im
Teilbild erhält das bestätigte Fenster. `TerrainDelta` verwendet
absolute Weltkoordinaten, 15 Bit je Achse, und ein Fenster von 96 × 96
Zellen. `own` und `recalled` übertragen geordnete Paare aus Feldindex
und Symbol mit je 16 Bit little-endian. `hide` entzieht Sicht über eine
Bitmaske. Entfernte Objekte verwenden `actor:<kennung>` oder
`item:<kennung>`. Ein Fensterwechsel liefert eine neue gefilterte Basis.

Im Client verarbeitet `PersonalViewState` nur passende Besuchs- und
Freigabewerte. Die Lücke löscht aktive Projektionen und verlangt Basis 0.
`PersonalViewScene` zeichnet freigegebene Felder farbig und Erinnerung
grau. Die andockbare Karte nutzt dasselbe bestätigte Gelände und die
bestätigte Beobachterposition. Sie zeigt den aktuellen Ausschnitt von
96 × 96 Zellen aus der Freigabe. Kartendarstellung und Klickauswertung
nutzen denselben Weltursprung. Kamerabefehle ändern `CameraRig` lokal
anhand des nach dem Andocken verbleibenden Sichtfensters. Geländeansicht
und Erinnerung bleiben an die bestätigte Spielerbewegung gebunden.

Ein Treffer im Spielfeld sammelt die aktuell identifizierten Figuren
der getroffenen Zelle. Die Auswahl hält die genauen freigegebenen
Referenzen und sortiert die Einträge für die Darstellung. Eine Auswahl
ändert das lokale Ziel. Eine spätere Handlung prüft die Referenz erneut
über `AccountDesktopView` und den bestehenden generierten Spielauftrag.
Eine Basislücke, ein Entzug oder ein Besuchswechsel löscht die Karte,
offene Überlagerungsauswahlen und veraltete Ziele.

Der Kontogruß fordert die Merkmale 16 und 32 gemeinsam an. Der native
Desktop bietet zusätzlich vor der Anmeldung das optionale Merkmal 8 an.
Bietet der Server ebenfalls Merkmal 8 an, sendet er jeweils ein
`Transport.update` für den exakten Aufenthalt und seine Freigabe.
Die Kontouhr fasst Weltänderungen zusammen, solange die Darstellung die
Bestätigung schuldet. Der Renderthread übernimmt ein passendes Teilbild,
der Kontoworker sendet `Transport.applied` mit dessen Sequenz. Eine Lücke
leert die Szene und sendet `Transport.rebuild` für die verworfene Sequenz.
Die nächste Beobachtung folgt in beiden Fällen denselben Sichtregeln
wie eine Abfrage. Die Sichtbestätigung trägt keine Auftragsnummer.
Die getrennte Antwortwarteschlange liefert Auftragsantworten und
Originalbelege auch bei ausstehender Sichtbestätigung. Clients mit dem
bisherigen Profil fragen jeweils einen Sichtstand ab. Bei jedem neuen Besuch oder einer Sitzungsübernahme erteilt die Verbindung eine neue Freigabe und beginnt die Sequenz erneut. Die Kontoverbindung bezieht veröffentlichte Figurennamen aus der bestätigten Figurenwahl. Technische Speicherkennungen bleiben auf dem Server. Nach einer unklaren Besitzantwort kann der Besitzer den Beleg über die Auftrags-UUID abfragen.

Ein persönlicher Aufnahmeauftrag speichert seinen opaken Ausgabe-Alias
zusammen mit der Buchung. Eine identische Wiederholung liefert den
dauerhaften Beleg auch nach einem Neustart. Ein anderer Alias darf
denselben Auftrag nicht wiederverwenden. Abgewiesene private
Aufnahmebelege liefern keine Stück-UUID. Tragebestand und eigene
Handplätze wechseln mit der bestätigten Besitzrevision. Fremde
Handplätze liefern nur sichtbare Ausrüstungskategorien.

Eine Fehlerantwort auf eine ausstehende Sichtanfrage entzieht die
Ansicht bis Basis 0. Fehler einer Spielhandlung wirken auf diese
Handlung. Nach dem Entzug eines Felds müssen verbleibende Figuren und
Bodenstücke weiterhin auf aktuell freigegebenen Feldern stehen.

[P232](ACCEPTANCE_de.md#p232-persönliche-sicht-und-neuabgleich-prüfen)

## Persönliche Siege bestätigen

`CombatService` erfasst im geladenen Bereich die wirksamen Beiträge.
Der Übergang von lebend zu tot hinterlegt die NPC-UUID und die
Beteiligten als `NpcDefeat`. Der Bereichssnapshot hält diesen offenen
Nachweis bis zur Bestätigung. Der reine Kampfschritt führt dabei keine
Speicheroperation durch. Der autoritative Bereichsschritt bestätigt
danach alle vorgemerkten Siege desselben Ladehandles, auch nach Neustart
und ohne Besucher. Nach einem Schreibfehler bleiben die offenen Siege
für den nächsten gültigen Schritt erhalten. `RewardService.confirm` kann
den eigenen Beleg auch über einen aktuellen Besuch prüfen. Die Buchung verbindet den Bereich ohne offenen Sieg und das aktualisierte
`RewardBook` durch `Store.saveAll`. Ein Wiederholungsversuch liest zuerst
den ursprünglichen Beleg. Eine verlorene Commit-Antwort lässt sich durch
den gespeicherten Bereichsstand abgleichen. `inbox` zeigt nur Ansprüche
und Erfahrung der autorisierten Figur. Bei `collect` bucht derselbe
Speicher die beanspruchte Stück-UUID, den Bestand und den Besitzbeleg
zusammen mit dem Verbrauch des Anspruchs. Eine zweite Anmeldung kann den
ursprünglichen Beleg nach Wiederaufnahme über dieselbe Auftrags-ID abrufen.

Die Übungstabelle verwendet einen unabhängigen Materialwurf und einen
Ausrüstungswurf mit exklusiven Qualitätsalternativen. Klassenvorräte,
Gruppenverwaltung, Quest-Pflichtstücke und freigegebene Autorentabellen benötigen
jeweils ihren eigenen Anschluss.

[JADV-229](SPECIFICATION_de.md#v2-servergrundlage) · [P237](ACCEPTANCE_de.md#p237-persönliche-beute-prüfen)

### Persönliche Beute konfigurieren

Eine NPC-Vorlage kann `loot` mit `copper`, `openDragon`, `partyRadius`,
`sources` und optional `required` enthalten. Jede Quelle legt für
`GREY`, `WHITE`, `GREEN`, `BLUE`, `SILVER`, `GOLD` und `empty`
genau 1.000.000 Wahrscheinlichkeitsmarken fest. Gib auch Nullwerte an.
Jede positive Qualität braucht für jede Klasse mindestens eine Variante.
Eine Variante enthält `grade`, die bewertete Gegenstandsvorlage
`template`, `professions` und das relative `weight`. Eine leere
Klassenliste erlaubt alle Klassen. Die Qualitätsstufe der Vorlage muss
der Variante entsprechen. Ein Pflichtstück nennt `quest` und die
passende Abgabevorlage `template`. Die ursprünglich aktive Quest und
die bestätigte Quelle geben dieses unteilbare Original frei.
`rewardMaterials` enthält weiterhin die garantierten Materialien.

Für normale feindliche Kreise schließt die Aufnahme nach Schritt 19.
Setze `openDragon` nur bei einem Drachen, um später weitere Kreise
zuzulassen. Ein positiver `partyRadius` schließt lebende Mitglieder eines
berechtigten gewöhnlichen Kreises nach direktem Abstand ein. Der
Verzichtsbonus gilt nur im ursprünglichen ersten Kreis.

Sende `LootExchange.SET_PREFERENCE` über `Play.loot` mit einer
Mindestqualität von 0 bis 6. Sechs lehnt optionale Ausrüstung ab.
`CLAIM_BATCH` erhält eine Auftrags-UUID und bis zu zehn ausgewählte
IDs. Bei leerer Auswahl gelten die ältesten verfügbaren Ansprüche.
`BATCH_RECEIPT` verwendet dieselbe UUID. Ohne Übertragung entsteht
kein Sammelbeleg. Die Auftragsidentität gehört zur autorisierten Figur
und zur Sammelabholung. `LIST` liefert die eigene gebuchte Erfahrung,
den Kontostand, die Mindestqualität und den Resthinweis.

[P280](ACCEPTANCE_de.md#p280-gewichtete-persönliche-beute-und-abholung-prüfen)

## Öffentliche Übergänge definieren

Füge dem Map-Snapshot ein Array `transitions` hinzu. Jeder Eintrag enthält `name`, die nullbasierte Zelle `source`, die typisierte `destination` und den Namen `entry` der Zielzelle. Aussagekräftige Ziele stehen unter `entries` in der Ziel-Map. Der Offline-Katalog prüft jede Verbindung und aktualisiert passende Zielzonen bei Map-Umbenennungen. Die Beispielkarten verwenden `zone:fundwiese/zum-uebungsplatz` und `zone:uebungsplatz/zur-fundwiese`.

Der generierte Account-Vertrag verwendet `Play.action = travel`, eine UUID in `action_id` und `item = zone:<quelle>/<übergang>`. Eine private Abfrage verwendet `travel-receipt` mit derselben UUID. `TRAVEL_CONFIRMED` enthält Quellübergang, Zielzonen-ID in `notice` und die ganzzahligen Ankunftskoordinaten `x` und `y`. Eine historische Antwort verändert die autoritative aktuelle Freigabe nicht.

[P240](ACCEPTANCE_de.md#p240-öffentliche-übergänge-prüfen)

Setze `passage` im Übergang einer Map, wenn der Einzelserver Preis oder
Zutritt prüfen soll. `price` enthält den Preis in kleinsten Währungseinheiten,
`groupRequired` verlangt eine aktuelle Gruppe und `capacity` begrenzt die
Aufenthalte im Ziel. Bei null gilt die gewöhnliche Zellprüfung.
`alternatives` enthält geprüfte Einstiege in ihrer Reihenfolge.
`condition` prüft bei Bedarf bestätigten Ruf, Mitgliedschaft und Rang.
Am Kontoterminal folgen auf `travel-preview` die Bestätigung `travel-confirm`
mit derselben Reise-UUID und bei Bedarf `travel-receipt` für den Originalbeleg.
[P272](ACCEPTANCE_de.md#p272-einen-bestätigten-lokalen-übergang-prüfen)

## Handel und Tausch buchen

`TradeService.browse` und `preview` benötigen einen aktiven `Visit`,
die registrierte Market-ID und die UUID des lebenden Händlerexemplars.
`confirm` erwartet die vorher ausgegebene Vorschau-ID und eine separate
Auftrags-UUID. Die Vorschau bindet den Aufenthalt, das Händlerexemplar,
die Bestands-, Spieler- und Wallet-Version und eine Frist von 30 Sekunden.
Bestand und Rechte werden am selben Kontakt erneut geprüft. Steuerung
und Uhrzeit kommen vom Server.

Ein `Market` speichert feste Einheitstarife, begrenzte einzelne Stücke
und private Rückkaufsrechte. Ein Preis von null ist gratis, ein
Verkaufswert von minus eins schließt den Ankauf aus. Einheitstarife verwenden
ganzzahlige kleinste Währungseinheiten. Der Gesamtpreis ist Tarif mal
geprüfte Stapelmenge. Ein Warenkorb umfasst höchstens
16 Einzelstücke oder ganze Stapel. Rückkauf verwendet den ursprünglichen
Erlös und dieselbe UUID. Stapel werden beim Handel vollständig übertragen.
Dynamischer Nachschub, abgeleitete Wertbudgetpreise und Handelsdialoge
benötigen gesonderte Produktabläufe.

`openSwap`, `offer`, `consent` und `confirmSwap` bilden den direkten
Tausch. Beide Spieler sehen dieselbe Revision, die angebotenen Stückdaten
und das Geld je Seite. Neue Angebote löschen beide Zustimmungen.
Die Reservierung gilt für laufende Aufenthalte und endet bei Abbruch
oder nach zwei Minuten. Normale Besitzaktionen dürfen reservierte
Stücke nicht ändern. Der Dienst legt beim Commit zwei abgeglichene
Spielerstände, Wallets, den Beleg und die einmalig beschreibbare
Zuordnung unter `trade-commit/<vorschlags-uuid>` in dieselbe atomare
Ablage. Die Warenkorbbestätigung nutzt dieselbe Zuordnung. Bei einer
Wiederholung des bestätigten Vorschlags und seiner Revision erhält jede
berechtigte Figur ihren persönlichen Beleg aus dem ursprünglichen
Auftrag. Eine neue Auftrags-ID lässt den ursprünglichen Belegschlüssel
bestehen. Der Abgleich prüft jeden noch aktiven Aufenthalt einzeln und
übernimmt den neuesten gespeicherten Besitz vor Freigabe der restlichen
Reservierungen. Die serverseitige API übernimmt diese Prüfung ohne zusätzliche
Wire-Operation.

`Wallet` ist ein eigenes `GameObject` mit Adresse `wallet/<figurenschlüssel>`,
`balance` als nichtnegativem `long` und eigener Snapshot-Version.
Ein fehlender Wallet-Snapshot entspricht null Einheiten. Zum Vorbereiten
einer Buchung `withBalance` mit dem geprüften Endbetrag aufrufen. Es
erzeugt genau eine nächste Version. `Persistence.commitTrade` kann die
Wallet gemeinsam mit anderen vorbereiteten Spieler- und Fachsnapshots
in `Store.saveAll` schreiben. `TradePlayer` übergibt die laufende
Figur, den vorbereiteten Besitz und den bisher gespeicherten Anzeigenamen.
Der Wallet-Schlüssel behält ein numerisches `#`-Suffix der Figur. Beutelöhne und Reisegebühren können
diesen Vertrag im selben Commit verwenden. Erst nach Commit veröffentlichen.
Positions- und Attributdaten bleiben in normalen Spieler-Snapshots.

[P242](ACCEPTANCE_de.md#p242-handel-und-tausch-prüfen)

Ein Markt kann unter `visitorRules` seine Fraktion und eine geordnete Liste
von Ausschlüssen oder Preiskategorien angeben. Jede Kategorie enthält eine
Priorität, ihre Bedingung und bei Bedarf absolute Beträge für bestimmte
Vorlagen. Die Bedingung prüft Ruf, Mitgliedschaft und Rang. Der Markt prüft
beim Laden überlappende Kategorien gleicher Priorität sowie die Grenzen
beider Handelsrichtungen. Für Quests stehen `minimumRank` und `membership`
in den Bedingungen der Definition.

Eine geschützte NPC-Vorlage legt unter `factionProtection` die Attribute
`faction`, `standingLoss` und `restitution` fest. Die kopierte Regel gilt
für den tatsächlich platzierten Zeugen. Die Kampfsimulation meldet nur
erkannte wirksame Ereignisse. `QuestBook` speichert Vorfall und Originalbeleg.
Der generierte Marktvertrag gibt der Figur ihre örtlichen Vorfälle aus und
bereitet einen gesonderten bestätigten Ausgleich vor. Buch und Geldbörse
werden im selben versionierten Schreibvorgang bestätigt.
[P265](ACCEPTANCE_de.md#p265-fraktionsbedingungen-preise-und-ausgleich-prüfen)

## Nativen Kontoclient pflegen

Die Oberfläche verwendet die aus V1 weiterverwendete jME-Anwendung
und den SDL-Eingabestrom.
[DesktopAccount](../client/src/main/java/de/jadventure/client/DesktopAccount.java)
verarbeitet je eine ausstehende Anmeldung, Figurenwahl oder Wiederaufnahme.
Er gibt die Verbindung nach Aufnahme an die Spielansicht und erhält sie
nach Ende der letzten Abfrage zurück. Der Desktop erfasst die ursprüngliche
Frist vor der Bereinigung der Szene. Nach Abschluss von READY durch
`AccountLink` prüft der Worker dieselbe Frist erneut. Erst dann darf er
`resume` senden. Der Worker erfasst die Zeit der zugeordneten Antwort.
Ein verzögerter Render-Schritt kann eine fristgerechte Antwort weiterhin
übernehmen. Bei einer verspäteten oder verlorenen Antwort sowie bei
Abbruch übernimmt die Anmeldung wieder die Kontrolle.
[PersonalViewState](../client/src/main/java/de/jadventure/client/view/PersonalViewState.java)
verwirft Modelle und Auswahl bei Lücken und beim Entzug der Freigabe.

Das [generierte Schema](../protocol/src/main/resources/account.proto)
ergänzt Rasse, Körperform, exakten Empfänger und eigene Kampfsperre
optional. Der Katalog nennt die wählbaren Körperformen. Frühere
Standardformen und unbekannte Körperdetails bleiben männlich dargestellt.
Eine identifizierte Spielerfigur kann Rasse, Körperform, dauerhafte Klasse
und sichtbare Ausrüstung zeigen. Anonyme Umrisse verzichten auf
identifizierende Details. Genaue Stück-UUIDs und bestätigte Eigenressourcen
bleiben privat. Sichtbare Zeilen enthalten Grundkategorie, Modellform,
Plätze und freigegebene Grundstufe. Die Bodennachricht behält ihren opaken
Alias und kann Form und Grundstufe enthalten.

Die [persönliche Projektion](../server/src/main/java/de/jadventure/application/world/PersonalViews.java)
liefert `VisibleActor.animation` mit dem optionalen Startschritt
`animation_start_step` in Feld 31, der abgelaufenen Zeit in Sekunden
in Feld 6 und der optionalen Dauer `animation_duration` in Sekunden in
Feld 32. Der Start verwendet die Serveruhr des Gebiets in 50-ms-Schritten.
Position in Metern und Blickrichtung im Bogenmaß stammen aus derselben
Beobachtung. Eine
neue Szene übernimmt die abgelaufene Zeit. Zwischen bestätigten
Beobachtungen kann der Client die Pose weiter abspielen. Beim Wechsel
von Modell oder Ausrüstung werden die Formen aktualisiert, während die
aktuelle Beobachtung ihre Phase behält. Ältere Frames ohne Startfeld
liefern eine Pose ohne festen Zeitanker.

`Play.tick` enthält den zuletzt bestätigten Gebietsschritt auch dann,
wenn ein Frame eine unveränderte Figur auslässt. Feld 33 ergänzt in
Drahtversion 3 die optionale `ActorGesture` für identifizierte Spieler.
Sie enthält `ATTACK` oder `BLOCK` mit eigenem Startschritt, abgelaufenen
Sekunden und Dauer. Die Oberkörperpose kann über der bestätigten
Gangart laufen. Die Geste enthält weder Zielreferenz noch Ergebnis.
Ältere Clients überspringen die neuen Felder.

Sieht ein Beobachter die Landung in Schritt 23, enthält die
Figurennachricht beispielsweise diese Phasenfelder.

```json
{"animation":"LANDING","animationStartStep":"21","elapsed":0.1,"animationDuration":0.2}
```

Das registrierte Drachenverhalten verwendet `Npc.Motion` für
Bodenbewegung, Flug, Landung und harmloses Feuer. Bei Kampfauslösung
kann dieselbe Beobachtung eine Bisspose liefern. Die Szene steuert
Gliedmaßen, Flügel, Höhe und Kiefer anhand der Serverphase.

Passe für eine sichtbare Änderung die Auslenkung der Flügel in
`FigureModel.poseDragon` an und baue neu. Flug und Landung teilen einen
Flügelschlagzyklus von sechzehn 50-ms-Schritten. Zyklus und
bestätigten Startschritt beim Ändern der Auslenkung beibehalten.
Vergleiche beide Beobachter mit [P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen)
und stelle zur Rücknahme den ursprünglichen Wert wieder her.

Passe eine prozedurale Form in
[FigureModel](../client/src/main/java/de/jadventure/client/view/FigureModel.java)
an. Ändere zum Beispiel die Oberkörperbreite, baue neu und vergleiche
beide Formen in Vorschau und freigegebener Welt. Setze die Änderung für
das frühere Modell zurück. Texturen und Snapshots brauchen keinen
Neuaufbau. Die Welt verwendet Meter. SDL und Werkzeuge verwenden
Framebuffer-Pixel ab links oben. Die lokale Geste bewegt nur das Modell.
Anlegen, Aufnehmen, Gehen und Annähern verwenden die bestehenden
Serveroperationen.

Passe eine eigene Ausrüstungsform oder ihre Farben in
[EquipmentModel](../client/src/main/java/de/jadventure/client/view/EquipmentModel.java)
an. Holz, Stahl, Leder, Messing, Segeltuch und Stoff sind Farbtöne auf
dem gebündelten Unshaded-Material. Dolch und Robe bekommen getrennte,
begrenzte Qualitätsdekorationen. Fehlt eine Dekoration, bleibt die
Grundform verwendbar. Ändere für eine Materialprobe den Farbton der
Robe, baue neu und vergleiche Form, Kleidungsplatz und Stückidentität
mit der früheren Fassung. Setze zur Rücknahme den Farbwert im Java-Code
zurück.

`item:starter-boots` verwendet `FEET`, `item:travel-cloak` verwendet
`BACK` und `item:starter-robe` verwendet `CHEST`. Diese Einzelstücke
verwenden in Snapshots die vorhandene Kategorie `MATERIAL`. Schlüssel
haben Bodenformen. Anlegen, Ablegen und Ausrüstungssätze verwenden die
vorhandene genaue UUID und Revision. Kleidung nutzt Darstellungsplätze
und bewahrt das Waffen- und Werteverhalten. [P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen)

[NativeDesktop](../client/src/main/java/de/jadventure/client/NativeDesktop.java)
verwendet [DesktopLayout](../client/src/main/java/de/jadventure/client/DesktopLayout.java)
für Zeichnung und Trefferprüfung. Andockflächen reservieren Platz
neben der Kamera. Frei liegende Werkzeuge fangen Zeigereingaben in
der verbleibenden Kamerafläche ab. Charakter und Umgebung lesen den
aktuell freigegebenen Frame. Rückmeldungen bleiben lokal beim
aktuellen Besuch.

[DesktopPreferences](../client/src/main/java/de/jadventure/client/DesktopPreferences.java)
verwendet den Loopback-Port und die Figuren-UUID als Profilschlüssel.
Die Einstellungen speichern freie Positionen relativ zur verfügbaren
Fläche und lesen ältere Dateien mit Andockseiten. Änderungen sperren
die Begleitdatei, lesen den aktuellen Profilstand und ersetzen die
Datei atomar. Zurücksetzen betrifft nur das aktive Profil. Verwende
zum Prüfen einer Layoutänderung eine getrennte Einstellungsdatei,
gruppiere zwei Werkzeuge an einer Andockseite und verschiebe ein drittes
über das Spielfeld. Ändere die Fenstergröße, starte neu und vergleiche
Kamera- und Zeigerrechtecke. Setze das Profil für die ursprüngliche
Anordnung zurück.

[P233](ACCEPTANCE_de.md#p233-den-nativen-kontoclient-prüfen)

## Gruppen und privaten Chat anbinden

Sende im generierten `Account`-Vertrag die Operation `social` mit einem `special`-Objekt. Das Feld `action` wählt beispielsweise `read`, `invite`, `accept`, `share`, `follow` oder `chat`. `name` bezeichnet einen vollständigen Figurennamen und `offer` eine konkrete Angebots-UUID. Für `chat` sendet der Client `channel` als `GROUP`, `SAY` oder `WHISPER` und den Text als `body`. Antworten enthalten die aktuellen Mitglieds-, Angebots- und Nachrichtenzeilen. Der Client behandelt diese Meldungen getrennt von persönlichen Sicht- und Inventarrahmen.

Im Desktopclient lässt [AccountDesktopView](../client/src/main/java/de/jadventure/client/AccountDesktopView.java)
Sozialabfragen und Spielfeld-Frames über denselben seriellen Konto-Worker
laufen. `DesktopSocialState` hält die aktuelle Mitglieds- und Angebotsansicht,
den offenen Sozialauftrag, Rückmeldungen, den Entwurf und zugestellte
Chatzeilen. Der Server legt den Empfängerkreis fest. Eine Antwort mit
der eigenen Chatzeile bestätigt die Annahme. Der Server prüft die
Zustellung für jeden Empfänger gesondert. Erhalte bei einer Ablehnung
den Entwurf und neuere Texteingaben. Entziehe bei fehlgeschlagener
Aktualisierung die alte Gruppenansicht und veraltete Angebotsaktionen.

Die Einträge `GRUPPE` und `CHAT` in [DesktopPreferences](../client/src/main/java/de/jadventure/client/DesktopPreferences.java)
erlauben getrennte Werkzeuganordnungen. [NativeDesktop](../client/src/main/java/de/jadventure/client/NativeDesktop.java)
führt Textfelder und Eingabefokus. Prüfe bei einer Änderung der
Bedienung ein Angebot und eine Direktnachricht mit der P239-Probe für
zwei Konten. Tippe danach bei fokussiertem Chatfeld Buchstaben, die
auch Spielkürzel sind. Das ändert den Entwurf bei unverändertem
Spielzustand. Setze nur das Testprofil für die Standardanordnung zurück.

`SocialService.activeGroups` liefert eine unveränderliche Zuordnung bestätigter aktiver Figuren zu Gruppen. Erfasse sie vor Bereichs- und Kampfsperren, wenn ein Aufrufer bestätigte Gruppen für Kampfschritte verwendet. Leite einen bestätigten Besuchswechsel an `AccountWorld.transferSocial` weiter. Das beendet die alte Route und alte Nachrichten, während die Gruppe bestehen kann.

[P239](ACCEPTANCE_de.md#p239-gruppen-und-chat-prüfen)

## Klassen und Ausbildung anbinden

`CareerService` führt Klassenwahl, Erfahrung und Ausbildung am
aktuellen Aufenthalt. Die erste Wahl bucht gebundene Starterstücke,
den Ressourcenvorrat und `Career` in einem Spieler-Snapshot.
`CombatActions` prüft die typisierte Fähigkeit und die bestätigte
Ausrüstung. `CareerOrder` und `CareerState` verwenden den
gemeinsamen generierten Vertrag für eigene Daten. Der Server
bewertet Übungen in eigenem Zustand am Ausbilder.

[P238](ACCEPTANCE_de.md#p238-klassen-und-ausbildung-prüfen)

Eine Antwort auf die Übung verwendet die private `PracticeCue.id` und die
ursprüngliche Übung. Der Hinweis enthält ein separates Ziel, die Phase und
ihre Taktgrenzen. `TrainingCourse` stellt die isolierten Ziele bereit.
`CareerService` bestätigt Aufenthalt und Fortschritt. Die Schrittkennung
verhindert, dass eine verzögerte Antwort auf dieselbe Aktion für einen
späteren Schritt gilt.

`DirectionTechniques` benennt die Freigaben der aktiven Richtung.
`CombatActions` löst die bestätigte Ausrüstung auf. `CombatService` prüft
den aktuellen Akteur, Gruppe, Ziele und Bezahlung bei der Freigabe. Die
Kampfphase verarbeitet Lebens- und Vorratskosten gemeinsam. Laufende
Bereichseffekte halten genaue Aufenthaltskennungen für Quelle und Ziel.

`DesktopTransactions` besitzt die temporären Vorschauen und bindet
jeden Auftrag an dieselbe Dialoggeneration. `AccountDesktopView` übergibt
alle Kontobefehle an denselben Worker. Eine Reise entzieht die alten
Ansichts- und Werkzeugfreigaben. Der Bildschirm nimmt nur das bestätigte
Ziel-Envelope als neue Besuchsfreigabe an. Der alte Client liest bis dahin
keine neuen Push-Frames aus der Mailbox. Eine abgeschlossene Reise ohne
Besuch stoppt die Belegabfragen und erlaubt die Rückkehr zur angemeldeten
Figurenwahl. Das Fenster hält die Original-ID
auch bei einem Verbindungsverlust für eine persönliche Belegabfrage fest.

`TownTrade` löst die Tauschfigur über die persönlich freigegebene
Referenz auf. `TradeService` bestätigt die gemeinsame Revision und bucht
beide Seiten atomar. `TravelService` nennt die Ausgänge in der bestätigten
Zelle. Preis, Zutritt, Ankunft und ursprünglicher Beleg verbleiben in der
vorhandenen Reiseautorität.

[P275](ACCEPTANCE_de.md#p275-handel-werkstatt-und-reisen-im-desktop-prüfen)

### Native Klasse und persönliche Beute

`DesktopCareer` verarbeitet berechtigte Antworten auf `CareerOrder` und
exakte `PracticeCue`-Meldungen. Die Ausrüstungsvorschau liest dieselben
`StarterKits`-Definitionen wie die bestätigte Wahl. Ein versionierter Punkte-
oder Richtungsauftrag sperrt zuvor verfügbare Kampfkürzel. `AccountDesktopView`
gibt sie erst nach einer persönlich bestätigten Kampfsicht mit einem Schritt
nach der Klassenantwort frei. Die Antwortschranke bleibt vom reproduzierbaren
Klassen- und Punkteergebnis getrennt.

`DesktopLoot` sendet Abholungen mit `LootExchange` und lesende
`BATCH_RECEIPT`-Anfragen über denselben Konto-Worker. Auftrag und genaue
Auswahl bleiben für die Wiederaufnahme dem lokalen Profil zugeordnet. Die
private `LIST` enthält das bestätigte Kupfer, die gebuchte Erfahrung und den
Resthinweis des Servers. `LootBatchResult` muss zum Originalauftrag passen,
bevor es die ausstehende Bestätigung ersetzt. Bei einem Aufenthaltswechsel
ziehen beide Werkzeuge ihre private Sicht zurück.
[P281](ACCEPTANCE_de.md#p281-desktop-klasse-ausbildung-und-persönliche-beute-prüfen)


## Persönliche Quests anbinden


Speichere auf dem gestoppten Server die aktuelle `QuestCatalog`-Fassung
unter `quest-catalog/world` als `quest-catalog~world.json`. Eine
[QuestDefinition](../server/src/main/java/de/jadventure/business/world/quest/QuestDefinition.java)
enthält `speaker`, `objective`, `text`, `terms` und die positive Fassung
`version`. Verwende `npc:<schlüssel>` für Sprecher und Siegesquelle.
`objective.area` bindet eine genaue `zone:`- oder `instance:`-Adresse.
`east` und `north` bezeichnen die Zielzelle im selben Koordinatensystem
wie die Karte. Erhöhe bei einer Text- oder Regeländerung `version`.
Ersetze zur Rücknahme den ursprünglichen Katalog bei gestopptem Server.
Bestätigte Durchläufe können ihre eingebettete Fassung weiter verwenden.
Die Testdefinition im [Paketablauf](../scripts/check-quest-account)
zeigt die vollständigen JSON-Felder.

Sende über `operation=play`, `action=quest` ausschließlich das passende
`QuestExchange`-Kommando. `TALK` erhält die veröffentlichte Sprecherreferenz
und liefert verfügbare Auswahlen. Für `PREVIEW` benötigt `ACCEPT` dieselbe
Referenz und den Questschlüssel, `COMPLETE` die Referenz und den Durchlauf,
`ABANDON` nur den Durchlauf. `CONFIRM` akzeptiert Angebots-ID und stabile
Auftrags-UUID. Bewahre die Auftrags-ID auch bei verlorener Antwort auf.
`RECEIPT` verwendet die ursprüngliche Auftrags-ID. `JOURNAL`, `PIN`,
`UNPIN` und `CLOSE` lesen oder ändern nur den bestätigten privaten Umfang.
`QUEST_UNAVAILABLE` verlangt eine neue Sicht und ein neues Angebot. Nach
Speicherfehler bestätige den ursprünglichen Auftrag mit demselben Beleg.

[AccountDesktopView](../client/src/main/java/de/jadventure/client/AccountDesktopView.java)
ordnet Questaufrufe mit den übrigen Kontoanfragen.
[DesktopQuestState](../client/src/main/java/de/jadventure/client/DesktopQuestState.java)
hält den aktiven Kontakt, die Vorschau, den Originalbeleg und die aktuelle
Journalprojektion. Bedienelemente verwenden die genaue Angebots-ID,
den genauen Durchlauf und die aktuelle Sprecherreferenz. Bei Entzug
der Daten oder des persönlichen Frames entfallen die Markierungen.
`PersonalExplorationMap` zeichnet freigegebene bekannte Zellen und
`PersonalViewScene` den separaten Ring für einen bestätigten Lieferanten.
`scripts/check-quest-account --desktop` prüft denselben Controller und
die Geometrie mit zwei isolierten Konten.

[P244](ACCEPTANCE_de.md#p244-persönliche-quests-prüfen)

## Verwahrung und Traglast konfigurieren

[Possessions](../server/src/main/java/de/jadventure/business/world/player/Possessions.java)
enthält reguläres Inventar, Hände, angelegte Taschen und Inhalte,
persönliches Lager, Ausrüstungssätze und dauerhafte Belege. Ein
Gesamtvorschlag berücksichtigt 40 reguläre Plätze, 80 Lagerplätze
und insgesamt 256 persönliche Einträge. Ältere Überbestände dürfen
gleich bleiben oder sinken. Ausrüstung und angelegte Taschen zählen
zur Last. Beim Tragepack zählt je Inhalt ein auf Gramm aufgerundetes
Viertel. Das Lager belastet die Figur nicht.

[CarryingRules](../server/src/main/java/de/jadventure/business/world/player/CarryingRules.java)
bestimmt die Beweglichkeit aus aktueller Tragkraft und Gesamtgramm.
Über 100 % bis 125 % dauert ein Schritt das Fünfviertelfache. Über
125 % führt ein Laufauftrag nur zu langsamem Gehen. Über 150 % sind
normales Gehen und zusätzliche Last gesperrt. Vor dem nächsten
Schritt gelten die aktuelle Figur und ihr aktueller Besitz. Die
Klassenstärke bestimmt deren Tragkraft. Im Handel müssen auch indirekte
Bewegung und Zusammenführung gebundene Angebotsstücke erhalten.

Ergänze optional `storageContacts` in den Map-Attributen. Der
stabile Name zeigt auf ein begehbares Feld mit `x` und `y`. Die
Fundwiese hat am Start einen Kontakt. Verschiebe den Kontakt offline,
starte neu und prüfe fehlenden Kontakt am alten Ort sowie Zugriff am
neuen Nachbarfeld. Setze das Feld anschließend für den alten Ablauf
zurück. Die Vorlagenart `BAG`, `PACK` oder `QUIVER` definiert eine
Tasche mit bis zu acht Einträgen. Der Köcher hält `AMMUNITION`. Eine
regulär getragene Tasche lässt sich erst nach dem Anlegen befüllen.

Das generierte `Play.carrying_order` trägt die Parameter und die
ausdrückliche Verlustbestätigung. `inventory_revision` bindet eine
Änderung an den bestätigten Ausgangsstand. Die Leseaktion `inventory`
liefert `Play.carrying_state` an den berechtigten Eigentümer. Aufnehmen
verwendet den bestehenden Auftrag mit optionalem opakem Alias.
Aufgenommene Stapel füllen kompatible reguläre Stapel in gespeicherter
Reihenfolge. Ein Rest erhält den bisherigen Eingangsschlüssel. Bei
vollständigem Auffüllen nennt der Beleg den ersten Zielstapel.

Die Desktop-Bestandssteuerung erfasst beim Beginn der Auswahl die
genaue Stück-UUID und die bestätigte Revision. Maus und Tastatur
bestätigen über dieselbe Steuerung. Der Konto-Worker ordnet
Bestandsaufträge in die übrigen Besuchsaktionen ein. Eine geänderte
Inventarrevision oder verlorene Freigabe verwirft den vorbereiteten
Auftrag. Eine Verlustaktion braucht eine gesonderte Bestätigung.
Lokale Profile speichern für Ausrüstungskurzbefehle entweder die
genaue UUID oder eine ausdrücklich gewählte Vorlagen-ID. Die
Vorlagenauflösung verwendet den aktuellen eigenen Tragebestand.

Das generierte `HeldPiece` ergänzt optionale Angaben zu Vorlage,
Qualität und Masse je Einheit. Für die Freigabe zum Anlegen in der
Hand prüft der Server dieselben Trag- und Reservierungsregeln wie bei
der Buchung. Das private `CombatState` liefert
wirksame Werte und aktive Effekte mit Ablaufzeit. Die eigene Figur
kann als Quelle angezeigt werden. Eine fremde Quelle bleibt offen.

[GroundDrop](../server/src/main/java/de/jadventure/business/world/area/GroundDrop.java)
speichert Eigentümer, öffentliche Freigabe und Ablauf. Frühere
Ablagen ohne diese Attribute bleiben öffentlich. Im aktiven Kontoablauf
entfernt eine versionierte Bereichsbuchung abgelaufene Einträge.
Die Sicht prüft dieselben Fristen beim Ausgeben und Auflösen eines
Boden-Alias.

[P253](ACCEPTANCE_de.md#p253-traglast-lager-und-ablageschutz-prüfen)

## Werkstatt und Bewertung anbinden

Speichere Rezepte mit `CraftRecipe`. Die Station ist ein benannter Einstieg in der Map. `CraftService` ordnet jeweils eine Einheit, gleicht bestätigte Besitzdaten ab und weist eine veraltete Vorschau zurück. `EquipmentValue` hält die ursprünglichen Punkte am Stück. `CraftExchange` liefert das eigene Ergebnis über die bestehende Kontoverbindung.

[P243](ACCEPTANCE_de.md#p243-handwerk-und-wertebudget-prüfen)

Lege eine Definition `gathering-site:KEY` mit benanntem Kontakt in
einer öffentlichen Zone, Werkzeug mit Verschleiß, Materialvorlage und
Anfangsmenge an. [Das mitgelieferte Beispiel](../server/src/main/resources/gathering-sites/erzader.json)
enthält sechs Einheiten Roheisen. Der Weltlader prüft Kontakt, Werkzeug
und Material im Offline-Paket. Zur Laufzeit hält `gathering-stock/KEY`
den Restbestand. Das persönliche Handwerksbuch enthält den Originalbeleg.
Für eine getrennt bevorratete Quelle verwende einen neuen Schlüssel.

In `CraftExchange` liefert `SITE` die veröffentlichten Bedingungen am
Kontakt. `BEGIN` mit `GATHER` verwendet `recipe` für den Quellschlüssel.
Serielles `FORGE` übermittelt `series`, `series_unit` und
`series_count` gemeinsam bei Start, Abschluss und Abbruch. Frage bei
Antwortverlust den Originalauftrag per `RECEIPT` ab. Die optionalen
Definitionsattribute `minimumExperience` und `trainingLimit` messen
ganze Zehntel. Bisherige Rezepte verwenden 0 und 300, Sammelstellen
standardmäßig 0 und 200. [P267](ACCEPTANCE_de.md#p267-sammelstellen-und-schmiedeserien-prüfen)


Ein veröffentlichtes `equipment-profile:world` lädt seine Wertetabelle beim
Serverstart. `pointsPerLevel` und optionale `slotFactors` bestimmen das
Grundbudget neuer Stücke. `factors` enthält wirksame Einheiten pro Punkt,
`curves` enthält steigende Paare aus `cost` und `value`, beginnend bei 0/0.
Jeder Wert hat genau eine Methode. Die Kosten einer Kurve bestimmen die
lineare Umrechnung zwischen zwei Stützpunkten. Oberhalb der letzten Stütze
gilt die letzte Steigung. Erforderliche Schlüssel sind die sechs
Klassenattribute, `PRIMARY`, `SECONDARY` und `BLOCK`. Ohne eigene Tabelle
gilt der ursprüngliche lineare Standard.

Ein `CraftRecipe` kann `nativeBonuses`, `wearer` und `upgrade` ergänzen.
Eine `ItemTemplate` kann eine ursprüngliche `initialRating` für Lose,
Funde oder Beute definieren. Ein Questautor kann `rewardRecipe` für
privaten Lohn nach erfolgreicher Abgabe setzen. Kampfeffekte, Werkstatt
und Vergleich greifen auf dieselbe gestartete Wertetabelle zu.

`UPGRADE_PREVIEW` gibt die Projektion und eine 30 Sekunden gültige
`upgrade_preview` frei. `BEGIN` bindet bei Austausch oder Steinwahl dieselbe
Vorschau mit identischen Eingaben. `COMPARE` prüft `comparison_source` in
der zuständigen Quellenautorität. Händler und Rückkauf verwenden
`identified_contact`, Tausch `source_order` und `source_version`,
Questlohn die genaue private `source_order`. Der Bodenfund bezieht `piece`
aus der persönlichen Sicht. Die Rückgabe enthält Grundbudget, feste,
aktive und mögliche Werte sowie getrennte Platzalternativen.
[P270](ACCEPTANCE_de.md#p270-aufwertungen-und-ausrüstungsvergleich-prüfen)

## Private Instanzen einrichten


Speichere bei gestopptem Server `run-catalog~world.json` im
Snapshot-Verzeichnis. Die Datei enthält ein `RunCatalog`-Attributobjekt
mit `RunDefinition`-Einträgen. Der Name ist die dauerhafte Map-ID der
Instanz ohne Präfix. Gib `source` als öffentliche Zone, `entrance` als
Quellzelle und `entry` als vorhandenen Namen im privaten Ziel an. Die
`limits` halten Platzkapazität und Zeitgrenzen in Sekunden. Türen
verweisen auf Gate-IDs und optional eine getragene `item:`-Vorlage.
Etappen benennen eine tatsächliche NPC-Platzierung. Die optionale
Etappenöffnung benötigt eine gemeinsame Tür. Belasse Platzierung und
Map-ID bei Textänderungen stabil. Nutze das Beispiel in der
[Paketprobe](../scripts/check-private-run-account). Stelle für eine
Rücknahme die vorherigen Definitionen beim gestoppten Server wieder her.

Der persönliche Account-Kanal sendet `Play.run` über `operation=play`.
`ENTER` verwendet den Map-Schlüssel und eine stabile Auftrags-UUID.
`RETURN` verwendet eine neue UUID. Bei Antwortverlust verwendet die
Wiederholung dieselbe UUID. `OPEN_DOOR` setzt die genaue nahe Tür.
`START_ATTEMPT` öffnet eine Etappe ohne Begegnungsregeln ausdrücklich.
Eine Etappe mit `encounter` wartet auf eine bestätigte feindliche Handlung.
`RESET_ATTEMPT` benötigt die zuvor bestätigte Versuchs-UUID.
`STATUS` zeigt eigenen Türzustand, bestätigte Etappen und freie Kapazität.
Der Server fragt vor der nächsten Weltaktion nach Fristablauf den
ursprünglichen Rückkehrort ab. `RUN_ENDED` liefert die neue Freigabe.


Der serielle Konto-Takt stößt abgelaufene Rückwege an. Er entzieht die
alte Sicht bei einem blockierten Rückweg einmal und wiederholt nur den
betroffenen Rückweg. Der Client übernimmt die bestätigte neue Freigabe mit
der erzeugten Rückreisenachricht.

[P241](ACCEPTANCE_de.md#p241-private-durchläufe-prüfen)

### Eine Bossbegegnung einrichten

Ergänze optional ein Objekt `encounter` in der bestehenden Bossetappe.
`OPEN` verwendet den regulären Zutritt. `INSTANCE` unterbindet während
des Versuchs neue Bindungen. Für `LOCAL` wähle eine gemeinsame Kartentür
und einen Bereich für den Boss und alle Beschwörungsorte. Der Ursprung
gehört dazu, die äußere Kante liegt außerhalb. Setze nach 1 bis 120
Sekunden Ruhe mit `RETURN`, `RESET` oder `RECREATE` zurück. `RETURN`
führt den Originalboss heim. `RESET` hält bereits erschienene zugehörige
Körper für den neuen Versuch inaktiv. `RECREATE` erzeugt eine neue
Boss-UUID. Definiere bis zu 12 Plätze und nenne Eltern vor den Nachfolgern.
Jeder Platz verwendet ein begehbares freies Feld und eine bekannte
NPC-Vorlage auf Bossstufe. Verwende die gewählte Begegnungstür nicht
als Beschwörungsort oder Fundplatz. Ein abgelegtes Stück verzögert das
Schließen, bis das Türfeld wieder frei ist. Ein Nachfolger wartet auf das bestätigte
Erscheinen seines Vorgängers und danach auf seine eigene Frist.
Die einzelnen Erfahrungsanteile müssen in das Gesamtbudget `rewardBudget`
passen. Beim Standardwert null gibt keine Beschwörung Erfahrung.

```json
{
  "access": "LOCAL",
  "gate": "shared",
  "bounds": {"x": 2, "y": 0, "width": 6, "height": 5},
  "reset": "RECREATE",
  "quietSeconds": 2,
  "rewardBudget": 7,
  "summons": [
    {"id": "first", "template": "npc:trail-helper", "home": {"x": 4, "y": 0},
     "afterSeconds": 0, "experience": 7},
    {"id": "second", "template": "npc:trail-helper", "home": {"x": 5, "y": 0},
     "parent": "first", "afterSeconds": 2}
  ]
}
```

[P278](ACCEPTANCE_de.md#p278-bossbegegnungen-prüfen)

## Weltentwürfe bearbeiten und balancieren

Die Beispieldaten liegen in [editor-world](../server/src/test/resources/editor-world/World.json).
Prüfe einmalig einen ganzen Bearbeitungsschritt mit [editor-changes.json](../server/src/test/resources/editor-changes.json).
Jeder Eintrag in `changes` trägt eine `id`, einen JSON Pointer in `path`
und bei Zuweisung einen `value`. Ohne `value` entfernt er das Ziel. Listen
verwenden nullbasierte Indizes und `-` zum Anhängen. Mit `add FILE` startet
eine neue Definition mit eindeutigem `id`, `uuid`, `origin`, `license`,
`media` und einem Objekt `attributes`. `remove ID` prüft verbleibende Referenzen.
Der feste Dialogkatalog `quest-catalog:world` enthält die V2-Questdefinitionen
mit Text, Geber, Ziel, Version und Lohn. Bei einer veröffentlichten
Queständerung erhöht der Autor die positive `version`. Der Geber und die
Quelle sind NPC-Vorlagen. Die Zielzone muss eine passende Platzierung und
einen begehbaren Guidepunkt enthalten.

[NpcBalance](../server/src/main/java/de/jadventure/business/world/npc/NpcBalance.java)
prüft die Prozentanteile `health`, `damage`, `attackSpeed`, `armor`,
`resistance`, `movement`, `dodge`, `reach` und `behavior`. Die Summe ist
100. Jede Achse liegt zwischen der Hälfte und dem Anderthalbfachen ihres
Referenzanteils. Verhalten belegt zwei Punkte plus `ceil(sight / 3)`,
zwei Punkte für selbstständige Aggression, einen Punkt für Rudelmitgliedschaft
und zwei Punkte je Helfer. Flug- und reine Torbeobachtung gelten außerhalb
des bewerteten gewöhnlichen Gegnerprofils. Eine balancierte wirksame Vorlage
kombiniert das Prozentprofil ausschließlich mit einer bepreisten Regel.
Frei eingetragene absolute Werte wie `maxHealth` oder ein Verhaltensparameter
`interval` verhindern die Freigabe mit `balance`. Die Bewegungsachse
bestimmt bei diesem Profil die Kadenz. Der Editor und der Vergleich gegen
eine bestehende Fassung verlangen ein Budget für neue oder wirksam geänderte
Vorlagen, neue Platzierungsbindungen und geänderte Stufenintervalle. Die
Definitionen unveränderter Altexemplare bleiben lesbar.

Der Vergleich meldet Referenz und effektive Werte je platzierter Stufe.
Angriffstakt und Bewegungstakt sind in 50-ms-Schritten angegeben. Der
zulässige Faktor je Offensive, Verteidigung und Reichweite ist 1,65.
Ihr gemeinsames Produkt darf 1,85 erreichen. Kampf regelt Schaden, Kadenz,
Reichweite, Bewegung und Schutz mit den gespeicherten Exemplarwerten.
Der Kampflauf wählt die Stufe über den regulären Spawn, kontrolliert Würfe
und Zeit und begrenzt jeden der fünf Klassenläufe auf 600 Schritte. Er
meldet bestätigte Niederlagen, Siege, Zeitgrenzen, Lebensverlust, Erfahrung
und die Zahl der Beuteansprüche. Krieger, Magier und Schurke setzen ihre
registrierten Angriffe bei gültigem Werkzeug und ausreichender Ressource ein.
Priester und Paladin verwenden ihre eigene Heiltechnik bei bestätigtem
Lebensverlust. Die reguläre Angriffsregel dient als Rückfall. Der Bericht
zählt erfolgreich ausgelöste Aktionen und zeigt die verbleibende Ressource.
Wiederholung mit denselben Eingaben liefert
dieselben Werte. Die separat per Client gestartete Probe verwendet die laufende
Serveruhr. [P247](ACCEPTANCE_de.md#p247-den-welteditor-und-die-isolierte-spielprobe-prüfen)

## Waffenphasen und Effekte anbinden

Die generierten Nachrichten `CombatOrder` und `CombatState` nutzen die
Felder 42 und 44 in `Play`. Persönliche Kontoaufträge unterstützen Status,
Einreichen, Abbrechen und das genaue Wiederbelebungsangebot. Der Auftrag
bindet Ziel, Originalhände und beim Bogen Originalstapel und Köcher.

Die private Ansicht enthält `pending_actions` mit Fristen in
Serverschritten und `revival_ready`. Angriffshinweise stehen nur in
der persönlich identifizierten Gegneransicht. Die aktive Bossmarkierung
erscheint am passenden persönlich identifizierten Gegner während des
Versuchs. Der Desktop hält für die Bedienung den genauen Auftrag oder
das Angebot fest und baut Rückmeldungen mit der nächsten Sichtbasis neu
auf. Auslösungen stammen aus den bestätigten Ergebnissen. Die Animation
folgt der lokalen Uhr.

Der
Server übergibt den genauen geladenen Bereich, Schritt, autoritative Wandzeit
und die bestätigten Gruppen an `CombatService.advance`.
`AmmunitionBooking` prüft nach einem unklaren Schreibvorgang die konkrete Figur,
den vollständigen Besitzstand samt Version und Originalbeleg sowie die
vorgemerkten Ressourcen. Der Bereich hält den fälligen Schritt und seine
Eingaben im Speicher. Der Takt wiederholt die Leseprüfung und lässt unabhängige
Bereiche fortschreiten. Betroffene Schützen behalten den Besuch. Neue Aufträge
erhalten `CLOCK_PENDING`. Die genaue bestätigte Buchung löst einmal aus. Bei
nachweislich unveränderter Version entfällt der Schuss. Der gespeicherte Beleg
bleibt nach einem Serverneustart erhalten. Die Wiederaufnahme des Schritts
gilt innerhalb des laufenden Serverprozesses.

Normale Schläge unterscheiden Schwert, Zweihänder, Nebenhandklinge, Stab,
Zauberstab, Streitkolben, Dolch, Bogen und Faust. Stab und Zauberstab lösen
unterschiedliche Standardangriffe ohne Manaverbrauch aus. Eine erreichbare
Nebenhandklinge schlägt mit halber Stärke und kostet eine weitere Einheit.
`weapon_used` enthält die Waffenarten mit tatsächlichem Lebensverlust.
Auch ein vollständig abgewehrter ausgelöster Pfeil ist verbraucht.

Das optionale Attribut `defense` der NPC-Vorlage ist ein typisiertes Objekt
`NpcDefense`. Rüstung und magischen Widerstand in Basispunkten angeben.
Eine Umleitung referenziert eine getrennte örtliche Platzierung. Der
Bereich prüft Anwesenheit, Reichweite, Wirkungslinie und Schutz. Die
Absorption folgt der Annahmereihenfolge. Reflexion verwendet den
zugeteilten Lebensverlust. Schaden und Heilung entscheiden gemeinsam über Tod.

Effekte verwenden absolute Fälligkeiten. Der letzte Termin zählt mit.
Beim Auffrischen bleiben Quelle und ein früherer ausstehender Termin
erhalten. Ein stärkerer Effekt unterdrückt innerhalb seiner Familie nur
während seiner Laufzeit. Spätere Impulse bleiben der schwächeren Quelle.
Historische Heilung erzeugt keine neue Beteiligung an einem aktuellen Kampf.

Die Map kann Geländehöhen in `elevations` mit `x`, `y` und vorzeichenbehaftetem `z` definieren. Übrige Zellen liegen bei Null. Ein normaler Nahkampfeffekt erlaubt eine Höheneinheit. Bei größeren Reichweiten gilt die registrierte vertikale Reichweite. Die Linie zwischen den Endpunkten beginnt jeweils eine Einheit über dem Boden. Erhöhte Zwischenzellen, geschlossene Tore und Hindernisse können sie sperren.

`CombatRatings` übernimmt aus `EquipmentValuation` nur die für den Träger wirksamen Handwerksboni. Bestätigte Klassenwerte bestimmen die geprüften Maxima. `RECKLESS_STRIKE` bucht bei Auslösung sechs Einheiten Technikvorrat und drei LP. Vor eingehenden Effekten muss ein LP verbleiben. Der nächste Auftrag ist vierzig Schritte später verfügbar. Die natürliche Erholung ergänzt außerhalb des Kampfes je Sekunde eine Einheit bis zum bestätigten Maximum.

[P254](ACCEPTANCE_de.md#p254-waffenphasen-und-effekte-prüfen)

Der erste Feldpuls bindet die bestätigte Zelle in der geplanten Kampfphase.
Das Kampffeld prüft das ursprüngliche Ziel und die aktuellen Linien vom
Zentrum zu den Empfängern. Der Kampfschritt ordnet tatsächlichen Schaden zu,
bevor er die Heilung aus Lebensraub zusammen mit Reflexion und weiteren
gleichzeitigen Änderungen auswertet.
[CombatEffects](../server/src/main/java/de/jadventure/business/world/combat/CombatEffects.java)
verwaltet tragbare Figuren- und genaue Ausrüstungsquellen, Auffrischung und
absolute Pulstermine. Die private Sicht führt pro freigegebenem Empfänger die
relevanten Quellen als Anzeigereihen. Fremde Kennungen und Originalaufträge
bleiben privat.
[P266](ACCEPTANCE_de.md#p266-felder-lebensraub-und-auraquellen-prüfen)


## Referenzwelten pflegen
Die gebündelten Definitionen liegen unter `server/src/main/resources`.
Die Karten verwenden die bestehenden Übergänge und NPC-/Fundplatz-Typen.
`npcs` kann bis zu 32 unterschiedliche, garantierte `rewardMaterials`
über `item:`-Referenzen angeben. Das Offline-Weltwerkzeug prüft den
Materialtyp und zieht diese Referenzen beim Umbenennen mit.

`quest-catalogs/world.json` enthält die ursprünglichen Aufträge. Eine
Quest kann neben `speaker` auch `recipient`, `delivery`, `requiredQuest`
und `requiredItem` verwenden. `requiredProfession` verlangt eine bestätigte
Klasse. `requiredRecipe` prüft die Originalstück-ID gegen den persönlichen
Schmiedebeleg der Figur. `delivery` bezeichnet das Einzelstück
aus der persönlich bestätigten Beute eines passenden Sieges während
dieses Durchlaufs. Auch ein weiterer Sieg nach Erreichen der
Nachweiszahl kann das Stück liefern. Die Angebotsvorschau merkt sich dessen UUID. Bestätigung prüft
das vorhandene, freie Stück erneut und bucht dessen Verbrauch, Questbeleg
und Lohn gemeinsam. Die Kampfsimulation hält wirksame Questzeugen getrennt
vom ursprünglichen Beutekreis.

Über den generierten Kontovertrag liefert `Play.loot` die persönliche
Liste und eine beanspruchte Buchung. `Play.market` führt `BROWSE`,
`PREVIEW`, `CONFIRM` und `RECEIPT` aus. Ein persönlich sichtbarer
Händlerkontakt ist für Liste und Vorschau erforderlich. Bestätige mit
Angebots-ID und stabiler Auftrags-UUID. Bewahre die UUID für den späteren
Receipt-Aufruf. Die Marktdaten liegen unter `markets`. Übernommene
Buchungen werden aus dem regulären Snapshot gelesen.

[P245](ACCEPTANCE_de.md#p245-referenzwelten-prüfen)

## Getrennt zugeordnete Knoten prüfen

Der generierte Kontovertrag bleibt erhalten. `travel-preview` bindet `area/exit`
und die ursprüngliche `action_id` für 30 Sekunden an den aktuellen Besuch.
`travel` bestätigt dieselben Eingaben. Nach der bestätigten Abreise gibt der
Quellserver seinen Besuch frei. Am zugeordneten Zielknoten meldet sich der
Spieler an und betritt die Welt mit derselben Figur. Bei ausgewählter Figur ist
`travel-receipt` auch ohne aktiven Besuch verfügbar. Der Abschlussbeleg bewahrt
die ursprüngliche Auftrags-ID und Abbuchung. `x` und `y` nennen das tatsächlich
bestätigte Feld, gegebenenfalls ein geprüftes Ersatzfeld im selben Gebiet. Ab
60 Sekunden nach PostgreSQL-Uhr bestätigt der Eintritt am aktuellen Quellknoten
die Erstattung.

[P251](ACCEPTANCE_de.md#p251-mehrserverbetrieb-mit-postgresql-prüfen) startet zwei
paketierte Serverprozesse und generierte Clients auf Loopback. Die Probe prüft
die Ankunft und beide Knoten nach einer Passwortänderung. Getrennte JDBC-Sitzungen
prüfen Händlerbuchung, Erstattung nach der tatsächlichen PostgreSQL-Frist und
den Verlust der zuständigen Sitzung, bevor der Knoten seine Aktivierung meldet.
Jeder Lauf erstellt einen privaten PostgreSQL-Verbund und eine eigene Datenbank
zur Wiederherstellung.

## Privates Knotenprotokoll verwenden

Das gemeinsame Protobuf-Schema erzeugt getrennte Typen
`NodeControlRequest` und `NodeControlReply`. Nach gegenseitiger Prüfung von
Zertifikat und Peer-Name überträgt JSSE pro Verbindung einen
längenbegrenzten Austausch. Die Kontonachrichten bleiben in ihrem eigenen
Dienst. Die Statusroute zeigt eine begrenzte aktuelle Knotenansicht.

[ClusterAccess](../server/src/main/java/de/jadventure/application/cluster/ClusterAccess.java)
ist der Zuständigkeitsport. Der JDBC-Adapter hält an jeder Aktivierung
einen PostgreSQL-Sitzungsnachweis und prüft beide ursprünglichen
Laufzeitsperren in der Metadatentransaktion der Bestätigung. Er liest
Originalzelle und Frist aus der bezahlten Reise. Der Platzbeleg bleibt
getrennt von Kontoeintritt und ursprünglicher Spielbuchung.
[P269](ACCEPTANCE_de.md#p269-authentifizierte-knotensteuerung-prüfen)


### Private Zuteilung und Gruppeneintritt prüfen

P271 sendet gewöhnliche generierte `RunExchange.ENTER`-Anfragen mit stabiler
Auftrags-UUID. Die Übergabeantwort enthält Instanz und `target_node`.
Beide Teile verwenden den vorhandenen Kontoweg. Vor der Buchung prüft die
Weiterleitung den exakten Quellbereich. Im Metadatenvorgang prüft der
JDBC-Adapter erneut die Bereitschaft des Ziels. `RunBook` bleibt für Map-ID,
Etappen, Fristen und den persönlichen Rückkehrpunkt zuständig.

Die Paketprobe prüft gleichzeitige Anfragen, höhere freie Kapazität, eine
Gruppenreservierung, getrennte verbrauchte und abgelaufene Plätze, wirksamen
Etappenfortschritt, Verlust der ursprünglichen Datenbanksitzung und Eintritt
in dieselbe gespeicherte Instanz nach Betreiberzuordnung.
Ein absichtlich fehlgeschlagener Ladeversuch und eine veraltete lokale
Zuordnung blockieren weder einen zweiten Start noch den Ablauf eines
unabhängigen Durchlaufs.
[P271](ACCEPTANCE_de.md#p271-private-durchläufe-im-verbund-prüfen)

### Wartung, Sicherung und Wiederanlauf prüfen

Starte `scripts/check-cluster-maintenance` mit den PostgreSQL-Werkzeugen in
`PATH`. Die Probe verwendet die gepackten Konto- und Knotenabläufe mit eigenen
Datenbankprofilen, Identitäten und synthetischen Figuren. Sie prüft zwei
Käufer am selben Bestand. Eine bezahlte Abfahrt bleibt über den Prozessstopp
und Wechsel der Zuständigkeit hinweg offen. Danach verwenden die Clients die
ursprünglichen Aufträge. Die Rücksicherung nutzt ein separates leeres Profil.
Beim Gebietstransfer vergleicht die Probe Quelle, Ziel und ein Profil mit
abweichendem veröffentlichtem Weltstand.
[P276](ACCEPTANCE_de.md#p276-wartung-und-wiederanlauf-im-verbund-prüfen)

## Magierbefehle und Weltfreigabe anbinden

Magierbefehle verwenden den generierten Account-Aufruf `wizard` mit
`special.action`. Der Account-Einstieg prüft die aktuelle Rolle bei jedem
Aufruf. Die fachliche Bestätigung hängt an exakt demselben Aufenthalt und
der vorher gelesenen Bereichsrevision. Verwenden Sie für die Wiederholung
eines bestätigten Eingriffs die ursprüngliche Vorschlagskennung.

Die native Ansicht verwendet `wizard-ground` mit den generierten
[`WizardGround`- und `WizardGroundView`-Nachrichten](../protocol/src/main/resources/account.proto).
`REGION` wählt einen begrenzten Kachelausschnitt im aktuellen Aufenthalt.
Eine `PREPARE_*`-Anfrage enthält den genauen Bereich und dessen
bestätigte Revision sowie das betroffene Objekt, die vorhandene Vorlage
oder die Zielposition. `CONFIRM` und `RECEIPT` verwenden die
ursprüngliche Vorschlags-UUID.
[`WizardTools`](../server/src/main/java/de/jadventure/application/world/WizardTools.java)
prüft das Ziel erneut und speichert den getrennten Bereichs-Snapshot mit
dem Beleg. Die private Projektion bleibt getrennt von persönlichen
Spielansichten. Löschen folgt dem Pfad für Bodenobjekt-Änderungen,
damit weder Kampf noch Belohnung ausgelöst werden.

Die aktive Bewegung eines NPC zählt eine Fehlprobe nur, wenn der Schritt
fällig ist und trotz gültigem Ziel tatsächlich keine Strecke möglich war.
Normale Schritte, Erreichen der Reichweite und ein neues Ziel setzen die
Folge zurück. Budgeterschöpfung zählt nicht als Fehlbewegung. Der 20. echte
Fehlversuch sucht eine freie, erreichbare Korrekturzelle unter Habitat-,
Sicht-, Tür-, Reichweiten- und Schutzregeln. Der Export enthält für die
letzten zwei Weltenstunden Stunde, Minute, Region, Bewegungsart und Anzahl.

Die Offline-Prüfung lädt vollständige Attribut-Maps und verwendet dieselbe
Wiederherstellung wie der Server. In einer aktiven privaten Instanz bleiben
Etappen- und Platzierungskennungen, Durchlaufzustand und Türbindungen
geprüft. Ein erst vorbereitetes Archiv wird durch den atomaren Wechsel
des Aktivierungszeigers wirksam.
[JADV-241](SPECIFICATION_de.md#v2-servergrundlage) · [P249](ACCEPTANCE_de.md#p249-magierwerkzeuge-und-weltfreigabe-prüfen)

## Last persönlicher Sicht messen

[`check-personal-view-load`](../scripts/check-personal-view-load) erstellt lange,
explizite Chunks im temporären Spielstandverzeichnis. Die Probe nutzt den
regulären Konto-WebSocket des gepackten Servers, zwei autorisierte
`AccountLink`-Clients und den JSON-Speicher. Die Route führt durch persönlich
bestätigte Teilstücke. Das andere Profil bewegt sich gleichzeitig und prüft
Besuch und Freigabe auf seinen eigenen Antworten. Ein Prozesszeitlimit erkennt
einen fehlgeschlagenen Lauf.

`PersonalViews` bietet zwei standardmäßig deaktivierte lokale Ereignisse des
JDK Flight Recorder. `de.jadventure.ExplorationWrite` misst den erfolgreichen
Speicheraufruf von der Serialisierung bis zur Bestätigung.
`de.jadventure.PersonalViewSizes` erfasst erinnerte Zellen und aktuell
benutzbare Figurenreferenzen des Empfängers sowie die Zahl der im Prozess
reservierten Referenzen. Diese erfasst auch ältere Aufenthalte. Die Ereignisse
zählen Einträge. Sie schätzen keine Java-Heap-Größe in Bytes. Sie enthalten
keine Namen, Konto-IDs, Positionen oder Referenzwerte. Die Probe aktiviert die
beiden Ereignisse nur im temporären Server und verwirft die Aufzeichnung
zusammen mit der Testwelt. Die Bytezahlen gelten für die getrennten gespeicherten
JSON-Dateien. Die Zeitmessungen gelten für Rechner, JVM und Testwelt des Laufs.

[P252](ACCEPTANCE_de.md#p252-last-persönlicher-sicht-messen)

## Prüfungen

```sh
python3 scripts/check-docs.py
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
```

[Abnahmeschritte](ACCEPTANCE_de.md)

## Originalmodelle und Hofbaukasten pflegen

Der [Originalrenderer](../client/src/main/java/de/jadventure/client/view/OriginalModels.java)
lädt geprüfte GLBs aus `client/src/main/resources/original`. Figurenwahl
und Spiel verwenden dieselben Körperexporte. Der Schrittzähler der
persönlichen Sicht steuert Gangart, Kampfpose und Tierclips. Aus der
Pose folgt kein Schaden. Artspezifische Treffer, Sterben und Totlage
nutzen die bestätigten Gebietsphasen. Die Totlage besitzt keine Zielreferenz.
`species` in einer NPC-Vorlage legt die Form fest. Bei alten
Schnappschüssen der Mühlenratte bleibt der ursprüngliche Vorlagenschlüssel
die Ersatzzuordnung.

Unter `decorations` enthält eine Map beispielsweise
`{"x":4,"y":3,"artwork":"door","turns":2,"gate":"nordtor"}`.
`x` wächst nach Osten, `y` nach Norden. Die Koordinaten zählen
Einmeterzellen. `turns` zählt Vierteldrehungen von null bis drei.
`gate` kann bei `door` ein Tor derselben Zelle referenzieren.
`earth`, `gravel`, `paving`, `rock`, `mud`, `shore`,
`flagstones` und `planks` wählen die ursprünglichen Bodenbilder.
Die [Kennungsliste](../protocol/src/main/java/de/jadventure/facade/game/client/protocol/SceneArtwork.java)
enthält auch die acht GLB-Bauteile und sieben Siedlungsformen.
Die Vorlage des Übungsplatzes enthält ein Beispiel. Ändere dort die
Drehung des Türblatts und des Rahmens gemeinsam. Starte die geprüfte
Map neu und kontrolliere das Tor in der persönlichen Sicht. Stelle
für die Rücknahme die vorige Map-Datei wieder her. Nach einer Änderung
der geprüften Paketressourcen sind ein neuer Clientbau und die
[P257-Prüfung](ACCEPTANCE_de.md#p257-originalmodelle-und-hofbaukasten-prüfen) erforderlich.

---

[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Dokumentation](README_de.md)
