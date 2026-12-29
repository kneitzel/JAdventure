[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Dokumentation](README_de.md)

# Architektur

## Module und Datenfluss

Das Modul [`protocol`](../protocol/pom.xml) enthält die Schemaquelle.
Das Modul [`server`](../server/pom.xml) verwendet das Schema im Maven-Build und erzeugt die Java-Typen unter `de.jadventure.facade.game.client.protocol`.
Der Quarkus-HTTP-Listener meldet für Spielanfragen derzeit 404.
[JADV-206](SPECIFICATION_de.md#v2-servergrundlage)

Der Bootstrap verbindet den Speicher-Port mit dem JSON-Dateiadapter. Die Fachobjekte erstellen Attribut-Maps. Beim Laden wählt die ID die Datei und der Klassenname in der Map den Attributkonstruktor. Snapshots im konfigurierten Verzeichnis sind lokale, vertrauenswürdige Eingaben.
Beim Kopieren im Speicher kommt die Attribut-Map vom Ausgangsobjekt. Für die Kopie und ihre eingebetteten Objekte gilt dieselbe Konstruktorauflösung.
[JADV-209 und JADV-210](SPECIFICATION_de.md#v2-servergrundlage) · [Implementierung](DEVELOPMENT_de.md)

---

[English](ARCHITECTURE.md) · [Deutsch](ARCHITECTURE_de.md) · [Dokumentation](README_de.md)
