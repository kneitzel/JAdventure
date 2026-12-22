[![UK](images/uk.png) English](ASSUMPTIONS.md) · [![DE](images/de.png) Deutsch](ASSUMPTIONS_de.md) · [Übersicht](README_de.md)

# Was vereinbart und was angenommen wurde

Die ersten beiden Abschnitte unterscheiden Entscheidungen des Auftraggebers von Festlegungen der KI. Die ursprünglichen Entscheidungen zum Prototyp stammen vom 22. Dezember 2026. Ein erfolgreicher Test belegt das Verhalten. Er macht einen technischen Standardwert nicht zur dauerhaften Vorgabe.

## Bestätigter Umfang

| Herkunft | Verbindliche Festlegung | Prüfung |
| --- | --- | --- |
| Ausdrückliche Antworten | Zwei Clients in einer Welt auf einem Server. Ziel anklicken und Weg berechnen. Beim Zweihänder kehren Schwert und Schild ins Inventar zurück. | P1, P2, P5 |
| Angenommene Vorschläge | Je ein gemeinsames Exemplar, automatisch hinlaufen und aufnehmen, Besitz und Position speichern, gegenseitige Spielerblockade. Handkonflikte verdrängen den ganzen Gegenstand. | P3–P7 |
| Ursprünglicher Auftrag | Java, JavaFX, direkte Zonenverbindung, lokale Methodenaufrufe, getrennt änderbare Grafikdaten, fünf Gegenstände, wirkungslose Kampfgesten und Drachenkollision im Flug. | JADV-06–20 |
| Gegenstände | Eigene Typen, Exemplare und Fundstellen, CRUD auf dem Server und Respawn. | JADV-25–27 |
| Welt | Karte, Level und Instanz trennen. Karten aus Bauteilen aufbauen und unsichtbare Sperren ermöglichen. | JADV-28–30 |
| Welteditor | Bauteile grafisch wählen und setzen. Feste Gegenstände, Fundstellen und Starts je Level festlegen. | JADV-31–33 |
| Bauteileditor | Bauteile erstellen, einzelne Felder gestalten und Gegenstände sowie Hindernisse setzen. | JADV-34–36 |

## Festlegungen der Umsetzung

Die folgenden KI-Entscheidungen gelten im aktuellen Code. Jede Zeile benennt Zweck, Änderungsfolgen und Gegenprobe. Die Werte sind revidierbar. Der Aufwand wird durch die betroffenen Komponenten beschrieben.

