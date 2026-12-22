[![UK](images/uk.png) English](VERIFICATION.md) · [![DE](images/de.png) Deutsch](VERIFICATION_de.md) · [Übersicht](README_de.md)

# Nachweise je Regel

Jede Zeile nennt die zu prüfende Aussage. [P1–P11](ACCEPTANCE_de.md) beschreiben die sichtbaren Abläufe, die [Baubefehle](DEVELOPMENT_de.md#prüfen) erzeugen Testberichte. „Complete“ gilt nur für die genannte lokale Aussage. Weitergehende Grafik-, Sicherheits- und Plattformzusagen brauchen eigene Nachweise.

## Inhalt

1. [Bewertung](#bewertung)
2. [Zuordnung zum Quelltext](#zuordnung-zum-quelltext)
3. [Grenzen](#grenzen)

## Bewertung

### Gemeinsame Spielwelt

Im verlinkten Quelltext die genannte Methode aufsuchen. Die letzte Spalte zeigt ergänzende Prüfungen oder Grenzen.

| Fall | Status | Geprüfte Aussage | Beleg | Reichweite |
| --- | --- | --- | --- | --- |
| JADV-06/A | Complete | `twoClientsRaceForOneShield` weist einen zweiten Robin bei zwei verbundenen Profilen ab. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P1, nur lokale Namen |
| JADV-07/A | Complete | `exploreEquipReconnectAndRestart` prüft leeres Beobachterinventar, gemeinsamen Boden und Austritt. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P1, P5 |
| JADV-08/A | Complete | `allFivePickupsHaveSafeApproaches` erreicht alle fünf Aufnahmebereiche. | [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java) | P2, Kamera gesondert ansehen |
| JADV-09/A | Complete | `exploreEquipReconnectAndRestart` lehnt den Teich ab, lenkt um und vergleicht beide Endpositionen. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P2, Streckenprüfung unten |
| JADV-10/A | Complete | `movementHasOneAuthoritativeDestination` misst 0,12 und 0,24 Einheiten je Schritt bei gleichem Ziel und prüft die Standvorschau. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P2 |
| JADV-11/A | Complete | `allDragonPhasesAndContinuousCollisionSafety` beobachtet vier Phasen und Feuer im Stand. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P3, Modell getrennt geprüft |
| JADV-12/A | Complete | Dieselbe Methode prüft paarweise Abstände über 1.600 Schritte. `occupiedGoalAndRejoin` behandelt dauernde Blockade. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P3, ausgewählte Wege |
| JADV-13/A | Complete | `gripsMatchAnimatedHands` prüft bewegte Hände und Griffe. `gestures` vergleicht Aktionen und Ausrüstung des Beobachters. | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) | P5, P6 und [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-14/A | Complete | `twoClientsRaceForOneShield` findet genau einen Sieger, die Meldung des Verlierers und vier freie Stücke. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P4 |
| JADV-15/A | Complete | `verifyLocations` prüft Eindeutigkeit über beide Profile. `onlyOnePlayerCanClaimTheSameShield` wiederholt einen Auftrag. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P4, P5 |
| JADV-16/A | Complete | `equipmentIsAtomicAndSurvivesRestart` prüft Verdrängung in beiden Richtungen. Der GUI-Test löst über die Nebenhand. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | P5, [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-17/A | Complete | `exploreEquipReconnectAndRestart` startet einen zweiten Prozess und vergleicht Position, Boden, Schild und Inventar. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P7, reguläres Ende |
| JADV-17/B | Complete | `saveIsExclusiveAndFailsClosed` weist zweiten Schreiber ab, prüft unveränderten Besitz bei Schreibfehler und bewahrt fehlerhafte Eingangsdaten. | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) | Kein Stromausfalltest |
| JADV-18/A | Complete | `overrideOneGarment` prüft Farbe, Textur, Rückfall und unveränderte Teile. `dragonMovesAndLands` prüft Flug- und Feuergeometrie. | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) | P6 |
| JADV-19/A | Complete | `groundAndClothingResourcesFit` prüft sieben Kleidungsbereiche pro Satz und fünf normierte Bodenmodelle. | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) | P5, P6 |
| JADV-20/A | Complete | `twoClientsRaceForOneShield` verbindet zwei Teilnehmer mit dem Serverpaket. Lokalen Aufruf in `Hub.receive` nachlesen. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P1, Verbindungen manuell zählen |
| JADV-25/A | Complete | Zwei getrennte Schilde wechseln korrekt. Private Stücke bleiben verborgen. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P8 · `timedOfferHasIndependentIdentity` |
| JADV-25/B | Complete | Alter Besitz und Antworten bleiben bei der Umstellung erhalten, neue IDs beim Neustart. | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) | `upgradeLegacySave` |
| JADV-26/A | Complete | Bodenstücke überstehen Änderungen und Neustart. Schreibfehler erhalten den alten Stand. | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) | P8 · `crudAndRollback`, `snapshotBudget` |
| JADV-27/A | Complete | Genau ein Angebot ab Fristablauf, auch nach Stillstand. Keine Duplikate bei Wiederholung. | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) | P8 · `exactDeadlineAndTwoShields`, `catchUpBeforeEntry`, `failedPickupAndRespawn` |
| JADV-28/A | Complete | Zwei Level teilen ein Raster. Wiederholte Teile erhalten versetzte Koordinaten. Ungültige Verweise scheitern. | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java) | P9 · `stamps`, `rejectsBrokenWorld` |
| JADV-29/A | Complete | Kennung, Besitz und Nachschub überstehen den Neustart unabhängig. Ein anderes Level kann den Stand nicht überschreiben. | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java) | P9 · `independentInstances`, `previousSave` |
| JADV-30/A | Complete | Die öffentliche Karte lässt die Sperre aus. Das gesperrte Ziel wird abgewiesen. Robin erreicht den Schild über einen Umweg. | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) | P9 · `millRoad`, `LevelTest.flagsAreIndependent`, `LevelTest.clearance` |
| JADV-31/A | Complete | Klickplatzierung, Rücknahme, Wiederholung und neue Karte erreichen den Serverlader. | [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) | P10 · `main`, `WorldDraftTest.paint` |
| JADV-32/A | Complete | Starts, verborgene Sperren und Fristen bleiben gespeichert. Geschwisterlevel behalten ihre Starts. | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java) | P10 · `sibling`, `newLevel` |
| JADV-33/A | Complete | Ungültige Entwürfe erhalten die Zieldatei bytegenau. Eine Zone öffnet gültige Ausgaben. | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java) | P10 · `validateEveryLevel`, `newLevel` |
| JADV-34/A | Complete | Pinselzug, Größenänderung und Neuladen erhalten die vorgesehene Feldbelegung. | [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) | P11 · `parts`, `strokeAndResize` |
| JADV-35/A | Complete | Jedes Vorkommen hat auch nach Aufnahme und Neustart eigene Fundstücke. Gesperrte Fundorte scheitern an der Prüfung. | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java) | P11 · `placements`, `repeatedSites`, `invalidWorld` |
| JADV-36/A | Complete | Gemeinsame Änderung, Kopie, Abbruch und Rücknahme erhalten getrennte Entwürfe. | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java) | P11 · `reuseAndCopy`, `parts` |

