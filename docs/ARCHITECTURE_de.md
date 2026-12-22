[![UK](images/uk.png) English](ARCHITECTURE.md) · [![DE](images/de.png) Deutsch](ARCHITECTURE_de.md) · [Übersicht](README_de.md)

# Architektur und Protokoll

Diese Referenz verfolgt einen Klick und beschreibt den Vertrag für einen kompatiblen Client. Die [Regeln](SPECIFICATION_de.md) legen das Spielverhalten fest. [Annahmen](ASSUMPTIONS_de.md) erklären die lokalen Grenzen.

## Inhalt

1. [Prozesse und Zuständigkeit](#prozesse-und-zuständigkeit)
2. [Verbindungsablauf](#verbindungsablauf)
3. [Clientbefehle](#clientbefehle)
4. [Servernachrichten](#servernachrichten)
5. [Vom Klick zum Besitz](#vom-klick-zum-besitz)
6. [Speicherformat](#speicherformat)
7. [Ausbau](#ausbau)

## Prozesse und Zuständigkeit

```text
Robin  JavaFX → Link ── WS /play/Robin ─┐
                                        ├─ Quarkus JVM · Hub → Zone → SaveStore → drachenwiese.json
Mira   JavaFX → Link ── WS /play/Mira ──┘                       ├─ Player → Navigation
                                                              └─ Hatchling → Body
```

Beide Verbindungen sind bidirektional. Nur [Hub](../server/src/main/java/org/jadv/server/Hub.java) nimmt Verbindungen an. Er bindet ein Profil an eine Verbindungs-ID, prüft Eingaben und ruft [Zone](../world/src/main/java/de/jadventure/world/Zone.java) direkt in derselben JVM auf. Ein Spielzug braucht kein Gateway, keine Registry, kein gRPC, keine Datenbank und keine zusätzliche HTTP-Anfrage. Die beiden Desktop-Prozesse teilen keinen Speicher. Das gemeinsame Protokoll-JAR liefert Standardgelände, Gegenstandsregeln und Datensätze an beide Seiten.

Der Hub synchronisiert Eintritt, Eingabe, Austritt, Takt und Abschalten. Ein einzelner Zeitgeber fordert alle 50 ms einen Schritt an. Ohne Verbindungen entfällt der Schritt. Jeder aktive Takt merkt sich die alten Mittelpunkte, bewegt zuerst den Drachen und danach die Spieler in Eintrittsreihenfolge. Synchrones Speichern kann bei langsamer Platte beide Spieler verzögern. Das Senden erfolgt asynchron. Bei einer offenen Sendung überspringt der Server für diesen Empfänger ein Zwischenbild.

**Lokale Bearbeitung.** [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) nutzt [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java) aus demselben World-JAR wie der Server. Die bearbeitbare `Source` erhält alle Teile, Anordnungen und Kartenpunkte von Schema 1. Die Auflösung prüft alle Level gemeinsam. Der Editor ersetzt die komplette JSON-Datei atomar. Der Server liest sie beim Start selbst ein. Es gibt keine Editorbefehle über WebSocket. Spielstandschema und Clientnachrichten bleiben unverändert.

**Wiederverwendbare Teile.** Pro Platzierung verschiebt der Kartenaufbau die Kreise ins gemeinsame sichtbare und blockierende Gelände. Die lokalen `items` werden zu unabhängigen Fundstellen des Levels unter `part/Spalte/Zeile/lokaleID`. Der Lader prüft jedes Bauteil und danach das gesamte Level einschließlich Sperren über Teilgrenzen hinweg und doppelter Fundstellen-IDs. Bestand und Fristen gehören zur laufenden Instanz. Änderungen an der Vorlage wirken sich erst beim nächsten Laden aus.

## Verbindungsablauf

1. [Link](../client/src/main/java/org/jadv/client/Link.java) akzeptiert eine Basis-URI ohne Anmeldedaten, Abfrage, Fragment oder eigenen Pfad. Er erlaubt `ws` auf `127.0.0.1`, `localhost` und `[::1]` oder `wss` mit der normalen Vertrauensprüfung der JVM. Der mitgelieferte Server lauscht nur auf IPv4-Loopback. Verwende `ws://127.0.0.1:8787`. Die Verbindungsfrist beträgt vier Sekunden.
2. Einen WebSocket mit dem exakten Pfad `/play/Robin` oder `/play/Mira` öffnen. Ein `Origin`-Header, ein unbekanntes Profil oder eine parallele Anmeldung desselben Namens führen zur Ablehnung. Lokal gibt es weder Passwort noch Zugangstoken noch TLS-Listener. Browser mit Origin werden abgewiesen. Das beweist keine Identität.
3. Nach der Zulassung die Begrüßung lesen, Katalog und Karte vollständig prüfen und anschließend Vollbilder empfangen. [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) gleicht Spieler, Version `3`, Inhalt `jadventure-3` und Gegenstandstypen mit den lokalen Werten ab. Er übernimmt die geprüfte öffentliche Karte mit Titel und Instanz-UUID. Bei Abweichung erscheint die Anmeldung. Spätere Bilder mit gleicher oder kleinerer Revision werden verworfen.
4. Beim Austritt Positionen sichern und Figur entfernen. Für die Wiederanmeldung eine neue Verbindung öffnen, lokale Revision und ausstehende Eingaben zurücksetzen. Bei belegtem Speicherort sucht die Zone einen freien Platz. Eine geschlossene Verbindung kann die neue Sitzung nicht steuern. Der Server sendet alle zehn Sekunden automatische Pings.

## Clientbefehle

Ein JSON-Objekt je WebSocket-Textnachricht senden. Die vollständige Form von [Command](../protocol/src/main/java/org/jadv/protocol/Command.java) steht unten. `op` und `requestId` sind Zeichenketten. Für jede neue Absicht eine neue ID nach `[A-Za-z0-9_-]{1,120}` erzeugen. `item` ist eine kleingeschriebene Exemplar-UUID oder null. `x` und `y` sind endliche Zahlen in Welteinheiten. Für unbenutzte Koordinaten die Zahl 0 senden. Die Figur ergibt sich aus der Verbindung.

```json
{"op":"move","requestId":"m-1","item":null,"x":17.5,"y":18}
```

```json
{"op":"take","requestId":"t-2","item":"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf","x":0,"y":0}
```

```json
{"op":"equip","requestId":"e-3","item":"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf","x":0,"y":0}
```

| `op` | Benötigter Wert | Wirkung |
| --- | --- | --- |
| `move` | `x`, `y` | Weg oder Aufnahme ersetzen. Ein ungültiges Geländeziel bricht den Weg ab und meldet das unerreichbare Ziel. |
| `walk`, `run` | — | Gangart wählen. Ohne Ziel kurze Vorschau, sofern keine Geste läuft. |
| `attack`, `block` | — | Geste starten oder neu beginnen. Weg für 24 Schritte pausieren. |
| `take` | `item` | Zum serverseitigen Fundort gehen. Besitz und Reichweite bei Ankunft prüfen. |
| `equip`, `unequip` | `item` | Eigentum und Ausgangsort prüfen. Alle Platzkonflikte gemeinsam auflösen. |

Je Verbindung gelten höchstens 40 gültige Eingabeversuche im jeweiligen Einsekundenfenster. Quarkus begrenzt eingehende Frames und Nachrichten auf je 4096 Byte. [Link](../client/src/main/java/org/jadv/client/Link.java) fügt Textfragmente bis 65536 Java-Zeichen zusammen. Maßgeblich sind [Serverkonfiguration](../server/src/main/resources/application.properties) und [Game](../protocol/src/main/java/org/jadv/protocol/Game.java). Keine Java-Objekte, polymorphen Typangaben oder mehrere JSON-Werte senden.

## Servernachrichten

[Message](../protocol/src/main/java/org/jadv/protocol/Message.java) hat drei Schlüssel. Genau ein Wert ist ungleich null. Objekt- und Mengenreihenfolge sind bedeutungslos. Das folgende Beispiel zeigt eine vollständige Ablehnung.

```json
{"welcome":null,"frame":null,"error":"Robin ist bereits angemeldet."}
```

| Wert | Felder und Bedeutung |
| --- | --- |
| [Welcome](../protocol/src/main/java/org/jadv/protocol/Welcome.java) | `version` ganzzahlig, `content`, `player`, `mapId`, `levelId` und `title` Zeichenketten, `instanceId` UUID, `map` Objekt, `itemTypes` Zuordnung von Typ-ID zu [ItemType](../protocol/src/main/java/org/jadv/protocol/ItemType.java). Einmalig. |
| [MapData](../protocol/src/main/java/org/jadv/protocol/MapData.java) | Ganze Zahlen `width` und `height`, `obstacles` als Liste sichtbarer [Kreise](../protocol/src/main/java/org/jadv/protocol/Obstacle.java), `rows` als Liste von Geländezeilen. Leer bei der [Wiese](../protocol/src/main/resources/meadow.json). |
| [Frame](../protocol/src/main/java/org/jadv/protocol/Frame.java) | `revision` Long, `actors` Liste, `ground` ordnet UUIDs Punkte zu, `types` ordnet sichtbaren und privat getragenen UUIDs die Typ-ID zu, `inventory` Liste von UUIDs, `gait`, `notice` und `replyId` Zeichenketten. Die vier Felder ab `inventory` sind privat. |
| [Actor](../protocol/src/main/java/org/jadv/protocol/Actor.java) | `name`, Zahlen `x`, `y`, `heading` in Grad von −Y nach +X, `action`, `elapsed` in Sekunden, `equipped` als ID-Feld und `target` als Punkt oder null. Auch Beobachter sehen Ziele. |
| `error` | Deutscher Meldungstext. Bei fachlicher Verbindungsablehnung fordert der Server Schließcode 1008 an. Netzwerk- oder Größenfehler können direkt zum Verbindungsende führen. |

So kann eine Figur im Zustandsbild aussehen. Der Zweihänder erscheint trotz zweier belegter Hände nur einmal.

```json
{"name":"Robin","x":17.5,"y":15.0,"heading":20.0,"action":"block","elapsed":0.25,"equipped":["a35e6501-dbc0-4f0f-a424-468de4594523"],"target":null}
```

Punkte der Karte enthalten Zahlen `x` und `y`. Hindernisse ergänzen einen positiven `radius` und die Zeichenkette `kind`. Gegenstandstypen enthalten die Zeichenketten `id`, `name`, `modelId` und eine Liste `slots` aus Zeichenketten. Menschliche Aktionen sind `idle`, `walk`, `run`, `attack` und `block`. Beim Drachen ersetzen `fly` und `fire` die letzten beiden. Fehlt ein Ziel, steht dort JSON `null`. Zu Beginn sind Meldung und Antwort-ID leere Zeichenketten.

[Vollständige Begrüßung](examples/welcome.json) und [Zustandsbild nach Wiederherstellung](examples/frame.json) zeigen dieselbe Sitzung. Robin trägt beide Rüstungsteile und hat drei Stücke im Inventar. Der Boden ist leer. Mira ist abgemeldet.

## Vom Klick zum Besitz

1. [Field](../client/src/main/java/org/jadv/client/Field.java) prüft Beschriftungen und projizierte Fundstücke vor dem Boden. [Link](../client/src/main/java/org/jadv/client/Link.java) reiht `take` ein. Der Hub prüft den Auftrag. Die Zone bestimmt den Fundort. Ein neuer Wegauftrag bricht eine laufende Aufnahme ab.
2. [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java) sucht einen Zugang. Im ersten erfolgreichen Schritt in Reichweite speichert die Zone Besitzer und Antwort. Der zweite Bewerber erhält `Bereits aufgenommen`. Bei gleichzeitiger Ankunft kann die Eintrittsreihenfolge entscheiden. Ein Klick reserviert nichts.
3. Robin sieht den Schild nun in `inventory`. Mira sieht ihn aus `ground` verschwinden. Nach `equip` sehen beide ihn in Robins `equipped`. Er verschwindet in derselben Revision aus Robins Inventar.
4. `replyId` und `notice` enthalten nur die letzte Antwort. Sie kann vor der Auslieferung überschrieben werden. Eine wiederholte abgeschlossene Gegenstandsaktion mit derselben Vorgangs-ID je Profil liefert die gespeicherte Meldung beim aktuellen Zustand. Wiederverwendung für eine andere Aktion kann sie unterdrücken. Bei Bewegung und Gesten gilt nur vorübergehende Duplikaterkennung. Es gibt kein Ereignisprotokoll und keine garantierte Einzelquittung.

Fehlerhaftes JSON, unbekannte Operation oder fehlerhaft formatierte Exemplar-UUID, ungültige Vorgangs-ID und zu hohe Rate führen zur Ablehnung. Ein bekannter Gegenstand in fremdem Besitz führt beim Anlegen zu `Gegenstand nicht verfügbar`, die Sitzung bleibt aktiv. Bei Schreibfehler bleibt der bisherige Besitz gültig und der Spieler sieht `Speichern fehlgeschlagen`. Vor erneutem Versuch die [Fehlersuche](OPERATIONS_de.md#fehlersuche) lesen.

## Speicherformat

[SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) schreibt [LevelInstance](../world/src/main/java/de/jadventure/world/LevelInstance.java) in UTF-8. Schema 3 verwendet `content` = `jadventure-3`. Es ergänzt die Felder des folgenden **Migrationsbeispiels für Schema 2** um `id` (Instanz-UUID) und `level` (die vollständige [aufgelöste Definition](../world/src/main/java/de/jadventure/world/LevelDefinition.java) samt Kollisionsgeometrie). Die Umstellung erhält Exemplare, Besitzer, Fristen und Antworten und ordnet die Wiese sowie eine neue UUID zu. Nur der Server liest den Spielstand.

```json
{
  "schema": 2, "content": "drachenwiese-2", "revision": 143,
  "positions": {"Robin":{"x":10.5,"y":10.0},"Mira":{"x":19.3,"y":15.9}},
  "stock": {
    "spawns":{"box":{"typeId":"shield","position":{"x":9.3,"y":10},"respawnSeconds":300}},
    "pieces":{"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf":{
      "id":"56b5c5d9-f20d-439b-b9a7-8d8f4903a4cf","typeId":"shield",
      "position":null,"spawnId":null,"owner":"Robin","equipped":true}},
    "vacant":{"box":1797941110000}
  },
  "replies":{"Robin/t-2":"Schild aufgenommen","Robin/e-3":"Schild angelegt"}
}
```

Jede Fundstelle hat genau ein Bodenstück mit ihrer `spawnId` oder einen Eintrag in `vacant`. Null als Zahl bedeutet erschöpft. Positive Werte sind UTC-Millisekunden seit der Unix-Epoche. Freie Bodenstücke haben einen Punkt ohne Fundstelle. Besitz hat einen Eigentümer ohne Punkt oder Fundstelle. Die Aufnahme sichert Besitz, Termin und Antwort gemeinsam. Vor dem Eintritt und in aktiven Schritten ersetzt der Server jeden fälligen Eintrag durch eine neue UUID am hinterlegten Ort. Nach Schreibfehler im Tick folgt nach 20 Schritten ein neuer Versuch.

Der Lader prüft Inhalt, Fundstellen, beide Profile auf gültigem Gelände, Typen, Besitzer und exklusive Plätze. Die Revision ordnet Zustandsbilder. Speicherschema, Inhalt und Protokollversion sind unabhängig. Schema 1 mit `drachenwiese-1` wird mit den fünf ursprünglichen Stellen umgestellt. Fehlender Besitz im alten Format ergibt ein Bodenstück. Frühere Antworten und Ausrüstung bleiben erhalten. Drache und laufende Wege bleiben flüchtig. Siehe [Wiederherstellung](OPERATIONS_de.md#spielstand-und-wiederherstellung).

## Ausbau

Dies sind Entwurfsziele für den Ausbau. Dazu gibt es noch keine Netzoperationen oder Rechte.

- **JADV-21**. Lokaler Wechsel behält die Verbindung. Für einen entfernten Transfer Ziel reservieren, Übergabe mit eindeutigem Eigentümer speichern, einmaligen Zugang und Wiederaufnahme nach Unterbrechung vorsehen. Figur beim Abflug entfernen. Die Reiseanimation darf lokal auslaufen.
- **JADV-22**. Kapazität, Version, Erreichbarkeit und aktive Module melden. Vor Platzierung Kapazität reservieren. Bei leeren Zonen Schlafen, Umzug und zulässigen Reset unterscheiden.
- **JADV-23**. Gespeicherten Durchlauf an Person oder Gruppe binden. Nach Entladen Beutezustand und Zugang wiederherstellen. Nur ein erlaubter Reset beendet den Durchlauf.
- **JADV-24**. Inhalte versionieren, stabile IDs verwenden und Rechte sowie Migration vor Aktivierung prüfen. Fremder Magiercode braucht eine getrennte eingeschränkte Laufzeit. Ein Classloader allein ist keine Rechtegrenze. Die heutigen JSON-Überschreibungen ändern nur lokale Grafik.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](ARCHITECTURE.md) · [![DE](images/de.png) Deutsch](ARCHITECTURE_de.md)
