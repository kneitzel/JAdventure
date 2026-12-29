[English](RIGHTS.md) · [Deutsch](RIGHTS_de.md) · [Dokumentation](README_de.md)

# Rechte und Hinweise

| Eingabe | Herkunft und Behandlung |
| --- | --- |
| Anwendung und Schema | JAdventure, MIT. Die ursprüngliche Lizenz bleibt erhalten. [MIT](../legal/shared/JAdventure-MIT.txt) |
| Maven Wrapper | Apache Software Foundation, Wrapper 3.2.0 und Maven 3.9.11. Originalhinweise und die dokumentierte lokale Temurin-Auswahl bleiben erhalten. [NOTICE](../legal/wrapper/NOTICE.txt) · [Apache 2.0](../legal/shared/Apache-2.0.txt) |
| Protobuf | Google und Mitwirkende. Protobuf und protoc 4.35.0 BSD-3-Clause, Ascopes-Protobuf-Maven-Plugin 5.1.11 Apache 2.0. Der Compiler und das Plugin bleiben Build-Eingaben. [Protobuf](../legal/shared/Protobuf-LICENSE.txt) |
| Serverlaufzeit | Quarkus 3.40.2.1, Jackson 2.21.8 sowie die im Katalog erfassten transitiven Komponenten. Originalarchive mit Hinweisen und Lizenztexten bleiben erhalten. Den Zugang zu erforderlichen Quellen für jede Auslieferung separat prüfen. [Inventar](../legal/server/credits.tsv) · [Sources](../legal/server/SOURCES.txt) |
| Build und Tests | Lombok 1.18.48 (MIT mit eingebetteten Hinweisen) und JUnit Jupiter 6.1.3 (EPL 2.0) bleiben außerhalb der Serverlaufzeit. |

## Lokale Prüfung

Vor Verwendung und vor Weitergabe den gesamten Änderungsstand einschließlich neuer Dateien prüfen. Quelle, Nutzungsumfang und Rechtebefund erfassen. Lokale Git-Prüfungen binden den manuell dokumentierten Befund an den geprüften Baum. Die Prüfsummen selbst begründen keine Freigabe.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
```

Für eine spätere Auslieferung Originalhinweise, entsprechende Quellen und exakte Paketdateien prüfen. Das Inventar braucht eine getrennte Entscheidung für Projekt `JAdventure-v2`.

---

[English](RIGHTS.md) · [Deutsch](RIGHTS_de.md) · [Dokumentation](README_de.md)
