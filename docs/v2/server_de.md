[![UK](../images/uk.png) English](server.md) · [![DE](../images/de.png) Deutsch](server_de.md) · [Übersicht](../README_de.md)

# JAdventure-V2-Server

## Protokollklassen generieren

Das Maven-Modul `game-server-v2` baut `de.jadventure:game-server:2.0.0-SNAPSHOT`. Im JAdventure-Projektverzeichnis den Maven Wrapper mit JDK 25 ausführen. [Server-POM](../../game-server-v2/pom.xml) · [Eltern-POM](../../pom.xml)

```sh
./mvnw -B -ntp -pl game-server-v2 -am clean generate-sources
```

| Schritt | Eingabe oder Ausgabe |
| --- | --- |
| Schema auswählen | Das Server-POM löst `../protocol/src/main/resources` vom Modulverzeichnis aus auf und wählt ausschließlich `account.proto` aus. Das Schema importiert `google/protobuf/struct.proto` aus den Protobuf-Werkzeugen. |
| Java generieren | `io.github.ascopes:protobuf-maven-plugin:5.1.11` führt sein Ziel `generate` in `generate-sources` aus. Die Eigenschaft `protobuf.version` im Eltern-POM legt `protoc` 4.35.0 und die Serverlaufzeit `protobuf-java` 4.35.0 fest. Maven löst Werkzeuge und Abhängigkeiten auf. |
| Kompilieren | Das Plugin registriert `game-server-v2/target/generated-sources/protobuf/` als Java-Quellverzeichnis. Die Schemaoption `java_package` legt die Klassen unter `de.jadventure.facade.game.client.protocol` ab. Mit `java_multiple_files = true` erhalten Typen wie `Account`, `Transport`, `Roster` und `Play` eigene Dateien. `AccountProtocol` enthält den Dateideskriptor. Die Protobuf-Nachrichtennamen behalten den Namensraum `org.jadv.protocol`. |

Bei einer Vertragsänderung das gemeinsame [Schema](../../protocol/src/main/resources/account.proto) bearbeiten und die Generierung erneut ausführen. Maven erzeugt die Java-Dateien unter `target/` aus dieser Eingabe neu. Feldnummern, Feldpräsenz und Kompatibilität mit dem bestehenden Protokollcodec sowie die [Versionsregel](protocol_de.md#geltungsbereich-und-versionen) prüfen. Das Servermodul liest das Schema aus demselben Checkout.

## Generierten Vertrag prüfen

Im selben Verzeichnis beide V2-Module zusammen mit den bestehenden Protokolltests bauen.

```sh
./mvnw -B -ntp -pl protocol,client-v2,game-server-v2 -am clean package
```

`protoc`, die Java-Kompilierung und `GeneratedContractTest` müssen erfolgreich durchlaufen. Der Test dekodiert die v3-Referenznachricht, prüft den Protobuf-Namen `org.jadv.protocol.Account`, erkennt das vorhandene leere `Play`, reproduziert die ausgewählten Bytes und prüft, dass `Play` nach dem Entfernen als abwesend erkannt wird. Wenn die Generierung fehlschlägt, vor dem erneuten Kompilieren die Maven-Abhängigkeiten und den Schemapfad im Server-POM prüfen. [Generierter Vertragstest](../../game-server-v2/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) · [P212](../ACCEPTANCE_de.md#p212-v2-server-und-spielvertrag-prüfen)

Das Paket enthält den lokalen Quarkus-HTTP-Start. In diesem Stand hat der Server weder Spielendpunkt noch Persistenz. Die [lokale Startprüfung](../OPERATIONS_de.md#getrennte-prozesse) verwendet den Listener auf `127.0.0.1:8790`. [Serverkonfiguration](../../game-server-v2/src/main/resources/application.properties) · [Clientstand](client_de.md) · [JADV-206](../SPECIFICATION_de.md#v2-servergrundlage)

---

[Übersicht](../README_de.md) · [![UK](../images/uk.png) English](server.md) · [![DE](../images/de.png) Deutsch](server_de.md)
