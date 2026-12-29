[English](SPECIFICATION.md) · [Deutsch](SPECIFICATION_de.md) · [Dokumentation](README_de.md)

# Spezifikation

## Architekturentscheidungen

| Grenze | Entscheidung | Folge |
| --- | --- | --- |
| Protokoll und Server | Das Schema liegt in `protocol` und `server` erzeugt die Java-Typen. | Beide nutzen dasselbe Schema mit versionierten Feldnummern und beim Build erzeugten Java-Typen. |
| Fachobjekte und Speicher | Die Persistenz stellt Objekte beim Laden und Kopieren aus Attribut-Maps wieder her. Für Dateioperationen stellt der Bootstrap den Speicher-Port bereit. | Fachklassen erstellen Attribut-Maps und der JSON-Adapter liest und schreibt Dateien anhand ihrer Adresse. |

## Funktionale Spezifikation

### V2-Servergrundlage

Entwickler bauen den Quarkus-Server aus einer lokalen Schemaquelle und starten seinen HTTP-Listener. Servercode kann über die injizierbare Persistenz einen Spieler mit Inventar als JSON speichern und wieder laden oder direkt im Speicher kopieren.

| Regel | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| JADV-206 | Das Projekt bauen und den Server starten. | Das Projekt `de.jadventure:jadventure-v2` baut die Module `protocol` und `server` auf `2.0.0-SNAPSHOT`. Der Server erzeugt Java-Typen aus `protocol/src/main/resources/account.proto`. Das Schema behält Paket, Feldnummern und Drahtversion 3 bei. Der Server stellt lokal einen HTTP-Listener bereit. |
| JADV-209 | Ein V2-Spielobjekt im isolierten Dateibeispiel speichern und erneut laden. | Name und optionale Stapelgröße in der Form `count/maxCount` bleiben erhalten. Spieler behalten außerdem das geordnete eingebettete Inventar. Beim separaten Speichern eines Objekts ergibt sich die Snapshot-ID aus der ersten passenden Typregel und seinem Zustand. `Player` und seine Unterklassen verwenden `player/` gefolgt vom kleingeschriebenen Namen. Separates Speichern ohne passende ID-Regel wird abgewiesen. Jede Map speichert ihren vollständigen Java-Klassennamen in `class`. Beim Laden wählt die ID den Snapshot und der gespeicherte Klassenname den öffentlichen Attributkonstruktor eines passenden Spielobjekts im Klassenpfad der JVM-Anwendung. Eine unbekannte oder unpassende Klasse oder ein ungültiger Stapel verhindert die Wiederherstellung. Der Quarkus-Server injiziert den konfigurierten Dateispeicher in die Persistenz. |
| JADV-210 | Ein vorhandenes V2-Spielobjekt im Speicher kopieren. | Die Kopie behält die konkrete Klasse und den in der Attribut-Map erfassten Zustand. Das Wurzelobjekt und jedes eingebettete Objekt werden neu erzeugt. Die Reihenfolge in Sammlungen bleibt erhalten. Die Kopie benötigt weder eine Snapshot-ID noch Zugriff auf den Speicher-Port. Kann eine Map nicht wiederhergestellt werden, entsteht eine `IllegalArgumentException`. |

[Entwicklung](DEVELOPMENT_de.md) ·
[Abnahme](ACCEPTANCE_de.md)

---

[English](SPECIFICATION.md) · [Deutsch](SPECIFICATION_de.md) · [Dokumentation](README_de.md)
