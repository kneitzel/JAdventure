[![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md) · [Übersicht](docs/README_de.md)

# JAdventure · Begriffe

Diese Begriffspaare gelten für das Spiel und seine [Regeln](docs/SPECIFICATION_de.md). Namen im Protokoll behalten ihre Schreibweise. Robin kann beispielsweise den Schild zurück ins Inventar legen, ohne ihn auf die Wiese zu legen.

## Welt und Zeit

| Englisch · Deutsch | Bedeutung in diesem Spiel |
| --- | --- |
| Part · Bauteil | Wiederverwendbares Rechteck mit Bodenfeldern, festen Hindernissen und optionalen lokalen Fundstücken. Jede Verwendung auf der Karte erzeugt eigene Fundstellen. |
| Anchor · Kartenpunkt | Benannte Weltkoordinate. Mehrere Leveleinträge können sie verwenden. Wird eine Marke im Editor versetzt, bleiben andere Verweise an Ort und Stelle. |
| Map · Karte | Zusammengesetztes Gelände mit benannten Punkten für Levelautoren. |
| Level · Level | Karte mit Startpunkten, Fundstellen und festen Objekten. Sichtbarkeit und Blockade sind unabhängig. |
| Zone · Zone | Simulation einer aktiven Instanz auf dem Server. |
| Instance · Instanz | Ein Durchlauf eines Levels mit dauerhafter UUID, Positionen, Exemplaren und Terminen. |
| Profile · Profil | Dauerhafter lokaler Name, Robin oder Mira. Es gibt keine Passwort- oder Kontoprüfung. |
| Session · Sitzung | Vorübergehende Verbindung zur Steuerung eines Profils. Beim Wiedereintritt entsteht eine neue Sitzung. |
| Actor · Figur | Sichtbarer Mensch oder Drache. Der Server bestimmt Position, Blickrichtung und Aktion. Das lokale Modell stellt sie dar. |
| Tick · Simulationsschritt | Ein Simulationsintervall von 50 ms bei belegter Zone. Die Bildausgabe ist davon unabhängig. |
| Revision · Revision | Ordnungszahl für Weltänderungen. Sie steigt auch durch Befehle und Sitzungswechsel. |
| Frame · Zustandsbild | Vollständige Netzansicht für einen Empfänger und eine Revision. Ein Spielstand speichert nur ausgewählte Daten. |
| Footprint · Grundfläche | Kollisionskreis um die Mitte einer Figur. Flughöhe und Flügel beeinflussen ihn nicht. |

## Besitz und Darstellung

| Englisch · Deutsch | Bedeutung |
| --- | --- |
| Item type · Gegenstandstyp | Benannte Definition mit Plätzen und Modell, gemeinsam für alle Exemplare des Typs. |
| Item instance · Exemplar | Einzelnes Stück mit dauerhafter UUID. Besitzer und Ort können sich ändern. |
| Spawn · Fundstelle | Benanntes Angebot mit Typ, Ort und optionaler Frist ab der Entnahme. |
| Respawn · Nachschub | Neues Exemplar am frei gewordenen Ort nach Ablauf der Frist. Das erste bleibt bei seinem Besitzer. |
| Item · Gegenstand | Ein bestimmtes Exemplar an genau einem Ort. Ein Fundstück am Boden steht beiden Spielern offen. |
| Inventory · Inventar | Mitgeführte, gerade nicht angelegte Gegenstände. Nur der Eigentümer sieht sie. |
| Equipment · Ausrüstung | Für andere sichtbare angelegte oder gehaltene Gegenstände. Ein Ausrüstungsplatz ist eine Belegungsstelle. Ein Zweihänder belegt zwei Plätze. |
| Take / equip / unequip · Aufnehmen / Anlegen / Ablegen | Boden → Inventar → Ausrüstung → Inventar. Fallenlassen und Handel fehlen. |
| Rig / socket · Skelett / Ansatzpunkt | Gelenkstruktur und benannte lokale Position, an der Geometrie oder Griff sitzt. Kleidungsbereiche sind von Waffenplätzen unabhängig. |
| Request ID · Vorgangs-ID | Vom Client erzeugter Schlüssel für eine Absicht. Der Server merkt sich abgeschlossene Gegenstandsergebnisse je Profil. |

## Begriffe für den Ausbau

Ein **Transfer** wechselt die Instanz einer Figur. Ein **Dungeon** kann private Instanzen pro Person oder Gruppe haben. Ein **Reset** beendet einen Durchlauf, Entladen soll ihn erhalten. Ein **Magier** darf unter Berechtigungs- und Freigabevorbehalt Inhalte einreichen. Diese Rollen und Vorgänge sind in Version 0.1 noch inaktiv. Siehe [Ausbau](docs/ARCHITECTURE_de.md#ausbau).

---

[Übersicht](docs/README_de.md) · [![UK](docs/images/uk.png) English](GLOSSARY.md) · [![DE](docs/images/de.png) Deutsch](GLOSSARY_de.md)
