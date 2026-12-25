[![UK](images/uk.png) English](SPECIFICATION.md) · [![DE](images/de.png) Deutsch](SPECIFICATION_de.md) · [Übersicht](README_de.md)

# JAdventure · Spezifikation der lokalen Spielwelt

Version `0.1-SNAPSHOT`. Robin und Mira betreten dieselbe Wiese. Erreicht Robin zuerst den Schild, verschwindet er in beiden Ansichten vom Boden. Erst nach dem Anlegen sieht Mira ihn an Robin. Zu diesen Regeln gehören [Glossar](../GLOSSARY_de.md), [Annahmen](ASSUMPTIONS_de.md) und [Abnahmeschritte](ACCEPTANCE_de.md).

## Inhalt

1. [Architekturentscheidungen](#architekturentscheidungen)
2. [Fachliche Festlegungen](#fachliche-festlegungen)
3. [Sitzung und Reise](#sitzung-und-reise)
4. [Gesten und Drache](#gesten-und-drache)
5. [Ausrüstungswechsel](#ausrüstungswechsel)
6. [Darstellung und Grenzen](#darstellung-und-grenzen)

## Architekturentscheidungen

**SOL-3 · Prüfung im Repository.** Beim ersten Review die Änderungen seit dem gemeinsamen Vorfahren prüfen. Danach gilt die letzte veröffentlichte Sol-Zusammenfassung desselben PRs mit passender Commit-ID. Benachbarter Code und direkte Aufrufe dienen als Kontext. Auch in gemeinsam geänderten Abschnitten sind Befunde nur an Änderungen des PR erlaubt. Fehlt der verzeichnete Stand oder wechselt der Vergleichspunkt, endet die Veröffentlichung. Voraussetzung ist, dass nur der vertraute Workflow passende Bot-Zusammenfassungen veröffentlicht. Siehe [Prüfverfahren](../.github/codex/README.md) und [Nachweise](VERIFICATION_de.md).

| Entscheidung | Grund | Folge |
| --- | --- | --- |
| Direkte WebSockets | Zwei Sitzungen in einem Prozess brauchen keinen Vermittler. | Der Hub ruft die Zone direkt auf. Siehe [Ablauf und Grenzen](ARCHITECTURE_de.md). |
| Server steuert 2D-Bewegung | Kollision hängt von Grundflächen ab. | Kamera, 3D-Gelenke, Licht und Feuer bleiben lokal. |
| Ein gemeinsamer Spielstand | Eine Aufnahme betrifft zwei Orte gleichzeitig. | Ein exklusiver Schreiber ersetzt den gesamten Stand atomar. |
| Getrenntes Gelände, Level und Instanz | Ein Grundriss dient mehreren Szenarien und Durchläufen. | Jede Instanz speichert das aufgelöste Level. Nur sichtbare Kulissen gehen an den Client. |
| Lokaler Editormodus | Weltformat und Serverprüfung wiederverwenden. | Autoren bearbeiten eine Weltdatei offline. Der Server liest sie beim nächsten Start. |
| Lokale Bauteilkoordinaten | Ein mehrfach genutzter Weg braucht dieselben Hindernisse und getrennte Funde. | Beim Kartenbau entstehen Fundstellen je Platz. Exemplare und Fristen gehören zur jeweiligen Levelinstanz. |

## Fachliche Festlegungen

### Gemeinsame Spielwelt

Zwei Spieler erkunden eine Instanz und behalten ihren Besitz über Sitzungen hinweg. Die Standardwelt enthält zwei leere Inventare, keine angelegten Stücke und fünf gemeinsame Funde. Mit eigenen Fundstellen können beide Spieler gleichartige Stücke sammeln. Eine Frist erneuert nur das Angebot an der jeweiligen Stelle. Auf dem Mühlenweg kann eine unsichtbare Sperre auf einer bekannten Karte einen Umweg erzwingen. Zu jeder Regel gibt es einen [Prüfnachweis](VERIFICATION_de.md#zuordnung-zum-quelltext). Autoren können Bauteile gestalten, Karten grafisch zusammensetzen und Level bestücken.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| JADV-06 | Robin und Mira, dann erneut Robin anmelden. | Die verschiedenen Namen treten ein. Die Doppelanmeldung scheitert. |
| JADV-07 | Ein Spieler nimmt ein Stück und meldet sich ab. | Beide sehen den Bodenwechsel. Nur der Besitzer sieht sein Inventar. Die abgemeldete Figur verschwindet. |
| JADV-08 | Wiese und Teich erkunden. | Fünf erreichbare Fundorte, gesperrtes Wasser und eine Kamera, die der eigenen Figur folgt. |
| JADV-09 | Hinter einen Felsen klicken und unterwegs umlenken. | Der neue Weg ersetzt den alten. Jedes Teilstück respektiert Hindernisse. |
| JADV-10 | Gangart unterwegs oder im Stand wechseln. | Tempo und Pose ändern sich bei gleichem Ziel. Ohne Ziel läuft nur die Vorschau. |
| JADV-11 | Drachen beobachten. | Beide sehen dieselben Serverphasen für Gehen, Laufen, Flug und harmloses Feuer im Stand. |
| JADV-12 | Weg einer Figur kreuzen. | Kreise bleiben auch im Flug getrennt. Dauerhafte Blockade beendet den Auftrag. |
| JADV-13 | Mit verschiedener Ausrüstung angreifen oder blocken. | Beide sehen eine passende Geste. Der Weg kann weitergehen. Niemand erleidet Schaden. |
| JADV-14 | Beide versuchen denselben Schild zu nehmen. | Ankunft und Reichweite entscheiden. Genau ein erfolgreicher Zugriff ist möglich. |
| JADV-15 | Ein Stück tragen, anlegen, ablegen oder die Aktion wiederholen. | Jede ID hat einen Ort. Ablegen gibt das Stück ins eigene Inventar zurück. |
| JADV-16 | Zweihänder bei angelegtem Schwert und Schild wählen. | Beide Stücke kehren gemeinsam zurück. Ablegen über eine Hand löst beide Plätze. |
| JADV-17 | Neu anmelden oder Server geordnet neu starten. | Besitz, Ausrüstung und sichere Position bleiben erhalten. Die fünf Standardfunde bleiben einmalig. |
| JADV-18 | Brustfarbe oder Textur ändern und Figur neu laden. | Andere Teile und IDs bleiben gleich. Mensch und Drache haben getrennte Skelette. |
| JADV-19 | Bodenstück und angelegtes Stück vergleichen. | Dieselbe ID löst die jeweilige Darstellung auf. Der Spielstand enthält keine 3D-Modelle. |
| JADV-20 | Zwei Clients ohne Zusatzdienste verwenden. | Eine Verbindung pro Client, direkte Java-Aufrufe vom Hub zur Zone. |
| JADV-25 | Zwei Schilde gleichen Typs aufnehmen und einzeln anlegen. | Jeder hat eine eigene ID und genau einen Ort. Der erste wandert beim Wechsel ins Inventar. |
| JADV-26 | Auf dem Server ein Bodenstück erzeugen, finden, verschieben und löschen. | Änderungen bleiben nach Neustart erhalten. Besitz und ungültige Orte sind geschützt. |
| JADV-27 | Ein Stück an einer Fundstelle mit Frist aufnehmen. | Nach Ablauf erscheint dort genau ein neues Exemplar, auch nach einer Pause. Alte Befehle gelten nur für das alte Stück. |
| JADV-28 | Eine Karte aus wiederverwendbaren Bauteilen bauen und ein Level wählen. | Jede Platzierung übernimmt Gelände und lokale Hindernisse. Mehrere Level können dieselbe Karte verwenden. |
| JADV-29 | Dasselbe Level mit zwei Spielstandverzeichnissen öffnen und eines erneut starten. | Jede Instanz hat eigene ID, Positionen, Beute und Termine. Wiederaufnahme erhält ID und Fortschritt. Unpassende Definitionen werden abgewiesen. |
| JADV-30 | Auf eine unsichtbare Sperre oder dahinter klicken. | Kein Modell, Name oder Klickziel wird übertragen. Der Server lehnt gesperrte Ziele ab, sucht mögliche Umwege und verhindert die Aufnahme durch die Sperre. |
| JADV-31 | Im Editor ein Bauteil auswählen und auf einen Kartenplatz klicken. | Vorschau und alle Level dieser Karte verwenden das gewählte Teil. Autoren können eine Karte neu anlegen und Änderungen rückgängig machen. |
| JADV-32 | Starts, feste Objekte und Fundstellen in einem Level platzieren und bearbeiten. | Koordinaten und Eigenschaften gelten für dieses Level. Verborgene Sperren sind im Editor erkennbar. |
| JADV-33 | Welt speichern, erneut öffnen und auf dem Server laden. | Beide verwenden dasselbe Schema und dieselbe Prüfung. Ungültige Änderungen lassen die vorherige Datei intakt. |
| JADV-34 | Bauteil anlegen und einzelne Felder bemalen. | Gras, Weg, Wasser und Brücke behalten in Palette, Karte und Spiel ihre Ausrichtung. |
| JADV-35 | Lokale Fundstücke oder Hindernisse setzen, versetzen, ändern oder entfernen. | Jede Verwendung erzeugt versetzte feste Hindernisse und unabhängige Fundstellen mit optionalem Nachschub. Gesperrte Fundorte werden abgewiesen. |
| JADV-36 | Verwendetes Bauteil bearbeiten oder unter neuer ID übernehmen. | Dieselbe ID ändert alle Vorkommen. Eine Kopie lässt sie unverändert. Abbrechen verwirft lokale Änderungen. Eine Übernahme ist als ein Weltschritt rückgängig zu machen. |

Eine Karte kombiniert rechteckige Teile, deren lokale Hindernisse und benannte Punkte. Ein Level ordnet diesen Punkten Starts, Fundstellen und feste Objekte zu. Feste Objekte lassen sich nicht aufnehmen. Sichtbarkeit bestimmt die Darstellung. Unabhängig davon steuert Kollision die Bewegung, Landung, Aufnahme über freie Strecke, Startpunkte und Platzierung von Gegenständen. Wasser sperrt den Weg, eine Brücke ist begehbar. Pro Server läuft eine Instanz. Ein neues Verzeichnis startet eine neue Instanz. Siehe [Levelbeispiel](examples/muehlenweg.json).

## Sitzung und Reise

Der Server läuft ohne Anzeige und meldet die Adresse. Jeder Client erlaubt Adress- und Profilwahl, zeigt Verbindungsfehler und ermöglicht einen neuen Versuch. Beim Eintritt prüft der Client Protokoll und Katalog und erhält die öffentliche Karte. Beide erhalten Positionen, Blickrichtung, Ausrüstung, Aktionen, Ziele und freie Stücke. Nur die steuernde Verbindung erhält eigenes Inventar, Gangart und letzte Antwort. Beim Austritt entfallen offene Aufträge. Der andere Spieler kann weiterspielen. Siehe [Protokoll](ARCHITECTURE_de.md#verbindungsablauf).

Ein Klick ersetzt den Auftrag einschließlich ausstehender Aufnahme. Die Kamera folgt der eigenen Figur, erlaubt Zoom und markiert das Ziel. Kartenrand, Wasser und Hinderniskreise sperren Wege. Gras, Pfad, Schatten und lose Stücke sperren nicht. Gehen erreicht bis 2,4 Einheiten/s, Laufen 4,8. Die Gangart bleibt in der Sitzung gewählt. Am Ziel folgt die Ruhepose. Ungültiges Gelände meldet „Ziel nicht erreichbar“. Ein bewegliches Hindernis löst Neuplanung oder begrenztes Warten bis „Weg blockiert“ aus.

Der Server prüft die ganze Strecke einschließlich Diagonalen. Der Menschenradius beträgt 0,43, der Drachenradius 0,76. Zwei Menschen benötigen mindestens 0,86 Mittelpunktabstand, Mensch und Drache auch im Flug mindestens 1,19. Flügel, Ausrüstung und Partikel ändern das nicht. Bei besetztem Speicherpunkt kann die Figur in der Nähe auf einer freien Position einsteigen.

## Gesten und Drache

Der Angriff verwendet Faust, einhändigen Streich oder beidhändigen Hieb. Ein Schild allein lässt die Angriffsfaust frei. Beim Blocken haben Schild, Klinge und Arme in dieser Reihenfolge Vorrang. Eine Geste pausiert den Weg für 24 Schritte. Eine neue Geste setzt die Zeit zurück. Ein neues Ziel ersetzt das alte. Treffer, Verbrauch, Leben, Bedrohung und Beute gibt es nicht. Der Drache wählt selbstständig freie Richtungen. Er geht, läuft, fliegt, geht und speit drei Sekunden im Stand Feuer. Jede Bewegungsphase dauert 52–93 Schritte. Er verfolgt keinen Spieler als Kampfziel.

## Ausrüstungswechsel

Ein Klick auf Stück oder Namen löst Annäherung und Aufnahme aus. Bei höchstens 1,6 Einheiten Abstand und freier Linie durch das Gelände erhält es der erste erfolgreiche Bewerber. Ein vergebenes Stück meldet „Bereits aufgenommen“. Anlegen verlangt Besitz und Inventarort, Ablegen einen belegten Platz. Der Server übernimmt alle Verdrängungen gemeinsam. Keine automatische Rückkehr zum alten Set, kein Fallenlassen.

Jedes Exemplar erhält vom Server eine UUID. Eine Fundstelle mit Frist wird mit der gespeicherten Aufnahme frei. Ab dem UTC-Termin erzeugt der Server auch nach längerer Pause genau ein neues Stück. Bei Schreibfehler bleibt das Angebot oder der ausstehende Termin erhalten. Nur der Server kann ein Bodenstück erzeugen, versetzen oder entfernen. Versetzen erhält den ursprünglichen Ort für den nächsten Respawn. Löschen beendet das Angebot. Besitz ist geschützt.

Für vollständige Netznachrichten sind zusammen 128 Fundstellen und freie Bodenstücke sowie bis zu 256 eigene Stücke je Profil einschließlich Ausrüstung vorgesehen. Bei abgewiesener Aufnahme bleibt das Stück am Boden. Die Tabelle zeigt die Standardfunde.

| Gegenstand · Typ-ID | Start (x, y) | Plätze | Darstellung |
| --- | --- | --- | --- |
| Brustrüstung · `chest` | 12.4, 16.7 | `chest` | Brustpanzer am Stumpf |
| Beinrüstung · `legs` | 21.3, 18.6 | `legs` | Beinschutz am Wegstein |
| Einhandschwert · `sword` | 14.4, 14.6 | `main` | Kurze Klinge an den Felsen |
| Schild · `shield` | 9.3, 10 | `off` | Schild am Waldrand |
| Zweihandschwert · `greatsword` | 25.9, 8 | `main`, `off` | Lange Klinge hinter dem Teich |

| Vorher → Handlung | Danach | Einmal zurück |
| --- | --- | --- |
| Schwert und Schild → Zweihänder anlegen | Beide Hände an einem Stück | Schwert und Schild |
| Zweihänder → Schild anlegen | Haupthand frei | Zweihänder |
| Zweihänder → Einhänder anlegen | Nebenhand frei | Zweihänder |
| Zweihänder → einen Platz lösen | Beide Hände frei | Zweihänder |
| Beide Rüstungen → Brust ablegen | Grundoberteil und Beinrüstung | Brustrüstung |

Alle Exemplar-IDs kommen über Boden, beide Inventare und beide Ausrüstungsmengen genau einmal vor. Verschiedene IDs und auch abgemeldete Besitzer zählen. Eine abgeschlossene Gegenstandsaktion mit gleicher Vorgangs-ID liefert erneut ihr Ergebnis ohne nochmalige Änderung. Die [Speicherung](ARCHITECTURE_de.md#speicherformat) erhält Besitz und Position gemeinsam. Eine Wiederanmeldung setzt alte Wege nicht fort.

## Darstellung und Grenzen

Schuhe, Hose, Brust, Schultern, Arme, Handschuhe und Kopf sind unabhängig veränderbar. Handschuhe und Waffengriffe sind getrennt. Brust- und Beinrüstung ersetzen jeweils nur den eigenen Bereich. Spielregel und Darstellung jedes Stücks liegen getrennt. Fehlende Texturen lassen die Grundfarbe bestehen. Nur lokale vertrauenswürdige Ressourcen werden geladen. Der Drache trägt keine menschliche Ausrüstung. [Bearbeitung](DEVELOPMENT_de.md#modelle-und-materialien) · [Geplante JADV-21 bis JADV-24](ARCHITECTURE_de.md#ausbau).

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](SPECIFICATION.md) · [![DE](images/de.png) Deutsch](SPECIFICATION_de.md)
