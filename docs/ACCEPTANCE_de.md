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
erste Szene verschwindet. Prüfe nach einer kontrollierten Unterbrechung
den automatischen Wiederaufnahmeversuch innerhalb der ursprünglichen
30 Sekunden. Vergleiche bei Erfolg die berechtigte Figur und die bestätigte
Position. [P261](#p261-konto-und-sitzungswiederaufnahme-am-desktop-prüfen)
prüft die automatische Wiederaufnahme. Die frühere P233-Fensterprobe
verwendete eine Schaltfläche für den manuellen Versuch.
Lege einen Fund an. Öffne **Ausrüstung** und prüfe den bestätigten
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

## P282 Erzeugte private Geometrie auf JSON erproben

Führe die Probe vom Projektstamm mit JDK 25 aus.

```sh
./mvnw -B -ntp -pl server -am \
  '-Dtest=RunServiceTest#generatedGeometryUsesExactActivationAndKeepsConfirmedReceipts' \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Der Test baut eine kleine Festung aus synthetischen Masken. Er nutzt die
regulären Bewegungs-, Tür- und Belohnungsdienste mit einem temporären
JSON-Snapshot-Verzeichnis. Prüfe getrennte Instanzen bei gleichem Startwert,
ungültige Platzierungs- und Wegfälle, Schreibfehler und verlorene
Bestätigungen. Eine neue JVM wendet die experimentelle Endentscheidung
ausdrücklich vor der Rückkehr der Figur an. Sie prüft die gespeicherte
Belohnung und führt die normalen Offline-Befehle für Installation und
Rollback aus. Eine gewöhnliche gespeicherte Instanz mit fehlender Map wird
weiterhin abgewiesen.

Mit `-Djadventure.probe.preview=/absolute/path/to/new-folder` lässt sich die
getestete Map in einen separaten temporären Weltordner exportieren. Öffne
nach dem üblichen Paketbau ihren geschützten Einstieg im bestehenden Client.

```sh
scripts/world-folder preview /absolute/path/to/new-folder map:fortress-probe arrive 8791
scripts/client-account 8791 --personal
```

Der Export dient zum Vergleich der Darstellung des erzeugten Terrains.
Produktive Generator-Definitionen, automatisches Laufende bei Prozessverlust
und Abbruch eines laufenden Aufbaus erfordern eigene Integrationsnachweise.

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

## P259 Serverseitig zugestellte persönliche Sichten prüfen

Baue im Projektverzeichnis mit dem vorgesehenen JDK die Pakete und
führe die isolierte Zwei-Konto-Probe aus.

```sh
./mvnw -o -B -ntp clean package
scripts/check-pushed-personal-view
```

Prüfe JADV-206, JADV-226 und JADV-227 mit A-213. Beide Clients handeln
das Merkmal vor der Anmeldung aus. Die stehende Figur erhält die Bewegung
der anderen Figur ohne Sichtabfrage. Das geschlossene Tor in der
Prüfkarte verdeckt die Figur dahinter. Eine verzögerte Bestätigung begrenzt
die Beobachtungen, während eine Aufnahme ihren zugeordneten Originalbeleg
liefert. Die Probe erkennt eine Basislücke, fordert eine gefilterte
Basis an und ignoriert eine fremde Freigabe. Eine neue Verbindung
mit dem bisherigen Merkmalspaar fragt einen Sichtstand ab.
Die Probe gibt außerdem den blockierten Sichtplatz frei und sendet einen
Bewegungsauftrag auf derselben Verbindung. Bis zur zugeordneten Antwort
dürfen höchstens zwei Beobachtungen eintreffen.

Erwartet wird `PERSONAL_PUSH_OK peers=2 passive=move+closed-gate-filter credit=bounded receipt=exact rebuild=filtered legacy=poll`.
Erwartet wird außerdem `PERSONAL_PUSH_READY_CREDIT_OK views_before_move_reply=N limit=2`
mit `N` zwischen null und zwei.
Für die native Prüfung verwende zwei getrennte Desktopprofile nach
[P233](#p233-den-nativen-kontoclient-prüfen). Lass eine Figur stehen und
bewege die andere durch ihr Sichtfeld. Der stehende Desktop aktualisiert
ohne Eingabe und verliert das Ziel, wenn das geschlossene Tor es
verdeckt. Speise mit dem isolierten Prüftreiber einmal eine ungültige
Beobachtungsbasis ein. Die alte Szene, Karte und Zielwahl verschwinden.
Die neue Basis berücksichtigt das geschlossene Tor. Unterbrich die
Verbindung der bewegten Figur wie in [P261](#p261-konto-und-sitzungswiederaufnahme-am-desktop-prüfen).
Ihr Fenster zeigt, wie viel Zeit für die Wiederaufnahme verbleibt, und
kehrt unter einem neuen Aufenthalt zur selben Figur und Zelle zurück.
Das andere Fenster behält seinen Aufenthalt und sein eigenes Inventar.

## P260 Den grafischen Welteditor prüfen

Baue Server und Client mit dem normalen Maven-Paketbefehl. Führe
`scripts/check-world-editor` aus. Erwartet werden `EDITOR_GRID_P260_OK`
und `EDITOR_GRID_ISOLATION_P260_OK`. Der reguläre Konto-Clienttransport
prüft den exportierten Einstieg `porch`, beide Wandplatzierungen, die
versetzte und gedrehte zweite Wand und die gemalte Kollisionsgrenze.
Eine Bewegung auf das gemalte Hindernis wird abgewiesen. Die Bewegung auf
die Zelle mit der dekorativen Wand wird angenommen. Die Probe prüft die
Dateiinhalte des Eingabeordners, des Exports und der aktiven Testdaten.

<!-- manual: JADV-239 -->

Öffne für die Fensterprobe die ursprüngliche Beispielwelt wie im
[Bedienkapitel](OPERATIONS_de.md#einen-weltentwurf-grafisch-bearbeiten).
Platziere auf `map:lantern-yard` je eine `straight-wall` bei (29, 3)
und (33, 3). Wähle die zweite Platzierung, drehe sie einmal und versetze
sie nach (32, 3). Entferne sie und nimm das Entfernen zurück.
Ziehe den undurchsichtigen Pinsel von (31, 5) nach (32, 5). Prüfe beide
bearbeiteten Zellen, die Chunkgrenze und die Ausrichtung des gewählten
Bauteils. Blende **Collision** aus und wieder ein. Sperre **Buildings**
und versuche eine weitere Wand zu platzieren. Die Ablehnung benennt
Feld und gesperrte Ebene. Nimm die Geländebearbeitung zurück und wiederhole
sie. Exportiere und öffne die Kopie erneut. Wähle `porch`, starte eine
Spielprobe und tritt mit dem regulären Desktop-Client ein. Prüfe beide
Wände, ihre Drehrichtung und die versperrte Grenze.
[JADV-239](SPECIFICATION_de.md#v2-servergrundlage)

## P264 Lokale Bewegungsszenarien wiederholen

Baue aus dem Projektstamm mit dem Projekt-JDK das Serverpaket.
Führe das Offline-Werkzeug je zweimal mit derselben Figur und demselben
Seed aus.

```sh
./mvnw -o -B -ntp -pl server -am package
scripts/world-folder movement
scripts/world-folder movement detour Mira 42
scripts/world-folder movement closing-gate Mira 42
```

Prüfe JADV-219 mit A-218. Beide Läufe beginnen am benannten Einstieg
`start`. Der Umweg weist das geschlossene Tor als Ziel ab, erreicht
die Zielzelle zu Fuß und bestätigt vor dem Anhalten einen Laufschritt.
Ein Tor, das auf einer laufenden Route schließt, hält die Figur davor an.
Nach dem Öffnen bleibt die Figur bis zum nächsten Bewegungsauftrag
stehen. Vergleiche bei der Wiederholung jeweils die identischen
Ausgaben. Ein unbekannter Fall scheitert vor dem Aufbau seiner
eigenen Welt. Der Kontodienst bietet die regulären Bewegungsaufträge.
Die Szenariosteuerung liegt beim Offline-Werkzeug.

## P263 Waffenübung und ranggebundene Schnellplätze prüfen

Führe die gezielten Prüfungen mit JDK 25 aus.

```sh
./mvnw -o -B -ntp -Dtest=CombatServiceTest,DesktopCombatStateTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Prüfe bei einer gespeicherten Figur mit angelegtem Schwert den Startwert 15,0.
Ein bestätigter wirksamer Schwerttreffer erhöht ihn auf 15,1. Die Faust bleibt
bei 15,0. Vollständig abgewehrte Treffer, konfigurierte Bosse und getrennte
Balancierproben bringen keine Übung. Ein Neustart mit denselben Snapshots
erhält den Rang und den Beleg der ursprünglichen Steigerung. Ein veralteter
Rang oder eine andere Spezialisierung mit gleichem Rang entwertet die alte
Bindung.

<!-- manual: JADV-232 -->

Öffne für die separate Fensterprobe den regulären Client nach
[P233](#p233-den-nativen-kontoclient-prüfen) und wähle **Status** und
**Werte**. Belege die bestätigte Waffe über **1 belegen**, wähle einen
berechtigten Gegner und drücke 1. Prüfe den Zehntelzuwachs und die erneute
Anzeige von **1 belegen**. Belege den neuen Rang und wechsle das angelegte
Stück. Die Taste 1 bleibt bis zur neuen Belegung unwirksam. Wiederhole die
Prüfung für die Klassentechnik mit **2 belegen** und bestätigtem Richtungswechsel.

[JADV-232, JADV-233, JADV-245](SPECIFICATION_de.md#v2-servergrundlage)

## P261 Konto und Sitzungswiederaufnahme am Desktop prüfen

Erstelle die Pakete mit dem regulären Maven-Paketbefehl. Führe die
isolierten Konto- und Desktopprüfungen aus.

```sh
scripts/check-local-accounts --desktop-session
scripts/check-personal-view-account --desktop
```

Erwartet werden `DESKTOP_SESSION_P261_OK offers=11 admin=name+race foreign-admission=denied`
und `DESKTOP_RECOVERY_P261_OK automatic=true cancel=sign-in ready-deadline=original reply-deadline=worker`.
Die Kontoprüfung hält alle elf Angebote gleichzeitig offen, weist das
nächste Angebot ab, bestätigt ein konkretes Angebot und prüft den
ursprünglichen Besitzbeleg nach Antwortverlust und Prozessneustart. Zwei
angemeldete Konten prüfen den Zugriff mit und ohne Administratorrolle.
Die Desktopprüfung prüft Serveradressfehler, Registrierung, freiwilligen
Passwortwechsel, Abmeldung und Abbruch. Zum Zeitpunkt der ursprünglichen
Frist schließt eine echte Verbindung READY ab. Eine andere Verbindung
kann das Ticket danach weiterhin einlösen. Der Versuch nach Fristablauf
hat daher keine Wiederaufnahmeanfrage gesendet.
Die Fristprobe verzögert außerdem die Darstellung. Eine vor Fristablauf
zugeordnete Antwort wird übernommen. Eine Antwort genau zum Fristende
wird abgewiesen.

<!-- manual: JADV-232 -->

Melde dich im [nativen Kontofenster](OPERATIONS_de.md#persönliche-sicht-im-kontofenster-öffnen)
auf einem isolierten lokalen Server an und betrete die Welt. Unterbrich
nur diese Spielverbindung. Prüfe während der gültigen Wiederaufnahmefrist
Versuch und Restzeit sowie anschließend die wiederhergestellte Figur und
„Sitzung wiederaufgenommen“. Wiederhole den Versuch nach einer bestätigten
Übernahme durch einen zweiten Client. Das erste Fenster zeigt kurz den
Versuch und danach die Fehlermeldung und eine funktionsfähige Anmeldung
am selben Server. Wähle während eines laufenden Versuchs **Abbrechen und
neu anmelden**, um sofort zur Anmeldung zurückzukehren. Prüfe JADV-226,
JADV-232 und JADV-246 mit A-215.

## P262 Grafische Definitionen und Balancing prüfen

Baue aus dem Projektstamm beide Pakete mit dem Projekt-JDK. Starte die
automatisierte Prüfung und den regulären Kontotransport.

```sh
./mvnw -o -B -ntp package
scripts/check-world-editor
```

Die Definitionstests prüfen Vererbung samt Herkunft und Zurücksetzen,
typisiertes Umbenennen mit Rücknahme, einen Quellkonflikt ohne Export,
die genauen Budgetsperren und die Kollision bei Treffer und Leiche.
Erwartet werden
`EDITOR_DEFINITION_ACCOUNT_P262_OK combat-action:warrior-strike` und
`EDITOR_DEFINITION_ISOLATION_P262_OK`. Klasse, Anfangsausrüstung und
bestätigte Technik stimmen zwischen wiederholter Probe mit festem Seed
und bestätigter Ausführung auf dem separaten regulären Kontoserver
für dieselbe geprüfte Kopie überein. Der Kontoserver verwendet seine
reguläre Uhr und temporäre Konten und Spielstände. Die Quelle und die
exportierte Kopie behalten ihre Bytes.
[JADV-239](SPECIFICATION_de.md#funktionale-spezifikation) · [A-216](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

<!-- manual: JADV-239 -->

Öffne das Beispiel in einer angemeldeten Sitzung unter macOS arm64.

```sh
scripts/world-folder graphical server/src/test/resources/editor-world
```

Öffne **Definitions and balancing…**, dann **item:custom-blade** und
**item:practice-blade**. Setze **name** beim abgeleiteten Gegenstand zurück.
Prüfe den wirksamen Namen und die Herkunft. Benenne die Elternvorlage um
und verwende Rücknahme und Wiederholung bei zwei offenen Reitern.
Wähle **npc:fox**, ergänze **species** mit `"wolf"` und öffne **Balance and
preview…**. Sperre **behavior** und **attackSpeed**, erhöhe **health** von
20 auf 21 und übernimm die geprüften 100 Punkte. Sperre die übrigen
verfügbaren Achsen und versuche einen anderen Lebenswert. Prüfe die
Meldung zu den Grenzen und lade die geprüfte Verteilung erneut. Führe
die isolierte Probe mit **lookout**, Klasse **WARRIOR**, **class-starter**,
Stufe 1 und Seed 770 aus. Wähle **HIT** bei 50 % im nativen Tierfenster.
Prüfe Bodenlinie, Zellenbegrenzung und Treffermarker. **DEAD** zeigt
eine freie Zelle. **FLYING** meldet für den Wolf eine ungültige Phase.
Exportiere in einen unbenutzten Ordner, öffne die Kopie und prüfe sie
in der regulären Kontoprobe.
[JADV-239](SPECIFICATION_de.md#funktionale-spezifikation)

## P266 Felder, Lebensraub und Auraquellen prüfen

Führe die gezielten Prüfungen am Projektstamm mit JDK 25 aus.

```sh
./mvnw -o -B -ntp -Dtest=CombatEffectsTest,CombatServiceTest,CareerServiceTest,AttributeContractTest,NativeDesktopTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Löse ein Frostfeld am ursprünglichen Ziel aus. Bewege dieses Ziel aus dem
Zentrum und öffne das Tor. Prüfe, dass der nächste Puls weiterhin den
ursprünglichen Bereich und die neu freie Linie erreicht. Der geschützte NPC
behält seine Lebenspunkte. Das Feld endet bei einer verdeckten Linie zum
ursprünglichen Ziel oder wenn dieses Siedlungsschutz betritt. Das Heilfeld
meldet bei gemeinsamem Puls mit einer Aura nur die Heilung des Feldauftrags.
Zielentzug und Abbruch beenden spätere Pulse vor der Zahlung. Ein geschütztes Ziel leitet einen Teil des
Lebensraubs zum Beschützer um und reflektiert Schaden. Vergleiche wirklichen
Lebensverlust, Absorption, wirksame Heilung und Überleben der Magierin im
selben Schritt. Reise danach mit zwei getrennten Quellen desselben Priesters,
starte den Server neu und lege den ursprünglichen Stab vor dem nächsten
tragbaren Aurapuls ab.

[CareerServiceTest](../server/src/test/java/de/jadventure/application/world/CareerServiceTest.java)
prüft die private Wire-Sicht, und
[NativeDesktopTest](../client/src/test/java/de/jadventure/client/NativeDesktopTest.java)
prüft die getrennte Anzeige und den Ablauf ihrer Reihen.

[JADV-225, JADV-227, JADV-245](SPECIFICATION_de.md#v2-servergrundlage)

## P267 Sammelstellen und Schmiedeserien prüfen

Baue aus dem Projektstamm beide Pakete mit dem Projekt-JDK. Starte die
isolierte Werkstattprobe.

```sh
./mvnw -o -B -ntp package
scripts/check-craft-account --series
```

Der [CraftServiceTest](../server/src/test/java/de/jadventure/application/world/CraftServiceTest.java)
lässt zwei Figuren um die letzte Einheit sammeln, unterbricht die
Bestätigungsantwort des Gewinners und prüft Originalbeleg, Verschleiß,
Material und Lernen nach Neustart. Weitere Fälle weisen verlorenen
Kontakt, reserviertes Werkzeug und gesunkene Tragfähigkeit ab. Die
Schmiedeprobe prüft frühe Anfragen, einen veralteten Abbruch, eine gültige
Wiederholung, Mindeststand und Lernobergrenze sowie neues Material je Einheit.

Der Pakettest verwendet den generierten Kontovertrag über
IPv4-Loopback mit Wegwerf-Snapshots. Erwartet werden
`CRAFT_SERIES_P267_OK` und `CRAFT_SERIES_RESTART_P267_OK`.
Die erschöpfte Sammelstelle und beide Originalbelege bleiben nach dem
Prozessneustart verfügbar. Geprüft wird das paketierte Kontoprotokoll.
[JADV-237](SPECIFICATION_de.md#funktionale-spezifikation) · [A-221](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P265 Fraktionsbedingungen, Preise und Ausgleich prüfen

Führe die gezielten Prüfungen am V2-Projektstamm mit dem vorgesehenen JDK aus.

```sh
./mvnw -o -B -ntp -Dtest=TradeServiceTest,QuestServiceTest,FactionReportsTest,AttributeContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Prüfe JADV-231 und JADV-236 mit A-219. Ein Markt hat einen gewöhnlichen
Preis, eine kostenlose Mitgliederkategorie und einen vorrangigen Ausschluss
ab einem höheren Rang. Geänderte persönliche Daten entwerten einen offenen
Warenkorb. Ein widersprüchlicher Gleichstand scheitert beim Laden.
Gesperrte Ware und eine zu große Gesamtsumme liefern getrennte Fehler.
Zwei Figuren sehen unterschiedliche Dialogoptionen. Ein Wechsel des
weiterhin zulässigen Mitgliedsrangs entwertet das frühere Angebot.

Zwei wirksame Treffer in derselben Begegnung erzeugen bei einem geschützten NPC genau einen
Vorfall für den erkannten Verursacher. Die zweite Figur erhält keine Meldung.
Buche den Ausgleich für einen von zwei Vorfällen. Nach verlorener Bestätigung
und Neustart bleiben Originalauftrag und Abbuchung erhalten. Der andere
Vorfall und der dauerhafte Rufverlust bestehen fort. Prüfe Meldung und Beleg
über die generierten Marktnachrichten. Jede Zahlung beendet ihren eigenen
ursprünglichen Haftbefehl.

Führe `scripts/check-reference-world` am frisch gebauten Paket aus. Die
bestätigte Abgabe in Erlenbrunn vergibt über das normale Konto Mitgliedsrang
eins. Dieselbe Figur erhält das genaue Übungsschild zum Mitgliederpreis.
Der gespeicherte Originalbeleg bleibt nach Neustart erhalten.

## P269 Authentifizierte Knotensteuerung prüfen

Erzeuge das normale Paket mit JDK 25 und starte die Wegwerfprobe.
Auf dem Rechner stehen PostgreSQL und das Keytool des gewählten JDK bereit.

```sh
./mvnw -o -B -ntp package
scripts/check-node-control
```

Erwartet werden `NODE_CONTROL_P269_BOOKING_OK valid-peers same-receipt unlisted-denied lost-original-session`
und `NODE_CONTROL_P269_OK mutual-tls original-reservation fenced-source independent-play`.
Zwei gepackte Kontoprozesse verwenden getrennte private Listener.
Prüfe beide Knotenidentitäten und Zuordnungsrevisionen. Ein nicht gelistetes
Zertifikat und eine veraltete Anfrage hinterlassen keinen Platzbeleg.
Der autorisierte Originalauftrag und zwei Wiederholungen liefern
denselben Beleg und Platz. Die Probe beendet genau die ursprüngliche
PostgreSQL-Sitzung des Quellknotens. Sein Listener zeigt die alte
Zuordnung als nicht bereit. Der Zielknoten lehnt sie ab und erlaubt
unabhängiges Spiel und die bereits bezahlte Ankunft. Die Wegwerfpasswörter
für Datenbank, Startkonto und Schlüsselspeicher fehlen in beiden
Serverprotokollen.

[JADV-226, JADV-242, JADV-243](SPECIFICATION_de.md#v2-servergrundlage)

## P268 Portable Desktop-Pakete prüfen

Erstelle die regulären Maven-Pakete. Führe anschließend den Paketbau für
jedes Ziel aus.

```sh
./mvnw -o -B -ntp clean package
scripts/build-desktop-image --target macos-arm64
scripts/build-desktop-image --target linux-x64
scripts/build-desktop-image --target windows-x64
```

Vergleiche die SHA-256-Prüfsumme des Archivs mit der Begleitdatei. Entpacke
jedes Paket auf seiner Plattform in einem Pfad mit Leerzeichen. Führe
`scripts/build-desktop-image --verify IMAGE` im Quellbaum aus. Erwartet
wird `DESKTOP_IMAGE_OK` mit Plattform und Laufzeit. Führe im Quellbaum
`python3 scripts/probes/DesktopImageCheck.py IMAGE` aus. Erwartet wird
`P268_IMAGE_COMPLETENESS_OK omitted=7`. Die Probe entfernt erforderliche
Dateien aus einer Wegwerfkopie, berechnet ihr Manifest neu und prüft, dass
die Prüfung jeden unvollständigen Bestand abweist. Führe aus dem Paket
`jadventure --version` oder `jadventure.cmd --version` mit einem Suchpfad
ohne Java aus. Der ausgegebene Laufzeitpfad gehört zum Paket.

<!-- manual: JADV-224 JADV-232 -->

Starte `--meadow` aus dem Paket und prüfe die beiden temporären Profile
in getrennten Fenstern. Schließe die Fenster nacheinander. Führe im
Quellbaum `scripts/check-local-meadow --image IMAGE` aus, um P230 über
Starter, Java und Server des Pakets zu wiederholen. Die Windows-Probe
weist die Einschränkung beim signalbasierten Herunterfahren gesondert aus.
Starte `--account PORT PROFILE` mit einem isolierten Kontoserver und
prüfe die passenden Schritte von [P232](#p232-persönliche-sicht-und-neuabgleich-prüfen)
und [P233](#p233-den-nativen-kontoclient-prüfen). `--check` führt die
Vorschau mit SDL und OpenGL als separate Fensterprobe aus.

Entferne für Linux `DISPLAY`, `WAYLAND_DISPLAY` und `SDL_VIDEODRIVER`,
bevor du `--check` startest. Erwartet werden Fehlerstatus `2` und eine
Meldung zu X11 oder Wayland. Wiederhole die Probe mit erreichbarer Anzeige.
Halte Plattform und Grafik-Backend je Lauf fest. Bei einer fehlenden
Grafikumgebung dokumentiere den versuchten Schritt und seine Meldung.
Der private Windows-Server-2022-Runner verwendete Microsoft Hyper-V Video
und stellte kein OpenGL 3.2 Core bereit. Die beiden Windows-Fenster und
die Kontodarstellung erfordern einen grafikfähigen Rechner. Paket und
beigefügte Laufzeit wurden auf diesem Runner geprüft.
Prüfe JADV-224, JADV-232 und JADV-242 mit A-222.

## P272 Einen bestätigten lokalen Übergang prüfen

Baue die regulären Pakete mit JDK 25. Prüfe den vorhandenen kostenlosen
Übergang und die isolierte bezahlte Variante über den üblichen generierten
Kontovertrag.

```sh
./mvnw -o -B -ntp clean package
scripts/check-local-accounts --travel
scripts/check-local-accounts --paid-travel
```

Erwarte `LOCAL_PASSAGE_P272_OK fare=4 original-receipt=retained response-loss=recovered`
und `LOCAL_PASSAGE_RESTART_P272_OK original-fare=4 original-arrival=confirmed`.
Die bezahlte Variante bereitet eine temporäre Geldbörse vor, erreicht den
Ausgang und bestätigt die genaue Vorschau. Der Client schließt die Verbindung,
bevor er die Antwort verarbeitet. Nach Wiederaufnahme und Serverneustart
sind ursprünglicher Preis und Ankunft im Beleg lesbar.

[TravelServiceTest](../server/src/test/java/de/jadventure/application/world/TravelServiceTest.java)
prüft geforderte Gruppe und Fraktionsrang, den benannten Ausweicheinstieg,
die Kapazität eines neu geladenen Bereichs, eine ersetzte Vorschaukennung, die abgelaufene Vorschau und die
verlorene Antwort einer erfolgreich gespeicherten Zahlung. P240 und P251
decken die vorhandenen kostenlosen und knotenübergreifenden Reisen ab.

## P270 Aufwertungen und Ausrüstungsvergleich prüfen

```sh
. ./.mvn/temurin.sh
./mvnw -o -B -ntp package
scripts/check-craft-account --equipment
```

Die Paketprobe meldet `EQUIPMENT_P270_OK` und `EQUIPMENT_RESTART_P270_OK`.
Sie schmiedet über den normalen Kontoweg, prüft ruhende Zusätze, setzt
zwei konkrete Steine nacheinander ein und verlangt eine neue Vorschau.
Nach dem Serverneustart gelten ein neuer Faktor und eine interpolierte
Kostenkurve. Stück, Stein, Qualitätsstufe, Budget und ursprüngliche
Buchung bleiben erhalten.

`WorldPublicationTest` lehnt eine fehlende Bewertungsregel vor der
Freigabe ab. `CraftServiceTest` vergleicht freie und belegte Ringplätze und
den Wechsel zwischen beiden Händen und einem Zweihänder. `TradeServiceTest`
prüft privaten Rückkauf zum ursprünglichen Preis mit beiden Stück-IDs.
Fraktionsausschlüsse und offene Vorfälle sperren auch den Vergleich.
`QuestServiceTest` prüft Rang und genauen Ausrüstungslohn aus derselben
Abgabe mit Wiederholung nach verlorener Antwort und Neustart.

[JADV-237](SPECIFICATION_de.md#v2-servergrundlage) · [A-224](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P271 Private Durchläufe im Verbund prüfen

Starte die gezielte Probe mit dem gebauten Paket.

```sh
scripts/check-cluster-runs
```

Die Probe verwendet zwei gepackte Kontoknoten, einen temporären
PostgreSQL-Verbund und eigene TLS-Identitäten. Der Ostknoten hat vier freie
Instanzplätze, der Westknoten einen. Zwei Kontoverbindungen senden den
Eintritt derselben Gruppe. Bei ausstehender Zuteilung bleibt der bisherige
Besuch gültig. Beide Anfragen wählen dieselbe Ostinstanz und verwenden eine
Gruppenreservierung. Zwei Plätze werden verbraucht, der dritte läuft nach
PostgreSQL-Zeit ab. Ein unbeteiligtes Profil kann nicht eintreten.

Die Probe bestätigt per regulärem Kampf eine definierte Etappe und beobachtet
das geöffnete gemeinsame Tor. Eine Neuzuordnung auf demselben laufenden
Knoten sperrt den noch verbundenen Altbesuch. Ein neuer Besuch übernimmt
die gespeicherte Etappe und das Tor. Die Probe beendet anschließend die
ursprüngliche Datenbanksitzung,
prüft die gesperrten alten Aktionen und bestätigt die Erreichbarkeit der
öffentlichen Quellzone. Danach weist ein Betreiber die gespeicherte Instanz
dem Westknoten zu. Die ursprüngliche Figur meldet sich dort an und sieht
dieselbe Etappe, Torstellung und Instanz-ID. Erwartet werden
`CLUSTER_RUN_P271_BOOKING_OK` und `CLUSTER_RUN_P271_OK`.
Eine getrennte Probe hält den eigenen Zielprozess kurz an, reserviert zwei
unabhängige Starts und macht nur die erste gespeicherte Instanz unlesbar.
Der zweite Start wird trotzdem bereit. Nach Neuzuordnung bei laufendem altem
Prozess bestätigt ein anderer dort geladener Lauf fristgerecht seinen
Endmarker. Erwartet wird `CLUSTER_RUN_P271_ISOLATION_OK`.
Prüfe JADV-213, JADV-234, JADV-235 und JADV-243 mit A-225.

## P274 Autorisierte NPC-Jagdprofile prüfen

Erstelle das Projekt und führe die paketierten Autorenbefehle vom
Projektverzeichnis aus.

```sh
./mvnw -o -B -ntp clean package
scripts/world-folder validate server/src/test/resources/npc-hunt-world
scripts/world-folder balance server/src/test/resources/npc-hunt-world server/src/test/resources/npc-hunt-world
scripts/world-folder fight server/src/test/resources/npc-hunt-world map:hunt-yard watch leader 4 23 1 bare WARRIOR
```

Der Budgetbericht zeigt die Referenz und die wirksamen Werte für die Stufen
2 bis 6. Für den geprüften Wolf kostet das Verhalten 9 Punkte. Führe die
Kampfprobe zweimal aus und vergleiche die Berichte bytegenau. Sie nutzt das
registrierte Verhalten und den regulären Kampfdienst mit einem festen
Startwert für die Platzierung. Setze in einer Wegwerfkopie `helpers` für
den Alpha auf `3`. Die Prüfung lehnt `behavior.parameters.hunt.helpers` ab.
Setze in derselben Kopie nach Rücknahme dieser Änderung `callRadius` auf
`8`. Das Budget lehnt die zusätzlichen Kosten ab, wenn sie die
Verhaltenszuteilung überschreiten. Der Wert `90` oder ein zu großer
Ganzzahlwert in `balance.health` benennt `balance.health` vor der Prüfung
der Budgetsummen.

`NpcWorldTest` prüft dieselbe Anwendungssimulation mit zwei Instanzen.
Ein sichtbares berechtigtes Ziel erlaubt einen begrenzten Ruf. Gelände und
Schutz schließen die anderen Ziele aus. Der heimkehrende NPC wartet auf
den geprüften Takt und ein freies Heimatfeld. Im wieder geöffneten Bereich
bleiben seine UUID, Stufe, wirksamen Werte und die Heilfrist erhalten. Die
Probe prüft vor und am Ablauf. Ein zweites Öffnen erhält die ursprüngliche
Ruhefrist und verarbeitet ihren Ablauf. Die andere Instanz behält ihr
eigenes Leben, ihre Stufe und ihren Fortschritt.

[JADV-228, JADV-239, JADV-245](SPECIFICATION_de.md#v2-servergrundlage) · [A-228](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P273 Richtungsfähigkeiten und Übungsziele prüfen

[JADV-225, JADV-233, JADV-239 und JADV-245](SPECIFICATION_de.md#v2-servergrundlage)

Starte die gezielten Trainer- und Kampftests im Projektverzeichnis.

```sh
./mvnw -o -B -ntp -pl server -am   -Dtest=CareerServiceTest,CombatServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Alle fünfzehn Prüfungen bestätigen eigene private Ziele. Sie weisen veraltete
und verfrühte Antworten sowie einen abgelaufenen Übungszauber ab. In der
Verteidigerübung folgen auf zwei Zielbindungen zehn Schutzschritte im
Sekundentakt. Besitz, Erfahrung und Vorräte bleiben beim Abschluss erhalten.
Ein Richtungswechsel setzt den erlernten Weg voraus. Der generierte
Übungshinweis enthält Schritt, Ziel, Phase und Zeitfenster.

Prüfe getrennte Schulsperren, beide Originalwaffen beim Doppelschlag und
Tarnung für unterschiedlich weit entfernte Beobachter. Der Heilkreis prüft
bei jedem Impuls die aktuelle Gruppe. Das Opfer lässt an der erlaubten
Untergrenze einen Lebenspunkt. Der Kampfrückruf verbraucht sein Angebot für
genau einen bestätigten Tod an der geprüften Zelle.

Führe `scripts/check-world-editor` mit dem frischen Paket aus. Erwarte
`EDITOR_P247_OK` für alle fünf Klassen mit demselben Gegner, Stufe,
Ausrüstungswahl und Zufallsfolge. Der Bericht hält Dauer, Restleben, Schaden,
verhinderten Schaden und tatsächlich bezahlte Vorräte mit Mittelwert und
Spannweite fest.

## P275 Handel, Werkstatt und Reisen im Desktop prüfen

```sh
. ./.mvn/temurin.sh
./mvnw -o -B -ntp package
scripts/check-desktop-transactions
scripts/check-desktop-transactions --push
```

Die Probe öffnet zwei getrennte native Eingabe-Controller mit echtem
Kontoserver und einem Offscreen-Renderer. Sie verwirft die alte gemeinsame
Tauschrevision, bestätigt die erneuerte Revision und prüft beide genauen
Besitzstücke. Sie führt Kauf, Verkauf und Rückkauf aus, bricht eine
Werkstatteinheit ab, schmiedet eine zweite und bestätigt eine bezahlte
Reise in den wirklichen Zielbesuch. Ein fremder Beleg bleibt verborgen.
`DesktopTransactionsTest` prüft zusätzlich die Eingabesperre bei einer
ausstehenden Reise, endgültige und erstattete Belege ohne aktiven Besuch
und die Rücknahme einer Vorschau ohne gültigen Kontakt. Zwei getrennte
Cocoa-Fenster nahmen synthetische SDL-Eingaben an und zeichneten die
geprüfte Markt- und Werkstattvorschau auf der GPU.

`DESKTOP_TRANSACTIONS_P275_OK`

## P277 Geschütztes lokales PostgreSQL-Profil prüfen

Baue das lokale Paket und nutze eine laufende Docker-Compose-Umgebung.

```sh
./mvnw -o -B -ntp clean package
scripts/check-local-tls
```

Das temporäre Compose-Projekt lässt beide Ports geschlossen, wenn die
Datenbankrolle oder der Weltordner abgewiesen wird. Korrigiere die Eingabe
und starte dasselbe Projekt. Die HTTPS-Verwaltung verwendet sichere Cookies
und lehnt eine unverschlüsselte Herkunft ab. Der gepackte Java-Client
öffnet die ausgewählte WSS-Verbindung und weist falschen Hostnamen und
unbekanntes Serverzertifikat vor der Anmeldung ab. Zusätzliche
Quarkus-Konfigurationsquellen aus der Aufrufumgebung und dem
Aufrufverzeichnis dürfen dabei den unverschlüsselten Zugang nicht öffnen. Erwarte `LOCAL_TLS_P277_CONFIGURATION_OK`.

Ersetze den Datenbankcontainer mit demselben Volume. Prüfe dieselbe Figur,
ihren ursprünglichen Besitzbeleg und die bestätigte Ankunft. Stelle die
Daten in einer getrennten leeren Datenbank wieder her und prüfe dieselbe
Inhaltskennung, Besitz und Reise. Ein abweichender Snapshot mit identischer
Inhaltskennung muss vor dem Öffnen des Zugangs scheitern. Erwarte `LOCAL_TLS_P277_ADMIN_HTTPS_OK`,
zweimal `LOCAL_TLS_P277_REJECTED` und `LOCAL_TLS_P277_OK`.

Prüfe JADV-226, JADV-232 und JADV-242 mit A-231.

## P276 Wartung und Wiederanlauf im Verbund prüfen

Starte `scripts/check-cluster-maintenance` nach dem Paketbau mit den
PostgreSQL-Werkzeugen in `PATH`. Das Skript startet zwei gepackte Knoten und
Kontoclients mit eigener temporärer Datenbank, TLS-Identitäten und Testkonten.

Zwei Kontoclients konkurrieren um dasselbe Händlerstück. Die Probe behält
den Beleg des Käufers und lässt eine bezahlte Reise offen. Beide Clients
sehen Ankündigung und Beginn der Wartung. Die Probe versucht eine neue
benannte bezahlte Abfahrt, einen Kauf und eine Ausgleichszahlung. Die
ursprünglichen Belege für Handel und Ausgleich bleiben abrufbar. Die Sicherung scheitert
bei laufenden Knotensitzungen oder offener Reise. Nach Wechsel der
Zielzuständigkeit sowie Stopp und Neustart beider Knoten wird die ursprüngliche
Reise abgewickelt. Besitz des Stücks und Kontostand bleiben erhalten. Der
Folgeauftrag wirkt genau einmal. Eine Rücksicherung in eine leere Datenbank
bewahrt Inhaltskennung, ursprüngliche Belege und Besitz der Figuren.

Die Probe exportiert ein gestopptes unbesetztes Gebiet mit gespeichertem
offenen Tor. Ein abweichender Weltstand bewahrt die Quelle für eine korrekte
Übergabe. Das richtige Ziel erhält eine höhere Zuordnungsrevision und sieht
das offene Tor im normalen Kontobetrieb. Die versiegelte Quelle lässt sich
weder neu zuordnen noch starten. Ein wiederholter Import liefert den
ursprünglichen Beleg, ohne die aktive Zielrevision zu ändern.

Erwarte `CLUSTER_MAINTENANCE_P276_RESTORE_OK` und `CLUSTER_MAINTENANCE_P276_OK`.
Prüfe JADV-230, JADV-231, JADV-242 und JADV-243 mit A-230.

## P278 Bossbegegnungen prüfen

Führe die Durchlaufproben und die Prüfung gespeicherter Attribute vom
Projektverzeichnis aus.

```sh
./mvnw -o -B -ntp -pl server -am   -Dtest=RunServiceTest,AttributeContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Ein Stabangriff eröffnet die offene, lokale und instanzweit gesperrte
Variante jeweils erst mit dem bestätigten Treffer. Die Instanzsperre
weist einen neuen Teilnehmer ab und lässt die ursprüngliche Figur
wieder eintreten. Die lokale Variante schließt nur ihre eigene Tür und
wartet, solange ein loses Stück auf dem Türfeld liegt.
Zwei Beschwörungsplätze behalten verschiedene UUIDs, ihr Erscheinen
nach Bestätigung des Vorgängers und dieselbe Identität über einen Neustart.
Prüfe am Ablauf der gespeicherten Ruhefrist mit einer lebenden Figur
außerhalb des Kampfbereichs die Heimkehr des ursprünglichen
Bosses, die Wiederverwendung zuvor beschworener Körper im neuen Versuch
oder den Austausch des genau betroffenen Bosses. Der unabhängige Helfer
bleibt in allen drei Varianten erhalten. Ein gültiger Kampfrückruf am
Körper hält die Rücksetzung auf, auch wenn der gewöhnliche Start außerhalb
liegt. Endet die Gruppenzugehörigkeit, wird der Rückruf ungültig und die
Ruhefrist beginnt erneut.

Baue für die paketierte Kontoprobe mit `./mvnw -o -B -ntp clean package`
und starte `scripts/check-private-run-account boss`. Der reguläre Angriff
schließt die gemeinsame Tür. Beide Beschwörungen erscheinen in Reihenfolge.
Der neu gestartete Server stellt denselben Versuch und die unabhängigen
Körper wieder her. Erwartet werden `BOSS_ACCOUNT_P278_STARTED`,
`BOSS_ACCOUNT_P278_RESTORED` und `BOSS_ACCOUNT_P278_OK`.

Weise den ersten Schreibvorgang vor der Buchung ab. Der nächste Schritt
verwendet den ursprünglichen Trefferzeitpunkt und bestätigt den genauen
Treffer ohne weiteren Schaden.

Ein besiegter beschworener Körper erzeugt keine eigene Siegbelohnung. Nach
der verlorenen Siegbestätigung und einem Neustart erscheinen der erste
Originalbeleg, die bestätigte Etappe und der begrenzte Bonus einmal.

[JADV-228, JADV-229, JADV-235](SPECIFICATION_de.md#v2-servergrundlage) · [A-232](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P279 Teilabgaben und beide Wiesenkontakte prüfen

Baue das lokale Paket mit `./mvnw -o -B -ntp clean package` und starte
`scripts/check-reference-world`. Betritt die gemeinsame Wiese mit zwei
Konten. Hole je einen Originalbrief, melde beide beim Schmied und gewinne
die passende Begegnung an der Mühle. Sammle das jeweilige Originalstück
ein. Die erste Figur gibt beim Schmied ab und erhält dort den Dorflohn.
Die zweite Figur wählt den Bauern. Beide sehen nur ihren eigenen Beleg.
Melde nach Neustart beide Konten erneut an und vergleiche die
Auszahlungsbelege samt ursprünglichem Kontakt. Erwarte
`REFERENCE_DELIVERY_P279_OK` und `REFERENCE_WORLD_RESTART_OK`.

`QuestServiceTest` prüft die Quote über zwei Stücke einschließlich
eingelagertem Original, späte wirksame Teilnahme ohne gewöhnliche Beute,
die exklusive Frist und einen zuvor angenommenen Definitionsstand.
Prüfe JADV-227, JADV-236 und JADV-238 mit A-233.

## P280 Gewichtete persönliche Beute und Abholung prüfen

```sh
./mvnw -o -B -ntp -pl server -am   -Dtest=NpcLootTest,RewardServiceTest,AttributeContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Prüfe ausdrückliche Nullgewichte, den Leeranteil und die Abweisung einer
unvollständigen Tabelle. Jede gewählte Qualitätsstufe liefert nur eine
klassenpassende gewichtete Variante. Eine persönliche Mindestqualität
kann optionale Ausrüstung ablehnen. Nur der erste Kreis erhält den
begrenzten Verzichtsbonus. Das gewöhnliche Fenster endet nach relativem
Schritt 19. Beim offenen Drachen kann sich ein wirksamer späterer Kreis
qualifizieren. Ein berechtigtes nahes Gruppenmitglied kann teilnehmen.
Endgültig gelöschte Figuren werden vor der Auszahlung ausgeschlossen.

Ein später reiner Questzeuge erhält das dauerhaft verfügbare
Originalstück und schließt damit die angenommene Quest ab. Ein
gewöhnlicher Anspruch läuft nach sieben Tagen ab. Verlorene Sieg- und
Abholantworten erhalten die genauen Stücke, Kupfer und Erfahrung über
einen Neustart. Die erste Abholung liefert zehn Stücke und erhält den
Resthinweis. Nach der nächsten erfolgreichen Abholung ohne Rest entfällt
der Hinweis. Ein fremder Beleg bleibt unverfügbar. Bei voller Geldbörse
werden beide Erfahrungsanteile und das übrige Kupfer für die andere
berechtigte Figur gebucht.

[JADV-229, JADV-236](SPECIFICATION_de.md#v2-servergrundlage) · [A-234](ASSUMPTIONS_de.md#festlegungen-der-umsetzung)

## P281 Desktop-Klasse, Ausbildung und persönliche Beute prüfen

Führe die nativen Werkzeuge aus dem gebauten Projektverzeichnis mit dem
gepackten Server und beiden Sichtprofilen aus.

```sh
. ./.mvn/temurin.sh
./mvnw -o -B -ntp package
scripts/check-desktop-progression
scripts/check-desktop-progression --push
```

Die Testfigur ohne Klasse erhält Erfahrung für Stufe zehn. Der native Client
mit Offscreen-Renderer öffnet **Klasse** über **Ansicht** und liest den
Zauberstab und die Magier-Richtungen vor der Bestätigung. Prüfe den genau
angelegten Zauberstab, Stufe zehn, den ausgegebenen Attributpunkt und die
Ankündigung des Arkanzaubers vor seiner erlaubten Unterbrechung. Ausbildung und
Aktivierung sind getrennt. Erwartet wird `DESKTOP_PROGRESSION_P281_CAREER_OK`.

`DesktopCareerTest` prüft, dass alte Punkteversionen oder unlesbare Antworten
die alte Vorschau schließen und die Aktionsfreigaben sperren. Ein lesbarer
Stand und eine neuere persönliche Kampfsicht geben die Aktionen frei.

Im zweiten Teil öffnet die Probe **Beute** beim Besitzer und bei einer
unabhängigen Figur. Prüfe elf vorgebuchte genaue Ansprüche, 37 Kupfer und
4.500 EP. Die Probe bucht die ersten zehn Stücke, hält die bestätigte Antwort
vor dem Desktop-Modell zurück, unterbricht das Socket und wiederholt den gleichen Auftrag nach der Wiederaufnahme. Der
Originalbeleg enthält dieselben zehn UUIDs und seinen Resthinweis. Die nächste
Liste behält den Hinweis, solange der letzte Anspruch offen ist. Hole genau
diesen mit einem neuen Auftrag ab und prüfe, dass der Resthinweis erlischt. Das
andere Profil sieht weder die ursprünglichen Ansprüche noch den Originalbeleg.
Erwartet wird `DESKTOP_PROGRESSION_P281_LOOT_OK`. `DesktopLootTest` prüft
fehlende Belege, die Wiederholung und den bestätigten Wechsel des Resthinweises.

---

[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Dokumentation](README_de.md)
