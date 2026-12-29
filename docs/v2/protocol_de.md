[![UK](../images/uk.png) English](protocol.md) · [![DE](../images/de.png) Deutsch](protocol_de.md) · [Übersicht](../README_de.md)

# JAdventure-V2-Protokoll

## Geltungsbereich und Versionen

Das bestehende Kontoprotokoll ist die Grundlage für die V2-Typgenerierung. Seine binäre WebSocket-Verbindung läuft im Datenbankmodus über `/account`. Die lokale Demo verwendet einen eigenen JSON-Text-WebSocket unter `/play/{name}`. Beide Endpunkte laufen derzeit im bestehenden Server. Der V2-Server startet einen lokalen HTTP-Listener. Der V2-Client besteht derzeit aus seinem Maven-POM. [Server](server_de.md) · [Client](client_de.md) · [Verbindungsablauf der Demo](../ARCHITECTURE_de.md#verbindungsablauf)

`de.jadventure:client` und `de.jadventure:game-server` beginnen jeweils bei `2.0.0-SNAPSHOT`. Die Patchstände von Client und Server können sich innerhalb einer Major/Minor-Linie unabhängig entwickeln. Jeder Client-Patch dieser Linie muss mit jedem Server-Patch derselben Linie zusammenarbeiten. Änderungen an Nachrichtengrenzen, Richtung oder Feldbedeutung erfordern eine neue Major/Minor-Linie. Sobald die V2-Verbindung existiert, vor einer Patch-Freigabe gemischte Patchstände in beiden Richtungen prüfen. Die ganzzahlige Drahtversion des Kontoprotokolls ist derzeit `3` und wird unabhängig von den Maven-Versionen verwaltet. [JADV-206](../SPECIFICATION_de.md#v2-servergrundlage)

## Binäre Nachrichten und Verhandlung

[account.proto](../../protocol/src/main/resources/account.proto) definiert die proto3-Nachrichten in `org.jadv.protocol`. Eine vollständige binäre WebSocket-Nachricht enthält einen `Transport` mit genau einem `content`-Feld. WebSocket-Fragmente werden vor dem Dekodieren zusammengesetzt. `Account` liegt in `request`, `response` oder `update` oder wird aus Übertragungsblöcken zusammengesetzt. Die Transportfelder 1–18 sind reserviert. Die Felder 19 und 20 bezeichnen den Besuch und seine Berechtigungsgeneration (`release`) auf dieser Verbindung. Ein neuer Besuch erhöht die Besuchsnummer und beginnt mit Release 1. Ein Widerruf innerhalb eines Besuchs erhöht dessen Release. [Wire-Codec](../../protocol/src/main/java/org/jadv/protocol/codec/Wire.java)

Den nativen WebSocket-Zugang ohne `Origin`-Header verwenden. Unverschlüsselte Verbindungen sind auf Loopback beschränkt. Vor Zugangsdaten ein `hello` mit Besuch und Release null senden. Das Feld `major` muss 3 sein. Pflichtbits sind `1` (Zuordnung von Antworten), `2` (Übertragungen), `4` (Berechtigungsgenerationen), `16` (Geländeänderungen) und `32` (Objektänderungen). Bit `8` wählt Push bei der Verhandlung. Eine inkompatible Begrüßung verhindert den Zutritt. Der Server bestätigt den Modus und meldet in `ready`, ob Registrierung möglich ist. [Server-Peer](../../server/src/main/java/org/jadv/server/adapter/socket/Peer.java) · [Nachrichtenaustausch](../ARCHITECTURE_de.md#nachrichtenaustausch)

| Transportfeld | Richtung | Bedeutung |
| --- | --- | --- |
| `hello` (21), `ready` (22) | Client → Server, Server → Client | Begrüßung und Einigung ohne Zugangsdaten. |
| `request` (23), `response` (24) | Client → Server, Server → Client | Konto-Anfragenummer 1 für die Verhandlung reservieren. Ab 2 streng aufsteigende Nummern senden. Antworten führen dieselbe Nummer. |
| `update` (25) | Server → Client | Unaufgefordert gesendete persönliche Ansicht mit Konto-Anfragenummer 0. |
| `applied` (26), `rebuild` (27) | Client → Server | Übernommene Push-Sequenzen kumulativ bestätigen oder bei fehlender Basis eine vollständige Ansicht anfordern. |
| `withdraw` (28) | Server → Client | Berechtigungsstand entziehen. Werte sind 0 neuer Besuch, 1 Ansicht, 2 Sitzung, 3 Editor, 4 Gruppe, 5 Editor und Gruppe, 6 automatische Verlegung mit separater Figurenlisten-Antwort. |
| `ping` (29), `pong` (30) | In beide Richtungen | Prüfung der Verbindung mit demselben Wert in der Antwort. |
| `start` (31), `block` (32), `finish` (33) | Server → Client | Eine größere Kontoantwort oder Aktualisierung ankündigen, zusammensetzen und abschließen. |

## Konto- und Spielnachrichten

`Account` enthält Anfragenummer (1), Drahtversion (2), Operation (3), Login, Passwort, Ersatzpasswort und Token (4–7), Rückmeldung und Flags (8–11) sowie die Nutzdaten `Roster` (16), `Play` (17) und `special` (18). `special` ist ein Protobuf-`Struct`, dessen Schlüssel und erlaubte Werte von der Operation abhängen, etwa `dialogue`, `resource` oder `wizard`. Der Server prüft jede Operation in der aktuellen Sitzung. Zugangsdaten und Sitzungstoken gehören nie ins Log. [Account-Codec](../../protocol/src/main/java/org/jadv/protocol/codec/AccountPacket.java) · [Verarbeitung der Kontooperationen](../../server/src/main/java/org/jadv/server/adapter/socket/AccountSocket.java)

1. Nach der Verhandlung bei freigeschalteter Registrierung `register` oder zur Anmeldung `login` mit Zugangsdaten senden. Die Anmeldung kann eine Sitzung eröffnen, eine Übernahme anbieten oder ein Reiseziel zurückgeben. Eine angebotene Übernahme mit der Kontooperation `take` bestätigen. Einen verlangten Passwortwechsel vor dem Spieleintritt ausführen.
2. Für die eigenen Figuren `roster`, `create` und `select` verwenden. Die Figurenliste enthält Figuren und Völker, die UUID der ausgewählten Figur und ein optionales Limit (Feld 8, Standardwert 5 bei fehlendem Feld). `enter` mit der ausgewählten UUID senden. Der Server bindet die Steuerung der Figur an die Verbindung.
3. Mit `frame` eine Ansicht anfordern oder mit `play` eine Spielabsicht senden. Spielaktionen wie `take` zum Aufheben eines Gegenstands stehen in `Play.action`. `leave` kehrt zur Auswahl zurück. `logout` beendet die Sitzung.
4. Nach Verbindungsabbruch erneut verhandeln und mit dem im Speicher gehaltenen Token `resume` senden. Bei einem aktiven Besuch wird das Token erneuert. Nach Ablauf den Sitzungszustand verwerfen. Vor dem Wiederholen eines Schreibbefehls die verlorene Inventarbestätigung über den ursprünglichen Auftragsschlüssel abrufen. [Sitzungsablauf und Bestätigungen](../ARCHITECTURE_de.md#nachrichtenaustausch)

| Play-Felder | Bedeutung |
| --- | --- |
| 1–5, 19–20 | Absicht, Aktions-ID, Gegenstand und Zielkoordinaten sowie optionale Kamerakoordinaten. Koordinaten sind Gleitkommazahlen doppelter Genauigkeit in Metern. |
| 6–9, 13–14, 18 | Weltrevision, Gangart, Hinweis und Antwort-ID, Ansichtssequenz und Basis sowie Simulationsschritt. Das bestehende Kontospiel läuft mit 20 Hz. |
| 10–12, 15–17, 27 | Ansichten von Figuren und Gegenständen, private IDs getragener Gegenstände, entfernte Figuren, Änderungsflags und endgültig entfernte Gegenstände. Ein Ersatzdatensatz aktualisiert den Ort eines Gegenstands anhand seiner ID. Ein endgültig entfernter Gegenstand entfällt an allen Orten. Übertragen wird nur die freigegebene Ansicht des Empfängers. Blickrichtungen werden in Grad und verstrichene Animationszeit in Sekunden angegeben. |
| 22–24 | Optionale erwartete oder aktuelle private Inventarrevision, optionale Abfrage einer Bestätigung in einer Frame-Anfrage und historisches Inventarergebnis in der Antwort. Das Ergebnis ist von der aktuellen Ansicht getrennt und enthält seine Zeit in UTC-Millisekunden. |
| 25–26 | Geländeänderung in der Antwort und optionaler Abruf eigener Gelände-Erinnerungen in einer Frame-Anfrage. Das Gelände verwendet gepackte Koordinaten, zeilenweise angeordnete Symbole und Masken für ein Fenster von 96 × 96 Feldern. |
| 28–29 | Serverfreigabe zur freiwilligen Rückkehr und vollständige persönliche Liste der Auftragshinweise mit bis zu 20 Einträgen. |

Feld 21 von `Play` ist reserviert. Das [Schema](../../protocol/src/main/resources/account.proto) enthält die eingebetteten Nachrichten und ihre stabilen Feldnummern. Der [Play-Codec](../../protocol/src/main/java/org/jadv/protocol/codec/Play.java) prüft Richtung, Feldpräsenz, Wertebereiche und Strukturgrenzen. Optionale Werte müssen als vorhanden erkennbar bleiben, wenn ihr Standardwert eine andere Bedeutung hat. Eine Figur kann als anonyme Erscheinung mit eigener Beobachtungsnummer übertragen werden. Ausrüstungsschlüssel anderer Figuren dienen ausschließlich der Darstellung.

## Wiederaufbau der Ansicht und Nachrichtengrenzen

Im Pull-Modus die letzte übernommene `Play.sequence` als `Play.base` zurücksenden. Beim Eintritt sowie bei Basis null oder einer abweichenden Basis enthält die nächste reguläre Antwort eine vollständige Ansicht mit Basis null. Im Push-Modus nennt eine Änderung die zuvor ausgegebene Sequenz. Die höchste übernommene Sequenz mit `applied` bestätigen und bei fehlender Basis `rebuild` verwenden. Eine frische Basis ersetzt die lokale Ansicht. Änderungen nur gemeinsam innerhalb des aktuellen Besuchs und Releases übernehmen. Beim Widerruf die betroffenen veralteten Daten verwerfen. Ansichtssequenz, Konto-Anfragenummer und dauerhafte Aktions-ID haben unterschiedliche Aufgaben. [Rekonstruktion der Ansicht](../../protocol/src/main/java/org/jadv/protocol/sync/Updates.java) · [JADV-137 und JADV-151](../ARCHITECTURE_de.md#nachrichtenaustausch)

Eine Anfrage darf bis zu 4.096 Byte `Account` und einschließlich `Transport` bis zu 4.160 Byte umfassen. Eine vollständige binäre WebSocket-Nachricht ist auf 256 KiB begrenzt. Eine direkt eingebettete Kontoantwort oder Aktualisierung enthält bis zu 32 KiB Nutzdaten. Für eine größere Antwort folgen auf `start` mit der exakten Größe (32.769–262.144 Byte) geordnete `block`-Nachrichten mit Index ab null (jeweils bis zu 32 KiB) und `finish`. Die Transfer-ID entspricht der Anfragenummer oder bei einer Aktualisierung null. Erst nach vollständigem Zusammenbau und Prüfung im aktuellen Berechtigungsstand übernehmen. Bei Fehlern unvollständige Daten verwerfen. [Empfänger für Übertragungen](../../protocol/src/main/java/org/jadv/protocol/connection/Transfers.java)

Der bestehende Empfänger weist fehlerhafte Kodierung, doppelte bekannte Einzelfelder, falsche Richtungen und veraltete Anfragenummern zurück. Gültig kodierte unbekannte optionale Felder überspringt er dort, wo der Codec dies zulässt. Die generierten Java-Parser liefern die Nachrichtenstruktur. Der Adapter muss Transportgrenzen, Reihenfolge, Richtung, Berechtigungen und die strengeren Dekodierregeln der Anwendung durchsetzen. [Wire-Tests](../../protocol/src/test/java/org/jadv/protocol/codec/WireTest.java)

## Referenznachricht

Die Prüfnachricht kodiert den inneren `Account` mit Anfrage 1, Version 3, Operation `frame` und vorhandenem, leerem `Play`. Das letzte Byte gibt Feld 17 eine Nutzdatenlänge von null. Fehlt `Play`, entfallen sowohl Feldkennung als auch Länge. Die Anfrage 1 veranschaulicht hier die Serialisierung und ist im laufenden Austausch reserviert.

```text
080110031a056672616d658a0100
```

[Generierter Vertragstest](../../game-server-v2/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) · [P212](../ACCEPTANCE_de.md#p212-v2-server-und-spielvertrag-prüfen)

---

[Übersicht](../README_de.md) · [![UK](../images/uk.png) English](protocol.md) · [![DE](../images/de.png) Deutsch](protocol_de.md)
