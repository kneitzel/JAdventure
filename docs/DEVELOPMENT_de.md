[![UK](images/uk.png) English](DEVELOPMENT.md) · [![DE](images/de.png) Deutsch](DEVELOPMENT_de.md) · [Übersicht](README_de.md)

# Entwicklerhandbuch

Beginne im Verzeichnis der [Haupt-POM](../pom.xml). Verwende für Inhaltsexperimente eine Kopie. Die Beispiele verändern jeweils eine Größe und nennen das erwartete unveränderte Verhalten. [Protokoll und Speicherformat](ARCHITECTURE_de.md) gelten auch für den Betrieb.

Vor Änderungen die [Rechteprüfung](RIGHTS_de.md) durchführen. Nach dem Bau mit `python3 scripts/check-rights.py packages` beide Pakete auf geänderte Abhängigkeiten und fehlende Hinweise prüfen.

## Inhalt

1. [Bauen](#bauen)
2. [Projektaufbau](#projektaufbau)
3. [Datenfluss](#datenfluss)
4. [Karte bearbeiten](#karte-bearbeiten)
5. [Gelände und Kamera](#gelände-und-kamera)
6. [Modelle und Materialien](#modelle-und-materialien)
7. [Farbe ohne Neubau ändern](#farbe-ohne-neubau-ändern)
8. [Gegenstandsdefinitionen](#gegenstandsdefinitionen)
9. [Animationen](#animationen)
10. [Prüfen](#prüfen)

## Bauen

Die [Installation](OPERATIONS_de.md#installation) beschreibt JDK und Pfadprüfung. In der IDE das Maven-Hauptprojekt importieren und Eclipse Temurin 25.0.5.1+2 für Projekt und Maven wählen. [JDK-Auswahl](../.mvn/temurin.sh), macOS-Wrapper, Finder-Starter und Spieltest verwenden denselben Stand. Eine IDE mit eigenem Maven-Aufruf benötigt dieselbe JDK-Einstellung. Maven löst die JavaFX-Module auf. Der Wrapper wählt Maven. Gemeinsame Versionen stehen in der Haupt-POM. Zuvor alle aus diesem Bau gestarteten Clients schließen.

```sh
./mvnw -B -ntp -Dquarkus.analytics.disabled=true clean verify
```

`package` erzeugt Serververzeichnis und Anwendungsabbild. `verify` führt zusätzlich externe Servertests aus. Offlinebetrieb mit `-o` setzt bereits geladene Abhängigkeiten voraus. `clean` entfernt die Modulziele einschließlich alter GUI-Nachweise. Benötigte Bilder vorher sichern. Die Finder-Starter prüfen auf fehlende Artefakte und einen abweichenden Temurin-Hinweis. Geänderte Quellen erkennen sie nicht. Nach gelöschten oder umbenannten Rechtstexten immer mit `clean verify` neu bauen. Die Paketprüfung meldet auch veraltete Dateien.

## Projektaufbau

| Modul | Zentrale Dateien und Änderungsgrenze |
| --- | --- |
| [protocol](../protocol/pom.xml) · `org.jadv.protocol` | [Game](../protocol/src/main/java/org/jadv/protocol/Game.java) liest Standardkarte und Katalog einmal pro Classloader. [Command](../protocol/src/main/java/org/jadv/protocol/Command.java), [Message](../protocol/src/main/java/org/jadv/protocol/Message.java), [Welcome](../protocol/src/main/java/org/jadv/protocol/Welcome.java), [Frame](../protocol/src/main/java/org/jadv/protocol/Frame.java) und [Actor](../protocol/src/main/java/org/jadv/protocol/Actor.java) sind Nachrichtentypen. [Point](../protocol/src/main/java/org/jadv/protocol/Point.java), [Obstacle](../protocol/src/main/java/org/jadv/protocol/Obstacle.java), [MapData](../protocol/src/main/java/org/jadv/protocol/MapData.java) und [ItemType](../protocol/src/main/java/org/jadv/protocol/ItemType.java) sind Datensätze. Beide Seiten müssen übereinstimmen. |
| [world](../world/pom.xml) · `de.jadventure.world` | Die konkrete Spiellogik hängt von protocol ab. [Zone](../world/src/main/java/de/jadventure/world/Zone.java) verwaltet laufende Spieleraufträge und Gegenstandswechsel. [Body](../world/src/main/java/de/jadventure/world/Body.java) bewegt, [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java) plant und prüft Wege, [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java) entscheidet für den Drachen und [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) sichert den Zustand. Keine Oberfläche oder Sockets. |
| [server](../server/pom.xml) · `org.jadv.server` | Quarkus startet [Hub](../server/src/main/java/org/jadv/server/Hub.java), verwaltet Verbindungsereignisse und baut ein Fast-JAR. Netzvorgaben in der [Konfiguration](../server/src/main/resources/application.properties) ändern. Keine JavaFX-Laufzeit erforderlich. |
| [client](../client/pom.xml) · `org.jadv.client` | [Launcher](../client/src/main/java/org/jadv/client/Launcher.java) → [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) für Anmeldung und Bildprüfung. [Link](../client/src/main/java/org/jadv/client/Link.java) übernimmt WebSockets. [Controls](../client/src/main/java/org/jadv/client/Controls.java) baut Knöpfe, Porträts und Inventar. [Field](../client/src/main/java/org/jadv/client/Field.java) verwaltet Kamera, Trefferwahl und Szene. [CSS](../client/src/main/resources/game.css) gestaltet die Oberfläche. |

In jedem Modul liegen Code unter `src/main/java`, Paketdaten unter `src/main/resources` und Tests unter `src/test/java`. Die Client-POM trennt `image-input` von `fx-modules` und ruft `jpackage` auf. Ressourcen in den Quellen bearbeiten. Alles unter `target` ist ersetzbar. Der Namensraum `org.jadv` deutet einen wiederverwendbaren Kern an, doch [Game](../protocol/src/main/java/org/jadv/protocol/Game.java) liefert noch die Standardwiese mit und der Client kennt konkrete Modellschlüssel.

## Datenfluss

Bei einem falsch gesetzten Ziel Haltepunkte in `Field.unproject`, `Hub.receive`, `Zone.startTravel`, `Player.step` und `Field.update` setzen. Dieselbe `requestId`, das `target` und die nächste `revision` vergleichen. Unterwegs unterscheiden sich Mittelpunkt und Ziel. Eine Aufnahme endet schon in Reichweite. Siehe [vom Klick zum Besitz](ARCHITECTURE_de.md#vom-klick-zum-besitz).

[Link](../client/src/main/java/org/jadv/client/Link.java) fordert die nächste Nachricht an, nachdem der JavaFX-Anwendungsthread das vollständige Paket über `Platform.runLater` verarbeitet hat. `Field.update` hält zwei Posen je Figur. `AnimationTimer` interpoliert Position und kürzeste Drehung über 50 ms und addiert höchstens 0,1 s zur bestätigten Aktionszeit. Der Client berechnet keinen zukünftigen Weg. `Controls.Sheet` aktualisiert den Inhalt bei geänderter Ausrüstung oder geändertem Inventar. Für einen neuen Befehl Oberfläche, Zulassung und Prüfung im Hub, Behandlung in Zone, Protokollbeispiele und Tests beider Empfänger gemeinsam ändern.

## Karte bearbeiten

**Grafischer Editor.** [Launcher](../client/src/main/java/org/jadv/client/Launcher.java) wählt mit `--editor` den [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java). [Atlas](../client/src/main/java/org/jadv/client/editor/Atlas.java) zeichnet Palette und Karte aus denselben Teilen, kehrt Y um und rastet auf Feldmitten ein. [Forms](../client/src/main/java/org/jadv/client/editor/Forms.java) erfasst genaue Koordinaten und Eigenschaften. [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java) behält bis zu 60 frühere Fassungen. Eine versetzte Marke bekommt einen eigenen Kartenpunkt, wenn der alte geteilt oder von Hand benannt war. `_editor_` für automatisch verwaltete Punkte freihalten. Ungenutzte eigene Punkte bleiben erhalten. Zum Zurücksetzen rückgängig machen oder das Original neu öffnen. [P10 ausprobieren](ACCEPTANCE_de.md#p10-welteditor).

**Bauteil erstellen.** [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java) bearbeitet einen getrennten [PartDraft](../client/src/main/java/org/jadv/client/editor/PartDraft.java). [PartCanvas](../client/src/main/java/org/jadv/client/editor/PartCanvas.java) ordnet Mauszüge den Feldern zu. Ein Pinselstrich ist ein lokaler Rücknahmeschritt. Übernehmen aktualisiert alle Verwendungen. Für eine Kopie eine freie ID wählen. Den folgenden Wert unter einem Schlüssel in `parts` eintragen. Dazu eine Karte mit drei Feldern Breite und zwei Feldern Höhe je Teil verwenden.

```json
{"rows":["gww","g~g"],"obstacles":[{"kind":"pine","x":0.5,"y":1.5,"radius":0.4}],
 "items":{"box":{"typeId":"shield","position":{"x":2.5,"y":0.5},"respawnSeconds":12}}}
```

Die erste Zeile liegt unten. Koordinaten gelten lokal. `items` bei leeren Teilen und `respawnSeconds` bei einmaligen Funden weglassen. In der zweiten Spalte der unteren Reihe liegt `part/1/0/box` bei (5,5 | 0,5). Diese abgeleiteten Schlüssel in `spawns` des Levels freihalten. Aus allen Quellen zusammen sind maximal 128 Fundstellen je Level möglich. [P11 ausprobieren](ACCEPTANCE_de.md#p11-bauteileditor).

**Level bauen.** [muehlenweg.json](examples/muehlenweg.json) kopieren und `schema` auf 1 lassen. [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java) setzt jede Karte beim Start einmal zusammen. In der ersten Reihe `wald` gegen `lichtung` tauschen. Mit einem [neuen Spielstand](OPERATIONS_de.md#frische-welt) neu starten. Beide Level zeigen denselben veränderten Wald.

1. Für jeden Eintrag in `parts` die Felder `rows` und `obstacles` angeben. Ein Zeichen entspricht einer Welteinheit. `g` steht für Gras, `w` für Weg, `~` für gesperrtes Wasser und `=` für Brücke. Kreismittelpunkte gelten lokal im Bauteil. Bei freiem Gelände eine leere Liste verwenden.
2. Unter `maps` jede Zeile von `layout` mit gleich vielen Bauteilschlüsseln füllen. Alle Teile einer Karte haben gleiche Abmessungen. Die Zeilen beginnen bei y=0 und laufen im Bild nach oben. Das Feld in Spalte 2, Zeile 1 beginnt bei (2,1) und hat die Mitte (2.5,1.5). Maximal 64 × 64 Felder und 256 Kreise einschließlich fester Objekte. Globale Koordinaten unter `anchors` benennen.
3. In `levels` die Karte über `map` auswählen und `title` vergeben. Karten- und Level-IDs folgen `[a-z0-9-]{1,48}`. Unter `starts` jeder Figur einen Punkt zuordnen. Ihre Grundflächen müssen frei sein und dürfen sich nicht überschneiden. In `spawns` je Fundstelle `at`, `typeId` und optional `respawnSeconds` angeben. Für ungenutzte Sammlungen leere Objekte einsetzen.
4. Für jeden festen Eintrag in `objects` die Felder `at`, `radius`, `visible` und `blocksMovement` setzen. Ein sichtbares Objekt braucht zusätzlich `kind`. [LevelDefinition](../world/src/main/java/de/jadventure/world/LevelDefinition.java) ergänzt `publicMap()` nur um sichtbare und `collisionMap()` nur um blockierende Kreise. Die Grundhindernisse gehören zu beiden. Ein Wegweiser kann sichtbar und passierbar sein. Eine unsichtbare Sperre mit [P9](ACCEPTANCE_de.md#p9-mühlenweg) prüfen.

**Standardwiese.** [meadow.json](../protocol/src/main/resources/meadow.json) verwendet eine kontinuierliche Ebene von 36 × 26 Einheiten mit leeren `rows` für das prozedurale Gras. Der Teich ist ein Kreis.

```json
{"kind":"pond","x":22.7,"y":10.3,"radius":3.0}
```

| Feld | Vertrag und Abhängigkeiten |
| --- | --- |
| `width`, `height` | Positive Ausdehnung. Der Mittelpunkt eines Körpers mit Radius r bleibt in [r, Breite−r] × [r, Höhe−r]. Größere Maße brauchen mehr Speicher für Navigation und Texturen. |
| `obstacles[]` | Jeder Kreis blockiert Bewegung. `pond`, `pine`, `stump` und `marker` haben eigene Darstellungen. `rock` und unbekannte Arten erscheinen als Felsen. Rein dekorative Elemente ausschließlich in [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java) ergänzen. |
| [meadow-starts.json](../world/src/main/resources/meadow-starts.json) | Getrennte Punkte für `Robin`, `Mira` und `Drache`. Freie, getrennte Stellen wählen. [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java) hält auf der Standardwiese größere Randabstände. |

**Übung.** In einer Kopie nur `meadow-shield.position.x` in [spawns.json](../protocol/src/main/resources/spawns.json) von 9,3 auf 10,3 ändern. In JSON den Dezimalpunkt verwenden. `y=10` beibehalten. Beide Seiten neu bauen, eine [frische Welt](OPERATIONS_de.md#frische-welt) wählen, herauszoomen und den Schild holen. Er liegt nun eine Einheit weiter rechts. Baum und Kollisionskreis bleiben unverändert. 9,3 wiederherstellen und neu bauen. Für ein dauerhaft inkompatibles Layout eine neue Kennung `Game.CONTENT` und Migration oder frischen Spielstand vorsehen. Ein neuer Fels über einer gespeicherten Position kann den Ladevorgang verhindern. Auch geänderte Startpunkte brauchen einen frischen Spielstand.

A* prüft acht Nachbarn auf einem 0,5-Raster und kürzt Wege durch freie Geraden ab. Jeder Schritt prüft die gesamte überstrichene Kreisfläche und die Relativbewegung anderer Körper. Bei Blockade plant die Figur nach sechs Schritten neu und bricht beim siebten aufeinanderfolgenden Fehlschlag ab. Ein erfolgreicher Schritt setzt den Zähler zurück. Die Aufnahme prüft Abstand ≤1,6 und eine Linie ohne Breite gegen feste Hindernisse. Andere Körper können den Zugang versperren, verdecken das Stück aber nicht. Die Hervorhebung prüft nur die Entfernung.

## Gelände und Kamera

Weltkoordinaten (x,y) werden zu JavaFX (X,0,Z) mit X=x und Z=y. Höhe zeigt in Richtung negativer JavaFX-Y-Werte. Größere Kartenwerte y erscheinen weiter oben. `Field.project` und `unproject` teilen sich 48° Neigung, Linsenfaktor 6 und Zoom (0,66–1,9). Bodenklicks schneiden die Ebene auf Höhe null. Fundbeschriftung und projizierter Radius haben Vorrang. Beide Funktionen zusammen ändern und den Projektionstest am Teich in [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) wiederholen.

[Ground](../client/src/main/java/org/jadv/client/terrain/Ground.java) erzeugt eine Farbtextur mit 32 Pixeln je Einheit und 22 Einheiten Rand auf jeder Seite. `track(x)` bestimmt den Weg der Drachenwiese. [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java) platziert Bäume, Hindernisse und Vegetation aus einem festen Zufallsstartwert und animiert Lichtreflexe. [Facets](../client/src/main/java/org/jadv/client/terrain/Facets.java) bündelt Eckpunkte und farbige Flächen in einem Netz. Für einen rein optischen Wegverlauf `Ground.track` ändern, Client neu bauen und Ansichten mit gleichem Startwert vergleichen. Der Weg hat keinen serverseitigen Kostenvorteil. Den Teich in der Karte verschieben, damit Ufer und Sperrfläche übereinstimmen.

## Modelle und Materialien

Alle Grafikpfade beginnen unter `client/src/main/resources/models/`. [Asset](../client/src/main/java/org/jadv/client/model/Asset.java) bevorzugt lokale Überschreibungen und nutzt bei fehlender Datei die Paketversion. Eine fehlerhafte vorhandene Datei wird nicht übersprungen. [human.json](../client/src/main/resources/models/rigs/human.json) ordnet jedem Profil sieben Kleidungsbereiche zu. Robin beginnt mit `ranger`, Mira mit `base`. Jeder Stil einschließlich `knight` besitzt sieben Dateien in `clothing/<Stil>/`. [Hero](../client/src/main/java/org/jadv/client/model/Hero.java) erwartet folgende Gruppennamen auch bei leerer Gruppe.

| Datei | `groups` | Befestigung |
| --- | --- | --- |
| [shoes](../client/src/main/resources/models/clothing/ranger/shoes.json) | `shoe` | Fuß |
| [legs](../client/src/main/resources/models/clothing/ranger/legs.json) | `thigh`, `knee`, `shin` | Oberschenkel, Knie, Unterschenkel |
| [chest](../client/src/main/resources/models/clothing/ranger/chest.json) | `torso`, `cloak` | Rumpf und Umhang |
| [shoulders](../client/src/main/resources/models/clothing/ranger/shoulders.json) | `shoulder` | Schulter |
| [arms](../client/src/main/resources/models/clothing/ranger/arms.json) | `sleeve`, `elbow`, `bracer` | Oberarm, Ellbogen, Unterarm |
| [hands](../client/src/main/resources/models/clothing/ranger/hands.json) | `glove` | Handgelenk, getrennt vom Waffengriff |
| [head](../client/src/main/resources/models/clothing/ranger/head.json) | `cap` | Kopf |

`groups` ordnet einem Gelenknamen eine Liste von Körpern zu. `paint` sucht einen Eintrag in `colors` oder nimmt direkt den angegebenen Farbwert. Nur der Schlüssel `primary` erhält die optionale `texture`. Eine lokale PNG relativ zur Modellwurzel verwenden. Zulässig sind Buchstaben, Ziffern, Unterstrich, Bindestrich, Punkt und Schrägstrich. Absolute Pfade und `..` sind gesperrt. Bei fehlendem oder unlesbarem Bild bleibt die Farbe. Modelle blicken nach −Z und verwenden lokale Koordinaten relativ zum Elternknoten. [Field](../client/src/main/java/org/jadv/client/Field.java) skaliert Figuren mit 0,0105. [Figures](../client/src/main/java/org/jadv/client/model/Figures.java) normiert lose Gegenstände auf Höhe 76, danach gilt Faktor 0,012.

| `shape` | `points` in [Shapes](../client/src/main/java/org/jadv/client/model/Shapes.java) |
| --- | --- |
| `ball` | Mittelpunkt x,y,z und drei Radien rx,ry,rz |
| `box` | Mittelpunkt x,y,z und volle Breite, Höhe, Tiefe |
| `rod`, `cone` | x1,y1,z1, x2,y2,z2, Radius. Der erste Punkt ist die Kegelbasis. Verschiedene Endpunkte wählen. |
| `mesh` | Flache x,y,z-Tripel. `triangles` enthält Dreiergruppen nullbasierter Eckpunktindizes. Flächen sind beidseitig sichtbar. |

Für eine kleine goldene Schnalle diesen Körper in einer lokalen Kopie von `ranger/chest.json` hinten in `groups.torso` einfügen. Nach dem bisherigen letzten Körper ein Komma setzen. Weiter negatives Z rückt ihn nach vorn. Die Gruppe `cloak` beibehalten.

```json
{"shape":"box","paint":"#f8be50","points":[0,-64,-21,10,7,3]}
```

## Farbe ohne Neubau ändern

Nach einem vollständigen Bau einen [separaten Server](OPERATIONS_de.md#getrennte-prozesse) starten. Robin frei lassen. Im zweiten Terminal im Projektstamm Folgendes ausführen. Robin wählen und gegebenenfalls die Brustrüstung ablegen.

```sh
art=$(mktemp -d)
mkdir -p "$art/clothing/ranger"
cp client/src/main/resources/models/clothing/ranger/chest.json "$art/clothing/ranger/"
sed -i '' 's/#20874c/#3768c0/' "$art/clothing/ranger/chest.json"
echo "$art"
java "-Djadv.models=$art" --module-path client/target/fx-modules \
  --add-modules javafx.controls,javafx.swing --enable-native-access=javafx.graphics \
  -cp 'client/target/classes:client/target/image-input/*' org.jadv.client.Launcher
```

Robins Oberteil sollte nur in diesem Prozess blau sein. Schuhe, Kopfbedeckung, Gegenstands-IDs und Miras Kleidung bleiben unverändert. In der Datei `"texture":"cloth.png"` setzen und ein eigenes Bild unter `$art/cloth.png` ablegen. Abmelden und erneut eintreten, um die Szene neu aufzubauen. Die Textur wird nicht an den zweiten Client übertragen. Ein Neustart ohne `-Djadv.models` stellt die Paketgrafik wieder her. Für die Verteilung die geprüfte Änderung in die entsprechende Quelldatei übernehmen und neu bauen.

**Ergebnis vergleichen.** Das Bild kombiniert die Farbänderung mit dem verschobenen Schild. Vergleiche Robins Brust im Porträt und den Schild links unten mit der [unveränderten Welt](images/drachenwiese.png). Der selbstständig laufende Drache kann an einer anderen Stelle stehen.

![Robin mit blauem Oberteil und dem um eine Einheit nach rechts versetzten Schild](images/edit-example.png)

## Gegenstandsdefinitionen

Jeder Typschlüssel in [types.json](../protocol/src/main/resources/types.json) wählt eine [Regeldatei](../protocol/src/main/resources/items/greatsword.json). Ihre `id` muss dem Schlüssel entsprechen. `name` ist der Anzeigetext. `slots` bestimmt Konflikte. `modelId` verweist auf ein [Clientmodell](../client/src/main/resources/models/items/greatsword.json). Das Beispiel zeigt die vollständige Regel.

```json
{"id":"greatsword","name":"Zweihandschwert","slots":["main","off"],"modelId":"greatsword"}
```

Rüstungsmodelle verweisen über `garment` ohne Endung auf `clothing/knight/chest` oder `clothing/knight/legs`. Handmodelle liefern `groups.held` und `anchors.main` oder `anchors.off`. Der Zweihänder hat beide Punkte bei (0,−7,0) und (0,8,0). Griff relativ zum Heft anpassen und beide Hände über den gesamten Schlag prüfen. Dazu die [Platzwechsel](SPECIFICATION_de.md#ausrüstungswechsel) vergleichen.

Für ein weiteres Exemplar einen benannten Eintrag in [spawns.json](../protocol/src/main/resources/spawns.json) ergänzen oder eine [eigene Datei](OPERATIONS_de.md#frische-welt) verwenden. Jede Stelle braucht eine bekannte `typeId` und eine freie `position` mit numerischen x und y. Für einmalige Funde `respawnSeconds` weglassen, sonst 1–2147483647 ganze Sekunden angeben. Änderungen erfordern einen frischen Spielstand. Bei eingebauten Dateien neu bauen. Ein neuer Typ erfordert zusätzlich Katalogschlüssel, Regel, Modell, Prüfung von Plätzen und Symbolen in `Hero`, `Figures` und `Controls` sowie angepasste Inhaltsversion und Tests.

**Server-API.** [Zone](../world/src/main/java/de/jadventure/world/Zone.java) im selben serialisierten Ablauf wie Befehle und Ticks aufrufen. `createItem("shield", new Point(17.5, 15))` liefert das gespeicherte [Exemplar](../world/src/main/java/de/jadventure/world/ItemInstance.java). `findItem(id)` liefert einen optionalen Treffer, `items()` einen unveränderlichen Abzug. `moveItem(id, point)` erhält die ID. `deleteItem(id)` entfernt das Stück. Beide lehnen fehlende oder bereits in Besitz befindliche Exemplare ab. Nur vertrauenswürdiger Servercode darf sie aufrufen. Spieler fordern nur Spielaktionen an.

[ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java) prüft den vollständigen Folgezustand vor dem atomaren Schreiben. Bei Schreibfehler bleibt der Zustand unverändert. Eine übergebene Uhr im Konstruktor mit vier Argumenten ermöglicht reproduzierbare Tests. [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) prüft Migration, Fehler und Fristgrenzen. Für die Oberfläche [P8](ACCEPTANCE_de.md#p8-respawn) ausführen.

## Animationen

`Body.animate` wählt Aktion und Startschritt. `Body.view` teilt die Schrittdifferenz durch 20 und erhält Sekunden. `Figures.pose` prüft `motions` im Skelett und verwendet ersatzweise `idle`. Die Namen wählen Java-Funktionen. Sie enthalten keine Schlüsselbilder. Beim Ausrüstungswechsel wird das Modell neu gebaut und mit der laufenden Zeit ausgewertet.

**Mensch.** `Hero.pose` rechnet mit 1,04 Geh- und 1,65 Laufzyklen pro Sekunde. Gegenläufige Fußziele steuern die Knie. `Limb.place` berechnet zwei Segmente von Schulter oder Hüfte zu Hand- oder Fußgelenk. Ein Richtungsvektor legt die Beugeseite fest. `hands` platziert zuerst die Waffe und transformiert ihre Griffpunkte ins übergeordnete Koordinatensystem. So führt ein Schwert beide Hände. Für einen reinen Kadenzversuch 1,65 variieren, bei unverändertem Tempo auf rutschende Füße achten und den Wert zurücksetzen.

**Angriff und Blocken.** Für eine Geste von 1,2 s gilt `u=min(1,seconds/1.2)`. Der Angriff holt im Abschnitt 0–0,37 aus, schlägt bei 0,38–0,55 zu und kehrt bei 0,62–1 zurück. Der Block steht bei 0,19 und löst sich ab 0,76. Alle Werte sind Anteile der Aktion. Bei anderer Dauer `Zone.Player.show` und Divisor zusammen ändern.

**Drache.** [dragon.json](../client/src/main/resources/models/rigs/dragon.json) definiert Körper, Palette und Ansätze. [Dragon](../client/src/main/java/org/jadv/client/model/Dragon.java) baut Kopf, Kiefer, Flügel, vier Beine und sieben Schwanzgelenke. `pose` blendet Start und Landung über 0,4 s, schlägt im Flug mit 1,35 Hz und versetzt die Winkel von Handgelenk und Schwanz zeitlich. Bei drei Sekunden `fire` öffnet sich der Kiefer und 18 Flammenelemente bewegen sich zwischen etwa 0,52 und 2,43 Sekunden von `anchors.fire` aus. Für den Ursprung der Flamme diesen Ansatz verschieben, für die Streuung `breathe` ändern. Beides lässt die Kollision unberührt.

## Prüfen

Im Projektstamm ausführen. Der erste Befehl grenzt Wegfindungsprobleme auf das Weltmodul ein. Der zweite baut und prüft das ganze Projekt. Der letzte öffnet in einer grafischen macOS-Sitzung zwei Fenster mit eigenem Spielstand und Port.

```sh
./mvnw -pl world -am test
./mvnw -B -ntp -Dquarkus.analytics.disabled=true clean verify
JADV_TEST_PORT=21787 scripts/check-play
```

Die Ergebnisse stehen unter `world/target/surefire-reports`, `client/target/surefire-reports` und `server/target/failsafe-reports`. Der GUI-Test legt Bilder, Protokolle und einen Teststand unter `client/target/play-*` ab. Fehlendes Paket, Portkonflikt oder fehlende 3D-Unterstützung sind gescheiterte Voraussetzungen. Siehe [konkrete Testaussagen](VERIFICATION_de.md) und [manuelle Prüfungen](ACCEPTANCE_de.md).

**Dokumentation prüfen.** Im Projektstamm `python3 scripts/check-docs.py` mit Python ab Version 3.11 ausführen. Die Offline-Prüfung vergleicht die Sprachfassungen, prüft lokale Links und Regelnummern und gleicht die Beispielnachrichten mit den Spieldaten ab. Prüfe anschließend selbst, ob beide Fassungen inhaltlich übereinstimmen.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](DEVELOPMENT.md) · [![DE](images/de.png) Deutsch](DEVELOPMENT_de.md)
