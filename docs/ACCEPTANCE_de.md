[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Dokumentation](README_de.md)

# Abnahme

## P212 Server und Spielvertrag prüfen

```sh
./mvnw -B -ntp clean package
```

Im Maven-Reaktor erscheinen `jadventure-v2`, `protocol` und `server`.
Der Build ruft `protoc` auf. Der
[GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java)
prüft den vorhandenen Binärrahmen und unterscheidet leere von fehlenden Play-Nachrichten.
Den Listener lokal starten, HTTP 404 auf `/`, `/account` und `/play/Robin`
 prüfen und den Prozess beenden.
[Betrieb](OPERATIONS_de.md) · [JADV-206](SPECIFICATION_de.md#v2-servergrundlage)

## P215 Spieler-JSON-Rundlauf prüfen

Im Projektverzeichnis `./mvnw -B -ntp -pl server -am -Dtest=PersistenceTest test`
ausführen. Zehn [Tests](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java)
müssen bestehen, einschließlich der beiden Kopierprüfungen in P216.
Beim Speichern von `Pangadil` ergibt sich `player/pangadil`.
Beim Laden dieser Adresse als `GameObject` entsteht der konkrete Spieler mit
dem Trankstapel `3/20`. Das Inventar enthält einen über seinen Klassennamen
erkannten Untertyp. Ein `SuperPlayer` nutzt dieselbe Adressregel und wird als
`SuperPlayer` wiederhergestellt. Speichern ohne ID-Regel führt zu `Object cannot be saved`
und schreibt keine Datei. Ein älterer Spielersnapshot mit `id`-Feld und ein
separater Snapshot `item/schwert` bleiben lesbar. Die Tests prüfen auch eine
fehlende ID, eine unpassende Zuweisung, nicht passende oder fehlende Klassen,
einen ungültigen Stapel und einen Dateizugriff ohne konfiguriertes Verzeichnis.

Den fertig gebauten Server wie in P212 starten, zuerst mit
Standardeinstellungen und dann mit einem temporären Verzeichnis für
`-Djadventure.v2.persistence.directory`. Beide Starts müssen mit dem
injizierten Speicher gelingen.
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

---

[English](ACCEPTANCE.md) · [Deutsch](ACCEPTANCE_de.md) · [Dokumentation](README_de.md)