| ID | Entscheidung und Grund | Wirkung, Alternative und Prüfung |
| --- | --- | --- |
| A-01 | Zwei feste Namen und lokales WS vereinfachen den Start. | Jeder auf diesem Mac kann ein freies Profil verwenden. Öffentlicher Betrieb braucht Identität, Rechte und TLS im gesamten Ablauf. P1 prüfen. |
| A-02 | Quarkus WebSockets Next, JSON und Vollbilder mit 20 Hz vereinfachen Fehlersuche und Wiedereintritt. | Datenmenge wächst mit Figuren und Empfängern. Vor Differenznachrichten, Sequenzkorrektur oder anderem Codec beide Enden messen. P1 und P2 prüfen. |
| A-03 | Halbes Rastermaß, Kreise und 1,6 Einheiten Reichweite halten die Bewegung einfach. | Korridore können breiter wirken als begehbar. Reichweite oder Breite gemeinsam in Wegen, Beschriftungen und Kartentests prüfen. P2–P4. |
| A-04 | Startwert 1937 und feste Phasenfolge machen Drachentests reproduzierbar. Eine Geste dauert 1,2 s. | Die Vielfalt bleibt begrenzt. Phasenregeln im Server und Zeitkurven im Client aufeinander abstimmen. P3 und P6 vergleichen. |
| A-05 | Ein JSON-Stand mit exklusivem Schreiber erspart eine Datenbank. Abgeschlossene Gegenstandsantworten bleiben für Wiederholungen erhalten. | Die Datei wächst und jede Änderung schreibt sie neu. Aufbewahrung erst mit Regeln für späte Wiederholungen begrenzen. Mehrere Rechner erfordern einen anderen Speicher. P4 und P7 prüfen. |
| A-06 | UUIDs ersetzen den früheren gemeinsamen Schlüssel für Typ und Exemplar. Benannte Fundstellen erlauben mehrere Exemplare eines Typs. | Ein weiterer Schlüsselwechsel erfordert erneut eine Migration von Spielstand und Protokoll. P4 und P8 prüfen. |
| A-07 | Lokale JSON-Geometrie und Java-Bewegungscode halten den 3D-Client klein. | Farbänderungen gelten nur lokal. Gemeinsames Aussehen braucht versionierte Verteilung. Neue Bewegung erfordert Code. P6 auf beiden Clients prüfen. |
| A-08 | Erster Testrechner ist ein Mac mit Apple Silicon. Maven und Starter wählen Temurin 25.0.5.1+2, damit das App-Image keine Homebrew-Bibliotheken voraussetzt. | Windows und Linux benötigen eigene Pakete und Grafiktests. Vor einer Supportzusage die [Installation prüfen](OPERATIONS_de.md#installation). |
| A-09 | Serverzeit zählt auch bei Stillstand. Bindung der Konfiguration an den Spielstand verhindert versehentliches Auffüllen. | Reine Spielzeit oder Änderungen an bestehenden Fundstellen erfordern eine Migration der Termine. P8 und Neustart prüfen. |
| A-10 | Platz in vollständigen Nachrichten für zusammen 128 Fundstellen und freie Stücke sowie 256 eigene Exemplare je Profil reservieren. | Technische Übertragungsgrenzen. Größere Welten erfordern andere Nachrichten oder Aufteilung. Mit `snapshotBudget` prüfen. |
| A-11 | Lokaler JSON-Katalog, gleiche Bauteilgröße je Karte und ein Level pro Server. | Unregelmäßige Anordnungen brauchen ein anderes Format. Beide Varianten in P9 prüfen. |
| A-12 | Das aufgelöste Level gehört zum Spielstand. Feste Objekte bleiben an ihrem Ort. | Änderungen brauchen ein neues Verzeichnis oder eine Migration. Neustart und Kollision in P9 prüfen. |
| A-13 | Lokaler JavaFX-Modus mit gemeinsamer Serverprüfung. Klicks setzen Marken auf Feldmitten, Eigenschaften erlauben genaue Koordinaten. | Live-Bearbeitung bräuchte eine Migrationsregel. P10 mit eigener Datei prüfen. |
| A-14 | Bis zu 60 Änderungen im Speicher halten und nur gültige vollständige Welten speichern. | Unfertige Entwürfe gehen beim Beenden verloren. Ein Entwurfsformat bräuchte eine eigene Wiederherstellungsprüfung. In P10 einen gesperrten Start testen. |
| A-15 | Feste Bauteilhindernisse sind sichtbar und blockieren. Fundstücke erhalten getrennte Fundstellen für unabhängigen Nachschub. | Verborgene Sperren oder Dekoration als Levelobjekte setzen. Gemeinsame Fristen würden das Speicherformat ändern. P11 prüfen. |
| A-16 | Größe je vorhandener ID beibehalten. Die gesamte Übernahme ist ein Rücknahmeschritt. | Andere Größen brauchen neue IDs und ein passendes Layout. Kopie und Abbruch in P11 prüfen. |

Auch die Paketaufteilung ist vorläufig. Gemeinsame Client-, Server- und Protokollklassen verwenden `org.jadv`, die konkrete Welt `de.jadventure.world`. Keine der Domains konfiguriert einen Netzwerkendpunkt. Vor dem Herauslösen einer Engine den Wiesenkatalog aus dem gemeinsamen Modul lösen und feste IDs im Renderer prüfen. Siehe [Projektaufbau](DEVELOPMENT_de.md#projektaufbau).

## Offene Entscheidungen

Vor einem öffentlichen Server sind Kontobesitz und Wiederaufnahme zu entscheiden. Vor der Zonenverteilung Zuständigkeit und Ausfallverhalten festlegen. Vor Magiercode Isolation und Ressourcenbudgets definieren. Aus dem [Architekturvorschlag](ARCHITECTURE_de.md#ausbau) folgt keine automatische Freigabe.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](ASSUMPTIONS.md) · [![DE](images/de.png) Deutsch](ASSUMPTIONS_de.md)
