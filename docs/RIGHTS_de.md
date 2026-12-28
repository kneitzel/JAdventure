[![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md) · [Übersicht](README_de.md)

# Lizenzhinweise und Rechteprüfung

**Geländebilder.** Nur eigenes Material nach Prüfung aller Eingaben verwenden. Herkunft, Urheber und Erlaubnis für das Spiel, die Übertragung an Spieler und den lokalen Zwischenspeicher festhalten. Die aufgezeichnete Erklärung belegt die abgegebene Angabe. Sie kann allein keine Urheberschaft nachweisen. Fremde Bilder und ungeklärte Rechte ausschließen. Betreiber sollten die Originalnachweise mit der Prüfsumme aufbewahren. Tests nutzen ausschließlich erzeugte geometrische Pixelwerte in temporären Verzeichnissen. Die Weitergabe der Pakete bleibt eine eigene Entscheidung.

**Nur private Tests. Weitergabe bleibt gesperrt.** Dateien, Hinweise, zugehörige Quellen, Verwendung und Ziel jeweils gesondert prüfen. Die [MIT-Bedingungen](../legal/shared/JAdventure-MIT.txt) gelten für die Projektarbeit.

## Danksagungen

| Verwendung | Komponenten und Bedingungen | Was erhalten bleiben muss |
| --- | --- | --- |
| Bau aus Quellen | Apache Software Foundation, Maven Wrapper 3.2.0 und Maven 3.9.11. Der Wrapper ist enthalten. Maven selbst wird heruntergeladen. | [Apache 2.0](../legal/shared/Apache-2.0.txt), [Wrapper-Hinweis](../legal/wrapper/NOTICE.txt), JAR und Skriptköpfe. Die [Wrapper-Änderung](../legal/wrapper/README.txt) wählt Temurin unter macOS. |
| Private GLB-Probe | jMonkeyEngine Team 3.10.0-stable und LWJGL 3.4.3 (BSD-3-Clause), jMonkeyEngine native-directories und native-common 0.1.5 (MIT), Sam Lantinga und Mitwirkende, SDL 3.4.14 (zlib), Google Gson 2.14.0 (Apache 2.0). | [Geprüfte Laufzeitarchive](../jme-probe/runtime.sha256) nur zur privaten Prüfung. Originalhinweise und Lizenzen behalten. Eingebettete Bestandteile vor einer Weitergabe neu prüfen. Der künstliche Streifen ist eine Eigenentwicklung. Die Probe hat ein eigenes Inventar. Das private Spielpaket verwendet die unten getrennt festgelegten Eingaben. |
| Privater Eingabevergleich | Grafik wie bei der GLB-Probe. Simsilica LLC, Paul Speed und Mitwirkende, Lemur 1.16.0 (BSD-3-Clause). Guava Authors 33.7.2-jre (Apache 2.0) und SLF4J API 2.0.18 (MIT). Nifty GUI und Standardbedienelemente 1.4.3 von void256, Martin Karing und Mitwirkenden (BSD-2-Clause), einschließlich Ereigniscode von Bushe Enterprises (Apache 2.0). | [Geprüfte Archive](../ui-probe/runtime.sha256). Ursprüngliche Urheberangaben, Hinweise, Lizenzen, Bedingungen und Haftungsausschlüsse bewahren. Keine Werbung mit Namen der Beteiligten. Eigene Zeichen. Keine Fremdschriften oder Stile, Spielpakete oder Weitergabe. |
| Mensch und Ausrüstung | Das private Spielarchiv enthält die GLB- und JSON-Paare für [Kleidung](../models/human/wardrobe.json) und [Gegenstände](../models/human/gear.json). Alle vier Prüfsummen in Quelle und Archiv prüfen. [Rover](../models/human/rover.json) ist eine eigene Skelettprobe. Eigene Geometrie, Farben, Gewichte und Bewegungen. Keine externen Texturen. | Blender Foundation und Mitwirkende, Blender 5.3.1 (GPLv3) mit glTF-Export nur als lokales Werkzeug. Weder Blender noch Erweiterungen werden mitgeliefert.  [Vereinfachte Kleidung](../models/human/wardrobe-simple.json) ergänzt eine abgeleitete GLB und Zuordnung derselben eigenen Blender-Quelle. Auch die beiden Prüfsummen werden geprüft. |
| Spielbare Körperformen | Die [Originalgarderobe](../models/human/wardrobe.blend) und die [eigene Ableitung](../scripts/export-body-form.py) von JAdventure ergeben den [weiblichen Menschen](../models/human/human-female.blend), den [männlichen Ork](../models/human/orc-male.blend) und den [weiblichen Ork](../models/human/orc-female.blend), jeweils mit vollständigen und vereinfachten GLBs und Zuordnungen. Das erhaltene Skelett und die Materialien stehen unter den MIT-Bedingungen des Projekts. Die Ableitung ergänzt eigene Formen und Farben mit denselben Materialien. | Dasselbe lokale Blender- und glTF-Werkzeug. Die drei bearbeitbaren Quellen und die Ableitung bleiben außerhalb des Spielarchivs. Prüfsummen der zwölf Paketmodelle und Zuordnungen prüfen. |
| Klassenmerkmale | Die [eigene Blender-Quelle](../models/human/class-marks.blend) und das [eigene Skript](../scripts/export-class-marks.py) erstellen fünf eigene Formen mit Vollfarben unter den MIT-Bedingungen des Projekts. | Die bearbeitbare Quelle bleibt außerhalb des Spielarchivs. Prüfsummen von [Zuordnung](../models/human/class-marks.json) und GLB prüfen. Dieselben lokalen Werkzeuge Blender und glTF werden verwendet. |
| Erweiterte Ausrüstung | Die [starre Blender-Quelle](../models/human/gear-expansion.blend) und die [gewichtete Blender-Quelle](../models/human/wearables.blend) nutzen eigene Geometrie, Materialien und das gemeinsame JAdventure-Skelett. Beide entstehen mit dem [eigenen Skript](../scripts/export-equipment-expansion.py). Keine verknüpften Medien. | Bearbeitbare Quellen bleiben außerhalb des Archivs. Beide GLBs und die [starre](../models/human/gear-expansion.json) und [gewichtete](../models/human/wearables.json) Zuordnung anhand der Prüfsummen prüfen. Blender bleibt ein lokales Werkzeug. |
| Modellprobe zur Qualität | Die [eigene Blender-Quelle](../models/human/quality-details.blend) und das [Erstellungsskript](../scripts/export-quality-details.py) liefern eigene Reliefteile mit Vollfarben für Dolch und Robe unter den MIT-Bedingungen von JAdventure. | Die bearbeitbare Quelle bleibt außerhalb des Archivs. Prüfsummen von [Zuordnung](../models/human/quality-details.json) und GLB prüfen. Blender bleibt ein lokales Werkzeug. |
| Jungdrache | Eigene Geometrie, Gewichte, Materialien, Animationen und [Zuordnung](../models/dragon/hatchling.json). Prüfsummen von hatchling.glb und hatchling.json vor und nach dem Paketbau kontrollieren. | Dasselbe lokale Blender-Werkzeug. Die bearbeitbare [Quelle](../models/dragon/hatchling.blend) bleibt außerhalb des Spielarchivs. Keine verknüpften Medien.  Der [vereinfachte Jungdrache](../models/dragon/hatchling-simple.json) stammt aus derselben eigenen Blender-Quelle. Auch diese beiden Prüfsummen kontrollieren. |
| Hofbaukasten | Acht originale Bodenbilder und acht Wand-, Tür- und Zierteile. Codex erstellte Muster und Geometrie am 27. Dezember 2026 für JAdventure unter MIT. Der [bearbeitbare Generator](../models/build-kit/generate.py) enthält die Quellen. Keine externen Vorlagen, Bilder oder Schriften. | Die [Prüfsummen](../legal/shared/build-kit.sha256) im Quellbaum und im gemeinsamen Protokollarchiv vergleichen. Blender 5.3.1 ist ein lokales Exportwerkzeug. |
| Lokale Varianten | Im gewählten Ordner nur eigene oder freigegebene Dateien nutzen. Tests verwenden Änderungen an Spielmodellen und eigene Pixelmuster. | Lokale Dateien bleiben außerhalb der Spielarchive und Serverübertragungen. Erlaubnis für jede neue Quelle getrennt prüfen. |
| Editor | Oracle und Mitwirkende, [Eclipse Temurin](../legal/client/Temurin-NOTICE.txt) 25.0.5.1+2 und OpenJFX 27.0.1.1. GPL v2 mit Classpath-Ausnahme für entsprechend gekennzeichnete Teile. Diese Software beruht teilweise auf der Arbeit der Independent JPEG Group. | [Editorkatalog](../legal/editor/credits.tsv), [Danksagung](../legal/editor/ACKNOWLEDGEMENTS.txt), [JavaFX-Lizenz](../legal/client/javafx/LICENSE), zugehörige Ausnahmen, Dritthinweise, Rechtsdateien der Laufzeit und passende Quellen. |
| Alle drei Laufzeiten | FasterXML und Mitwirkende, Jackson 2.21.8 mit Annotations 2.21, Apache 2.0. Für eingebettete Parser und Zahlenkonvertierung gelten zusätzlich MIT- und Boost-Hinweise. | Original-JARs einschließlich aller META-INF-Dateien erhalten. |
| Alle drei Laufzeiten | Protocol Buffers Java 4.35.0, Google Inc., BSD-3-Clause | [Originalhinweis](../legal/shared/Protobuf-LICENSE.txt) und unveränderte Archive erhalten. |
| Spielmenü | Grafikkomponenten der GLB-Probe. Lokale logische Schrift aus JDK 25. Eigene Szene. Keine mitgelieferte Schrift. | Originalhinweise, Bedingungen und Haftungsausschlüsse bewahren. Siehe [Laufzeiteingaben](../legal/client/credits.tsv) und [Danksagung](../legal/client/ACKNOWLEDGEMENTS.txt). |
| Server | Quarkus 3.40.2.1, Qute Core 3.40.2.1 (Apache 2.0), Netty, Vert.x, SmallRye, Jakarta, MicroProfile, JBoss und Mitwirkende. Der [Serverkatalog](../legal/server/credits.tsv) nennt Versionen und deklarierte Bedingungen einschließlich Lizenzalternativen. | [Danksagung](../legal/server/ACKNOWLEDGEMENTS.txt), [Änderungen](../legal/server/changes.txt), [Netty-Hinweise](../legal/server/netty/NOTICE.txt), [Quellzugang](../legal/server/SOURCES.txt), [CRaC](../legal/server/crac.txt), sämtliche Originalhinweise und verpflichtender Quellzugang. |
| Verbindungspool | HikariCP 7.1.0, Brett Wooldridge, [Apache 2.0](../legal/shared/Apache-2.0.txt). | Unverändertes JAR, Quellenhinweise und Lizenz erhalten. Quellarchiv anhand der [SHA-256-Prüfsumme](../legal/server/SOURCES.txt) prüfen. |
| Datenbank | H2 Group 2.5.252, [MPL 2.0](../legal/server/MPL-2.0.txt). PostgreSQL JDBC 42.7.14 und eingebetteter OnGres-Code, BSD-2-Clause. | Treiberhinweise, [passende Quellen](../legal/server/SOURCES.txt) und Quellenzugang erhalten. PostgreSQL selbst läuft extern. |
| Bau und Tests | Maven-Plugins, Quarkus-Build und JUnit Jupiter 6.1.3. JUnit steht unter EPL 2.0. Einzelne Dateien der Bauwerkzeuge können abweichenden Lizenzen unterliegen. | Werkzeug-Caches, Tests und Berichte von Binärlieferungen ausschließen. Erzeugte Inhalte gesondert prüfen. Lombok 1.18.48 von The Project Lombok Authors dient der Übersetzung. Das unveränderte Archiv mit LICENSE einschließlich MIT- und Komponentenhinweisen im Baucache erhalten. Aus allen drei Laufzeiten ausschließen. |

Das private Spielabbild nutzt 16 gemeinsame Fremdarchive und genau drei native LWJGL-Archive für den jeweiligen Rechner. Die eingebaute Java-Laufzeit stammt aus [Temurin 25.0.5.1+2](../legal/game-image/temurin.sha256). Der lokale DEMO-Dienst enthält die geprüften Quarkus-Abhängigkeiten. [Paketinformationen](../legal/game-image/ACKNOWLEDGEMENTS.txt), Inventar des entpackten Abbilds, Java-Modullizenzen und Paketliste prüfen. Die unbenutzten jME-Bitmap-Schriften Lucida Console und Default, die Bildschirm-Joystickgrafiken und fünf Ersatzsymbole fehlen im Spielarchiv. Die übrigen jME-Einträge und Hinweise entsprechen der geprüften Quelle. Java verwendet Systemschriften. Der Bau schließt nicht geprüfte ANGLE- und Shader-Compiler-Dateien aus. Vor Weitergabe die tatsächlich enthaltenen Windows-Bibliotheken und ihre jeweiligen Quellen belegen. Eine Editorfreigabe erlaubt keine Weitergabe des Spiels.

Der Server verwendet 105 externe JARs. Die HTTP-Kompression ist deaktiviert, Brotli4j ist ausgeschlossen. Vor einer Aktivierung den nativen Codec neu prüfen. Dem Paket die unveränderten Quellen unter `sources/libraries/` und die Zuordnung `sources/libraries.tsv` beilegen. Für die [32 verzeichneten Vert.x-Dateien](../legal/server/vertx-epl.tsv) sowie die entsprechenden Jakarta- und Parsson-Anteile gilt der [EPL-2.0-Weg](../legal/server/EPL-2.0-and-alternative.txt). Wo ausdrücklich wählbar, nutzen wir bei Vert.x Apache 2.0. Die Originalhinweise bleiben erhalten.

Alle vier OnGres-Archive mit den [Serverquellen](../legal/server/SOURCES.txt) behalten. Laufzeitarchive, native Bestandteile und Quellzugang vor jeder Weitergabe neu prüfen. Frühere Desktop-Paketinventare reichen dafür nicht.

## Bei jeder Änderung

1. Vor Verwendung neue und geänderte Eingaben erfassen. Dazu gehören indirekte Bibliotheken, erzeugter Code, native Dateien, Symbole, Schriften, Modelle, Texturen, Ton, Karten, Datensätze, Übersetzungen, Dokumentation und Dienste. Verweise, private Eingaben, Zwischenspeicherung, Netzwerkzugriffe, Export und Weitergabe unterscheiden.
2. Quelle, Urheber oder Rechteinhaber, Stand, Datum, genaue Bedingungen, Änderungen, Empfänger, Beleg und Pflichten dokumentieren. Vereinbarkeit, Hinweise, Quellen und Bauskripte, Marken, Datenbankrechte, Datenschutz und Anbieterbedingungen einzeln prüfen. Öffentlicher Zugriff oder KI-Unterstützung allein belegen keine Erlaubnis. Ungeklärte Nutzungen ausschließen und eine Entscheidung nachverfolgen.
3. Isoliert bauen und aufgelöste Dateien einschließlich Plugins und Plattformvarianten mit den Originalen vergleichen. Abschließende Änderungen und neue Dateien prüfen. Beide Anleitungen, betroffene Kataloge, Originalhinweise und gegebenenfalls Website-Danksagungen aktualisieren. Bei reiner Eigenarbeit den Prüfumfang angeben. [Prüfsummen der Eingaben](../legal/inputs.sha256) erst nach Sichtung jeder Abweichung erneuern. Jede Zeile enthält einen SHA-256-Wert, zwei Leerzeichen und einen relativen Pfad.
4. Im Projektstamm mit Python ab 3.11 und Git prüfen. Zuerst die [Pakete bauen](DEVELOPMENT_de.md#bauen). Eine vertrauenswürdige Projektkopie verwenden. Hooks einmal pro Klon und nach Änderungen am Hook installieren.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py runtime
python3 scripts/check-rights.py packages
python3 scripts/test-rights.py
scripts/check-no-brew
```

Das [Prüfprogramm](../scripts/check-rights.py) prüft Spielarchive getrennt. [macOS-Prüfung](../scripts/check-macos.py) und [Homebrew-Isolation](../scripts/check-no-brew) betreffen nur das Editorabbild auf macOS arm64. Grafische Sitzung mit macOS-Entwicklungswerkzeugen verwenden. Abweichungen nie umgehen.

## Commits und Weitergabe

`git diff --cached` sichten und `.git/hooks/pre-commit` ausführen. Den ausgegebenen Befehl erst nach manueller Prüfung mit konkretem Befund und dauerhaftem Nachweis verwenden. Erneut prüfen. Die Einträge in `.git/jadventure-rights/` binden Dateibaum und Vorgänger. Pre-Push prüft auch Zwischenstände. Bei importierter Historie jede Änderung prüfen und `python3 scripts/check-rights.py review COMMIT` mit der vollständigen ID aufrufen. Befunde niemals automatisiert erzeugen. Hooks wirken lokal und können Urheberschaft nicht belegen.

Vor Weitergabe die genaue Ausgabe mit Hinweisen und zugehörigen Quellpaketen isolieren. Spielstände, Geheimnisse und private Dateien ausschließen. Verschachtelte Archive öffnen. Die folgenden Befehle mit dem tatsächlichen Verzeichnis und Ziel ausführen. Die Entscheidung außerhalb des Verzeichnisses aufbewahren.

```sh
python3 scripts/check-rights.py inventory DIRECTORY
python3 scripts/check-rights.py check DIRECTORY DESTINATION DECISION.json
```

Die Entscheidung braucht `project` mit dem Wert `JAdventure`, ein ausdrückliches `approved` mit dem Wert true, die passende `destination`, das vollständig geprüfte Inventar in `files`, eine leere Liste `open` und schriftliche Angaben zu `owner`, `date`, `version`, `rights`, `notices` und `sources`. Fehlende Belege, geänderte Dateien oder eine fehlgeschlagene Kontrolle sperren die Weitergabe. Identität und Befugnis gesondert prüfen. Der lokale Abgleich kann die Echtheit der Entscheidung nicht feststellen. Die ausgelieferten Bytes erneut vergleichen. Eine Veröffentlichung erfordert einen ausdrücklichen Auftrag.

## Private Paketprüfung

Für einen privaten Nachbau das genaue Temurin-Archiv, seine Metadaten und SBOM, die dazugehörigen OpenJDK-Quellen, Temurin-Bauskripte und OpenJFX-Quellen aufbewahren. Originalprüfsummen vor dem Entpacken prüfen. Die Signatur des JDK-Pakets und sein Home-Verzeichnis gegen JAVA_HOME prüfen. Übereinstimmende Java-Quellen belegen keinen nativen Nachbau.

Für einen privaten Nachbau Projektquellen und Rechtstexte mit dem Bau abgleichen. Jede Server- und Clientabhängigkeit über ihre binäre Prüfsumme einem Quellarchiv zuordnen. Nach dem Entpacken Pfade, Dateirechte, Prüfsummen und App-Signatur prüfen. Lokale Konten, Zwischenspeicher und Spielstände aus dem Paket heraushalten.

Für den Nachbau die entpackten Quellen in einem neuen Verzeichnis ohne target-Ordner verwenden. Werkzeugversionen und Abhängigkeitsspeicher festhalten. Fremddateien byteweise vergleichen. Bei erzeugten JARs zusätzlich jeden Eintrag nach Pfad und Prüfsumme abgleichen. Empfangene Anwendung und Server mit frischem Profil testen und die Sperre bei fehlender Lieferentscheidung prüfen.

Verschachtelte Quellarchive prüfen, ohne ihre Inhalte auszuführen. Eingebettete Werkzeuge, Testarchive, Zertifikate, Schriften und Beispielmedien separat bewerten. Unlesbare Dateien und offene Herkunftsfragen vermerken. Ein erfolgreiches Inventar begründet keine Weitergaberechte.

**Metal unter macOS.** OpenJFX 27.0.1.1 liefert `jfxshaders.metallib` im plattformspezifischen JAR `javafx-graphics`. JavaFX kann Metal weiterhin verwenden. Entwicklung, Betrieb, Paketierung und Paketprüfung von JAdventureEditor benötigen weder einen Shader-Nachbau noch einen Metal-Compiler.

Das JAR mit dem [Editorkatalog](../legal/editor/credits.tsv) abgleichen und nach dem Bau im Projektverzeichnis `python3 scripts/check-rights.py packages` ausführen. Die macOS-Prüfung vergleicht die eingebettete Bibliothek byteweise mit dem JAR-Eintrag. Bei Abweichungen die Prüfung abbrechen. Bei einem Wechsel der Grafikabhängigkeit oder Plattform Herkunft, Version, Prüfsummen, passende Quellen, Lizenzen und Hinweise erneut prüfen. Quellzugang und Befugnisse für jede konkrete Lieferung verifizieren.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md)
