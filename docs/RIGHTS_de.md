[![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md) · [Übersicht](README_de.md)

# Lizenzhinweise und Rechteprüfung

**Geländebilder.** Nur eigenes Material nach Prüfung aller Eingaben verwenden. Herkunft, Urheber und Erlaubnis für das Spiel, die Übertragung an Spieler und den lokalen Zwischenspeicher festhalten. Die aufgezeichnete Erklärung belegt die abgegebene Angabe. Sie kann allein keine Urheberschaft nachweisen. Fremde Bilder und ungeklärte Rechte ausschließen. Betreiber sollten die Originalnachweise mit der Prüfsumme aufbewahren. Tests nutzen ausschließlich erzeugte geometrische Pixelwerte in temporären Verzeichnissen. Die Weitergabe der Pakete bleibt eine eigene Entscheidung.

**Private Prüfung. Die Weitergabe von App und Server bleibt gesperrt.** Das Temurin-Image bestand den Test mit gesperrtem Homebrew-Zugriff lokal und nach einem unabhängigen Neubau auf einem zweiten Mac mit Apple Silicon. Der Linux-Test umfasst Protokoll, Welt und Server. Vor einer Lieferung die endgültigen Dateien, Hinweise, zugehörigen Quellen, Nutzungsrechte und das konkrete Ziel prüfen. Die [MIT-Lizenz](../legal/shared/JAdventure-MIT.txt) von JAdventure ersetzt keine Bedingungen Dritter.

## Danksagungen

| Verwendung | Komponenten und Bedingungen | Was erhalten bleiben muss |
| --- | --- | --- |
| Bau aus Quellen | Apache Software Foundation, Maven Wrapper 3.2.0 und Maven 3.9.11. Der Wrapper ist enthalten. Maven selbst wird heruntergeladen. | [Apache 2.0](../legal/shared/Apache-2.0.txt), [Wrapper-Hinweis](../legal/wrapper/NOTICE.txt), JAR und Skriptköpfe. Die [Wrapper-Änderung](../legal/wrapper/README.txt) wählt Temurin unter macOS. |
| Desktop | Oracle und Mitwirkende, [Eclipse Temurin](../legal/client/Temurin-NOTICE.txt) 25.0.5.1+2 und OpenJFX 27.0.1.1. GPL v2 mit Classpath-Ausnahme für entsprechend gekennzeichnete Teile. Diese Software beruht teilweise auf der Arbeit der Independent JPEG Group. | [Clientkatalog](../legal/client/credits.tsv), [Danksagung](../legal/client/ACKNOWLEDGEMENTS.txt), [JavaFX-Lizenz](../legal/client/javafx/LICENSE), zugehörige Ausnahmen, Dritthinweise, Rechtsdateien der Laufzeit und passende Quellen. |
| Beide Prozesse | FasterXML und Mitwirkende, Jackson 2.21.8 mit Annotations 2.21, Apache 2.0. Für eingebettete Parser und Zahlenkonvertierung gelten zusätzlich MIT- und Boost-Hinweise. | Original-JARs einschließlich aller META-INF-Dateien erhalten. |
| Client und Server | Protocol Buffers Java 4.35.0, Google Inc., BSD-3-Clause | [Originalhinweis](../legal/shared/Protobuf-LICENSE.txt) und unveränderte Archive erhalten. |
| Docking | NeitzelLib fx 1.0.13 von Konrad Neitzel und SLF4J API 2.0.18 von QOS.ch, beide MIT. | [NeitzelLib-Hinweis](../legal/client/NeitzelLib-MIT.txt) und SLF4J-Hinweis im unveränderten Archiv erhalten. |
| Server | Quarkus 3.40.2.1, Qute Core 3.40.2.1 (Apache 2.0), Netty, Vert.x, SmallRye, Jakarta, MicroProfile, JBoss und Mitwirkende. Der [Serverkatalog](../legal/server/credits.tsv) nennt Versionen und deklarierte Bedingungen einschließlich Lizenzalternativen. | [Danksagung](../legal/server/ACKNOWLEDGEMENTS.txt), [Änderungen](../legal/server/changes.txt), [Netty-Hinweise](../legal/server/netty/NOTICE.txt), [Quellzugang](../legal/server/SOURCES.txt), [CRaC](../legal/server/crac.txt), sämtliche Originalhinweise und verpflichtender Quellzugang. |
| Verbindungspool | HikariCP 7.1.0, Brett Wooldridge, [Apache 2.0](../legal/shared/Apache-2.0.txt). | Unverändertes JAR, Quellenhinweise und Lizenz erhalten. Quellarchiv anhand der [SHA-256-Prüfsumme](../legal/server/SOURCES.txt) prüfen. |
| Datenbank | H2 Group 2.5.252, [MPL 2.0](../legal/server/MPL-2.0.txt). PostgreSQL JDBC 42.7.14 und eingebetteter OnGres-Code, BSD-2-Clause. | Treiberhinweise, [passende Quellen](../legal/server/SOURCES.txt) und Quellenzugang erhalten. PostgreSQL selbst läuft extern. |
| Bau und Tests | Maven-Plugins, Quarkus-Build und JUnit Jupiter 6.1.3. JUnit steht unter EPL 2.0. Einzelne Dateien der Bauwerkzeuge können abweichenden Lizenzen unterliegen. | Werkzeug-Caches, Tests und Berichte von Binärlieferungen ausschließen. Erzeugte Inhalte gesondert prüfen. Lombok 1.18.48 von The Project Lombok Authors dient der Übersetzung. Das unveränderte Archiv mit LICENSE einschließlich MIT- und Komponentenhinweisen im Baucache erhalten. Aus beiden Laufzeitpaketen ausschließen. |

Die letzte Spalte jedes Katalogs identifiziert das geprüfte Archiv über SHA-256. Ein senkrechter Strich trennt POM-Angaben. Vor der Lizenzwahl Dateiköpfe und tatsächliche Alternativen prüfen. JavaFX-Einträge bezeichnen Eingaben für die zusammengebaute Laufzeit. Andere Einträge bezeichnen unveränderte Bibliotheks-JARs. Der Client enthält Hinweise unter `Contents/app/legal/` und `Contents/runtime/Contents/Home/legal/`. Im Server-JAR unter `quarkus-app/app/` stehen die Ergänzungen in `META-INF/jadventure/`.

Der Desktopeditor enthält zusätzlich das eigene Modul `world`. Die Paketprüfung vergleicht es bytegenau mit dem Servermodul. Die Rechte jeder importierten Welt vor einer Weitergabe gesondert prüfen.

Der Server verwendet 105 externe JARs. Die HTTP-Kompression ist deaktiviert, Brotli4j ist ausgeschlossen. Vor einer Aktivierung den nativen Codec neu prüfen. Dem Paket die unveränderten Quellen unter `sources/libraries/` und die Zuordnung `sources/libraries.tsv` beilegen. Für die [32 verzeichneten Vert.x-Dateien](../legal/server/vertx-epl.tsv) sowie die entsprechenden Jakarta- und Parsson-Anteile gilt der [EPL-2.0-Weg](../legal/server/EPL-2.0-and-alternative.txt). Wo ausdrücklich wählbar, nutzen wir bei Vert.x Apache 2.0. Die Originalhinweise bleiben erhalten.

Für die aktuelle Bibliotheksergänzung alle 105 Servereinträge und 10 Desktopeinträge prüfen. Neben vier eingebundenen JavaFX-Eingaben sind fünf Desktoparchive auch im Server enthalten. Insgesamt 110 Bibliotheksquellen prüfen, davon 106 primäre Archive und vier Ergänzungen. Die 106 unterschiedlichen Quellstände mit passenden Prüfsummen einschließlich NeitzelLib fx aus Tag v1.0.13 beilegen. Zusätzlich die vier OnGres-Archive mit den Prüfsummen aus den [Serverquellen](../legal/server/SOURCES.txt) beilegen. Das Treiberquellarchiv enthält diese Klassen nicht. Laufzeit, native JavaFX-Eingaben und vollständige Projektquellen separat prüfen. Eine geprüfte Quellenliste erlaubt keine Weitergabe.

## Bei jeder Änderung

1. Vor Verwendung neue und geänderte Eingaben erfassen. Dazu gehören indirekte Bibliotheken, erzeugter Code, native Dateien, Symbole, Schriften, Modelle, Texturen, Ton, Karten, Datensätze, Übersetzungen, Dokumentation und Dienste. Verweise, private Eingaben, Zwischenspeicherung, Netzwerkzugriffe, Export und Weitergabe unterscheiden.
2. Quelle, Urheber oder Rechteinhaber, Stand, Datum, genaue Bedingungen, Änderungen, Empfänger, Beleg und Pflichten dokumentieren. Vereinbarkeit, Hinweise, Quellen und Bauskripte, Marken, Datenbankrechte, Datenschutz und Anbieterbedingungen einzeln prüfen. Öffentlicher Zugriff oder KI-Unterstützung allein belegen keine Erlaubnis. Ungeklärte Nutzungen ausschließen und eine Entscheidung nachverfolgen.
3. Isoliert bauen und aufgelöste Dateien einschließlich Plugins und Plattformvarianten mit den Originalen vergleichen. Abschließende Änderungen und neue Dateien prüfen. Beide Anleitungen, betroffene Kataloge, Originalhinweise und gegebenenfalls Website-Danksagungen aktualisieren. Bei reiner Eigenarbeit den Prüfumfang angeben. [Prüfsummen der Eingaben](../legal/inputs.sha256) erst nach Sichtung jeder Abweichung erneuern. Jede Zeile enthält einen SHA-256-Wert, zwei Leerzeichen und einen relativen Pfad.
4. Im Projektstamm mit Python ab 3.11 und Git prüfen. Zuerst die [Pakete bauen](DEVELOPMENT_de.md#bauen). Eine vertrauenswürdige Projektkopie verwenden. Hooks einmal pro Klon und nach Änderungen am Hook installieren.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
python3 scripts/test-rights.py
scripts/check-no-brew
```

Das [Prüfskript](../scripts/check-rights.py) erwartet die geprüfte Struktur für macOS arm64. Jede weitere Plattform benötigt eine eigene Prüfung. Die Paketprüfung vergleicht Archive, Klassentransformationen und Hinweise. Die [macOS-Prüfung](../scripts/check-macos.py) vergleicht Modulhinweise, Starter, Icon, native Sektionen und JavaFX-Bibliotheken mit den ausgewählten Eingaben. Der [isolierte Test](../scripts/check-no-brew) benötigt eine grafische Sitzung und die macOS-Entwicklerwerkzeuge. Er versetzt eine Kopie, startet beide Spieler mit Teststand und sperrt Lesezugriffe auf beide Homebrew-Verzeichnisse. Zwei OK-Meldungen erwarten. Für eine erhaltene Kopie den App-Pfad und das Serververzeichnis als Argumente übergeben. Bei Abweichungen keine Prüfsummen ungeprüft aus dem neuen Bau übernehmen.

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

**Metal unter macOS.** OpenJFX 27.0.1.1 liefert `jfxshaders.metallib` im plattformspezifischen JAR `javafx-graphics`. JavaFX kann Metal weiterhin verwenden. Entwicklung, Betrieb, Paketierung und Paketprüfung von JAdventure benötigen weder einen Shader-Nachbau noch einen Metal-Compiler.

Das JAR mit dem [Clientkatalog](../legal/client/credits.tsv) abgleichen und nach dem Bau im Projektverzeichnis `python3 scripts/check-rights.py packages` ausführen. Die macOS-Prüfung vergleicht die eingebettete Bibliothek byteweise mit dem JAR-Eintrag. Bei Abweichungen die Prüfung abbrechen. Bei einem Wechsel der Grafikabhängigkeit oder Plattform Herkunft, Version, Prüfsummen, passende Quellen, Lizenzen und Hinweise erneut prüfen. Quellzugang und Befugnisse für jede konkrete Lieferung verifizieren.

---

[Übersicht](README_de.md) · [![UK](images/uk.png) English](RIGHTS.md) · [![DE](images/de.png) Deutsch](RIGHTS_de.md)
