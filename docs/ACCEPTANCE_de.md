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
12. [P12 Datenbank](#p12-datenbank)
13. [P13 Konten](#p13-konten)
14. [P14 Sitzungen](#p14-sitzungen)
15. [P15 Browser](#p15-browser)
16. [P16 Verwaltung](#p16-verwaltung)
17. [P17 Protobuf](#p17-protobuf)
18. [P18 JavaFX](#p18-javafx)
19. [P19 Sessions](#p19-sessions)
20. [P20 H2 PostgreSQL](#p20-h2-postgresql)
21. [P21 Docking](#p21-docking)
22. [P22 Werkzeuge](#p22-werkzeuge)
23. [P23 Layout](#p23-layout)
24. [P24 Bildschirme](#p24-bildschirme)
25. [P25 Figuren](#p25-figuren)
26. [P26 Figurenzugang](#p26-figurenzugang)
27. [P27 Figurenauswahl](#p27-figurenauswahl)
28. [P28 Weltbeitritt](#p28-weltbeitritt)
29. [P29 Besitz](#p29-besitz)
30. [P30 Löschen](#p30-löschen)
31. [P31 Kontowelt](#p31-kontowelt)
32. [P32 Landung](#p32-landung)
33. [P33 Sequenzlücken](#p33-sequenzlücken)
34. [P34 Gruppenauswahl](#p34-gruppenauswahl)
35. [P35 Gemeinsame Wiese](#p35-gemeinsame-wiese)
36. [P36 Referenzraster](#p36-referenzraster)
37. [P37 Referenzwege](#p37-referenzwege)
38. [P38 Freie Kamera](#p38-freie-kamera)
39. [P39 Vom Dorf zum Drachen](#p39-vom-dorf-zum-drachen)
40. [P40 Sichtlinien](#p40-sichtlinien)
41. [P41 Getrennte Beobachter](#p41-getrennte-beobachter)
42. [P42 Persönliches Gelände](#p42-persönliches-gelände)
43. [P43 Erkundung im zweiten Profil](#p43-erkundung-im-zweiten-profil)
44. [P44 Reise ins Dunkel](#p44-reise-ins-dunkel)
45. [P45 Querung nach Wiederaufnahme](#p45-querung-nach-wiederaufnahme)
46. [P46 Magierzugriff](#p46-magierzugriff)
47. [P47 Direkte Eingriffe](#p47-direkte-eingriffe)
48. [P48 Magierfenster](#p48-magierfenster)
49. [P49 Magierabnahme](#p49-magierabnahme)
50. [P50 Getrennte Entwürfe](#p50-getrennte-entwürfe)
51. [P51 Atomare Übernahme](#p51-atomare-übernahme)
52. [P52 Online bearbeiten](#p52-online-bearbeiten)
53. [P53 Editorabnahme](#p53-editorabnahme)
54. [P54 Geländeversionen](#p54-geländeversionen)
55. [P55 Texturprüfung](#p55-texturprüfung)
56. [P56 Geländepalette](#p56-geländepalette)
57. [P57 Materialabnahme](#p57-materialabnahme)
58. [P58 Kontrollierter Stopp](#p58-kontrollierter-stopp)
59. [P59 Kombinierte Last](#p59-kombinierte-last)
60. [P60 Wiederherstellung](#p60-wiederherstellung)
61. [P61 Lokaler Betrieb](#p61-lokaler-betrieb)
62. [P62 Verbindungspool](#p62-verbindungspool)
63. [P63 Parallele Anmeldung](#p63-parallele-anmeldung)
64. [P64 Anmeldefehler](#p64-anmeldefehler)
65. [P65 Gruppenfehler](#p65-gruppenfehler)
66. [P66 Eigenschaftsversionen](#p66-eigenschaftsversionen)
67. [P67 Bestandsmigration](#p67-bestandsmigration)
68. [P68 Besitzbelege](#p68-besitzbelege)
69. [P69 Privater Neuabgleich](#p69-privater-neuabgleich)
70. [P70 Serverereignisse](#p70-serverereignisse)
71. [P71 Besucherbedingungen](#p71-besucherbedingungen)
72. [P72 Dorfschmied](#p72-dorfschmied)
73. [P73 Mengenstapel](#p73-mengenstapel)
74. [P74 Taschen und Ausrüstungssätze](#p74-taschen-und-ausrüstungssätze)
75. [P75 Wirksame Werte](#p75-wirksame-werte)
76. [P76 Befristete Effekte](#p76-befristete-effekte)
77. [P77 Gegenstandsvarianten](#p77-gegenstandsvarianten)
78. [P78 Boden und Lager](#p78-boden-und-lager)
79. [P79 Persönliche Werkzeuge](#p79-persönliche-werkzeuge)
80. [P80 Abenteuergruppen](#p80-abenteuergruppen)
81. [P81 Gruppensicht](#p81-gruppensicht)
82. [P82 Livechat](#p82-livechat)
83. [P83 Lokale Reisen](#p83-lokale-reisen)
84. [P84 Ziel und Fokus](#p84-ziel-und-fokus)
85. [P85 Waffenintervall](#p85-waffenintervall)
86. [P86 Fähigkeitsquellen](#p86-fähigkeitsquellen)
87. [P87 Schadensanteile](#p87-schadensanteile)
88. [P88 Gleichzeitige Heilung](#p88-gleichzeitige-heilung)
89. [P89 Zauberauslösung](#p89-zauberauslösung)
90. [P90 Kampfbeteiligung](#p90-kampfbeteiligung)
91. [P91 NPC und Bedrohung](#p91-npc-und-bedrohung)
92. [P92 Bossversuche](#p92-bossversuche)
93. [P93 Kampfanzeige](#p93-kampfanzeige)
94. [P94 Tod und Wiederkehr](#p94-tod-und-wiederkehr)
95. [P95 Beiträge und Beuterecht](#p95-beiträge-und-beuterecht)
96. [P96 Persönlicher Aufstieg](#p96-persönlicher-aufstieg)
97. [P97 Qualität und Verzicht](#p97-qualität-und-verzicht)
98. [P98 Sieg und Abholung](#p98-sieg-und-abholung)
99. [P99 Klassenwahl und Wachstum](#p99-klassenwahl-und-wachstum)
100. [P100 Krieger im Kampf](#p100-krieger-im-kampf)
101. [P101 Schulen des Magiers](#p101-schulen-des-magiers)
102. [P102 Priester und Rückruf](#p102-priester-und-rückruf)
103. [P103 Schurke und Munition](#p103-schurke-und-munition)
104. [P104 Paladin und Auren](#p104-paladin-und-auren)
105. [P105 Klassenvergleich](#p105-klassenvergleich)
106. [P106 Preise und Geldbörse](#p106-preise-und-geldbörse)
107. [P107 Warenkorb beim Händler](#p107-warenkorb-beim-händler)
108. [P108 Persönlicher Rückkauf](#p108-persönlicher-rückkauf)
109. [P109 Direkter Spielertausch](#p109-direkter-spielertausch)
110. [P110 Ausbildung und Sammeln](#p110-ausbildung-und-sammeln)
111. [P111 Arbeit an der Schmiede](#p111-arbeit-an-der-schmiede)
112. [P112 Durchgängigkeit beim Besitzerwechsel](#p112-durchgängigkeit-beim-besitzerwechsel)
113. [P113 Gerichteter Dienstzugang](#p113-gerichteter-dienstzugang)
114. [P114 Persönliche Questchronik](#p114-persönliche-questchronik)
115. [P115 Gespräche mit dem Bauern](#p115-gespräche-mit-dem-bauern)
116. [P116 Gemeinsame Entdeckungen](#p116-gemeinsame-entdeckungen)
117. [P117 Tägliche Lieferungen](#p117-tägliche-lieferungen)
118. [P118 Örtliche Wiedergutmachung](#p118-örtliche-wiedergutmachung)
119. [P119 Persönliches Questbuch](#p119-persönliches-questbuch)
120. [P120 Erlernen einer Spezialisierung](#p120-erlernen-einer-spezialisierung)
121. [P121 Definitionen bearbeiten](#p121-definitionen-bearbeiten)
122. [P122 Verbundene Regelformulare](#p122-verbundene-regelformulare)
123. [P123 Isolierte Vorschau und Austausch](#p123-isolierte-vorschau-und-austausch)
124. [P124 Gemeinsame Aktivierung und Rücknahme](#p124-gemeinsame-aktivierung-und-rücknahme)
125. [P125 Das Abenteuer auf der Drachenwiese](#p125-das-abenteuer-auf-der-drachenwiese)
126. [P126 Nachvollziehbare Gegenbuchungen](#p126-nachvollziehbare-gegenbuchungen)
127. [P127 Kontrollierter Stopp und Wiederanlauf](#p127-kontrollierter-stopp-und-wiederanlauf)
128. [P128 Lastmessung im Rollenspiel](#p128-lastmessung-im-rollenspiel)
129. [P129 Lokale Gesamtabnahme](#p129-lokale-gesamtabnahme)
130. [P130 Lebenszyklus der Instanz](#p130-lebenszyklus-der-instanz)
131. [P131 Unabhängige Schritte](#p131-unabhängige-schritte)
132. [P132 Käufe und Sicherungen](#p132-käufe-und-sicherungen)
133. [P133 Automatische Spielnachrichten](#p133-automatische-spielnachrichten)
134. [P134 Feste Zonen](#p134-feste-zonen)
135. [P135 Bezahlte Reise](#p135-bezahlte-reise)
136. [P136 Instanzspeicher](#p136-instanzspeicher)
137. [P137 Dauerhafte Aufträge](#p137-dauerhafte-aufträge)
138. [P138 Kauf wiederholen](#p138-kauf-wiederholen)
139. [P139 Traglast prüfen](#p139-traglast-prüfen)
140. [P140 Dorfschmied prüfen](#p140-dorfschmied-prüfen)
141. [P141 Rechteckiges Level prüfen](#p141-rechteckiges-level-prüfen)
142. [P142 Sicht vergleichen](#p142-sicht-vergleichen)
143. [P143 Lokal schwenken](#p143-lokal-schwenken)
144. [P144 Gelände vergleichen](#p144-gelände-vergleichen)
145. [P145 Objekte verfolgen](#p145-objekte-verfolgen)
146. [P146 Ruhende Beobachter prüfen](#p146-ruhende-beobachter-prüfen)
147. [P147 Kodierung prüfen](#p147-kodierung-prüfen)
148. [P148 Wege prüfen](#p148-wege-prüfen)
149. [P149 Lokale Ausführung vergleichen](#p149-lokale-ausführung-vergleichen)
150. [P150 Zwei persönliche Ansichten vergleichen](#p150-zwei-persönliche-ansichten-vergleichen)
151. [P151 Platzierung und Ausfall prüfen](#p151-platzierung-und-ausfall-prüfen)
152. [P152 Betriebsänderungen prüfen](#p152-betriebsänderungen-prüfen)
153. [P153 Wartung und Rücksicherung](#p153-wartung-und-rücksicherung)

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

### P12 Datenbank

JADV-38, JADV-41, A-104. Nach dem Paketbau `scripts/check-database --service` mit PostgreSQL-17-Werkzeugen im PATH ausführen. Erfolg für H2 und PostgreSQL verlangen. ServerSettingsTest und Befehlsprobe prüfen. Erwartet sind 12 aus der Umgebung, keine Anlage durch Prüfung, identische H2-Bytes nach Bereitschaft, ein Erstpasswort für konkurrierende PostgreSQL-Prozesse, Ablehnung fehlender Rollen sowie weder stille Migration noch geöffneter Dienst oder Passwort bei gescheitertem Start. P13 prüft die Wechselpflicht. Verbundaufnahme ist ausgenommen.

JADV-41, JADV-43, A-17. Den [Test beider Profile](DEVELOPMENT_de.md#schemamigrationen) mit Wegwerfdaten starten. Sieben DatabaseIT-Fälle ohne Auslassung erwarten. Nach dem Neustart prüfen, dass jede Schemaversion genau einmal vorkommt und der bestätigte Testdatensatz erhalten ist. Der fehlgeschlagene Schreibvorgang darf keine Zeilen hinterlassen. Die Wiesenbytes müssen unverändert sein. Eine zukünftige Version und ein geschlossener PostgreSQL-Port müssen den Start verhindern. [Betriebsschritte wiederholen](OPERATIONS_de.md#datenbankprofile). Protokollanmeldung mit dem Testkonto prüfen. Nach Neustart mit Schema 41 die Indexspalten sent und id in dieser Reihenfolge prüfen. Überschreiben von Zugangsdaten und connectTimeout per Adresse ablehnen. Prüfen, dass der Leertest auch ein PostgreSQL-Großobjekt erkennt.

### P13 Konten

JADV-37–39, A-18. P12 durchführen. Die zwei gleichzeitigen Initialisierungen erzeugen genau einen Admin und eine Terminalausgabe. Nach dem Wechsel das alte Passwort ablehnen, das neue über den Neustart erhalten und bei konkurrierendem Entzug einen aktiven Administrator behalten. Erststart am Terminal wiederholen und beim Neustart keine Passwortausgabe erwarten.

### P14 Sitzungen

JADV-40. `./mvnw -pl server -am test` ausführen. SessionsTest erwartet genau einen Übernahmegewinner, Wiederaufnahme bei 29.999 ms, Freigabe bei 30.000 ms und sofortigen Entzug bei Abmeldung oder Sperre. Rückrufe vertreten die Spielfiguren. SessionsTest.admissionFailure, handoffFailure und mandatoryTakeover ausführen. Einen Ausbildungs- oder Figurenabruf unterbrechen und mit der ursprünglichen Sitzung wiederholen. Eine einzige Figur und das Pflichtformular zum Passwortwechsel prüfen. In SessionsTest.handoffDeadline jeden Leseversuch nach 29 Sekunden abbrechen und die Wiederholung bei 30 Sekunden ablehnen. In PriestTest.lostAcknowledgement eine zweite Figur vor der Klärung stoppen und die Position danach prüfen.

### P15 Browser

JADV-37–39. Frisches Browserprofil über Loopback verwenden und mit temporärem HTTPS-Zertifikat wiederholen. Erstpasswort des Admins wechseln, abmelden, registrieren, anmelden, Passwort wechseln und erneut anmelden. Fehlender Formularwert oder geschlossene Registrierung führen zur Ablehnung. Vor übergroßen Formularen die positive JDK-Antwortfrist prüfen.

### P16 Verwaltung

JADV-38 und JADV-39. Mit zwei Browsersitzungen alle vier Flagkombinationen prüfen. Nur Admins nach Erstwechsel dürfen verwalten. Zweiten Benutzer suchen, Sitzung beenden, sperren, aktivieren und Passwort zurücksetzen. Ablehnung im zweiten Browser und Schutz des letzten aktiven Administrators prüfen. Beim Zurücksetzen die Sicherung scheitern lassen. Eine Textantwort mit nutzbarem Ersatzpasswort und sofortige Sperre der alten Sitzung erwarten.

### P17 Protobuf

JADV-42. P12 starten. Zwei Clients verbinden, Befehle vor hello zurückweisen, übernehmen, alte Bindung ablehnen, trennen, wiederaufnehmen und wiederholten Schlüssel ablehnen. WSS gesondert mit vertrautem Testzertifikat prüfen.

### P18 JavaFX

JADV-37, JADV-38, JADV-42. Kontotest des Clients ausführen. Erstwechsel, zwei Registrierungen, Fehler bei Adresse und Passwort, Abmeldung und drei Wiederanmeldungen nach Serverneustart erwarten. Zuletzt gewählten Server und fehlende Zugangsdaten in der Adressdatei prüfen.

### P19 Sessions

JADV-39, JADV-40, JADV-42, A-19. Erweiterte Desktopprüfung ausführen. Den Datenstrom einmal kurz und einmal länger als 30 Sekunden trennen. Nach kurzer Trennung Wiederaufnahme und nach Fristablauf Neuanmeldung erwarten. Fortschrittsmeldung bei der Wiederaufnahme und Ergebnis in der aktiven Ansicht manuell prüfen. Bei Erfolg je nach wiederhergestellter Sitzung den Kontostatus oder die Meldung im Spiel prüfen. Übernahme abbrechen und beim zweiten Versuch bestätigen. Nur das zweite Fenster bleibt aktiv. Sitzung in Chromium beenden, HTTP 403 für Verwaltung als Magier prüfen, Registrierung schließen und aktives Konto sperren. Beide neuen Clients müssen Registrierung und Anmeldung ablehnen. Die exakte Zeitgrenze separat mit P14 prüfen. Elf Übernahmeangebote offen lassen und die Ablehnung eines zwölften prüfen. Eines abbrechen und die ursprüngliche Sitzung weiter nutzen.

### P20 H2 PostgreSQL

JADV-37 bis JADV-43, A-17 bis A-19. Gesamtprüfung am Ende des Entwicklungshandbuchs ausführen. P12–P19 auf frischen Datenbanken bestätigen. Der normale Maven-Lauf überspringt den externen Datenbankfall, daher den gesonderten Lauf kontrollieren. Drei wiederkehrende Konten ohne erneute Erstausgabe, kein Zugang nach Sperre, unveränderte JSON-Bytes und zwei spielbare Wiesenfenster bei gesperrtem Homebrew-Zugriff erwarten. Geprüft werden Kontodaten und Transport. Figurenbesitz und Erkundung liegen außerhalb der Prüfung.

### P21 Docking

JADV-44. Nach dem Paketbau `scripts/check-play` ausführen. Spielmenü und drei erlaubte Ränder prüfen. Karte darf nicht frei verschiebbar sein. Oben und in der Kartenmitte kein Werkzeug zulassen. Verlassen und wieder eintreten, damit eine neue Verwaltung angebunden wird. Prüfen, dass die Karte jeden Rand ablehnt. Nach den Spielprüfungen signalisiert der erste Spieler dem zweiten den Abschluss vor dem Prozessende. Beide müssen zur Profilauswahl zurückkehren und ihre Fenster schließen. Monotone Zeiten in robin.log und mira.log vergleichen. Bei Fristablauf fordert das Skript Threadzustände der noch laufenden Clients an. Mit JADV_TEST_NO_SIGNAL=1 einen Fehlschlag und die Freigabe des Ports prüfen. Diese Einzelbildschirmprobe getrennt von P24 werten.

Erfolgreiches Befehlsende und `OK: second client closed normally` verlangen. Bei Fehlern beider Clients `mira.log` und `robin.log` im ausgegebenen Verzeichnis prüfen.

### P22 Werkzeuge

JADV-44, JADV-45, A-20. P21 ausführen. Umgebung und Ereignisse öffnen, Mira prüfen, Inventar lösen, mit Ausrüstung gruppieren, Gruppe teilen, Inventar schließen und wieder öffnen. Danach zurücksetzen. Alle fünf Aufnahmen und Ausrüstungswechsel müssen weiter funktionieren. Nach blockiertem Weg die letzte Meldung prüfen.

### P23 Layout

JADV-44, A-21. Auf macOS `scripts/check-layout` ausführen. Vier erfolgreiche Starts erwarten. Eine geschlossene Lasche bleibt verborgen, ein gruppiertes Werkzeug kehrt zurück, das Inventar außerhalb der Bildfläche wird beim Start und über die laufende Rückholung erreichbar. Zurücksetzen stellt die Vorgabe her, defektes JSON wird ignoriert. Keine Magierdatei. Ein physischer Monitorwechsel ist eine gesonderte Geräteprüfung. LayoutCheck muss eine nur wenige Pixel sichtbare Titelleiste ablehnen. Das Layout vor dem Zurücksetzen im Menü verändern.

### P24 Bildschirme

JADV-44, JADV-45, A-20, A-21. Zunächst P20–P23 ausführen. Für die Geräteprüfung einen erweiterten Schreibtisch mit zwei unabhängigen Anzeigen, ein frisches Betriebssystem-Testprofil und den verpackten Wiesenclient verwenden.

1. Das Spiel auf der Hauptanzeige lassen. Inventarlasche auf die zweite Anzeige ziehen und loslassen. Ausrüstung rechts teilen, Umgebung links anzeigen und Ereignisse unten mit einem weiteren Werkzeug gruppieren. Oben und auf der Karte muss Andocken ausgeschlossen sein.
2. Inventar schließen, wieder öffnen, erneut auf die zweite Anzeige ziehen und regulär beenden. Mit beiden Anzeigen neu starten. Lage, Reihenfolge und Sichtbarkeit prüfen. Einen Gegenstand aus dem freien Fenster anlegen.
3. Zweite Anzeige im laufenden Spiel trennen. Die Titelleiste muss auf der verbleibenden Fläche erreichbar sein. Den Neustart ohne zweite Anzeige wiederholen. Layout zurücksetzen und neu eintreten. Version, Skalierung, Anordnung und Ergebnis jedes Übergangs festhalten. Simulierte Koordinaten allein belegen keine Geräteabnahme.

### P25 Figuren

JADV-43, JADV-46, JADV-47, A-22. Wie bei P12 `scripts/check-database` ausführen. Auf beiden Systemen vorhandene Konten migrieren. Zwei Schreibweisen bei verschiedenen Konten und zwei Anlagen bei vier Figuren gleichzeitig versuchen. Jeweils genau ein Erfolg. Unbekannte Rasse, sechste Figur und fremden Zugriff ablehnen. Nach erneutem Öffnen UUID, Namen, Rasse und Eigentümer vergleichen.

### P26 Figurenzugang

JADV-37, JADV-40, JADV-42, JADV-46, JADV-47. P12 ausführen. Binäre Anlage mit den Referenzbytes vergleichen. Doppelte Felder und Zugriff vor Passwortwechsel abweisen. Asta anlegen, auswählen, veraltete und fremde ID versuchen, übernehmen und wiederanschließen. Dieselbe UUID auf der Ersatzverbindung prüfen, kein privater Anmeldename in der Liste und kein Schreiben auf der alten Verbindung.

### P27 Figurenauswahl

JADV-39, JADV-46, JADV-47, JADV-48. Mit der Einrichtung aus P20 `python3 scripts/check-accounts.py --sessions` und `scripts/check-database --accounts` ausführen. Vorschau, Abbruch, Fehleingabe, fünf Figuren für Robin, Namenskollision bei Mira und beide Listen nach Neustart prüfen. P25 prüft die Servergrenze. Chromium muss Falk5 und Luna1 bei den richtigen Konten in der Verwaltung zeigen. Für Magier ohne Adminrecht 403 erwarten.

### P28 Weltbeitritt

JADV-40, JADV-43, JADV-47, JADV-48, A-23. P12 und P27 ausführen. Zwei Verbindungen bewegen sich unabhängig vom selben Start. Gespeicherten Ort, Hindernis und unbekannten Level in DatabaseIT.locations prüfen. SessionsTest.checkpoint liest vor und bei zehn Sekunden, nach Abbruch, Wiederanschluss und Abmeldung. Eine ruhende Figur nach Übernahme und keine alte Steuerung erwarten. Der Client muss Sehstärke 100 zeigen und zur Auswahl zurückkehren.

### P29 Besitz

JADV-43, JADV-48, A-24. P12 und P27 ausführen. DatabaseIT erzwingt nach dem Schreiben einen Fremdschlüsselfehler. Bestand und Fristen müssen gleich bleiben. Zwei Verbindungen beanspruchen dasselbe Schwert, nur ein Inventar enthält es. Nach Ablegen den Auftrag wiederholen und dann zum Zweihänder wechseln. Beobachtersicht und exakten Bestand nach Neustart vergleichen. Nachschub zum Fälligkeitstermin prüfen. Der Clienttest klickt das Schwert an und findet die Haupthand nach Neustart belegt.

### P30 Löschen

JADV-40, JADV-43, JADV-46, JADV-48, A-25. P12 und P27 ausführen. Löschen von Abschied abbrechen, zwei Einträge prüfen, bestätigen und nach Neustart nur Luna1 erwarten. Webliste prüfen. SessionsTest lässt eine Bestätigung verfallen. DatabaseIT weist veraltete IDs, falschen Namen und fremden Eigentümer ab. Nach erzwungenem Abbruch Besitz, Ort und Fristen vergleichen. Nach Bestätigung unveränderte andere Figur, freien Namen und neue UUID erwarten.

### P31 Kontowelt

JADV-39, JADV-40, JADV-43, JADV-45–48, A-22 bis A-25. Gesamtprüfung in frischer Kopie ausführen. P25–P30 in beiden Datenbanksystemen einschließlich Migration prüfen. Je Clientlauf zwei Konten anlegen, fünf Plätze füllen, Kollision versuchen, Vorschau prüfen und Schwert aufnehmen. Nach Neustart dieselbe belegte Hand, korrekte Namen je Konto in Chromium und keine gelöschte Figur erwarten. P20–P23 wiederholen und die tatsächliche Bildschirmzahl für P24 gesondert notieren.

### P32 Landung

JADV-49, JADV-48. PatrolTest mit den Welttests ausführen. Eine Strecke mit allen vier Sperrkombinationen prüfen. Gelände sperrt stets. Unterwegs eine Sperre aktivieren und den Halt vor dem Hindernis prüfen. Landestelle in Schritt 181 belegen und für 182 freigeben. Erst Flug, dann Gehen ohne Verdrängung erwarten. Leere Welt nach abgelaufener Frist erneut betreten und genau ein neues Angebot zählen.

### P33 Sequenzlücken

JADV-40, JADV-48, JADV-51. UpdatesTest und P12 ausführen. Kompakte Änderung und ursprüngliche Sicht einschließlich Animationszeit vergleichen. Eine Antwort mit poll verwerfen und bei der nächsten regulären Antwort Basis null und identisches Inventar prüfen. Beitritt und Austritt eines weiteren Clients beobachten. Bei Übernahme und Wiederaufnahme neue Ausgangssicht und Sperre der vorherigen Steuerung prüfen. In RecoveryTest den Verbindungsversuch vor dem Öffnen und während der Begrüßung abbrechen. Beide Verbindungen müssen schließen und die Prüfung vor Wiederaufnahme muss scheitern. In UpdatesTest eine ältere Vollbildrevision bis zum Zurücksetzen des Besuchs ablehnen. Beim Wiedereintritt das alte Fenster behalten. Bild bis zum nächsten sichtbaren Frame verweigern. Nach Abgleich die ursprüngliche Anfragenummer prüfen und einen unangeforderten Beleg beim manuellen Abruf abweisen.

### P34 Gruppenauswahl

JADV-50, JADV-51, A-26. Nach dem Paketbau python3 -B scripts/check-accounts.py ausführen. Falk2 und Luna1 treten aus getrennten Profilen bei und wählen einander am gemeinsamen Namensschild aus. Eine Liste offen lassen. Im selben JavaFX-Aufruf zwei Ziele anklicken und den Ring mit der unveränderten Startposition vergleichen. Als Endposition 20 / 15 und beim Trennen der Namen das Schließen der alten Liste erwarten. Die Überlagerung rechts anklicken, eine Figur wählen und ihre Aktionen prüfen. Eine verschwundene Figur darf keine anbieten.

### P35 Gemeinsame Wiese

JADV-40, JADV-41, JADV-43, JADV-48–51. In embeddedLifetime keine Schreibverzögerung und nach Wiederöffnen nur den bestätigten Datensatz erwarten. P31–P34 und danach python3 scripts/check-accounts.py --crowd ausführen. 10, 50 und 100 Teilnehmer müssen vom gemeinsamen Start getrennte Punkte erreichen und zurückkehren. Bei 98 verbliebenen Testfiguren wählen sich zwei Spielfenster gegenseitig aus 100 Namen aus. Nach der Trennung klicken beide denselben Schild an. Nur ein Inventar darf ihn enthalten. Nach 61 Sekunden ohne Spieler genau einen neuen, auch beim nächsten Abruf unveränderten Schild erwarten. Vorbereitungszeit und Reisezeiten getrennt festhalten. Prüfe am Start den Rückkehrer, Drachen, Schmied und Bauern. Am Schild sind die beiden Dorfbewohner außer Sicht. Prüfe dort zweimal die neue Schildkennung.

### P36 Referenzraster

JADV-52, JADV-54, A-27. FrontierTest und SpatialIndexTest mit den Modultests ausführen. Die leere Karte lädt am Dorf eine Seite, bei x=32 die zweite. Haus mit erster Platzierung vergleichen. Fluss, beide Brückenkanten, Waldpfad und Ziele prüfen. 256 weitere Seiten besuchen und zurückkehren. Höchstens 128 bleiben im Speicher. 100 Abfragen gegen eine Vollsuche über 10.000 reproduzierbare Positionen sowie getrennte Grenz- und Entfernungsfälle prüfen.

### P37 Referenzwege

JADV-41, JADV-43, JADV-52, JADV-54, A-28. TravelTest und P12 ausführen. Gebäude betreten, Waldpfad und Brücke überqueren, Höhle und Ruine besuchen, dann das Drachengebiet und x=4095 erreichen. Unterwegs jede Position mit dem Index vergleichen. Brücke nach Planung sperren und Halt am Westufer beobachten. DatabaseIT prüft abweichende Levelwahl, älteren Wiesenbestand und Rückkehrdaten nach Verlassen.

### P38 Freie Kamera

JADV-51–53, A-29. PatchTest und python3 scripts/check-accounts.py mit und ohne --frontier ausführen. Beide Zoomgrenzen und Rückprojektion prüfen. Zur entfernten Ecke schwenken und per Knopf zurückkehren. Unveränderte Position, weniger als ein ganzes gezeichnetes Fenster, begrenzte Anfangssicht, keine Geländedaten bei unverändertem Abruf, neue Kopie nach ausgelassener Antwort und gleiches Laufziel beim Fernblick prüfen.

### P39 Vom Dorf zum Drachen

JADV-51–54. P35–P38 ausführen. Für H2 python3 scripts/check-accounts.py --frontier und für temporäres PostgreSQL scripts/check-database --frontier verwenden. In beiden Protokollen dieselben neun Ankünfte einschließlich Haus an der Chunkgrenze und beider Flussufer erwarten. Letzten Punkt nach Neustart bestätigen. TravelTest sperrt die Querung separat nach Erteilung des Auftrags. Gruppenspiel und genau einen Gewinner des Schilds auf beiden Karten prüfen. Für den Kampf gegen den Schmied und die Belohnungen python3 scripts/check-accounts.py --sessions auf der Wiese ausführen. Die beiden ursprünglichen Profile, Layout und Start ohne Homebrew prüfen.

### P40 Sichtlinien

JADV-55 und JADV-56. SightTest ausführen. Bei Sehstärke 100 den Menschen bei 10, 18,75, 25 und 26 m sowie jeweils einen Millimeter davor und dahinter prüfen. Identität, Erscheinung, Silhouette und an der letzten Grenze Sicht nur beim Verlassen erwarten. Münze, Dolch, Schwert, Tarnung, Drache und Leuchtfeuer prüfen. Eine Wand verdeckt schon bei 1 m. Wasser sperrt nur den Weg. Beide Beobachter und die Distanzstichprobe vergleichen. Zusätzlich prüfen mit SightTest.edgeRays. Bei Strahlen entlang einer Feldkante beide Seiten innerhalb der Karte prüfen. Das betrachtete undurchsichtige Zielfeld bleibt sichtbar.

### P41 Getrennte Beobachter

JADV-51, JADV-55 und JADV-56. PerceptionTest mit Stärke 50 und 100 am selben Ursprung ausführen. Verborgene Schwert-UUID, Drache und Licht, Mauer im selben Schritt, Namensverlust, unterdrückte Ziele und ein neues Vollbild beim Rückzug prüfen. In DatabaseIT das öffentliche Schwertmodell mit der privaten Kennung vergleichen und beide nach Ausrüstungswechsel erneut prüfen. Beide Desktopprofile starten und zum Schild gehen lassen.

### P42 Persönliches Gelände

JADV-43 und JADV-57. P12, KnowledgeTest, SessionsTest, PatchTest und CameraCheck ausführen. Das Testzeichen hinter der Wand muss fehlen. Die Brücke bleibt auch nach Neuaufbau bis zur Wiederentdeckung im Gedächtnis. Leere Seiten einer anderen Figur, ersten Prüfpunkt bei 10 s, Speicherung beim Verlassen und Löschkaskade prüfen. Speicherprüfungen mit temporärem PostgreSQL wiederholen.

### P43 Erkundung im zweiten Profil

JADV-57 und JADV-58. Paketkontrolle und P39 ausführen. **Ansicht → Erkunderkarte**, Markierung, dunklen unbekannten Bereich und graue Höhle bei 81 / 19 vom Drachengebiet aus prüfen. AccountCheck prüft einen gezeichneten Bildpunkt, das wiederhergestellte Werkzeug und anschließend ein frisches Benutzerverzeichnis. check-layout und check-play ausführen. Nur die beiden lokalen Profile erhalten beim Eintritt die vollständige Wiese.

### P44 Reise ins Dunkel

JADV-58. TravelTest, P39 und P43 ausführen. Unbekannten Raum bei 14 / 20 auf der angedockten Karte anklicken und Ankunft in der Feldmitte erwarten. Die übrigen acht Ziele in der Spielansicht anklicken. Den gepaarten Mauertest, die erinnerte Brücke, die tatsächliche Sperre und die Reise zum entfernten Rand vergleichen. Zusätzlich prüfen mit KnowledgeTest.grassFixture und KnowledgeTest.nearFace. Wege neu prüfen, wenn ein Feld mit einem festen Hindernis bekannt wird, auch auf Gras.

### P45 Querung nach Wiederaufnahme

JADV-43, JADV-51 und JADV-55–58. P35–P44 mit frischen Paketen durchführen. Mit DatabaseIT.oldCrossing die Brücke zwischen Beobachtungen ändern. Erste Ausgangssicht und wiederaufgenommene Sitzung vor dem Besuch am Ufer vergleichen. Gespeicherte Berichtigung prüfen. Reise mit H2 und PostgreSQL durchführen, das frische Profil und die Paketkontrolle prüfen.

### P46 Magierzugriff

JADV-39 und JADV-59. WizardTest.access mit Admin, gewöhnlichem Konto und Magier ausführen. 256 Bereiche und 16.777.216 Felder bei unverändertem persönlichen Ausschnitt erwarten. Rolle entziehen und neu vergeben, trennen und fortsetzen. Jedes Mal erneutes Einschalten verlangen. In DatabaseIT die leere Schwertstelle, die Restzeit und die drei losen Stücke nach dem Wettlauf prüfen.

### P47 Direkte Eingriffe

JADV-43, JADV-60 und A-32. WizardTest und DatabaseIT mit beiden Speicherprofilen ausführen. Alle sieben Befehle für Spieler und Admin sowie nach Entzug abweisen. Unterbrochene Reise, ungültigen Teleport, neues Patrouillenzentrum, Typwechsel, Entfernen, manuellen Nachschub, geschützten Besitz, Rücknahme und genau sieben erfolgreiche Protokolleinträge prüfen.

### P48 Magierfenster

JADV-59 und JADV-60. Magierszenario mit der paketierten Anwendung starten. Vor Erteilung keinen Menüpunkt erwarten, danach dragon finden und 256 von 256 Bereichen laden. Negatives X abweisen, Schwert erzeugen und entfernen, schließen und erneut öffnen. Im Browser entziehen. Leere Liste, ausgeblendetes Menü, gespeichertes Magierlayout und unveränderten persönlichen Ausschnitt prüfen.

### P49 Magierabnahme

JADV-39, JADV-43, JADV-59 und JADV-60. P45 bis P48 mit sauberem Neubau und beiden Datenbankprofilen wiederholen. Prüfen, dass ein reiner Admin keinen Zugriff erhält. Ursprünglichen Nebel nach Magiermodus und erneut nach Verbindungsaufbau prüfen. Sieben erfolgreiche Eingriffe mit den Protokollzeilen vergleichen.

### P50 Getrennte Entwürfe

JADV-61 und A-33. Im lokalen Dateitest die beiden Szenarien speichern und erneut öffnen. Vier Pinselvorschauen, Ziehen, Rückgängig und Wiederholen prüfen. Ein Bauteil mit 4 × 3 Feldern bei 62 / 14 und 62 / 94 mit getrennter Instanzänderung vergleichen. Verwerfen und Nachbar, Verlauf, Grenzen und feste Basis prüfen.

### P51 Atomare Übernahme

JADV-43, JADV-54, JADV-57, JADV-61 und JADV-62. EditorTest, FrontierTest, WizardTest und DatabaseIT ausführen. Nach Vorprüfung den zweiten Spieler auf den Rand bewegen. Beide Felder ablehnen. Zurückgehen, übernehmen und Ansichten vergleichen. Konflikte und unabhängige Änderungen, NPC, Stücke und Stellen, Speicherfehler, Ebenen, Neustart und geprüfte Rücknahme kontrollieren.

### P52 Online bearbeiten

JADV-57, JADV-61 und JADV-62. Auf frischer Datenbank P48 wiederholen. In der laufenden Instanz Wasser bei 64 / 15 malen. Rückgängig machen, wiederholen, prüfen, Version 1 übernehmen und vergleichen. Wechsel von Brücke zu Wasser kontrollieren. Als Version 2 zurücknehmen. Ursprünglichen persönlichen Ausschnitt und erfolgreiche Reise nach Verlassen des Magiermodus prüfen.

### P53 Editorabnahme

JADV-57, JADV-61 und JADV-62. P49–P52, scripts/check-editor und Datenbankprüfungen wiederholen. Brücke mit 4 × 3 Feldern in zwei Sitzungen vergleichen, Belegung abweisen, Besucher versetzen, übernehmen, neu starten, zurückkehren und zurücknehmen. Ursprüngliche und spätere Instanz mit zwei Platzierungen des Brückenbauteils prüfen.

### P54 Geländeversionen

JADV-62, JADV-63 und A-34. SurfaceTest, WizardTest und DatabaseIT ausführen. Nach einer Sekunde 4 m auf Gras und 2 m im Sumpf erwarten. Unabhängige Wege und Sicht, ungültige Werte, getrennte Verwendungen, alte und erneuerte Beobachtungen, Berechtigung und zwei Versionen nach Neustart prüfen.

### P55 Texturprüfung

JADV-64 und A-35. Privates RGB-Muster erzeugen. Falsche Maße, beschädigte und übergroße Daten, fehlende Erlaubnis und Upload nach Entzug abweisen. Gespeicherte Bytes prüfen, vor Beobachtung keinen Zugriff und danach Abruf erwarten. Ein Download bei zwei Cacheöffnungen, ein weiterer nach Beschädigung. Ein Bild mit falschem Prüfwert liefern. Grundfarbe und bestehende Verbindung erwarten. Ein Transportfehler muss weiter den Wiederanschluss auslösen. Dieselbe Kachel 64-mal wiederholen. Einen gemeinsamen Atlasplatz und getrennte Plätze für andere Grundfarben und Schattierungen prüfen.

### P56 Geländepalette

JADV-62, JADV-63 und JADV-64. Nach P52 Grundfarbe und Bild in der Vorschau prüfen. Fehlende Erlaubnis abweisen, das erklärte Muster mit 50 Prozent Tempo anlegen, 20 / 15 bemalen und normales Fenster, Grundfarbe und gespeichertes PNG vergleichen. Zum Weg zurückkehren.

### P57 Materialabnahme

JADV-62, JADV-63 und JADV-64. P53–P56 mit beiden Profilen wiederholen. Zwei verschiedene erinnerte Zeichen nahe der Höhle, genau ein geprüftes Bild je Profil und erfolgreiche Darstellung nach neuer Anmeldung ohne Magierrecht verlangen. Lokale Dateibearbeitung erneut prüfen.

### P58 Kontrollierter Stopp

JADV-65. Verbindungs-, Spieler-, Schritt- und Bytezahlen prüfen. Magier ohne Adminrecht, unverändertes Einmalpasswort und fehlende Bestätigung abweisen. Stopp bestätigen, Trennung und Zugangssperre prüfen. Mit demselben Bestand neu starten und erneut anmelden.

### P59 Kombinierte Last

JADV-65 und A-36. Zuerst `./mvnw -pl world -am test` ausführen und in PatrolTest.groundFrame die 128 näheren von 129 Stücken auf zwei Seiten prüfen. Für die ganze Lastreihe dasselbe Datenbankprofil wählen. Lasttreiber mit 10, 50 und 100 Teilnehmern ausführen. Offene Verbindungen und aktive Spieler, zwei Magier, 1000 NPCs und 10000 Stücke im gemeinsamen Bestand abgleichen. Jeder abwesende Paladin besitzt acht Stücke. Im Grenzland lokal 9280, 9600 und 10000 Stücke in dieser Reihenfolge erwarten. Genau einen Besitzer, eine Rückkehr und abgewiesene Rechteerhöhung prüfen. Rechenkosten, Zeitabstände, Abfragen, Datenvolumen, Speicher und Darstellung getrennt mit vollständiger Suche vergleichen.

### P60 Wiederherstellung

JADV-43 und JADV-66. Nach bestätigter Aufnahme und Teleport Prozessende erzwingen. Genaues Stück, Frist, bestätigte Position und frühere Erkundung vor dem Anmelden prüfen. Fehlerhaftes Paket und Magierbefehl nach Entzug abweisen, während eine andere Figur beweglich bleibt. Über die Adminseite stoppen und neue Erkundung prüfen. Getrennt unter H2 und PostgreSQL wiederherstellen. Nach Fristablauf mit genau einem neuen Angebot und dem ursprünglichen Stück im Besitz wieder eintreten.

### P61 Lokaler Betrieb

JADV-43, JADV-65 und JADV-66, A-36. Mit clean verify neu bauen und PostgreSQL gesondert prüfen. P23 lokal prüfen und P24 bis zur Verfügbarkeit zweier echter Anzeigen getrennt führen. P31, P35, P39, P45, P49, P53 und P57 auf den betroffenen Profilen wiederholen. Zähler aus P58 gegen die Geräte aus P59 prüfen und P60 mit gesondert wiederhergestellter Datenbank nachweisen. Antwortzeiten, Überschreitungen, Wiederherstellung und offene Geräteprüfungen einzeln ausweisen. Paketinhalte und Weitergabegrenzen erneut prüfen.

### P62 Verbindungspool

JADV-41, JADV-43, JADV-65, JADV-67, A-17 und A-37. Datenbanktests auf H2 und PostgreSQL durchführen. Freie Sitzung wiederverwenden. Zwei Transaktionen gleichzeitig halten und unterschiedliche IDs prüfen. Eine dritte Ausleihe muss auslaufen, eine spätere Anfrage gelingen. Ungültige Grenzen ablehnen. Rücknahme, Rücksetzen der Isolation und Dateifreigabe prüfen. In der Adminseite nach Neustart die Arbeitsgrenze prüfen. Nach bestätigtem Schreiben einen Fehler beim Schließen auslösen. Das bestätigte Ergebnis erwarten.

### P63 Parallele Anmeldung

JADV-37, JADV-40, JADV-42, JADV-65, JADV-68 und A-38. LoginTest ausführen. Vier Anmeldungen vor dem Passwortvergleich anhalten und bei freien Verbindungen einen Spielschritt prüfen. Überlauf, Wartefrist, Unterbrechung, aktuelle Rollen, Passwortwechsel, Zurücksetzen, Sperre und Stopp prüfen. Den Anmeldetest mit dem Serverpaket für beide Datenbanken starten. Bei je zwölf Web- und Spielanfragen für dasselbe Konto zwölf Browsersitzungen, eine Spielsteuerung und elf Angebote erwarten. Zwei abgeschlossene Schritte während der vier angehaltenen Prüfungen nachweisen. Beim Freigeben der Anmeldungen mit einem weiteren Spieler abfragen. Mindestens zwei Antworten und fortschreitende Schritte auch bei Abschluss vor dem nächsten Schritt verlangen.

### P64 Anmeldefehler

JADV-37, JADV-42 und JADV-69. Anmeldefehler mit frischem Profil prüfen. Zwei Adresshinweise und einen Verbindungsfehler erwarten. Nach jeder Meldung ist das Passwortfeld leer und der Verlauf unverändert. P18 mit richtigem Server und falschem Passwort prüfen.

### P65 Gruppenfehler

JADV-50. Wie im Entwicklungshandbuch den zweiten Spieler weglassen. Genau den Fehler der Gruppengröße, das abgeschlossene JavaFX-Ende und einen Fehlerstatus ohne nativen Absturz verlangen. P34 mit beiden Spielern wiederholen und zwei reguläre Prozessenden prüfen. Für den fehlenden Mitspieler `python3 -B scripts/check-accounts.py --group-failure` ausführen.

### P66 Eigenschaftsversionen

JADV-70, A-40. Im Projektverzeichnis mit PostgreSQL-17-Werkzeugen im PATH wie in P12 `scripts/check-database` starten. CatalogTest und beide Profile von DatabaseIT prüfen. Zwei Schwerter beginnen mit 12. Nach Umbenennung und Neustart beim ersten 75 erwarten, beim zweiten zunächst kein Merkmal und nach Rücksetzen 12, bei einem neuen Schwert 22. Zyklus, Paketkonflikt, unbekannten Typ und veraltete Änderungen abweisen. Diese Prüfung umfasst nur interne Serveraufrufe.

### P67 Bestandsmigration

JADV-71, A-41. Wie in P12 `scripts/check-database` ausführen. Auf H2 und PostgreSQL kopiert MigrationProbe den Altbestand und ergänzt zwei Schilde am selben Ort. Letzten Schreibzugriff auf den Kopf nach den Stückeinträgen ablehnen. Unveränderte Quellbytes, keine teilweisen Orte und einen erfolgreichen zweiten Versuch erwarten. Einen Schild nach Umbenennung verschieben. Nach Neustart zwei verschiedene UUIDs, Revisionen 2 und 0 und Bestandsversion 43 erwarten. Ein älterer Schreibversuch scheitert. Hier kommen synthetische Daten zum Einsatz.

### P68 Besitzbelege

JADV-72, A-42. Wie in P12 `scripts/check-database` starten. Unter H2 und PostgreSQL zwei gleiche Aufnahmen konkurrieren lassen. Genau eine Buchung erwarten. Stück anlegen, neu starten und Aufnahme wiederholen. Ursprüngliche UUID, Zeitpunkt, Kennzeichen und Revision 1 vergleichen, während der aktuelle Stand auf Revision 2 bleibt. Anderes Ziel und veraltete Revision ablehnen. SessionsTest hält 32 Aufrufer fest, weist den nächsten ab und prüft vollständige Rückgabe der Kapazität. Auf eigener H2-Datei Sicherungen ablehnen, 29999 und 30000 ms vergleichen und Schreiben wieder ermöglichen. P67 nach der nächsten Schemaänderung erneut prüfen.

### P69 Privater Neuabgleich

JADV-73, A-43. Im Projektverzeichnis clean verify, `scripts/check-database` wie in P12 und `python3 -B scripts/check-accounts.py` mit der gebauten App ausführen. In UpdatesTest eine Änderung verlieren, gefälschte Belege abweisen und ältere Ansichten lesen. In DatabaseIT aktuellen Gesamtbesitz und ursprünglichen Aufnahmebeleg nach Anlegen prüfen. Der andere Spieler erhält keinen Beleg. Nach Übernahme scheitert die alte Verbindung. SlowProbe lässt nach Versionsfehler einen Empfänger ungelesen, während eine andere Figur fortschreitende Schritte erhält. In der App das Schwert vor und nach Neustart mit getrennten Profilen prüfen. Die kontrollierte Lücke entsteht auf Protokollebene. In UpdatesTest direkte Belege für take, equip und unequip annehmen. Jeweils Kennung, Aktion oder Stück ändern und Ablehnung erwarten. Den Beleg im Ersatzbild weglassen und das ursprüngliche Ergebnis erwarten. Ein widersprüchliches zweites Ergebnis abweisen.

### P70 Serverereignisse

JADV-74, A-44. Im Projektverzeichnis `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Unabhängige Bauern, einen privaten Timer und keine Zustellung nach Entfernen erwarten. Unbekannte Klasse und falsche Parameter abweisen, deterministische Unterbrechung, begrenzte Verzweigung und Fehlerisolation prüfen. Ein getrennter H2-Leser muss im Aufruf den Beleg sehen. Ablehnung und Wiederholung erzeugen keine Reaktion. Für die Laufzeitgrenze die Testuhr verwenden. 257 Reaktionen vor dem Kopieren ablehnen und einen Alarm ohne Abonnement abweisen.

### P71 Besucherbedingungen

JADV-75, A-45. `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=ConditionsTest,GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Für Mira ein Angebot, für Robin bei 99 ms drei und bei 100 ms keinen Rabatt erwarten. Der festgehaltene Wurf bleibt 7. Alle sieben Grade, ungültige Verneinung, Zyklen, verschachtelte Gruppen, Ganzzahlgenauigkeit und unterdrückte Werte prüfen. Kein geheimer Grund darf in einem Angebot erscheinen. Die Probe prüft die Serverentscheidung unabhängig vom Spielclient.

### P72 Dorfschmied

JADV-76, A-46. Clean verify, scripts/check-database wie in P12 und python3 -B scripts/check-accounts.py mit der gebauten App ausführen. Gleichzeitige Besucher vor und nach der ersten Vorstellung vergleichen. Ablehnung nach Ablauf, Weggehen, fremdem Schlüssel, Beziehungswechsel und Respawn prüfen. In einem Spielprofil vorstellen. Nach Neustart dort die Begrüßung für Rückkehrer und im zweiten Profil eine eigene erste Begrüßung erwarten.

### P73 Mengenstapel

JADV-77, A-47. Clean verify und beide isolierten Datenbankprofile aus P12 ausführen. PackingTest prüft 17 plus zehn, 40 Plätze, Überlauf, Teilung, Zusammenführung sowie jede Schwelle mit einem Gramm Abstand in beide Richtungen. PackingProbe lädt nach Übergabe neu, prüft den Beleg für eine erloschene UUID und lässt zwei Empfänger gleichzeitig zugreifen. Genau eine Buchung und insgesamt 21 Tränke mit 5.250 g erwarten. UpdatesTest weist fremde Mengen zurück. Zusätzlich prüfen mit PerceptionTest.strengthChange. Geänderte Tragkraft bereits vor dem nächsten Bewegungsschritt anwenden, auch bei unverändertem Besitz.

### P74 Taschen und Ausrüstungssätze

JADV-78, A-48. scripts/check-database --roleplay und clean verify nach P12 ausführen. GearTest prüft vier Plätze, einen reinen Pfeilköcher, verbotene Verschachtelung, Gewichtsreduktion, zwei Ringe und zyklische Voraussetzungen. Ein Zweihänder verdrängt beide Handstücke nur bei genug Platz. EquipmentProbe speichert einen Satz, liest ihn in einer weiteren Transaktion, füllt die vierte Tasche, lädt den gebuchten Inhalt erneut und weist fremde Besitzer oder fehlende UUIDs zurück. Beide Profile in der Ausgabe von RolePlayTest erwarten.

### P75 Wirksame Werte

JADV-79, A-49. scripts/check-database --roleplay GearTest,PackingTest,AttributesTest,ConditionsTest,GameEventsTest,TravelTest,SessionsTest ausführen. Beide Figuren mit Glücksbringer in einer Tasche und Schwert in der Hand vergleichen. Zuerst 25, nach Teilung von sieben Pfeilen weiter 25 und ohne Schwert 20 erwarten. Datentypen, gezielte Neuberechnung, private Ursachen, Rundung und Zyklusabweisung prüfen. Ring auf beiden Datenbanken erneut laden. Tragkraft einmalig 32 kg.

### P76 Befristete Effekte

JADV-80, A-50. scripts/check-database --roleplay EffectsTest,GameEventsTest,AttributesTest,KnowledgeTest,SightTest,TravelTest,SessionsTest ausführen. Nach Auffrischung zwei Impulse zu sieben Punkten pro Sekunde bis zum exakten Endtermin prüfen. Effekte aussetzen, entfernen und wiederherstellen. In EffectsTest.overlap vor der Zustellung noch einmal speichern und laden. Genau eine Ablaufmeldung erwarten. In clockOverflow müssen alle Uhren ihren Stand behalten. 300 Impulse in 256 und 44 aufteilen. Auf beiden Datenbanken betrachten zwei unbewegte Figuren eine Aura für einen Schritt. Im zweiten verschwindet die entfernte Figur und das erkundete Gelände bleibt bekannt. Bei Blindheit darf sich auch der nahe Schmied nicht ansprechen lassen. In EffectsTest.backlog zwei Gruppen mit je 256 periodischen Effekten ablaufen lassen. Alle 256 Dauerboni müssen weiter Platz haben und fällige Impulse weiter eintreffen. 300 Intervalle vorrücken, stärkere Quelle aktivieren und ohne Zeitfortschritt nachholen. Erst 256, dann 44 Impulse erwarten, danach drei stärkere und zwei schwächere. Bei 605 Intervallen nach Intervall 600 einen stärkeren Dauerbonus für drei Intervalle hinzufügen. 256, 256 und 90 Impulse erwarten. Zusätzlich prüfen mit EffectsTest.delayedResume, EffectsTest.delayedSuspension, GameEventsTest.tiedAlarms. Bei Unterbrechung und Wiederherstellung zählt die Berechtigung zum Fälligkeitszeitpunkt. Sonst gleiche Alarme in Einreihungsfolge auslösen. In EffectsTest.stackedDebt zuerst 256 Impulse prüfen, dann 44 einfache und 212 doppelte, nach Wiederherstellung 88 doppelte und einen dreifachen.

### P77 Gegenstandsvarianten

JADV-81, A-51. scripts/check-database --roleplay CraftTest,GearTest,PackingTest,AttributesTest,ItemTest,EffectsTest,GameEventsTest,TravelTest,SessionsTest ausführen. Sechs Stufen des Zauberstabs für einen Magier prüfen. Ein Schwert für diese Klasse und eine fehlende Variante abweisen. Ein gewöhnliches Schwert mit Kraft +5 versehen, beim Anlegen binden, verschleißen und reparieren. Pool schließen, Datenbank neu öffnen und das gesamte Stück vergleichen. Tragkraft von 40 kg, 30 kg und wieder 40 kg erwarten. Sockelentnahme ohne und mit Schmied versuchen. Stärkeüberlauf auch bei vorübergehendem Ausgleich durch Abzüge ablehnen. Edelsteinentnahme mit zwei verschiedenen Rucksackgrenzen wiederholen.

### P78 Boden und Lager

JADV-82, A-52. scripts/check-database --roleplay CustodyTest,GearTest,PackingTest,ItemTest,CraftTest,AttributesTest ausführen. Ring einlagern und null Gramm bei 30 kg Tragfähigkeit prüfen. Entnehmen, ablegen, entladen und vor Freigabe zurückkehren. Besitzer und Gast bei 29999 und 30000 ms sowie Aufnahme bei 899999 und 900000 ms prüfen. Unsichere Kartenänderung und geschützte Zerstörung abweisen. Zwei Schreiber konkurrieren lassen, neu öffnen und UUID zählen.

### P79 Persönliche Werkzeuge

JADV-83, A-53. scripts/check-database --roleplay GearTest,PackingTest,EffectsTest,CustodyTest,AttributesTest,ItemTest ausführen, Client und Server paketieren. python3 -B scripts/check-accounts.py starten. Zwei getrennte Profile, gewöhnliches Schwert, Auswahl per Eingabetaste, Ablegen per Knopf, Anlegen per F1, wiederhergestellte Fenster und fehlendes F12-Ziel prüfen. Köcher an Platz zwei, befristete Wirkung und Ring kontrollieren. Volles Inventar, veraltete Revision und fremde Figur abweisen. Genau einen Beleg bei Wiederholung und keine internen Ursachen oder privaten Stapeldaten erwarten. Beim Ziehen das Inventar ändern. Das Ablegen muss das Stück am bisherigen Ort lassen.

### P80 Abenteuergruppen

JADV-84, A-54. ./mvnw -pl server -am -Dtest=GroupsTest,SessionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test ausführen. Um Platz sechs konkurrieren. Während der Sperre von Platz drei die Leitung wechseln. Zuerst den Kampf der Nachfolge beenden und fortbestehende Sperre prüfen. 29999, 30000, 329999 und 330000 ms, Übernahme, freiwilligen Austritt, Ablehnung, Doppelmitgliedschaft, ungültige Angebote und neue Serververwaltung prüfen. TacticsTest.permissions und SessionsTest.gate prüfen. Über Levelgrenzen öffentliche Ressourcen ohne Koordinaten und nach Trennung einen Platz ohne aktuelle Werte erwarten. Nach dem Paketbau mit `python3 -B scripts/check-accounts.py --login-errors` den Platz und den Rest unter eins prüfen.

### P81 Gruppensicht

JADV-85, A-55. ./mvnw -pl server -am -Dtest=TacticsTest,GroupsTest,EffectsTest,TravelTest,FrontierTest,SessionsTest -Dsurefire.failIfNoSpecifiedTests=false test ausführen. Ruhender Figur vorübergehend Sicht gewähren, entziehen und mit Kartografie wiederholen. Unbekannten Grund, fehlende Positionsangabe, gelöschten Restweg, Gegnerwechsel sowie Grenzen bei 15 und 60 Sekunden prüfen. Paketieren und python3 -B scripts/check-accounts.py ausführen. Mit zwei Profilen Beitritt, gemeinsamen Hinweis und Folgen im Spiel bestätigen.

### P82 Livechat

JADV-86, A-56. scripts/check-database --roleplay ChatTest,TacticsTest,GroupsTest,SessionsTest ausführen. 20 m und 20,01 m, Teilnamen, Ignorieren, Austritt, Verbindungsabbruch und sechsten Versuch prüfen. Ablauf von Text und Metadaten, Anlass und Zugriffsnachweis prüfen. Beide Anwendungen paketieren und python3 -B scripts/check-accounts.py ausführen. Zwei Profile tauschen im angedockten Chat aktuelle Nachrichten aus. Die Pfeiltaste im Eingabefeld darf die Kamera nicht verschieben. 101 zeitgleiche Einträge auf zwei Seiten ohne Überschneidung lesen. Nach dem Paketbau `python3 -B scripts/check-accounts.py --login-errors` ausführen. In ClientStateCheck bleibt beim abgelehnten zehnten Sendeversuch der Entwurf erhalten. Bei fehlgeschlagener Gruppenabfrage verschwinden Plätze und Folgestatus. Die nächste gültige Antwort muss den Platz wieder anzeigen.

### P83 Lokale Reisen

JADV-87, A-57. scripts/check-database --roleplay GroupsTest,ChatTest,TacticsTest,TravelTest,SessionsTest,WizardTest und nach dem Paketieren python3 -B scripts/check-accounts.py ausführen. Gesperrten Zugang, Kampf und fehlendes Guthaben prüfen. Nach vorläufiger Belastung zurückrollen. Kostenpflichtige Reise mit demselben Schlüssel wiederholen. Sechs von zehn Einheiten, einen Standort, erhaltene Erkundung und Gruppe, getrennte lokale Sprache, neuen NPC nach 60000 ms und denselben Beleg nach Neustart des Pools prüfen. Im Spiel beide Richtungen durchlaufen. Unbekannten Standort, Nebenlevel ohne Reisebeleg und bestätigte Ankunft nach Wiederöffnung des Pools prüfen. Nur die bestätigte Figur kehrt ins Nebenlevel zurück. SessionsTest.lostJourney schreibt nach H2 und simuliert Antwort- und Lesefehler. resync, zweiten wartenden Spieler, Übernahme, Bereinigung, bestätigte Ankunft und Rückreise prüfen. Der erneut abgefragte Hinreisebeleg darf die Rückkehr nicht ändern. Während der Reise muss Spiel verlassen mit einer Erklärung gesperrt sein. Nach der Antwort muss die Aktion wieder zur Verfügung stehen. Bei vorgemerkter Reise weiterklicken und den Magiermodus versuchen. Den Übergang ohne neue Aktion am Ziel prüfen.

### P84 Ziel und Fokus

JADV-88, A-58. clean verify, scripts/check-layout und python3 -B scripts/check-accounts.py mit dem gebauten App-Image ausführen. Überlagerte Figuren mit Pfeiltasten, Enter und Maus wählen. Freies Werkzeug bewegen und wiederherstellen, beschädigte Anordnung und Profilwechsel prüfen. Bei laufendem Spiel Text eingeben. Feindliches Ziel im Fokus halten, Sicht unterbrechen und denselben Namen erneut zeigen. Weder alte Kennung noch weitergemeldete Sicht erlauben einen Angriff. Angriffsschutz vor und nach ausdrücklichem Abschalten prüfen.

### P85 Waffenintervall

JADV-89, A-59. scripts/check-database --roleplay ActionsTest,CraftTest,PerceptionTest,PatrolTest,NavigationTest,GearTest und die Tests des Client-Reaktors ausführen. Nach vier vollen Sprintschritten fehlt ein Punkt. Fliehendes Ziel, Mauer, Höhe, deckungsgleiche Körper, beide Seiten des Kegels, eine ersetzte Folgeaktion und unverändertes Intervall prüfen. Bei Schritt 20 Speicherung unterbrechen und den Wechsel je Datenbank einmal wiederholen. Intakten und defekten Streitkolben, Dolch in der Nebenhand und Ersatzschwert vergleichen. Instanz, 1,5 m Reichweite und Rückfall auf unbewaffnet prüfen.

### P86 Fähigkeitsquellen

JADV-90, A-60. scripts/check-database --roleplay AbilitiesTest,ActionsTest,PerceptionTest,SessionsTest ausführen. Quelle für Rang vier beim Vorbereiten entziehen, erlernten Rang zwei behalten und gemeinsame Frist über Neustart prüfen. Reserviertes Mana entziehen, Lebensgrenze prüfen und letzten Bruchteil über Speicherung erhalten. Bei 150 maximalen Lebenspunkten nach vier wirksamen Sekunden sechs Punkte regenerieren. Abgeschlossenen Auftrag nach Poolneustart wiederholen. Im Kontotest des App-Image das persönliche Fähigkeitenfenster öffnen und nach einer Anwendung 110 von 120 Mana prüfen. Den Desktoptest aus P82 ausführen. Nach Aktualisierung der Abklingzeit die ursprüngliche Quelle der Ziehgeste akzeptieren. Nach Entzug der Fähigkeit die Quelle ablehnen.

### P87 Schadensanteile

JADV-91, A-61. DamageTest, ActionsTest, PerceptionTest, AbilitiesTest und PatrolTest ausführen. Die Intervalle 2500, 2083 und 2917 Basispunkte prüfen. Bei 100 Hieb und 20 immunem Feuer bleiben nach 40 Prozent und 20 absolutem Block 40. Nebenhand mit 50, einen kritischen Wurf, eindeutige Quellen und geprüften Überlauf bestätigen. Für die Auslösung im achten Schritt der Kontowelt Zufallsstart 23 verwenden.

### P88 Gleichzeitige Heilung

JADV-92, A-62. SettlementTest mit DamageTest, ActionsTest, AbilitiesTest, PerceptionTest und PatrolTest ausführen. Bei zehn Leben führen zwanzig Schaden mit dreißig Heilung zu zwanzig Leben. Dreißig von hundert zum Beschützer mit Schild für zwanzig umleiten. Trotz Rüstung verliert er zehn. Gegenseitige Verbindungen, Schildverbrauch, Überschuss, Gleichstand, begrenzten Lebensraub, Reflexion, gleichzeitigen Tod und einmalige Rettung prüfen. Zusätzlich prüfen mit SettlementTest.deadProtector. Vor der Umleitung nur lebende Beschützer berücksichtigen.

### P89 Zauberauslösung

JADV-93, A-63. SpellsTest, SettlementTest, DamageTest, ActionsTest, AbilitiesTest, PerceptionTest und PatrolTest ausführen. Bei dreizehn Mana zweimal sechs zahlen. Während der Vorbereitung unterbrechen und Grenze der Schulsperre prüfen. Eine dazwischenstehende Figur, einzelne Flächenfreigaben, eindeutige Kettenziele, Besitzerzuordnung und das Entfernen eines Geistes aus fremder Sicht testen.

### P90 Kampfbeteiligung

JADV-94, A-64. scripts/check-database --roleplay CombatTest,GroupsTest,SettlementTest,PerceptionTest,SpellsTest,SessionsTest und den App-Kontotest ausführen. Überlappende Beteiligungen getrennt beenden. Im Nachlauf neu einsteigen. Beide Seiten der Schutzzone, neue Verbündete nach Flächenauswahl, Haltung bei Schritt 19 und 20 sowie reservierten Platz über Leitungswechsel prüfen. Bei Vorbereitung reisen und den Status nach 199 und 200 Schritten vergleichen. Mit GroupsTest.retainedLeader und seatStillBound Leitungswechsel, Rückkehr und erneuten Austritt prüfen.

### P91 NPC und Bedrohung

JADV-95, A-65. ThreatTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest, PatrolTest und NavigationTest ausführen. 200 wirksame Heilung auf fünf informierte NPCs teilen und je 20 Bedrohung erwarten. Exakte Grenzen für Nah- und Fernwechsel, erneute und gleichzeitige Provokation, zyklische Warnung, verborgene Quelle, Verfolgungsende und tatsächlichen Gegenangriff bei Schritt 17 prüfen. Zusätzlich prüfen mit PerceptionTest.lastHitAtHome, WarriorTest.dualStrikeAndRespawn. Zurückgekehrte Patrouillen erst nach der Abrechnung heilen, wenn sie noch leben und keinen Gegner haben. Vor der Rückkehr des Schmieds vorübergehende Effekte, Schilde, Bindungen und Zauber entfernen. Einen großen Bedrohungswert genau an der Schwelle und eine Einheit darüber vergleichen.

### P92 Bossversuche

JADV-96, A-66. EncounterTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest und SessionsTest#boss ausführen. Drei Schwellen zugleich überschreiten, nur Aktionen eins und drei bestätigen. In der Frist retten und danach die neuen 300 Schritte ausschöpfen. Beide Seiten gleichzeitig töten. Späte Aufnahme verweigern. Sitzung fortsetzen, Zugang ablaufen lassen und denselben Versuch übernehmen. Veralteten und unberechtigten Abbruch ablehnen. Nach geprüftem Abbruch weiteren Gast einlassen. Zusätzlich prüfen mit EncounterTest.deadlineVictory, PerceptionTest.lastHitAtHome. Drachenbelohnungen und Wiederkehr erst nach bestätigtem Sieg vormerken. Ein fehlendes Ziel startet keinen Versuch beim Schmied.

### P93 Kampfanzeige

JADV-97, A-67. Kontoprüfung im App-Image mit zwei Profilen starten. Block und Einzelangriff beobachten, sofort den Angreifer auswählen, geleerten Zieltext prüfen, Flug und Landung abwarten. Nach Trefferwert filtern. Beim Angreifer ein Ergebnis und beim Beobachter keines erwarten. Veraltete Kennungen in PerceptionTest prüfen. Zusätzlich prüfen mit PerceptionTest. Für Auswahl und Antwort die aktuelle Figurenreferenz des Betrachters verwenden.

### P94 Tod und Wiederkehr

JADV-98, A-68. Die Offline-Prüfung aus P64 im App-Image ausführen. Eine Wahl beim Aktualisieren vormerken. Bei Ersatzangebot oder fehlgeschlagener Abfrage einen Hinweis und keine Übermittlung erwarten. Bei gleichem Angebot genau eine Übermittlung erwarten. scripts/check-database --roleplay EncounterTest,SettlementTest,PerceptionTest,PriestTest ausführen. Zwei Kampfangebote gleichzeitig annehmen, Gewinner wiederholen und nach zweitem Tod ablehnen. Pool freigeben, anmelden und halbes Leben, Ort und zweimaligen Verschleiß prüfen. Verzögerten Giftsieg, gleichzeitige Heilung, Frist und Schwäche bestätigen. PriestTest.departedDuringRecovery. Nach verspäteter Bestätigung bleibt eine ausgeschiedene Figur außerhalb des Ortsindex. Der Gruppenrückruf ist verbraucht. SettlementTest.choices schließt nach zehn Sekunden den Startpunkt aus, solange nur die Kampfuhr noch läuft.

### P95 Beiträge und Beuterecht

JADV-99, A-69. scripts/check-database --roleplay PerceptionTest,GroupsTest,EncounterTest,SettlementTest ausführen. Schritt 19 und 20, toten Heiler, wiederholte Mitgliedschaft, Ausschluss, Zuschauer, Flucht und ausdrücklichen Weltboss prüfen. Nach Rücksetzung des vorigen Angriffs den Drachen besiegen. Beleg des alten Versuchs ablehnen. Einen von fünf Beteiligten vor der Buchung löschen. Gefallene und getrennte Figuren behalten. 101 Kupfer für vier Empfänger buchen und nach Neustart ohne zweite Auszahlung wiederholen. Zwei Transaktionen zum selben Sieg gleichzeitig starten. Beide Belege vergleichen und Guthaben nach Neustart prüfen. Zusätzlich `./mvnw -pl world -am -Dtest=ContributionTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Je Klasse einen feindlichen Beitrag pro wirksamer Provokation und eine Meldung nach vorheriger Heilung erwarten.

### P96 Persönlicher Aufstieg

JADV-100, A-70. scripts/check-database --roleplay AbilitiesTest,AttributesTest ausführen. Für fünf Figuren je 36 von 100 bestätigen. 49 Stufen überschreiten, 12750 ergänzen, alte Ursachen wiederholen und abweichenden Betrag ablehnen. Zwei Punkte und 2750 Rest erwarten. Grenze anheben und 2250 hinzufügen. Stufe 51, zwei Punkte und null Rest prüfen.

### P97 Qualität und Verzicht

JADV-101, A-71. LootTest, CraftTest und GearTest ausführen. Für sechs Berechtigte mit fünf Goldfiltern und einem Silberfilter 1040 Goldanteile bestätigen. Nur die letzte Figur erhält 9900 Silberanteile. Alle dreißig Kombinationen, knappes Budget, unzulässige Optionen und Zufallsfolge prüfen.

### P98 Sieg und Abholung

JADV-102, A-72. P64 ausführen. Bei verbleibenden Ansprüchen muss eine Hintergrundabfrage den Hinweis erhalten und eine erfolgreiche Abholung ohne Fortsetzung ihn löschen. Eine leere Liste löscht ihn immer. Bei 102 Ansprüchen den letzten per UUID in Großbuchstaben abholen, dann einmal alle abholen. 91 verbleibende Ansprüche und einen Hinweis auf weitere Beute erwarten. scripts/check-database --roleplay LootTest,PerceptionTest,SettlementTest und die Kontoprüfung im App-Image ausführen. Eigene Testprozesse vor und nach dem Commit beenden. Nach Wiederöffnung beider Datenbanken Entscheidung erneut abfragen. 101 auf vier verteilen, eine Figur abwesend und eine tot. Vierzig belegte Plätze, fremde Übernahme, Wiederholung, Ablauf, privaten Filter und beide Chatmeldungen prüfen. Fällt ein Beteiligter in der Gruppenprobe im App-Image, die Ansprüche erhalten, die Rückkehr zum Levelstart annehmen und vor der Abholung die Schwäche prüfen. Zusätzlich P80 ausführen. SessionsTest.deliverAgain verliert eine erfolgreiche Commit-Antwort und scheitert beim ersten Hinweis. Eine Zahlung, eine abgeschlossene Zustellung und eine leere Warteschlange erwarten.

### P99 Klassenwahl und Wachstum

JADV-103, A-73. scripts/check-database --roleplay GearTest,SessionsTest und Kontoprüfung im App-Image ausführen. Fünf Klassen erstellen, Vorräte und vier Aufstiege vergleichen. Nach Reservierung der Gaben abbrechen und zweimal wiederholen. Besitzer, Kennung, Namen und Stück vergleichen. Mit ausgebildeter Testfigur auf Stufe zehn Kampfsperre, Wechsel, Rückkehr und doppelte Verteilung prüfen. Fehlende und unbekannte Klasse ablehnen. Magier abweisen und getrennt davon die Ausbildung unterbrechen. Die spätere Wahl des Paladins muss gelingen.

### P100 Krieger im Kampf

JADV-104, A-74. WarriorTest mit Kampf und Abrechnung sowie nach dem Packen python3 -B scripts/check-accounts.py --classes ausführen. Jeden Meilenstein direkt davor und auf der Grenze vergleichen. 11 von 22 für 50 von 100 zahlen. Frühes Heben, Haltungswechsel, doppelte Aktionen, ungültige Referenz, Trefferschwall über die Sekundengrenze und Drachenangriff bei beiden Schutzarten prüfen. Zusätzlich prüfen mit WarriorTest.dualStrikeAndRespawn. Doppelschlag erfordert zwei unterschiedliche einsatzfähige Waffen, eine je Hand. WarriorTest.dualStrikeAndRespawn prüft zuerst den Schwertbereich 18–26 und dann den Dolchbereich 6–10. Abfangen bei zwölf Metern aktivieren, dann auf zehn Meter herangehen. Nur den umgeleiteten Treffer prüfen und Nebenhandschaden getrennt messen.

### P101 Schulen des Magiers

JADV-105, A-75. MageTest und SpellsTest sowie python3 -B scripts/check-accounts.py --classes im App-Image ausführen. 17 bezahlte Feuerbälle ohne Regeneration, abgelehnten Folgeversuch, Frost bei Feuersperre, weiterlaufendes Brennen, Kanalrückgabe, Wand, festes Feld, Barriere und einen Geist beim Richtungswechsel prüfen. In zwei getrennten Profilen während der Vorbereitung bewegen.

### P102 Priester und Rückruf

JADV-106, A-76. PriestTest, SettlementTest und EffectsTest ausführen, anschließend python3 -B scripts/check-accounts.py --classes im gepackten Client. Sechs Schritte für 48, Erneuerung durch zwei Priester, Überheilung, ungenutzten Schutz, Reinigung ohne Verlust eines positiven Effekts, gleichzeitigen Rückruf, Ablehnung, Abbruch vor Speicherung und Zurücksetzen bei gesperrtem Boss prüfen. Zusätzlich prüfen mit PriestTest.lostAcknowledgement, PerceptionTest.fixedCircle. Jeden Heilkreisimpuls vom festen Mittelpunkt aus prüfen und die aktuelle Gruppe berücksichtigen. Bei unklarer Bestätigung vor dem nächsten Rückruf die gespeicherte Angebotskennung prüfen. In PriestTest.openRecall im offenen Kampf den Heiler mit einem Zuschauer vergleichen.

### P103 Schurke und Munition

JADV-107, A-77. RogueTest und RolePlayTest mit beiden Datenbankprofilen ausführen. Zwei Wachen, Überlappung, Wechsel bei fünf Punkten, verhinderte Auslösung, letzten Pfeil, eine Ladung je Kontakt und Neustart prüfen. Mit python3 -B scripts/check-accounts.py --classes einen verfrühten Abschluss ablehnen. Zusätzlich prüfen mit RogueTest.unlearnMark. Bei Pfadwechsel oder beim Absinken von Stufe 15 auf 14 Waldläufermarke und zugehöriges Ziel löschen.

### P104 Paladin und Auren

JADV-108, A-78. PaladinTest und SettlementTest ausführen. 15 und 15,01 Meter, zwei Quellen, 32 Heilung, 27 und 28 Leben, Immunität und alle drei Richtungen vergleichen. Mit python3 -B scripts/check-accounts.py --classes Handauflegen im gepackten Client auslösen. Beim Verlust von Stufe 15 oder Pfadwechsel das Ende von Lichtbrücke und Schutzgelöbnis prüfen. Nach Ablauf der Weihe oder Tod des Wirkenden die Löschung der Bodenposition prüfen.

### P105 Klassenvergleich

JADV-109, A-79. BalanceTest zweimal ausführen. 320 BAL-Zeilen auf Stufe 1, 10, 25 und 50 mit Ausrüstung, Heilerausfall, Reichweite und Bogen vergleichen. Eine Übernahme vor Absorption und drei Ziele im Kegel bestätigen. Auf Stufe 50 die Mediane für Kriegerschaden mit Ausrüstung, Schurkenschaden mit Bogen, Restleben bei Heilerausfall und umgeleiteten Schaden auf Distanz prüfen. Fünf zusätzliche Kostenspalten prüfen und gleichzeitige Ausgaben und Zugänge mit AbilitiesTest.physicalPools vergleichen.

### P106 Preise und Geldbörse

JADV-110, A-80. Mit PostgreSQL-Werkzeugen scripts/check-database --economy PricesTest,ConditionsTest ausführen. 123456 als 12, 34, 56 prüfen, 52 Prozent bei 40 von 100, Teilungsinvarianz, Kategoriekonflikt und Erhalt des long-Maximums nach Neustart.

### P107 Warenkorb beim Händler

JADV-111, A-81. Nach Paketbau scripts/check-database --economy und python3 -B scripts/check-accounts.py --market starten. Zwei Schalter um ein Schwert konkurrieren lassen, Rabatt ändern, persönliches Limit ausschöpfen, neu starten und vor sowie bei Nachschub prüfen. Volles Inventar und fehlendes Erz testen. Beide App-Profile müssen ihr eigenes Brot einmal bestätigen. In MarketProbe.run den Beleg vor und nach Bestätigung lesen. Zuerst absent, danach die ursprüngliche Buchung erwarten.

### P108 Persönlicher Rückkauf

JADV-112, A-82. scripts/check-database --economy ausführen. Nach Neustart benanntes verzaubertes Schwert und persönlichen Pfeilrest eine Millisekunde vor Ablauf zurückkaufen. Den Dolch genau bei Ablauf ablehnen. Andere Figur, falschen Schalter, Wiederholung und zwei gemeinsame sowie drei persönliche Pfeile prüfen. 51 neue Ansprüche versuchen und den bisherigen Bestand prüfen.

### P109 Direkter Spielertausch

JADV-113, A-83. P12, scripts/check-database --economy PricesTest,PackingTest und python3 -B scripts/check-accounts.py --exchange starten. Bei zwei vollen Inventaren tauschen. Nach Zustimmung ändern, alte Signatur wiederholen und Guthaben prüfen. Reservierung abbrechen, weitere ablaufen lassen und halben Stapel verschenken. Schwertübergabe aus zwei App-Profilen bestätigen. Eigenen reservierten Stapel vergeblich teilen. Nach einem fehlgeschlagenen Transfer die Revision erneut prüfen.

### P110 Ausbildung und Sammeln

JADV-114, A-84. scripts/check-database --economy ausführen. Gleiches Rezept zweimal lehren. Zwei ausgebildete Bergleute antreten lassen. Ein Erz, ein Werkzeugpunkt, zwei Zehntel beim Gewinner, erhaltene zweite Anleitung und keinen weiteren Fortschritt nach erneutem Öffnen prüfen. Start nach Abschluss wiederholen. Kein neuer Auftrag darf entstehen, anderes Material muss scheitern. Während einer Aufgabe einen anderen Schlüssel oder Ort versuchen, dann die ursprüngliche Aufgabe beenden.

### P111 Arbeit an der Schmiede

JADV-115, A-85. scripts/check-database --economy und python3 -B scripts/check-accounts.py --market ausführen. Zwei weiße Schwerter aus sechs Erz und drei Holz mit zwei Werkzeugpunkten prüfen. Zweiten Beleg bei dritter Vorbereitung wiederholen, abbrechen, getrennt verzaubern und grün herstellen. Bei verlorener Abschlussantwort den Beleg derselben Einheit abrufen und das Restmaterial vergleichen. Im Desktoptest aus P82 den Abbruch einmal ablehnen und die nächste Antwort verlieren. Erst einen laufenden Timer erwarten, dann einen gestoppten Timer mit Belegabfrage. Reservierung bei verfrühter oder fremder Anfrage behalten. Inventar ändern und den ursprünglichen Auftrag abschließen, um Material freizugeben. WorkshopProbe.read muss Reservierungen bei fremdem Schlüssel oder älterer Einheit behalten und bei passendem Abbruch freigeben. RecoveryTest.cancellation im Gesamtbau prüfen. EconomyTest.paidWork unterbricht beide H2-Commitantworten. Bezahlte Belege lesen, sofort die nächste Arbeit beginnen und deren Fortbestand bei alter Abfrage prüfen.

### P112 Durchgängigkeit beim Besitzerwechsel

JADV-116, A-86. scripts/check-database --economy ausführen. Konditionen zwischen Zusagen ändern, vergünstigtes Material nach erneuter Bestätigung kaufen, zwei Verkäufe gleichzeitig versuchen und Original nach Rückkauf prüfen. Ein Erz nach Verwertung und Wiederholung auf beiden Profilen kontrollieren.

### P113 Gerichteter Dienstzugang

JADV-117, A-87. scripts/check-database --economy ausführen. Beide Seiten jeder Grenze prüfen. Bei 490 beitreten, 20 erhalten, austreten und +2, +3 und +2 erwarten. Anlass wiederholen, unvereinbare Mitgliedschaft ablehnen, Angebot wechseln und Datenbank neu öffnen.

### P114 Persönliche Questchronik

JADV-118, A-88. scripts/check-database --stories ausführen. Gleichzeitig zweimal annehmen, zweite Version freigeben, neu öffnen und mit zwei Figuren eines Kontos verschiedene Ausgänge wählen. Alte Antworten und Schleifen abweisen. Wiederholung aufgeben und ersten Erfolg prüfen.

### P115 Gespräche mit dem Bauern

JADV-119, A-89. scripts/check-database --stories und python3 -B scripts/check-accounts.py --market ausführen. Zwei verschiedene Antworten bestätigen, Vorschau entwerten, Beleg wiederholen und Zugehörigkeit wechseln. Getrennte Annahme mit zwei Clients prüfen. Zusätzlich P80 ausführen. SessionsTest.changedOffer muss die alte Bestätigung ablehnen, eine neue Vorschau erlauben und den Erfolgsbeleg erneut ausgeben.

### P116 Gemeinsame Entdeckungen

JADV-120, A-90. scripts/check-database --stories ausführen. Hinweis in zwölf Metern teilen, Empfänger trennen und nach Neustart wiederholen. Helfer nach Schritt zwanzig und drei Eskortausgänge prüfen.

### P117 Tägliche Lieferungen

JADV-121, A-91. scripts/check-database --stories ausführen. Zwei Eicheln abgeben, wiederholen und die dritte um 23:59:59 UTC übergeben. Nach Mitternacht wiederholen. Zweite Lieferung genau um Mitternacht versuchen, Plätze füllen, Beute ablehnen und zwei Löhne gleichzeitig wählen. Drei Eicheln einlagern. Sammeln und Abgabe ablehnen. Altbestand ergänzen, abschließen und das Ende des Questschutzes der drei eingelagerten Stücke prüfen. Nur den Questschutz entfernen. Eine persönliche Sperre muss erhalten bleiben.

### P118 Örtliche Wiedergutmachung

JADV-122, A-92. scripts/check-database --stories ausführen. Erkannten Angriff mit zwei Zeugen wiederholen, unerkannte Tat ablehnen, einen Vorfall durch Tagesabschluss ausgleichen und bei einem zweiten Zahlung und Fristablauf gleichzeitig prüfen. In ContributionTest.witnessedChallenge und witnessedFatalHit eine einzelne Meldung bei Provokation mit Folgeschaden und eine Meldung des Bauern beim tödlichen Ersttreffer prüfen. In ContributionTest.appearanceOnly annähern, bis ein Zeuge den Täter erkennt. In SessionsTest.deletedOffender die Speicherung unterbrechen, die Figur löschen und die nächste Meldung prüfen.

### P119 Persönliches Questbuch

JADV-123, A-93. scripts/check-database --stories und python3 -B scripts/check-accounts.py --exchange ausführen. Zwei Besucher gruppieren, Hinweis teilen und verschiedene Ausgänge wählen. Beide Bücher und erlaubte Felder einschließlich fehlender fremder Fahndung prüfen. Bei mehr als 20 abgeschlossenen Kapiteln Nächste Seite und Vorherige Seite verwenden. Verschiedene abgeschlossene Durchläufe, unveränderte laufende Ziele und gleiches Tagesangebot prüfen.

### P120 Erlernen einer Spezialisierung

JADV-124, A-94. scripts/check-database --stories und python3 -B scripts/check-accounts.py --classes ausführen. Verfrühten Eintritt, alle fünfzehn Einzelprüfungen und einen gefallenen Partner prüfen. Wechseln und Satz anlegen. Besitz, Erfahrung und Punkte vergleichen. Klassenprüfungen bis Stufe fünfzig wiederholen. Zuerst zweimal Unterbrechen versuchen. Erst Abwarten gefolgt von Unterbrechen besteht die Arkanistenübung.

### P121 Definitionen bearbeiten

JADV-125, A-95. StudioTest und WizardTest sowie python3 -B scripts/check-accounts.py --frontier --wizard --studio ausführen. Gegenstand und abgeleiteten NPC anlegen. Fehlerhafte Werte, fehlende Implementierung, inaktiven Modus und Rechteentzug prüfen.

### P122 Verbundene Regelformulare

JADV-126, A-96. StudioTest und python3 -B scripts/check-accounts.py --frontier --wizard --studio ausführen. Magierwaffe entfernen, korrigieren und alle Klassen und Stufen prüfen. Ungültiges Ziel, unmögliche Schwelle, unvollständige Chancen und gewinnbringendes Rezept versuchen.

### P123 Isolierte Vorschau und Austausch

JADV-127, A-97. StudioTest und python3 -B scripts/check-accounts.py --frontier --wizard --studio ausführen. Zwei Importe bei gleicher Uhrzeit und gleichem Zufallsstart wiederholen. Unbekannte Herkunft, Kontofelder, ausführbare Zusätze und angehängte Daten abweisen. Lokale Datei vor Übernahme vergleichen. Im Desktoptest aus P82 zwei Vergleiche direkt nacheinander starten. Nur einer sendet Blöcke. Nach dem Schließen löst eine verspätete Antwort keinen Versand mehr aus. Nach einem erfolgreichen Vergleich das lokale Paket entfernen und erneut vergleichen. Die Übernahme muss bis zum nächsten erfolgreichen Vergleich gesperrt bleiben.

### P124 Gemeinsame Aktivierung und Rücknahme

JADV-128, A-98. scripts/check-database --stories StudioTest,WizardTest,EditorTest,PricesTest ausführen. Zwei Autoren zusammenführen, Konflikt und Rechteentzug abweisen, dann 0 als 3 wiederherstellen. Besetzte Brücke separat prüfen. Über python3 -B scripts/check-accounts.py --frontier --wizard --studio aktivieren.

### P125 Das Abenteuer auf der Drachenwiese

JADV-129, A-99. scripts/check-database --stories PerceptionTest,SessionsTest#boss,EncounterTest und python3 -B scripts/check-accounts.py --exchange ausführen. Beide Wege abschließen, sammeln und schmieden, Sieg prüfen, denselben Beleg wiederholen und nach Seitenwechsel zurückkehren. Beide Orte einzeln prüfen. Nur der Schmied nimmt den Brief an. Nur der Bauer bietet Hilfe an. In der Ferne scheitern beide Aktionen.

In AdventureProbe prüfen, dass ein früher Sieg die zweite Figur in der Schmiedephase lässt. Mit ihr schmieden, erneut siegen, die Heimkehr abrechnen und eine erneute Annahme für beide Figuren abweisen.

### P126 Nachvollziehbare Gegenbuchungen

JADV-130, A-100. scripts/check-database --stories AccountWebTest,ChatTest,GroupsTest ausführen. Magierzugriff, Fristablauf und geänderte Revision bei gleichem Guthaben abweisen. Einmal bestätigen, bereinigen und wiederholen. Vor zweiter Bestätigung ein Stück abholen.

### P127 Kontrollierter Stopp und Wiederanlauf

JADV-131, A-101. scripts/check-database --stories AccountWebTest, scripts/check-database --roleplay AbilitiesTest, python3 -B scripts/check-accounts.py --recovery und scripts/check-database --recovery ausführen. Aktivierungsfehler, Transaktionsgrenzen, kontrollierten Stopp und genau eine Neubildung nach Ablauf prüfen. Unbekannte Phase, symbolischen H2-Dateilink, fremden PostgreSQL-Cluster und vorhandenes Schema pgdata vor Schreibzugriffen abweisen.

Die beiden Felder (300,15) und (400,15) einzeln prüfen. Nach erzwungenem Ende sind beide unbekannt, nach kontrolliertem Stopp und Wiederherstellung beide bekannt. In RewardsCrash vor dem Commit keinen Anspruch erwarten. Nach dem Commit gespeicherte Kennungen, Inhalte und Fristen mit dem wiederholten Beleg vergleichen und beide Stücke abholen.

### P128 Lastmessung im Rollenspiel

Bei `--exercise` müssen die Gäste 6 und 7 bei jeder Unterbrechung für den Partner als getrennt erscheinen und beide Koordinaten verlieren. Nach Rückkehr müssen beide Koordinaten und die Belege wieder da sein. `partyVisibility` zählt die Wechsel. Für jede Überlastwelle die Zeitpunkte der vier Ablehnungen, `capacity` am Eingang, Warteschlangenspitze und Fortschritt vor und nach der Welle vergleichen. `wave` muss eine erst nach der letzten Ablehnung versandte und bestätigte Bewegung zeigen. Die erneute Aufnahme erfolgt nur am Ende. `--allocations` prüft die gesonderte Zuordnung der Zuweisungen aus dem Entwicklungshandbuch.

Für den Ausgangsvergleich ohne Zusatzoptionen zweimal pro Datenbank starten. `--combat` für den zusätzlichen Nahkampf ergänzen. Für 30 Sekunden und fünf Minuten alle vier Profile aus der Betriebsanleitung einmal gleichzeitig und einmal mit `--stagger` starten. Pro Aufbau das vollständige Soll ausweisen. Stille Verbindungen benötigen nachweisbare Sichtprüfungen. Bei `move` auch `visibleInputs` vergleichen. Nach fünf Sekunden Aufwärmung eine Stunde je Speichervariante im Einzelbetrieb und eine Stunde verteilt prüfen. Acht Stunden im anspruchsvollsten geprüften Aufbau getrennt bewerten. Alle 60 Sekunden wechselt Gast 8 die Karte, alle 300 Sekunden verbindet sich Gast 5 neu. Je halbe Stunde einen weiteren Kauf und zwei identische Belege nach Wiederverbindung erwarten. Bei Überlast müssen alle vier zusätzlichen Eintritte abgewiesen werden. Kein zweiter Eigentümer nach der Erholung.

Je Level `duration` für alle Abschlüsse einschließlich Anzahl über 50 ms und Maximum auswerten. Zu `pulse` gehören Heap und kumulierte JVM-Zuweisungen in Byte sowie offene Aufträge. `gc` umfasst die ganze JVM-Laufzeit. `window` nennt die Zahl der Stichproben ohne Fokus, mit minimiertem oder verborgenem Fenster sowie unter 60 FPS. Ein angezeigtes Fenster kann verdeckt sein. Bei hohen Datenraten je Verbindung die Anteile unter `view` vergleichen. Bei 85 Prozent Heapbelegung unter gleicher Last wiederholen und das Wachstum nach den GC-Pausen prüfen. Keine abgebrochenen Läufe hochrechnen.

LoadCheckTest.reasons und pollResult ausführen. Für 250 ms Pause fünf verpasste Termine erwarten und ein Fehlerpaket mit Bild nicht als Erfolg zählen. Die [Betriebsproben](OPERATIONS_de.md#referenzspiel-und-prüfungen) mit gleicher Spielerzahl und Dauer vergleichen. Je Gast einschließlich Guest0 eine Ansichtszeile, bei Guest5 einen neuen Vollstand und `avoided = reference - candidates` prüfen. Jedes simulierte Gerät muss das passende Soll, zwei Latenzverteilungen und null unerwartete Fehler melden.

**Serverabnahme nach JADV-65 und JADV-132, A-102.** Je Datenbank 10 und 50 Spieler auf einem Server getrennt gegen alle Zeitgrenzen aus JADV-132 prüfen. Pro Treiber die Antwortzeiten der Aktionen ab Solltermin und Versand, Stichprobenzahl und verpasste Termine ausweisen. Lokale Beobachtungen getrennt halten. Im Belastungstest mit 100 Spielern dienen die Zeiten nur der Diagnose. In allen drei Stufen führen unerwartete Abbrüche, unbegrenzter Rückstau, fehlende Erholung, unzulässige Sicht oder verlorene oder doppelt ausgeführte bestätigte Aktionen zum Fehlschlag. Geplante Trennungen und eindeutige Ablehnungen bei voller Belegung gesondert zählen. Die Untersuchungsgrenzen für Verkehr und Heap gelten in jeder Stufe. Verbundergebnisse getrennt halten.

**Clientabnahme nach JADV-51.** Vor dem eigenen Lauf Hardware, Betriebssystem, JavaFX-Version, Auflösung, Bildwiederholrate, Szene und Dauer festlegen. Das Spielfenster fokussiert, sichtbar und unverdeckt halten. Mittelwert, Minimum, Maximum und Intervalle unter 60 FPS ausweisen und mit dem Ziel von 60 FPS vergleichen. Bei Fokus- oder Sichtverlust bleibt der Vordergrundnachweis offen. Die Anzahl der Animationsaufrufe allein belegt nicht, wie viele Bilder den Monitor erreicht haben. Bildraten aus parallelen Serverlasttests dienen nur der Diagnose.

Langsames Lesen und Poolerschöpfung in DatabaseIT und parallele Anmeldung mit --logins prüfen. Zusätzlich SessionsTest.gate ausführen. Eine Antwort an der Ausgabe festhalten und vor Freigabe den unabhängigen Fortschritt der Simulation verlangen. Mit LoadCheckTest.cadence verspätete Antwort, exakte Grenze und Uhrüberlauf prüfen. Immer den nächsten zukünftigen Termin verlangen. Für Zählerraten den gemeldeten monoton gemessenen Zeitraum zwischen den beiden Metrikantworten verwenden. Gewählte Figur nach Wiederaufnahme prüfen und angelegte Stücke bei der Besitzprüfung mitzählen. simulatedWinners erfasst nur die simulierten Geräte im Wettlauf um das Schwert. Guest0 ist der sichtbare Desktopteilnehmer. Eine nach der gemeinsamen Frist beendete Aufgabe auch dann ablehnen, wenn das Ergebnis beim Abruf vorliegt.

LoadCheckTest.coverage, reduced und stalled ausführen. LoadCheckTest.visibleClock prüft, dass sich bei 300 Messpunkten jeweils 200 ms Zusatzarbeit nicht auf die Fensterdauer aufaddieren. Bei jedem fehlenden oder verspäteten Termin REDUCED erwarten und die Unterbrechung nach dem Start des Arbeiters nachweisen. SessionsTest.fragments akzeptiert über mehrere Fragmente 262144 Bytes und bricht beim 262145. Byte ab.

### P129 Lokale Gesamtabnahme

JADV-133, A-103. Mit `./mvnw clean verify` beginnen und `scripts/check-database` für die isolierte PostgreSQL-Integration ausführen. Letzteres je einmal mit `--roleplay`, `--economy` und `--stories` wiederholen. Die Pakethinweise mit `python3 scripts/check-rights.py packages` prüfen. Sichtbaren Desktop und die in der Entwicklungsanleitung beschriebene Browserumgebung verwenden. Mit `python3 -B scripts/test-isolation.py` und P12 prüfen. Bei Kontoeinstellungen vor Demostart Exit 2 erwarten. Begrenzte Wartezeiten, erzwungenes Prozessende, fehlende oder falsche Clusterkennung und Ablehnung einer benutzten Datenbank prüfen. Bei reinem Terminalfehler darf aufgeräumt werden. Bei verschachteltem Fehler mit laufendem Kindprozess muss der Ordner bleiben. Das erste Kind beim Beenden unterbrechen und das Ende des zweiten prüfen. Beim Anmeldefehlertest im Paket prüfen, dass ein ausgeschiedener Empfänger verschwindet und das unbestätigte Questbuch keine alten Aktionen mehr anbietet. Prüfen, dass App und Server kein Lombok-Archiv enthalten. Mit `scripts/check-layout` und `python3 -B scripts/test-isolation.py` vier zeitlich begrenzte Starts, Terminalfreigabe bei Startfehler und Profilerhalt bei unklarem Prozessende prüfen.

`python3 -B scripts/check-accounts.py` getrennt mit `--classes`, `--frontier --wizard --studio`, `--exchange` und `--sessions` ausführen. Die Wahl mit zwei Clients über `scripts/check-database --exchange` wiederholen. Beide persönlichen Wege, die gemeinsame Schmiedeaufgabe, verweigerten Editorzugriff nach Entzug und persönliche Belohnungen nach dem Kampf prüfen. `scripts/check-play` einmal ohne Levelvorgabe sowie je einmal mit `JADV_TEST_LEVEL=gesperrt` und `JADV_TEST_LEVEL=frei` ausführen. P105 sowie P125 bis P128 für Klassenausgleich, weiteren Spielverlauf, Betrieb, Wiederanlauf und Last einbeziehen. Durchläufe in der Anwendung und kontrolliert ausgelöste Ereignisse getrennt ausweisen.

### P130 Lebenszyklus der Instanz

JADV-134, JADV-87, A-57, A-105. Im Projektstamm `./mvnw clean verify` ausführen. `scripts/check-database --roleplay InstanceDirectoryTest,CharacterTest,SessionsTest` und `scripts/check-database --economy CatalogTest` mit lokalen Wegwerfdatenbanken wiederholen. Gleichzeitigen Eintritt, gescheiterte Initialisierung, blockiertes Entladen, neuen Aufenthalt und den Übergang von 59999 zu 60000 ms prüfen. JourneyProbe muss in zwölf Zyklen auf null Aktivierungen, Inventare und offene Zustellungen zurückkehren. Speicherstichproben nach 4, 8 und 12 bei vergleichbarer Last prüfen. Die Werte zeigen die Belegung einschließlich noch nicht bereinigter Objekte. Für A-106 KnowledgeTest und JourneyProbe vergleichen. Nach Verdrängung dieselben Zellen lesen und offene Änderungen erhalten. In Ruhe jeweils null Timer, Abonnements und Seiten verlangen. In AttributesTest vor dem Wechsel, danach und bei Ablauf Kraft 14, 18 und 11 erwarten. Bei einem Teleport das Nachladen unterbrechen. Der neue Ort muss vor dem erneuten Versuch bereits genau einmal indiziert sein. Bei erneutem Fehler muss die Speicherausnahme als direkte Ursache erkennbar bleiben, damit die Sitzung Schreibzugriffe sperren kann. Bei verfügbarer Speicherung innerhalb eines Takts auf die Brücke und zurück versetzen. EditorTest muss den gesehenen Übergang nach Neustart weiterhin kennen.

Waffenwechsel, abgelehnte Speicherung und Respawn in CharacterTest und WarriorTest prüfen. Eine alte Referenz muss scheitern. Ein bezahlter Auftrag bleibt trotz veralteten Angebots gültig. Rückkauf stellt nach Neustart die ursprüngliche Version wieder her. Lokalen Spielstand gemäß P7 prüfen. Geltungsbereich ist ein Prozess.

### P131 Unabhängige Schritte

JADV-135, A-107. `scripts/check-database --roleplay LevelLoopTest,ServerSettingsTest,SessionsTest,GameEventsTest,LoadViewsTest` auf Wegwerfprofilen ausführen. Die Belegsuche eines Besuchers anhalten. Eine zweite Figur im selben und eine dritte im anderen Level müssen sich bewegen können und weitere Schritte sehen. Nach Hin- und Rückreise die frühere Antwort abweisen, dann Stückkennung, Auftrag, Revision und Besitz mit dem ursprünglichen Beleg vergleichen. Trennung mit eingereihter Bewegung und Wiederaufnahme prüfen. In der Pause Bewegung, Folgen, Zauber und Dialog abweisen. Einen ausgesetzten Schritt, Bildzugriff bei dauerhaftem Rückstand und Abbruch mit einem simulierten Budget für zwei Datenbankverbindungen prüfen. Mit steuerbarer Uhr vier und zehn fällige Schritte, mehrfache Weckrufe, einen vollen Eingang, Befehle beiderseits der Grenze und eine abgemeldete Aktivierung prüfen. Zwei unabhängige Ausführende und den Abbruch mit vier angehaltenen Lesezugriffen kontrollieren. Taktabstand und Arbeit je Level getrennt von der Bildwartezeit vergleichen. P128 bei gleicher angebotener Last wiederholen. LoadViewsTest.duration muss nach 6001 Werten 52 ms Gesamtmaximum und 1 ms im letzten 15-Sekunden-Fenster melden. Bei n Bildern je Gast n Wartezeiten, n Aufbauzeiten und n−1 Abstände verlangen. Mit `python3 -B scripts/test-isolation.py` fehlende und widersprüchliche Angaben abweisen. In SimulationProbe das kontrollierte Raster erst nach Einreihung jeder Bewegung und Reise um 50 ms vorrücken. Echte Wartefristen beibehalten und die reale Zeitplanung getrennt mit P128 messen.

### P132 Käufe und Sicherungen

JADV-136, A-108. `scripts/check-database --economy EconomyTest,WriteQueueTest,KnowledgeTest,SessionsTest` mit Wegwerfprofilen ausführen. Fehler beim Einfügen des Belegs, verlorene Abschlussantwort und ausgefallene Nachprüfung erzwingen. Käufer nach Abmeldung, Stopp und Neustart prüfen. Geänderte Nutzlast ablehnen. Einen Käufer anhalten, während eine zweite Figur läuft. Volle Warteschlange einschließlich ausstehender Übergabe prüfen. Beide Verbindungen belegen und Bewegung, Zeitüberschreitung und neue Sicherung nach Freigabe prüfen. Zum selben Eingabeschluss Übergang, Teleport und Bewegung anbieten. Mit ungültigem Übergang wiederholen. Nach Rückkehr frühere Teleportauswahl abweisen und verlorene Protokollantwort prüfen. Bei einer Minute simulierter Bewegung fünfzehn Sicherungen mit dem Speicher vergleichen. Alte Stände nach Teleport, Abreise und Rückkehr einliefern. Geänderte und neu entdeckte Seiten prüfen. Bei gestörter Sicherung die Konten lesbar lassen. Anmeldesperre und automatischen Wiederanlauf prüfen. P128 wiederholen und Schreibzeiten ansehen.

### P133 Automatische Spielnachrichten

JADV-137, A-109. WireTest, PeerTest, MotionTest und DatabaseIT mit beiden Speichern ausführen. Unpassende Begrüßung, unvollständige, zu große oder vertauschte Teile abweisen. Basis auslassen. Vier Plätze belegen, einen Kartenausschnitt anhalten und vor dem nächsten Teil die Einsicht entziehen. Gefilterten Neuaufbau verlangen. Bei einer großen persönlichen Ansicht vor Abschluss einen Neuaufbau verlangen. Neue Basis bestätigen und nächste Änderung prüfen. Bei der ersten Ablehnung die Steuerung weiter bedienen und bei drei laufenden Übertragungen einen Stopp abschließen. Bei drei Kartenausschnitten und einer Gruppenantwort den Neuaufbau ohne fünfte gleichzeitige Übertragung prüfen. Flüsternachricht erhalten und veraltete Positionen entfernen. StreamProbe überlappt drei Befehle auf einer Verbindung. Mit ausstehender Flüsternachricht austreten und den Editor weiter nutzen. Einen zweiten Spieler stehen lassen und eine Aufnahme ohne Abruf oder Offenlegung fremden Inventars prüfen. Antwort verlieren und nach Wiederaufnahme über den Beleg genau ein Stück finden. P128 getrennt mit und ohne `--pull` wiederholen. `--delay` ergänzen und Rückstau, Bytes und Anzeigealter prüfen.

### P134 Feste Zonen

JADV-138, A-110. `scripts/check-database --zones` ausführen. Zwei Zonen starten und um eine konkurrieren. Verspätete Meldung abweisen, bei Fristablauf die Änderung zurückrollen und die Besitzsperre bis zum Transaktionsende halten. Reservierung direkt und über HTTPS wiederholen. Falsches Zertifikat, veränderten Inhalt, Version und Besitznummer abweisen. Ausfall und Rückkehr der Registry beobachten, danach bei Buchungsausfall beide Simulationen anhalten.

### P135 Bezahlte Reise

JADV-139, A-111. `scripts/check-database --zones` ausführen. Ein Stück und fünf Kupfer bei Hin- und Rückreise verfolgen. Falschen Preis, alten Nachweis, falsche Reise und falschen Prozess abweisen. Vor der Buchung, unterwegs und nach Aktivierung trennen. Ziel neu starten. Nach zwei Reisen drei Kupfer erwarten. Nächsten Nachweis ablaufen lassen, erneuern und Ziel stoppen. Einmalige Erstattung nach 60 Sekunden prüfen. Quelle sperren und offene Anzahl prüfen. Sichere Rückkehr mit Zielaktivierung konkurrieren lassen und genau eine Folge erlauben. Gesperrtes Ziel und fehlenden Spielzugang bei erreichbarer interner Reservierung prüfen. Keine Abbuchung und kein Steuerungsverlust. Alte Bewegung, verspätete Sicherung und eine nur vor Ort bekannte Kartenstelle bei Hin- und Rückreise prüfen. `scripts/check-database --economy` ausführen. In EconomyTest einen Kauf beim Commit anhalten und Abreise versuchen. Vor erneutem Versuch Beleg abwarten.

Mit `scripts/check-database --economy` auf H2 und PostgreSQL den Käufer bei der Belegklärung abmelden. Eine simulierte Minute vor Klärung warten. Der bisherige Aufenthalt muss erhalten bleiben. Nach Klärung Inventar freigeben, 59.999 ms und dann eine weitere Millisekunde warten. Beim Wiedereintritt neue Aktivierung verlangen und den alten Aufenthalt abweisen. Einen zweiten Käufer beim Commit anhalten, während der erste auf Belegklärung wartet. Ausführungsrecht entziehen und beim Stopp den verbliebenen Schreibauftrag abwarten. Weder erneute Abfrage noch Veröffentlichung beim alten Besitzer zulassen.

Sowohl `scripts/check-database --zones` als auch `scripts/check-database --targets` ausführen. Mit 55 Kupfer und einem zusätzlichen ungebundenen Schwert starten. Beim Erzkauf für 30 Kupfer den Commit aufhalten, Reise verweigern, abmelden und stoppen. Der Stopp muss warten. Beim nächsten Stopp 20 Kupfer für einen Heiltrank zahlen und die Datenbankantwort verlieren. Fehlgeschlagenen Stopp, gesperrten vorzeitigen Neustart und nach Ablauf beide Belege mit fünf Kupfer Rest verlangen. Schwert im Grenzland ablegen. Grenzland neu starten, denselben Auftrag wiederholen und Beleg, Position, vorherigen Besitzer und beide Fristen vergleichen. Auf der Wiese darf die zurückgekehrte Figur das Schwert nicht sehen. Während der Rückreise beide Prozesse stoppen. Eine offene Reise, keine Steuerung und drei Kupfer Rest verlangen. Nach dem konkurrierenden Abschluss den Stückort erneut prüfen. Jeden Beleg zweimal über die neue Verbindung abrufen. Startausrüstung sowie Stückkennungen, Mengen und Besitzer beider Käufe nach Eintritt und Reise prüfen.

### P136 Instanzspeicher

JADV-140, A-112. Im Projektstamm `scripts/check-database --targets` mit PostgreSQL-Werkzeugen im PATH ausführen. Nur den frischen Testcluster verwenden. Zwei Datenbanknamen und zwei eingeschränkte Rollen prüfen. Beide eigenen Zugriffe zulassen und beide gekreuzten abweisen. Instanzvorgabe, Levelvorgabe, Standard, feste Zuordnung nach geändertem Standard, gleichzeitiges Öffnen, zu kleines Budget, Zielbindung und verzögertes Schließen prüfen. Zwei Wieseninstanzen und das Grenzland in einem Prozess lesen. Drei unabhängige Schrittmeldungen in einer JVM und vier in zwei JVMs prüfen. Nur öffentliche Instanzen lassen Spieler zu. In beiden JVMs um das letzte Schwert konkurrieren. Eine Abbuchung, einen Eigentümer passend zum bestätigten Käufer und denselben Beleg bei Wiederholung verlangen. Öffentliche Antwort zurückhalten und db2 stoppen. Die anschließende Abreise muss ohne Reisebeleg und Belastung scheitern. Zwischenzeitliche Besitznummer, vorauseilende Schreiberrevision und eine ungeklärte Reise müssen den Umzug verhindern. Fassung, Zähler, Prüfsumme, Guthaben, Stückorte und Reisebelege vor und nach dem Rückumzug vergleichen.

P135 mit Grenzland auf db2 wiederholen. Einen normalen Benutzer, laufenden Verbund, veraltete Revision und fehlerhafte Kopie abweisen. Während des Umzugs darf kein Server starten. Nach Abbruch das Original und nach Rückumzug den neuen Zähler prüfen. Nur db2 abschalten. Spielansicht und Neustart der Wiese müssen gelingen, der Grenzlandstart muss scheitern. Höchstens eine aktive Zuständigkeit pro Instanz. Mit `scripts/check-database --zones` zusätzlich den getrennten Registry-Ausfall prüfen. P62 deckt H2 und PostgreSQL im Einzelbetrieb ab. Alle Datenbanken der Probe laufen auf einem Rechner.

### P137 Dauerhafte Aufträge

JADV-141, A-113. Mit PostgreSQL-Werkzeugen im PATH `scripts/check-database --economy` und dann `scripts/check-database --targets` ausführen. Nur den Wegwerfcluster nutzen. In EconomyTest denselben geteilten Verkauf auf beiden Speichern prüfen. Von vier Pfeilen füllen zwei den Bestand auf und nur zwei bleiben privat. Empfangsantwort verlieren, Zustellung wiederholen, Inhalt ändern und ältesten strittigen Auftrag prüfen. Eine Gutschrift, eine Auffüllung und bis zur Klärung gesperrte Angebote erwarten. Nach Wiederherstellung des Originalbelegs im Test muss die Warteschlange leer sein.

Reserviertes Erz vom Schwertkauf ausschließen. Lokales Angebot erschöpfen und Aktivierung vor dem Wiedereintritt entladen. Frischen lokalen Vorrat erwarten. Löschen bei offenem Auftrag sperren und nach Erledigung zulassen. Nach dem Löschen erneut zustellen und unveränderten Bestand prüfen.

Auf PostgreSQL je einen Kindprozess unmittelbar vor und nach jedem Abschluss anhalten. Persönlichen Beleg, Guthaben, Eigentümer, offenen Auftrag und blockierte Plätze aus einem anderen Prozess prüfen. Uhr zehn Minuten vorstellen. Die unbezahlte Einheit bleibt gesperrt. Bezahlte Aufträge fortsetzen und je Zahlung ein Schwert prüfen. Wettbewerb um das letzte Schwert über beide Zonen aus P136 wiederholen.

### P138 Kauf wiederholen

JADV-142, A-114. P137 ausführen und MarketProbe.views auf beiden Profilen prüfen. Nach einmaligem Laden zweimal mit einer fremden Bestandsänderung dazwischen vorschauen. Eine persönliche Abfrage und eine Wiederverwendung erwarten. Ersten Schlüssel abweisen. Den zweiten einmal bezahlen und wiederholen. Denselben Beleg ohne weiteren Vollabgleich erwarten. Einen Schild an den Käufer übertragen und dessen Namen unabhängig ändern. Jeweils neuen Vorschlag verlangen. Abschlussantwort verlieren. Nach Neustart Revision zwei, 960 Kupfer und identische IDs prüfen.

In PersistenceProbe nach verlorener Antwort den Lesezugriff auf stock_version anhalten. Ein anderer Spieler muss sich weiterbewegen können. In StockProbe JA005 bei doppelter Slotbelegung verlangen und die Umbenennung eines Stapels abweisen. Mit Historie 39 fehlende stock_version und Marke über der globalen Version prüfen. Start und Bereitschaft müssen scheitern. Schema 38 mit zwei Ablagen wiederherstellen und erneut migrieren. Eine entfernen und das Objekt des anderen Levels unverändert behalten. Nach fehlgeschlagener Belegprüfung Tasche und Revision der letzten Ausgabe mit dem Wartebild vergleichen. Inventardetails abweisen. Pausen- und Störungshinweise bevorzugen. Nach unabhängiger Änderung der Tasche die Ausgabe zurückstellen. Nach negativem Beleg eine gleichzeitige Bestandsänderung übernehmen.

Unter macOS Anwendung bauen und `python3 -B scripts/check-accounts.py --market` sowie `scripts/check-database --market` ausführen. Die zwei neuen Konten kaufen Erz und konkurrieren um das Schwert. Antworten verwerfen. Nach Wiederanmeldung ein Schwert, ein übriges Erz und Guthaben von 970 und 1970 Kupfer prüfen. Trank kaufen, verkaufen und zurückkaufen. Ursprüngliche ID und 950 Kupfer prüfen.

### P139 Traglast prüfen

JADV-143, A-115. PackingTest.personal und AttributesTest.clocks ausführen. Jeden Vorschlag mit einem vollständigen Durchlauf vergleichen, einschließlich des 188 g schweren Stapels in der Spezialtasche. In CharacterTest.merchant Schwert und Schild gegen den Zweihänder tauschen, dann den alten Vorschlag einreichen. 8.020 g und drei Hauptplätze erwarten. PerceptionTest.strengthChange und OwnerCostTest.expired ausführen. Grundkraft senken oder 100 ms Spielzeit erreichen. Der nächste Schritt muss bei gleichem Bestand stoppen. In EquipmentProbe.deadline während der Eingabeverarbeitung die Echtzeituhr von 99 auf 100 ms stellen. Mit 49 kg starten, ein zweites Schwert aufnehmen und bei 50,5 kg im ersten Schritt Bewegung und im zweiten Stillstand erwarten. Sofort wieder eintreten und die Instanzzeit von 100 ms vor dem nächsten Schritt prüfen. Der Bonus des örtlichen NPC-Schilds muss bei 100 ms simulierter Zeit enden.

OwnerCostTest.moving ausführen. Bei 100 Figuren mit je acht Stücken und 9.200 Bodenstücken je 4.520 g und Kraft 11 erwarten. Im ersten Schritt 100 Grenzberechnungen zählen, in Schritt zwei bis fünf keine und nach Ersetzen des Bodenstücks wieder 100. Zählverfahren aus dem Entwicklungshandbuch nutzen. Rollenspiel und Handel auf beiden Speichern prüfen. Nach Einlagern, Neuladen, Kauf, gescheiterter Reise, Abreise und Rückkehr gegenrechnen. Im alten Level darf der mitgeführte Bestand der abwesenden Figur keine Stücke enthalten.

### P140 Dorfschmied prüfen

JADV-144, A-116. BehaviorTest und GameEventsTest ausführen. Version 1 und 2, falsche Schlüssel und verlorene Aufenthalte vergleichen. Entscheidungen nach serieller und paralleler Vorbereitung abgleichen. In split 127 und 126 Endereignisse sowie zwei Wecker und eine Weiterleitung erwarten. Ebene 17 und Wecker 4.097 ablehnen. In stuck ignoriert der Kindprozess die Unterbrechung. Eine andere Aktivierung muss antworten.

RolePlayTest auf beiden Wegwerfspeichern ausführen. In SmithProbe zwei Menüs vergleichen, einen Auftrag buchen, den zweiten zurückhalten und angreifen. Einen Beleg und einen Hilferuf erwarten. Schwert und Schild bleiben bis zur nächsten Absichtsphase. In TriggersTest den Wechsel mit zwei Plätzen ablehnen und Phase eins erneut versuchen. Schmalen Draht und Wache über die Chunkgrenze prüfen. EffectsTest.fivePulses, SettlementTest.reactions, P137 für Abstürze und P139 für mitgeführte Boni wiederholen.

### P141 Rechteckiges Level prüfen

JADV-145, A-117. `./mvnw -pl server -am -Dtest=PatchTest,ChunkMapTest,RegionsTest,SpatialIndexTest,KnowledgeTest,FrontierTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Auf der letzten Seite der Karte mit 65 × 33 Feldern ist nur 64 / 32 gültig. Eine verspätete Seite verhindert den Übergang. Die Glasmaske markiert Bewegungs- und Geschosssperren bei freier Sicht. Beide Richtungen an Auslösergrenzen prüfen und den Sprint nach Verdrängung ohne Ausdauerkosten für die Pause fortsetzen. Den verdeckten Drachen bei 75 m und das Licht bei 150 m prüfen. Drei Zellgrößen mit gleichem Startwert vergleichen. Keine doppelten Treffer, kein persönlicher Besitz am Boden und keine Beobachterbezüge nach Verlassen. P36 und P38 am gebauten Client wiederholen.

### P142 Sicht vergleichen

JADV-146, A-118. `./mvnw -pl server -am -Dtest=VisibilityTest,SightTest,KnowledgeTest,RegionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Indizierte Beobachtungen mit Einzelstrahlen bei Startwert 168 vergleichen. Beide Seiten der Feldkanten, Ecknachbarn, Blindheit und letztes gültiges Feld prüfen. Ein Fels bei 32,5 / 5,5 mit Radius 0,5 m lässt die Vorderseite von Westen sichtbar. Mit 0,75 m verdeckt er den Anweg. Ein verborgenes oder erinnertes Feld zwischen zwei sichtbaren Zeichen beweist keine freie Strecke. Nach Wiederherstellung einer Tür, Entzug einer Gruppenfreigabe und Levelwechsel wiederholen. Ausschnitte und gespeicherte Seiten vergleichen. Auf einer freien Karte von 64 × 64 Feldern null genaue Geländestrahlen erwarten. Aufbauzeit, Beobachtungszeit, Speicher und genaue Strahlen auf freien und dicht bebauten Karten erfassen, auch bei Sehstärke 1000 auf einem großen freien Level.

Für die optionale Vergleichsmessung `./mvnw -pl world -am -Dtest=VisibilityProbe -DargLine=-Xmx512m -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Die P142-Zeilen nach Aufwärmrunde −1 lesen. Jedes Paar wechselt bei identischen Positionen zwischen Flächenprüfung und genauer Referenz. Erste Beobachtung, Median und 95. Perzentil der Beobachtungen nach Bewegung in Nanosekunden vergleichen. Die Speicherangabe zählt während der Beobachtung im ausführenden Thread zugewiesene Bytes, bei fehlendem Zähler −1. Freie und dicht bebaute Karte umfassen 128 × 128 Felder und 100 Schritte. Im freien Level von 640 × 640 Feldern gelten Stärke 1000 und drei Schritte. Sichtmengen und gespeicherte Seiten müssen identisch sein. Bei dichter Bebauung können alle Strahlen nötig bleiben.

Für den Rückweg in `Editions(Terrain original)` den Aufruf `this(original,true)` durch `this(original,false)` ersetzen. Welt und Server neu bauen. Beide Befehle wiederholen. Vergleich und Messung prüfen den optimierten Modus weiterhin ausdrücklich. Für den Standardmodus gleiche Beobachtungen mit Einzelstrahlen auf offenem Gelände erwarten.

### P143 Lokal schwenken

JADV-147, A-119. `./mvnw -pl server,client -am -Dtest=PersonalMapTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest,RecoveryTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Beim Schritt um ein Feld den Ursprung verschieben. Der alte Rand muss ohne Ausblendmeldung grau werden. Ein verdecktes Feld korrigieren, ohne den Nachbarn aufzudecken. Gruppenfreigabe im Stand entziehen. Früheren eigenen Wert und Grenze von 64 Seiten prüfen. Nach dem Paketbau `scripts/check-map` ausführen. Die Test-JVM summiert die Objektgrößen einmal je Identität einschließlich erreichbarer gemeinsamer Konstanten der lokalen Karte. Statische Felder, Texturen und Oberflächenelemente bleiben außen vor. Spalten vor und nach der Leerung innerhalb derselben JVM vergleichen. 100 Besuche mit je 16 getrennten Erinnerungsfenstern wiederholen. Erreichbaren Kartenspeicher vor und nach clear messen. Danach jeweils null gehaltene Seiten erwarten.

Nach dem Paketbau P38 und `python3 -B scripts/check-accounts.py --frontier --wizard` mit getrennten Profilen ausführen. Kameraausschnitt und Pixel der Erkunderkarte im selben JavaFX-Ereignis vergleichen. Dunkle Ferne, graue Höhle bei Rückkehr und kein gehaltenes Gelände nach Austritt erwarten. Mit frischem Profil wiederholen und Magierrecht entziehen. Korrekturen und Stärke mit synthetischen persönlichen Eingaben getrennt von den gemischten Netzwerkfenstern prüfen.

### P144 Gelände vergleichen

JADV-148, A-120. `./mvnw -pl server,client -am -Dtest=TerrainDeltaTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Sichtpunkt bei y 31,5 mit Stärke 10 von 63,5 auf 64,5 verschieben. Sieben neue Werte ohne Liste ausgeblendeter Randfelder erwarten. Kodiertes Gelände mit dem vollständigen Vergleichsfenster abgleichen. Eine Brücke außer Sicht schließen und eine sichtbare ändern. Alten grauen Wert, gezielte Korrekturen, Entzug im Stand, fehlendes Paket und leeren Ersatz prüfen. Version 2, doppelte Felder und zu große Masken abweisen. Ein 32.768 m langes, ein Feld breites Rechteck und eine persönliche Änderung zwischen Abrufen prüfen. Mit `scripts/check-database --zones` Offline-Wechsel und Ablehnung laufender oder widersprüchlicher Verbünde prüfen. Zwischen zwei getrennten Bereichen wechseln. Eine verdeckte Brücke ersetzen. Bis zu eigener Beobachtung keine Daten erwarten, danach gezielte Korrektur oder Entwertung. Nach 257 Ersetzungen ohne Ausgabe eine gefilterte Basis erwarten.

Nach dem Paketbau P38 und P53 wiederholen. Mit `python3 -B scripts/check-accounts.py --frontier --wizard` beim Schwenk zur unerforschten Ecke und zurück jeweils null Feldwerte nachweisen. Nach Anmeldung über eine andere Verbindung Eintrittsparameter und erinnerte Höhle vergleichen. Sperre nach Verlassen der Instanz prüfen.

### P145 Objekte verfolgen

JADV-149, A-121. `./mvnw -pl server,client -am -Dtest=UpdatesTest,WireTest,PerceptionTest,MotionTest,TargetsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. In movement die beiden Wachen bei Takt 1, 4 und 6 prüfen. Bei 4 läuft nur der Takt weiter. Wende und Berichtigung bei 6 müssen dieselbe Wache ersetzen. Nach Austritt eine neue Erscheinung und nach Detailverlust eine neue Auswahl prüfen. In pieces die beiden geänderten Zeilen mit den 120 Ausgangszeilen vergleichen.

In fire nach 0,6 Sekunden die Geste ohne weitere Figurenzeile prüfen. Das ursprüngliche JSON-Beispiel, 128 Bodenstücke mit zusätzlichem Licht und 256 eigene Stücke einschließlich Ausrüstung prüfen. Mit AccountCheck.namesakes bei einem neuen Konto getrennte Listenzeilen, Gespräch, Gruppenadresse und den nicht wählbaren Ersatz prüfen.

P33, P34 und beide Datenbankprofile aus P12 ausführen. Zwei Figuren gleichzeitig dasselbe Schwert aufnehmen lassen. Nach Antwortverlust den Beleg des Gewinners prüfen. Nach dem Anlegen dasselbe historische Ergebnis erwarten. Nach dem Verschwinden vom Boden sieht nur der Eigentümer die Stückkennung im Bestand. In pickupAndSplit bleiben nach Teilung in 13 und 7 Einheiten auf dem Beleg 20 erhalten. Die alte Antwort darf das Angebot nicht wiederherstellen.

### P146 Ruhende Beobachter prüfen

JADV-150, A-122. `./mvnw -pl server,client -am -Dtest=ProjectionTest,UpdatesTest,WireTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. In ProjectionTest.crowd und door die beiden Simulationen vergleichen. Jede freigegebene Figur, jedes Stück und jedes Feld prüfen. In endpoints zuerst eine Änderung ablehnen, dann den Ort wechseln. In overrun einen Beobachter laufend versorgen und den zweiten 4.097 Orte verpassen lassen. Nur der zweite benötigt eine neue Basis.

UpdatesTest.proof und reordered, WireTest.ledger und TacticsTest.permissions auf ausgelassene Ausgaben, Bewegung, Fenster und Gruppenentzug prüfen. Nach dem Paketbau `scripts/check-map stream` ausführen und die letzte Spalte über 100 Besuche vergleichen. P129 mit gleicher Uhr, Dauer, Kontenzahl und Datenbankverteilung wiederholen. Wiederverwendungen und Suchen getrennt zählen. Fehlende Anfragen unabhängig untersuchen.

### P147 Kodierung prüfen

JADV-151, A-123. Im Projektstamm `./mvnw -pl server -am -Dtest=EncodingTest,AccountPacketTest,WireTest,PeerTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Alle vier bisherigen Bytefolgen, exakte Rekonstruktion, 32 unabhängige Ausgaben und die Ablehnung fehlerhafter oder überlanger Eingaben verlangen. Die Grenzen von 4.096 Figuren und 512 Stücken getrennt prüfen. DatabaseIT.protocol auf dem gebauten Server mit `scripts/check-database` ausführen. Die Folgenummer des letzten Kartenersatzes prüfen. Während des Besuchs einen positiven Wert und nach Übernahme, Schließen und Abmeldung null verlangen. Mit gebautem Client `python3 -B scripts/check-accounts.py` ausführen und für Aufnahme, Neustart und Wiedereintritt mit `--frontier` wiederholen. Den Vergleich mit zehn Spielern aus P128 mit `python3 -B scripts/check-accounts.py --rpg-load --smoke --seconds 30` starten.

`scripts/check-encoding` und `scripts/check-map transfer` ausführen. Identische Nachrichtenlängen und Erfolgszahlen auf derselben Maschine vergleichen. Eine Ablösung erst bei weniger Zuweisungen je Ansicht für Figuren, Stücke und Gelände übernehmen. Pausen der Speicherbereinigung, Dauer und Rate getrennt prüfen. Die Übertragungsprobe muss jede Reservierung lösen und über 100 Zyklen nach Abbruch und Zustellung gleich viel Empfangszustand halten. Sie misst Puffer und erfasst keinen Gesamtprozess.

### P148 Wege prüfen

JADV-09, 49, 54, 57, 58, 60, 85, 152 und A-124. Im Projektstamm `./mvnw -pl server -am -Dtest=RouteTest,ExplorationTest,RegionsTest,TravelTest,PatrolTest,NavigationTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Ersten Abschnitt beider Übergänge vergleichen. Eine geteilte Brücke muss ohne neues eigenes Wissen verschwinden. Durchgang für kleine und große Körper, zeitweiliges Warten, Fortsetzen bei Freigabe, gescheiterte Umwege, Spielerüberlappung, Teleport, anderen Radius, Suchgrenze und ungültiges Ziel getrennt prüfen.

Den Gruppenführer hinter dem Drachen bewegen. Nach zwei erfolglosen Umplanungen dürfen zwölf weitere Ansichten und Schritte keine Suche starten. Auf freier Fläche den Umweg und beim Warten auf Gelände den Wechsel zu einem danach abgebrochenen Angriff prüfen.

Nach dem Paketbau `scripts/check-routes` ausführen. Freie Segmente, lokalen Umweg um den See und keine Ankunft jenseits der durchgehenden Sperre verlangen. P44 wiederholen. Der Ring darf nur das gewählte Ziel verraten. Ein näherer Klick ersetzt den unterbrochenen Auftrag.

### P149 Lokale Ausführung vergleichen

JADV-51, 65, 67, 72, 132, 135, 136, 145, 152, 153 und A-125. Im Projektstamm `./mvnw -pl server -am -Dtest=TurnBudgetTest,RogueTest,LevelLoopTest,PreparationTest,DrawsTest,LootTest,CadenceTest,PulseTest,ConflictTest,SessionsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. P131 und P132 wiederholen. Fortschritt bei festgehaltener Antwort, zwei Stufen der Drosselung und Erholung, Ablehnung des alten Türstands und gleiche Entscheidungen nach umgekehrter Fertigstellung verlangen. Auch im getrennten Versuch mit 100 ms müssen sich kreuzende Körper anhalten und ein Zauber beim Abgang des Ziels abbrechen. 20 aufeinanderfolgende Buchungen simulieren. Ein Zeitfenster für den Kampf muss frei bleiben. Pfeile und Giftladungen dürfen nur einmal abgehen. Im Wellentest die erste Ansicht freigeben, sobald der Schritt auf die Schreibsperre wartet. Den Schritt nach zwei Ansichten und alle 21 einzelnen Ergebnisse verlangen.

Mit `scripts/check-database --zones` den Eintritt in ein gesperrtes Verbundgebiet prüfen. Die Anzahl vollständiger Bestandsabrufe und der bereits gespeicherte private Revisionszähler müssen unverändert bleiben.

Wirtschaft und Rollenspiel mit `scripts/check-database --economy` und `scripts/check-database --roleplay` erneut prüfen. Zwölf Aufnahmewettläufe, zwölf PulseTrial-Zeilen und Bewegung über x=32 prüfen. Beim angehaltenen Aufnahme-Commit muss in jedem Level ein anderer Besucher die passende Bestätigung erhalten und sich tatsächlich bewegen. Nach einer verlorenen Antwort den Originalbeleg und den unabhängigen Ausrüstungswechsel prüfen.

Nach den vollständigen Paketprüfungen `scripts/check-preparation 2` und `scripts/check-database --turns` ausführen. 216 Messzeilen für die Vorbereitung, 60 TurnTrial-Zeilen und keine Abweichung bei zwölf persönlichen Antworten je Teilnehmer und Wiederholung erwarten. Die vollständige Datenbankprüfung erprobt auch die Bewegungsgrenze und gibt IOTrial für den Verbindungsaufbau zur verpackten Anwendung aus. Gemäß Entwicklungsanleitung mit gleichzeitigen und versetzten Clients erneut messen. Vor einer Zeitbewertung tatsächliche Arbeit und jeden Teilnehmer vergleichen. Die Versuche belegen keine Mehrspielerkapazität.

### P150 Zwei persönliche Ansichten vergleichen

JADV-51, 57, 59, 85, 87, 137, 147–151 und A-119 bis A-123. Für die kontrollierten Vergleiche in Schritt 2 und 3 `./mvnw -pl world -am -Dtest=ReleaseTest,UpdatesTest,WireTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Für die Kontoprüfungen P46 und P48 verwenden und mit `scripts/check-database` beide Speicherprofile prüfen. DatabaseIT.textures prüft die alte Ressourcenanfrage vor dem neuen Fenster. StreamProbe prüft die Belegwiederaufnahme am paketierten Server.

1. Zwei Wegwerfprofile und getrennte Inventarfenster verwenden. Dasselbe Schwert beobachten. Eine Person nimmt es auf und legt es an. Danach darf nur sie Beleg und private Stückkennung sehen. Die andere erkennt die Waffe aus der Nähe.
2. ReleaseTest.bridges ausführen. Beide Brücken ändern. Jede Figur sieht eine Änderung. Sicht ohne Kartografie freigeben. Im Stehen entziehen. Prüfen, dass die erste Figur bis zur Annäherung wieder die alte graue Brücke sieht.
3. ReleaseTest.missingPickup und UpdatesTest.visits ausführen. Eine Aufnahmeantwort verwerfen, wieder abrufen, eine Seitengrenze überschreiten und wegschwenken. Einen Beleg zu einer anderen Anfrage und ein Ersatzbild mit älterer Revision abweisen. Prüfen, dass zwei leere Testziele keine persönlichen Daten übernehmen. Auf dem paketierten Server mit dem bestätigten Schwert reisen. Die Übertragungsbasis muss verfallen. Das erste neu gefilterte Bild zeigt weiterhin das Schwert. Die alte Antwort erneut zustellen und ein unverändertes Zielbild verlangen.
4. Im laufenden Spiel das Magierrecht entziehen. Prüfen, dass der Inspektor schließt und die gewöhnliche Kamera dieselben verborgenen Ressourcen nicht abrufen kann. Bei unzulässiger Offenlegung den Versand stoppen und mit zusammengehörigen Versionen und neu gefiltertem Anfangsstand verbinden.

### P151 Platzierung und Ausfall prüfen

JADV-154, JADV-138 bis 140, A-110 und A-126. Im Projektstamm mit dem Projekt-JDK und den PostgreSQL-Werkzeugen aus P12 auf einem POSIX-Rechner ohne fremde Testzugänge arbeiten.

1. `./mvnw -pl server -am -Dtest=VitalSignsTest,OffersTest,PlacementTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Bei blockiertem Schritt antwortet die lokale Abfrage. Die zweite Instanz arbeitet weiter. Einen leeren Takt, ausstehende Arbeit und eine alte Messung unterscheiden. Hoher Rückstand überwiegt wenige Spieler.
2. `scripts/check-database --zones` und `scripts/check-database --targets` getrennt ausführen. Eine alte Nummer darf nicht schreiben. Den Ausfall der Registry vom Verlust der Buchungsdatenbank unterscheiden. Nach dem Speicherumzug und bei Ausfall nur von db2 bleibt die unabhängige Instanz erreichbar.
3. `scripts/check-database --takeover` ausführen. Nur ein Start pro öffentlicher Route und ein freier automatischer Zusatzplatz je Prozess. Eine abgelaufene Startmeldung scheitert. Nach Abbruch während der Wiederbelebung bleiben ein Kauf, ein bestätigter Sieg und dessen Ansprüche erhalten. Keine Belohnung für die abgebrochene Buchung.
4. Im selben Lauf bei Prozesspause und einseitigem Verbindungsverlust nach 16 Sekunden noch keinen Wechsel erwarten. Nach Übernahme die alte Nummer in beiden Speichern ablehnen. Die bezahlte Reise mit neuem Zielnachweis abschließen. Beim zweiten Abbruch zwischen den Zielen die Buchungsnummer vor der Inhaltsnummer beobachten. Erst nach beiden neuen Bestätigungen darf der neue Besitzer antworten. Ausgabe zu letzter Erneuerung, Dauer, offenen Reisen, Rückstand und verlorenem beobachteten Weg mit dem letzten sicheren Ort vergleichen. Die Datenbanken liegen auf demselben Rechner. Der Test belegt keine automatische Ausfallsicherung der Datenbankserver.

5. In derselben Übernahmeprobe nacheinander db2 und db1 ausfallen lassen. Bei `Stopped` das Ziel, bei `Recovered` die höhere Besitznummer und bei `Restored` die Zeit bis zur tatsächlichen Spielantwort prüfen. Die Figur bleibt während beider Speicherproben am Übergang. Der bezahlte Weg darf weder erneut abgebucht werden noch offen bleiben. `Fenced` muss je alter Nummer zwei verweigerte Schreibversuche und zwei nicht erneuerte Rechte belegen.

### P152 Betriebsänderungen prüfen

JADV-155, JADV-39, JADV-65, JADV-74, JADV-84 bis 86 und A-127. Frische Daten verwenden.

1. `./mvnw -pl server -am -Dtest=OperationsTest,AccountWebTest,BehaviorTest,TurnBudgetTest,SessionsTest,GroupsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Nach 181 Proben bleiben 180. Eine Bestätigung behebt keine Warnung. Keine Aufnahme nach fünf Minuten oder 10000 Entscheidungen. Alarm, Buchung und Elternbezug prüfen.
2. `scripts/check-database --operations` mit PostgreSQL starten. Von A zwei Einladungen verschicken. Nur die erste Zusage darf den letzten Platz belegen. Auf B die Nachricht und öffentliche Lebenswerte ohne Koordinaten sehen. Von A die Magiereinsicht entziehen und neu gewähren. Die alte Einsicht bleibt gesperrt.
3. Im selben Lauf zwei Änderungen derselben Fassung vorlegen. Nur eine gewinnt. Auf beide Bestätigungen warten. Die Instanz auf B anhalten und fortsetzen, Vorgang erneut prüfen und die Bestätigung wiederholen. Keine doppelte Wirkung. Diagnose gezielt abschließen und ohne Anlass den Download verweigern. Vorige Einstellungen als neue Fassung bestätigen. Die Antwort auf die erste Bestätigung der Belegprüfung verwerfen. Nach der Wiederholung bleibt die Revision gleich. Bei verweigerter Speicherung den Aufnahmestopp und die erneute Freigabe prüfen.
4. Mit `scripts/check-database --targets` beide Zusatzinstanzen ohne öffentlichen Zugang prüfen. Einen Gruppenbeitritt vor der Abreise und die Ungültigkeit der Einladung nach der Abreise prüfen. Beim Ausfall von db2 im lokalen Protokoll STORAGE, db2 und CONTENT zusammen suchen.
5. Mit `scripts/check-database` die Wiederholung der Migration in DatabaseIT auf H2 und PostgreSQL prüfen. Bereits vorhandene Einstellungen und der Gruppenstand behalten ihre Revisionen.

### P153 Wartung und Rücksicherung

JADV-156, JADV-43, JADV-65–66, JADV-72, JADV-130–132, JADV-138–141, JADV-154–155 und A-128. Aus dem Projektstamm mit Testdaten ausführen.

1. `./mvnw -pl server -am -Dtest=MaintenanceTest,OperationsTest,LevelLoopTest -Dsurefire.failIfNoSpecifiedTests=false test` prüft Fristen, Kampf, Wiederaufnahme, wiederholten Stopp und die Rückkehr trotz Taktpause (`terminalPause`). Nach dem erzwungenen Fehler FEHLGESCHLAGEN erwarten, nach Behebung GESICHERT. Ein verlorener Kaufbescheid mindert 5000 genau auf 4970.
2. Mit PostgreSQL 17 im PATH `scripts/check-database --archive` ausführen. Für FILE, SERVICE, RESIDENT, SHARED und SPLIT je einen Abschluss und die UTC-Zeiten prüfen. Für RESIDENT müssen drei laufende Aktivierungen auf zwei Datenbanken dieselbe Startkennung haben. Nach Freigabe müssen sie eine neue gemeinsame Kennung tragen. Bei SERVICE die Sperrverbindung schon während der wartenden Startprüfung beenden und deren Abbruch prüfen. Im laufenden Betrieb die Verbindung erneut beenden und nach dem neuen Start einen Zugriff über den alten Pool abweisen. Die Zusatzinstanz darf allein enden. Bei Serverwartung bleibt die andere Zone erreichbar. Nach gemeinsamer Wartung blockieren ein altes db2, ein fehlendes Programm, falsche Prüfsumme, andere Zuordnung und falsche Freigabekennung den jeweiligen Schritt.
3. Bei SHARED nach bezahlter Abreise beide Plätze der Quelle belegen und die Quelle pausieren. Die offene Reise im Test um 60 Sekunden altern lassen. Beim Stopp genau eine Erstattung und wieder fünf Kupfer erwarten. Für SPLIT vor der Sicherung Belegzeit und Reiseziel einzeln verfälschen und Ablehnung prüfen. Im selben Lauf Aufnahme vor Freigabe und erneute Nutzung des alten Reisenachweises ausschließen. Nach Freigabe zwei Beuteansprüche, drei Rückkäufe, einen Sieg und einmal bezahlte Ware erwarten. Bei SHARED und SPLIT bleibt nach einer Reise ein Guthaben von vier. Die Prüfung deckt keine echte externe Abrechnung ab. Den organisatorischen Abgleich gesondert dokumentieren. P151 getrennt mit aktuellem Bestand prüfen.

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
