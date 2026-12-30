[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Dokumentation](README_de.md)

# Abnahme

## P212 Server und Spielvertrag prüfen

```sh
./mvnw -B -ntp clean package
```

Im Maven-Reaktor erscheinen `jadventure-v2`, `protocol`, `persistence-processor`, `server` und `client`.
Der Build ruft `protoc` in `protocol` auf. Die generierten Quellen liegen
unter `protocol/target/generated-sources/protobuf`. Das JAR
`protocol/target/protocol-2.0.0-SNAPSHOT.jar` enthält `account.proto` und
die generierte `Transport.class`. Der Server bindet dieses Artefakt ein.
Der
[GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java)
besteht sechs Prüfungen zu leeren und fehlenden `Play`-Nachrichten, Eintritt,
Bewegung, einer expliziten Inventarrevision `0`, dem Besitzbeleg und einer
bestätigten Figurenphase mit eigener Geste und Start in Schritt Null.
Den Listener lokal starten, HTTP 404 auf `/`, `/account` und `/play/Robin`
 prüfen und den Prozess beenden.
[Betrieb](OPERATIONS_de.md) · [JADV-206](SPECIFICATION_de.md#v2-servergrundlage)

## P215 Spieler-JSON-Rundlauf prüfen

Im Projektverzeichnis `./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest -Dsurefire.failIfNoSpecifiedTests=false test`
ausführen. Elf [Tests](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java)
müssen bestehen, einschließlich der beiden Kopierprüfungen in P216.
Beim Speichern von `Pangadil` ergibt sich `player/pangadil`.
Beim Laden dieser Adresse als `GameObject` entsteht der konkrete Spieler mit
dem Trankstapel `3/20`. Das Inventar enthält einen explizit registrierten Untertyp,
der über seinen gespeicherten Klassennamen ausgewählt wird. Ein `SuperPlayer` nutzt dieselbe Adressregel und wird als
`SuperPlayer` wiederhergestellt. Speichern ohne ID-Regel führt zu `Object cannot be saved`
und schreibt keine Datei. Ein älterer Spielersnapshot mit `id`-Feld und ein
separater Snapshot `item/schwert` bleiben lesbar. Die Tests prüfen auch eine
fehlende ID, eine unpassende Zuweisung, nicht passende oder fehlende Klassen,
einen ungültigen Stapel und einen Dateizugriff ohne konfiguriertes Verzeichnis.

Die CDI-Verdrahtung nach [P220](#p220-konstruktor-injection-prüfen) prüfen.
[JADV-209](SPECIFICATION_de.md#v2-servergrundlage) · [A-171](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P216 Kopie im Speicher prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest -Dgroups=JADV-210 test
```

Im Projektverzeichnis ausführen. Beide Tests müssen bestehen. Die Kopie
hat dieselbe Attribut-Map wie der Spieler. Spieler, Inventar, Stapel und
Heiltrank werden jeweils neu erzeugt. Inventarreihenfolge, Stapelgröße und
Trankeffekt bleiben erhalten. Im Test ist für den Dateiadapter kein
Verzeichnis konfiguriert. Erfüllt die Klasse eines Objekts den öffentlichen
Wiederherstellungsvertrag nicht, meldet der Kopiervorgang
`IllegalArgumentException`.
[JADV-210](SPECIFICATION_de.md#v2-servergrundlage)

## P217 Builder für Spielobjekte prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=GameObjectBuilderTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Drei Tests müssen bestehen. Der Builder erstellt einen Einzelgegenstand
ohne Stapelangabe, einen Spieler mit Inventar und eine Spielerunterklasse
mit eigenem Feld. Ungültige Builder-Werte verhindern die Erstellung.
P215 und P216 prüfen weiterhin die registrierten Ladefunktionen.
[JADV-211](SPECIFICATION_de.md#v2-servergrundlage)

## P218 Verwaltete Objektreferenzen prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=ObjectManagementTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Im Projektverzeichnis ausführen. Vier Tests müssen bestehen. Unabhängige
IDs teilen den ersten Ladevorgang. Ladeadresse und abgeleitete ID teilen
eine Referenz, die sich über beide Adressen leeren lässt. Eine gehaltene
ID kann ihren Snapshot erneut laden. Eine wiederverwendete Ladeadresse
darf die Identität einer aufgelösten ID nicht ändern. Ladefehler und
Typkonflikte hinterlassen für den fehlgeschlagenen Vorgang keinen
aktiven Eintrag. Die Prüfungen verwenden ein temporäres Verzeichnis.

Die CDI-Verdrahtung nach [P220](#p220-konstruktor-injection-prüfen) prüfen.
[JADV-212](SPECIFICATION_de.md#v2-servergrundlage) · [A-172](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P219 Bereichszustand nach einer Map-Änderung prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=WorldMapsTest test
```

Im Projektverzeichnis ausführen. Vier Tests müssen bestehen. Zwei
Zonenanfragen teilen denselben Bereich. Öffnen des Tors in einer von zwei
Instanzen lässt es in der zweiten Instanz und in der Zone geschlossen.
Map und Instanz werden als Attribute gespeichert. Der Test ersetzt die
Map-Datei offline und startet mit einer neuen Objektverwaltung. Die
wiederhergestellte Instanz behält ihre ID und das geöffnete Tor und
verwendet dessen aktualisierte Position. Der nächste Snapshot lässt
das frühere Feld `mapRevision` weg. Ein eigener Test prüft den
gespeicherten Zonenzustand. Fehlende Maps, unbekannte Tore und unpassende
Snapshot-Adressen werden abgewiesen. Die mitgelieferte Map kann auch
ohne Dateispeicher geöffnet werden.

Die CDI-Verdrahtung nach [P220](#p220-konstruktor-injection-prüfen) prüfen.
[JADV-213](SPECIFICATION_de.md#v2-servergrundlage) · [A-173](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P220 Konstruktor-Injection prüfen

Das Standardpaket wie in P212 starten. Zuerst ohne Persistenz-Einstellungen
starten und dann mit `-Djadventure.v2.persistence.directory`, das auf ein
leeres temporäres Verzeichnis zeigt. Der Listener muss bei beiden Läufen
antworten. Das Verzeichnis muss leer bleiben.

In einer temporären Kopie `WorldMaps` beim Bau als CDI-Einstiegspunkt
beibehalten und die erzeugten Beans mit dem Projekt-JDK prüfen.

```sh
./mvnw -B -ntp clean package -Dquarkus.arc.unremovable-types=de.jadventure.application.world.WorldMaps
jar tf server/target/quarkus-app/quarkus/generated-bytecode.jar | grep -E '(WorldMaps|ObjectManagement|Persistence|PersistenceBeans).*_Bean\.class'
```

Der Build muss Klassen-Beans für die drei Dienste und eine Producer-Bean
für `fileStore` enthalten. Damit sind die CDI-Abhängigkeiten beim Bau
geprüft. P215, P218 und P219 prüfen das Verhalten der einzelnen Dienste.

Für die Laufzeitprüfung eine temporäre `@Singleton`-Bean in die Kopie
einfügen. `WorldMaps`, `ObjectManagement` und `Persistence` über ihren
Konstruktor injizieren. In einer Methode mit `StartupEvent` als
beobachtetem Ereignis `worldMaps.openZone("map:uebungsplatz")` aufrufen
und prüfen, dass `management.id("zone:uebungsplatz", Zone.class).get()`
dieselbe Zone mit geschlossenem `nordtor` zurückgibt. Neu bauen und
beide Starts wiederholen. `persistence.save(zone)` muss ohne
Verzeichnis mit `NoSuchFileException` scheitern. Mit Verzeichnis das
Tor öffnen, die Zone speichern und prüfen, dass
`persistence.load("zone/uebungsplatz")` das offene Tor wiederherstellt.
[JADV-209, JADV-212 und JADV-213](SPECIFICATION_de.md#v2-servergrundlage) · [A-174](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P221 NPC-Vorlage und getrennte Instanzen prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcSpawningTest test
```

Im Projektverzeichnis ausführen. Drei Tests müssen bestehen. Die
mitgelieferte Vorlage speichern und aus dem temporären Verzeichnis
erneut laden. Zwei Instanzen erzeugen je einen Ork-Soldaten mit
unterschiedlichen NPC-IDs und 30 Lebenspunkten. Setzt der Test den
ersten Ork auf 12, bleibt der zweite bei 30. Eine gespeicherte Instanz
stellt ihren NPC nach einer Vorlagenänderung mit seiner bisherigen
Identität und seinen Lebenspunkten wieder her. Neue NPCs übernehmen das
aktualisierte Maximum. Die Prüfung umfasst auch ungültige Lebenspunkte,
doppelte NPC-IDs und die leere NPC-Liste bei einem älteren Instanz-Snapshot.
[JADV-214](SPECIFICATION_de.md#v2-servergrundlage) · [A-175](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P222 NPC-Platzierungen prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcPlacementTest test
```

Im Projektverzeichnis ausführen. Drei Tests prüfen je eine unabhängige
Wache in zwei Instanzen, das Laden ohne zusätzliche Wache und ältere
Snapshots ohne Platzierungsdaten. Doppelte Schlüssel, Zellen außerhalb
der Map sowie fehlende oder typfalsche Vorlagen werden abgewiesen. Das
Verschieben einer Startzelle wirkt sich erst auf neue Instanzen aus.
Entfernen eines referenzierten Platzierungsschlüssels verhindert das
Wiederherstellen.
[JADV-215](SPECIFICATION_de.md#v2-servergrundlage) · [A-176](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P223 Spielereintritt und Wiederherstellung prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=PlayerVisitsTest test
./mvnw -B -ntp clean package -Dquarkus.arc.unremovable-types=de.jadventure.application.world.PlayerVisits
jar tf server/target/quarkus-app/quarkus/generated-bytecode.jar | grep -E '(PlayerVisits|WorldMaps|ObjectManagement|Persistence|PersistenceBeans).*_Bean\.class'
```

Die Befehle im Projektverzeichnis mit JDK 25 ausführen. Erwartet werden
sechs erfolgreiche gezielte Tests und generierte CDI-Beans für den
Aufenthaltsdienst und seine Weltdienste. Die Tests verwenden temporäre
Snapshots und prüfen den Eintritt in eine Zone und zwei getrennte
Instanzen, das Ersetzen und Beenden eines Aufenthalts, das
Wiederherstellen nach einer Offline-Änderung der Map, frühere
Spieler-Snapshots und das Abweisen einer entladenen ungespeicherten Instanz
oder nicht benutzbarer Koordinaten. Sie prüfen außerdem, dass der frühere
Aufenthalt beim erneuten Laden unter derselben Instanz-ID ungültig bleibt.
[JADV-216](SPECIFICATION_de.md#v2-servergrundlage) · [A-177](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P234 Registriertes NPC-Verhalten prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcBehaviorTest test
```

Im Projektverzeichnis mit JDK 25 ausführen. Erwartet werden fünf
erfolgreiche Tests. Zwei Instanzen der Übungs-Map erzeugen Wachen mit
derselben registrierten Implementierung. Die Beobachtung eines geöffneten
Tors verändert den Zustand nur eines NPCs. Der Instanz-Snapshot erhält
die Verhaltens-ID, Parameter und Zustand. Ältere Snapshots bleiben lesbar.
Die Tests weisen unbekannte IDs, andere Typen und ungültige Parameter
oder Zustände ab. Sie prüfen außerdem eine kompatible
Ersatzimplementierung unter derselben registrierten ID.
[JADV-217](SPECIFICATION_de.md#v2-servergrundlage) · [A-178](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P224 Serverseitige Bewegung prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=PlayerMovementTest test
./mvnw -o -B -ntp clean package
```

Die Befehle mit JDK 25 im Projektstamm ausführen. Für den Offline-Lauf
müssen die Maven-Artefakte bereits lokal vorliegen. Sieben Bewegungsprüfungen
verwenden temporäre Snapshots und explizite monotone Zeitwerte. Sie
prüfen in zwei Instanzen dieselbe Zellfolge um ein geschlossenes Tor.
Gehen und Laufen bestätigen bei 500 bzw. 250 Millisekunden jeweils
einen Schritt. Umlenken, ein unerreichbarer Ersatzauftrag und Stoppen
beenden den früheren Weg. Schließt ein Tor nach der Planung, bleibt der
Spieler vor dem Tor. Bei zwei gleichzeitigen Schritten in dieselbe Zelle
gelingt nur einer, während der Spieler in einer anderen Instanz dieselbe
Koordinate erreichen kann. Die Nordtorwache blockiert ihre Zelle nur
in Instanzen, in denen sie steht, auch wenn sie erst nach der Planung
erzeugt wird. Alte Aufenthaltsbezüge werden abgewiesen.
Beim Wiederherstellen beginnt ein neuer Aufenthalt in der bestätigten
Zelle. Ein ausstehender Weg endet beim Serverneustart. Ein eigener Test
prüft das Suchlimit und einen danach weiterhin möglichen kurzen Weg.

Dieser Testaufbau deckt kleine Raster im Server ab. Clientsteuerung,
Geländekollision und NPC-Bewegung sind außerhalb des Prüfumfangs.
[JADV-219](SPECIFICATION_de.md#v2-servergrundlage) · [A-180](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P226 Bodenstücke und Nachschub prüfen

Mit JDK 25 im Projektverzeichnis ausführen.

```sh
./mvnw -B -ntp -pl server -am -Dtest=GroundItemsTest -Dgroups=JADV-221 test
```

Sieben erfolgreiche Tests erwarten. Die Fundwiese als gemeinsame Zone und
zwei unabhängige Instanzen öffnen und ihre Stück-IDs vergleichen. Der
Test entnimmt dasselbe Stück parallel, speichert eine wartende Fundstelle
und prüft genau ein Ersatzstück bei Fälligkeit. Ein weiterer Neustart
aus demselben wartenden Snapshot liefert dieselbe Ersatz-ID. Die Tests
lesen auch ältere Snapshots, prüfen eine offline geänderte Platzierung
und weisen unpassende Platzierungen, doppelte Stück-IDs und gestapelte
Schilde ab. Die Entnahme über einen entladenen Bereichshandle schlägt fehl. Eine gesperrte Geländezelle weist die Platzierung ab. Jeder Durchlauf nutzt ein temporäres Snapshot-Verzeichnis
und einen fest vorgegebenen Zeitpunkt.
[JADV-221](SPECIFICATION_de.md#v2-servergrundlage) · [A-182](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P229 V1-Desktop-Vorschau prüfen

In einer angemeldeten grafischen Sitzung auf macOS arm64 mit JDK 25 ausführen.

```sh
./mvnw -B -ntp -pl client -am clean package
scripts/client-preview --check
```

Zwei Tests ohne Fenster und eine Zeile `CLIENT_WINDOW_OK` mit `zoom=110`
aus dem Fensterlauf erwarten. Die Tests prüfen Werte aus dem generierten
Figuren- und Geländerahmen, Kameragrenzen und Projektion. Die Fensterprobe
prüft das Paket und öffnet die jME-Szene. Beim Start muss ein über SDL
eingereihtes Ziehen mit der rechten Maustaste die Kamera vor dem ersten
Frame-Update verschieben.
Ein späteres SDL-Mausradereignis muss das Kamerasichtvolumen verengen,
bevor die Probe das Fenster schließt. Alle Laufzeitdateien sind temporär. Für die
interaktive Steuerung `scripts/client-preview` ausführen und
[die Bedienung](OPERATIONS_de.md#desktop-vorschau-öffnen) prüfen.
[JADV-218](SPECIFICATION_de.md#v2-servergrundlage) · [A-179](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P225 Gelände und Bereichstrennung prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=TerrainAreasTest test
./mvnw -o -B -ntp clean package
```

Befehle mit JDK 25 im Projektstamm ausführen. Für den Offline-Lauf müssen
die Maven-Artefakte bereits lokal vorliegen. Sieben Fälle verwenden
temporäre Snapshots und steuern die Schrittzeit. Die Test-Map misst
35×34 Zellen. Sie enthält einen vollen Chunk und drei gekürzte
Rand-Chunks. Der Spieler betritt die Map über `start`, andere Spieler
wählen weitere Eingänge. Über beide Chunk-Grenzen bleibt der Aufenthalt
gültig. Blockierte und fehlende Zellen, Ziele außerhalb der Map und
falsche Chunkdaten werden abgewiesen. Ältere Map-Attribute laden weiter.
Die Schutzprüfung lässt schädliche Aktionen vollständig außerhalb der
Siedlung zu. Endpunkte in der Zone, das Durchqueren in beiden Richtungen
und die Berührung einer Ecke weist sie ab.

Zwei Instanzen teilen nach dem Wiederherstellen der ersten denselben
unveränderlichen Rand-Chunk bei getrenntem Torzustand. Auch nach dem
Entladen des Map-Handles nutzt eine neu geöffnete Instanz denselben
Chunk. Der alte Handle bleibt leer. Die Parallelprobe blockiert einen echten Bewegungsaufruf an Instanz A und
bestätigt währenddessen eine Bewegung in Instanz B. Ein später
fortgesetzter Schritt der früheren Instanz erhält keine Freigabe. Ein
wartender Entladeaufruf löscht keine inzwischen wieder geladene Instanz.

P225 deckt die Gelände- und Schutzabfragen für Servercode ab. Es prüft
keine Kampfausführung, NPC-Verfolgung, Netzwerkübertragung oder
clientseitige Darstellung von Gelände.
[JADV-220](SPECIFICATION_de.md#v2-servergrundlage) · [A-181](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P227 Besitzbuchung prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=PossessionServiceTest test
./mvnw -o -B -ntp clean package
```

Die Befehle mit JDK 25 im Projektstamm ausführen. Für den Offline-Lauf
müssen die Maven-Artefakte bereits lokal vorliegen. Zwölf Fälle nutzen
temporäre JSON-Snapshots. Zwei konkurrierende Spieler erhalten zusammen
ein Schild. Der Gewinner legt es an und erhält nach dem Neustart
denselben Beleg für die ursprüngliche Aufnahme. Ein vor dem Commit
ausgelöster Schreibfehler erhält den bisherigen Bodenort, die UUID und
das Spielerinventar. Nach dem Neustart kann derselbe Auftrag erfolgreich
gebucht werden. Der Test prüft ungültige Aufenthalte, Reichweite,
Schwert, Schild und Zweihänder, Stapel, Last, Lager und Ablage.
Ein gewöhnlicher veralteter Save schlägt fehl. Eine blockierte
Buchung verzögert den Bereichswechsel desselben Spielers, während die
Bewegung eines anderen Spielers in einer unabhängigen Instanz fortschreitet.
Ein älteres inventarisiertes Stück bleibt mit seiner UUID buchbar und
wird in der bisherigen Reihenfolge nur einmal gespeichert. Ein Spieler
ohne registrierte Ladefunktion kann keine Buchung bestätigen.
Ein volles generisches Altinventar lässt das Fundstück auf dem Boden.
Ein Spieler mit abweichenden Basisattributen kann eine vorhandene
Besitzversion weder beim Wiederbeitritt noch nach Neustart übernehmen.

Die Probe verwendet einen lokalen Dateispeicher und simuliert
Schreibfehler und einen Server-Prozessneustart.
[JADV-222](SPECIFICATION_de.md#v2-servergrundlage) · [A-183](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P246 Offline-Weltordner prüfen

Mit JDK 25 im Projektverzeichnis die gezielten Tests und das lokale Werkzeug ausführen.

```sh
./mvnw -B -ntp -pl server -am -Dtest=WorldFolderTest -Dgroups=JADV-223 test
./mvnw -B -ntp -pl server -am package
sample=server/src/test/resources/world-folder
work=$(mktemp -d)
scripts/world-folder validate "$sample"
scripts/world-folder open "$sample" map:uferprobe
scripts/world-folder export "$sample" "$work/exported"
scripts/world-folder compare "$sample" "$work/exported"
scripts/world-folder rename "$sample" npc:wache npc:dorfwache "$work/renamed"
scripts/world-folder import "$sample" "$work/exported" "$work/imported"
```

Neun Tests der Gruppe JADV-223 und zehn in der vollständigen Testklasse
bestehen. Das paketierte Werkzeug prüft vier
Definitionen und eine Mediendatei, öffnet eine 4×3 große Testinstanz mit
zwei NPCs und einer Fundstelle und meldet übereinstimmende Inhalte beim
Vergleich mit dem Export. Die Umbenennung behält die UUID und meldet die
geänderten Platzierungs- und Elternbezüge. Die Tests bestätigen geerbte
Werte in der Spielwelt, konkrete Diagnosen, bytegleiche exportierte Medien
sowie die Konfliktablehnung ohne Teilausgabe. Zielverzeichnisse innerhalb
einer Eingabe werden auch über symbolische Links abgelehnt. Ein vorhandenes
leeres Ziel bleibt erhalten. Zwei gleichzeitige Schreibbefehle für dasselbe
freie Ziel veröffentlichen zusammen genau einen vollständigen Ordner.
Unter Windows laufen dieselben JUnit-Tests mit `mvnw.cmd`. Zu große
Mediendateien und Pakete scheitern
vor der Ausgabe. Die erfolgreichen Kopien liegen zur Prüfung im temporären
Verzeichnis.
[JADV-223](SPECIFICATION_de.md#v2-servergrundlage) · [A-184](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P230 Zwei lokale Desktopprofile prüfen

In einer entsperrten macOS-arm64-Desktopsitzung mit JDK 25 ausführen.

```sh
./mvnw -B -ntp clean package
scripts/check-local-meadow
```

Das Skript verwendet einen freien IPv4-Loopback-Port und ein eigenes
temporäres Snapshot-Verzeichnis. Es prüft die standardmäßig deaktivierte
Route und startet zwei echte jME-Fenster. Beide Fenster empfangen
Bewegungs- und Ausrüstungszustände vom Server. Das Skript sendet die
Eingaben über SDL und vergleicht bestätigte Positionen, einmaligen
Besitzwechsel, sichtbare Schildgeometrie und den Eintritt nach einem
neuen Prozessstart. Eine zweite Robin-Verbindung muss abgewiesen werden.
Ein weiteres SIGTERM speichert die aktuelle Position bei noch aktivem
Besuch. Der folgende Prozess muss auch diese Position laden.
Der Lauf meldet `MEADOW_WINDOWS_OK`.

`scripts/check-local-meadow --wire-only` wiederholt denselben
Serverablauf mit zwei generierten binären WebSocket-Clients. Er meldet
`MEADOW_WIRE_OK` und prüft die Projektion ohne jME oder SDL.

```sh
./mvnw -B -ntp -pl server -am -Dtest=MeadowGameTest -Dgroups=JADV-224 test
```

[JADV-224](SPECIFICATION_de.md#v2-servergrundlage) · [A-186](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P236 Kampfschritte prüfen

Im Projektverzeichnis mit JDK 25 ausführen.

```sh
./mvnw -B -ntp -pl server -am -Dtest=CombatServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Die Probe geht mit einem bestätigten Schwert zum platzierten Ork der
Übungs-Map. Die Annahme kostet nichts. Erst Schritt 17 kostet zwei Energie
und senkt das Leben des gewählten Orks von 30 auf 18. Eine Wiederholung
liefert denselben Beleg. Reichweite, Fremdinstanz, Schutzsegment, Zwischenwand
und inzwischen geschlossenes Tor weisen den Angriff ohne Abbuchung ab.

Ein anderes Schwert derselben Art und ein ersetzter Aufenthalt unterbrechen
angenommene Angriffe. Der ursprüngliche Aufenthalt kann den genauen Auftrag vor dem Treffer oder vor einem weiteren Kanalimpuls abbrechen. Der Abbruch kostet keine weitere Energie und bleibt bei Wiederholung wirksam. Ein Schildblock und eine gleichzeitige Heilung halten
die Figur beim Gegenangriff am Leben. Der Block endet am genau berechneten
Schritt. Kanalimpulse bezahlen einzeln. Energiemangel oder Bewegung stoppen
weitere Impulse. Ein toter Spieler erhält ein eindeutiges Angebot, das erst
nach dem Nachlauf am freien Start gilt. Ein belegter Start lässt es offen.
Ein ausdrücklicher Snapshot stellt Spielerressourcen sowie UUID und Leben
des Orks nach Neustart wieder her.
Die Besitzprobe übernimmt aktuelles Leben und aktuelle Energie in den Spieler-Snapshot. Tote Figuren können bestätigte Belege erneut abrufen. Eine neue Änderung erhält eine Ablehnung.

Die Uhrprobe setzt einen verlassenen Bereich bei Weltschritt 100 fort.
Ein weiter belegter Bereich kann fällige Schritte nachholen, ohne die
Weltuhr zurückzusetzen oder neue Aufenthalte früher einzusetzen. Der Tod
eines Kanalisierenden meldet genau einen Abbruch ausstehender Impulse.
Die Reichweitenprobe verwendet auch eine sehr große implizite Alt-Map.
Ein bereits angenommenes Heilziel bleibt beim Nachholen an den alten
Aufenthalt gebunden. Die persönliche Sperre lässt sich in einer neuen
Zone ohne gestartete Kampfuhr abfragen und erlischt mit dem Weltschritt.

Die Probe steuert den Server intern mit fester Uhr und einem temporären
JSON-Speicher. Ein Netzwerk- oder Clientablauf ist ein eigener Test.
[JADV-225](SPECIFICATION_de.md#v2-servergrundlage) · [A-187](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P231 Lokale Konten und Sitzungen prüfen

Baue und prüfe die Anwendung mit JDK 25 in einer lokalen Sitzung.

```sh
./mvnw -B -ntp clean package
scripts/check-local-accounts
```

Die Probe nutzt getrennte Browser-Cookie-Speicher, zwei gepackte Client-Verbindungen und ein temporäres Snapshot-Verzeichnis. Sie prüft Standardkonfiguration, Protokollversion, Registrierung, Passwortwechsel, Rollen, Sperre und Figurenwahl. Eine bestätigte Übernahme sperrt die alte Verbindung. Ein fehlendes oder überholtes Übernahmeangebot lässt die bisherige Verbindung aktiv. Ein vorübergehender Snapshot-Lesefehler im Wiederaufnahmefenster lässt dieselbe Angebotskennung und Figur für den erneuten Versuch bestehen. Nach einem Verbindungsverlust liefert die Wiederaufnahme den ursprünglichen Besitzbeleg und gibt ihn nur für die aktuell autorisierte Figur frei. Der Neustart lädt Konto, Figur und Beleg erneut. Die Ausgaben lauten `ACCOUNT_WIRE_OK` und `ACCOUNT_RESTART_OK`.

Die Paketprobe prüft im Browser und im generierten Client, dass ein identischer Passwortwechsel abgewiesen wird und die Pflicht zum Wechsel bestehen bleibt. `AccountBrowserTest` prüft, dass der Server nach Ablauf einer Browseranfrage eine begonnene atomare Speicherung abschließt und eine wartende Anfrage verwirft.

[JADV-226](SPECIFICATION_de.md#v2-servergrundlage) · [A-188](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P235 NPC-Verhalten und Wiederkehr prüfen

Im Projektverzeichnis mit JDK 25 ausführen.

```sh
./mvnw -B -ntp -pl server -am -Dtest=NpcWorldTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Die Zone startet eine registrierte Wache und eine getrennte Instanz
behält ihre andere Wache an der Heimat. Die Zonenwache patrouilliert,
verfolgt einen erreichbaren Spieler und hält bei geschlossenem Tor auf dem
Heimweg an. Nach Öffnen kehrt sie heim und füllt ihr Leben auf. Ein anderes
Tor verdeckt ein Ziel. Ein Spieler im Schutzgebiet wird nicht angegriffen.
Zwei neue NPCs warten an ihrem geschlossenen und anschließend belegten
Einstieg. Sobald er frei ist, erhält genau einer die Bodensperren.
Am Drachen den Wechsel von harmloser Standphase zu Patrouille, Flug und
Landung prüfen. Ein Spieler unter dem Drachen verzögert die Landung.

Beim tödlichen Treffer enthält die Schrittantwort die exakte NPC-UUID,
Vorlage, Stufe und den wirksamen Schadensanteil. Eine feste Wartefrist
bleibt mit reservierter Nachfolger-ID im Bereichs-Snapshot erhalten.
Erneutes Laden derselben Warteattribute ergibt denselben Nachfolger.
Eine Jagdgruppe zählt einmal. Zwei einzeln jagende Spieler verkürzen die
Frist. Die vorgezogene Frist bleibt bei leerem Gebiet erhalten und wird
beim Entladen neu begonnen. Der Nachfolger erscheint bei freier Heimat.

Beutetiere reagieren erst auf die Auslösung. Wirksame Heilung trägt zur
Bedrohung des beteiligten NPCs bei. Der stationäre Torwächter meldet denselben wirksamen Heilbeitrag. Nah- und Ferngrenze bestimmen den
Zielwechsel. Wiederholte Provokation erneuert die Dauer. Ein Rudeltier
ruft nur den begrenzten Helfer und der Helfer ruft keine weiteren.
Ein durch einen Körper versperrter Nahkontakt lässt die erreichbare
Angriffszelle in Reichweite weiterhin zu. Der gespeicherte Zustand einer
Wache ohne Wiederkehr läuft nach dem Entfernen ihrer Vorlage weiter.

[JADV-228](SPECIFICATION_de.md#v2-servergrundlage) · [A-190](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P232 Persönliche Sicht und Neuabgleich prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-personal-view
scripts/check-personal-view-account
```

Aus dem Projektverzeichnis mit JDK 25 ausführen. Die Probe benötigt
keine grafische Sitzung. Sie baut eine Map mit fünf echten Chunks
und zwei getrennten Beobachtern. Ein bestätigter Schritt führt von
Spalte 31 in Spalte 32. Ein geschlossenes Tor verdeckt das Gelände
dahinter. Ein transparentes Hindernis sperrt den Weg und lässt Sicht
durch. Die Probe prüft ferner einen Blick am Rand einer Map mit
130 Spalten, veraltete Aufenthalte und die private Wiederherstellung
nach einem Neustart.

Der Server schreibt erzeugte binäre `Transport`-Nachrichten in einen
temporären Ordner. Der Client lässt ein Teilbild absichtlich aus,
entzieht Gelände, Figuren und Ziele und übernimmt anschließend die
gefilterte Basis. Die Anwendung aller Teilbilder und der Neuabgleich
führen zum selben sichtbaren Zustand. Erinnerung enthält keine
verdeckten Figuren oder Bodenstücke. Der Lauf meldet
`PERSONAL_VIEW_OK private=2 chunk=32 rebuild=filtered`.

Derselbe automatisierte Lauf überträgt beide Beobachtungen auf die Karte
und prüft die unterschiedlichen Geländefreigaben vor und hinter dem Tor.
Ein bekanntes Kartenfeld setzt den lokalen Kameraanker. Der bestätigte
Schritt über die Chunkkante ändert die Position der Figur bei unveränderter
freier Kamera. Die Erinnerung der anderen Figur bleibt erhalten. Das
geschlossene Tor entzieht die Zielreferenz. Bei einer Lücke verschwindet
die Karte. Die gefilterte Basis stellt die Ostseite als Erinnerung wieder
her. Weitere Clienttests prüfen Kartenfarben, Zoomgrenzen und Anker nach
Größenwechsel sowie die genaue Auswahl zwischen zwei gleichnamigen Figuren.

Der zweite Lauf verwendet den gepackten Server mit zwei echten Kontoverbindungen. Er prüft das Merkmalspaar im Gruß, abgewiesene fremde Zielreferenzen, den Zugriffsschutz vor Eintritt, persönliche Besitzbelege und den echten Abruf einer gefilterten Basis nach einer Lücke. Eine bestätigte Sitzungsübernahme entzieht die alte Freigabe auch dann, wenn der serverseitige Aufenthalt bestehen bleibt. Der Lauf meldet `PERSONAL_ACCOUNT_OK feature=paired downgrade=rejected private=2 resync=wire`. Die native Bedienprüfung ist Teil der späteren Desktop-Abnahme.

Eine weitere Probe startet den Kontoserver mit demselben Speicher neu.
Der genaue Aufnahmeauftrag mit dem ursprünglichen Alias liefert erneut
den bestätigten Besitzbeleg. Ein fremder Alias und abgewiesene Belege
geben keine Stück-UUID preis. Ein Wechsel zwischen zwei Schilden
desselben Typs ersetzt die private Handplatz-ID und den Tragebestand.
Eine Fehlerantwort auf eine Sichtanfrage und ein fehlerhafter
Sichtentzug verlangen jeweils Basis 0. Der Neustart meldet
`PERSONAL_REPLAY_RESTART_OK exact=1 foreign=denied`.

Ein nativer Abnahmelauf verwendete zwei Konten unter macOS arm64
und einen temporären Prüfserver. Dieser schloss das Tor, während eine
Figur im anderen Fenster ausgewählt war. Bei laufender Verbindung
verschwand das Ziel. Eine ungültige Basis des Prüftreibers leerte
Welt und **Karte**, bis die gefilterte Basis eintraf. Die
wiederhergestellte Ansicht zeigte die eigene Figur, die aktuell
freigegebenen Objekte und die persönliche Geländeerinnerung. Die
P232-Befehle oben wiederholen die Server- und Clientprüfungen für
diese Übergänge. [P233](#p233-den-nativen-kontoclient-prüfen)
beschreibt das Öffnen der zwei nativen Kontofenster zum Live-Vergleich.

[JADV-227 und JADV-232](SPECIFICATION_de.md#v2-servergrundlage) · [A-189](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P237 Persönliche Beute prüfen

```sh
./mvnw -B -ntp -pl server -am -Dtest=RewardServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Die Probe besiegt den platzierten Ork im normalen Kampfschritt mit zwei
berechtigten Figuren. Jede erhält ihre eigene Erfahrung, einen eigenen
Materialanspruch und die vorher gewählte Ausrüstungsqualität. Die Probe
vergleicht die gewerteten Treffer mit dem tatsächlichen Lebensverlust.
Ein Beobachter erhält keine Ansprüche.

Die Testfälle starten den Attributspeicher neu und bestätigen einen
vorher gespeicherten, noch offenen Sieg. Sie simulieren zwei gleichzeitige
Bestätigungen, einen Schreibfehler und eine verlorene Antwort nach dem
Commit. Ursprüngliche Ansprüche und Stück-UUIDs bleiben erhalten.
Ein fremder, abgelaufener oder abgeholter Anspruch liefert kein Stück.
Volles Inventar lässt den eigenen Anspruch offen. Zusätzliche Fälle prüfen
die Kreisgrenze, wirksame Provokation, einen neuen Versuch nach der Heimkehr
und die automatische Buchung in einem leeren, erneut geladenen Bereich.
[JADV-229](SPECIFICATION_de.md#v2-servergrundlage) · [A-191](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P240 Öffentliche Übergänge prüfen

Baue und prüfe aus dem Projektverzeichnis mit JDK 25.

```sh
./mvnw -B -ntp clean package
scripts/check-local-accounts
```

Die Serverfälle in `TravelServiceTest` verwenden den Attributspeicher, eine Ankunft im zweiten Geländeblock, ein Tor, einen besetzten Einstieg und einen abgewiesenen Batch. Der Test simuliert auch verlorene Speicherbestätigung nach dem Commit und eine zusätzliche Lesestörung. Ein fälliger tödlicher Konter verhindert die Reise. Eine lebende Figur kann nach dem Konter fliehen. Die Probe prüft auch die Ruhefrist und die Zielwahl eines gewöhnlichen Wächters. Sie prüft den letzten fälligen Gehschritt ohne Kampf-Arena sowie Heimkehr vor neuer Aggro und Weiterkampf gegen alte Gegner. Die gepackte Probe bewegt eine Figur zum Ausgang, verliert die bestätigte Antwort und nimmt den Zielbesuch mit dem ursprünglichen Beleg wieder auf. Ein frischer Prozess stellt Zielbesuch und Beleg wieder her. Die Serverprobe startet außerdem nach Ankunft an einem nur zur Laufzeit geöffneten Zieltor neu. Sie prüft eine freie Zelle derselben Zone und den ursprünglichen Tor-Beleg. Erfolgsmarker sind `TRAVEL_WIRE_OK` und `TRAVEL_RESTART_OK`.

[JADV-230](SPECIFICATION_de.md#v2-servergrundlage) · [A-192](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P242 Handel und Tausch prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=TradeServiceTest -Dgroups=JADV-231 test
./mvnw -o -B -ntp clean package
```

Die sechs Prüfungen starten echte Gebietsaufenthalte und einen
platzierten Händler mit einem isolierten Dateispeicher. Nähe, geschlossene
Sichtlinie, abgelaufene Vorschau und zwei Vorschauen auf das letzte
Stück werden geprüft. Verkauf und Rückkauf erhalten UUID und
Originalerlös. Die Frist gilt auch nach Neustart. Ein Rückkaufrecht
bleibt für andere Figuren unsichtbar und unbrauchbar.

Beim Tausch verhindert eine Reservierung das Ablegen des angebotenen
Stücks. Geänderte Bedingungen machen alte Zustimmungen unwirksam.
Die Probe erzeugt einen Fehler vor dem atomaren Schreiben und einen
verlorenen Beleg nach dem Schreiben. Danach sind beide Bestände und
Guthaben entweder unverändert oder vollständig bestätigt. Der Beleg
bleibt für genau die beteiligten Figuren abrufbar. Beide Figuren
wiederholen einen reinen Geldtausch mit neuen Auftrags-IDs, auch nach
einem Neustart. Sie erhalten den ursprünglichen Beleg ohne erneute
Buchung. Ein laufender Aufenthalt übernimmt das getauschte Stück auch,
wenn die andere Figur gegangen und erneut eingetreten ist. Ein Warenkorb
mit `#2`-Wallet erhält die gespeicherte Schreibweise der Figur und das
Guthaben der Figur ohne Suffix. Die Prüfungen decken auch vollen Bestand,
Überlauf, Abbruch und Fristablauf ab.
Ein aufgeteilter Stapel kann zum Einheitstarif keinen Zusatzgewinn erzeugen. Diese Abnahme
läuft über den serverseitigen Einstiegspunkt und braucht keinen Client.

[JADV-231](SPECIFICATION_de.md#v2-servergrundlage) · [A-193](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P233 Den nativen Kontoclient prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-personal-view-account --desktop
scripts/check-personal-view-account --models
scripts/check-personal-view-account --phases
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
python3 scripts/check-rights.py client
```

Führe die Befehle im Projektstamm mit JDK 25 aus. Die Paketprobe startet
den lokalen Kontoserver mit einem temporären Snapshot-Verzeichnis. Sie
prüft die Serverauswahl bei ungültiger Adresse, gescheiterter Verbindung
und abgelehnter Anmeldung. Sie legt eine weibliche Orkfigur an, betritt
die Welt, betrachtet ein Übernahmeangebot vor dessen Bestätigung und
nimmt den Besuch wieder auf. Sie ändert die private Ausrüstung über
dieselbe Abfrage wie der Desktop. Die Probe prüft Schildgeometrie,
Entzug des aufgenommenen Bodenstücks und unveränderten Kampfzustand
nach der lokalen Geste. Die Ausgabe ist `DESKTOP_ACCOUNT_P233_OK`.

Der Modellmodus verwendet zwei echte Konten und den gepackten Renderer.
Er nimmt einen Fund über den opaken Bodenalias auf und legt dessen
Originalstück an. Er wechselt Dolch und Stab, tauscht die Robe zweimal
und prüft Füße, Rücken und Brust. Beide Konten sehen die bestätigte
Körperform und Ausrüstungsformen. Nur der Eigentümer erhält die genauen
Stück-IDs. Ein unbekanntes Bodenmodell behält seine Grundform und
lässt sich aufnehmen. Erwartet wird `DESKTOP_MODELS_P233_OK`.

Der Phasenmodus lässt zwei Konten zeitversetzt in einer isolierten Welt
eintreten. Vergleiche bestätigte Bewegung, Phasenstart und abgelaufene
Zeit beider Beobachter. Prüfe Gehen, Laufen, Flug, Landung und Standfeuer.
Standfeuer lässt Kampfressourcen und Ereignisse unverändert. Ein
bestätigter Biss erhält während seiner Phase Vorrang. Beim Wechsel
des Darstellungsdetails bleibt der Phasenfortschritt erhalten. Verlasse
anschließend die Sichtweite und prüfe, ob die bisherige Figur, ihre
Warnung und das Ziel verschwunden sind. Erwartet wird
`DESKTOP_PHASES_P233_OK`. Die Paketprobe läuft ohne sichtbare native
Fenster.
[A-210](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

<!-- manual: JADV-219 JADV-228 JADV-232 JADV-245 -->

Die [Geometrietests](../client/src/test/java/de/jadventure/client/view/FigureModelTest.java)
vergleichen vier Körperformen, fünf Klassenmerkmale, alle zehn neuen
Gegenstandsformen, beide Griffpunkte, Kleidungsplätze und sechs
Qualitätsdetails. Ein simulierter Ladefehler erhält die Grundform.
Die Tests laufen ohne sichtbare Fenster.

Die [Kampf-Paketprobe](#p254-waffenphasen-und-effekte-prüfen) betreibt
die Desktopsteuerung mit zwei unabhängigen Kontoansichten. Öffne bei
der Fensterprobe **Status**, **Ereignisse** und **Ziel**. Prüfe eine
laufende Phase und ihr Verschwinden nach bestätigtem Abbruch. Wechsle
den Ereignisfilter. Verliere das gewählte Ziel aus der Sicht und prüfe,
dass die zugehörigen Angaben verschwinden. Vergleiche die Markierung
des aktiven Bossversuchs in getrennten Ansichten.

CPU-Tests prüfen die Körperformen, den fliegenden Drachen, Ausrüstung,
Host-Schrift und Eingabebereiche bei zwei Fenstergrößen. Zwei
Figurenprofile werden getrennt geladen. Lade eine ältere Anordnungsdatei
und prüfe, dass das Ausrüstungswerkzeug zunächst ausgeblendet ist und
sich separat speichern lässt. Die Platzbeschriftungen folgen den
bestätigten persönlichen Plätzen und verschwinden ohne persönlichen
Frame. Prüfe bei zwei Größen die freien und angedockten Rechtecke
sowie die Auswahl in einer Werkzeuggruppe. Ein überlappendes freies
Werkzeug nimmt Zeigereingaben auf, ohne die Kamerafläche zu verkleinern.
Das Zurücksetzen eines Profils erhält die Einstellungen des anderen.
Das native Fenster bleibt eine Liveprobe.

Öffne für die Liveprobe auf einer entsperrten macOS-arm64-Sitzung das
persönliche Kontofenster wie im
[Betriebshandbuch](OPERATIONS_de.md#persönliche-sicht-im-kontofenster-öffnen).
Verwende zwei Konten mit derselben isolierten Einstellungsdatei. Platziere
beide Fenster sichtbar an verschiedenen Positionen. Prüfe, dass zwei
Zeigertreffer unterschiedliche Bedienelemente in den jeweils fokussierten
Fenstern erreichen. Vergleiche beide Rassen und Körperformen in der
3D-Vorschau. Prüfe bei Adress- und Anmeldefehlern die Serverauswahl.
Die erste Verbindung bleibt aktiv, während im zweiten Fenster das
konkrete Übernahmeangebot erscheint. Bestätige es und prüfe, ob die
erste Szene verschwindet. Wähle nach einer kontrollierten Unterbrechung
innerhalb von 30 Sekunden **Sitzung wiederaufnehmen** und vergleiche die
berechtigte Figur und die bestätigte Position. Lege einen Fund an. Öffne **Ausrüstung** und prüfe den bestätigten
Handplatz. **Inventar** listet die getragenen Stücke. Fokussiere
**Ausrüstung** über **Ansicht** und prüfe, dass Werkzeugeingaben keine Bewegung
oder Zielwahl auslösen. Öffne **Karte** über **Ansicht**. Klicke auf
ein farbiges oder graues Feld und vergleiche Kamera- und Figurenposition.
Ein Klick auf ein dunkles Feld lässt beide unverändert. Schwenke mit
der rechten Maustaste im Spielfeld, zoome abseits der Mitte und klicke
dann auf **Zur Figur**. Docke die Karte an einer anderen Seite an und
ändere die Fenstergröße. Kartenmarker und Folgeanker zeigen weiter die
bestätigte Position. Die automatisierte P232-Torprobe prüft den
Zielentzug. Der Clienttest für die Zielauswahl prüft gleichnamige
überlagerte Ziele.
Prüfe den sichtbaren Kampfstatus, während der Server einen Kampf
simuliert. Öffne **Charakter**, **Umgebung** und
**Ereignisse** einzeln. Prüfe, dass die Rückmeldungen beim Verlassen
des Besuchs verschwinden. Gruppiere zwei Werkzeuge an derselben Seite
und wechsle zwischen ihren Reitern. Platziere ein drittes Werkzeug
frei, ziehe seinen Titel und ändere Deckkraft, Größe und eingeklappten
Zustand. Prüfe, dass Klicks und Scrollen in der durchscheinenden Fläche
das Spielfeld nicht erreichen. Halte bei geöffnetem **Ansicht** Escape
gedrückt. Das Menü schließt und die Figur bleibt bei Tastenwiederholung
in der Welt. Unterbrich das Ziehen eines Titels durch einen Fokuswechsel
zum anderen Fenster. Schwenke die Kamera bei gedrückter rechter
Maustaste und verlasse den Besuch, während du die Taste weiter hältst.
Weitere Zeigerbewegung darf die Kamera nicht schwenken. Ändere die Größe, starte
neu und vergleiche beide Anordnungen. Setze danach ein Profil zurück
und prüfe das andere. Halte SDL-, GPU- und Fokusergebnisse vor
Abschluss der Liveprobe fest.

[JADV-232](SPECIFICATION_de.md#v2-servergrundlage) · [A-194](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P239 Gruppen und Chat prüfen

Baue und prüfe aus dem Projektverzeichnis mit JDK 25.

```sh
./mvnw -B -ntp clean package
scripts/check-local-accounts --social
scripts/check-local-accounts --desktop-social
```

Die Serverfälle in `SocialServiceTest` verwenden echte Aufenthalte, ein Sichttor und einen getrennten Bereich. Gleichzeitige Annahmen konkurrieren um den letzten Platz. Der Test prüft Leitungswechsel, Einladungsregeln, Positionswiderruf, Erkundungswissen, Empfänger und das Zeitfenster des Chats. Die Paketprobe nutzt drei berechtigte Verbindungen. Sie prüft Gruppenansicht, externe Abgrenzung, Wiederaufnahme ohne alte Nachrichten und Ignorieren nach Neustart. Erfolgsmarker sind `SOCIAL_WIRE_OK` und `SOCIAL_RESTART_OK`.

Die Desktopprobe startet zwei lokale Testkonten und nutzt den gepackten
Desktopbesuch ohne grafische Sitzung. Sie prüft alle drei Chatkanäle,
Annahme und Ablehnung der genauen Einladung sowie den Entzug eines
weiteren Angebots.
Eine abgewiesene lokale Sendung und die Serverablehnung nach einem
Gruppenaustritt erhalten die jeweiligen Entwürfe. Der Absender erhält
die eigene Meldung, während ein Empfänger mit aktiver Ignorierregel
keine Kopie bekommt. Beim erneuten Eintritt und bei Wiederaufnahme
ist die Unterhaltung leer.
Nach dem Serverneustart bleibt die Ignorierregel bestehen und der Chat
bleibt leer. Die Probe meldet
`DESKTOP_SOCIAL_P239_OK offers=exact chat=scoped draft=retained visit=reset`
und `DESKTOP_SOCIAL_P239_RESTART_OK mute=persisted chat=empty`.

Öffne für die getrennte Liveprobe zwei [persönliche Kontofenster](OPERATIONS_de.md#persönliche-sicht-im-kontofenster-öffnen)
auf einem entsperrten macOS-arm64-Desktop. Betritt die Fundwiese mit
zwei unterschiedlichen Figuren. Bei einem frischen Profil stehen
**Gruppe** links und **Chat** unten. Öffne und schließe beide Werkzeuge
einzeln über **Ansicht**. Verschicke eine Einladung und nimm sie im
anderen Fenster an. Wechsle zwischen **Lokal**, **Gruppe** und
**Direkt** und prüfe die beabsichtigte Zustellung. Fokussiere
**Nachricht** und tippe Spielkürzel einschließlich der Leertaste.
Dabei darf sich nur der Entwurf ändern. Mit Tab wechselt der Fokus
zu einem anderen Textfeld. Escape verlässt das Feld ohne zu senden.
Verlasse mit einer Figur den Besuch und tritt erneut ein. Die alte
Unterhaltung und der Entwurf müssen verschwunden sein. Starte mit
denselben Einstellungen neu und prüfe die gespeicherten Anordnungen.

[JADV-232 und JADV-234](SPECIFICATION_de.md#v2-servergrundlage) · [A-196](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P238 Klassen und Ausbildung prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CareerServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp package
scripts/check-local-accounts
```

Der Fokuslauf enthält fünf Klassen am selben Referenzgegner. Er prüft
jeweils Startpaket, Kosten, Wirkung und Ablehnung einer fremden Aktion.
Weitere Fälle prüfen den Verbrauch gebuchter Erfahrung, die exakte
Ausbildung und den Richtungswechsel. Die Paketprobe erwartet
`CAREER_WIRE_OK` nach Neustart des Servers. Der bestätigte Start
behält seine ursprünglichen Stücke und seine Klassenidentität.

[JADV-233](SPECIFICATION_de.md#v2-servergrundlage) · [A-195](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P244 Persönliche Quests prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-quest-account
scripts/check-quest-account --desktop
python3 scripts/check-rights.py inputs
```

[QuestServiceTest](../server/src/test/java/de/jadventure/application/world/QuestServiceTest.java)
prüft mit kontrollierter Uhr einen echten bestätigten Kampfsieg, die
persönliche Lieferantenreferenz, zwei getrennte Erkundungen, exklusive
Fristen, Kontaktwechsel, eine veraltete Fassung und bestätigte Aufgabe.
Nach der verlorenen erfolgreichen Abgabeantwort bleiben Erfahrung, Ruf,
Fortschritt und Originalbeleg über Prozessneustart unverändert verfügbar.
Der zweite Charakter erhält keinen fremden Beleg.

Die Paketprobe startet den generierten lokalen Account-Endpunkt mit einem
synthetischen Weltordner. Sie verlangt `QUEST_ACCOUNT_P244_OK` und nach
Neustart `QUEST_ACCOUNT_RESTART_OK`. Sie prüft zwei getrennte Profilansichten,
Vorschau, Annahme und sichere Wiederholung, einen groben Hinweis in ein
anderes Gebiet, die alte Annahmequittung und die gespeicherte Anheftung.
Gast und schmaler Account-Kanal erhalten kein persönliches Journal.

Der Desktopmodus führt zwei Profile zum selben Gesprächspartner in
einer Zone. Jede Figur nimmt ihre eigene Quest an und gibt sie nach
einem echten qualifizierten Sieg ab. Der Lauf vergleicht die bestätigten
Journale und prüft, dass nur die eigene bekannte genaue Zelle eine
Kartenraute erzeugt. Er prüft auch die separaten Lieferantenringe.
Beim Entfernen vom Sprecher verschwindet die Vorschau. Der Server
lehnt ihre spätere Bestätigung ab. Erneute Anmeldung stellt die
Anheftung wieder her. Nach Neustart liest der Desktop den genauen
Originalbeleg und prüft die Ablehnung für die andere Figur.
Erwartet werden `DESKTOP_QUEST_P244_OK` und
`DESKTOP_QUEST_P244_RESTART_OK`. Der Modus prüft Desktopcontroller
und Geometrie ohne Bildschirmfenster.

Öffne für die Fensterprüfung [den persönlichen Kontoclient](OPERATIONS_de.md#persönliche-sicht-im-kontofenster-öffnen)
mit der lokalen Referenzwelt. Wähle neben deiner Figur einen persönlich
identifizierten NPC, klicke **Sprechen** und wähle eine verfügbare Quest.
Vergleiche Vorschau und Originalbeleg. Öffne **Journal**, **Aufgaben**
und **Fraktionen** separat. Prüfe Karte und Lieferantenring vor und
nach Abschluss oder Abbruch der Aufgabe.

[JADV-227, JADV-232 und JADV-236](SPECIFICATION_de.md#v2-servergrundlage) · [A-198](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P253 Traglast, Lager und Ablageschutz prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CarryingTest,PossessionServiceTest,CareerServiceTest,TradeServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp clean package
scripts/check-carrying-account
scripts/check-carrying-account --desktop
scripts/check-carrying-account --desktop-input
```

Führe die Tests im Projektstamm mit JDK 25 aus. Die gesteuerten
Serverproben füllen einen Stapel ohne freien Platz und erhalten Ziel-
und Rest-UUID. Sie ändern während eines bestehenden Wegs die
Tragkraft bei unverändertem Besitz. Prüfe, dass ein Köcher ungeeignete
Stücke ablehnt, eine gefüllte Tasche angelegt bleibt und ein veralteter
oder unvollständiger Satz keine Teiländerung veröffentlicht.
Vergleiche Ausrüstung und Tascheninhalt nach Neustart. Am offenen
Kontakt sperren echter Kampf und Verlassen des Kontakts das Lager.

Die Suite prüft den alleinigen Zugriff des Eigentümers für 30 Sekunden
und die öffentliche Freigabe ab dieser Grenze, die Verlustbestätigung
und den Ablauf genau nach 15 Minuten. Ein Schreibfehler erhält den
gespeicherten Bodenstand bis zum Wiederholen. Das Lesen des exakten
Snapshots klärt eine verlorene Schreibbestätigung. Das abgelaufene Stück
fehlt bereits in der berechtigten Sicht. Lade nach dem erfolgreichen
Versuch neu und prüfe seine dauerhafte Entfernung. Toränderungen
lassen aktive Funde erreichbar.

Im kombinierten Stand prüft der Lauf, dass Startpakete die Tragkraft
der gewählten Klasse beachten. Taschen und Sätze überdauern
Klassenwahl und direkten Handel. Eine laufende Reservierung sperrt
auch indirekte Änderungen durch einen Satz. Wird einer von zwei gleichen
Schilden reserviert, verschwindet er bei gleichbleibender Inventarrevision
aus den zum Anlegen freigegebenen Stücken.

Die Paketprobe startet einen privaten temporären Kontoserver und
verwendet die generierte Inventarabfrage und normalen Buchungen. Sie
verstaut einen Schild in einer bestätigten Tasche, führt ihn über den
Lagerkontakt und bestätigt, dass ein anderer Besucher die neue
geschützte Ablage nicht sieht. Erwartete Ausgabe
`CARRYING_ACCOUNT_P253_OK`.

Die Desktopprobe verwendet zwei gültige Aufenthalte mit getrennten
Figurenprofilen. Sie verstaut dasselbe Stück, packt es wieder aus, weist
eine alte Revision ab und prüft die ausdrückliche Verlustbestätigung.
F1 bleibt nach Zerstörung des gebundenen Einzelstücks unverfügbar. Eine
ausdrückliche Typbindung legt einen anderen aktuell getragenen Schild
an. Das zweite Profil sieht eigene Werte, eigene Ausrüstung und eigene
Kurzbefehle. Ein bestätigter Priestereffekt erscheint bis zum Ablauf
beim Eigentümer. Erwartet wird `DESKTOP_INVENTORY_P253_OK`.

Die Eingabeprobe öffnet **Taschen** über **Ansicht** bei 960 × 600,
verstaut ein Stück mit der Maus und packt es mit der Tastatur aus.
Eine überholte Ziehbewegung wird abgewiesen. F1 legt das gebundene
Stück an, sobald der Textfokus endet. Das zweite verbundene Konto
erhält keine fremden Stücke. Die Desktop-Eingabelogik läuft ohne
Bildschirmfenster. Erwartet wird `INVENTORY_NATIVE_INPUT_OK`.

Öffne im [nativen Kontofenster](OPERATIONS_de.md#persönliche-sicht-im-kontofenster-öffnen)
bei angelegter Tasche das Werkzeug **Taschen**. Ziehe ein getragenes
Stück hinein und packe es über die Tastatur aus. Prüfe bei einer
bestätigten Bestandsänderung die Rückmeldung zur überholten Auswahl.
Prüfe die gesonderte Verlustbestätigung. Belege in **Kurzbefehle** je
eine Taste mit einem Einzelstück und einer Vorlage und drücke diese
auf dem Spielfeld und bei fokussiertem Chatfeld.

[JADV-222, JADV-232, JADV-244 und JADV-245](SPECIFICATION_de.md#v2-servergrundlage) · [A-204](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P255 Figurenlöschung und Sitzungsbereinigung prüfen

```sh
./mvnw -o -B -ntp -pl server -am '-Dtest=CharacterDeletionTest,CombatServiceTest#holdsAndRetriesOnlyTheExactCombatVisit+retainsAnUnacknowledgedPossessionBookingWhenTheVisitLeaves' -Dgroups=JADV-246 test
./mvnw -o -B -ntp clean package
scripts/check-local-accounts --deletion
```

Die Tests verwenden einen isolierten Attributspeicher. Die Laufzeitprobe startet das Serverpaket zweimal und verwendet echte Browserformulare und generierte Konto-Verbindungen. Ein vorübergehend blockierter Speicherpfad verhindert das Sichern beim Verbindungsverlust. Nach Wiederherstellung des Pfads erhält dieselbe Figur ihren zuletzt bestätigten, noch ungesicherten Standort. Abmelden entwertet den alten Wiederaufnahmeschlüssel und das bestehende Übernahmeangebot. Die Probe prüft außerdem falsche Bestätigung, fremden Belegzugriff, Wiederholung, Namensfreigabe und browserseitige Bestätigung. Beim Zurücksetzen des Passworts bleibt der alte Spielzugang auch während des blockierten Abschlussspeicherns entzogen.

Der JUnit-Nachweis erzeugt einen wirklichen Kampftreffer mit kontrollierter Uhr. Vor der zehnten ruhigen Sekunde bleibt der Aufenthalt gebunden. Ein anschließender Schreibfehler hält den exakten Aufenthalt für den erneuten Versuch fest. Eine bestätigte Besitzbuchung mit verlorener Antwort bleibt beim Speichern der letzten Position erhalten. Die atomare Löschprobe prüft Fehler vor dem Commit und nach verlorener Antwort sowie die Sperre gegen alte Dateien. Erfolgsmarken sind `DELETION_WIRE_OK`, `DELETION_REVOKE_OK` und `DELETION_RESTART_OK`.

[JADV-246](SPECIFICATION_de.md#v2-servergrundlage)

## P243 Handwerk und Wertebudget prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CraftServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp clean package
scripts/check-craft-account
```

Die Paketprobe nimmt Werkzeug und Materialien auf, prüft die freigegebene Schmiede, bestätigt die Einheit nach zwei Sekunden und vergleicht das weiße Schwert. Der Originalbeleg und die genaue Stück-ID bleiben nach einem Prozessneustart erhalten. Die Serverfälle prüfen Zugriffsentzug, Abbruch, bestätigten Tausch, Verbesserungen und einmalige Verwertung.

[JADV-237](SPECIFICATION_de.md#v2-servergrundlage) · [A-199](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P241 Private Durchläufe prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-private-run-account
python3 scripts/check-rights.py inputs
```

[RunServiceTest](../server/src/test/java/de/jadventure/application/world/RunServiceTest.java)
prüft zwei Gruppen, Vorrang der persönlichen Bindung, Freigabe und Ablauf
gehaltener Plätze, reguläres Entladen und die Rückkehr bei dauerhafter
Beendigung trotz vorhandenem Instanz-Snapshot. Die Prüfungen zeigen
persönliche und gemeinsame Tür, einmaligen Schlüsselverbrauch trotz
verlorener Antwort, getrennte Helfer, einen wirksam gestarteten
Bossversuch und die Rücksetzung nur des genauen Bosses. Eine gemeinsame
Etappenbuchung erhält die zwei ursprünglichen persönlichen Ansprüche und
die gemeinsame Tür bei verlorener Antwort und Neustart. Die letzte
bestätigte Pflichtetappe startet die feste gemeinsame Ausstiegsfrist.
Wenn eine Schlüsselbuchung gelingt und Antwort sowie direktes Nachlesen
scheitern, verliert ein zweiter Besucher die alte Freigabe. Wiederladen
und Wiederholung übernehmen die bestätigte Öffnung und den Verbrauch
einer Einheit. Eine neue Offline-Map mit vollständig gesperrter privater
Ankunft gibt den vorläufig reservierten privaten Platz frei.

Die Paketprobe hält vier autorisierte Charaktere in zwei Gruppen am
isolierten Loopback-Endpunkt. Erwartet sind `RUN_ACCOUNT_P241_OK` und nach
Serverneustart `RUN_ACCOUNT_RESTART_OK`. Die Probe prüft neue exakte
Besuche, getrennte Läufe, Tür und Versuch sowie Rückkehr in die alten
Durchläufe ohne wiederhergestellte Gruppenzugehörigkeit.

Der Server startet beim Ablauf die öffentliche Rückkehr ohne weitere
Clientanfrage. Ist jedes geprüfte öffentliche Zielfeld besetzt, entzieht
er die private Sicht und stoppt die private Bewegung. Sobald das Rückfeld
frei ist, bestätigt er die Rückkehr mit einer neuen Besuchsfreigabe. Der
Paketbeleg meldet `RUN_ACCOUNT_EXPIRY_OK`. Ein unabhängiger Besuch bleibt
verfügbar. Bei einem nicht lesbaren Instanzsnapshot gibt die fehlgeschlagene
Wiederaufnahme ihre eigene reservierte Stelle wieder frei.


[JADV-235](SPECIFICATION_de.md#v2-servergrundlage) · [A-197](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P247 Den Welteditor und die isolierte Spielprobe prüfen

Baue aus dem Projektstamm mit `./mvnw -B -ntp clean package`. Führe
`scripts/check-world-editor` auf einem POSIX-System mit dem Projekt-JDK aus.
Der Test verwendet die geprüfte Beispieldatei, übernimmt gezielte Änderungen,
nimmt sie zurück, wiederholt sie und öffnet die vollständige Ausgabe erneut.
Der Wechsel einer balancierten Vorlage auf unbegrenztes absolutes Leben
muss abgewiesen werden. Der Vergleich zeigt Stufen 2 und 3 mit Referenzwerten.
Zwei Kampfausgaben zum selben Seed müssen bytegleich sein und die tatsächlich
ausgelöste Technik jeder der fünf Klassen enthalten.

Der Prozess startet das normale Serverpaket zweimal auf einem freien
IPv4-Loopback-Port und verbindet den regulären generierten Client. In jeder
Probe beginnt die Figur mit leerem Konto am benannten Einstieg, liest den
bearbeiteten Dialog und bestätigt die Quest. Erwartet werden
`EDITOR_P247_OK`, zweimal `EDITOR_ACCOUNT_P247_OK` und `EDITOR_ISOLATION_P247_OK`.
Der Skripttest kontrolliert die Entfernung der temporären Zustände und die
Prüfsummen von Quelle, Kandidat und temporärem Fremdbestand. Die native
Fensterdarstellung ist eine eigene Prüfung unter P233.

[JADV-239](SPECIFICATION_de.md#v2-servergrundlage) · [A-201](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P250 Datenbankprofile und Sicherung prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-database-account
scripts/check-database-account --postgres-local
scripts/check-database-account --compose
```

Die Paketprobe legt je Profil einen eigenen Bestand an. Sie importiert die
gleichen geprüften Inhalte zweimal, startet einen echten Konto-WebSocket
und wiederholt den Konto- und Reiseabruf nach einem Neustart sowie nach der
Rücksicherung auf ein weiteres leeres Ziel. Der PostgreSQL-Test vor Ort
nutzt `initdb`, `pg_ctl` und `createdb`. Der Compose-Test nutzt ein eigenes
Projekt, einen freien Loopback-Port und ein eigenes Volume.

`JdbcAttributeStoreTest` schreibt die erste Zeile einer absichtlich
scheiternden Mehrfachbuchung und prüft das vollständige Rollback. Die
Probe prüft auch den dauerhaften Löschmarker, die Wiederholung der
Migration und die Ablehnung eines abweichenden Profils.

[JADV-242](SPECIFICATION_de.md#v2-servergrundlage)

## P254 Waffenphasen und Effekte prüfen

```sh
./mvnw -o -B -ntp -pl server -am -Dtest=CombatRulesTest,CombatServiceTest,CombatEffectsTest,AmmunitionBookingTest,AccountWorldClockTest,CareerServiceTest,NpcWorldTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -o -B -ntp clean package
scripts/check-combat-account
scripts/check-combat-account --desktop
scripts/check-private-run-account
```

Die Paketprobe prüft persönliche Zielreferenz, bestätigten Schwerttreffer,
genauen Schritt und Wiederholung. Das reguläre Inventar des Schurken bestätigt
den Originalbogen und die Verringerung des Originalstapels von 40 auf 39
Pfeile. Der schmale Kontodialekt verweigert den persönlichen Kampfauftrag.
Das Erfolgskennzeichen lautet `COMBAT_ACCOUNT_OK`.

Der Desktopmodus betreibt zwei getrennt angemeldete Aufenthalte
mit unterschiedlicher Sicht. Er prüft einen laufenden Angriff, den
genauen Abbruch vor dem Schaden, einen wirksamen Treffer, private
Ereignisse, den Entzug des gewählten Gegners und unveränderte
Serverwerte nach Geste und Modellanimation. Erwartet wird
`DESKTOP_COMBAT_P254_OK`. Die Paketprobe für private Durchläufe
prüft die Bossmarkierung vor Beginn, während des Versuchs, nach
Zurücksetzen und in einem separaten Durchlauf. Erwartet wird
`RUN_ACCOUNT_P241_OK`.

Serverproben prüfen Rüstung, Absorption, Umleitung, Reflexion, wirksame
Heilung und beide Originalhände. Munitionsproben verwenden den verlagerten
Stapel, einen Schreibfehler und eine verlorene Antwort. Nach Antwortverlust
und zwei Leseausfällen schreitet ein unabhängiger Bereich fort. Der ursprüngliche
Schritt und der Schütze bleiben gebunden. Sobald der Speicher antwortet,
werden ursprünglicher Termin, Pfeil, Zahlung und Schaden einmal bestätigt.
Ein gescheiterter Schreibversuch wird abgelehnt, sobald seine unveränderte
Version lesbar ist. Die Probe öffnet den ursprünglichen Beleg neu. Die Auraprobe führt durch einen räumlichen Übergang und zwei neue
Laufzeiten. Der feste NPC-Wiederkehrfall behält den neutralen Faktor für
klassenlose Angreifer gegen seinen ursprünglichen Stufenbereich.

Weitere kontrollierte Fälle prüfen gespeicherte Höhe, verdeckende Kanten, einen tatsächlich wirksamen Handwerkswert und Klassenmaxima bei Stufenaufstieg. Sie belegen die gemeinsame LP- und Technikzahlung, verweigerte Zahlung bei fehlenden Reserven, Abklingzeit und natürliche Erholung. Bei Ausfall einer Wiederkehrvorlage bewegt sich eine Figur in einem unabhängigen Bereich weiter und der gestörte Bereich holt seine Schritte nach.

[JADV-225, JADV-227, JADV-232 und JADV-245](SPECIFICATION_de.md#v2-servergrundlage) · [A-205](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P245 Referenzwelten prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-reference-world
./mvnw -o -B -ntp -pl server -am '-Dtest=QuestServiceTest#recordsLateEffectiveCombatForTheQuestWithoutChangingLoot' test
python3 scripts/check-rights.py inputs
```

Der Paketlauf verwendet ein leeres Snapshot-Verzeichnis und zwei echte
Verbindungen zum lokalen Konto-Endpunkt. Er verwendet nur gebündelte
Weltdefinitionen. Prüfe Bauer, Mühlenratte, Kornbeutel, Ausbildung,
Schmiedebuchung, Ausrüstung und Drachenauftrag. In den Siedlungen prüfe
die getrennten Kontakte, den persönlichen Hasenbeleg, das abgegebene
Originalstück sowie Verkauf und Kauf aus echtem Händlerbestand. Nach
Neustart prüfe die Positionen, an den jeweiligen Eigentümer gebundenen
Belege und den verbleibenden Besitz. Die Paketmarker heißen
`REFERENCE_WORLD_FIRST_OK` und `REFERENCE_WORLD_RESTART_OK`.

Die gezielte JVM-Prüfung lässt einen zweiten Einzelkämpfer erst nach
dem Beutezeitfenster wirksam angreifen. Die gespeicherten Questbücher
erhalten persönliche Siegesbelege für beide Kämpfer. Der Beutelohn bleibt
beim ursprünglichen Kreis. Der Helfer erjagt beim nächsten Hasen ein eigenes abgabefähiges
Stück. Der Abschluss verbraucht genau dieses Stück und behält die
ursprünglichen Siegesnachweise nach Neustart.

[JADV-238](SPECIFICATION_de.md#v2-servergrundlage) · [A-200](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P251 Mehrserverbetrieb mit PostgreSQL prüfen

```sh
./mvnw -o -B -ntp clean package
scripts/check-cluster-account
```

Die Probe startet zwei paketierte Konto-Prozesse auf einer eigenen lokalen
PostgreSQL-Instanz. Eine parallele Aktivierung auf derselben Zuordnung
scheitert. Nach dem abrupten Stopp der Quelle kommt der ursprüngliche
bezahlte Auftrag am Ziel mit genau einer Abbuchung an. Ist das vorgesehene
Feld belegt, bestätigt der Server ein geprüftes freies Feld im selben Gebiet.
Der Abschlussbeleg nennt dieses Feld und den ursprünglichen Auftrag.
Die wiederholte Belegabfrage liefert dasselbe Ergebnis. Eine Passwortänderung
schließt die frühere persönliche Verbindung am anderen Knoten. Die alte
Verbindung hatte einen angenommenen Bewegungsauftrag. Ein unabhängiger
Beobachter sieht die Figur verschwinden, ohne dass der alte Spieler einen
weiteren Befehl sendet. Die Verbindung, die das Passwort geändert hat,
kann das Konto weiterhin abrufen.

Eine getrennte Probe des Reisediensts wartet trotz abweichender Anwendungsuhr
bis zum tatsächlichen Ablauf der Datenbankfrist. Bei belegtem Quellfeld verwendet
der Dienst ein geprüftes freies Feld im selben Quellgebiet und bestätigt genau
eine Erstattung. Die Probe unterbricht die zuständige PostgreSQL-Sitzung während
der Initialisierung. Die alte Aktivierung kann ihren Start nicht bestätigen.
Der neu zugeordnete Knoten kann die Aktivierung abschließen. Die neue
Marktaktivierung liest die ursprüngliche Buchung und weist einen verspäteten
Schreibversuch der alten Aktivierung ab. Das unabhängig zugeordnete Gebiet
bleibt verfügbar. Der Sicherungslauf klärt die Reisen, stoppt den Verbund und
liest die ursprünglichen Belege aus einer getrennten leeren Datenbank.

[JADV-243](SPECIFICATION_de.md#v2-servergrundlage) · [A-209](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P249 Magierwerkzeuge und Weltfreigabe prüfen

```sh
./mvnw -B -ntp clean package
scripts/check-world-release
```

Das Paketwerkzeug gleicht die drei Weltfassungen ab, prüft eine veraltete
Aktivierung und eine Karte mit einem Tor außerhalb des Geländes. Es setzt
das erste Archiv unter einer neuen Aktivierung wieder wirksam. Es importiert einen getrennten V1-Probeordner mit unveränderten
Quell- und Map-IDs und weist einen fehlenden Gelände-Verweis ohne Ausgabe
ab. Erwartet werden `RELEASE_P249_OK` und `IMPORT_P249_OK`.

Der reguläre Account-Client betritt den veröffentlichten Weltstand. Die
Browser-Verwaltung vergibt und entzieht die Magierrolle. Eine Vorschau
ändert den Bereich erst nach ausdrücklicher Bestätigung. Verlassen und
Rechteentzug verwerfen offene Änderungen. Die Rolle sieht die technische
Ansicht und den zusammengefassten Export. Ein zweiter Start desselben
Serverpakets stellt das ursprüngliche Bodenstück und den identischen
Beleg wieder her. Erwartet werden `WIZARD_P249_OK` und
`WIZARD_P249_RESTART_OK`. Die Freigabe ist bei laufendem Server gesperrt.

Dieselbe Paketprobe verwendet den für die native Ansicht generierten
Aufruf `wizard-ground`. Prüfe, dass gewöhnliche Besucher keine
privilegierten Daten erhalten, die freigegebenen Kacheln nur lose,
unbesessene Bodenobjekte zeigen und ungültige Positionen, veraltete
Revisionen und verworfene Vorschläge den Bereich unverändert lassen.
Der Magier erzeugt ein Stück aus einer vorhandenen Vorlage, versetzt
es und wechselt die Vorlage bei gleicher Stückidentität.
Administratives Löschen lässt Beute und Erfahrung unverändert.
Ein Serverneustart stellt das versetzte und geänderte Stück sowie beide
Originalbelege wieder her. Das gelöschte Stück bleibt entfernt.
Die veröffentlichten Map-Dateien behalten ihre ursprünglichen Bytes.
Erwartet werden `WIZARD_GROUND_P249_OK` und
`WIZARD_GROUND_P249_RESTART_OK`.

Für die native Abnahme öffne das [persönliche Kontofenster](OPERATIONS_de.md#persönliche-sicht-im-kontofenster-öffnen)
mit einem Magier und einem gewöhnlichen Konto. Öffne **Magier**,
verschiebe die Kachelansicht, wähle eine Kachel und untersuche ein
loses Stück. Vergleiche die normale Spielkamera vor und nach dem
Eingriff. Bereite eine Änderung vor und verwirf sie. Bereite sie
erneut vor, bestätige sie und rufe denselben Beleg ab. Entziehe die
Magierrolle und prüfe, dass das Fenster schließt. Wiederhole die Probe
in zwei Instanzen derselben Map und prüfe die getrennten Objektzustände.
Erfasse diese nativen Beobachtungen getrennt von der Paketprobe.

Die fokussierten Tests prüfen getrennt einen echten Feldkonflikt, gültige
Figurenpositionen ohne Zonen-Snapshot, öffentliche und private Ankunft mit
gespeicherten Toren und erlaubten Alternativzellen sowie eine nachträglich
unvereinbare Rücknahme. Bei neuen Tarifen bleiben der regulär gespeicherte
und der später atomar gebuchte Händlerbestand erhalten. Bei der NPC-Probe greifen erst 20 tatsächlich
fehlgeschlagene aktive Schritte und ein geschlossenes Tor verhindert eine
Korrektur. Der zusammengefasste Export enthält keine NPC-Kennung.

[JADV-241](SPECIFICATION_de.md#v2-servergrundlage) · [A-203](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P252 Last persönlicher Sicht messen

```sh
./mvnw -o -B -ntp clean package
scripts/check-personal-view-load
```

Die Probe startet den gepackten Kontoserver mit einer temporären lokalen
JSON-Welt. Zwei Clients mit dem erzeugten Vertrag verbinden sich ohne native
Fenster. Der Späher bestätigt eine Laufroute von 183 Zellen zwischen zwölf
expliziten Chunks zu 32 × 32 Zellen und tritt dreimal erneut ein. Die zweite
Figur bestätigt währenddessen kurze Wege und ruft eigene vollständige Frames ab.

Die Probe verifiziert bestätigte Bewegungen, autorisierte Frames, den
wiederhergestellten Standort und zwei getrennte Erkundungsdateien. Sie erfasst
bekannte Zellen, erfasste Chunks und Bytes je Profil, Erkundungsschreibzeit,
gleichzeitige und gespeicherte Figurenreferenzen, Antwortzeit und Antwortabstand
der zweiten Figur sowie CPU-Zeit des Servers. Die CPU-Messung umfasst Start und
Ende der JVM. Perzentile und Maxima in Millisekunden gelten für den jeweiligen
Lauf. Weitere Teilnehmerzahlen, andere Speicherprofile und die native Anzeige
sind eigene Prüfungen. Die Zeitlimits der Probe erkennen fehlenden Fortschritt.
Sie legen keine unterstützte Leistungsgrenze fest.

`PERSONAL_VIEW_LOAD_OK` bestätigt einen erfolgreichen Lauf. [P232](#p232-persönliche-sicht-und-neuabgleich-prüfen)
prüft Nachrichtenlücken und private Referenzen. Die Messdetails stehen im
[Handbuch für Entwickler](DEVELOPMENT_de.md#last-persönlicher-sicht-messen).


## P256 Spielobjekt-Persistenz und Lebenszyklus prüfen

Die Prüfung deckt JADV-247 und JADV-248 ab. Die Testfälle verwenden
synthetische Alt-Snapshots und isolierte Speicherverzeichnisse.

```sh
./mvnw -o -B -ntp -pl server -am test
python3 scripts/check-docs.py
```

Der Reaktor erzeugt die Ladefunktionen. Der Persistenzvertrag gleicht
die kompilierten Typen und die deklarierten Schlüssel mit den
unabhängigen Testdaten ab. Er prüft Werte nach Wiederherstellung und
erneutem Schreiben. Die Lebenszyklusprüfung erwartet strukturierte
Fehlergründe ohne veröffentlichten Eintrag, eine dauerhaft beendete
Instanz nach verlorener Antwort und Freigabe des Handles nach Rückkehr.
Dieser Lauf prüft den lokalen JVM-Server. Er ersetzt keine Desktop-
oder Cluster-Paketprobe.

## P257 Originalmodelle und Hofbaukasten prüfen

Prüfe JADV-249 mit [A-211](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)
vom Projektstamm mit Temurin 25.

```sh
./mvnw -o -B -ntp clean package
python3 scripts/check-rights.py client
```

Der Paketbau lädt in den Clienttests die Original-GLBs und prüft
alle Tierclips, Körper, die Originalrüstung sowie alle acht
Bodenbilder, acht Bauteile und sieben Siedlungsformen. Die Serverprobe
am eingebauten Mühlen-NPC erwartet die Art `rat` und prüft die
Zielrücknahme beim Wechsel zur Totlage. Die Hofprobe erwartet das
Türblatt, seinen bestätigten Zustand und die freigegebenen Bodenbilder.
Die Rechteprüfung vergleicht Quell- und Paketdateien anhand ihrer Prüfsummen.

<!-- manual: JADV-249 -->

Die native Sichtprüfung ergänzt die Pakettests. Öffne mit einem
Testkonto nacheinander Drachenwiese und Übungsplatz, beobachte die Ratte
bei der Mühle, prüfe die Originalrüstung am Körper und öffne das Nordtor
über den regulären Spielfluss. Die Modelle müssen erkennbar sein,
das Türblatt muss sich mit dem bestätigten Torzustand ändern und
bei einem Sichtentzug verschwinden.

## P258 Lokale Maven-Site prüfen

Führe in einem Checkout mit dem Projekt-JDK
`./mvnw -B -ntp -Pdocumentation test-compile site` aus. Öffne
`target/site/index.html` und folge den Modulverweisen. Erwartet werden
vier API-Verzeichnisse, eine Testreferenz für Server und Client sowie
Maven-Projektinformationen. Öffne `GameObject` samt Builder in der
Serverreferenz und `Greeting` in der Protokollreferenz. Suche nach
`ObjectManagement` und folge einem Verweis darauf von
`ManagedObjectReference`.

Das Profil erzeugt einen lokalen Dokumentationsbaum. Das Maven-Protokoll
zeigt die Kompilierung und die Dokumentationsberichte. Verwende den
regulären Build-Befehl, wenn du ein Anwendungspaket brauchst.
[JADV-250](SPECIFICATION_de.md#v2-servergrundlage)

---

[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Dokumentation](README_de.md)