## Zuordnung zum Quelltext

### Drachenwiese

| Regel | Umsetzung | Ergänzende Nachweise |
| --- | --- | --- |
| JADV-06 | [Hub](../server/src/main/java/org/jadv/server/Hub.java), [Adventure](../client/src/main/java/org/jadv/client/Adventure.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-07 | [Hub](../server/src/main/java/org/jadv/server/Hub.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Link](../client/src/main/java/org/jadv/client/Link.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) |
| JADV-08 | [Field](../client/src/main/java/org/jadv/client/Field.java), [Meadow](../client/src/main/java/org/jadv/client/terrain/Meadow.java), [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java) | [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-09 | [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Field](../client/src/main/java/org/jadv/client/Field.java) | [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-10 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Hero](../client/src/main/java/org/jadv/client/model/Hero.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-11 | [Hatchling](../world/src/main/java/de/jadventure/world/Hatchling.java), [Dragon](../client/src/main/java/org/jadv/client/model/Dragon.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) |
| JADV-12 | [Body](../world/src/main/java/de/jadventure/world/Body.java), [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NavigationTest](../world/src/test/java/de/jadventure/world/NavigationTest.java) |
| JADV-13 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Hero](../client/src/main/java/org/jadv/client/model/Hero.java) | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-14 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Field](../client/src/main/java/org/jadv/client/Field.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java) |
| JADV-15 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java), [Controls](../client/src/main/java/org/jadv/client/Controls.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-16 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Controls](../client/src/main/java/org/jadv/client/Controls.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-17 | [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-18 | [Asset](../client/src/main/java/org/jadv/client/model/Asset.java), [Figures](../client/src/main/java/org/jadv/client/model/Figures.java) | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java) |
| JADV-19 | [Game](../protocol/src/main/java/org/jadv/protocol/Game.java), [Asset](../client/src/main/java/org/jadv/client/model/Asset.java), [Field](../client/src/main/java/org/jadv/client/Field.java) | [FiguresTest](../client/src/test/java/org/jadv/client/model/FiguresTest.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-20 | [Hub](../server/src/main/java/org/jadv/server/Hub.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [Link](../client/src/main/java/org/jadv/client/Link.java) | [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-25 | [ItemInstance](../world/src/main/java/de/jadventure/world/ItemInstance.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-26 | [Zone](../world/src/main/java/de/jadventure/world/Zone.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java) | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) |
| JADV-27 | [ItemSpawn](../world/src/main/java/de/jadventure/world/ItemSpawn.java), [ItemStock](../world/src/main/java/de/jadventure/world/ItemStock.java), [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java) | [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-28 | [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java), [LevelDefinition](../world/src/main/java/de/jadventure/world/LevelDefinition.java) | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-29 | [LevelInstance](../world/src/main/java/de/jadventure/world/LevelInstance.java), [SaveStore](../world/src/main/java/de/jadventure/world/SaveStore.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) |
| JADV-30 | [LevelDefinition](../world/src/main/java/de/jadventure/world/LevelDefinition.java), [Navigation](../world/src/main/java/de/jadventure/world/Navigation.java), [Zone](../world/src/main/java/de/jadventure/world/Zone.java) | [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java), [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java), [PlayCheck](../client/src/test/java/org/jadv/client/PlayCheck.java) |
| JADV-31 | [Atlas](../client/src/main/java/org/jadv/client/editor/Atlas.java), [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-32 | [Forms](../client/src/main/java/org/jadv/client/editor/Forms.java), [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-33 | [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [WorldDraftTest](../client/src/test/java/org/jadv/client/editor/WorldDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-34 | [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java), [PartCanvas](../client/src/main/java/org/jadv/client/editor/PartCanvas.java), [PartDraft](../client/src/main/java/org/jadv/client/editor/PartDraft.java) | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-35 | [WorldCatalog](../world/src/main/java/de/jadventure/world/WorldCatalog.java), [PartDraft](../client/src/main/java/org/jadv/client/editor/PartDraft.java), [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java) | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |
| JADV-36 | [PartEditor](../client/src/main/java/org/jadv/client/editor/PartEditor.java), [WorldDraft](../client/src/main/java/org/jadv/client/editor/WorldDraft.java), [WorldEditor](../client/src/main/java/org/jadv/client/editor/WorldEditor.java) | [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java), [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) |

## Grenzen

Die vollständige Suite umfasst vier Navigations-, sechs Zonen-, sieben Gegenstands-, sechs Level-, neun Editor-, vier Modell- und vier externe Netzwerktests. `sweepAndBodyWidthMatter`, `impenetrableBarrier` und `stopOnAccessibleSide` prüfen Engstellen, Sperren und eine erreichbare Seite. Der zusätzliche JavaFX-Treiber klickt durch Robins Fenster und speichert Bilder, während Mira separat läuft. Der Netzwerktest prüft die Daten beim Beobachter. Kein Test vergleicht jedes gerenderte Pixel beider Fenster. [Startszene](images/drachenwiese.png) und [Handwechsel](images/zweihand.png) manuell ansehen. Lastbetrieb, andere Plattformen, öffentlicher Zugang und JADV-21–24 sind ungeprüft.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](VERIFICATION.md) · [![DE](images/de.png) Deutsch](VERIFICATION_de.md)
