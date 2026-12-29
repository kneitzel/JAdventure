[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Dokumentation](README_de.md)

# Entwicklung

## Inhalt

1. [Build und Protokollgenerierung](#build-und-protokollgenerierung)
2. [Spieler und Inventar als JSON speichern](#spieler-und-inventar-als-json-speichern)
3. [Spielobjekt im Speicher kopieren](#spielobjekt-im-speicher-kopieren)
4. [Prüfungen](#prüfungen)

## Build und Protokollgenerierung

Im Projektverzeichnis
`./mvnw -B -ntp clean package` ausführen.
[`account.proto`](../protocol/src/main/resources/account.proto)
beschreibt das Konto- und Spielprotokoll. Das Maven-Plugin führt
`protoc` im Modul `server` aus.
Die Java-Ausgabe liegt in
`server/target/generated-sources/protobuf`.
Das Protobuf-Paket `org.jadv.protocol`
bleibt erhalten. Für Änderungen am Drahtvertrag müssen Sender und Empfänger die neue Fassung unterstützen. Die Drahtversion 3 ist von der Maven-Version unabhängig.
[JADV-206](SPECIFICATION_de.md#v2-servergrundlage)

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
löst den gespeicherten Namen im Klassenpfad der JVM-Anwendung auf.
Die konkrete Klasse muss zum erwarteten Typ passen und einen öffentlichen
Konstruktor mit einem [`Attributes`](../server/src/main/java/de/jadventure/model/world/Attributes.java)-Argument haben.
Der Konstruktor liest seine eigenen Felder. `Player` ruft für die
gemeinsamen Felder `super(attributes)` auf. Das Inventar und seine Einträge
werden genauso aufgelöst. Eine umbenannte Java-Klasse braucht eine
Zuordnung für ihren bisherigen gespeicherten Namen.

Der [Quarkus-Bootstrap](../server/src/main/java/de/jadventure/bootstrap/PersistenceBeans.java)
injiziert den Dateispeicher beim Start in die Persistenz-Bean. Servercode
kann `Persistence` injizieren. Für den Dateiadapter
`jadventure.v2.persistence.directory` auf ein vorhandenes beschreibbares
Verzeichnis setzen. Ohne die Einstellung startet der HTTP-Listener und
eine Dateioperation meldet das fehlende Verzeichnis.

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

## Prüfungen

```sh
python3 scripts/check-docs.py
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
```

[Abnahmeschritte](ACCEPTANCE_de.md)

---

[English](DEVELOPMENT.md) · [Deutsch](DEVELOPMENT_de.md) · [Dokumentation](README_de.md)
