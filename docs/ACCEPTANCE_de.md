[![UK](images/uk.png) English](ACCEPTANCE.md) · [![DE](images/de.png) Deutsch](ACCEPTANCE_de.md) · [Übersicht](README_de.md)

# Spielwelt gemeinsam prüfen

**27. Dezember 2026.** Mit P18 und P21–P23 beginnen. Der aktuelle Prüfstand nennt die im Spiel bestätigten Handlungen. Server, Web, Editor und getrennte Proben eigenständig weiter prüfen. Last- und Dauerläufe des Servers bleiben ausgesetzt. Für Vordergrundmessungen gilt die gesonderte Freigabe nach P128.

## Vorbereitung

Verwende [isolierte Welten](OPERATIONS_de.md#frische-welt). P1–P3 in Welt A beginnen, P4 in B, P5–P7 in C. Jede Welt vor erneuter Nutzung desselben Ports anhalten. C für den Neustart aufbewahren. Die [Testnachweise](VERIFICATION_de.md) nennen die passenden Methoden. Das manuelle Serverbeispiel nutzt Port 8877. Die folgenden automatischen Prüfungen wählen einen freien Port. Wenn nicht anders angegeben, bleiben für jede Beobachtung beide Profile verbunden.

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
18. [P18 jME](#p18-jme)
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
154. [P154 Private Zutritte und Belegung prüfen](#p154-private-zutritte-und-belegung-prüfen)
155. [P155 Instanzende und Rückkehr prüfen](#p155-instanzende-und-rückkehr-prüfen)
156. [P156 Etappenziele und erneuten Aufbau prüfen](#p156-etappenziele-und-erneuten-aufbau-prüfen)
157. [P157 Beuteanspruch und persönliche Spielzeit prüfen](#p157-beuteanspruch-und-persönliche-spielzeit-prüfen)
158. [P158 Persönliche Fundstellen prüfen](#p158-persönliche-fundstellen-prüfen)
159. [P159 Hof, Wandkanten und Schlüssel prüfen](#p159-hof-wandkanten-und-schlüssel-prüfen)
160. [P160 Vier Körpervarianten und fünf Klassenmerkmale prüfen](#p160-vier-körpervarianten-und-fünf-klassenmerkmale-prüfen)
161. [P161 Ausrüstungsmodelle und Gegenstandsstufen prüfen](#p161-ausrüstungsmodelle-und-gegenstandsstufen-prüfen)
162. [P162 Gemeinsame Hofprobe abnehmen](#p162-gemeinsame-hofprobe-abnehmen)

### P1 Verbindung

**A-147.** Nach gemeinsamem Bau die [lokalen Spielprüfungen](DEVELOPMENT_de.md#prüfen) ausführen. PLAY_OK für solo-Robin, solo-Mira, meadow, restart und race verlangen. Mit Nachschub und beiden Mühlenweg-Leveln wiederholen. Beide Fenster vergleichen. Das Paar teilt eine Welt, jedes Profil hat eigene Werkzeuge. Mit P23 eine gemeinsame Rückfrage zu alten Anordnungen prüfen.

- [ ] **JADV-06, 07, 20 · A-01, 02, 08.** Beide Profile starten. Gegenseitige Sicht und „2 von 2 online“ prüfen. `lsof -nP -iTCP:8877` gemäß [Funktionsprüfung](OPERATIONS_de.md#funktionsprüfung) ausführen. Dritten Client gemäß [getrenntem Start](OPERATIONS_de.md#getrennte-prozesse) mit derselben Adresse öffnen und Robin wählen. Ablehnung bei fortbestehenden Sitzungen erwarten. Drittes Fenster schließen. Auch für den dritten Client ein neues temporäres Benutzerprofil verwenden. Mit `--server` die laufende Demo angeben.

### P2 Bewegung

**Kontoabenteuer.** Auf der Karte 20 / 15 wählen. Mit 2 laufen, auf 17 / 17 umlenken und X drücken. Der Ring wechselt vor dem ersten Schritt. Kein verdeckter Weg erscheint. Mit dunklem Feld wiederholen. H2 mit `python3 -B scripts/check-accounts.py --visits` vergleichen.

- [ ] **JADV-08–10 · A-03.** Hinter die Felsen klicken, unterwegs **Laufen** wählen und Richtung ändern. Beide Ansichten sollen denselben Endpunkt zeigen. Mitten in den Teich klicken. „Ziel nicht erreichbar“ erwarten. Die Figur bleibt außerhalb des Wassers.

**Posenprofile · A-155.** `./mvnw -B -ntp -pl client -am -Dtest=AnimationQualityTest,MotionTest,DragonTest,ModelQualityTest,DeskTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. In AnimationQualityTest 60, 30 und 15 Intervalle pro künstlicher Sekunde erwarten. Positionen und Aktionswechsel je Bild zwischen allen Profilen vergleichen. In sechs Bildern mit eigener stillstehender und einer bewegten Figur fünf, vier oder drei ausgewertete Posen erwarten. Den Blick weg- und zurückschwenken. Außerhalb des Sichtfelds null Abtastungen und bei Rückkehr die aktuelle Phase erwarten. Mit vollständig ausgeblendetem Szenenknoten wiederholen. Die Beobachtung entziehen und unter demselben Namen mit neuer Nummer sichtbar machen. Flug, Feuer, Biss und Landung bei Einfach prüfen und beim Modellwechsel unveränderte Griffe und Phasen erwarten. Maus- und Tastaturwahl mit DeskTest.animationQuality prüfen. Die Probe misst keine Grafikleistung.

### P3 Drache

**Modell · A-145.** Die [Drachenprüfungen](DEVELOPMENT_de.md#animationen) und `./mvnw -pl client -am -Dtest=DragonTest,ZoneTest,PatrolTest,ProjectionTest -Dsurefire.failIfNoSpecifiedTests=false package` ausführen. Unter macOS im Grafikbefehl aus P27 `HumanPreviewCheck` durch `DragonCheck` ersetzen. `DRAGON_OK` und `mismatch=0` bei beiden zurückkehrenden Ansichten erwarten. `shaderSkinning` bei jeder sichtbaren Probe prüfen. False bedeutet Verformung in Software. Beide Ansichten bei Gehen, Laufen, Flug, Landung und Feuer vergleichen. Nach Ausblenden null sichtbare Pixel erwarten. Nach Rückkehr bei 1,5 s müssen dieselben Funken erscheinen. Die folgende Übung in der lokalen Wiese getrennt vergleichen.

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
| Zweihänder anlegen und unter **Ausrüstung** in beiden Handzeilen dieselbe Nummer prüfen | 0 | 2 | 3 |
| Über **Nebenhand** ablegen | 0 | 3 | 2 |
| Abmelden und erneut eintreten | 0 | 3 | 2 |

- [ ] Bei Abmeldung verschwindet Robin für Mira. Beim Wiedereintritt bleibt der Besitz ohne laufenden Weg erhalten.

### P6 Aussehen

**Geometriestufen · A-152.** Im Projektstamm `python3 -B jme-probe/detail.py` ausführen. Dreiecks- und Materialzahlen beider Stufen mit den [Exportschritten](DEVELOPMENT_de.md#animationen) vergleichen. Gelenkreihenfolge, inverse Bindematrizen, Anker, abgetastete Clips und Farben abgleichen. ModelQualityTest.independentFallback verwendet eine lokale Detailform und eine unpassende vereinfachte Datei. Die vereinfachte Stufe fällt aufs Paket zurück, die lokale Detailform bleibt erhalten. ModelQualityTest.matchingAppearance prüft außerdem Farbe und Textur bei gültiger lokaler vereinfachter Geometrie einschließlich ihrer eigenen UV-Koordinaten. Eine Texturzuordnung in der vereinfachten Datei löst deren Rückfall aus.

**Lokale Variante · A-146.** Den [Farbversuch](DEVELOPMENT_de.md#farbe-ohne-neubau-ändern) ausführen. Zweiten Client ohne die Option starten und Vorschauen vergleichen. Nur die erste Tunika ändert sich. Eine beschädigte Kopie von hatchling.glb in den gewählten Ordner legen. F8 muss hatchling, Paket und den Grund melden, während wardrobe lokal bleibt. In der gehenden Vorschau zur unveränderten Waldläufertunika wechseln. F7 und F8 müssen Farbe und Schrittphase erhalten. Im Spiel nach jedem Neuladen freien Boden anklicken und die bestätigte Bewegung prüfen. Das Inventar mit ModelsTest.inventory in P55 prüfen. Testdateien entfernen und zurücksetzen. P55 unten ausführen.

**JADV-13, 16, 18, 19, 25, 78 · A-144.** Im Projektstamm die [Exportprüfungen](DEVELOPMENT_de.md#animationen) und `./mvnw -pl client -am -Dtest=WardrobeTest,GripTest,CharacterPickerTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Die fünf Kennungen am Boden mit den angelegten Fassungen vergleichen. Beim Wechsel zum Zweihänder müssen beide bisherigen Handstücke verschwinden. Die zweite Figur behält ihren Schild. Bei jedem Clip beide bewegten Griffe innerhalb von 0,00001 m erwarten. In P27 alle drei Anzüge probieren, mit **Teil → Kopf** und **Stil** nur die Kopfbedeckung wechseln, dann die Tunika färben. Ärmel und Besitz bleiben unverändert. P4, P5 und P74 prüfen den Server getrennt. Die folgenden Kombinationen in zwei Fenstern vergleichen.

- [ ] **JADV-13, 18, 19 · A-04, 07.** Mit freien Händen, Schild, Einhänder, Schwert plus Schild und Zweihänder angreifen und blocken. Hände in beiden Fenstern beobachten. Der Drache bleibt bei seinem Ablauf.

- [ ] **Separate GLB-Probe · A-129.** Den [Animationstest](DEVELOPMENT_de.md#animationen) starten. Bei fehlendem SDL `NATIVE_ERROR`, danach für GLB-Version 99 `MODEL_ERROR` erwarten. Beim dritten Start muss ein grüner Streifen nach rechts ausschlagen und das Fenster von 480 × 360 auf 600 × 400 Fenstereinheiten wechseln. Der Abstand der Mittelpunkte zweier Bildzeilen muss in beiden Größen um mindestens 10 % der Bildbreite zunehmen. `PROBE_OK`, `PROBE_CLOSED` und Exitcode null verlangen. Videotreiber, Renderer, tatsächliche Pixelmaße und Shader-Skinning festhalten. Bei `DISPLAY_ERROR` Anzeige und OpenGL-Unterstützung prüfen. P21 und die Spielprüfungen oben bleiben eigenständig.
- [ ] **Mensch · A-132.** Die [Exportprobe](DEVELOPMENT_de.md#animationen) auch nach erneutem Export ausführen. Alle positiven und negativen Modelltests müssen bestehen. Unter `jme-probe/target` die Bilder `rover-6.png`, `rover-56.png` und `rover-83.png` vergleichen. Zwei verschiedenfarbige Tuniken, zuerst nur links und dann nur rechts Bewegung erwarten. Pro Schritt mindestens 1 % aller Pixel verändert und in der ruhenden Hälfte keine Änderung. `shaderSkinning` für beide Seiten festhalten (`false` bedeutet Software) und `HUMAN_OK` verlangen.

### P7 Neustart

- [ ] **JADV-17 · A-05.** In C beide Rüstungen und Schild anlegen, Haupthand frei lassen. Beide Fenster schließen, Serverende abwarten. C mit exakt demselben Verzeichnis starten. Erwartet werden 0 Bodenstücke, 2 Schwerter im Inventar und 3 angelegte Stücke. Alte Position oder nächsten freien Punkt kontrollieren. Für eine getrennte Kopie der [Wiederherstellung](OPERATIONS_de.md#spielstand-und-wiederherstellung) folgen.

### P8 Respawn

- [ ] **JADV-25–27 · A-06, A-09, A-10.** Das [Beispiel mit zwei Schilden](OPERATIONS_de.md#frische-welt) in einem leeren Ordner starten. Den westlichen Schild zweimal mit drei Sekunden Abstand holen. Beide Inventarzeilen und ihre IDs vergleichen. Nacheinander anlegen. Der andere wandert ins Inventar. Mira sieht einen angelegten Schild und kein fremdes Inventar. Die östliche Stelle bleibt nach Entnahme leer.
- [ ] Für CRUD an Bodenstücken, fehlgeschlagene Sicherungen, Migration und Neustart [ItemTest](../world/src/test/java/de/jadventure/world/ItemTest.java) verwenden.

### P9 Mühlenweg

- [ ] **JADV-28–30 · A-11, A-12.** [LevelTest](../world/src/test/java/de/jadventure/world/LevelTest.java) prüfen. In `gesperrt` Umweg zur Brücke bei (15, 12.5) und Schild nach fünf Sekunden erwarten. In `frei` direkten Durchgang auf demselben Weg prüfen.

### P10 Welteditor

- [ ] **JADV-31–33 · A-13, A-14.** [Editor.command](../Editor.command) öffnen. Den Wald links unten durch Gras ersetzen, rückgängig machen und wiederholen. Level wechseln. Beide zeigen die geänderte Karte. In `gesperrt` Robin um ein Feld verschieben. In `frei` bleibt der Start erhalten. Eine Fundstelle mit Frist und ein unsichtbares blockierendes Objekt hinzufügen.
- [ ] Einen Start in die Sperre legen. Speichern muss scheitern und die vorherige Datei intakt lassen. Start auf trockenen Boden verschieben. Kopie speichern, wieder öffnen und [Spiel mit der Kopie starten](OPERATIONS_de.md#start). Start, Fund und unsichtbaren Umweg prüfen. Über **Neue Karte** alle drei Starts setzen und die vorherige Karte über die Levelauswahl wieder aufrufen.
- [ ] Nach einem vollständigen Bau beide Prüfungen unten ausführen. [EditorCheck](../editor/src/test/java/org/jadv/editor/EditorCheck.java) ruft den verpackten Starter in einer temporären App-Kopie auf. Den Titel der Vorlage, zwei vom Weltmodul geladene Platzierungen und einen erneuten Start mit world.json prüfen. Native Dateidialoge manuell prüfen.

```sh
./mvnw -pl editor -am test -Dgroups=JADV-31,JADV-32,JADV-33
scripts/check-editor
```

### P11 Bauteileditor

- [ ] **JADV-34–36 · A-15, A-16.** [Editor.command](../Editor.command) öffnen. Bei **Bauteile** auf **＋ Neu** klicken, ein 5 × 5 großes Teil `waldsteg` nennen und einen Bach durch das Gras ziehen. Pinselstrich zurücknehmen und wiederholen. Einen Weg mit Brücke darüber führen. Eine Tanne, ein einmaliges Schwert und einen Schild mit zwölf Sekunden Frist hinzufügen.
- [ ] Schild ins Wasser versetzen. Warnung prüfen und auf den Weg zurücksetzen. Übernehmen und abseits der Starts zweimal setzen. Kopie speichern und erneut öffnen. Je zwei Schwerter und Schilde prüfen. Teil unter gleicher ID verändern, einmal zurücknehmen und beide Vorkommen prüfen. Mit neuer ID wiederholen und das unveränderte Original prüfen. Eine weitere Änderung abbrechen.
- [ ] Nach dem Bau beide Prüfungen ausführen. [PartDraftTest](../editor/src/test/java/org/jadv/editor/PartDraftTest.java) prüft Aufnahme, getrennten Nachschub über einen Neustart hinweg und den Erhalt der Datei, wenn ein Nachbarteil einen Fundort blockiert.

```sh
./mvnw -pl editor -am test -Dgroups=JADV-34,JADV-35,JADV-36
scripts/check-editor
```

### P12 Datenbank

JADV-38, JADV-41, A-104. Nach dem Paketbau `scripts/check-database --service` mit PostgreSQL-17-Werkzeugen im PATH ausführen. Erfolg für H2 und PostgreSQL verlangen. ServerSettingsTest und Befehlsprobe prüfen. Erwartet sind 12 aus der Umgebung, keine Anlage durch Prüfung, identische H2-Bytes nach Bereitschaft, ein Erstpasswort für konkurrierende PostgreSQL-Prozesse, Ablehnung fehlender Rollen sowie weder stille Migration noch geöffneter Dienst oder Passwort bei gescheitertem Start. P13 prüft die Wechselpflicht. Verbundaufnahme ist ausgenommen.

JADV-41, JADV-43, A-17. Den [Test beider Profile](DEVELOPMENT_de.md#schemamigrationen) mit Wegwerfdaten starten. Alle DatabaseIT-Fälle müssen ohne Auslassungen bestehen. Nach dem Neustart prüfen, dass jede Schemaversion genau einmal vorkommt und der bestätigte Testdatensatz erhalten ist. Der fehlgeschlagene Schreibvorgang darf keine Zeilen hinterlassen. Die Wiesenbytes müssen unverändert sein. Eine zukünftige Version und ein geschlossener PostgreSQL-Port müssen den Start verhindern. [Betriebsschritte wiederholen](OPERATIONS_de.md#datenbankprofile). Protokollanmeldung mit dem Testkonto prüfen. Nach Neustart mit Schema 41 die Indexspalten sent und id in dieser Reihenfolge prüfen. Überschreiben von Zugangsdaten und connectTimeout per Adresse ablehnen. Prüfen, dass der Leertest auch ein PostgreSQL-Großobjekt erkennt.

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

### P18 jME

**Aktuell · JADV-44, A-133.** In einer grafischen Sitzung das [Spiel bauen](DEVELOPMENT_de.md#bauen) und `./Spielen.command --check-start`, danach `"./Zu zweit.command" --check-start` ausführen. Je Prozess `START_OK`, dann `START_CLOSED` und Exitcode null erwarten. `--player=Falk` vor dem Öffnen ablehnen. Im [isolierten Profil aus P21](#p21-docking) ohne Prüfparameter wiederholen, [beide Wege](USER_GUIDE_de.md#einsteigen) mit Tastatur und Maus bedienen, mit Escape zurückkehren. Jedes Fenster einzeln schließen. Das Menü und `--check-start` brauchen keinen Server. Im Spiel **Welt verlassen** wählen. Nur Testserver und temporären Spielstand aus P21 für die Wiese verwenden.

**Kontoformular · JADV-37, JADV-38, JADV-42, A-137.** Im normalen Einzelfenster `ACCOUNT_INPUT_OK` erwarten. Die [H2-Sitzungsprüfung](DEVELOPMENT_de.md#prüfen) ausführen. Erstwechsel, zwei Registrierungen, Fehler bei Adresse und Passwort, Abmeldung und drei Wiederanmeldungen nach Serverneustart erwarten. Zuletzt gewählten Server und fehlende Zugangsdaten in der Adressdatei prüfen.

### P19 Sessions

JADV-39, JADV-40, JADV-42, A-19. Die H2-Prüfung aus P18 mit `--sessions` für echte Verbindungstrennung, 32 Sekunden Unterbrechung, zwei konkurrierende Angebote und unabhängigen HTTP-Zugang ausführen. Manuell mit zwei Spielfenstern und einem getrennten Browser prüfen. Den Datenstrom einmal kurz und einmal länger als 30 Sekunden trennen. Nach kurzer Trennung Wiederaufnahme und nach Fristablauf Neuanmeldung erwarten. Fortschrittsmeldung bei der Wiederaufnahme und Ergebnis in der aktiven Ansicht manuell prüfen. Bei Erfolg je nach wiederhergestellter Sitzung den Kontostatus oder die Meldung im Spiel prüfen. Übernahme abbrechen und beim zweiten Versuch bestätigen. Nur das zweite Fenster bleibt aktiv. Sitzung in Chromium beenden, HTTP 403 für Verwaltung als Magier prüfen, Registrierung schließen und aktives Konto sperren. Beide neuen Clients müssen Registrierung und Anmeldung ablehnen. Die exakte Zeitgrenze separat mit P14 prüfen. Elf Übernahmeangebote offen lassen und die Ablehnung eines zwölften prüfen. Eines abbrechen und die ursprüngliche Sitzung weiter nutzen.

### P20 H2 PostgreSQL

JADV-37 bis JADV-43, A-17 bis A-19. Gesamtprüfung am Ende des Entwicklungshandbuchs ausführen. P12–P19 auf frischen Datenbanken bestätigen. Der normale Maven-Lauf überspringt den externen Datenbankfall, daher den gesonderten Lauf kontrollieren. Drei wiederkehrende Konten ohne erneute Erstausgabe, kein Zugang nach Sperre, unveränderte JSON-Bytes und zwei spielbare Wiesenfenster bei gesperrtem Homebrew-Zugriff erwarten. Geprüft werden Kontodaten und Transport. Figurenbesitz und Erkundung liegen außerhalb der Prüfung.

### P21 Docking

Für P21–23 im Projektstamm in derselben Shell ein eigenes Verzeichnis anlegen. Robin und Mira allein isolieren keine persönlichen Einstellungen. Für jeden Einzelstart die zweite Zeile wiederholen. Für den Doppelstart nur den Befehl nach der Variablenzuweisung durch `"./Zu zweit.command"` ersetzen.

```sh
layout_home=$(mktemp -d /tmp/jadv-layout.XXXXXXXX)
JADV_SAVE="${layout_home:?}/save" JADV_PORT=0 JAVA_TOOL_OPTIONS="-Duser.home=${layout_home:?}" ./Spielen.command --meadow
```

JADV-44, A-134. Nach P18 in einem frischen Testprofil `scripts/check-layout` ausführen. Exitcode null verlangen. [Werkzeuge anordnen](USER_GUIDE_de.md#werkzeuge-anordnen) zusätzlich von Hand prüfen. Beim ersten Einzelstart randloses Vollbild erwarten. Alt+Enter drücken, Fenster verkleinern und wieder vergrößern. Bei Robin Inventar nacheinander links, rechts und unten andocken. Der Spielbereich schrumpft, die obere Leiste bleibt erreichbar. Freies Inventar überlagert den Bereich. Über **Oberfläche** 75 bis 200 % prüfen. Kameraeinstellung und Ziel bleiben unverändert. Treffer auch bei hoher Pixeldichte prüfen.

### P22 Werkzeuge

JADV-44, JADV-45, JADV-83, JADV-88, A-134. Nach P21 alle Einträge unter **Ansicht** öffnen. Leere Bereiche zeigen fehlende Daten an. Inventar und Ausrüstung gruppieren, Reiter wechseln, lösen, Größe ändern, ein- und ausklappen. `./mvnw -pl client -am -Dtest=DeskTest,ToolsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. `priority` prüft bei 30 % Deckkraft die Sperre im freien Werkzeug und den Durchlass bei Anzeigen. Eine sichtbare Spielreaktion steht aus. Ziehen mit Escape, Fokusverlust oder Alt+Enter abbrechen. Die Lage bleibt erhalten. Bei offenem Menü schließt Escape nur das Menü. Weiter mit P79 und P84 für die noch offenen Spielhandlungen.

### P23 Layout

JADV-44, JADV-88, A-135. In getrennten Testprofilen für Robin und Mira unterschiedliche Reiter schließen, die übrigen gruppieren, zum Menü zurückkehren und neu starten. Gruppierung und Sichtbarkeit je Profil prüfen. Nach einem Doppelstart die vorherige Einzelansicht wiederfinden. Nach dem Schließen im Testverzeichnis mit `truncate -s 0 "${layout_home:?}/.jadventure/jme/tools-Robin.bin"` nur Robins [Anordnungsdatei](OPERATIONS_de.md#start) leeren. Nur dort muss die Vorgabe erscheinen. **Standardlayout** prüfen. `ToolsTest.profiles` aus P22 prüft zwei künstliche Figuren mit je zwei Ansichten. Die Figurenwahl mit Konto separat in P25–P27 prüfen.

**Frühere Anordnungen · JADV-44, JADV-83, JADV-88, A-136.** Nur auf einem Dateisystem mit Unix-Linkzahl die Löschfälle prüfen. Die [Datei- und Dialogprüfungen](DEVELOPMENT_de.md#docking) ausführen. Für die manuelle Probe ausschließlich dieses künstliche Profil im Projektstamm anlegen.

```sh
prompt_home=$(mktemp -d /tmp/jadv-prompt.XXXXXXXX) &&
mkdir "${prompt_home:?}/.jadventure" &&
printf '{}\n' > "${prompt_home:?}/.jadventure/layout-game.json" &&
printf '{}\n' > "${prompt_home:?}/.jadventure/layout-game-bad.json" &&
JADV_SAVE="${prompt_home:?}/save" JADV_PORT=0 JAVA_TOOL_OPTIONS="-Duser.home=${prompt_home:?}" "./Zu zweit.command"
```

1. Genau ein Fenster fragt für eine Datei. Prüfe den Hinweis auf mehrere Konten und die Wiese ohne Figurenkennung. **Behalten** ist aktiv. Schalte **Nicht mehr fragen** ein und brich mit Escape ab. Schließe beide Fenster. Wiederhole nur den letzten Befehl und erwarte dieselbe Frage ohne Häkchen.
2. Prüfe **Behalten** mit Häkchen. Beim Neustart bleibt die Frage aus. **Alte Anordnungen → Jetzt prüfen** zeigt sie dennoch. Brich ab und öffne **Alte Anordnungen → Wieder fragen**. Schließe beide Fenster und starte erneut. Beide Testdateien müssen noch vorhanden sein.
3. Wiederhole den Ablauf mit einem neuen künstlichen Profil je Kombination aus Behalten oder Löschen und gesetztem oder leerem Häkchen. Nur die ausdrückliche Löschwahl darf `layout-game.json` entfernen. `layout-game-bad.json` muss bleiben. Ersetze in einem eigenen Durchgang die gültige Testdatei während der Frage. Sie muss erhalten bleiben. Prüfe den gemeldeten Pfad. Mindestens eine weitere Menüaktion muss möglich sein.

### P24 Bildschirme

JADV-44, JADV-45, A-134, A-135. Geräteprüfung offen. Auf zwei echten Anzeigen normale Werkzeuge im Spielfenster halten. Magierkarte auf Anzeige zwei verschieben. Anzeige trennen. Beide Fenster sofort und nach Neustart auf Erreichbarkeit prüfen. Skalierung und Anordnung festhalten.

### P25 Figuren

Die [separate Modellvorschau](#p6-aussehen) prüft Farbe und Pose unabhängig von der Kontodatenbank. Für das Spiel P27 ausführen.

JADV-43, JADV-46, JADV-47, A-22. Wie bei P12 `scripts/check-database` ausführen. Auf beiden Systemen vorhandene Konten migrieren. Zwei Schreibweisen bei verschiedenen Konten und zwei Anlagen bei vier Figuren gleichzeitig versuchen. Jeweils genau ein Erfolg. Unbekannte Rasse, sechste Figur und fremden Zugriff ablehnen. Nach erneutem Öffnen UUID, Namen, Rasse und Eigentümer vergleichen.

### P26 Figurenzugang

JADV-37, JADV-40, JADV-42, JADV-46, JADV-47. P12 ausführen. Binäre Anlage mit den Referenzbytes vergleichen. Doppelte Felder und Zugriff vor Passwortwechsel abweisen. Asta anlegen, auswählen, veraltete und fremde ID versuchen, übernehmen und wiederanschließen. Dieselbe UUID auf der Ersatzverbindung prüfen, kein privater Anmeldename in der Liste und kein Schreiben auf der alten Verbindung.

### P27 Figurenauswahl

JADV-39, JADV-42, JADV-46–48, A-138. Nach der [Entwicklungsanleitung](DEVELOPMENT_de.md#prüfen) `--characters` ausführen. Namenskorrektur, fünf verschiedene Klassen für Robin, einen Konflikt für Mira, eigene Listen nach Neustart und die Verwaltungszeilen über HTTP prüfen. Bestätigte UUID nach Übernahme und kurzem Wiederanschluss vergleichen. Kein Weltaufenthalt. Browserrechte und PostgreSQL getrennt prüfen.

Unter macOS im gebauten Projekt mit grafischer Sitzung Folgendes ausführen. Geänderte Bilder und `PREVIEW_OK` erwarten. Dann im Spiel mit einem Wegwerfkonto **Spielfiguren → Neue Figur** öffnen und alle acht Vorschauoptionen ändern. Klasse wechseln, abbrechen und unveränderte Liste prüfen. Zwei Figuren erstellen, eine auswählen und zur anderen blättern. Blaue Tunika, normalen Bau und Ruhepose erwarten. Bei der ersten erneut **Ausgewählt** prüfen.

```sh
bash -c '. .mvn/temurin.sh; classes="$PWD/client/target"; profile="$(mktemp -d "$classes/preview.XXXXXX")" && cd "$profile" && java -XstartOnFirstThread --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -Dorg.lwjgl.system.allocator=system -Duser.home="$profile" -Djadventure.check.home="$profile" -Djava.io.tmpdir="$profile" -Dorg.lwjgl.system.SharedLibraryExtractPath="$profile" -cp "$classes/test-classes:$classes/client-0.1-SNAPSHOT.jar:$classes/lib/*" org.jadv.client.HumanPreviewCheck'
```

Für den Browser einen eigenen temporären Datenbankserver verwenden. Erstes Administratorpasswort setzen und Robin und Mira registrieren. Im Spiel Falk5 unter Robin und Luna1 unter Mira anlegen. Beide Konten abmelden. Als Administrator die **Benutzerverwaltung** öffnen und Namen und Rassen bei den jeweiligen Eigentümern prüfen. Robin nur das Magierrecht geben. In einem getrennten Browserprofil als Robin anmelden und `/admin` auf demselben Server aufrufen. HTTP 403 erwarten. Testserver anschließend beenden.

### P28 Weltbeitritt

AccountSessionTest.worldControls prüft Escape und einen Klick auf **Welt verlassen**. In refusedDeparture vor einer Ablehnung des Austritts die Wache entfernen. Schon im ersten Bild nach der Ablehnung muss sie fehlen. In missingVisitBoundary Eintritts- und Austrittsantworten ohne zugehörigen Aufenthaltswechsel abweisen.

A-139. `--visits` und die Grafikprüfung aus der [Entwicklung](DEVELOPMENT_de.md#prüfen) ausführen. `PERSONAL_SCENE_OK` erwarten. Mit einem isolierten Testkonto die Figur aus P27 auswählen und **Welt betreten** drücken. **Ansicht → Charakter** öffnen. Namen und Klasse, 180 cm Größe, 43 cm Radius, Sicht 100 und Sichtbarkeit 100 % prüfen. Escape drücken, die ausgewählte Figur prüfen, wieder eintreten und **Welt verlassen** wählen. SessionsTest.admissionFailure und rejectedLegacyEntry müssen die Figur für einen neuen Versuch freigeben.

JADV-40, JADV-43, JADV-47, JADV-48, A-23. P12 und P27 ausführen. Zwei Verbindungen bewegen sich unabhängig vom selben Start. Gespeicherten Ort, Hindernis und unbekannten Level in DatabaseIT.locations prüfen. SessionsTest.checkpoint liest vor und bei zehn Sekunden, nach Abbruch, Wiederanschluss und Abmeldung. Eine ruhende Figur nach Übernahme und keine alte Steuerung erwarten. Der Client muss Sehstärke 100 zeigen und zur Auswahl zurückkehren.

### P29 Besitz

JADV-43, JADV-48, A-24. P12 und P27 ausführen. DatabaseIT erzwingt nach dem Schreiben einen Fremdschlüsselfehler. Bestand und Fristen müssen gleich bleiben. Zwei Verbindungen beanspruchen dasselbe Schwert, nur ein Inventar enthält es. Nach Ablegen den Auftrag wiederholen und dann zum Zweihänder wechseln. Beobachtersicht und exakten Bestand nach Neustart vergleichen. Nachschub zum Fälligkeitstermin prüfen. Der Clienttest klickt das Schwert an und findet die Haupthand nach Neustart belegt.

### P30 Löschen

Im P27-Testkonto **Figur löschen …** wählen und vollständigen Namen prüfen. Escape erhält die Figur. Erneut öffnen, Namen prüfen und **Endgültig löschen** wählen. Liste aktualisieren. Nur dieser Eintrag darf fehlen.

JADV-40, JADV-43, JADV-46, JADV-48, A-25. P12 und P27 ausführen. Löschen von Abschied abbrechen, zwei Einträge prüfen, bestätigen und nach Neustart nur Luna1 erwarten. Webliste prüfen. SessionsTest lässt eine Bestätigung verfallen. DatabaseIT weist veraltete IDs, falschen Namen und fremden Eigentümer ab. Nach erzwungenem Abbruch Besitz, Ort und Fristen vergleichen. Nach Bestätigung unveränderte andere Figur, freien Namen und neue UUID erwarten.

### P31 Kontowelt

JADV-39, JADV-40, JADV-43, JADV-45–48, A-22 bis A-25. Gesamtprüfung in frischer Kopie ausführen. P25–P30 in beiden Datenbanksystemen einschließlich Migration prüfen. Je Clientlauf zwei Konten anlegen, fünf Plätze füllen, Kollision versuchen, Vorschau prüfen und Schwert aufnehmen. Nach Neustart dieselbe belegte Hand, korrekte Namen je Konto in Chromium und keine gelöschte Figur erwarten. P20–P23 wiederholen und die tatsächliche Bildschirmzahl für P24 gesondert notieren.

### P32 Landung

JADV-49, JADV-48. PatrolTest mit den Welttests ausführen. Eine Strecke mit allen vier Sperrkombinationen prüfen. Gelände sperrt stets. Unterwegs eine Sperre aktivieren und den Halt vor dem Hindernis prüfen. Landestelle in Schritt 181 belegen und für 182 freigeben. Flug bis 181, Landung von 182 bis 189 und Gehen ab 190 ohne Verdrängung erwarten. Ohne Hindernis in ProjectionTest.landing die Landung für den verspäteten Beobachter bei 0,2 s prüfen. Leere Welt nach abgelaufener Frist erneut betreten und genau ein neues Angebot zählen. ContributionTest.provokedFlight und freeReturn sowie PatrolTest.occupiedByGuard ausführen. Beim Verfolgen und Zurückkehren die Flugzeit erhalten, bis der Platz unter dem Drachen frei von Spielern und Bewohnern ist. Auch eine wartende Wache verzögert die Landung. Bei einem Spieler darunter auch beim Zurücksetzen des Kampfes in Schritt 486 Flug erwarten. Platz räumen und Landung in Schritt 487 prüfen.

### P33 Sequenzlücken

Im aktuellen Spiel die folgende Regression ausführen. Empfängersicht nach Lücke, konkurrierender Kennung und Rücksprung mit der freigegebenen Ersatzsicht vergleichen. Entzug unter Rückstau in PeerTest prüfen und Rekonstruktion in ProjectionTest einer frischen persönlichen Suche gegenüberstellen. Die ausgeblendeten Details in CharacterPickerTest.withdrawal prüfen.

```sh
./mvnw -B -ntp -pl client,server -am -Dtest=AccountSessionTest,CharacterPickerTest,RecoveryTest,UpdatesTest,PeerTest,ProjectionTest,WireTest -Dsurefire.failIfNoSpecifiedTests=false test
```

JADV-40, JADV-48, JADV-51. UpdatesTest und P12 ausführen. Kompakte Änderung und ursprüngliche Sicht einschließlich Animationszeit vergleichen. Eine Antwort mit poll verwerfen und bei der nächsten regulären Antwort Basis null und identisches Inventar prüfen. Beitritt und Austritt eines weiteren Clients beobachten. Bei Übernahme und Wiederaufnahme neue Ausgangssicht und Sperre der vorherigen Steuerung prüfen. In RecoveryTest den Verbindungsversuch vor dem Öffnen und während der Begrüßung abbrechen. Beide Verbindungen müssen schließen und die Prüfung vor Wiederaufnahme muss scheitern. In UpdatesTest eine ältere Vollbildrevision bis zum Zurücksetzen des Besuchs ablehnen. Beim Wiedereintritt das alte Fenster behalten. Bild bis zum nächsten sichtbaren Frame verweigern. Nach Abgleich die ursprüngliche Anfragenummer prüfen und einen unangeforderten Beleg beim manuellen Abruf abweisen.

### P34 Gruppenauswahl

**Ein Fenster.** `./mvnw -pl client -am -Dtest=AccountSessionTest,TargetsTest,MotionTest,FacetsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. In groundInput zwei Klickziele mit der unveränderten Kamera vergleichen. Bei splitGroup die geschlossene Liste erwarten. FacetsTest.distantMarker für das Fernziel im Dunkeln und rejectedMarker für die Ablehnung vor einer Gangartantwort prüfen. Unten andocken und prüfen, dass die Ablehnung bei geringer Höhe sichtbar bleibt. S und F im Spiel mit beiden Anzeigen prüfen. Zwei echte Fenster getrennt prüfen.

JADV-50, JADV-51, A-26. P65 ausführen. In SocialCheck.overlap wählen Falk und Luna einander am gemeinsamen Namensschild. Im Kontextmenü die Einladung vorbereiten. Nach dem Chat eine Liste offen lassen und im selben Renderaufruf zwei projizierte Ziele anfordern. Jeweils den sofortigen Ring und die unveränderte Kamera prüfen. Als Endposition 20 / 15 und beim Trennen der Figuren das Schließen der Liste erwarten. Den Entzug der Beobachtung mit staleContext prüfen.

### P35 Gemeinsame Wiese

**Spielprüfung offen.** JADV-40, JADV-41, JADV-43, JADV-48–51. In embeddedLifetime keine Schreibverzögerung und nach Wiederöffnen nur den bestätigten Datensatz erwarten. 10, 50 und 100 Teilnehmer müssen vom gemeinsamen Start getrennte Punkte erreichen und zurückkehren. Bei 98 verbliebenen Testfiguren wählen sich zwei Spielfenster gegenseitig aus 100 Namen aus. Nach der Trennung klicken beide denselben Schild an. Nur ein Inventar darf ihn enthalten. Nach 61 Sekunden ohne Spieler genau einen neuen, auch beim nächsten Abruf unveränderten Schild erwarten. Vorbereitungszeit und Reisezeiten getrennt festhalten. Prüfe am Start den Rückkehrer, Drachen, Schmied und Bauern. Am Schild sind die beiden Dorfbewohner außer Sicht. Prüfe dort zweimal die neue Schildkennung.

### P36 Referenzraster

JADV-52, JADV-54, A-27. FrontierTest und SpatialIndexTest mit den Modultests ausführen. Die leere Karte lädt am Dorf eine Seite, bei x=32 die zweite. Haus mit erster Platzierung vergleichen. Fluss, beide Brückenkanten, Waldpfad und Ziele prüfen. 256 weitere Seiten besuchen und zurückkehren. Höchstens 128 bleiben im Speicher. 100 Abfragen gegen eine Vollsuche über 10.000 reproduzierbare Positionen sowie getrennte Grenz- und Entfernungsfälle prüfen.

### P37 Referenzwege

JADV-41, JADV-43, JADV-52, JADV-54, A-28. TravelTest und P12 ausführen. Gebäude betreten, Waldpfad und Brücke überqueren, Höhle und Ruine besuchen, dann das Drachengebiet und x=4095 erreichen. Unterwegs jede Position mit dem Index vergleichen. Brücke nach Planung sperren und Halt am Westufer beobachten. DatabaseIT prüft abweichende Levelwahl, älteren Wiesenbestand und Rückkehrdaten nach Verlassen.

### P38 Freie Kamera

JADV-51–53, A-29, A-142. PatchTest ausführen. Beide Zoomgrenzen und Rückprojektion prüfen. Zur entfernten Ecke schwenken und per Knopf zurückkehren. Unveränderte Position, weniger als ein ganzes gezeichnetes Fenster, begrenzte Anfangssicht, keine Geländedaten bei unverändertem Abruf, neue Kopie nach ausgelassener Antwort und gleiches Laufziel beim Fernblick prüfen.

Nach vollständigem Paketbau `python3 -B scripts/check-accounts.py --frontier` ausführen. CameraRigTest, AccountSessionTest.worldControls und CameraCheck vergleichen. Im isolierten Kontospiel **Ansicht → Karte** links andocken. Bei 48° die Stufen 50, 100 und 150 Prozent prüfen. Der goldene Ring bleibt mittig zwischen den Werkzeugen. Mit Umschalt+Rechts eine Seite überschreiten. Bei **Frei** über einem sichtbaren Merkmal zoomen. Bis zur Begrenzung am Levelrand bleibt es unter dem Zeiger. Mausrad über einem Werkzeug ändert den Zoom nicht. **Zentrieren** wählen, mit der rechten Taste ziehen und in die Karte rechtsklicken. Folgemodus und unverändertes Ziel prüfen.

A-151. CameraRigTest.worldMagnification misst bei 50, 100 und 150 Prozent in einem normalen und einem schmalen Ausschnitt. Bei gleicher Fenstergröße sind horizontale und vertikale Strecken halbiert. DeskTest.sideDockSize prüft bei 1200 × 684 weiterhin je 280 logische Einheiten links und rechts und 42 für das Menü. Im Spielfenster Spieler, Jungdrachen und Bodenstücke prüfen. Nach Größenwechsel auf einen sichtbaren Bodenpunkt klicken und den Zielring vergleichen.

### P39 Vom Dorf zum Drachen

**Spielprüfung offen.** JADV-51–54. P35–P38 ausführen. In beiden Protokollen dieselben neun Ankünfte einschließlich Haus an der Chunkgrenze und beider Flussufer erwarten. Letzten Punkt nach Neustart bestätigen. TravelTest sperrt die Querung separat nach Erteilung des Auftrags. Gruppenspiel und genau einen Gewinner des Schilds auf beiden Karten prüfen. Die beiden ursprünglichen Profile, Layout und Start ohne Homebrew prüfen.

### P40 Sichtlinien

JADV-55 und JADV-56. SightTest ausführen. Bei Sehstärke 100 den Menschen bei 10, 18,75, 25 und 26 m sowie jeweils einen Millimeter davor und dahinter prüfen. Identität, Erscheinung, Silhouette und an der letzten Grenze Sicht nur beim Verlassen erwarten. Münze, Dolch, Schwert, Tarnung, Drache und Leuchtfeuer prüfen. Eine Wand verdeckt schon bei 1 m. Wasser sperrt nur den Weg. Beide Beobachter und die Distanzstichprobe vergleichen. Zusätzlich prüfen mit SightTest.edgeRays. Bei Strahlen entlang einer Feldkante beide Seiten innerhalb der Karte prüfen. Das betrachtete undurchsichtige Zielfeld bleibt sichtbar.

### P41 Getrennte Beobachter

JADV-51, JADV-55 und JADV-56. PerceptionTest mit Stärke 50 und 100 am selben Ursprung ausführen. Verborgene Schwert-UUID, Drache und Licht, Mauer im selben Schritt, Namensverlust, unterdrückte Ziele und ein neues Vollbild beim Rückzug prüfen. In DatabaseIT das öffentliche Schwertmodell mit der privaten Kennung vergleichen und beide nach Ausrüstungswechsel erneut prüfen. Beide Desktopprofile starten und zum Schild gehen lassen.

### P42 Persönliches Gelände

JADV-43 und JADV-57. P12, KnowledgeTest, SessionsTest, PatchTest und CameraCheck ausführen. Das Testzeichen hinter der Wand muss fehlen. Die Brücke bleibt auch nach Neuaufbau bis zur Wiederentdeckung im Gedächtnis. Leere Seiten einer anderen Figur, ersten Prüfpunkt bei 10 s, Speicherung beim Verlassen und Löschkaskade prüfen. Speicherprüfungen mit temporärem PostgreSQL wiederholen.

### P43 Erkundung im zweiten Profil

JADV-57, JADV-58, JADV-63, JADV-148, A-141, A-142. SurfaceReleaseTest.overload und AccountSessionTest.definitionBudget prüfen. Eine Definition und drei Aufträge belegen alle Plätze. Eine ausdrückliche Überlastung erlaubt nur einen weiteren Versuch. FacetsTest auf 65 × 33 Feldern und die Grafikprüfung aus P28 mit einer Sicht von 96 × 48 ausführen. Freigegebene, erinnerte und unbekannte Bildpunkte vergleichen. Ein Feld im Stand ersetzen. Verspätete Definitionen, Höhenmarkierung und vollständigen Entzug prüfen. P38 aus frischem Benutzerverzeichnis ausführen. Nach Ankunft bei 70,5 / 15,5 die Straße bei 17 / 15 prüfen. Nach dem Nachladen eine persönliche graue Straße erwarten. Im Fenster **Ansicht → Karte**, goldene Markierung und das nach dem Wiedereintritt wiederhergestellte Werkzeug prüfen.

**Spielprüfung offen.** JADV-57 und JADV-58. Paketkontrolle und P39 ausführen. **Ansicht → Karte**, Markierung, dunklen unbekannten Bereich und graue Höhle bei 81 / 19 vom Drachengebiet aus prüfen. Einen gezeichneten Bildpunkt und das wiederhergestellte Werkzeug prüfen. Mit frischem Benutzerverzeichnis wiederholen. Nur die beiden lokalen Profile erhalten beim Eintritt die vollständige Wiese.

### P44 Reise ins Dunkel

JADV-58. TravelTest, P39 und P43 ausführen. Unbekannten Raum bei 14 / 20 auf der angedockten Karte anklicken und Ankunft in der Feldmitte erwarten. Die übrigen acht Ziele in der Spielansicht anklicken. Den gepaarten Mauertest, die erinnerte Brücke, die tatsächliche Sperre und die Reise zum entfernten Rand vergleichen. Zusätzlich prüfen mit KnowledgeTest.grassFixture und KnowledgeTest.nearFace. Wege neu prüfen, wenn ein Feld mit einem festen Hindernis bekannt wird, auch auf Gras.

### P45 Querung nach Wiederaufnahme

JADV-43, JADV-51 und JADV-55–58. P35–P44 mit frischen Paketen durchführen. Mit DatabaseIT.oldCrossing die Brücke zwischen Beobachtungen ändern. Erste Ausgangssicht und wiederaufgenommene Sitzung vor dem Besuch am Ufer vergleichen. Gespeicherte Berichtigung prüfen. Reise mit H2 und PostgreSQL durchführen, das frische Profil und die Paketkontrolle prüfen.

### P46 Magierzugriff

JADV-39 und JADV-59. WizardTest.access mit Admin, gewöhnlichem Konto und Magier ausführen. 256 Bereiche und 16.777.216 Felder bei unverändertem persönlichen Ausschnitt erwarten. Rolle entziehen und neu vergeben, trennen und fortsetzen. Jedes Mal erneutes Einschalten verlangen. In DatabaseIT die leere Schwertstelle, die Restzeit und die drei losen Stücke nach dem Wettlauf prüfen.

### P47 Direkte Eingriffe

JADV-43, JADV-60 und A-32. Mit WizardTest.access die Rollen prüfen und mit WizardAuditTest auf beiden Speicherprofilen gezielt die Eingriffe und Belege prüfen. Magierbefehle für Spieler und Admin sowie nach Entzug abweisen. Ungültigen Teleport, neues Patrouillenzentrum, Typwechsel, Entfernen, manuellen Nachschub, geschützten Besitz und genau sieben erfolgreiche Protokolleinträge prüfen. DatabaseIT.interventions prüft in der Speicherintegration zusätzlich die unterbrochene Bewegung und das erzwungene Zurückrollen.

Im Magierfenster eine Spielfigur, den Drachen, ein freies Stück und eine leere Fundstelle auswählen. Mit **Bereich** genaue Ziele wählen. Die sieben Eingriffe vorbereiten und den jeweiligen Vorschlag prüfen. Erst ein ausdrückliches Bestätigen darf den Auftrag senden. Position außerhalb der Instanz versuchen, ein vor der Bestätigung verschwundenes Stück auswählen und bei ausstehendem Beleg die Rolle entziehen. Die normale Ansicht enthält weiterhin nur freigegebene Daten. Nach jedem Beleg wird die Magierliste neu eingelesen. Bestätigte Änderungen mit den sieben Protokolleinträgen vergleichen. AccountSessionTest.wizardWrites prüft den gezeichneten Erzeugungsvorschlag und die zugeordneten Aufträge per Loopback. WizardInterventionTest prüft Objekt- und Positionsgrenzen.

### P48 Magierfenster

JADV-44, JADV-59, JADV-137, JADV-147 und A-156. Drachenwiese mit einem Wegwerfkonto ohne Magierrecht betreten. **Oberfläche** und F10 prüfen. Die Rolle über die Verwaltung erteilen und die Karte ohne neue Anmeldung öffnen. Auf einem Bildschirm die Teilung und nach dem Schließen die Wiederherstellung des vorherigen Spielmodus prüfen. Die 2D-Kamera schwenken und zoomen, während die normale Welt weiterläuft. Der Server meldet eine Spielsitzung.

Den Drachen anhand seiner Kennung auswählen. Ein verborgenes Objekt und die Restzeit einer leeren Nachschubstelle prüfen. Abseits der Figur zentrieren, **Bereich** wählen und das empfangene Gelände prüfen. **Gesamtsicht** wählen und auf Drachenwiese 256 von 256 Bereichen erwarten. Persönliche Karte vorher und nachher vergleichen. Das Fenster schließen und mit derselben und mit einer anderen Figur erneut öffnen. Jede Figur verwendet ihre eigene Kamera und Anordnung. Welt verlassen und abmelden. Bei ausstehender Anfrage das Recht entziehen und prüfen, dass sich das Fenster sofort schließt, das Menü nach dem Ersatzbild verschwindet und ein späteres ausdrückliches Öffnen neue Daten lädt. Für die Eingriffe [P47](#p47-direkte-eingriffe) verwenden.

Nach dem Paketbau von Client und Server auf einem entsperrten Desktop `python3 scripts/check-accounts.py --wizard-window` ausführen. Die temporäre H2-Prüfung prüft Fensterpixel, Fokus, laufende Weltansicht, vorübergehenden Moduswechsel, eine Spielverbindung, Rechtevergabe, Schließen, erneutes Öffnen, verspätete Fensterereignisse und Entzug. Der physische Bildschirmwechsel gehört zu [P24](#p24-bildschirme).

- [ ] **Separate Fensterprüfung · JADV-44, JADV-59, A-130.** Die [Zweifensterprobe](DEVELOPMENT_de.md#magierbefehle) starten. Bei 36 Bildern mit Kartenfokus muss der grüne Streifen um mehr als 10 % der Spielbildbreite nach rechts wandern. Das helle Kartenfeld rückt eine Spalte nach links. Beide Fenster wechseln die Position und die Größe auf 450 × 340 bzw. 360 × 260. Nach Schließen der Karte muss das Spiel reagieren. Beim erneuten Öffnen muss die Kartenkamera wieder am Ausgangspunkt stehen und verspätete Ereignisse müssen wirkungslos bleiben. `WINDOWS_OK moves=2 pans=2 rejected=2 held=0`, `WINDOWS_CLOSED` und Exitcode null verlangen. Die Prüfung speist F13 und Schließanfragen in SDL ein. P24 mit zwei Anzeigen bleibt eigenständig.

### P49 Magierabnahme

JADV-39, JADV-43, JADV-59 und JADV-60. P45 bis P48 mit sauberem Neubau und beiden Datenbankprofilen wiederholen. Prüfen, dass ein reiner Admin keinen Zugriff erhält. Ursprünglichen Nebel nach Magiermodus und erneut nach Verbindungsaufbau prüfen. Sieben erfolgreiche Eingriffe mit den Protokollzeilen vergleichen.

### P50 Getrennte Entwürfe

JADV-61 und A-33. Im lokalen Dateitest die beiden Szenarien speichern und erneut öffnen. Vier Pinselvorschauen, Ziehen, Rückgängig und Wiederholen prüfen. Ein Bauteil mit 4 × 3 Feldern bei 62 / 14 und 62 / 94 mit getrennter Instanzänderung vergleichen. Verwerfen und Nachbar, Verlauf, Grenzen und feste Basis prüfen.

### P51 Atomare Übernahme

JADV-43, JADV-54, JADV-57, JADV-61 und JADV-62. EditorTest, FrontierTest, WizardTest und DatabaseIT ausführen. Nach Vorprüfung den zweiten Spieler auf den Rand bewegen. Beide Felder ablehnen. Zurückgehen, übernehmen und Ansichten vergleichen. Konflikte und unabhängige Änderungen, NPC, Stücke und Stellen, Speicherfehler, Ebenen, Neustart und geprüfte Rücknahme kontrollieren.

### P52 Online bearbeiten

JADV-57, JADV-61 und JADV-62. Mit frischer Grenzland-Datenbank **Gelände** im Magierfenster öffnen. Beide Verwendungen des Brückenbauteils und dessen lokalen Bereich 4 × 3 prüfen. **Laufende Instanz** wählen, zu 64 / 15 schwenken und Wasser malen. Rückgängig, Wiederholen und Prüfen ausführen und kontrollieren, dass die Welt weiterhin die Brücke zeigt. Beschreibung eingeben, als Version 1 übernehmen und gespeicherten Urheber, Zeit sowie alten und neuen Wert vergleichen. Wiederherstellung vormerken, prüfen und als Version 2 übernehmen. Ursprüngliche Brücke und erfolgreiche Reise nach dem Magiermodus prüfen.

Eine getrennte Änderung mit alter Basis, eine überlappende Änderung sowie einen Spieler prüfen, der nach der Vorprüfung auf das Feld tritt. Zwei Verlaufsanfragen kurz nacheinander stellen. Nur die neueste gültige Auswahl wirkt. Einen geänderten Entwurf schließen und **Weiterarbeiten**, danach erneut schließen und **Verwerfen** wählen. Erneut schließen und während der Nachfrage das Recht entziehen. Entwurf und Vergleich verschwinden ohne Übernahme. TerrainWorkbenchTest und AccountSessionTest.wizardTerrain prüfen das Clientmodell. EditorTest prüft den dauerhaften H2-Vergleich und Belegungsgrenzen der Instanz. Der native P48-Treiber prüft auch Schließnachfrage und Entzug.

### P53 Editorabnahme

JADV-57, JADV-61 und JADV-62. P49–P52, scripts/check-editor und Datenbankprüfungen wiederholen. Brücke mit 4 × 3 Feldern in zwei Sitzungen vergleichen, Belegung abweisen, Besucher versetzen, übernehmen, neu starten, zurückkehren und zurücknehmen. Ursprüngliche und spätere Instanz mit zwei Platzierungen des Brückenbauteils prüfen.

### P54 Geländeversionen

JADV-62, JADV-63 und A-34. SurfaceTest, WizardTest und TerrainMaterialsTest ausführen. Für Persistenz über einen Neustart die bestehende Prüfung in DatabaseIT heranziehen. Nach einer Sekunde 4 m auf Gras und 2 m im Sumpf erwarten. Unabhängige Wege und Sicht, ungültige Werte, getrennte Verwendungen, alte und erneuerte Beobachtungen, Berechtigung und zwei Versionen nach Neustart prüfen.

### P55 Texturprüfung

**Lokales Modell · JADV-18, A-146.** Nach dem ersten Bau im Projektstamm `./mvnw -o -B -ntp -pl client -am "-Dtest=HumanPreviewTest,ModelsTest,LocalGlbTest,ModelPaintTest,AccountSessionTest#privateModels" -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Getrennte Bestände und nach dem Zurücksetzen als ersten Befehl eine Bewegung erwarten. Ablehnung defekter Texturen, ungültiger Pfade, externer Verweise, zu großer Dateien, falscher Skelette oder Anker prüfen. Die folgenden Geländeprüfungen am Server laufen getrennt.

JADV-64 und A-35. Privates RGB-Muster erzeugen. Falsche Maße, beschädigte und übergroße Daten, fehlende Erlaubnis und Upload nach Entzug abweisen. Gespeicherte Bytes prüfen, vor Beobachtung keinen Zugriff und danach Abruf erwarten. Ein Download bei zwei Cacheöffnungen, ein weiterer nach Beschädigung. Ein Bild mit falschem Prüfwert liefern. Grundfarbe und bestehende Verbindung erwarten. Ein Transportfehler muss weiter den Wiederanschluss auslösen. Einen Bildabruf ausdrücklich wegen Überlastung ablehnen. Bei unveränderter Freigabe genau einen Wiederholungsversuch erwarten. Eine Magiervorschau öffnen und prüfen, dass der normale Profilcache leer bleibt. Dieselbe Kachel 64-mal wiederholen. Ein gemeinsames Material für dasselbe Bild und dieselbe Grundfarbe sowie getrennte Materialien für verschiedene Grundfarben prüfen.

### P56 Geländepalette

JADV-62, JADV-63 und JADV-64. **Gelände → Palette** öffnen. Eine Grundfarbe und ein eigenes PNG vorab anzeigen. Vor der Vorschau ein Feld bearbeiten. Bei **Gelände** und **Als Pinsel** prüfen, dass **Weiterarbeiten** die Eingaben behält und **Verwerfen** den getrennten Platzierungsentwurf erhält. Ohne Herkunft die Ablehnung prüfen. Herkunft und Bildrechte ergänzen, Vorschau prüfen, veröffentlichen und die bestätigte Version als Pinsel wählen. Nur markierte Felder übernehmen und normale Welt, Karte mit Grundfarbe und geprüften PNG-Cache vergleichen. Eine zweite Version mit gleicher Kennung veröffentlichen. Eine getrennte Verwendung malen, beide Platzierungen vergleichen und nur die jüngere wiederherstellen. Nahen und entfernten Beobachter prüfen, dann den zweiten heranführen und die Bildfreigabe prüfen.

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

Für das eigenständige Abbild auch JADV-20, JADV-37, JADV-44 und JADV-133 prüfen. Passendes Ziel nach [Bauanleitung](DEVELOPMENT_de.md#bauen) bauen und das Archiv in einen frischen Pfad mit Leerzeichen entpacken. Vor dem Öffnen tatsächliches Inventar und Archivprüfsumme mit `python3 -B scripts/package-game.py --verify-image <entpacktes Abbild> --report <JSON-Paketliste> --archive <Archiv>` vergleichen. Für den Vergleich Python auf dem Prüfrechner verwenden. Dem nativen Starter im entpackten Verzeichnis kein externes Java, Python, Maven, Blender oder Quellprojekt zur Verfügung stellen.

Den Starter mit `--check-package --check-output=<neue Ergebnisdatei>` aufrufen. Exit 0 und `PACKAGE_OK` für das erwartete Ziel verlangen. In einem getrennten grafischen Lauf mit `--check-start` auf `ACCOUNT_INPUT_OK`, `START_OK` und `START_CLOSED` prüfen. Für die lokale Wiese `--two --check-start` verwenden. Einmal `PACKAGE_DEMO_READY` und je zweimal `PACKAGE_MEADOW_OK`, `START_OK` und `START_CLOSED` erwarten. Je Lauf einen frischen Dateinamen mit `--check-output` übergeben und das Prozessende abwarten. Die Prüfläufe isolieren Spielerdateien, Spielstand und entpackte Bibliotheken. Normalen Desktopstart, Kontospiel mit separat gestartetem Server, Spielinhalte und Verlassen in P129 prüfen.

Auf Apple Silicon die entpackte App im Finder öffnen. Auf einem HiDPI-Bildschirm mit Wahltaste und Eingabetaste in den Fenstermodus wechseln. Das Kontoformular öffnen, den Benutzernamen fokussieren und einen erfundenen Namen mit Akzent aus der Systemzwischenablage einsetzen. Die Darstellung prüfen und das Spiel über das Menü beenden. Dieselbe App erneut im Finder öffnen und den wiederhergestellten Fenstermodus prüfen. Das zweite Magierfenster und reguläres Beenden mit der eingebauten Laufzeit, den paketierten Spielarchiven und einem getrennten Testserver prüfen.

In einer Wegwerfkopie des Abbilds ein geprüftes natives JAR entfernen. Bei `--check-package` einen Fehlercode und den Namen der fehlenden Bibliothek verlangen. In der Wegwerfkopie ein anderes Ziel eintragen und die erwartete Abweichung prüfen. Paketliste und Starter erkennen eine abweichende Rechnerarchitektur, wenn ihre Ausführung möglich ist. Das Betriebssystem kann eine falsche Startdatei vorher abweisen. Ziel, Archivprüfsumme, native Bibliotheken und Prüfungen beim Ergebnis festhalten.

Unter Windows die Archivprüfsumme sowie die entpackten Pfade, Dateitypen und Bytes vergleichen. Die Startfähigkeit mit der tatsächlichen x64-EXE prüfen. Den benannten Prüfbericht einschließlich der Meldungen des Spielprozesses als UTF-8 lesen. Die Modusbits in ZIP und JSON zeichnen die Dateiattribute des Baurechners auf. Windows kann beim Entpacken andere Dateiattribute setzen. Unter macOS und Linux müssen auch die entpackten Dateimodi zum Inventar passen.

**Linux ohne Anzeige.** Den entpackten `bin/JAdventure` aus einem anderen Arbeitsverzeichnis mit einem Wegwerfprofil ohne X11- oder Wayland-Sitzung starten. Exitcode 4 und `Keine grafische Sitzung erreichbar` in `~/.jadventure/package-start.txt` erwarten. Mit `--check-start --check-output=<neue Datei>` wiederholen und dieselbe Meldung in der Ergebnisdatei verlangen. Den normalen Starter mit aktiver X11- oder Wayland-Anzeige auf Fensteraufbau prüfen. Auf einem Wayland-Desktop mit nicht erreichbarem `DISPLAY` und dem Standardsocket des Compositors ohne `SDL_VIDEO_DRIVER` und `WAYLAND_DISPLAY` wiederholen. Das Fenster muss sich öffnen. Xvfb getrennt von einem nativen Desktop erfassen. JADV-133, A-159.

### P62 Verbindungspool

JADV-41, JADV-43, JADV-65, JADV-67, A-17 und A-37. Datenbanktests auf H2 und PostgreSQL durchführen. Freie Sitzung wiederverwenden. Zwei Transaktionen gleichzeitig halten und unterschiedliche IDs prüfen. Eine dritte Ausleihe muss auslaufen, eine spätere Anfrage gelingen. Ungültige Grenzen ablehnen. Rücknahme, Rücksetzen der Isolation und Dateifreigabe prüfen. In der Adminseite nach Neustart die Arbeitsgrenze prüfen. Nach bestätigtem Schreiben einen Fehler beim Schließen auslösen. Das bestätigte Ergebnis erwarten.

### P63 Parallele Anmeldung

JADV-37, JADV-40, JADV-42, JADV-65, JADV-68 und A-38. LoginTest ausführen. Vier Anmeldungen vor dem Passwortvergleich anhalten und bei freien Verbindungen einen Spielschritt prüfen. Überlauf, Wartefrist, Unterbrechung, aktuelle Rollen, Passwortwechsel, Zurücksetzen, Sperre und Stopp prüfen. Den Anmeldetest mit dem Serverpaket für beide Datenbanken starten. Bei je zwölf Web- und Spielanfragen für dasselbe Konto zwölf Browsersitzungen, eine Spielsteuerung und elf Angebote erwarten. Zwei abgeschlossene Schritte während der vier angehaltenen Prüfungen nachweisen. Beim Freigeben der Anmeldungen mit einem weiteren Spieler abfragen. Mindestens zwei Antworten und fortschreitende Schritte auch bei Abschluss vor dem nächsten Schritt verlangen.

### P64 Anmeldefehler

JADV-37, JADV-42 und JADV-69. P18 und AccountViewTest in Wegwerfprofilen ausführen. Zwei Adresshinweise und einen Verbindungsfehler erwarten. Nach jeder Meldung ist das Passwortfeld leer und der Verlauf unverändert. P18 mit richtigem Server und falschem Passwort prüfen.

### P65 Gruppenfehler

JADV-50. Nach einem vollständigen Bau am lokalen Bildschirm `python3 -B scripts/check-accounts.py --social` ausführen. Im ersten H2-Speicher gibt es nur einen Besucher. `WINDOW_FAILURE group size`, `WINDOW_CLOSED` und Exit 1 ohne nativen Absturz erwarten. Mit frischem Speicher zwei reguläre Prozessenden, P34, P80, P81 und P82 prüfen. Nachrichten und Zugangsdaten dürfen nicht in der Ausgabe erscheinen.

### P66 Eigenschaftsversionen

JADV-70, A-40. Im Projektverzeichnis mit PostgreSQL-17-Werkzeugen im PATH wie in P12 `scripts/check-database` starten. CatalogTest und beide Profile von DatabaseIT prüfen. Zwei Schwerter beginnen mit 12. Nach Umbenennung und Neustart beim ersten 75 erwarten, beim zweiten zunächst kein Merkmal und nach Rücksetzen 12, bei einem neuen Schwert 22. Zyklus, Paketkonflikt, unbekannten Typ und veraltete Änderungen abweisen. Diese Prüfung umfasst nur interne Serveraufrufe.

### P67 Bestandsmigration

JADV-71, A-41. Wie in P12 `scripts/check-database` ausführen. Auf H2 und PostgreSQL kopiert MigrationProbe den Altbestand und ergänzt zwei Schilde am selben Ort. Letzten Schreibzugriff auf den Kopf nach den Stückeinträgen ablehnen. Unveränderte Quellbytes, keine teilweisen Orte und einen erfolgreichen zweiten Versuch erwarten. Einen Schild nach Umbenennung verschieben. Nach Neustart zwei verschiedene UUIDs, Revisionen 2 und 0 und Bestandsversion 43 erwarten. Ein älterer Schreibversuch scheitert. Hier kommen synthetische Daten zum Einsatz.

### P68 Besitzbelege

A-148. Im Projektstamm mit Projekt-JDK und PostgreSQL-Werkzeugen `scripts/check-database --belongings` ausführen. BelongingsTest passed on h2 und postgresql erwarten. ActionProbe prüft konkurrierende Aufnahme und Neustart. In BelongingsTest.privateRecovery Lagern, Holen, Ablegen und Zerstören bei Revision 1–4, Sperren und Entsperren bei 5 und 6, Verschieben, Teilen und zweimaliges Zusammenlegen bis 11 prüfen. Angelegten Satz speichern, bei 12 ablegen und das verlorene Ergebnis des Anlegens bei 13 klären. Bei 14 denselben Satz nochmals anlegen und bei 15 den bisherigen unversionierten Weg prüfen. Widersprüchliche Kennung und veraltete Vorlage abweisen. Keine andere Figur erhält diese Belege.

JADV-72, A-42. Wie in P12 `scripts/check-database` starten. Unter H2 und PostgreSQL zwei gleiche Aufnahmen konkurrieren lassen. Genau eine Buchung erwarten. Stück anlegen, neu starten und Aufnahme wiederholen. Ursprüngliche UUID, Zeitpunkt, Kennzeichen und Revision 1 vergleichen, während der aktuelle Stand auf Revision 2 bleibt. Anderes Ziel und veraltete Revision ablehnen. SessionsTest hält 32 Aufrufer fest, weist den nächsten ab und prüft vollständige Rückgabe der Kapazität. Auf eigener H2-Datei Sicherungen ablehnen, 29999 und 30000 ms vergleichen und Schreiben wieder ermöglichen. P67 nach der nächsten Schemaänderung erneut prüfen.

### P69 Privater Neuabgleich

A-140. Den Befehl aus P33 verwenden. In busyLookup die Sicht während der ersten abgewiesenen Abfrage aktiv halten und genau eine verzögerte Folgeabfrage prüfen. In interruptedLookup eine Abfrage während des Entzugs abweisen. Nach neuer Freigabe einen Leseauftrag mit derselben Kennung erwarten. In earlyEmptyReceipt bei Aufnahme und Ausrüstungswechsel die Buchung über die erste leere Antwort hinaus verzögern. Ursprünglichen Beleg ohne doppelten Schreibauftrag erwarten. In busyLookup auch die zweite Abfrage abweisen. Nach manuellem Wiederholen nur eine Beleganfrage mit der ursprünglichen Kennung erwarten.

Für die Kontositzung P28 und P33 verwenden. AccountSessionTest.recoveredInventory muss trotz Zuordnung des älteren Belegs die neuere Besitzrevision erhalten. Ausrüstung nach Verbindungsverlust in ClientStateCheck prüfen. AccountSessionTest.itemAdmission, privateItems, managedItems, inventoryRefusals und recoveredManagement ausführen. Ein Takt allein erlaubt weiter das Lesen. Eine Ortsänderung entzieht die frühere Lageransicht. Den ursprünglichen Schlüssel ohne erneuten Schreibauftrag klären. Ein Beleg vor der sichtbaren Revision muss eine eigene Leseanfrage auslösen.

**Spielprüfung offen.** JADV-73, A-43. Im Projektverzeichnis clean verify, `scripts/check-database` wie in P12 ausführen. In UpdatesTest eine Änderung verlieren, gefälschte Belege abweisen und ältere Ansichten lesen. In DatabaseIT aktuellen Gesamtbesitz und ursprünglichen Aufnahmebeleg nach Anlegen prüfen. Der andere Spieler erhält keinen Beleg. Nach Übernahme scheitert die alte Verbindung. SlowProbe lässt nach Versionsfehler einen Empfänger ungelesen, während eine andere Figur fortschreitende Schritte erhält. In der App das Schwert vor und nach Neustart mit getrennten Profilen prüfen. Die kontrollierte Lücke entsteht auf Protokollebene. In UpdatesTest direkte Belege für take, equip und unequip annehmen. Jeweils Kennung, Aktion oder Stück ändern und Ablehnung erwarten. Den Beleg im Ersatzbild weglassen und das ursprüngliche Ergebnis erwarten. Ein widersprüchliches zweites Ergebnis abweisen.

### P70 Serverereignisse

JADV-74, A-44. Im Projektverzeichnis `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Unabhängige Bauern, einen privaten Timer und keine Zustellung nach Entfernen erwarten. Unbekannte Klasse und falsche Parameter abweisen, deterministische Unterbrechung, begrenzte Verzweigung und Fehlerisolation prüfen. Ein getrennter H2-Leser muss im Aufruf den Beleg sehen. Ablehnung und Wiederholung erzeugen keine Reaktion. Für die Laufzeitgrenze die Testuhr verwenden. 257 Reaktionen vor dem Kopieren ablehnen und einen Alarm ohne Abonnement abweisen.

### P71 Besucherbedingungen

JADV-75, A-45. `./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl server -am -Dtest=ConditionsTest,GameEventsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Für Mira ein Angebot, für Robin bei 99 ms drei und bei 100 ms keinen Rabatt erwarten. Der festgehaltene Wurf bleibt 7. Alle sieben Grade, ungültige Verneinung, Zyklen, verschachtelte Gruppen, Ganzzahlgenauigkeit und unterdrückte Werte prüfen. Kein geheimer Grund darf in einem Angebot erscheinen. Die Probe prüft die Serverentscheidung unabhängig vom Spielclient.

### P72 Dorfschmied

JADV-76, A-46. scripts/check-database --roleplay ausführen. Gleichzeitige Besucher vor und nach der ersten Vorstellung vergleichen. Ablehnung nach Ablauf, Weggehen, fremdem Schlüssel, Beziehungswechsel und Respawn prüfen. In einem Spielprofil vorstellen. Nach Neustart dort die Begrüßung für Rückkehrer und im zweiten Profil eine eigene erste Begrüßung erwarten.

Für den lokalen nativen Kontoclient nach dem Bau `python3 -B scripts/check-accounts.py --workshop` ausführen. Beim selben Dorfschmied in zwei Fenstern zuerst nur **Vorstellen** erwarten. Nach der Vorstellung erscheinen **Besondere Waren** bei der ersten Figur. Die zweite erhält weiterhin ihre eigenen Angebote.

### P73 Mengenstapel

JADV-77, A-47. Clean verify und beide isolierten Datenbankprofile aus P12 ausführen. PackingTest prüft 17 plus zehn, 40 Plätze, Überlauf, Teilung, Zusammenführung sowie jede Schwelle mit einem Gramm Abstand in beide Richtungen. PackingProbe lädt nach Übergabe neu, prüft den Beleg für eine erloschene UUID und lässt zwei Empfänger gleichzeitig zugreifen. Genau eine Buchung und insgesamt 21 Tränke mit 5.250 g erwarten. UpdatesTest weist fremde Mengen zurück. Zusätzlich prüfen mit PerceptionTest.strengthChange. Geänderte Tragkraft bereits vor dem nächsten Bewegungsschritt anwenden, auch bei unverändertem Besitz.

### P74 Taschen und Ausrüstungssätze

JADV-78, A-48. scripts/check-database --roleplay und clean verify nach P12 ausführen. GearTest prüft vier Plätze, einen reinen Pfeilköcher, verbotene Verschachtelung, Gewichtsreduktion, zwei Ringe und zyklische Voraussetzungen. Ein Zweihänder verdrängt beide Handstücke nur bei genug Platz. EquipmentProbe speichert einen Satz, liest ihn in einer weiteren Transaktion, füllt die vierte Tasche, lädt den gebuchten Inhalt erneut und weist fremde Besitzer oder fehlende UUIDs zurück. Beide Profile in der Ausgabe von RolePlayTest erwarten. In BelongingsTest.outfits bleiben beide Sätze mit zusätzlichem Ring bei Revision 16 aktiv. Ohne die gespeicherte Tasche bei 17 erlöschen beide Anzeigen. Nach Anlegen des ersten Satzes bei 18 sind beide wieder aktiv und der Ring bleibt.

### P75 Wirksame Werte

JADV-79, A-49. scripts/check-database --roleplay GearTest,PackingTest,AttributesTest,ConditionsTest,GameEventsTest,TravelTest,SessionsTest ausführen. Beide Figuren mit Glücksbringer in einer Tasche und Schwert in der Hand vergleichen. Zuerst 25, nach Teilung von sieben Pfeilen weiter 25 und ohne Schwert 20 erwarten. Datentypen, gezielte Neuberechnung, private Ursachen, Rundung und Zyklusabweisung prüfen. Ring auf beiden Datenbanken erneut laden. Tragkraft einmalig 32 kg.

### P76 Befristete Effekte

JADV-80, A-50. scripts/check-database --roleplay EffectsTest,GameEventsTest,AttributesTest,KnowledgeTest,SightTest,TravelTest,SessionsTest ausführen. Nach Auffrischung zwei Impulse zu sieben Punkten pro Sekunde bis zum exakten Endtermin prüfen. Effekte aussetzen, entfernen und wiederherstellen. In EffectsTest.overlap vor der Zustellung noch einmal speichern und laden. Genau eine Ablaufmeldung erwarten. In clockOverflow müssen alle Uhren ihren Stand behalten. 300 Impulse in 256 und 44 aufteilen. Auf beiden Datenbanken betrachten zwei unbewegte Figuren eine Aura für einen Schritt. Im zweiten verschwindet die entfernte Figur und das erkundete Gelände bleibt bekannt. Bei Blindheit darf sich auch der nahe Schmied nicht ansprechen lassen. In EffectsTest.backlog zwei Gruppen mit je 256 periodischen Effekten ablaufen lassen. Alle 256 Dauerboni müssen weiter Platz haben und fällige Impulse weiter eintreffen. 300 Intervalle vorrücken, stärkere Quelle aktivieren und ohne Zeitfortschritt nachholen. Erst 256, dann 44 Impulse erwarten, danach drei stärkere und zwei schwächere. Bei 605 Intervallen nach Intervall 600 einen stärkeren Dauerbonus für drei Intervalle hinzufügen. 256, 256 und 90 Impulse erwarten. Zusätzlich prüfen mit EffectsTest.delayedResume, EffectsTest.delayedSuspension, GameEventsTest.tiedAlarms. Bei Unterbrechung und Wiederherstellung zählt die Berechtigung zum Fälligkeitszeitpunkt. Sonst gleiche Alarme in Einreihungsfolge auslösen. In EffectsTest.stackedDebt zuerst 256 Impulse prüfen, dann 44 einfache und 212 doppelte, nach Wiederherstellung 88 doppelte und einen dreifachen.

### P77 Gegenstandsvarianten

JADV-81, A-51. scripts/check-database --roleplay CraftTest,GearTest,PackingTest,AttributesTest,ItemTest,EffectsTest,GameEventsTest,TravelTest,SessionsTest ausführen. Sechs Stufen des Zauberstabs für einen Magier prüfen. Ein Schwert für diese Klasse und eine fehlende Variante abweisen. Ein gewöhnliches Schwert mit Kraft +5 versehen, beim Anlegen binden, verschleißen und reparieren. Pool schließen, Datenbank neu öffnen und das gesamte Stück vergleichen. Tragkraft von 40 kg, 30 kg und wieder 40 kg erwarten. Sockelentnahme ohne und mit Schmied versuchen. Stärkeüberlauf auch bei vorübergehendem Ausgleich durch Abzüge ablehnen. Edelsteinentnahme mit zwei verschiedenen Rucksackgrenzen wiederholen.

### P78 Boden und Lager

A-148, JADV-25–27, JADV-72–73, JADV-82, JADV-137 und JADV-149. Nach dem Paketbau `python3 -B scripts/check-accounts.py --visits` ausführen. ClientStateCheck.custody lagert fünf Brote ein, holt sie ab, legt sie auf den Boden und trennt vor Auswertung der Antwort die Verbindung. Ursprünglichen Beleg, keine Menge beim Beobachter, eine abgelehnte Aufnahme, dieselben fünf nach dem Aufnehmen und keine veraltete oder unbestätigte Zerstörung erwarten. In contest genau einen Schildbesitzer verlangen. Mit zwei Wegwerfkonten aus P28 [Besitz](USER_GUIDE_de.md#besitz-und-ausrüstung) durchspielen. Ein Stück wählen, B drücken, abbrechen und erst danach J drücken. Ort und Menge müssen gleich bleiben. Mit entbehrlichem ungeschütztem Stapel wiederholen, Warnung vor Bestätigung des Verlusts prüfen und beide Aufenthalte schließen. AccountItemsTest deckt beide Warnstufen ab. AccountSessionTest.inventoryControls prüft Fokusverlust, Escape über der Welt und einen Klick auf Erz. In stalePiece beim Klick bereits verschobene Angebote und veraltete Ausrüstungswechsel abweisen. In lostStorage mit der Ablehnung auch eine noch ausstehende Lagerantwort verwerfen. MeadowItemsTest.appearance schließt reine Sichtkennungen von der Aufnahme aus. In crowded zwischen zwölf Stücken am selben Ort wechseln.

JADV-82, A-52. scripts/check-database --roleplay CustodyTest,GearTest,PackingTest,ItemTest,CraftTest,AttributesTest ausführen. Ring einlagern und null Gramm bei 30 kg Tragfähigkeit prüfen. Entnehmen, ablegen, entladen und vor Freigabe zurückkehren. Besitzer und Gast bei 29999 und 30000 ms sowie Aufnahme bei 899999 und 900000 ms prüfen. Unsichere Kartenänderung und geschützte Zerstörung abweisen. Zwei Schreiber konkurrieren lassen, neu öffnen und UUID zählen.

### P79 Persönliche Werkzeuge

JADV-83, A-53, A-149. Wiederherstellung der Anordnung mit P22 und P23 prüfen. `scripts/check-database --roleplay GearTest,PackingTest,EffectsTest,CustodyTest,AttributesTest,ItemTest` ausführen. Beide Programme bauen, P68 und P78 ausführen. In ClientStateCheck.rearrange fünf Brote sperren, entsperren, in drei und zwei teilen und unter derselben Ziel-UUID zusammenführen. Der Beobachter sieht keine der beiden privaten Mengen. In AccountSessionTest.keyboardInventory nach Fokusverlust mit Strg+Tab das Inventar erreichen, dann T und Eingabe drücken. Genau einen Teilauftrag über eine Einheit bei Revision 9 erwarten.

[Besitz und Ausrüstung](USER_GUIDE_de.md#besitz-und-ausrüstung) mit zwei Wegwerfprofilen prüfen. **Info** öffnen, einen Anfangsstapel teilen und wieder zusammenlegen. Schwert aufnehmen, per Eingabe anlegen und per Knopf ablegen. In **Kurzbefehle** das Schwert zuordnen, mit F1 anlegen und F12 auf ein fehlendes Stück verweisen lassen. Erneut eintreten. Taste, Schutzwahl, Anordnung, fehlenden Verweis und Trennung von der anderen Figur prüfen. In **Werte** Plätze, Last, Kraft und Quellen vergleichen.

AccountItemsTest für Köcher am zweiten Platz, gleichzeitige Taschen, kleine Werkzeuge und Ablehnung bei geänderter Revision während des Ziehens ausführen. In AccountSessionTest.timedDetails befristete Wirkung, verspätete Aktualisierung und Kraftwechsel ohne Revisionswechsel prüfen. Für erlernte Richtungen OutfitsTest, AccountSessionTest.trainer und BelongingsTest.privateRecovery verwenden. Fehlende Ausrüstung, volle Tasche, Kontaktverlust oder geänderte Revision müssen das Stück am bisherigen Ort lassen. Ring und Traggrenzen in P74–P76 prüfen. Keine interne Ursache oder fremde Menge erwarten.

### P80 Abenteuergruppen

JADV-84, A-54. ./mvnw -pl server -am -Dtest=GroupsTest,SessionsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test ausführen. Um Platz sechs konkurrieren. Während der Sperre von Platz drei die Leitung wechseln. Zuerst den Kampf der Nachfolge beenden und fortbestehende Sperre prüfen. 29999, 30000, 329999 und 330000 ms, Übernahme, freiwilligen Austritt, Ablehnung, Doppelmitgliedschaft, ungültige Angebote und neue Serververwaltung prüfen. TacticsTest.permissions und SessionsTest.gate prüfen. Über Levelgrenzen öffentliche Ressourcen ohne Koordinaten und nach Trennung einen Platz ohne aktuelle Werte erwarten. P65 wiederholen. Beide Mitgliederlisten und die ausdrückliche Bestätigung der Einladung prüfen. Mit GroupPanelTest die öffentlichen Werte im schmalen Werkzeug prüfen.

### P81 Gruppensicht

JADV-85, A-55. ./mvnw -pl server -am -Dtest=TacticsTest,GroupsTest,EffectsTest,TravelTest,FrontierTest,SessionsTest -Dsurefire.failIfNoSpecifiedTests=false test ausführen. Ruhender Figur vorübergehend Sicht gewähren, entziehen und mit Kartografie wiederholen. Unbekannten Grund, fehlende Positionsangabe, gelöschten Restweg, Gegnerwechsel sowie Grenzen bei 15 und 60 Sekunden prüfen. Paketieren ausführen. Mit zwei Profilen Beitritt, gemeinsamen Hinweis und Folgen im Spiel bestätigen. P65 ausführen. Falks Treffpunkt und aktives Folgen bei Luna erwarten. Mit socialWithdrawal und socialRepair eine verspätete Antwort prüfen. In AccountSessionTest mit invitePreview, lostShift und incompletePin prüfen. Keine alte Adresse, kein versehentlicher Hinweis und keine unvollständige Marke dürfen bleiben. Zusätzlich firstInvite, seatDuringRefresh und queuedInvite prüfen. Bei anfangs geschlossenen Werkzeugen die Vorschau bis zur Antwort halten. Während der Übergabe die Bedienung ausblenden. Bei Verlust der Vorschau die folgende Nachricht erhalten.

### P82 Livechat

JADV-86, A-56. scripts/check-database --roleplay ChatTest,TacticsTest,GroupsTest,SessionsTest ausführen. 20 m und 20,01 m, Teilnamen, Ignorieren, Austritt, Verbindungsabbruch und sechsten Versuch prüfen. Ablauf von Text und Metadaten, Anlass und Zugriffsnachweis prüfen. Zwei Profile tauschen im angedockten Chat aktuelle Nachrichten aus. Die Pfeiltaste im Eingabefeld darf die Kamera nicht verschieben. 101 zeitgleiche Einträge auf zwei Seiten ohne Überschneidung lesen. Beim abgelehnten zehnten Sendeversuch bleibt der Entwurf erhalten. Bei fehlgeschlagener Gruppenabfrage verschwinden Plätze und Folgestatus. Die nächste gültige Antwort muss den Platz wieder anzeigen. P65 und den Entwicklungstest A-150 ausführen. In chatQueueFull den ausdrücklichen Versand nach Leerung der Warteschlange prüfen. In chatFocus Grüße einmal bestätigen und in socialCharacter die verspätete Nachricht nach Figurenwechsel abweisen. pollDuringComposition und socialQueue ausführen. Einen Abruf zwischen Takt und Darstellung zustellen. Grüße einmal abschließen. Spätere Erfolge dürfen die erste Ablehnung nicht verdecken.

### P83 Lokale Reisen

JADV-87, A-57. Im Projektstamm in einer grafischen Sitzung `./mvnw -DskipTests package` und `python3 -B scripts/check-accounts.py --travel` ausführen. **Ansicht → Reisen** zunächst außerhalb des Übergangs wählen, dann auf beiden Seiten bei 17,5 / 15. Beim ersten Versuch Ablehnung erwarten, nach jeder bestätigten Ankunft eine frische Ansicht und in beiden Richtungen den ursprünglichen privaten Besitz. Die Probe nutzt ein natives Wegwerffenster und H2. Für den Erhalt der Gruppenplätze und das Ende des Folgens die Reise mit zwei Figuren derselben Gruppe und sichtbarem Gruppenwerkzeug wiederholen. Die persönliche Kenntnis am Ziel vor und nach Wiederanschluss mit P44 und P45 prüfen.

`scripts/check-database --roleplay GroupsTest,ChatTest,TacticsTest,TravelTest,SessionsTest,WizardTest` ausführen. Die kontrollierten Fälle decken gesperrten Zugang, Kampf, Rücknahme nach vorläufiger Belastung und Wiederholung mit demselben Schlüssel ab. Sechs von zehn Einheiten, einen Standort, erhaltene Erkundung und Gruppe, getrennte lokale Sprache, neuen NPC nach 60000 ms und denselben Beleg nach Neustart des Pools prüfen. Unbekannten gespeicherten Standort, Nebenlevel ohne Reisebeleg und bestätigte Ankunft nach Wiederöffnung des Pools prüfen. `SessionsTest.lostJourney` prüft `resync`, wartenden Gegenbesuch, Übernahme, Bereinigung, bestätigte Ankunft, Rückreise und einen früheren Beleg, der die Rückreise erhält.

`./mvnw -pl client -am '-Dtest=AccountSessionTest#pendingGroupDeparture+localJourney' -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Eine Gruppenaktion zurückhalten und das Aufschieben von Austritt und Reise prüfen. Nach bestätigtem Aufenthaltswechsel kann das alte Ausgangsbild weder seine Figur wieder einsetzen noch die Zielbasis ändern. Während der vorgemerkten Reise Bewegung eingeben und ausbleibende Übermittlung prüfen. Im vollständigen Magierablauf während des Übergangs die Magieransicht zu öffnen versuchen und dasselbe Ergebnis prüfen.

### P84 Ziel und Fokus

**JADV-88 · A-143.** P34 wiederholen. W halten und das Fenster wechseln. Bei einem Gegner mit gehaltener Leertaste wiederholen. In groundInput und heldAttack auch unter Last einen Stopp erwarten. Bei staleContext darf kein Angriff ausgelöst werden. In restoreProtection endet ein freundlicher Angriff auch nach Auswahl der eigenen Figur. Mit protectWindup nach einem Laufauftrag und mit compactFocus bei 280 × 120 wiederholen. Texteingabe am Gerät getrennt prüfen. Mit HotkeysTest.protection und conflicts wiederholen. Die ursprüngliche Figur behält die ausdrückliche Wahl nach Neustart. Eine fehlende, ausgetauschte oder unklare Datei darf den Schutz nicht abschalten.

Fokus und Ziehen in der Vorschau mit P22 prüfen. JADV-88, A-58. chatFocus mit synthetischen SDL-Ereignissen ausführen. Die physische Eingabemethode getrennt prüfen. clean verify ausführen. Überlagerte Figuren mit Pfeiltasten, Enter und Maus wählen. Freies Werkzeug bewegen und wiederherstellen, beschädigte Anordnung und Profilwechsel prüfen. Bei laufendem Spiel Text eingeben. Feindliches Ziel im Fokus halten, Sicht unterbrechen und denselben Namen erneut zeigen. Weder alte Kennung noch weitergemeldete Sicht erlauben einen Angriff. Angriffsschutz vor und nach ausdrücklichem Abschalten prüfen.

**Separate Eingabeprobe · A-131.** Für JADV-37, JADV-83, JADV-86 und JADV-88 den [Eingabevergleich](DEVELOPMENT_de.md#prüfen) starten. Für beide Kandidaten `FIELDS_OK`, `INVENTORY_OK`, `UI_OK`, `UI_CLOSED` und Exitcode null verlangen. Auf dem temporären Prüfrechner mit eingeschalteter Systemzwischenablage zusätzlich `SDL_CLIPBOARD_OK` erwarten. Bei Überlappung muss der verschobene Inventartitel den Klick vor dem verdeckten Namensfeld erhalten. Die Spielprüfungen P18, P79, P82 und P84 bleiben eigenständig.

1. Auf einem Testgerät die deutsche Belegung wählen. `python3 ui-probe/check.py --manual Lemur` starten und mit `--manual Nifty` wiederholen (Windows `python`). Nur erfundene Daten verwenden. Die ersten drei Zeilen sind mit Name, Kennwort und Chat beschriftet. Das aktive Feld hat einen hervorgehobenen Rahmen und steht im Fenstertitel. Der Testfont enthält deutsche Buchstaben, Ziffern und gängige Satzzeichen.
2. `äöüß@é` eingeben, für @ AltGr+Q (deutscher Mac Option+L) und für é erst die Akuttaste, dann e verwenden. Mit Strg+A oder Befehl+A alles auswählen und die sichtbare Auswahlfläche prüfen. Die Auswahl mit Strg+X oder Befehl+X ausschneiden. Das leere Feld prüfen und den Text wieder einfügen. Erneut alles auswählen, mit Strg+C oder Befehl+C kopieren und mit Tab zum Kennwort wechseln. `w12` eingeben, letztes Zeichen löschen und zwei Sterne erwarten. Beide Sterne auswählen und Kopieren sowie Ausschneiden versuchen. Beide Sterne und die Kopie des Namens müssen erhalten bleiben. Umschalt+Tab führt zurück zum Namen. `!` eingeben und hinter dem Namen erwarten. Zweimal Tab, mit Strg+V oder Befehl+V die vorher gespeicherte Kopie einfügen und den ursprünglichen Namen prüfen. Nur die Testzwischenablage wird benutzt.
3. Im Chat eine Eingabemethode mit Vorschau für é prüfen. Eine Komposition abbrechen, die nächste bestätigen. Genau eine Einfügung erwarten. w eingeben und Enter drücken. Der Titel muss eine Sendung und null Bewegungsstarts zeigen. Fehlende Kompositionsmöglichkeit separat vermerken.
4. Mit Tab zum Inventar wechseln. Mit Pfeil rechts und Enter Platz 2 bestätigen. Blauen Titel ziehen und mit Escape abbrechen. Einen grünen Platz auf den anderen ziehen, vor dem Loslassen den Fokus wechseln und zurückkehren. Die Bestätigung muss unverändert bleiben. Ohne Unterbrechung von 2 auf 1 ziehen und Platz 1 erwarten. Fenster vergrößern. An den verschobenen Plätzen wiederholen. Ein Klick in die freie Fläche und w müssen jetzt Bewegung auslösen. Fenster schließen und Betriebssystem, Belegung und Ergebnis je Fall festhalten. Keine persönlichen Daten eingeben oder speichern.

### P85 Waffenintervall

JADV-89, A-59. scripts/check-database --roleplay ActionsTest,CraftTest,PerceptionTest,PatrolTest,NavigationTest,GearTest und die Tests des Client-Reaktors ausführen. Nach vier vollen Sprintschritten fehlt ein Punkt. Fliehendes Ziel, Mauer, Höhe, deckungsgleiche Körper, beide Seiten des Kegels, eine ersetzte Folgeaktion und unverändertes Intervall prüfen. Bei Schritt 20 Speicherung unterbrechen und den Wechsel je Datenbank einmal wiederholen. Intakten und defekten Streitkolben, Dolch in der Nebenhand und Ersatzschwert vergleichen. Instanz, 1,5 m Reichweite und Rückfall auf unbewaffnet prüfen. Am Bildschirm `python3 -B scripts/check-accounts.py --weapons` ausführen. Beim Ausholen die Dolchreichweite verlassen. Kein Treffer, 100 Energie und unveränderte Bestände. Wechselphase, zwei zurückgelegte Dolche, angelegten Bogen und genau eine bestätigte Revision prüfen.

### P86 Fähigkeitsquellen

JADV-90, A-60. scripts/check-database --roleplay AbilitiesTest,ActionsTest,PerceptionTest,SessionsTest ausführen. Quelle für Rang vier beim Vorbereiten entziehen, erlernten Rang zwei behalten und gemeinsame Frist über Neustart prüfen. Reserviertes Mana entziehen, Lebensgrenze prüfen und letzten Bruchteil über Speicherung erhalten. Bei 150 maximalen Lebenspunkten nach vier wirksamen Sekunden sechs Punkte regenerieren. Abgeschlossenen Auftrag nach Poolneustart wiederholen. In SkillProbe und SkillPanelTest 110 von 120 Mana prüfen. P93 mit den Klassenvorräten ausführen. Feuerball durch Bewegung abbrechen und die zehn reservierten Mana zurückerhalten. Nach Atemholen 1 beim Magier 162 von 172 und nach der separaten Priesterheilung 123 von 138 erwarten. Im späteren App-Image den Profiltest wiederholen. In SkillPanelTest refreshedDrag und withdrawal ausführen. Nach Aktualisierung der Abklingzeit die ursprüngliche Quelle der Ziehgeste akzeptieren. Nach Entzug der Fähigkeit die Quelle ablehnen.

### P87 Schadensanteile

JADV-91, A-61. DamageTest, ActionsTest, PerceptionTest, AbilitiesTest und PatrolTest ausführen. Die Intervalle 2500, 2083 und 2917 Basispunkte prüfen. Bei 100 Hieb und 20 immunem Feuer bleiben nach 40 Prozent und 20 absolutem Block 40. Nebenhand mit 50, einen kritischen Wurf, eindeutige Quellen und geprüften Überlauf bestätigen. Für die Auslösung im achten Schritt der Kontowelt Zufallsstart 23 verwenden.

### P88 Gleichzeitige Heilung

JADV-92, A-62. SettlementTest mit DamageTest, ActionsTest, AbilitiesTest, PerceptionTest und PatrolTest ausführen. Bei zehn Leben führen zwanzig Schaden mit dreißig Heilung zu zwanzig Leben. Dreißig von hundert zum Beschützer mit Schild für zwanzig umleiten. Trotz Rüstung verliert er zehn. Gegenseitige Verbindungen, Schildverbrauch, Überschuss, Gleichstand, begrenzten Lebensraub, Reflexion, gleichzeitigen Tod und einmalige Rettung prüfen. Zusätzlich prüfen mit SettlementTest.deadProtector. Vor der Umleitung nur lebende Beschützer berücksichtigen.

### P89 Zauberauslösung

JADV-93, A-63. SpellsTest, SettlementTest, DamageTest, ActionsTest, AbilitiesTest, PerceptionTest und PatrolTest ausführen. Bei dreizehn Mana zweimal sechs zahlen. Während der Vorbereitung unterbrechen und Grenze der Schulsperre prüfen. Eine dazwischenstehende Figur, einzelne Flächenfreigaben, eindeutige Kettenziele, Besitzerzuordnung und das Entfernen eines Geistes aus fremder Sicht testen.

### P90 Kampfbeteiligung

JADV-94, A-64. scripts/check-database --roleplay CombatTest,GroupsTest,SettlementTest,PerceptionTest,SpellsTest,SessionsTest und P93 ausführen. Überlappende Beteiligungen getrennt beenden. Im Nachlauf neu einsteigen. Beide Seiten der Schutzzone, neue Verbündete nach Flächenauswahl, Haltung bei Schritt 19 und 20 sowie reservierten Platz über Leitungswechsel prüfen. Bei Vorbereitung reisen und den Status nach 199 und 200 Schritten vergleichen. Mit GroupsTest.retainedLeader und seatStillBound Leitungswechsel, Rückkehr und erneuten Austritt prüfen.

### P91 NPC und Bedrohung

JADV-95, A-65. ThreatTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest, PatrolTest und NavigationTest ausführen. 200 wirksame Heilung auf fünf informierte NPCs teilen und je 20 Bedrohung erwarten. Exakte Grenzen für Nah- und Fernwechsel, erneute und gleichzeitige Provokation, zyklische Warnung, verborgene Quelle, Verfolgungsende und tatsächlichen Gegenangriff bei Schritt 17 prüfen. Zusätzlich prüfen mit PerceptionTest.lastHitAtHome, WarriorTest.dualStrikeAndRespawn. Zurückgekehrte Patrouillen erst nach der Abrechnung heilen, wenn sie noch leben und keinen Gegner haben. Vor der Rückkehr des Schmieds vorübergehende Effekte, Schilde, Bindungen und Zauber entfernen. Einen großen Bedrohungswert genau an der Schwelle und eine Einheit darüber vergleichen.

### P92 Bossversuche

JADV-96, A-66. EncounterTest, CombatTest, PerceptionTest, SpellsTest, SettlementTest und SessionsTest#boss ausführen. Drei Schwellen zugleich überschreiten, nur Aktionen eins und drei bestätigen. In der Frist retten und danach die neuen 300 Schritte ausschöpfen. Beide Seiten gleichzeitig töten. Späte Aufnahme verweigern. Sitzung fortsetzen, Zugang ablaufen lassen und denselben Versuch übernehmen. Veralteten und unberechtigten Abbruch ablehnen. Nach geprüftem Abbruch weiteren Gast einlassen. Zusätzlich prüfen mit EncounterTest.deadlineVictory, PerceptionTest.lastHitAtHome. Drachenbelohnungen und Wiederkehr erst nach bestätigtem Sieg vormerken. Ein fehlendes Ziel startet keinen Versuch beim Schmied.

### P93 Kampfanzeige

**Mitten in einer Bewegung wechseln.** ModelQualityTest.phase ausführen. Beim Profilwechsel denselben Zustand beim Schlag, Block, Flug, Feuer oder angekündigten Biss halten. Knoten, Pose, beidhändigen Griff, Gegenstand, Warnung und bestätigte Zeit vergleichen. Das gewählte Ziel erhält unabhängig von der anderen Figur wieder volle Details.

**Drachenhinweise · A-145.** In P3 die harmlosen Funken mit zwei roten Fangzähnen ohne Feuer beim Angriff vergleichen. DragonTest.overlap prüft die Beschriftung Biss. ProjectionTest.hiddenFire schließt während des Feuers eine Tür und prüft den Entzug der alten Kennung. Bei Rückkehr die neue Kennung und Phasenzeit vergleichen. Die vollständige Kampfanzeige folgt als eigene Übung.

JADV-97, A-67. Nach vollständigem Bau am lokalen Bildschirm `python3 -B scripts/check-accounts.py --combat` ausführen. Mit einem temporären H2-Speicher zwei echte Spielfenster öffnen. P86, Schutz, Bedrohung beim Schmied, Block und Einzelangriff prüfen. Sofort die eigene Figur auswählen. Die alten Details müssen verschwinden. Flug, Landung und Erholung abwarten. Nach Trefferwert filtern. Beim Angreifer ein Ergebnis und beim Beobachter keines erwarten, danach regulär austreten. In PerceptionTest veraltete Kennungen und Bossphase prüfen. Wiederholte Abrufe in BattlePanelTest.personalResults prüfen. Doppelte, absteigende und fehlerhafte Folgenummern in AccountSessionTest.combatValidation prüfen. Im späteren Spielpaket wiederholen. Beim zweiten Feuerball sich selbst wählen und den Schutz wieder einschalten. Reservierung fällt ohne Treffer auf null. In recoveredSkill die Antwort verlieren, den genauen Beleg prüfen und abweichende Auswahl verwerfen.

### P94 Tod und Wiederkehr

JADV-98, A-68. Die Offline-Prüfung aus P64 im App-Image ausführen. Eine Wahl beim Aktualisieren vormerken. Bei Ersatzangebot oder fehlgeschlagener Abfrage einen Hinweis und keine Übermittlung erwarten. Bei gleichem Angebot genau eine Übermittlung erwarten. scripts/check-database --roleplay EncounterTest,SettlementTest,PerceptionTest,PriestTest ausführen. Zwei Kampfangebote gleichzeitig annehmen, Gewinner wiederholen und nach zweitem Tod ablehnen. Pool freigeben, anmelden und halbes Leben, Ort und zweimaligen Verschleiß prüfen. Verzögerten Giftsieg, gleichzeitige Heilung, Frist und Schwäche bestätigen. PriestTest.departedDuringRecovery. Nach verspäteter Bestätigung bleibt eine ausgeschiedene Figur außerhalb des Ortsindex. Der Gruppenrückruf ist verbraucht. SettlementTest.choices schließt nach zehn Sekunden den Startpunkt aus, solange nur die Kampfuhr noch läuft. In AccountSessionTest.revivalChoice vor der nächsten Antwort auswählen. Das Ersatzangebot bleibt unberührt. Mit derselben UUID wiederholen und genau einen versandten Auftrag erwarten.

### P95 Beiträge und Beuterecht

JADV-99, A-69. scripts/check-database --roleplay PerceptionTest,GroupsTest,EncounterTest,SettlementTest ausführen. Schritt 19 und 20, toten Heiler, wiederholte Mitgliedschaft, Ausschluss, Zuschauer, Flucht und ausdrücklichen Weltboss prüfen. Nach Rücksetzung des vorigen Angriffs den Drachen besiegen. Beleg des alten Versuchs ablehnen. Einen von fünf Beteiligten vor der Buchung löschen. Gefallene und getrennte Figuren behalten. 101 Kupfer für vier Empfänger buchen und nach Neustart ohne zweite Auszahlung wiederholen. Zwei Transaktionen zum selben Sieg gleichzeitig starten. Beide Belege vergleichen und Guthaben nach Neustart prüfen. Zusätzlich `./mvnw -pl world -am -Dtest=ContributionTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Je Klasse einen feindlichen Beitrag pro wirksamer Provokation und eine Meldung nach vorheriger Heilung erwarten.

### P96 Persönlicher Aufstieg

JADV-100, A-70. scripts/check-database --roleplay AbilitiesTest,AttributesTest ausführen. Für fünf Figuren je 36 von 100 bestätigen. 49 Stufen überschreiten, 12750 ergänzen, alte Ursachen wiederholen und abweichenden Betrag ablehnen. Zwei Punkte und 2750 Rest erwarten. Grenze anheben und 2250 hinzufügen. Stufe 51, zwei Punkte und null Rest prüfen.

### P97 Qualität und Verzicht

JADV-101, A-71. LootTest, CraftTest und GearTest ausführen. Für sechs Berechtigte mit fünf Goldfiltern und einem Silberfilter 1040 Goldanteile bestätigen. Nur die letzte Figur erhält 9900 Silberanteile. Alle dreißig Kombinationen, knappes Budget, unzulässige Optionen und Zufallsfolge prüfen.

### P98 Sieg und Abholung

JADV-102, A-72. P64 ausführen. Bei verbleibenden Ansprüchen muss eine Hintergrundabfrage den Hinweis erhalten und eine erfolgreiche Abholung ohne Fortsetzung ihn löschen. Eine leere Liste löscht ihn immer. Bei 102 Ansprüchen den letzten per UUID in Großbuchstaben abholen, dann einmal alle abholen. 91 verbleibende Ansprüche und einen Hinweis auf weitere Beute erwarten. scripts/check-database --roleplay LootTest,PerceptionTest,SettlementTest und die Kontoprüfung im App-Image ausführen. Eigene Testprozesse vor und nach dem Commit beenden. Nach Wiederöffnung beider Datenbanken Entscheidung erneut abfragen. 101 auf vier verteilen, eine Figur abwesend und eine tot. Vierzig belegte Plätze, fremde Übernahme, Wiederholung, Ablauf, privaten Filter und beide Chatmeldungen prüfen. Fällt ein Beteiligter in der Gruppenprobe im App-Image, die Ansprüche erhalten, die Rückkehr zum Levelstart annehmen und vor der Abholung die Schwäche prüfen. Zusätzlich P80 ausführen. SessionsTest.deliverAgain verliert eine erfolgreiche Commit-Antwort und scheitert beim ersten Hinweis. Eine Zahlung, eine abgeschlossene Zustellung und eine leere Warteschlange erwarten. In AccountSessionTest.rewardReceipt die Abholantwort verlieren. Nach Wiederverbindung einen reinen Abruf mit gleichem Auftrag und gleicher Auswahl erwarten. RewardsProbe prüft neu geöffnete Datenhaltung, fremde Figur, geänderte Auswahl und unveränderte Bestandsrevision bei Wiederholung. Nach vollständigem lokalem Bau `python3 -B scripts/check-accounts.py --rewards` ausführen. Zwei Fenster betreten ein temporäres H2-Szenario mit gespeichertem Tod und persönlicher Belohnung. Der zurückgekehrte Empfänger holt die Beute einmal ab. Der Beobachter erhält keinen Anspruch. Es entstehen keine echten Spielstände.

### P99 Klassenwahl und Wachstum

P27 prüft alle fünf Klassen bei der Anlage. Die lokale Klassenprüfung unten erfasst Ausbildung und Fortschritt. Den Weg im Spielpaket wiederholen.

JADV-103, A-73, A-153. scripts/check-database --roleplay GearTest,SessionsTest und Kontoprüfung im App-Image ausführen. Fünf Klassen erstellen, Vorräte und vier Aufstiege vergleichen. Nach Reservierung der Gaben abbrechen und zweimal wiederholen. Besitzer, Kennung, Namen und Stück vergleichen. Mit ausgebildeter Testfigur auf Stufe zehn Kampfsperre, Wechsel, Rückkehr und doppelte Verteilung prüfen. Fehlende und unbekannte Klasse ablehnen. Magier abweisen und getrennt davon die Ausbildung unterbrechen. Die spätere Wahl des Paladins muss gelingen. Für das jME-Klassenwerkzeug nach vollständigem lokalem Bau `python3 -B scripts/check-accounts.py --career` ausführen. Fünf persönliche Fähigkeitslisten und Vorräte vergleichen. Beim Magier auf Stufe 15 einen Attributspunkt vergeben und beim Wiedereintritt bestätigten Rest prüfen. Magier darf den Editor nicht aktivieren. In AccountSessionTest.careerGrantRefresh eine fehlgeschlagene Vorschau und eine Fähigkeit aus der alten Antwort ablehnen.

### P100 Krieger im Kampf

**Weitere Prüfungen im App-Image offen.** JADV-104, A-74. WarriorTest mit Kampf und Abrechnung ausführen. Jeden Meilenstein direkt davor und auf der Grenze vergleichen. 11 von 22 für 50 von 100 zahlen. Frühes Heben, Haltungswechsel, doppelte Aktionen, ungültige Referenz, Trefferschwall über die Sekundengrenze und Drachenangriff bei beiden Schutzarten prüfen. Zusätzlich prüfen mit WarriorTest.dualStrikeAndRespawn. Doppelschlag erfordert zwei unterschiedliche einsatzfähige Waffen, eine je Hand. WarriorTest.dualStrikeAndRespawn prüft zuerst den Schwertbereich 18–26 und dann den Dolchbereich 6–10. Abfangen bei zwölf Metern aktivieren, dann auf zehn Meter herangehen. Nur den umgeleiteten Treffer prüfen und Nebenhandschaden getrennt messen. In CareerCheck mit der Startwaffe des Kriegers für Schwerer Schlag 15 Ausdauer ausgeben.

### P101 Schulen des Magiers

**Weitere Prüfungen im App-Image offen.** JADV-105, A-75. MageTest und SpellsTest ausführen. 17 bezahlte Feuerbälle ohne Regeneration, abgelehnten Folgeversuch, Frost bei Feuersperre, weiterlaufendes Brennen, Kanalrückgabe, Wand, festes Feld, Barriere und einen Geist beim Richtungswechsel prüfen. In zwei getrennten Profilen während der Vorbereitung bewegen. In CareerCheck Feuerball ohne zulässiges Ziel ablehnen. Nach der Arkanistenprüfung Richtung wechseln und nach Wiedereintritt Arkane Welle prüfen.

### P102 Priester und Rückruf

**Weitere Prüfungen im App-Image offen.** JADV-106, A-76. Sechs Schritte für 48, Erneuerung durch zwei Priester, Überheilung, ungenutzten Schutz, Reinigung ohne Verlust eines positiven Effekts, gleichzeitigen Rückruf, Ablehnung, Abbruch vor Speicherung und Zurücksetzen bei gesperrtem Boss prüfen. Zusätzlich prüfen mit PriestTest.lostAcknowledgement, PerceptionTest.fixedCircle. Jeden Heilkreisimpuls vom festen Mittelpunkt aus prüfen und die aktuelle Gruppe berücksichtigen. Bei unklarer Bestätigung vor dem nächsten Rückruf die gespeicherte Angebotskennung prüfen. In PriestTest.openRecall im offenen Kampf den Heiler mit einem Zuschauer vergleichen. In CareerCheck 15 Mana für die Priesterheilung bestätigen.

### P103 Schurke und Munition

**Weitere Prüfungen im App-Image offen.** JADV-107, A-77. RogueTest und RolePlayTest mit beiden Datenbankprofilen ausführen. Zwei Wachen, Überlappung, Wechsel bei fünf Punkten, verhinderte Auslösung, letzten Pfeil, eine Ladung je Kontakt und Neustart prüfen. Im Spiel einen verfrühten Abschluss ablehnen. Zusätzlich prüfen mit RogueTest.unlearnMark. Bei Pfadwechsel oder beim Absinken von Stufe 15 auf 14 Waldläufermarke und zugehöriges Ziel löschen. In CareerCheck Abschluss ohne Kombopunkte ablehnen und Munition des angelegten Bogens von 40 auf 39 senken.

### P104 Paladin und Auren

**Weitere Prüfungen im App-Image offen.** JADV-108, A-78. PaladinTest und SettlementTest ausführen. 15 und 15,01 Meter, zwei Quellen, 32 Heilung, 27 und 28 Leben, Immunität und alle drei Richtungen vergleichen. Im Spiel Handauflegen nach Anbindung auslösen. Beim Verlust von Stufe 15 oder Pfadwechsel das Ende von Lichtbrücke und Schutzgelöbnis prüfen. Nach Ablauf der Weihe oder Tod des Wirkenden die Löschung der Bodenposition prüfen. In CareerCheck die Paladinaura an- und ausschalten und den persönlichen Vorratsabruf prüfen.

### P105 Klassenvergleich

JADV-109, A-79. BalanceTest zweimal ausführen. 320 BAL-Zeilen auf Stufe 1, 10, 25 und 50 mit Ausrüstung, Heilerausfall, Reichweite und Bogen vergleichen. Eine Übernahme vor Absorption und drei Ziele im Kegel bestätigen. Auf Stufe 50 die Mediane für Kriegerschaden mit Ausrüstung, Schurkenschaden mit Bogen, Restleben bei Heilerausfall und umgeleiteten Schaden auf Distanz prüfen. Fünf zusätzliche Kostenspalten prüfen und gleichzeitige Ausgaben und Zugänge mit AbilitiesTest.physicalPools vergleichen.

### P106 Preise und Geldbörse

JADV-110, A-80. Mit PostgreSQL-Werkzeugen scripts/check-database --economy PricesTest,ConditionsTest ausführen. 123456 als 12, 34, 56 prüfen, 52 Prozent bei 40 von 100, Teilungsinvarianz, Kategoriekonflikt und Erhalt des long-Maximums nach Neustart.

### P107 Warenkorb beim Händler

JADV-111, A-81. Nach Paketbau scripts/check-database --economy starten. Zwei Schalter um ein Schwert konkurrieren lassen, Rabatt ändern, persönliches Limit ausschöpfen, neu starten und vor sowie bei Nachschub prüfen. Volles Inventar und fehlendes Erz testen. Beide App-Profile müssen ihr eigenes Brot einmal bestätigen. In MarketProbe.run den Beleg vor und nach Bestätigung lesen. Zuerst absent, danach die ursprüngliche Buchung erwarten. Für den Paketnachweis mit gepackten Clients wiederholen. Am Desktop `python3 -B scripts/check-accounts.py --trade` ausführen. Unbezahlbare Vorschau ablehnen, dann je Besucher genau ein kostenloses persönliches Brot. Neue Preise, Verbindungsausfall und nur lesende Klärung mit recoveredCart und TradeFormTest.changedQuote prüfen. In AccountSessionTest.freshTradeReceipt nach Warenkorbbestätigung und erster Tauschunterschrift die Wiederanschlussfrist ablaufen lassen. An derselben Adresse erneut anmelden und mit der ursprünglichen Figur eintreten. Ausdrückliche Belegabfragen mit ursprünglicher Kennung und beim Tausch mit ursprünglicher Revision verlangen. Mit je einem anderen Konto, Server oder einer anderen Figur wiederholen und beide Abfragen abweisen.

### P108 Persönlicher Rückkauf

JADV-112, A-82. scripts/check-database --economy ausführen. Nach Neustart benanntes verzaubertes Schwert und persönlichen Pfeilrest eine Millisekunde vor Ablauf zurückkaufen. Den Dolch genau bei Ablauf ablehnen. Andere Figur, falschen Schalter, Wiederholung und zwei gemeinsame sowie drei persönliche Pfeile prüfen. 51 neue Ansprüche versuchen und den bisherigen Bestand prüfen. Dieselbe Desktopprüfung verkauft das lose Schwert, zeigt die UTC-Frist, kauft das Originalstück zurück und gleicht das anfängliche Guthaben ab.

### P109 Direkter Spielertausch

JADV-113, A-83. P12, scripts/check-database --economy PricesTest,PackingTest starten. Bei zwei vollen Inventaren tauschen. Nach Zustimmung ändern, alte Signatur wiederholen und Guthaben prüfen. Reservierung abbrechen, weitere ablaufen lassen und halben Stapel verschenken. Schwertübergabe aus zwei App-Profilen bestätigen. Eigenen reservierten Stapel vergeblich teilen. Nach einem fehlgeschlagenen Transfer die Revision erneut prüfen. Für den Paketnachweis mit gepackten Clients wiederholen. exchangeRevision und TradeFormTest.keyboard mit älterer Zustimmung und fremder Belegkennung prüfen. Luna bestätigt allein Revision zwei. Falk ändert das Angebot. In Revision drei fehlt die alte Zustimmung. Austreten, zurückkehren und dasselbe Schwert in einer neuen Vereinbarung mit zwei Zustimmungen übergeben. exchangeFirstSigner, exchangeAfterImmediateResume und expiredBuyback prüfen Belegidentität, unmittelbaren Wiederanschluss und Frist. Besitz in beiden Fenstern bestätigen.

### P110 Ausbildung und Sammeln

JADV-114, A-84. scripts/check-database --economy ausführen. Gleiches Rezept zweimal lehren. Zwei ausgebildete Bergleute antreten lassen. Ein Erz, ein Werkzeugpunkt, zwei Zehntel beim Gewinner, erhaltene zweite Anleitung und keinen weiteren Fortschritt nach erneutem Öffnen prüfen. Start nach Abschluss wiederholen. Kein neuer Auftrag darf entstehen, anderes Material muss scheitern. Während einer Aufgabe einen anderen Schlüssel oder Ort versuchen, dann die ursprüngliche Aufgabe beenden.

Im nativen Werkstattlauf den ersten Sammelauftrag abbrechen und denselben Rohstoff mit einem neuen Auftrag gewinnen. Die Figur erneut eintreten lassen und dasselbe gelernte Rezept und das bestätigte Sammelergebnis in ihrer eigenen Liste prüfen.

### P111 Arbeit an der Schmiede

JADV-115, A-85. scripts/check-database --economy ausführen. Zwei weiße Schwerter aus sechs Erz und drei Holz mit zwei Werkzeugpunkten prüfen. Zweiten Beleg bei dritter Vorbereitung wiederholen, abbrechen, getrennt verzaubern und grün herstellen. Bei verlorener Abschlussantwort den Beleg derselben Einheit abrufen und das Restmaterial vergleichen. Die Werkstattprüfung aus P72 für den nativen Abbruch verwenden. In AccountSessionTest.workshopReceipt eine Abbruchablehnung und danach eine unpassende Antwort einspeisen. Erst einen laufenden Timer erwarten, dann einen gestoppten Timer mit Belegabfrage. Reservierung bei verfrühter oder fremder Anfrage behalten. Inventar ändern und den ursprünglichen Auftrag abschließen, um Material freizugeben. WorkshopProbe.read muss Reservierungen bei fremdem Schlüssel oder älterer Einheit behalten und bei passendem Abbruch freigeben. EconomyTest.paidWork unterbricht beide H2-Commitantworten. Bezahlte Belege lesen, sofort die nächste Arbeit beginnen und deren Fortbestand bei alter Abfrage prüfen.

AccountSessionTest.workshopReceipt weist eine falsche Einheit ab und behält nach unpassender Antwort den ursprünglichen Auftrag zur reinen Belegprüfung. Im nativen Werkstattlauf zeigt ein Auftrag ohne genug Material eine Ablehnung.

### P112 Durchgängigkeit beim Besitzerwechsel

JADV-116, A-86. scripts/check-database --economy ausführen. Konditionen zwischen Zusagen ändern, vergünstigtes Material nach erneuter Bestätigung kaufen, zwei Verkäufe gleichzeitig versuchen und Original nach Rückkauf prüfen. Ein Erz nach Verwertung und Wiederholung auf beiden Profilen kontrollieren.

### P113 Gerichteter Dienstzugang

JADV-117, A-87. scripts/check-database --economy ausführen. Beide Seiten jeder Grenze prüfen. Bei 490 beitreten, 20 erhalten, austreten und +2, +3 und +2 erwarten. Anlass wiederholen, unvereinbare Mitgliedschaft ablehnen, Angebot wechseln und Datenbank neu öffnen.

### P114 Persönliche Questchronik

JADV-118, A-88. scripts/check-database --stories ausführen. Gleichzeitig zweimal annehmen, zweite Version freigeben, neu öffnen und mit zwei Figuren eines Kontos verschiedene Ausgänge wählen. Alte Antworten und Schleifen abweisen. Wiederholung aufgeben und ersten Erfolg prüfen.

### P115 Gespräche mit dem Bauern

JADV-119, A-89. `scripts/check-database --stories` und P80 ausführen. Zwei verschiedene Antworten bestätigen, eine Vorschau entwerten, einen früheren Beleg lesen und die Zugehörigkeit wechseln. `SessionsTest.changedOffer` muss bei unveränderter Beschriftung die alte Definition ablehnen, die neue Vorschau zulassen und das erfolgreiche Ergebnis erneut liefern. Nach einem Bau mit Testklassen in einer grafischen Sitzung `python3 -B scripts/check-accounts.py --story` ausführen. Getrennte Annahme unter **Ansicht → Gespräch**, geteilten Hinweis und unterschiedliche Zweige in zwei Fenstern prüfen. `./mvnw -pl client -am '-Dtest=AccountSessionTest#storyContact+journalRevision+journalCharacterChange' -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Verspätete Vorschau abbrechen, während eines Angebots zwischen zwei Spielbildern weg- und zurückkehren und eine fremde Belegkennung ohne erneute Zustimmung abweisen.

### P116 Gemeinsame Entdeckungen

JADV-120, A-90. scripts/check-database --stories ausführen. Hinweis in zwölf Metern teilen, Empfänger trennen und nach Neustart wiederholen. Helfer nach Schritt zwanzig und drei Eskortausgänge prüfen.

### P117 Tägliche Lieferungen

JADV-121, A-91. scripts/check-database --stories ausführen. Zwei Eicheln abgeben, wiederholen und die dritte um 23:59:59 UTC übergeben. Nach Mitternacht wiederholen. Zweite Lieferung genau um Mitternacht versuchen, Plätze füllen, Beute ablehnen und zwei Löhne gleichzeitig wählen. Drei Eicheln einlagern. Sammeln und Abgabe ablehnen. Altbestand ergänzen, abschließen und das Ende des Questschutzes der drei eingelagerten Stücke prüfen. Nur den Questschutz entfernen. Eine persönliche Sperre muss erhalten bleiben.

### P118 Örtliche Wiedergutmachung

JADV-122, A-92. scripts/check-database --stories ausführen. Erkannten Angriff mit zwei Zeugen wiederholen, unerkannte Tat ablehnen, einen Vorfall durch Tagesabschluss ausgleichen und bei einem zweiten Zahlung und Fristablauf gleichzeitig prüfen. In ContributionTest.witnessedChallenge und witnessedFatalHit eine einzelne Meldung bei Provokation mit Folgeschaden und eine Meldung des Bauern beim tödlichen Ersttreffer prüfen. In ContributionTest.appearanceOnly annähern, bis ein Zeuge den Täter erkennt. In SessionsTest.deletedOffender die Speicherung unterbrechen, die Figur löschen und die nächste Meldung prüfen.

### P119 Persönliches Questbuch

JADV-123, A-93. `scripts/check-database --stories` ausführen. Zwei Besucher gruppieren, einen Hinweis teilen und unterschiedliche Ausgänge wählen. Beide Journale auf zulässige Felder prüfen, einschließlich des fehlenden fremden Fahndungseintrags. Bei mehr als 20 geschlossenen Kapiteln **Nächste Seite** und **Vorherige Seite** nutzen. Kennungen geschlossener Kapitel unterscheiden sich, laufende Ziele bleiben sichtbar und die Tagesberechtigung bleibt gleich. In der nativen Probe `--story` Kapitelwahl, Tages-Teilabgabe, eine Belohnung und Wiedereintritt prüfen. Mit `journalRevision` eine ältere Abgaberevision abweisen, Anheftungen bei Rückkehr leeren und den Originalbeleg ohne erneute Abgabe lesen.

### P120 Erlernen einer Spezialisierung

**Weitere Prüfungen im App-Image offen.** JADV-124, A-94, A-153. scripts/check-database --stories ausführen. Verfrühten Eintritt, alle fünfzehn Einzelprüfungen und einen gefallenen Partner prüfen. Wechseln und Satz anlegen. Besitz, Erfahrung und Punkte vergleichen. Klassenprüfungen bis Stufe fünfzig wiederholen. Zuerst zweimal Unterbrechen versuchen. Erst Abwarten gefolgt von Unterbrechen besteht die Arkanistenübung. In der jME-Prüfung Arkanist durch Abwarten gefolgt von Unterbrechen lernen. Bis zur ausdrücklichen Aktivierung muss Grundklasse erhalten bleiben. Beim Wiedereintritt Arkane Welle auf Taste 5 legen. Nach Rückkehr zur Grundklasse genau diese Belegung sperren. In AccountSessionTest.careerPractice alten Schritt und Antwort nach Sichtverlust ablehnen.

### P121 Definitionen bearbeiten

**Spielprüfung offen.** JADV-125, A-95. StudioTest und WizardTest ausführen. Gegenstand und abgeleiteten NPC anlegen. Fehlerhafte Werte, fehlende Implementierung, inaktiven Modus und Rechteentzug prüfen.

Öffne **Inhalte → Katalog** und wähle **Definition prüfen**. Folge **Basis** und **Bezug** und prüfe den wirksamen Wert sowie die Verwendungen. Nimm eine geprüfte Änderung zurück und wiederhole sie. Auf macOS arm64 prüft `scripts/check-accounts.py --wizard-window` außerdem Katalogeingabe und Verwerfen im nativen Magierfenster mit einem kurzlebigen H2-Profil.

### P122 Verbundene Regelformulare

**Spielprüfung offen.** JADV-126, A-96. StudioTest ausführen. Magierwaffe entfernen, korrigieren und alle Klassen und Stufen prüfen. Ungültiges Ziel, unmögliche Schwelle, unvollständige Chancen und gewinnbringendes Rezept versuchen.

Scrolle in **Verbundregeln** zu den zunächst verdeckten Feldern. Prüfe das Formular vollständig und kontrolliere, ob eine Ablehnung den letzten geprüften Entwurf erhält.

### P123 Isolierte Vorschau und Austausch

**Spielprüfung offen.** JADV-127, A-97. StudioTest ausführen. Zwei Importe bei gleicher Uhrzeit und gleichem Zufallsstart wiederholen. Unbekannte Herkunft, Kontofelder, ausführbare Zusätze und angehängte Daten abweisen. Lokale Datei vor Übernahme vergleichen. Im Desktoptest aus P82 zwei Vergleiche direkt nacheinander starten. Nur einer sendet Blöcke. Nach dem Schließen löst eine verspätete Antwort keinen Versand mehr aus. Nach einem erfolgreichen Vergleich das lokale Paket entfernen und erneut vergleichen. Die Übernahme muss bis zum nächsten erfolgreichen Vergleich gesperrt bleiben.

Vergleiche unter **Vorschau / Datei** die Datei `jme/spielinhalt.json`. Wiederhole die Vorschau mit 4000 UTC-Millisekunden und Seed 19. Vergleiche eine andere Basis und prüfe, ob **Als Entwurf übernehmen** gesperrt bleibt. StudioWorkbenchTest prüft Vergleich und Datei ohne Fenster.

### P124 Gemeinsame Aktivierung und Rücknahme

**Spielprüfung offen.** JADV-128, A-98. scripts/check-database --stories StudioTest,WizardTest,EditorTest,PricesTest ausführen. Zwei Autoren zusammenführen, Konflikt und Rechteentzug abweisen, dann 0 als 3 wiederherstellen. Besetzte Brücke separat prüfen.

Prüfe, ob **Aktivieren** eine eigene Bestätigung mit Basis verlangt und **Revision als Entwurf laden** die aktive Revision zunächst unverändert lässt. Entziehe die Freigabe bei offenem Entwurf und prüfe die neue Sitzung nach Wiederfreigabe.

### P125 Das Abenteuer auf der Drachenwiese

JADV-129, A-99. scripts/check-database --stories PerceptionTest,SessionsTest#boss,EncounterTest ausführen. Beide Wege abschließen, sammeln und schmieden, Sieg prüfen, denselben Beleg wiederholen und nach Seitenwechsel zurückkehren. Beide Orte einzeln prüfen. Nur der Schmied nimmt den Brief an. Nur der Bauer bietet Hilfe an. In der Ferne scheitern beide Aktionen.

In AdventureProbe prüfen, dass ein früher Sieg die zweite Figur in der Schmiedephase lässt. Mit ihr schmieden, erneut siegen, die Heimkehr abrechnen und eine erneute Annahme für beide Figuren abweisen.

Nutze mit ausgewähltem lokalem Temurin-JDK `python3 -B scripts/check-accounts.py --adventure` für eine reguläre Figur im nativen Spiel. Beginne ohne abgeschlossenen Auftrag oder gesammeltes Material. Hole den angebotenen Brief ab, übergib ihn dem Schmied, schließe den Dorfauftrag ab, sammle das Material und bestätige ein Kurzschwert. Verfolge das Drachenziel im tatsächlichen Kampf. Kehre nach dem Ende des Kampfzustands zum Bauern zurück und prüfe den Beleg über 125 Kupfer. Wechsle die Fraktion, melde die Heimkehr und prüfe den Beleg über 30 Kupfer. Kontrolliere nach erneuter Anmeldung beide abgeschlossenen Kapitel. Der vorhandene Lauf `--story` prüft weiterhin die persönlichen Entscheidungen in zwei Fenstern.

### P126 Nachvollziehbare Gegenbuchungen

JADV-130, A-100. scripts/check-database --stories AccountWebTest,ChatTest,GroupsTest ausführen. Magierzugriff, Fristablauf und geänderte Revision bei gleichem Guthaben abweisen. Einmal bestätigen, bereinigen und wiederholen. Vor zweiter Bestätigung ein Stück abholen.

### P127 Kontrollierter Stopp und Wiederanlauf

JADV-131, A-101. scripts/check-database --stories AccountWebTest, scripts/check-database --roleplay AbilitiesTest, python3 -B scripts/check-accounts.py --recovery und scripts/check-database --recovery ausführen. Aktivierungsfehler, Transaktionsgrenzen, kontrollierten Stopp und genau eine Neubildung nach Ablauf prüfen. Unbekannte Phase, symbolischen H2-Dateilink, fremden PostgreSQL-Cluster und vorhandenes Schema pgdata vor Schreibzugriffen abweisen.

Die beiden Felder (300,15) und (400,15) einzeln prüfen. Nach erzwungenem Ende sind beide unbekannt, nach kontrolliertem Stopp und Wiederherstellung beide bekannt. In RewardsCrash vor dem Commit keinen Anspruch erwarten. Nach dem Commit gespeicherte Kennungen, Inhalte und Fristen mit dem wiederholten Beleg vergleichen und beide Stücke abholen.

### P128 Lastmessung im Rollenspiel

**Kurze Funktionsprüfung der Grafikreferenz · A-158.** Im Projektstamm `./mvnw -B -ntp -pl client -am -Dtest=GraphicsReferenceTest -Dsurefire.failIfNoSpecifiedTests=false test` und `python3 -B scripts/test-presentation-review.py` ausführen. Der Java-Test springt auf ausgewählte Quellzustände und prüft die drei Figurenzahlen, Waffenwechsel, Flug, Feuer, Landung, Kamerafahrt und die getrennten Gruppierungs- und Sichtfälle. Der Python-Test prüft FPS, p95, fehlende Präsentationsdaten, Verdeckung, Fokusverlust und genau 33,3 ms. Mit `python3 -B scripts/presentation_review.py docs/examples/presentation-synthetic.csv` beträgt die Anzahl genau an der Grenze eins, ebenso die Anzahl darüber. Der Bericht ist synthetisch und für einen Hardwarevergleich ausgeschlossen.

**Kurze Funktionsprüfung der Grafikautomatik · A-157.** Im Projektstamm `./mvnw -B -ntp -pl client,server -am -Dtest=AdaptiveGraphicsTest,GpuFramesTest -Dsurefire.failIfNoSpecifiedTests=false package` ausführen. Die künstlichen Zeiten prüfen einen Einzelruckler, zwei langsame Sekunden, drei Sekunden Beobachtung, zehn Sekunden Reserve und ausgeschlossene Phasen. CPU und GPU senken nur die zugehörige Stufe. Ohne Beleg ändert sich keine Stufe. Danach `scripts/check-graphics` am lokalen Bildschirm ausführen. Zwei vorübergehende Starts prüfen Vorgaben, Schalter, Diagnosereiter, UI-Maßstab und Wiederherstellung per Profil. Der kurze Lauf prüft die Bedienelemente. Die Vordergrundmessung braucht eine gesonderte Freigabe.

**Kurze Funktionsprüfung der Geometrie · A-152.** `./mvnw -B -ntp -pl client -am -Dtest=ModelQualityTest -Dsurefire.failIfNoSpecifiedTests=false package` ausführen. Danach am lokalen Bildschirm `scripts/check-model-quality` starten. Je sechs Bilder und `DETAIL_OK` für Hardware- und erzwungenes Software-Skinning erwarten. `shader=true/true` für Hardware und `shader=false/false` für Software prüfen. Silhouetten bleiben bei üblicher Anzeigegröße sichtbar. Die Rückkehr zur vollen Geometrie stellt dasselbe Bild her. ModelQualityTest.cameraFlight fährt mit einem Bildpuffer von 2600 × 1940 in allen Profilen dieselbe Strecke von 150 % auf 50 % und zurück. Die Wechsel beider Körper folgen der erwarteten Reihenfolge. Kurze Umkehrungen innerhalb der Bänder wechseln das Mesh nicht. ModelQualityTest.thresholds prüft die exakten Pixelgrenzen getrennt. Die Vordergrundmessung folgt dem gesondert freizugebenden Ablauf.

Bei `--exercise` müssen die Gäste 6 und 7 bei jeder Unterbrechung für den Partner als getrennt erscheinen und beide Koordinaten verlieren. Nach Rückkehr müssen beide Koordinaten und die Belege wieder da sein. `partyVisibility` zählt die Wechsel. Für jede Überlastwelle die Zeitpunkte der vier Ablehnungen, `capacity` am Eingang, Warteschlangenspitze und Fortschritt vor und nach der Welle vergleichen. `wave` muss eine erst nach der letzten Ablehnung versandte und bestätigte Bewegung zeigen. Die erneute Aufnahme erfolgt nur am Ende. `--allocations` prüft die gesonderte Zuordnung der Zuweisungen aus dem Entwicklungshandbuch.

Für den Ausgangsvergleich ohne Zusatzoptionen zweimal pro Datenbank starten. `--combat` für den zusätzlichen Nahkampf ergänzen. Für 30 Sekunden und fünf Minuten alle vier Profile aus der Betriebsanleitung einmal gleichzeitig und einmal mit `--stagger` starten. Pro Aufbau das vollständige Soll ausweisen. Stille Verbindungen benötigen nachweisbare Sichtprüfungen. Bei `move` auch `visibleInputs` vergleichen. Nach fünf Sekunden Aufwärmung eine Stunde je Speichervariante im Einzelbetrieb und eine Stunde verteilt prüfen. Acht Stunden im anspruchsvollsten geprüften Aufbau getrennt bewerten. Alle 60 Sekunden wechselt Gast 8 die Karte, alle 300 Sekunden verbindet sich Gast 5 neu. Je halbe Stunde einen weiteren Kauf und zwei identische Belege nach Wiederverbindung erwarten. Bei Überlast müssen alle vier zusätzlichen Eintritte abgewiesen werden. Kein zweiter Eigentümer nach der Erholung.

Je Level `duration` für alle Abschlüsse einschließlich Anzahl über 50 ms und Maximum auswerten. Zu `pulse` gehören Heap und kumulierte JVM-Zuweisungen in Byte sowie offene Aufträge. `gc` umfasst die ganze JVM-Laufzeit. `window` nennt die Zahl der Stichproben ohne Fokus, mit minimiertem oder verborgenem Fenster sowie unter 60 FPS. Ein angezeigtes Fenster kann verdeckt sein. Bei hohen Datenraten je Verbindung die Anteile unter `view` vergleichen. Bei 85 Prozent Heapbelegung unter gleicher Last wiederholen und das Wachstum nach den GC-Pausen prüfen. Keine abgebrochenen Läufe hochrechnen.

LoadCheckTest.reasons und pollResult ausführen. Für 250 ms Pause fünf verpasste Termine erwarten und ein Fehlerpaket mit Bild nicht als Erfolg zählen. Die [Betriebsproben](OPERATIONS_de.md#referenzspiel-und-prüfungen) mit gleicher Spielerzahl und Dauer vergleichen. Je Gast einschließlich Guest0 eine Ansichtszeile, bei Guest5 einen neuen Vollstand und `avoided = reference - candidates` prüfen. Jedes simulierte Gerät muss das passende Soll, zwei Latenzverteilungen und null unerwartete Fehler melden.

**Serverabnahme nach JADV-65 und JADV-132, A-102.** Je Datenbank 10 und 50 Spieler auf einem Server getrennt gegen alle Zeitgrenzen aus JADV-132 prüfen. Pro Treiber die Antwortzeiten der Aktionen ab Solltermin und Versand, Stichprobenzahl und verpasste Termine ausweisen. Lokale Beobachtungen getrennt halten. Im Belastungstest mit 100 Spielern dienen die Zeiten nur der Diagnose. In allen drei Stufen führen unerwartete Abbrüche, unbegrenzter Rückstau, fehlende Erholung, unzulässige Sicht oder verlorene oder doppelt ausgeführte bestätigte Aktionen zum Fehlschlag. Geplante Trennungen und eindeutige Ablehnungen bei voller Belegung gesondert zählen. Die Untersuchungsgrenzen für Verkehr und Heap gelten in jeder Stufe. Verbundergebnisse getrennt halten.

**JADV-51 · gesonderte Freigabe erforderlich.** Feste ausgewogene Einstellungen mit Automatik auf derselben Hardware bei 1920 × 1080 und mindestens 60 Hz vergleichen. Tatsächliche Präsentationsintervalle, Szene, GPU, Treiber, Fokus und Frequenz erfassen. Bei 10 und 50 sichtbaren Figuren sind 60 FPS im Mittel und höchstens 1 % Intervalle über 33,3 ms erwünscht. 100 dienen der Diagnose. Abweichungen berichten und vermeidbare Arbeit einfach beseitigen. Ein Zahlenwert allein sperrt die Abnahme nicht. Fokusverlust macht den Lauf ungültig.

Für einen freigegebenen Vergleich die [Gerätevorlage](examples/presentation-device-template.json) und das Verfahren [vorhandene Präsentationsdaten auswerten](OPERATIONS_de.md#vorhandene-präsentationsdaten-auswerten) verwenden. Die Vorlage enthält keine gemessenen Gerätedaten. Aufnahmen mit der Quelle render-callback, fehlenden Zeitstempeln oder unbekannter Verdeckung bleiben außerhalb der Vergleichsreihe.

Langsames Lesen und Poolerschöpfung in DatabaseIT und parallele Anmeldung mit --logins prüfen. Zusätzlich SessionsTest.gate ausführen. Eine Antwort an der Ausgabe festhalten und vor Freigabe den unabhängigen Fortschritt der Simulation verlangen. Mit LoadCheckTest.cadence verspätete Antwort, exakte Grenze und Uhrüberlauf prüfen. Immer den nächsten zukünftigen Termin verlangen. Für Zählerraten den gemeldeten monoton gemessenen Zeitraum zwischen den beiden Metrikantworten verwenden. Gewählte Figur nach Wiederaufnahme prüfen und angelegte Stücke bei der Besitzprüfung mitzählen. simulatedWinners erfasst nur die simulierten Geräte im Wettlauf um das Schwert. Guest0 ist der sichtbare Desktopteilnehmer. Eine nach der gemeinsamen Frist beendete Aufgabe auch dann ablehnen, wenn das Ergebnis beim Abruf vorliegt.

LoadCheckTest.coverage, reduced und stalled ausführen. LoadCheckTest.visibleClock prüft, dass sich bei 300 Messpunkten jeweils 200 ms Zusatzarbeit nicht auf die Fensterdauer aufaddieren. Bei jedem fehlenden oder verspäteten Termin REDUCED erwarten und die Unterbrechung nach dem Start des Arbeiters nachweisen. SessionsTest.fragments akzeptiert über mehrere Fragmente 262144 Bytes und bricht beim 262145. Byte ab.

### P129 Lokale Gesamtabnahme

JADV-133, A-103. Das Spiel bauen und die passenden Funktionsprüfungen für Client und Protokoll ausführen. Mit `python3 -B scripts/check-rights.py packages` die erstellten Paketlisten für Spiel, Editor und Server prüfen. Für das Menü P18 verwenden. Last- und Dauermessungen haben unter P128 eine eigene Abnahme.

Zuerst das tatsächlich entpackte Spielpaket über [P61](#p61-lokaler-betrieb) prüfen. Aus diesem Abbild über den normalen Starter Kontospiel am gewählten Server und lokale Wiese im Doppelstart aufrufen. Kontowelt und lokale Welt betreten, das GLB-Modell im Spiel ansehen und beide lokalen Fenster schließen. Plattformen und Abdeckung echter Anzeigen getrennt angeben.

Mit getrennten H2-Wegwerfprofilen `scripts/check-accounts.py` jeweils mit `--adventure`, `--story`, `--workshop`, `--travel`, `--visits` und `--wizard-window` ausführen. Den durchgehenden Bauernweg bis zur Heimkehr, getrennte persönliche Zweige, Werkstattbelege, beide Reiserichtungen, Wiederaufnahme nach Neustart und Rechteentzug bei offenem Entwurf prüfen. P125 führt die gezielten Serverprüfungen auf H2 und PostgreSQL. Offene Geräte- und Plattformprüfungen nach P21 und P24 getrennt festhalten.

### P130 Lebenszyklus der Instanz

JADV-134, JADV-87, A-57, A-105. Im Projektstamm `./mvnw clean verify` ausführen. `scripts/check-database --roleplay InstanceDirectoryTest,CharacterTest,SessionsTest` und `scripts/check-database --economy CatalogTest` mit lokalen Wegwerfdatenbanken wiederholen. Gleichzeitigen Eintritt, gescheiterte Initialisierung, blockiertes Entladen, neuen Aufenthalt und den Übergang von 59999 zu 60000 ms prüfen. JourneyProbe muss in zwölf Zyklen auf null Aktivierungen, Inventare und offene Zustellungen zurückkehren. Speicherstichproben nach 4, 8 und 12 bei vergleichbarer Last prüfen. Die Werte zeigen die Belegung einschließlich noch nicht bereinigter Objekte. Für A-106 KnowledgeTest und JourneyProbe vergleichen. Nach Verdrängung dieselben Zellen lesen und offene Änderungen erhalten. In Ruhe jeweils null Timer, Abonnements und Seiten verlangen. In AttributesTest vor dem Wechsel, danach und bei Ablauf Kraft 14, 18 und 11 erwarten. Bei einem Teleport das Nachladen unterbrechen. Der neue Ort muss vor dem erneuten Versuch bereits genau einmal indiziert sein. Bei erneutem Fehler muss die Speicherausnahme als direkte Ursache erkennbar bleiben, damit die Sitzung Schreibzugriffe sperren kann. Bei verfügbarer Speicherung innerhalb eines Takts auf die Brücke und zurück versetzen. EditorTest muss den gesehenen Übergang nach Neustart weiterhin kennen.

Waffenwechsel, abgelehnte Speicherung und Respawn in CharacterTest und WarriorTest prüfen. Eine alte Referenz muss scheitern. Ein bezahlter Auftrag bleibt trotz veralteten Angebots gültig. Rückkauf stellt nach Neustart die ursprüngliche Version wieder her. Lokalen Spielstand gemäß P7 prüfen. Geltungsbereich ist ein Prozess.

### P131 Unabhängige Schritte

JADV-135, A-107. `scripts/check-database --roleplay LevelLoopTest,ServerSettingsTest,SessionsTest,GameEventsTest,LoadViewsTest` auf Wegwerfprofilen ausführen. Die Belegsuche eines Besuchers anhalten. Eine zweite Figur im selben und eine dritte im anderen Level müssen sich bewegen können und weitere Schritte sehen. Nach Hin- und Rückreise die frühere Antwort abweisen, dann Stückkennung, Auftrag, Revision und Besitz mit dem ursprünglichen Beleg vergleichen. Trennung mit eingereihter Bewegung und Wiederaufnahme prüfen. In der Pause Bewegung, Folgen, Zauber und Dialog abweisen. Einen ausgesetzten Schritt, Bildzugriff bei dauerhaftem Rückstand und Abbruch mit einem simulierten Budget für zwei Datenbankverbindungen prüfen. Mit steuerbarer Uhr vier und zehn fällige Schritte, mehrfache Weckrufe, einen vollen Eingang, Befehle beiderseits der Grenze und eine abgemeldete Aktivierung prüfen. Zwei unabhängige Ausführende und den Abbruch mit vier angehaltenen Lesezugriffen kontrollieren. Taktabstand und Arbeit je Level getrennt von der Bildwartezeit vergleichen. P128 bei gleicher angebotener Last wiederholen. LoadViewsTest.duration muss nach 6001 Werten 52 ms Gesamtmaximum und 1 ms im letzten 15-Sekunden-Fenster melden. Bei n Bildern je Gast n Wartezeiten, n Aufbauzeiten und n−1 Abstände verlangen. Mit `python3 -B scripts/test-isolation.py` fehlende und widersprüchliche Angaben abweisen. In SimulationProbe das kontrollierte Raster erst nach Einreihung jeder Bewegung und Reise um 50 ms vorrücken. Echte Wartefristen beibehalten und die reale Zeitplanung getrennt mit P128 messen.

### P132 Käufe und Sicherungen

JADV-136, A-108. `scripts/check-database --economy EconomyTest,WriteQueueTest,KnowledgeTest,SessionsTest` mit Wegwerfprofilen ausführen. Fehler beim Einfügen des Belegs, verlorene Abschlussantwort und ausgefallene Nachprüfung erzwingen. Käufer nach Abmeldung, Stopp und Neustart prüfen. Geänderte Nutzlast ablehnen. Einen Käufer anhalten, während eine zweite Figur läuft. Volle Warteschlange einschließlich ausstehender Übergabe prüfen. Beide Verbindungen belegen und Bewegung, Zeitüberschreitung und neue Sicherung nach Freigabe prüfen. Zum selben Eingabeschluss Übergang, Teleport und Bewegung anbieten. Mit ungültigem Übergang wiederholen. Nach Rückkehr frühere Teleportauswahl abweisen und verlorene Protokollantwort prüfen. Bei einer Minute simulierter Bewegung fünfzehn Sicherungen mit dem Speicher vergleichen. Alte Stände nach Teleport, Abreise und Rückkehr einliefern. Geänderte und neu entdeckte Seiten prüfen. Bei gestörter Sicherung die Konten lesbar lassen. Anmeldesperre und automatischen Wiederanlauf prüfen. P128 wiederholen und Schreibzeiten ansehen.

### P133 Automatische Spielnachrichten

Für den aktuellen Client die Funktionsprüfung aus P28 nutzen. Der ruhende Beobachter erhält Änderungen ohne neue Anfrage. Nur der Eigentümer sieht die private Stückkennung. Nach Wiederanschluss ursprünglichen Auftrag und Gegenstand vergleichen. Lastmessungen bleiben ausgesetzt.

Zum Aufenthaltswechsel siehe [P83](#p83-lokale-reisen). `AccountSessionTest.localJourney` gibt zunächst den neuen Aufenthalt frei und sendet ein verspätetes Bild der Quelle. Nur das frische Zielbild wird übernommen.

JADV-137, A-109. WireTest, PeerTest, MotionTest und DatabaseIT mit beiden Speichern ausführen. Unpassende Begrüßung, unvollständige, zu große oder vertauschte Teile abweisen. Basis auslassen. Vier Plätze belegen, einen Kartenausschnitt anhalten und vor dem nächsten Teil die Einsicht entziehen. Gefilterten Neuaufbau verlangen. Bei einer großen persönlichen Ansicht vor Abschluss einen Neuaufbau verlangen. Neue Basis bestätigen und nächste Änderung prüfen. Bei der ersten Ablehnung die Steuerung weiter bedienen und bei drei laufenden Übertragungen einen Stopp abschließen. Bei drei Kartenausschnitten und einer Gruppenantwort den Neuaufbau ohne fünfte gleichzeitige Übertragung prüfen. Flüsternachricht erhalten und veraltete Positionen entfernen. StreamProbe überlappt drei Befehle auf einer Verbindung. Mit ausstehender Flüsternachricht austreten und den Editor weiter nutzen. Einen zweiten Spieler stehen lassen und eine Aufnahme ohne Abruf oder Offenlegung fremden Inventars prüfen. Antwort verlieren und nach Wiederaufnahme über den Beleg genau ein Stück finden. P128 getrennt mit und ohne `--pull` wiederholen. `--delay` ergänzen und Rückstau, Bytes und Anzeigealter prüfen.

### P134 Feste Zonen

JADV-138, A-110. `scripts/check-database --zones` ausführen. Zwei Zonen starten und um eine konkurrieren. Verspätete Meldung abweisen, bei Fristablauf die Änderung zurückrollen und die Besitzsperre bis zum Transaktionsende halten. Reservierung direkt und über HTTPS wiederholen. Falsches Zertifikat, veränderten Inhalt, Version und Besitznummer abweisen. Ausfall und Rückkehr der Registry beobachten, danach bei Buchungsausfall beide Simulationen anhalten.

### P135 Bezahlte Reise

JADV-139, A-111. `scripts/check-database --zones` ausführen. Ein Stück und fünf Kupfer bei Hin- und Rückreise verfolgen. Falschen Preis, alten Nachweis, falsche Reise und falschen Prozess abweisen. Vor der Buchung, unterwegs und nach Aktivierung trennen. Ziel neu starten. Nach zwei Reisen drei Kupfer erwarten. Nächsten Nachweis ablaufen lassen, erneuern und Ziel stoppen. Einmalige Erstattung nach 60 Sekunden prüfen. Quelle sperren und offene Anzahl prüfen. Sichere Rückkehr mit Zielaktivierung konkurrieren lassen und genau eine Folge erlauben. Gesperrtes Ziel und fehlenden Spielzugang bei erreichbarer interner Reservierung prüfen. Keine Abbuchung und kein Steuerungsverlust. Alte Bewegung, verspätete Sicherung und eine nur vor Ort bekannte Kartenstelle bei Hin- und Rückreise prüfen. `scripts/check-database --economy` ausführen. In EconomyTest einen Kauf beim Commit anhalten und Abreise versuchen. Vor erneutem Versuch Beleg abwarten.

`./mvnw -pl client -am '-Dtest=AccountSessionTest#cancelFare+paidJourney+loginAfterPaidJourney+cancelPaidArrival' -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Angezeigten Preis und ausbleibende Buchungsanfrage nach Abbruch vergleichen. Die Rückmeldung an der Quelle bei vollem oder gesperrtem Ziel prüfen. Ursprünglichen Preis und ursprüngliche Reise bestätigen, danach eine frische Verbindung mit einem Nachweis am Ziel verlangen. Nach Abbruch während der Ankunft muss dieselbe freigegebene Zieladresse für die nächste Anmeldung zur Verfügung stehen. Eine neue Anmeldung an der Quelle kann bei offener Buchung einen frischen Nachweis erhalten und die ursprüngliche Reise abschließen. Die vollständige Maske und den Wiederanschluss an beiden festen Zonen im Spielfenster getrennt von den isolierten Verbindungs- und Speicherproben prüfen.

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

Mit `python3 -B scripts/check-accounts.py --counter` im temporären H2-Profil kaufen zwei Konten Erz und konkurrieren um das Schwert. Beide Antworten verwerfen. Server neu starten, mit den ursprünglichen Kennungen erneut anmelden und ein Schwert, ein übriges Erz und Guthaben von 970 und 1970 Kupfer prüfen. Trank kaufen, verkaufen und zurückkaufen. Ursprüngliche ID und 950 Kupfer prüfen.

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

JADV-147, A-119, A-142. `./mvnw -pl server,client -am -Dtest=PersonalMapTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest,RecoveryTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Beim Schritt um ein Feld den Ursprung verschieben. Der alte Rand muss ohne Ausblendmeldung grau werden. Ein verdecktes Feld korrigieren, ohne den Nachbarn aufzudecken. Gruppenfreigabe im Stand entziehen. Früheren eigenen Wert und Grenze von 64 Seiten prüfen. Nach dem Paketbau `scripts/check-map` ausführen. Die Test-JVM summiert die Objektgrößen einmal je Identität einschließlich erreichbarer gemeinsamer Konstanten der lokalen Karte. Statische Felder, Texturen und Oberflächenelemente bleiben außen vor. Spalten vor und nach der Leerung innerhalb derselben JVM vergleichen. 100 Besuche mit je 16 getrennten Erinnerungsfenstern wiederholen. Erreichbaren Kartenspeicher vor und nach clear messen. Danach jeweils null gehaltene Seiten erwarten.

P38 und P43 decken Schwenken, Zentrieren, Filterung und persönliche Erinnerung ab. Die vollständige Höhlenreise und der Magierentzug im Spielfenster stehen aus. Nach dem Paketbau P38 mit getrennten Profilen ausführen. Kameraausschnitt und Pixel der Erkunderkarte im selben jME-Ereignis vergleichen. Dunkle Ferne, graue Höhle bei Rückkehr und kein gehaltenes Gelände nach Austritt erwarten. Mit frischem Profil wiederholen und Magierrecht entziehen. Korrekturen und Stärke mit synthetischen persönlichen Eingaben getrennt von den gemischten Netzwerkfenstern prüfen.

### P144 Gelände vergleichen

JADV-148, A-120. `./mvnw -pl server,client -am -Dtest=TerrainDeltaTest,UpdatesTest,WireTest,KnowledgeTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Sichtpunkt bei y 31,5 mit Stärke 10 von 63,5 auf 64,5 verschieben. Sieben neue Werte ohne Liste ausgeblendeter Randfelder erwarten. Kodiertes Gelände mit dem vollständigen Vergleichsfenster abgleichen. Eine Brücke außer Sicht schließen und eine sichtbare ändern. Alten grauen Wert, gezielte Korrekturen, Entzug im Stand, fehlendes Paket und leeren Ersatz prüfen. Version 2, doppelte Felder und zu große Masken abweisen. Ein 32.768 m langes, ein Feld breites Rechteck und eine persönliche Änderung zwischen Abrufen prüfen. Mit `scripts/check-database --zones` Offline-Wechsel und Ablehnung laufender oder widersprüchlicher Verbünde prüfen. Zwischen zwei getrennten Bereichen wechseln. Eine verdeckte Brücke ersetzen. Bis zu eigener Beobachtung keine Daten erwarten, danach gezielte Korrektur oder Entwertung. Nach 257 Ersetzungen ohne Ausgabe eine gefilterte Basis erwarten.

**Spielprüfung offen.** Nach dem Paketbau P38 und P53 wiederholen. Im Spiel beim Schwenk zur unerforschten Ecke und zurück jeweils null Feldwerte nachweisen. Nach Anmeldung über eine andere Verbindung Eintrittsparameter und erinnerte Höhle vergleichen. Sperre nach Verlassen der Instanz prüfen.

### P145 Objekte verfolgen

**A-143.** In MotionTest bei shortTeleport sofortige Korrektur und bei redirectAndStop nach einer Sekunde Stillstand prüfen. In TargetsTest eine gleichnamige neue Beobachtung einsetzen. Auswahl und Fokus müssen verschwinden.

JADV-149, A-121. `./mvnw -pl server,client -am -Dtest=UpdatesTest,WireTest,PerceptionTest,MotionTest,TargetsTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. In movement die beiden Wachen bei Takt 1, 4 und 6 prüfen. Bei 4 läuft nur der Takt weiter. Wende und Berichtigung bei 6 müssen dieselbe Wache ersetzen. Nach Austritt eine neue Erscheinung und nach Detailverlust eine neue Auswahl prüfen. In pieces die beiden geänderten Zeilen mit den 120 Ausgangszeilen vergleichen.

In fire nach 0,6 Sekunden die Geste ohne weitere Figurenzeile prüfen. Das ursprüngliche JSON-Beispiel, 128 Bodenstücke mit zusätzlichem Licht und 256 eigene Stücke einschließlich Ausrüstung prüfen. Nach Anbindung bei einem neuen Konto getrennte Listenzeilen, Gespräch, Gruppenadresse und den nicht wählbaren Ersatz prüfen.

P33, P34 und beide Datenbankprofile aus P12 ausführen. Zwei Figuren gleichzeitig dasselbe Schwert aufnehmen lassen. Nach Antwortverlust den Beleg des Gewinners prüfen. Nach dem Anlegen dasselbe historische Ergebnis erwarten. Nach dem Verschwinden vom Boden sieht nur der Eigentümer die Stückkennung im Bestand. In pickupAndSplit bleiben nach Teilung in 13 und 7 Einheiten auf dem Beleg 20 erhalten. Die alte Antwort darf das Angebot nicht wiederherstellen.

### P146 Ruhende Beobachter prüfen

JADV-150, A-122. `./mvnw -pl server,client -am -Dtest=ProjectionTest,UpdatesTest,WireTest,TacticsTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. In ProjectionTest.crowd und door die beiden Simulationen vergleichen. Jede freigegebene Figur, jedes Stück und jedes Feld prüfen. In endpoints zuerst eine Änderung ablehnen, dann den Ort wechseln. In overrun einen Beobachter laufend versorgen und den zweiten 4.097 Orte verpassen lassen. Nur der zweite benötigt eine neue Basis.

UpdatesTest.proof und reordered, WireTest.ledger und TacticsTest.permissions auf ausgelassene Ausgaben, Bewegung, Fenster und Gruppenentzug prüfen. Nach dem Paketbau `scripts/check-map stream` ausführen und die letzte Spalte über 100 Besuche vergleichen. P129 mit gleicher Uhr, Dauer, Kontenzahl und Datenbankverteilung wiederholen. Wiederverwendungen und Suchen getrennt zählen. Fehlende Anfragen unabhängig untersuchen.

### P147 Kodierung prüfen

**Spielprüfung offen.** JADV-151, A-123. Im Projektstamm `./mvnw -pl server -am -Dtest=EncodingTest,AccountPacketTest,WireTest,PeerTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen. Alle vier bisherigen Bytefolgen, exakte Rekonstruktion, 32 unabhängige Ausgaben und die Ablehnung fehlerhafter oder überlanger Eingaben verlangen. Die Grenzen von 4.096 Figuren und 512 Stücken getrennt prüfen. DatabaseIT.protocol auf dem gebauten Server mit `scripts/check-database` ausführen. Die Folgenummer des letzten Kartenersatzes prüfen. Während des Besuchs einen positiven Wert und nach Übernahme, Schließen und Abmeldung null verlangen.

`scripts/check-encoding` und `scripts/check-map transfer` ausführen. Identische Nachrichtenlängen und Erfolgszahlen auf derselben Maschine vergleichen. Eine Ablösung erst bei weniger Zuweisungen je Ansicht für Figuren, Stücke und Gelände übernehmen. Pausen der Speicherbereinigung, Dauer und Rate getrennt prüfen. Die Übertragungsprobe muss jede Reservierung lösen und über 100 Zyklen nach Abbruch und Zustellung gleich viel Empfangszustand halten. Sie misst Puffer und erfasst keinen Gesamtprozess.

### P148 Wege prüfen

**A-143.** `scripts/check-routes` und die Aufenthaltsprüfung aus P2 ausführen. In ExplorationTest.release Technikabbruch mit dem Beenden von Verfolgung und Angriff vergleichen. Blockierte Landung mit PatrolTest prüfen.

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

### P154 Private Zutritte und Belegung prüfen

Geplanter Abnahmeweg für JADV-157. Im isolierten Kontospiel zwei Gruppen und eine ungruppierte Figur an derselben Map starten. Zwei Mitglieder derselben Gruppe treten gleichzeitig ein. Sie müssen denselben Durchlauf erhalten. Die Gruppe daneben und die Einzelperson erhalten jeweils andere Durchläufe. Ein noch ungebundenes Mitglied erhält die Bindung erst beim Eintritt. Eine gebundene Figur wechselt die Gruppe und benutzt einen anderen Eingang und die neue Version derselben Map. Ihr Ziel bleibt der bestehende Durchlauf. Eine andere Map-Kennung kann sie unabhängig betreten, auch mit demselben Kartenlayout.

Die Standardkapazität bis zur vollen Gruppe füllen und zusätzlich eine Map mit kleinerer Grenze prüfen. Einen Platz durch Weggehen freigeben. Ein nachträglich eingeladenes, noch ungebundenes Mitglied tritt ein. Die bereits gebundene Figur wird bei voller Instanz abgewiesen. Einen Verbindungsabbruch innerhalb und außerhalb der regulären Wiederverbindungsfrist prüfen. Vor Fristende bleibt der Platz belegt. Die wiederanschließende Figur verwendet ihre eigene Reservierung auch bei voller Instanz. Die getrennte Gruppenplatzfrist hält nach Ablauf der Spielsitzungsfrist keinen Instanzplatz frei. Nach Ablauf ist der Platz frei und die Bindung bleibt bestehen.

Führe `scripts/check-database --instances` für die automatisierten Prüfungen mit beiden Datenbankprofilen aus. Dazu gehören die Bindung über Versionswechsel und erneutes Laden, die Ablehnung eines zweiten Platzes bei gleichzeitigem Zutritt sowie der tatsächliche Wiederanschluss. [PrivateRunsTest](../server/src/test/java/org/jadv/server/PrivateRunsTest.java).

### P155 Instanzende und Rückkehr prüfen

Geplanter Abnahmeweg für JADV-158. Zwei Figuren kommen aus unterschiedlichen Orten, davon eine per speziellem Teleport. Eine tritt aus der Gruppe aus, bleibt zunächst drinnen und benutzt die angebotene Rückkehr. Ihr Ziel entspricht ihrem eigenen Eintrittsort. Sie kann ohne erneute Einladung in ihren Durchlauf zurück. Über einen anderen Zugang erneut eintreten und prüfen, dass ein späterer Hinausteleport den Ort dieses bestätigten Eintritts verwendet. Die Gruppe auflösen. Bereits Gebundene dürfen weiter spielen und wieder eintreten. Eine weitere Figur bleibt draußen. Bei einer Einzelinstanz greift die Gruppenoption nicht.

Beide Figuren gehen vorübergehend hinaus. Den erhaltenen Durchlauf vor Ablauf der Stunde und das Ende nach Ablauf prüfen. Eine abweichende Leerlauffrist einrichten und den Ablauf während eines Serverausfalls abwarten. Bei der letzten Figur die Verbindung unterbrechen und eine kürzere Leerlauffrist als Wiederverbindungsfrist setzen. Der reservierte Platz verschiebt den Beginn der Leerlauffrist. Beim Neustart bereits verstrichene Fristen anrechnen. Mit noch verbundenem letztem Besucher den Server hart stoppen und erst nach Ablauf von Wiederverbindungs- und Leerlauffrist neu starten. Der Durchlauf muss beendet sein, obwohl der Trennungshandler nicht mehr lief. Bei erfolgreichem Abschluss einen neuen Zutritt abweisen und einen bereits gebundenen Rückkehrer bei freiem Platz zulassen. Seine Rückkehr verändert den gemeinsamen Termin nicht. Das Ende bei verfrüht leerem Durchlauf sowie den automatischen Ausstieg nach 15 Minuten und mit einer abweichenden Frist prüfen. Fehlschlag und ausdrücklich gesetztes Zeitlimit beenden den Durchlauf standardmäßig sofort. Den Ausfall während der Ausstiegsfrist und des Zeitlimits wiederholen. Noch gebundene Figuren werden beim Ende freigegeben. Eine beim Ende getrennte Figur erreicht beim nächsten Login ihren eigenen Eintrittsort, auch wenn ihre Platzreservierung schon abgelaufen war.

Wiederhole den automatisierten Ablauf mit `scripts/check-database --lifecycle`. Er verwendet eine kontrollierte Uhr, lokale H2- und PostgreSQL-Testbestände sowie den tatsächlichen Transportwechsel. [RunLifetimeTest](../server/src/test/java/org/jadv/server/RunLifetimeTest.java) · [PeerTest](../server/src/test/java/org/jadv/server/PeerTest.java).

### P156 Etappenziele und erneuten Aufbau prüfen

Geplanter Abnahmeweg für JADV-159 und JADV-160. Im Offline-Welteditor eine Map mit einem Etappenziel beim Erreichen eines Orts, einem Hebel und einem Wächter definieren. Jeweils die vorgesehene Folge für den Durchlauf festlegen. Robin erreicht eine Etappe, während Mira draußen ist. Beim späteren Eintritt sieht sie denselben Stand. Eine flüchtige Änderung ohne gespeichertes Etappenziel vornehmen. Nach dem Wiederaufbau sind die aus Etappenzielen abgeleiteten Änderungen vorhanden. Die flüchtige Probe ist dafür keine Voraussetzung.
Eine Änderung an der Karte freigeben, den Durchlauf entladen und neu laden. Anschließend den vollständigen Neustart mit offenem Durchlauf wiederholen. Die neueste freigegebene Map-Version erscheint mit derselben Instanzkennung, denselben Bindungen und dem bisherigen bestätigten Etappenstand. Eine noch verwendete Etappe in einer weiteren Version ohne Zuordnung ersetzen. Die Freigabe bleibt gesperrt. Die Zuordnung ergänzen, freigeben und denselben Durchlauf mit der passenden Etappe wieder aufbauen. Eine bereits geladene ältere Version erst nach Freigabe der nächsten Version eine noch erreichbare Etappe bestätigen lassen. Die Instanz über zwei Folgeveröffentlichungen mit umbenannter Etappe entladen und korrekt wieder aufbauen. Erst danach die letzte festgelegte Pflichtetappe im Spiel erreichen. Sie muss den gemeinsamen Ausstieg genau einmal starten. Ein danach eintreffendes ungebundenes Gruppenmitglied bleibt draußen.

### P157 Beuteanspruch und persönliche Spielzeit prüfen

Geplanter Abnahmeweg für JADV-161. Einen Wächter zusammen besiegen. Eine Figur trägt wirksam bei und verliert kurz vor dem Sieg die Verbindung. Ein anderes Gruppenmitglied beteiligt sich nicht. Für die berechtigte Figur muss genau ein persönlicher Anspruch mit der vorgesehenen Beute entstehen. Den Server nach Bestätigung des Etappenziels und vor Abholung beenden und mit demselben Bestand neu starten. Die tatsächliche Buchungsgrenze durch Abbrüche vor und nach dem dauerhaften Abschluss prüfen. Bei atomarer Buchung werden Etappe und Ansprüche gemeinsam zurückgerollt oder gemeinsam erhalten. Hat der Aufbau eine wiederaufnehmbare Zwischenstufe, dort zusätzlich abbrechen. Die Wiederaufnahme macht alle berechtigten Ansprüche genau einmal verfügbar. Die Abholung nach verlorener Antwort und die Wiederherstellung nach Umbenennung der Etappe prüfen. Es darf genau eine Ausgabe geben.

Nach Entstehung des Anspruchs zwei Minuten tatsächliche persönliche Spielzeit mit kontrollierter Uhr verstreichen lassen. Die Uhr nach einem erzwungenen Stopp aus dem gespeicherten Zustand wieder aufnehmen. Nach einem Ausfall, einer Abmeldung, einem Aufenthalt im Auswahlmenü und einer Spielphase mit einer anderen Figur müssen jeweils 13 Minuten übrig sein. Die verbleibende Zeit mit der berechtigten Figur auf einer anderen Map laufen lassen. Geplanten Grenzzeitpunkt und Verfall prüfen. Einen noch gültigen Anspruch nach Ende der Instanz aus der persönlichen Abholung einlösen.

Führe die automatisierten Belege mit `scripts/check-database --milestone-loot` aus. Die Aufrufe prüfen den gemeinsamen Buchungsabbruch und Wiederanlauf, die separate Spielzeit, den veralteten Aufenthaltsschreiber, die Abholung nach Instanzende und den erneuten Abruf desselben Belegs. [MilestoneLootTest](../server/src/test/java/org/jadv/server/MilestoneLootTest.java).

Starte zusätzlich `./mvnw -pl server -am -Dtest=MilestonesTest -Dsurefire.failIfNoSpecifiedTests=false test` im Projektstamm. Der kombinierte Siegestest erzwingt einen Buchungsabbruch nach der Gegenstandsreservierung. Etappe, Anspruch, Questereignis, Erfahrung und Kupfer bleiben ungebucht. Derselbe bestätigte Versuch liefert nach Wiederholung genau einen Satz von Belohnungen. [MilestonesTest](../server/src/test/java/org/jadv/server/MilestonesTest.java)

### P158 Persönliche Fundstellen prüfen

Geplanter Abnahmeweg für JADV-162. Im Offline-Welteditor eine persönliche Blume mit Auftrag, benötigter Phase und Fortschrittsaktion platzieren. Die Fundstelle im Offline-Probelauf mit einer lokalen Prüffigur und vorbereiteten Phasen erproben. Danach im Kontospiel zwei berechtigte Figuren und eine Figur ohne die Phase zum Ort bringen. Nur die beiden Berechtigten sehen einen sammelbaren Fund. Robin pflückt und erhält einmal Fortschritt. Mira sieht weiter ihre eigene Blume. Die Inventare bleiben unverändert.

Robins Aufnahme mit demselben Auftrag bei verlorener Antwort und erneutem Klick wiederholen. Nach Ab- und Wiederanmeldung darf dieselbe Stelle keinen weiteren Fortschritt auslösen. Eine veraltete Interaktion nach Phasenwechsel abweisen. Wenn ein wiederholbarer Auftrag neu beginnt, muss derselbe Ort für den neuen Aufgabendurchlauf erneut nutzbar sein. Einen noch unterwegs befindlichen Klick des alten Aufgabendurchlaufs auch bei gleicher Phase abweisen.

### P159 Hof, Wandkanten und Schlüssel prüfen

Für die Materialprobe ein Bauteil mit allen neun Bodenarten malen, speichern und erneut öffnen. Die Flächen im lokalen Spiel vergleichen. Im Welteditor **Wandbauteile** öffnen und gerade Wand, Ecke, offenen Durchgang, Türrahmen, Tür, Banner, Fackelhalter und Nische im Katalog prüfen.

Für die Kantenprobe mit **Wandbauteile** zwei Wände entlang derselben Bodenreihe setzen, die nach Norden führende Ecke drehen und den Gang mit einem offenen Übergang versehen. Speichern und erneut öffnen. Die Kantenlinien am Raster und den freien Boden dazwischen prüfen. [FieldEdgeTest](../world/src/test/java/de/jadventure/world/FieldEdgeTest.java) prüft Bewegung und Sicht beidseitig, den Eckendpunkt und den Übergang bei Spalte 32. [MapReleaseTest](../server/src/test/java/org/jadv/server/MapReleaseTest.java) veröffentlicht einen Entwurf, betritt ihn im Konto und vergleicht die persönlich sichtbaren Kanten.

**Kamerakürzung prüfen.** [WallSceneTest](../client/src/test/java/org/jadv/client/WallSceneTest.java) prüft getrennte Mesh-Grenzen, ein geöffnetes Türblatt und unveränderte Zielkoordinaten. Für den nativen Bildschirm nach dem Paketbau den Grafikbefehl aus P27 mit [WallSceneCheck](../client/src/test/java/org/jadv/client/WallSceneCheck.java) ausführen. Die Probe ändert die Fenstergröße, wechselt zur freien Kamera und speichert drei Bilder im Prüfprofil.

**Hofanlage lokal prüfen.** [hofanlage.json](examples/hofanlage.json) im Offline-Welteditor öffnen und eine Kopie speichern. `scripts/check-editor` prüft dabei auch die Schlüsseltürregel und beide persönlichen Fundstellen. Nach dem Paketbau `JADV_TEST_LEVEL=hof JADV_TEST_PORT=0 scripts/check-play` ausführen. Im Garten die Halle betreten. Danach `JADV_TEST_LEVEL=verlies JADV_TEST_PORT=0 scripts/check-play` ausführen. Den Bodenschlüssel aufheben, die Tür anklicken und die erste persönliche Blume nach dem Durchgang sammeln.

Geplanter Abnahmeweg für JADV-163 bis JADV-165. Im Offline-Welteditor einen Hof mit Garten, Eingangshalle und zwei verbundenen Räumen aus dem vereinbarten Satz bauen, speichern und lokal spielen. Alle Bodenarten und Wandverzierungen prüfen. Den Entwurf ausdrücklich freigeben und im Kontospiel öffnen. Einen schmalen Gang zwischen Wänden auf Feldkanten durchlaufen. Eine Vorderwand wird beim Verdecken abgeschnitten. Figurenumgebung und nahe erlaubte Klickziele bleiben sichtbar. Bewegung und Sicht respektieren weiterhin geschlossene Kanten.

Die Tür beobachten und aus der Sicht gehen. In der Karte die hellgraue Positionslinie prüfen. Die Live-Kante verschwindet. Mit derselben Figur wieder eintreten und die Positionsmarke erneut prüfen. Eine andere Instanz und ein entzogenes Fenster zeigen die Marke erst bei eigener Beobachtung. [CourtyardTest](../server/src/test/java/org/jadv/server/CourtyardTest.java) und [TerrainDeltaTest](../protocol/src/test/java/org/jadv/protocol/TerrainDeltaTest.java) prüfen diese Folgen.

Persönliche und gemeinsame Tür mit zwei Figuren auf einer offenen Map prüfen. Danach den gemeinsamen Standard in einer privaten Gruppeninstanz sowie den unabhängigen Zustand in einer zweiten Instanz prüfen. Je ein Schloss mit wiederverwendbarem und verbrauchbarem Schlüssel öffnen. Ein falscher Schlüssel, ein abgelehnter Versuch oder die Wiederholung einer bereits bestätigten Aktion darf kein zusätzliches Stück verbrauchen.

### P160 Vier Körpervarianten und fünf Klassenmerkmale prüfen

Für JADV-166 jede Körpervariante in der 3D-Vorschau wählen, anlegen und nach neuer Anmeldung im Spiel und aus Sicht eines zweiten berechtigten Besuchers erkennen. Eine ältere Figur ohne neue Auswahl weiterhin mit ihrer bisherigen Darstellung laden. Klassenangebot, Ausrüstungsplätze, Spielwerte, Reichweite und Kollision für denselben Klassen- und Ausrüstungsstand vergleichen.

Im Projektverzeichnis `python3 -B jme-probe/detail.py` ausführen. Für jede Gestalt zwei Stufen mit 85 Materialbereichen sowie passende Gelenke, Griffpunkte und lineare Clips erwarten. Eine defekte `orc-female.glb` vorübergehend in einem neuen Verzeichnis ablegen und `--models` auf dieses Verzeichnis zeigen lassen. Die Auswahl zeigt weiterhin den weiblichen Ork aus dem Paket. F6 meldet den Paketrückfall. Das Testverzeichnis nach dem Beenden entfernen.

Für JADV-167 im voreingestellten Spielfeldzoom gestufte Schulterplatten, Spitzkragen, geteilte Stola, diagonalen Schultermantel und Sonnenwappen mit gleicher Brust- und Beinrüstung und leeren Händen vergleichen. Alle zwanzig Körperform-Klassen-Kombinationen prüfen. Im Stand und beim Gehen zwischen **Hoch** und **Einfach** wechseln. In der Kontowelt für einen Detailwechsel eine nicht ausgewählte zweite Figur beobachten. Aus der Identitätsdistanz gehen und prüfen, dass das Klassenmerkmal verschwindet, während die Rasse noch erkennbar ist. `ClassMarksTest` verwendet die GLBs aus dem Paket und prüft unabhängige Materialien, Bewegung der Aufhängung und Detailwechsel. `PerceptionTest.forms` prüft das Klassenfeld in rekonstruierten Freigaben.

### P161 Ausrüstungsmodelle und Gegenstandsstufen prüfen

Für JADV-168 alle zehn Typen mit den Magierwerkzeugen in einer entbehrlichen Kontowelt platzieren und am Boden identifizieren. Der eiserne Ringschlüssel und der verzierte Messingschlüssel sind unterschiedliche Funde. Kleidung aufnehmen und an Füßen, Rücken und Brust anlegen. Die Formen an den vier Körpervarianten im Stand, beim Gehen und beim Detailwechsel vergleichen. Zwei Dolche und danach Kurzbogen oder Stab anlegen. Bei Bewegung beide Handpositionen und beim Ablegen beide leeren Hände prüfen. Mit bisherigem Schwert, Schild, Zweihänder und beiden Rüstungsteilen wiederholen. Einen bekannten Typ ohne Modell zum Vergleich für den Platzhalter verwenden. Im Projektverzeichnis `python3 -B jme-probe/equipment.py` und `./mvnw -pl client -am -Dtest=EquipmentExpansionTest,WardrobeTest -Dsurefire.failIfNoSpecifiedTests=false test` ausführen.

Je ein Stück in jeder der sechs Grundstufen als identifizierbaren Bodenfund, im Inventar und im Handel vergleichen. Name, römische Ziffer und Stufenfarbe müssen übereinstimmen. Eine Probe ohne Farbwahrnehmung muss die Stufen anhand von Name und Ziffer unterscheiden. An einer Waffe und einem Kleidungsstück verschiedene Qualitätsdetails im 3D-Modell vergleichen. Der Typ muss an seiner Grundform erkennbar bleiben.

Für die automatisierten Nachweise zur Grundqualität führe `./mvnw -pl client,server -am -Dtest=ItemGradeTest,UpdatesTest,MeadowItemsTest,TradeFormTest -Dsurefire.failIfNoSpecifiedTests=false test` im Projekt aus. Der Lauf prüft die freigegebenen Ansichten mit persistierten Stücken, den Entzug der Stufe beim Ersetzen der Bodenzeile und die Farben in der Client-Zeichnung. Die kombinierte Prüfung im ausgelieferten Client bleibt Teil dieser Abnahme.

Für JADV-170 jede der sechs **Qualität**-Stufen mit **Dolch** und **Robe + Stiefel** in der Figurenwahl ausprobieren. Wicklungen und Einlagen am Dolch sowie aufgenähte Formen an der Robe vergleichen. Im voreingestellten Spielfeldzoom bestätigte Stücke am Boden und getragen an einer identifizierten Spielfigur vergleichen. Je ein Stück ohne Detail als Vergleich für die Grundform behalten. Prüfen, dass die Beschriftung mit `ItemGrade` übereinstimmt und unabhängig vom Modelldetail bleibt. `GradeDetailsTest` lässt den optionalen Stufenexport weg und prüft, dass Dolch und Robe sichtbar bleiben.

### P162 Gemeinsame Hofprobe abnehmen

**Native Kontofenster.** Mit den lokalen Client- und Serverpaketen `python3 -B scripts/check-accounts.py --courtyard` ausführen. Die [Fensterprüfung](../client/src/test/java/org/jadv/client/CourtyardCheck.java) veröffentlicht die ursprüngliche Beispieldatei in einem frischen H2-Bestand. Zwei normale Kontofenster benutzen unterschiedliche Eingänge desselben Hofs, sehen die beiden Körperformen und Klassen und passieren dieselbe Tür, nachdem eine Figur den passenden Schlüssel eingesetzt hat. Beide sehen die bestätigte Etappe. Jede sammelt ihre eigene Blume in der Szene ein und sieht eine von zwei Blumen im Journal. Nur der Empfänger sieht den offenen Etappenanspruch.

**Private Hofprobe im Konto.** [CourtyardTest](../server/src/test/java/org/jadv/server/CourtyardTest.java) veröffentlicht beide aus dem Editor ladbaren Level auf einer frischen Datenbank. Zwei Gruppen betreten getrennte Instanzen. Zwei Figuren mit unterschiedlicher Körperform und Klasse sehen sich gegenseitig. Eine Figur sammelt den Schlüssel ein und öffnet die Schlüsseltür für ihre Gruppe. Prüfe, dass die zweite Gruppe separat bleibt und dieselbe Blumenposition für jeden Teilnehmer eine eigene Kennung hat.

Geplanter integrierter Abnahmeweg für JADV-157 bis JADV-170. Den im Offline-Editor erprobten Hof als freigegebene Map aus einem gewöhnlichen jMonkeyEngine-Spielclient besuchen. Zwei getrennte Gruppen nutzen getrennte Durchläufe des zugehörigen Verlieses. Eine davon geht mit zwei sichtbaren Körper- und Klassenvarianten durch eine Schlüsseltür und erhält an einer frühen Etappe einen persönlichen Beuteanspruch. Die Beute bleibt zunächst offen. Einen nötigen Weg mit verbrauchtem Schlüssel an den Etappenstand binden. Mit noch gültigem Durchlauf eine kompatible Map-Version freigeben, die Instanz nach einem Ausfall wieder aufbauen und Durchgang, Etappenstand und persönliche Blumen prüfen. Danach das letzte Pflichtziel erreichen und den Durchlauf beenden. Die Figuren kehren an zwei unterschiedliche Eintrittsorte zurück. Denselben vor dem Ausfall bestätigten Beuteanspruch außerhalb der beendeten Instanz einmalig einlösen und die Qualitätsanzeige prüfen. Lokale Wiese und vorhandene öffentliche Kontolevel getrennt als Vergleich ausführen. Datenbank, Paket, Grafikpfad, Revision und Scope des Durchlaufs im jeweiligen Nachweis erfassen.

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
