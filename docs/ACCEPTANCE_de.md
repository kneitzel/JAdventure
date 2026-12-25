[![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md) · [Übersicht](README_de.md)

# Spielwelt gemeinsam prüfen

Prüfe mit zwei Spielfenstern, ob beide Spieler dieselbe Welt sehen, ob der Besitz eindeutig bleibt und ob ein Neustart den Fortschritt erhält. Die Kästchen sind für deine eigenen Beobachtungen gedacht.

## Vorbereitung

Verwende [isolierte Welten](OPERATIONS_de.md#frische-welt). P1–P3 in Welt A beginnen, P4 in B, P5–P7 in C. Jede Welt vor erneuter Nutzung desselben Ports anhalten. C für den Neustart aufbewahren. Die [Testnachweise](VERIFICATION_de.md) nennen die passenden Methoden. Die Terminalprüfung verwendet Port 8877. Wenn nicht anders angegeben, bleiben für jede Beobachtung beide Profile verbunden.

## Prüffälle

1. [P1 Verbindung](#p1-verbindung)
2. [P2 Bewegung](#p2-bewegung)
3. [P3 Drache](#p3-drache)
4. [P4 Wettlauf um den Schild](#p4-wettlauf-um-den-schild)
5. [P5 Ausrüstung und Wiedereintritt](#p5-ausrüstung-und-wiedereintritt)
6. [P6 Aussehen](#p6-aussehen)
7. [P7 Neustart](#p7-neustart)
8. [P8 Respawn](#p8-respawn)
9. [P9 Mühlenweg](#p9-mühlenweg)
10. [P10 Welteditor](#p10-welteditor)
11. [P11 Bauteileditor](#p11-bauteileditor)

### P1 Verbindung

- [ ] **JADV-06, 07, 20 · A-01, 02, 08.** Beide Profile starten. Gegenseitige Sicht und „2 von 2 online“ prüfen. `lsof -nP -iTCP:8877` gemäß [Funktionsprüfung](OPERATIONS_de.md#funktionsprüfung) ausführen. Dritten Client gemäß [getrenntem Start](OPERATIONS_de.md#getrennte-prozesse) mit derselben Adresse öffnen und Robin wählen. Ablehnung bei fortbestehenden Sitzungen erwarten. Drittes Fenster schließen.

### P2 Bewegung

- [ ] **JADV-08–10 · A-03.** Hinter die Felsen klicken, unterwegs **Laufen** wählen und Richtung ändern. Beide Ansichten sollen denselben Endpunkt zeigen. Mitten in den Teich klicken. „Ziel nicht erreichbar“ erwarten. Die Figur bleibt außerhalb des Wassers.

### P3 Drache

- [ ] **JADV-11, 12 · A-03, 04.** Bei belegter Zone mindestens einen vollständigen Zyklus von bis zu rund 22 Sekunden beobachten. Mit beiden Figuren auch im Flug den Weg kreuzen. Umweg, Warten oder Abbruch erwarten. Feuer bleibt folgenlos. Flügel dürfen optisch überlappen. Genaue Abstände zwischen Schritten prüft [ZoneTest](../world/src/test/java/de/jadventure/world/ZoneTest.java).

### P4 Wettlauf um den Schild

- [ ] **JADV-14–16 · A-05, 06.** In B beide Figuren vor Ankunft zum Schild schicken. Genau ein Profil erhält ihn. Beide sehen vier Bodenstücke. Der Verlierer sieht „Bereits aufgenommen“, wenn der Auftrag den Server erreichte. War der Schild vor dem zweiten Klick verschwunden, mit frischer Welt B wiederholen. [NetworkIT](../server/src/test/java/org/jadv/server/NetworkIT.java) prüft wiederholte IDs und fremde Anlegeversuche.

### P5 Ausrüstung und Wiedereintritt

- [ ] **JADV-07, 13–19 · A-05–07.** In frischer Welt C alle Stücke mit Robin holen. Mira beobachtet. Jede Zeile einzeln prüfen. Unterschiedliche Stücke zählen, nicht belegte Plätze. Miras Inventar bleibt leer.

| Robins Handlung | Boden | Inventar | Angelegt |
| --- | ---: | ---: | ---: |
| Welt betreten | 5 | 0 | 0 |
| Alle fünf holen, noch nichts anlegen | 0 | 5 | 0 |
| Beide Rüstungen, Einhänder und Schild anlegen | 0 | 1 | 4 |
| Zweihänder anlegen | 0 | 2 | 3 |
| Über **Nebenhand** ablegen | 0 | 3 | 2 |
| Abmelden und erneut eintreten | 0 | 3 | 2 |

- [ ] Mit der [Zweihandansicht](images/zweihand.png) vergleichen. Beide Plätze zeigen ein Schwert. Bei Abmeldung verschwindet Robin für Mira. Beim Wiedereintritt bleibt der Besitz ohne laufenden Weg erhalten.

### P6 Aussehen

- [ ] **JADV-13, 18, 19 · A-04, 07.** Mit freien Händen, Schild, Einhänder, Schwert plus Schild und Zweihänder angreifen und blocken. Hände in beiden Fenstern beobachten. Der Drache bleibt bei seinem Ablauf. Für den [Farbversuch](DEVELOPMENT_de.md#farbe-ohne-neubau-ändern) zuerst Robin freigeben, denselben Spielstand und passenden Port nutzen. Nur die geänderte Installation soll bei abgelegter Rüstung das blaue Oberteil zeigen.

### P7 Neustart

- [ ] **JADV-17 · A-05.** In C beide Rüstungen und Schild anlegen, Haupthand frei lassen. Beide Fenster schließen, Serverende abwarten. C mit exakt demselben Verzeichnis starten. Erwartet werden 0 Bodenstücke, 2 Schwerter im Inventar und 3 angelegte Stücke. Alte Position oder nächsten freien Punkt kontrollieren. Für eine getrennte Kopie der [Wiederherstellung](OPERATIONS_de.md#spielstand-und-wiederherstellung) folgen.

### P8 Respawn

- [ ] **JADV-25–27 · A-06, A-09, A-10.** Das [Beispiel mit zwei Schilden](OPERATIONS_de.md#frische-welt) in einem leeren Ordner starten. Den westlichen Schild zweimal mit drei Sekunden Abstand holen. Beide Inventarzeilen und ihre IDs vergleichen. Nacheinander anlegen. Der andere wandert ins Inventar. Mira sieht einen angelegten Schild und kein fremdes Inventar. Die östliche Stelle bleibt nach Entnahme leer.
- [ ] Für CRUD an Bodenstücken, fehlgeschlagene Sicherungen, Migration und Neustart [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) verwenden. Für die automatische Prüfung mit zwei Fenstern nach dem Bau im Projektstamm ausführen.

```sh
JADV_TEST_PORT=21786 JADV_TEST_RESPAWN=1 scripts/check-play
```

### P9 Mühlenweg

- [ ] **JADV-28–30 · A-11, A-12.** [Muehlenweg.command](../Muehlenweg.command) auf Port 8878 öffnen. Herauszoomen. Auf die Wegmitte zwischen Robin und Wegweiser bei (12.5, 12.5) klicken. Es erscheint „Ziel nicht erreichbar“ ohne sichtbares Hindernis. Kurz vor die Brücke bei (15, 12.5) klicken. In beiden Fenstern den Umweg beobachten. Den Schild am anderen Ufer holen. Nach fünf Sekunden erscheint ein neuer.
- [ ] Beide Fenster schließen und mit `./Muehlenweg.command frei` wiederholen. Robin kann in der Mitte stehen und geradeaus gehen. Getrennte Spielstände und Wiederaufnahme mit [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java) prüfen. Beide Grafikprüfungen nach dem Bau ausführen.

```sh
JADV_TEST_PORT=21785 JADV_TEST_LEVEL=gesperrt scripts/check-play
JADV_TEST_PORT=21784 JADV_TEST_LEVEL=frei scripts/check-play
```

### P10 Welteditor

- [ ] **JADV-31–33 · A-13, A-14.** [Editor.command](../Editor.command) öffnen. Den Wald links unten durch Gras ersetzen, rückgängig machen und wiederholen. Level wechseln. Beide zeigen die geänderte Karte. In `gesperrt` Robin um ein Feld verschieben. In `frei` bleibt der Start erhalten. Eine Fundstelle mit Frist und ein unsichtbares blockierendes Objekt hinzufügen.
- [ ] Einen Start in die Sperre legen. Speichern muss scheitern und die vorherige Datei intakt lassen. Start auf trockenen Boden verschieben. Kopie speichern, wieder öffnen und [Spiel mit der Kopie starten](OPERATIONS_de.md#start). Start, Fund und unsichtbaren Umweg prüfen. Über **Neue Karte** alle drei Starts setzen und die vorherige Karte über die Levelauswahl wieder aufrufen.
- [ ] Nach einem vollständigen Bau beide Prüfungen unten ausführen. [EditorCheck](../client/src/test/java/org/jadv/client/editor/EditorCheck.java) arbeitet mit einer temporären Kopie. Native Dateidialoge manuell prüfen.

```sh
./mvnw -pl client -am test -Dgroups=JADV-31,JADV-32,JADV-33
scripts/check-editor
```

### P11 Bauteileditor

- [ ] **JADV-34–36 · A-15, A-16.** [Editor.command](../Editor.command) öffnen. Bei **Bauteile** auf **＋ Neu** klicken, ein 5 × 5 großes Teil `waldsteg` nennen und einen Bach durch das Gras ziehen. Pinselstrich zurücknehmen und wiederholen. Einen Weg mit Brücke darüber führen. Eine Tanne, ein einmaliges Schwert und einen Schild mit zwölf Sekunden Frist hinzufügen.
- [ ] Schild ins Wasser versetzen. Warnung prüfen und auf den Weg zurücksetzen. Übernehmen und abseits der Starts zweimal setzen. Kopie speichern und erneut öffnen. Je zwei Schwerter und Schilde prüfen. Teil unter gleicher ID verändern, einmal zurücknehmen und beide Vorkommen prüfen. Mit neuer ID wiederholen und das unveränderte Original prüfen. Eine weitere Änderung abbrechen.
- [ ] Nach dem Bau beide Prüfungen ausführen. [PartDraftTest](../client/src/test/java/org/jadv/client/editor/PartDraftTest.java) prüft Aufnahme, getrennten Nachschub über einen Neustart hinweg und den Erhalt der Datei, wenn ein Nachbarteil einen Fundort blockiert.

```sh
./mvnw -pl client -am test -Dgroups=JADV-34,JADV-35,JADV-36
scripts/check-editor
```

## Prüfung des automatischen Code-Reviews

Diese Prüfung des Repositorys ist von Spielregeln und Annahmen unabhängig. In Actions auf dem Standardbranch Sol PR review mit leeren Eingaben starten. Der Modelltest muss erfolgreich sein. Einen PR öffnen, das Review für den exakten Stand prüfen, eine Korrektur hochladen und prüfen, dass der frühere Status für den neuen Commit nicht ausreicht. Akzeptierte Hinweise manuell schließen. SHA, Review und ausgelassene Prüfungen festhalten. Bei aktiver Regel muss ein fehlgeschlagenes Review den Merge verhindern. Siehe [Anleitung zum Workflow](../.github/codex/README.md). Keine Spielstände, privaten Daten oder ungeklärten Fremdinhalte im Patch aufnehmen. Diese Prüfung erteilt keine Freigabe für Quellcode, Pakete oder Veröffentlichung.

Bei jedem PR nach `main` den Workflow [Build and verify](../.github/workflows/build.yml) prüfen. Unter Linux beide Anleitungen, die Prüfsummen der Eingaben und die Tests der Rechteprüfung kontrollieren. Unter macOS ARM64 den Maven-Build, die Unit- und Serverintegrationstests sowie die Paketabhängigkeiten und Hinweise prüfen. **CI Quality Gate** darf erst nach Erfolg beider Jobs bestehen. Den Branch aktualisieren, wenn `main` weiterläuft. Ein neuer Push ersetzt den bisherigen PR-Lauf. Spielpakete werden nicht veröffentlicht. Die obigen GUI-Prüfungen bleiben separat.

SOL-1. Im Projektstamm `python3 -IB .github/codex/test_review.py` ausführen. Einen PR über 500.000 Byte mit mindestens einer Datei ohne GitHub-Patch prüfen. Nur bei der ersten Prüfung die Dateizahl aus `git diff --shortstat BASE...HEAD` mit der Angabe im abschließenden Review abgleichen. Beide Commit-IDs einsetzen. Die ID des geprüften Stands kontrollieren und die Zahl der Teile mit dem Vorbereitungsprotokoll und den abgeschlossenen Teilen vergleichen. Einzelne Befunde stehen in den vorangehenden Review-Gruppen. Lehnt GitHub Zeilenkommentare ab, im Review-Text nach Datei und Zeile suchen. Ein unvollständiger Teil, ein geänderter Stand oder ein Fehler beim Veröffentlichen muss die Erfolgsmeldung verhindern.

SOL-3. Ein erstes Review veröffentlichen und dann eine einzelne Methode ändern. Die SHA der letzten Zusammenfassung und den neuen Stand mit `git diff PREVIOUS HEAD` abgleichen. Nur neue Änderungen dürfen Befunde erhalten. Benachbarte Zeilen und direkte Aufrufe dienen als Kontext. Ohne Änderung erneut starten und null Teile erwarten. Einen Lauf abbrechen und eine zweite Änderung übertragen. Beide ungeprüften Änderungen müssen gemeinsam enthalten sein. Bei einem Rebase eine unabhängige Datei des Zielzweigs ausschließen. Löschungen anhand der vorherigen SHA kontrollieren. Einen Wechsel des Vergleichsstands vor der Veröffentlichung abweisen.

SOL-2. Dieselben lokalen Tests ausführen. 220 Kandidaten simulieren und die Schließung an Position 52 ablehnen. 219 Schließungen und einen fehlgeschlagenen Job erwarten. Nur `resolve` am selben Stand erneut ausführen. Eine Schließung und 219 übersprungene Einträge ohne Modellaufruf erwarten. Gründe im Protokoll prüfen. Eine Antwort, eine aktuelle Position oder eine fremde Autorenschaft verhindert die Schließung. Ein anderer PR-Stand stoppt weitere Änderungen. Bei einem genehmigten Online-Lauf die veröffentlichte Anzahl mit dem Protokoll abgleichen und offene Diskussionen im PR prüfen. Bei 6.001 Kandidaten darf die Wiederholung ab Index 6.000 nur die letzte ID prüfen. Fehlende Ausgaben oder zu große Daten müssen jede Schließung verhindern. Bei zu großen Daten darf auch kein Teil des Reviews veröffentlicht werden. Ein Anfragelimit bei mehreren Abschnitten simulieren. Der aktive Job muss die Wartezeit vor dem Fehlschlag und der Freigabe seines Platzes einhalten. Bei nur einem Abschnitt endet er sofort.

## Eigene Abnahme festhalten

Je Prüffall eine Zeile ausfüllen. Als Ergebnis bestanden, fehlgeschlagen oder nicht ausgeführt vermerken. Eine offene Frage der betroffenen Annahme oder Regel zuordnen.

| Prüffall | Version, Rechner, Datum | Ausgangslage und Handlung | Soll / Ist | Beleg und Urteil |
| --- | --- | --- | --- | --- |
| | | | | |

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md)
