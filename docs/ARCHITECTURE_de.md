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
8. [Datenbankspeicher](#datenbankspeicher)
9. [Kontoprotokoll](#kontoprotokoll)

## Prozesse und Zuständigkeit

**JADV-75 · Besucherbedingungen.** Conditions nutzt einen Stand aus Rollenkennungen, typisierten Eigenschaften, festgehaltenen Würfen, gerichteten Einstellungen und UTC-Millisekunden. Für jedes geordnete Paar gilt die höchste aktive Priorität, sonst NEUTRAL. HOSTILE_III bis HOSTILE_I, NEUTRAL und FRIENDLY_I bis FRIENDLY_III bilden die Skala. Die Gegenrichtung folgt nie automatisch. Benannte Regeln binden eine genaue Version. Unbekannte Referenzen, Typfehler und Zyklen geben nichts frei. ERROR hat Vorrang bei ALL, ANY, NONE, NOT und AT_LEAST. Eine ausdrückliche Unterdrückung setzt die Eigenschaft auf abwesend. Fehlt die Überschreibung, gilt der Standardwert der Eigenschaft.

**JADV-74 · Serverereignisse.** Nur vertrauenswürdiger Code der Serverinstallation darf GameEvents.approve aufrufen. Das Level liefert exakten Java-Klassennamen, Vertragsversion, Zuordnungs-ID, Priorität und Parameter-Map. Keine reflektive Suche. Typisierte Vorgaben vor attach auflösen. ADD, CONFIGURE, OVERRIDE und DISABLE wirken auf Zuordnungs-IDs. Der Server wählt Empfänger und dann Abonnements nach exaktem Ereignistyp. Jede Entscheidung vergibt die benötigten Bereiche gemeinsam nach absteigender Priorität und aufsteigender Zuordnungs-ID. Die bei der Auswahl unterlegene Zuordnung erfährt die belegten Bereiche, auch wenn sie noch nicht lief. Timer richten sich nur an eine Zuordnung und enden mit der Figur. Direkte Folgen behalten Ursprung und Ursache, mit 16 Ebenen und 256 Folgen pro Ursprung. Timer behalten Ursprung und Ursache und zählen zur selben Tiefengrenze. Alle Wecker und parallelen Zweige teilen sich das Budget von 256 Reaktionen mit ihrem Ursprungsereignis.

```text
Robin  JavaFX → Link ── WS /play/Robin ─┐
                                        ├─ Quarkus JVM · Hub → Zone → SaveStore → drachenwiese.json
Mira   JavaFX → Link ── WS /play/Mira ──┘                       ├─ Player → Navigation
                                                              └─ Hatchling → Body
```

Auf der lokalen Wiese sind beide Verbindungen bidirektional. Nur [Hub](../server/src/main/java/org/jadv/server/Hub.java) nimmt Verbindungen an. Er bindet ein Profil an eine Verbindungs-ID, prüft Eingaben und ruft [Zone](../world/src/main/java/de/jadventure/world/Zone.java) direkt in derselben JVM auf. Ein Spielzug braucht kein Gateway, keine Registry, kein gRPC, keine Datenbank und keine zusätzliche HTTP-Anfrage. Die beiden Desktop-Prozesse teilen keinen Speicher. Das gemeinsame Protokoll-JAR liefert Standardgelände, Gegenstandsregeln und Datensätze an beide Seiten.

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
| [MapData](../protocol/src/main/java/org/jadv/protocol/MapData.java) | Ganze Zahlen `width` und `height`, `obstacles` als Liste sichtbarer [Kreise](../protocol/src/main/java/org/jadv/protocol/Obstacle.java), `rows` als Liste von Geländezeilen. Leer bei der [Wiese](../server/src/main/resources/meadow.json). |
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

## Datenbankspeicher

**JADV-72 · Besitzbelege.** Schema 14 ergänzt item_receipt. Der Server bestimmt die Figur aus der Sitzung. Er sperrt die Figur, vergleicht Aktion, Ziel-UUID und erwartete persönliche Revision und bucht bisherigen Vorgangsschlüssel, Ergebnis, UTC-Millisekunden, neue Revision, ursprüngliche Ausrüstungskennzeichen und Bestand zusammen. Bei Wiederholung prüft er zuerst den Beleg, auch wenn das Stück inzwischen bewegt wurde. Ein früheres Ergebnis ersetzt nie die aktuelle Ansicht. Ein alter Schlüssel ohne Beleg bleibt verbraucht. Löschen der Figur entfernt beide Einträge. Fähigkeitszustand, Ort und erkundetes Gelände in einer Transaktion sichern. Beim Abmelden den Zugang auch dann entziehen, wenn der Kampf die Entfernung verzögert.

**JADV-71 · Bestandsmigration.** Schema 13 verteilt den alten JSON-Bestand auf item_state (Gesamtrevision, Fundstellen und Fristen in UTC-Millisekunden), binding (Identität, Vorlage, Version, individuelle Abweichungen und Revision) und item_location (Figuren-UUID und Ausrüstungskennzeichen oder Bodenkoordinaten in Metern mit optionaler Fundstelle). SQL-Bedingungen sichern den eindeutigen Ort. Eine Transaktion erhöht die erwartete Gesamtversion und schreibt nur geänderte Stücke. Beim Verschieben bleiben eigene Werte erhalten und die Revision steigt. Beim Laden bleibt der Bestandskopf bis zum vollständigen Aufbau gesperrt. Positionen und Kartenwissen bleiben im Zehnsekundentakt und werden bei Austritt und kontrolliertem Stopp gesichert.

**JADV-70 · Eigenschaftsversionen.** Schema 12 speichert Gruppen, Pakete und Vorlagen in game_world.catalog. Jede Zeile in property_definition gehört zu einer Version. Die einzige Zeile in catalog_head wählt einen geprüften Stand. Eine Freigabe schreibt den Graphen und setzt den erwarteten Versionszeiger in derselben Transaktion weiter. Eine Zeile in binding enthält UUID, Version, Vorlage, individuelle JSON-Abweichungen und Revision zur Konflikterkennung. Nur dauerhafte Änderungen lassen sich speichern. Beim Start prüft der Kontoserver die aktuelle Freigabe, bevor er die Anmeldezugänge öffnet. Die Werte bleiben serverintern.

[Hub](../server/src/main/java/org/jadv/server/Hub.java) ruft [Database](../server/src/main/java/org/jadv/server/Database.java) vor dem Laden der Wiese auf. Ein explizites Profil wählt genau einen JDBC-Speicher unabhängig von JSON. Testprofile werden abgewiesen. Der JDK-Webserver rendert Qute-Formulare. GET öffnet Konto oder Registrierung. POST prüft einen Formularwert und ein HttpOnly-Cookie mit SameSite. HTTPS ergänzt Secure. PostgreSQL serialisiert konkurrierende Migrationen über eine beratende Transaktionssperre.

Version 1 reserviert `game_world` und erstellt `accounts.schema_history(version INTEGER PRIMARY KEY)` sowie `accounts.account`. Erforderlich sind UUID als Primärschlüssel, eindeutiger Login (maximal 128 Zeichen) und Passwort-Hash (maximal 512). Vier verpflichtende Wahrheitswerte erfassen Wechselpflicht und Aktivstatus (beide anfangs wahr), Admin und Magier (beide anfangs falsch). Die Transaktion bestätigt erst nach erfolgreicher Arbeit. SQL- und Laufzeitfehler rollen die Datenänderungen zurück. H2 kann Strukturänderungen implizit bestätigen. Eine nach Abbruch vorhandene Kontotabelle ohne Version sperrt den nächsten Start bis zur Prüfung oder Wiederherstellung.

Der Kontodienst serialisiert Erstanlage und Rechtewechsel über die gesperrte Versionszeile 1 in derselben Transaktion. Nur der erfolgreiche Ersteller schreibt nach der Bestätigung ans Terminal. Passwortnachweise verwenden PBKDF2-HMAC-SHA256 mit 600.000 Durchläufen und jeweils 32 zufälligen Salt-Bytes. Der Dienst liefert nur privaten Login, ID und Statusflags.

Version 2 ergänzt `accounts.policy`, eine Zeile mit anfangs offener Registrierung. Der Server serialisiert Sitzungswechsel. Ein Übernahmeangebot gilt 30 Sekunden für die genaue Vorgängersitzung. Zustimmung ersetzt sie, Ablehnen lässt sie bestehen. Verbindungsverlust stoppt die Steuerung sofort. Wiederaufnahme erneuert den Zugangsschlüssel. Abmelden oder Ablauf löst die Bindung. Browserzugänge verfallen nach 30 Minuten Inaktivität. Zurücksetzen oder Sperren entzieht alle betroffenen Sitzungen. Sitzungsschlüssel liegen nur im Speicher und verfallen beim Serverneustart.

Datenbankversion 3 ergänzt `game_world.race` und `game_world.hero`. Rassendaten verwenden Zentimeter und Prozent. Jede Anlage sperrt die Kontozeile, prüft die konfigurierte Figurengrenze pro Konto (`JADV_HERO_LIMIT`, Vorgabe 5, Bereich 1–25) und schreibt eine UUID mit eindeutigem normalisiertem Namensschlüssel und Rassenverweis. Bei Fehler wird die Anlage zurückgerollt. Die öffentliche Darstellung enthält keine Konto-ID.

Version 4 bindet `game_world.location` mit Levelkennung und doppelt genauen Meterkoordinaten an die Figuren-UUID. Version 5 ergänzt `game_world.stock` mit aufsteigender Version und geprüftem JSON-Bestand sowie `game_world.item_action` mit Eigentümer und Auftragskennung als Schlüssel. Die Kontowelt läuft in Party. Beide Startwege teilen PlayScreen und das Fensterlayout. Nur lokale Profile verwenden Zone und SaveStore.

## Kontoprotokoll

[Aktionen und Bedingungen](#aktionen-und-bedingungen) · [Inventar und Effekte](#inventar-und-effekte) · [Gruppen und Bewegung](#gruppen-und-bewegung) · [Kampf und Gegner](#kampf-und-gegner) · [Wiederbelebung und Vergütung](#wiederbelebung-und-vergütung) · [Charakterentwicklung](#charakterentwicklung) · [Wirtschaft und Handwerk](#wirtschaft-und-handwerk) · [Ruf und Aufträge](#ruf-und-aufträge) · [Inhaltsbearbeitung](#inhaltsbearbeitung) · [Referenzspiel und Prüfungen](#referenzspiel-und-prüfungen) · [Nachrichtenaustausch](#nachrichtenaustausch)

### Aktionen und Bedingungen

**JADV-73 · Privater Neuabgleich.** Kontoversion 1 behält die Play-Felder 1–21. Das optionale uint64-Feld 22 enthält auf dem Hinweg die erwartete persönliche Revision und auf dem Rückweg die aktuelle. Ohne Angabe bleiben ältere Clients kompatibel. Für eine Abfrage frame mit Basis 0 und ursprünglichem Schlüssel im Textfeld 23 ohne Aktion senden. Der Server wählt die Figur aus der aktuellen Verbindung. Nur sie erhält Feld 24 mit ursprünglicher Aktion, Exemplar-UUID, UTC-Millisekunden, Revision, Meldung und höchstens 256 getragenen oder angelegten UUIDs. Ein fehlendes Ergebnis belegt keinen Erfolg. Historischen Beleg und frische Ansicht getrennt halten. Unbekannte optionale Felder werden übersprungen. Falsche Richtungen und doppelte Einzelwerte scheitern. Feld 8 der Figurenliste enthält die konfigurierte Höchstzahl. Fehlt es, gilt fünf. Vor Übernahme einer Ansicht den Beleg prüfen und bei Übertragungsfehlern die Verbindung schließen. Bei einer Abfrage zählt die Kennung in Feld 23. Eine direkte Antwort auf take, equip oder unequip muss zur Auftragskennung, Aktion und Stück-UUID passen. Bei einer Lücke nach einer solchen Antwort folgt nur eine Leseanfrage mit der Kennung. Vor Übernahme des Ersatzes Abfrage und ursprünglichen Auftrag prüfen. Feld 9 von `InventoryResult` erfasst auch angelegte Munition.

**JADV-76 · Dorfschmied.** Die Kontooperation dialogue nutzt [Feld 18](../protocol/src/main/resources/account.proto). Zuerst action mit menu senden, dann die gewählte action mit dem erhaltenen ticket. Antworten enthalten message, neues ticket und freigegebene offers mit action und label. Pro aktiver Figurensitzung gilt ein Menü für 30 Sekunden. Unter der Bewegungssperre Sicht, freien Weg, Abstand, Exemplar, Beziehung, Kontakt und Aktion erneut prüfen. Auch eine Ablehnung verbraucht die Auswahl. Schema 15 speichert die erste Vorstellung mit Figur als Primärschlüssel und UTC-Millisekunden in game_world.smith_contact. Löschen der Figur entfernt den Kontakt. Nach Antwortverlust liest das erneute Öffnen den gebuchten Stand. Respawn ersetzt den flüchtigen Beziehungskontext.

### Inventar und Effekte

**JADV-77 · Mengenstapel.** Schema 16 ergänzt item_lot mit Schlüssel auf item_location und Löschweitergabe. Die Katalogmigration ergänzt nur fehlende Materialvorlagen. Typ, Version und gemeinsame Merkmale müssen übereinstimmen. Individuelle Ausrüstung bleibt einzeln. Bei Aufnahme passende Ziele nach UUID auffüllen, dann Rest unterbringen. Das Ziel bleibt erhalten, eine aufgegangene Quelle erlischt. Bei Teilung bleibt der Rest und der abgetrennte Teil erhält eine neue UUID. Den gesamten Vorschlag mit Ausrüstung, 40 direkten Plätzen, 256 mitgeführten Einträgen und künftiger Last prüfen. Bestehende Überlast darf abgebaut werden. Orte, Mengen und privaten Beleg gemeinsam buchen. Feld 9 von InventoryResult enthält Material-UUIDs und Stückzahlen zum Buchungszeitpunkt. Nach vollständiger Zusammenführung kann der Aufnahmebeleg noch auf die erloschene Quell-UUID verweisen.

**JADV-78 · Taschen und Ausrüstungssätze.** Schema 17 speichert übergeordnete Tasche oder gewählten alternativen Platz in item_place. Eine angelegte Tasche belegt keinen der 40 direkten Plätze. Ihr Inhalt zählt zur Grenze von 256 Einträgen. Alle enthaltenen Stücke gehören derselben Figur. Taschen sind nicht verschachtelbar. gear_set hält je Figur und Name einen Satz unabhängig vom aktuellen Bestand. Ein fehlendes Exemplar verhindert den Wechsel. Private Behälter und Ringe erscheinen nicht als öffentliche Ausrüstung. Die bisherige Hand- und Rüstungsansicht bleibt erhalten.

**JADV-79 · Wirksame Werte.** Der Graph in Attributes nimmt typisierte feste oder berechnete Grundwerte mit benannten Abhängigkeiten an. Bei Quellenwechsel die mittelbar und unmittelbar abhängigen Werte verwerfen. Entwicklung und absolute Änderungen addieren, alle Basispunkte gemeinsam anwenden, Faktoren multiplizieren, vorrangige Festlegung und Grenzen anwenden. Ganzzahlen einmal am Ende runden, halbe Werte von null weg. Bei Konflikten entscheiden höhere Priorität, jüngere Aktivierung und schließlich die kleinste stabile Quellenkennung. Feste Grenzen gelten immer. Text und Wahrheitswerte erlauben nur SET. Normale Detailansichten erhalten Ergebnis und freigegebene Quellen.

**JADV-80 · Befristete Effekte.** Jede Effects-Instanz gehört einem Ziel. Definitionsversion, Quelle, Urheber und Anwendungskennung getrennt führen. Je Gruppe, Urheber, Quelle, Definition oder Anwendung vergleichen. Ignorieren, Auffrischen, Verlängern, Ersetzen, stärkste Wirkung, begrenzte Stapel und unabhängige Effekte sind möglich. Auffrischen erhält den nächsten Termin. Fällige Impulse geordnet vor dem letzten Entfernen ausführen. Immunität kann neue Anwendungen verhindern, bestehende unterdrücken oder entfernen. Lokale Effekte beim Wechsel und abhängige bei Quellenverlust beenden. Echtzeit, aktive Spielzeit, Instanzzeit oder flüchtige Dauer verwenden. Unabhängige Zeitgeber lassen sich ohne Nachholung verpasster Echtzeitaktionen rekonstruieren. Ein abhängiger globaler Effekt endet beim Verlust der ursprünglichen Quelle auch nach Verlängerung durch eine andere Figur. Eine abgelaufene Anwendung kann fällige Pulse über mehrere Schritte nachliefern. Sie gewährt dabei keine laufenden Boni mehr, wird nicht verlängert und verschwindet aus der Anzeige. Die nächste Pulszeit 0 bedeutet, dass kein späterer Zeitpunkt als long darstellbar ist. 256 laufende Anwendungen einschließlich pausierter zulassen. Für jede periodische Quelle bis zur Auslieferung einen eigenen Impulsplatz reservieren. Sind alle 512 Impulsplätze belegt, nur neue periodische Quellen abweisen. Dauerboni können weiterhin alle freien aktiven Plätze nutzen. Höchstens 256 Impulse pro Schritt ausgeben. Zu gespeicherten Impulszeigern gehört die optionale Liste gaps mit überschneidungsfreien Sperrzeiten. Jeder Eintrag nennt die Anwendung und zählt auf derselben Uhr ab der ersten Millisekunde nach dem Anfang bis einschließlich der letzten. Ohne Liste sind keine Sperrzeiten bekannt. Ein gestapelter Timer merkt den früheren Stand bis einschließlich des Zeitpunkts der Erhöhung. Nach dem letzten zugehörigen Impuls entfällt diese Grenze. Ein Abbild ohne Verlauf verwendet seinen gespeicherten Stand.

**JADV-81 · Gegenstandsvarianten.** Nur zugelassene Grundkategorien und Stufen für die Klasse wählen. POOR ist grau, COMMON weiß, UNCOMMON grün, RARE blau, EPIC silbern und LEGENDARY golden. Der individuelle Zustand führt physische Leistung, angeborene Kraft, unabhängige versionierte Verzauberungen, aktuelle und maximale Haltbarkeit, Ladungen, Verfallsuhr und Bindung. Maximum null bedeutet unzerstörbar. Ein defektes oder abgelaufenes Stück gewährt keine Kraft. Eine Ladungszahl von −1 erlaubt unbegrenzte Nutzung. Eingesetzter Schmuck behält seine UUID und wechselt in den Sockel. Schema 18 ergänzt item_craft mit Löschweitergabe von item_location.

**JADV-82 · Boden und Lager.** Nach 30 Sekunden endet der Vorrang der ablegenden Figur. Nach 15 Minuten ist jede Aufnahme ausgeschlossen, auch nach Entladen. Level, Position, vorherige Figur und beide UTC-Termine am Stück halten. Schema 19 bindet item_guard an item_location. Berechtigung bei Aufnahme und erneut in der Transaktion prüfen. Ablauf und öffentliche Aufnahme konkurrieren um dieselbe Revision. Dauerhafte Geländeänderungen dürfen eine Ablage nicht ungültig machen. Inhalte des Lagers zählen nicht zum Besitz am Körper.

**JADV-83 · Persönliche Werkzeuge.** Die Operation belongings nutzt die private Kontoerweiterung. Die Sitzung bestimmt die Figur. Eine Abfrage liefert freigegebene Anzeigefelder. Eine reine Zeitabfrage enthält keine Stücke. Nur aktive und freigegebene Effektkategorien erscheinen. Ein Schreibauftrag enthält die private Revision als Text, eine eindeutige Anfrage, Aktion, Stück, optionales Ziel, Menge und Bestätigung. In der Simulation prüfen und dieselbe Transaktion für Beleg und Bestand wie bei Grundaktionen verwenden. Eine Wiederholung liefert die aktuelle Ansicht. Rohe Stückdaten, beliebige Eigenschaften und interne Effektursachen bleiben auf dem Server.

### Gruppen und Bewegung

**JADV-84 · Abenteuergruppen.** Erst die erste Zusage erzeugt die Gruppenkennung. Vollständigen Namen, aktuelle Mitgliedschaft, Rechte, Kapazität und ursprüngliche Kennung prüfen. Über ein Mitglied gestellte Anfragen darf ein berechtigtes Mitglied annehmen. Angebote gelten 60 Sekunden. Ablehnung sperrt das Paar 30 Sekunden. Höchstens fünf eingehende Angebote je Figur. Erst die Zusage belegt einen Platz. Nach 30 Sekunden Trennung endet die Spielsitzung. Bei Nachfolge das am längsten zugehörige verbundene Mitglied wählen. Den Platz fünf weitere Minuten reservieren. Freiwilliger Austritt beendet die Mitgliedschaft sofort. Kampfsperren bleiben bis zum Ende des Nachlaufs an Platz und damalige Leitung gebunden. Unter zwei Mitgliedern auflösen. Ein Serverneustart verwirft alle Gruppen. Die Antwort auf social ergänzt verbundene Mitgliedszeilen um area und combat als Texte, effects als öffentliche Beschreibung und die Liste vitals. Ein Beispiel ist `{"name":"Leben","current":41500,"max":50000}` mit ganzzahligen Tausendsteln. Keine Besitzerkennungen, Quellen, privaten Fähigkeiten, Gegenstände oder Geldbeträge. Fehlen die Werte, zeigt der Client nur die ältere oder getrennte Zeile. Die Position bleibt separat geschützt.

**JADV-85 · Gruppensicht.** Nach dem Ablauf von Effekten vor jedem Bewegungsschritt die Freigabe prüfen. Folgen gilt nur für ein verbundenes Mitglied derselben Gruppe in derselben geladenen Welt. Eigene Identifikation oder ein aktiver Effekt group.position ist nötig. Verlust und eigene Bewegung löschen den Weg. group.sight ergänzt aktuelle Geländefelder und identifizierte NPCs. Keine fremden Erinnerungen, Inventare, Wege oder Gegenstandskennungen weitergeben. Nur group.map zusammen mit geteilter Sicht darf die Felder dauerhaft in die eigene Karte übernehmen. Ein Hinweis erlischt nach 15 Sekunden. Ein Symbol bleibt höchstens 60 Sekunden an Gruppe und konkretes Gegnerleben gebunden und erscheint nur bei aktueller Sicht.

**JADV-86 · Livechat.** GROUP erfordert bei Zustellung weiterhin die ursprüngliche Mitgliedschaft. Nur der Server sendet SYSTEM. SAY setzt tatsächliche Erkennung des Sprechers in höchstens 20 Metern voraus. WHISPER akzeptiert den vollständigen Namen. Unerreichbare und ignorierende Ziele erhalten nichts und sind für Absender nicht unterscheidbar. Fünf Nachrichten in gleitenden zehn Sekunden und 500 Unicode-Codepunkte je Nachricht zulassen. Bei Trennung und Übernahme die ausstehende Zustellung verwerfen. Schema 20 ergänzt accounts.chat_record und accounts.chat_access. Protokollierung zunächst aus. Betriebsnachweise getrennt von der Zustellung halten. Keine Gesprächstexte in allgemeine Serverprotokolle übernehmen.

**JADV-87 · Lokale Reisen.** Höchstens eine geladene Simulation je lokalem Level führen. Historische Fundstellen, Geländeänderungen und gewöhnliche Bodenstücke gehören zur ursprünglichen Serverwelt. Freiwillige Ablagen behalten ihr eigenes Level. Persönlichen Besitz teilen und Figureneffekte einmal fortschreiben. Folgen und lokale Effekte enden beim Übergang. Gruppe und laufende Chatverbindung bleiben erhalten. Nach 60 Sekunden ohne Besucher, Rückkehrbindung, Übergabe oder Begegnung bei verfügbarer Speicherung die Simulation freigeben. Vorübergehende NPCs aus der Definition neu erzeugen. Für gespeicherte Nebenlevel einen Reisebeleg verlangen. Unbekannte oder unbelegte Standorte auf den Startpunkt der Serverwelt zurücksetzen. Im leeren Level während eines Schrittes keine Fundstellen auffüllen. Bei Eintritt fällige Fundstellen prüfen. Das Bodenlimit seitenweise je Level zählen. Bei unklarer Reise sendet der Server resync und verweigert weitere Spieleingaben auf diesem Kanal. Der Client verwirft die alte Änderungsbasis und öffnet die Sitzung neu. Bei resync vor dem Kennungswechsel darf resume dieselbe Kennung nochmals verwenden. Andere Spieler erhalten während des Abgleichs auf play oder frame die Antwort waiting. Dabei wird kein Befehl ausgeführt. Bei take hält waiting das Übernahmeformular offen. Das Angebot gilt bis zur ursprünglichen Frist, sofern die alte Sitzung nicht vorher endet oder ersetzt wird. Nach Sperren der Figurenzeile nur bei vorhandenem Beleg das reservierte Ziel übernehmen, sonst die Reservierung verwerfen. Konto und aktive Figurenübersicht vor dem Kennungswechsel laden. Ein vorübergehender Lesefehler erhält das Angebot oder die Wiederaufnahme bis zur bisherigen Frist. Bewegung und Angriffe stoppen ohne Warten auf einen Wiederbelebungsbeleg. Nach fehlgeschlagenem Ausbildungsabruf bleiben weder Körper noch Kraftwert zurück. Der Eintritt lässt sich sofort wiederholen.

**JADV-88 · Ziel und Fokus.** Jeder Beobachter erhält vorübergehende Referenzen für eigene Sichtungen. Ein Wechsel der Erkennungsstufe oder Sichtverlust entwertet die Kennung und jede darauf beruhende Auswahl. Eigene Figur und weitergemeldete Beobachtungen haben keine Angriffsreferenz. Der Server prüft gerichtete Angriffe erneut gegen die eigene Sicht. Gehaltene Tasten beim Fokuswechsel freigeben, beim Verlassen die komplette Spielansicht verwerfen.

### Kampf und Gegner

**JADV-89 · Waffenintervall.** Eine Figur hat neben der Bewegung einen eigenen Waffenablauf. Nach der Bewegung auswerten. Die ursprüngliche Sichtkennung in jedem Schritt und die körperliche Reichweite bei Auslösung prüfen. Höhenabstand getrennt messen, die Wirkungslinie im Gelände prüfen und bei deckungsgleichen Körpern die Blickrichtung beibehalten. Ein Kegel erfasst keine richtungslosen Zusatzziele. Lokale Gesten ohne Ziel bleiben möglich. Geht das Ziel nach der Auslösung verloren, entfällt die Wiederholung. Die Erholungsfrist bleibt bestehen.

**JADV-90 · Fähigkeitsquellen.** Erlernte und geliehene Ränge je Figur getrennt führen. Letztere aus der aktuellen Ausrüstung ableiten. Vorräte und Fristen bleiben beim Kartenwechsel erhalten. Nur die angemeldete Figur erhält ihre Vorräte und Quellen. Kosten zusammen reservieren. Quelle und Deckung vor Auslösung erneut prüfen. Unfreiwilliger Verlust kann die ganze Reservierung aufheben. Auslösebedingungen am aktuellen Ziel prüfen. Vor dem Speichern eines Verbrauchs Kosten und Fristen unter der Simulationssperre prüfen.

**JADV-91 · Schadensanteile.** Nach Sicht und Reichweite eine Reaktion je Ziel bestimmen. Ausweichen und Parade beenden den Treffer. Waffenwurf mit eingeschlossenen Grenzen und Attributbeiträge ermitteln. Fertigkeit, Nebenhand und gemeinsamen kritischen Wurf anwenden. Immune Typen entfernen, dann den absoluten Block auf geeignete Anteile verteilen. Durchdringung, Rüstung, eindeutige Resistenzquellen und Eingangsmodifikator vor äußerem Schutz anwenden.

**JADV-92 · Gleichzeitige Heilung.** Alle ausgelösten Treffer und Heilangebote vor der Lebensänderung sammeln. Geminderten Schaden einmal aufteilen, typbezogene Kapazitäten je Empfänger verbrauchen und rekursive Reflexion verhindern. Lebensraub nur für tatsächlichen Verlust bis zum bisherigen Leben anrechnen. Überschuss und Absorption getrennt führen. Einmalige Rettung vor der Todesentscheidung anwenden. Gewöhnliche Heilung und Regeneration können Tote nicht wiederbeleben. Lebensentzug und Lichtbrücke nutzen einen Anteil des wirksamen Schadens. Nur direkte Heilung benötigt eine gesonderte Anpassung an die Kraft des Zaubernden.

**JADV-93 · Zauberauslösung.** Nur vertrauenswürdige Definitionen und der genaue erlernte Rang ermöglichen den Zauber. Bewegung, Schulsperre und ursprüngliches Ziel vor Verbrauch der Reservierung prüfen. Geschoss sofort auswerten. Fläche oder Kette ausdrücklich unterscheiden. Der Geist gehört zum Beschwörer und hat keinen eigenen Anspruch. Bei Ablauf, Tod oder Verlassen entfernen.

**JADV-94 · Kampfbeteiligung.** Feindliche Vorbereitung beteiligt den Angreifer. Auslösung beteiligt das Ziel. Wirksame Hilfe übernimmt die aktuellen Gegnerbeziehungen. Beim Verrechnen beide Körper, Besitzer von Beschwörungen und die aktuelle Gruppenbeziehung erneut prüfen. Ein geschützter Endpunkt verhindert Schaden in beide Richtungen. Die Kampfkennung der ursprünglichen Leitung hält reservierte Plätze auch nach Übergabe gesperrt.

**JADV-95 · NPC und Bedrohung.** Jeder NPC behält seine eigenen aktuellen Gegner. Ein Geräusch erhöht vorübergehend die Aufmerksamkeit ohne Ziel oder Position. Ein Angriff kann Nachbarn innerhalb von zwölf Metern über zwei Schritte warnen. Jeder prüft seine eigene Sicht und Hilfsbereitschaft. Je tatsächlichem Schadenspunkt eine Bedrohung anrechnen. Die Hälfte wirksamer Heilung oder Absorption auf unterschiedliche informierte Gegner verteilen. Übernahme zählt einfach. Beim Entfernen eines Gegners verfällt der vorbereitete Angriff gegen diesen Körper auch bei weiteren Bedrohungen.

**JADV-96 · Bossversuche.** Erst der erste gültig ausgelöste Angriff startet den Versuch. Der gesperrte Versuch umfasst alle Anwesenden. Wirksame Beiträge bleiben gesondert. Bei Wiederaufnahme oder authentifizierter Übernahme bleibt derselbe Körper mit seinem laufenden Kampfzustand erhalten. Nach gleichzeitigen Wirkungen zuerst Sieg prüfen, danach die Rücksetzfrist. Bei Rücksetzung Bedrohung und Schutz des Bosses entfernen und den platzierten Boss wiederherstellen. Persönlichen Verbrauch erhalten. Eine Rücksetzung entfernt neben dem Schutz auch die temporären Ausbildungseffekte.

**JADV-97 · Kampfanzeige.** Nur die Simulation löst Angriffe aus. Zieldetails bei jeder Anfrage erneut freigeben. Ein Beobachtungswechsel löscht die Details. Ein Figurenwechsel entwertet ausstehende Antworten. Sichtbare Gestenwechsel getrennt von der Folge eigener Ergebnisse führen.

### Wiederbelebung und Vergütung

**JADV-98 · Tod und Wiederkehr.** Rettung nach gleichzeitigen Wirkungen prüfen. Beim Tod Bewegung und Reservierungen beenden. Ort und Ressourcen mit dem Verschleiß sichern. Die sichtbare Leiche blockiert niemanden. Beim Wiederverbinden mit dem vorhandenen Körper bleibt der Todeszustand erhalten. Nach Entfernung des Körpers beim Neueintritt die lokale Rückkehr ausführen. Wiederbelebung prüft den Todesfall und speichert vor dem Versetzen. Ausgelöstes Gift kann in der Rettungsfrist wirken. Auch ohne Instanzsperre den Startpunkt erst nach Ende der persönlichen Kampfbindung anbieten.

**JADV-99 · Beiträge und Beuterecht.** Dauerhafte Figurenkennungen und wirksame Beiträge verwenden. Mitgliedschaft bei Eintritt und jeder Änderung festhalten. Tatsächliche Überschneidung mit der Zulassung des Kreises verlangen. Feindliche Beiträge vor gleichzeitiger Unterstützung erfassen und Beschwörungen der verantwortlichen Figur zurechnen. Je Gegnerleben ein Ergebnis festhalten. Tod, Ausschluss und Trennung erhalten erarbeitete Rechte. Erfolgreiche freiwillige Flucht oder Reise beendet den laufenden Anspruch. Wirksame Provokation ist ein feindlicher Beitrag und kann wie Schaden das einsekündige Zeitfenster eröffnen. Erfolglose Versuche zählen nicht.

**JADV-100 · Persönlicher Aufstieg.** Eine Ursache je Figur verwenden. Eine Wiederholung liefert den alten Beleg und lässt den aktuellen Stand bestehen. Grundwert über alle Berechtigten mit (4 + Anzahl) / (5 × Anzahl) und danach mit dem persönlichen Stufenfaktor multiplizieren. Einmal runden. Wachstum, Rest, freie Punkte und Übung gemeinsam speichern.

**JADV-101 · Qualität und Verzicht.** Nur Berechtigte des Kreises und ihre letzten privaten Filter einbeziehen. Ab Grün zehn Prozent mal Anteil verzichtender anderer Mitglieder und je ein Prozent für jede einstimmig abgelehnte niedrigere Stufe mit positiver Chance addieren. Beide Zuschläge beziehen sich auf die Grundchance der begünstigten Stufe. Relativ auf zehn Prozent begrenzen. Zuerst abgelehnte Anteile nutzen, dann angenommenes Grau und Weiß anteilig. Zuwächse auf das Budget begrenzen. Solo gibt es keinen Bonus.

**JADV-102 · Sieg und Abholung.** Berechtigte einmal feststellen und für den Rest ohne Zurücklegen mischen. Ergebnis, Geld, Klassenfortschritt und Ansprüche gemeinsam speichern. Gruppenhinweis erst nach Bestätigung zustellen. Filter und Kontostand privat halten. Dieselbe Stückkennung bis zur Abholung verwenden. Gewöhnliche Ansprüche verfallen nach sieben echten Tagen. Nach der Buchung die Anteile je Versuch im Speicher vorhalten. Nach Fehler beim Lesen der Klasse beim ersten unbestätigten Anteil fortsetzen. Dauerhafte Belege verhindern eine zweite Gutschrift. Der wartende Sieg besitzt die Zustellliste im Speicher. Fehlt diese, auch bei wiederholter Buchung die Anteile laden. Empfänger nach der Benachrichtigung entfernen. Beim Neustart bleiben Ansprüche erhalten und laufende Hinweise entfallen.

### Charakterentwicklung

**JADV-103 · Klassenwahl und Wachstum.** Roster-Feld 7 enthält die gewünschte Klasse bei Anlage oder nachträglicher Wahl, Feld 8 das Figurenlimit. Die Klasse jeder Figur steht in Hero-Feld 4. Bei alten Figuren bleibt es bis zur Klassenwahl leer. Klasse, Wachstum und Startbesitz gemeinsam buchen. Nachträgliche Startgaben als unbefristete Ansprüche hinterlegen und erworbene Erfahrung übernehmen. Magier erhalten kein Editorrecht. Beim Anlegen verfügbare Ausrüstungsmodelle zeigen und Waffen benennen. Bei einer Altfigur lässt Sessions zunächst einen vorläufigen Eintritt zu. Die Ausbildung nutzt die Transaktion der Klassenwahl. Scheitert die Zuweisung, wird die Figur wieder aus der Welt genommen.

**JADV-104 · Krieger im Kampf.** Zwanzig Schritte pro Sekunde und persönliche Sichtreferenzen verwenden. Erst nach Waffen- und Zielprüfung zahlen. Erfolgreicher Standardschlag gibt fünf Wut je Sekunde Waffenintervall. Verlust und Block voll, Parade zu 75 Prozent, Ausweichen und fremde Absorption zur Hälfte anrechnen. Eingänge der letzten zwanzig Schritte auf 25 begrenzen. In Ruhe und Abwesenheit fünf pro Sekunde abbauen. Bei Tod löschen. Höchsten wirksamen Schutzanteil einmal anwenden. Jede Waffe mit eigenem Typ und Attributbonus würfeln. Nur den Nebenhandanteil einmal halbieren.

**JADV-105 · Schulen des Magiers.** Dauerhafte Feuerfertigkeit bei 10, 25, 50, 75 und 100 prüfen. Für den gewählten Rang 10, 18, 30, 45 oder 65 Mana reservieren. Ursprüngliches Ziel bei Auslösung erneut prüfen. Einen zeitweiligen Geist mit eigener Bedrohung und einem verantwortlichen Besitzer führen. Die Klasse Magier erteilt keine Editorrechte.

**JADV-106 · Priester und Rückruf.** Lebende sichtbare Verbündete oder einen bestimmten Todesfall derselben Instanz verwenden. Berechtigung bei Auslösung erneut prüfen. Pro gültigem Kampfangebot 65 Mana zahlen und die persönliche Frist von 600 Sekunden starten. Bei Annahme Todesfall, Position, Gruppe, Erlaubnis und Versuch erneut prüfen. Gruppenkontingent unter Instanzsperre nach gespeicherter Position und gespeicherten Vorräten verbrauchen. Zurücksetzen entwertet Angebote. Die angenommene Angebots-UUID gehört zur selben Transaktion wie Position und Ressourcen. Das laufende Angebot verknüpft Gruppe und aktuellen Versuch. Fehlt die Bestätigung, diese UUID vor lokaler Übernahme, nächstem Schritt oder konkurrierender Annahme erneut lesen. Schlägt das Lesen fehl, bleibt die Entscheidung offen. Neue Instanzen übernehmen keinen Versuch. Ein ausgelöster Heilkreis prüft aktuelle Mitgliedschaft und Wirkungslinie vom Mittelpunkt unabhängig vom neuen Standort des Urhebers. Wirksame Unterstützung beim offenen Drachenversuch berechtigt den Helfer zum Kampfrückruf. Zuschauer bleiben ausgeschlossen.

**JADV-107 · Schurke und Munition.** Sicht individuell beim Beobachter prüfen. Bei Auslösung ursprüngliches Ziel, Waffe und Pfeilstapel erneut prüfen. Bestand vor Abschuss buchen. Ein periodischer Schaden löst die Klinge nicht erneut aus.

**JADV-108 · Paladin und Auren.** Abwehr für körperlichen und heiligen Anteil gemeinsam bestimmen. Nach der einzigen höchsten Übernahme je Empfänger absorbieren. Lichtbrücke nur den tatsächlichen direkten heiligen Verlust anrechnen und rekursive Heilung ausschließen. Segen mit absolutem Ablauf am Empfänger führen.

**JADV-109 · Klassenvergleich.** Testgruppe und erhöhtes Zielleben im Testbereich halten. Reale Gruppensimulation, Aktionsprüfungen und Schadensabrechnung verwenden. Zielwerte ausschließlich bei der Auswertung berücksichtigen.

### Wirtschaft und Handwerk

**JADV-110 · Preise und Geldbörse.** Reine Bedingung vor Kategorieauswahl anwenden. Höchste Priorität gewinnt, bei Gleichstand gilt Ausschluss und widersprüchliche Preise scheitern. Unbekannte, gebundene und Startware ablehnen. Bestehende Geldbörse pro Figur in kleinsten long-Einheiten beibehalten.

**JADV-111 · Warenkorb beim Händler.** Private Besitzaktion market mit mode menu, preview, confirm oder receipt verwenden. cart enthält bis zu 32 verschiedene Zeilen aus id und count. Schlüssel key und Preisübersicht zurückgeben. Bestand sperren, Zielzustand neu bilden und Vorrat, Kupfer und persönlichen Beleg gemeinsam buchen. Geänderte Bedingungen neu vorlegen und fehlenden Vorrat ablehnen. Nach unklarer Bestätigung den Schlüssel nur für receipt behalten. Unter der Bestandssperre den gebuchten Beleg der Figur lesen oder absent melden. Ein neuer Kauf erfordert eine neue sichtbare Vorschau.

**JADV-112 · Persönlicher Rückkauf.** Private Kennungen mit back/ im Warenkorb nutzen. Originalkennung, Eigenschaftsbindung, Zustand, Gegenleistung und exklusives UTC-Ende speichern. Beim Verkauf zuerst den identischen begrenzten Vorrat auffüllen. Bei Teilauffüllung den Preis vor Verkaufsbestätigung je Einheit zuordnen. Der private Rest kann nur vollständig zurückgekauft werden. Mehrdeutige gemischte Aufteilung ablehnen.

**JADV-113 · Direkter Spielertausch.** Private Besitzaktion exchange mit invite, edit, view, sign und cancel einsetzen. key, revision, copper als Dezimaltext sowie pieces mit id und count senden. Beide Angebote und nur eigene verfügbare Stücke zeigen. Sicht, Abstand und Kampf vor Verarbeitung prüfen. Liste und eingereichte Kennungen gegen die gemeinsamen Reservierungen prüfen. Nur Stücke ausnehmen, die die anfragende Figur bereits für ihre eigene Seite dieses Tauschs reserviert hat. Für eine Antwort Figur und Tauschkennung verwenden. Frühere Belege gesondert kennzeichnen.

**JADV-114 · Ausbildung und Sammeln.** Private Aktionen train, study, start und gather unter occupation mit Auftrags-UUID und stabilem Typ verwenden. Vorbereitung an Werkzeug und örtlichen Schmied in zwei Metern binden. Besitz, Handlungsfähigkeit und Vorrat bei Abschluss prüfen. Lernen, Verschleiß und Ertrag mit einem Beleg sichern.

**JADV-115 · Arbeit an der Schmiede.** Private Werkstattaktionen menu, preview, start, finish und cancel verwenden. Geänderte Stücke im Speicher reservieren. Bei Abschluss Bestandsrevision und Stückkennungen vergleichen. Einen Beleg mit Lernen, Verschleiß und Bestand buchen. Bei Transaktionsfehlern die Reservierung erhalten. Abgelaufene Aufträge auch vor einem wiederholten Start entfernen. Der Modus receipt liest den persönlichen Auftragsschlüssel oder die Serie und Einheit ohne neuen Auftrag oder Abbruch. Die Anmeldung bewahrt bei automatischer Wiederverbindung je Figur nur die lesenden Abfragen auf, auch für unklare Käufe. Beim Abmelden werden sie verworfen. Bei workshop den Abbruch cancel mit key und der ab eins gezählten unit senden. Beim Sammeln bleibt es beim eigenen Schlüssel. Beide Programme zusammen aktualisieren, da ältere Clients die Schmiedeeinheit auslassen. Ein bezahlter Beleg gibt auch nach verlorener Commit-Antwort nur die zugehörige Einheit oder Sammelarbeit frei. Ein fehlender Beleg lässt die Vorbereitung bestehen.

**JADV-116 · Durchgängigkeit beim Besitzerwechsel.** Dieselbe Stückkennung über Beruf, Tausch, Lager und Laden verwenden. Veraltete Zusagen vor Mengenänderungen verwerfen. Ein gebuchter Verkauf begründet den persönlichen Rückkauf. Verwertung verbraucht das Original endgültig.

### Ruf und Aufträge

**JADV-117 · Gerichteter Dienstzugang.** Unter Figurensperre jeden Anlass einmal buchen. Vorherige und neue Werte und Ränge zusammen sichern. Bei gerichteten Beziehungen höchste Priorität, feindlichste Stufe und stabile Kennung auswerten. Folgen nie rekursiv weitergeben.

**JADV-118 · Persönliche Questchronik.** Geschichte und Version bilden den Definitionsschlüssel. Abschnitt, Frist, Revision und Status in Spalten führen, Zähler und Entscheidungen im Durchlauf. Annahmen an der Figur serialisieren. Jede Änderung gegen die vorherige Revision prüfen. Im Phasenschlüssel Prozentzeichen und Schrägstrich als %25 und %2F schreiben. Danach Schrägstrich und unveränderten Aufgabenschlüssel anfügen. Abgeschlossene Phasen mit der einzigen Kante next in derselben Revision durchlaufen.

**JADV-119 · Gespräche mit dem Bauern.** Private Aktionen menu, preview und confirm beim Bauern verwenden. Angebote bei Abgang, Kampf, Ablauf und Sprecherwechsel löschen. Vor dem Buchen der Antwort den Durchlauf und die aktuelle Rufstufe erneut prüfen. Antwortbeleg mit Entscheidung oder Mitgliedschaftswechsel buchen. Die angebotene Bauerndefinition am Menü und an der Vorschau behalten. Innerhalb der Annahmetransaktion vergleichen und bei zwischenzeitlich neuer Ausgabe zurückrollen. Ein bestätigter Beleg hat Vorrang vor heutigen Angeboten.

**JADV-120 · Gemeinsame Entdeckungen.** quest_event je Durchlauf und Anlass in der auslösenden Transaktion verwenden. Nur den ursprünglich aktiven Abschnitt auswerten und einmal weiterschalten. Wirksame Beteiligung getrennt vom Beutefilter abrechnen.

**JADV-121 · Tägliche Lieferungen.** Private Lieferaufträge mit Vorgang, Durchlauf und Aktion verwenden. Bestand vor Herkunftsprüfung, Verbrauch, Fortschritt und Beleg sperren. Abschluss, Ruf und genau einen Lohn bei endgültiger Wahl speichern.

**JADV-122 · Örtliche Wiedergutmachung.** Wirksamen Schaden und tatsächliche Wahrnehmung im bewohnten Level verwenden. Persönlichen Vorfall vor Abrechnung vormerken. Kennung aus Figur, Ziel, Art und Versuch ableiten. Dauerhaften Verlust und fünfzehn Minuten örtliche Fahndung gemeinsam buchen. Erst der bezeugte Angriff zählt als Vorfall dieser Figur in diesem Versuch. Frühere Heilung oder unbemerkter Schaden verhindern die Identifikation nicht. Eine erkannte wirksame Provokation zählt auch ohne Verletzung. Bei einem tödlichen ersten Treffer kann ein lebender Zeuge den Täter identifizieren. Persönliche Meldungen verlangen Identität, auch wenn für den Kampf das Aussehen genügt. Nach Speicherfehlern erneut versuchen. Einen wartenden Vorfall erst verwerfen, wenn die Datenbank die Löschung der Figur bestätigt.

**JADV-123 · Persönliches Questbuch.** Private Abfrage journal an aktuelle Anmeldung binden. Nur gegenwärtige Texte und persönliche Verweise senden. Lieferung und Vermittlung getrennt prüfen. Keine Karten-, Chat- oder Gruppenänderung erforderlich.

**JADV-124 · Erlernen einer Spezialisierung.** Private Aktionen trial und exercise an Richtung, Versuch und Schritt binden. Ab Stufe zehn bestandene Prüfung in career eintragen und gewählte Richtung erhalten. Übungsziele außerhalb der Kampfvergütung halten. Bei Abgang Versuch verwerfen.

### Inhaltsbearbeitung

**JADV-125 · Definitionen bearbeiten.** studio nur im Magierkanal verwenden. Autor aus dem Konto ableiten. Arten, Elternketten, Bezüge, typisierte Werte und Verhaltensnamen vor Ersetzen des Entwurfs prüfen. Bei Zugriffsende Arbeitskopie verwerfen und Fenster leeren.

**JADV-126 · Verbundene Regelformulare.** Mit studio rules den verbundenen Entwurf nach Prüfung aller Felder ersetzen. Beide Questenden, Fähigkeitsträger und fünf Ausrüstungsbezüge auflösen. Rezept gegen wiederholten Verkauf und Bosstabelle gegen das gemeinsame Beutemodell prüfen.

**JADV-127 · Isolierte Vorschau und Austausch.** Private Aktionen preview, export, compare und adopt nutzen. Geordnete Blöcke unter aktiver Berechtigung zusammensetzen. Ganzes Paket vor Vergleich prüfen. Übernahme ersetzt nur den Arbeitsentwurf. Keine Serverpfade, Nutzerdaten oder Laufzeitobjekte zulassen.

**JADV-128 · Gemeinsame Aktivierung und Rücknahme.** Änderungen pro Definition und Szenarioschlüssel mit der ursprünglichen Revision abgleichen. Gesamtstand prüfen, Autorenkonto sperren und Verlauf und Auftrag gemeinsam buchen. Konflikte zeigen beide Werte. Rücknahme bleibt bis zur Bestätigung ein Entwurf.

### Referenzspiel und Prüfungen

**JADV-129 · Das Abenteuer auf der Drachenwiese.** Gemeinsame Drachenwiese und persönliche Durchläufe verwenden. Erst die bestätigte Herstellung eines weißen oder grünen Kurzschwerts erfüllt die erste Aufgabe. Ein angerechneter Sieg erlaubt den Abschluss und einen eigenen Rückkehrbesuch. Durchlaufkennung schützt jeden Lohn.

**JADV-130 · Nachvollziehbare Gegenbuchungen.** Private Formulare mit Sitzung, Formularschlüssel und erneuter Adminprüfung verwenden. Nur den genauen Kupferanteil eines Siegs bis 101 vorlegen. Innerhalb von 120 Sekunden Betreiber, Anlass, Figur, Versuch, Guthabenrevision und unverändert ausstehende Stücke prüfen.

**JADV-131 · Kontrollierter Stopp und Wiederanlauf.** Nach Migration vor Öffnung der Zugänge laufende und abgabebereite Durchläufe gegen ihre Fassungen prüfen. Versionsfolge und Auftragsbindung prüfen. Unter der Sitzungssperre ausstehende Gutschriften buchen und sichern, dann Tausch und Werkstatt freigeben. Ein Speicherfehler verhindert die Erfolgsbestätigung.

**JADV-132 · Lastmessung im Rollenspiel.** Temporäre Kopie mit Dorfdiensten und 997 Wachen sowie Bauer, Schmied und Drache nutzen. Testeffekte und Platzierungen außerhalb des ausgelieferten Dienstes halten. Sichtbare Effekte, Positionsfreigaben, Ereignisabonnements und Timer gesondert ausweisen.

**JADV-133 · Lokale Gesamtabnahme.** Je Karte ein gemeinsames aktives Level nutzen. Persönliche Entscheidungen, Besitz, Zugehörigkeit und Vergütung nur berechtigt anzeigen. Verwaltung, Editor und Spielfigur trennen. Private Level, dauerhafte Bosssperren, PvP, Gilden, Schlachtzüge, Auktionen, Post, persönliche Geschäfte und dauerhafte Begleiter bleiben späteren Versionen vorbehalten. Fähigkeitspunkte werden gesammelt. In dieser Version gibt es noch keine Bedienung zum Ausgeben der Punkte. Nur installierte Serverimplementierungen dürfen ausgeführt werden. Jeden Layoutprozess von außen auf 60 Sekunden begrenzen und beide Terminaldeskriptoren auch bei fehlgeschlagenem Start schließen.

### Nachrichtenaustausch

Im Datenbankbetrieb einen eigenen WebSocket unter `/account` verwenden. Browser-Origin und externer Klartextzugriff werden abgewiesen. Jede Binärnachricht enthält genau ein Paket gemäß [account.proto](../protocol/src/main/resources/account.proto) mit höchstens 4096 Bytes je Anfrage oder 262144 je Antwort. Anfragen ab 1 je Verbindung aufsteigend nummerieren. Der Server antwortet mit derselben Nummer oder der Nummer 0 bei unlesbarer Eingabe. Doppelte bekannte Felder, fehlerhaftes UTF-8 und wiederholte IDs werden abgewiesen. Feldnummern stabil halten. Die Wiese behält JSON unter `/play/{name}`.

1. Vor Zugangsdaten `hello` mit Version 1 senden. Nur `ready` erlaubt Kontobefehle und enthält den Registrierungsschalter.
2. `register` oder `login` mit Name und Passwort senden. Registrierung liefert `registered`. Anmeldung liefert `account` oder `offer`. Mit `take` bestätigen oder mit `logout` abbrechen.
3. Schlüssel nur im Speicher halten. `state` liest aktuelle Flags. `password` benötigt bisheriges und neues Passwort. Bei Wechselpflicht nur Wechsel, Status und Abmeldung erlauben. `logout` liefert `signedOut`.
4. Nach Abbruch neu verbinden, Version vereinbaren und `resume` mit bisherigem Schlüssel senden. Bei Erfolg den neuen Schlüssel übernehmen. Bei `expired` alle Sitzungsdaten entfernen. Bei `error` Meldung anzeigen. Schreibaufträge nicht blind wiederholen.
5. Nach dem Pflichtwechsel `roster`, `create` mit Feld 16 wie `roster {name:"Luna" race:"human" vocation:"mage"}` oder `select` mit kanonischer UUID in `roster.selected` senden. Jeder Erfolg liefert `roster` mit eigenen Figuren, Rassen und optional aktueller UUID. Mitgesandte Listen erteilen keine Rechte. Fehlversuche lassen die Auswahl bestehen.
6. `enter` mit gewählter UUID senden, danach `frame` oder `play` mit Feld 17, etwa `play {action:"move" action_id:"abc" x:18 y:15}`. Der Server simuliert mit 20 Hz und liefert Revision, öffentliche Figuren in Metern, Winkel in Grad, Animationszeit in Sekunden und persönliche Rückmeldung. Nur die Serverbindung bestimmt die bewegte Figur. Übernahme und Wiederanschluss liefern die aktive Auswahl. `leave` speichert und führt zur Auswahl zurück.
7. Außerhalb der Welt `prepareDelete` mit `roster.selected` senden. Den zur bestätigten UUID gehörenden Namen anzeigen. `delete` mit exaktem `roster.name` und `roster.selected` senden oder mit `roster` abbrechen. Die Bestätigung verfällt nach 60 Sekunden oder bei Verbindungsabbruch. Der nächste über die Figurenliste verarbeitete Befehl (`roster`, `create`, `select`, `enter`, `journey`, `leave`, `prepareDelete` oder `delete`) verbraucht sie auch bei einem Fehlschlag. Für eine neue Bestätigung `prepareDelete` wiederholen. Figur mit geprüftem Eigentümerschlüssel löschen und Bestand in derselben Transaktion aktualisieren. Position und Gegenstandsaufträge werden automatisch mitgelöscht.

Für `take`, `equip` und `unequip` die Exemplar-UUID in `item` und eine neue `action_id` senden. Play-Felder 11 und 12 enthalten nur freigegebene Stücke und privates Inventar. Figurenfeld 9 enthält eigene angelegte Exemplare oder öffentliche Modellschlüssel anderer Figuren. Ein Bodenstück hat beide Koordinaten. Nur die Aufnahme verlangt eine freie Strecke zum Bodenstück innerhalb von 1,6 m. Bei allen drei Aktionen normalisierte Inventardaten, UTC-Frist, Version und Beleg für das eindeutige Paar aus Figur und Auftragskennung gemeinsam buchen. Der frühere JSON-Schreibzugriff auf ItemStock stammt aus der Zeit vor Schema 13. Schema 14 ergänzt Belege. Ein identischer Auftrag liefert das gespeicherte Ergebnis ohne erneute Änderung. Erst nach Abschluss anzeigen. Nachschub erhält eine neue UUID.

Auf jeder Verbindung bestätigt Play-Feld 14 die zuletzt angewandte Folge (13). Null, Eintritt oder Abweichung fordern die gesamte aktuelle Empfängersicht an. Sonst Figuren nach eindeutigem Anzeigenamen aktualisieren und Namen aus 15 entfernen. Unveränderte Animationen um die Differenz der Serverschritte (18) geteilt durch 20 fortschreiben. Bei 16 Typen und Boden gemeinsam ersetzen, bei 17 getrennt davon die Tasche. Leerer Ersatz leert die jeweilige Liste. Veraltete oder lückenhafte Änderungen verwerfen und vollständige Sicht ohne Wiederholung der Aktion anfordern. Beim Austritt beide Zwischenspeicher leeren.

JavaFX fragt zwei Sekunden nach der letzten Antwort im Leerlauf den Status ab. Eine Bedienaktion entwertet ältere Rückmeldungen. Bei Unterbrechung ruhen Eingaben und eine eigene lokale Frist von 30 Sekunden beginnt. Nur eine neue Verbindung zum selben Ziel darf die Sitzung fortsetzen. Bei Erfolg ersetzt die Antwort Kontodarstellung und Sitzungsschlüssel. Abmelden beendet die Überwachung.

Jede angenommene Wiesenverbindung erhält eine eigene lokale Docking-Verwaltung. Schließen eines Werkzeugs meldet den Spieler nicht ab. Verlassen der Welt beendet die Verwaltung und ihre freien Fenster. Fensterkoordinaten und Menüaktionen gehen nicht an den Server.

Der Client schreibt LayoutSnapshot Version 1 als JSON. Fenster enthalten benannte Hauptbereiche, Teilungen, Gruppen, geordnete Laschenkennungen, Auswahl und freie Fenstergeometrie in logischen Pixeln. Rückkehrpositionen und Anfangsziele erlauben erneutes Andocken. In der Mitte steht ausschließlich das Spiel. Geschlossene Werkzeuge fehlen in der Laschenliste. Inhalte, Meldungen und Anmeldedaten werden nicht gespeichert. In die leere Verwaltung laden und beim normalen Beenden atomar ersetzen.

In der Kontowelt entscheidet das Hindernis, ob Spieler oder andere NPCs anhalten müssen. Beide Sperren vor dem Umschalten gemeinsam prüfen. Bei verzögerter Landung bleibt die letzte Flugposition erhalten. Jeden Schritt gegen Gelände und bewegte Hindernisse prüfen. Patrouillen in leerer Welt anhalten und bei Eintritt Nachschubfristen mit UTC vergleichen.

JADV-50 und JADV-51. Gruppierung und Auswahl bleiben lokal. Die Umgebung nutzt die vollständige freigegebene Sicht. Aufeinanderfolgende ungesendete Bewegungsaufträge durch das letzte Ziel ersetzen. Der vorläufige Ring bleibt bei fremden Antworten bis zur passenden Auftragskennung oder zum Ablauf nach A-26 erhalten. Bestätigte Posen über 50 ms interpolieren.

Die Oberflächentests laufen in eigenen temporären Prozessen. Jeder Treiber bestätigt den Abschluss ausdrücklich vor dem Schließen der Fenster. Bei einem Fehler hält [FxFailure](../client/src/test/java/org/jadv/client/FxFailure.java) die Ursache fest, schließt die Fenster im JavaFX-Thread und fordert das Ende von JavaFX an. Erst nach Rückkehr aus dem Starter meldet der Hauptthread den Fehler. Die Gruppenprüfung wartet auf beide Clients. Spielsitzung, Bewegung und Zielauswahl bleiben unverändert.

JADV-67, A-17 und A-37. Nach direkter Migration ruft Hub vor der Ersteinrichtung Database.retain auf. HikariCP bedient beide Kontoprofile. Jeder Aufruf von Database.transaction leiht eine logische Verbindung exklusiv ohne automatischen Abschluss aus. Bei Erfolg bestätigen, bei Fehler zurückrollen, dann die Verbindung durch Schließen zurückgeben. Keine Anweisung oder Verbindung über den Aufruf hinaus behalten. Hub schließt den Pool nach der letzten Sicherung oder bei Startfehler. Geschlossene Dienste verweigern weitere Transaktionen. Bei H2 hält eine zusätzliche Verbindung die Datei mit WRITE_DELAY=0 bis zum Schließen des Pools geöffnet. PostgreSQL nutzt nur den Pool. Offlineaufrufer ohne retain arbeiten weiter mit direkten Verbindungen.

JADV-68 und A-38. Sessions.login teilt ein faires Semaphor zwischen WebSockets und HTTP. Eine zweite Grenze beschränkt die Gesamtzahl der Versuche im Dienst. Accounts.prove liest Kontoschlüssel und gesalzenen Prüfwert, beendet die Transaktion und prüft dann das Passwort ohne Sitzungssperre. Unter derselben Sperre wie Kontoänderungen prüft Sessions.admit den Stoppzustand, abgelaufene Sitzungen und das aktuelle aktive Konto mit unverändertem Prüfwert. Erst dann entsteht eine Sitzung oder ein Angebot für genau den bisherigen Zugriff. Beide enthalten keinen Prüfwert. Bei jedem Ausgang die Plätze freigeben. Registrierung und Passwortwechsel führen Schreibzugriff und Passwortberechnung weiterhin unter der Sitzungssperre aus.

JADV-69, A-39. AccountConnection.endpoint zerlegt die Eingabe und verwendet dieselbe Prüfung wie der direkte Verbindungsaufbau. Nur ein Fehler in diesem Schritt führt zum Adresshinweis. Scheitert die Verbindung danach, erscheint wieder das Formular. Die gespeicherte Adresse bleibt erhalten. Der Client sendet das Passwort nicht selbständig erneut.

Terrain kapselt Rasterabfragen. MapData behält die Grenzen des kleinen Dateiformats. ChunkMap erzeugt je Fehlzugriff eine Seite aus absoluten Koordinaten der Serverquelle. Verdrängung löscht nur abgeleitete Daten. SpatialIndex ordnet Kennungen Abschnitten zu und vergleicht Entfernungen mit Math.hypot nur in betroffenen Abschnitten. Eine Änderung entfernt die alte Zuordnung vor Eintrag der neuen Position. Das Referenzlayout liegt ausschließlich im Servermodul.

Schema 6. Die einzige Zeile in game_world.realm speichert die geprüfte level_id. Die Sitzungsverwaltung erzeugt die zugehörige Party und führt ihren räumlichen Index nach jedem Schritt nach. Referenzstart ist 17,5 / 15, die Patrouille beginnt bei 120 / 12. Die Wegsuche speichert nur erreichte Halbmeterschritte. Sie prüft zusätzlich Sprünge von acht Metern je Achse, auch diagonal, und prüft beim Gehen die ganze überstrichene Fläche erneut. Ein neues Hindernis kann eine neue Suche auslösen.

Roster-Feld 6 nennt das Kontolevel. Eine Anfrage kann beide endlichen Kamerakoordinaten in Play-Feld 19 und 20 setzen, etwa play {base:7 camera_x:120 camera_y:12}. Zum Folgen beide weglassen. Der Server begrenzt das Fenster auf die Karte. Play-Feld 21 liefert ein TerrainWindow mit left und top in Metern und 9.216 Zeichen in aufsteigender y-Reihenfolge. Der Empfänger ersetzt sein einziges Fenster. Bei unveränderter Ansicht entfällt Feld 21 bis zur nächsten Ausgangssicht. Ein Fragezeichen enthält keine Geländedaten. Feld 4 von TerrainWindow kennzeichnet erinnerte Zellen in Indexreihenfolge ab dem niedrigsten Bit jedes Bytes. Fehlende obere Bytes zählen als null. Der Server filtert nach persönlichem Wissen vor der Auswertung der freien Kamera.

JADV-55 und JADV-56. Sight berechnet das Quadrat der Sehstärke und das Produkt aus Größe und quadrierter Sichtbarkeit vorab. Bei Größe G in mm und Prozentwerten S und F von 1 bis 1000 gilt für quadrierte Meterabstände die Grenze max(4, G × S² × F² / 288000000). Bei maximal 100000 mm entstehen vor der Division höchstens 10¹⁷, passend in einen vorzeichenbehafteten long. Die Bewegung behält ihre kontinuierlichen Koordinaten. An Ecken müssen beide Nachbarfelder durchsichtig sein. Ein sperrendes Feld selbst kann entdeckt werden. Sein Inhalt und dahinterliegende Felder bleiben verborgen. Verdeckung siehe A-30.

Nur im Kontospiel. Perception filtert pro Empfänger, bevor Updates die Antworten vergleicht. Die Revision zählt Ansichten dieses Empfängers. Jede Ansicht prüft Positionen und Geländestand. Bei Stillstand gelten Beobachtungen innerhalb eines 100-ms-Intervalls weiter. Bewegung, Geländeänderung, Ausrüstung, Aufnahme oder Austritt wirken auch innerhalb dieses Intervalls auf die nächste Projektion. Nur die eigene Figur erhält die Zielfelder 7 und 8. Bei Detailverlust verschwinden bisheriger Name und Ausrüstung. Anonyme Namen enthalten eine persönliche laufende Nummer. Schlüssel mit view- dienen nur der Anzeige. Weder sie noch worn- erteilen Besitzrechte. Der Server prüft Sicht bei Auswahl und Ankunft.

JADV-43 und JADV-57. Jede Kontodatenbank hat ein Hauptlevel. Jedes geladene lokale Level hat eine aktive Instanz mit gemeinsamer Datenhaltung nach JADV-87. Knowledge beobachtet Feldmitten während der Reise jeden zweiten Simulationsschritt sowie bei Eintritt, Ankunft und Geländeänderung. Feste Formen der Wiese verwenden ihren Umriss im Meterraster. Eine Seite enthält 32 × 32 Zeichen. Ihr Schlüssel ist 1024 mal Seitenzeile plus Seitenspalte. Nur geänderte Seiten gehen in die Positionstransaktion ein. Nach erfolgreichem Abschluss löscht die Sitzung deren Änderungsmarkierung. Kameraanfragen lesen nur bekannte Felder. Figuren, Angebote und Fristen gelangen nie in den Seitenspeicher.

Der Kontoclient erhält beide Gelände über TerrainWindow. Landscape baut betroffene Geometrieblöcke neu und tönt alle Flächen eines erinnerten Felds. Explorer verwendet denselben Ausschnitt und dieselbe Palette mit Norden oben. Docking speichert nur die Anordnung. meadow.json, meadow-starts.json und spawns.json liegen in den Serverressourcen. Beim getrennten Bau liest das Weltmodul sie nur als Testressourcen. Das lokale Profilprotokoll liefert seine Karte bei der Anmeldung.

JADV-58. Die Wegsuche im Kontospiel liest Knowledge.routeMap. Unbekannte Zellen gelten vorläufig als frei. Nur entdeckte feste Objekte der Wiese und eine sichtbare blockierende Patrouille gehen in den Plan ein. Nach neuer Sperre oder Wechsel des Abschnitts die nächste Teilstrecke prüfen. Mit dem eigenen Wissen neu planen. Body.advance prüft die tatsächliche Bewegung immer gegen die verbindliche Welt. Ein zweiter Fehlversuch vom selben Punkt beendet die Reise. Keine Wegpunktliste und kein verborgener Grund gehen über die Verbindung.

JADV-59. Kontofeld 18 trägt eine getrennte google.protobuf.Struct für die Operation wizard. Eine aktive Spielverbindung in der Welt muss den Zugriff ausdrücklich einschalten. Sessions prüft bei jedem Auftrag die aktuelle Datenbankrolle unter derselben Sperre wie den Rechteentzug. Ausschalten, Verlassen, Abbruch und Übernahme beenden den Modus. Inspektionsantworten gelangen nie in die Spielfolge. Objektseiten lassen persönlichen Besitz und Anmeldenamen weg. Das Gesamtgelände entsteht aus unabhängigen Abrufen. Bewegung kann dabei weiterlaufen.

Das Magierbit in frame-Antworten steuert das Menü. Die Sitzung hält den Hinweis und aktualisiert ihn bei Rollenwechsel. Der Server liest das Konto weiterhin bei jedem Sonderauftrag. WizardWindow hält die Zusatzdaten und ignoriert verspätete Antworten nach dem Schließen. Die gemeinsame Verbindung ordnet die Aufträge. Vom Gesamtladen ist jeweils nur eine Anfrage unterwegs.

JADV-60. Unter der Sitzungssperre prüft Party einen Vorschlag ohne Änderung des laufenden Zustands. Possessions schreibt Position, Patrouillenzentrum oder versionierten Bestand mit dem Protokolleintrag in einer Transaktion. Erst danach Figur, Index oder Stück aktualisieren und veraltete Wege löschen. Teleport erlaubt Überlappung mit Spielern. Ein neues Patrouillenzentrum muss alle Spielerkörper freilassen. Kein Eingriff kann ein Stück in persönlichem Besitz bewegen. Beim ersten Laden gilt das gespeicherte Patrouillenzentrum.

JADV-61 und A-33. GroundDraft hält je Feld den letzten Ersatz im lokalen Entwurf. Ein Rechteck bildet einen Schritt. Vor einer Änderung am Verlauf den ganzen Strich prüfen. Der lokale PartDraft verwendet dieselben Grenzen und Pinselprüfungen mit eigenem Verlauf für Dateiobjekte und Ziehen. GroundBrushes zeichnet in beiden Werkzeugen dieselben vier Vorschauen.

JADV-61 und JADV-62. Editions löst das mehrfach verwendete Brückenbauteil zur Karte und weiter zum künftigen Level auf. Die Wiese nutzt ein einzelnes Bauteil. Die laufende Instanz hat unabhängige Änderungen. Eine globale Versionsnummer ordnet alle Übernahmen einschließlich Rücknahmen. Änderungen eines übergeordneten Feldes zählen für abhängige Ziele. Unter der Sitzungssperre unveränderte Felder ausnehmen, alle betroffenen Quadrate gegen jeden aktiven Spielerkreis testen und die vorgesehenen Standorte prüfen. Start, NPC und Patrouillenzentrum, Bodenstücke und Nachschubstellen müssen gültig bleiben. Erst nach Speicherung einer Vergleichszeile mit Urheber, Zeit und Beschreibung veröffentlichen. Nur Änderungen am laufenden Spiel erneuern die Sicht. Die Rücknahme eines Schritts ist eine neue Version und berücksichtigt spätere Änderungen.

JADV-63 und A-34. Eine Codeeinheit im privaten Bereich U+E000 bis U+F8FF je serverdefinierter Version verwenden. Die Kennung ist innerhalb dieses Bestands eindeutig. Definitionen vor Änderungen und Beobachtungen in Reihenfolge laden. Bearbeitungen prüfen die zugeteilte Kennung. Body liest das Tempo vor dem Schritt bei 20 Hz. Navigation und Sight erfragen Begehbarkeit und Durchlässigkeit getrennt. Höhe hat keine physische Wirkung. Eine neue Typversion ergänzt nur eine Definition.

JADV-64 und A-35. Höchstens einen Upload je Aktivierung vorhalten. Vor dem Eintragen der genauen Bytes mit Nachweis PNG-Struktur, Blockprüfsummen, Maße und Dekodierung prüfen. Geländetypen verweisen auf SHA-256. Die Operation resource verlangt das Zeichen im jüngsten persönlichen Ausschnitt oder einen aktiven Magier. Sie liefert öffentliche Eigenschaften oder passenden Inhalt ohne private Belege. Ein Cachetreffer muss Prüfsumme und Dekodierung bestehen.

Materials löst öffentliche Versionen je Anmeldung außerhalb des FX-Threads auf. Der Magier hält einen getrennten Katalog. Landscape zeichnet jeden sichtbaren Achtmeterblock mit einem Texturatlas mit Rand. Es verwendet 32 × 32 Bildpunkte je eigenem Feld, mischt Transparenz über der Grundfarbe und tönt erinnerte Flächen. Explorer nutzt dieselbe RGB-Grundfarbe.

JADV-65. Die Kontoverwaltung führt die letzte Sicherung unter derselben Sperre wie Spielzugriffe aus. Nach erfolgreicher Transaktion Sitzungen und Übernahmeangebote verwerfen, neue Verbindungen und Anmeldungen sperren und Schließen mit Code 1001 anfordern. Auch bei fehlender HTTP-Bestätigung das Beenden an Quarkus übergeben.

JADV-57 und JADV-65. Für die persönliche Sicht unter Last ortsfeste Bewohner getrennt indizieren und den Bodenindex aus dem bestätigten Bestand ableiten. Bei Bestandswechsel neu aufbauen. Ausrüstung, Licht und Patrouille unabhängig einbeziehen. Nach der Radiusprüfung die vollständigen Sichtregeln einschließlich Austrittstoleranz anwenden. Seitenübergreifend höchstens die 128 nächsten sichtbaren Bodenstücke übertragen, bei gleicher Entfernung nach Kennung sortieren. Das Leuchtfeuer hat einen eigenen Platz. Für große Level 128 Sichtmasken nach Seite und aktuellem Geländestand vorhalten. Bei gleichem Speicherplatz verdrängt die neue Seite die alte.

JADV-43 und JADV-66. Ein bestätigter Teleport ändert den Standort sofort. Die Beobachtungen dort werden mit der nächsten erfolgreichen Sicherung dauerhaft. Nach einem Absturz kann der Wiedereintritt den Zielort erneut aufdecken. Gespeicherte Seiten vor dem Eintritt vergleichen. Laufende Sitzungen sind prozesslokal. Absolute UTC-Fristen laufen während des Stillstands weiter.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](ARCHITECTURE.md) · [![DE](images/de.png) Deutsch](ARCHITECTURE_de.md)
