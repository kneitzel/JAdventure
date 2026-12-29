[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Dokumentation](README_de.md)

# Betrieb

## Inhalt

1. [Server lokal starten](#server-lokal-starten)
2. [Snapshot-Verzeichnis](#snapshot-verzeichnis)

## Server lokal starten

JDK 25 verwenden. Auf macOS arm64 wählt der Wrapper das konfigurierte
Temurin 25.0.5.1+2. Im Projektverzeichnis ausführen.

```sh
./mvnw -B -ntp clean package
java -jar server/target/quarkus-app/quarkus-run.jar
```

Den Listener unter `127.0.0.1:8790` mit `curl -i http://127.0.0.1:8790/`
prüfen. HTTP 404 zeigt an, dass der Listener läuft. Bei belegtem Port den
Java-Aufruf mit `-Dquarkus.http.port=8791` vor `-jar` starten. Mit
Strg+C den eigenen Prozess beenden.

## Snapshot-Verzeichnis

Für lokale Dateizugriffe beim Java-Start
`-Djadventure.v2.persistence.directory=/pfad/zu/snapshots` vor `-jar`
setzen und das beschreibbare Verzeichnis vorab anlegen. Den Ordner zum
Sichern beim gestoppten Server kopieren. Für Tests ein leeres
temporäres Verzeichnis verwenden.

---

[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Dokumentation](README_de.md)
