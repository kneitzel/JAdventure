[English](VERIFICATION.md) · [Deutsch](VERIFICATION_de.md) · [Dokumentation](README_de.md)

# Verifikation

## Prüfergebnisse

### V2-Servergrundlage

| Ergebnis-ID | Status | Beobachtung | Prüfnachweis | Umgebung |
| --- | --- | --- | --- | --- |
| JADV-206/A | Complete | Der Build erzeugt die Java-Typen, der Referenzrahmen bleibt kompatibel und der HTTP-Listener startet. | [GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) | [P212](ACCEPTANCE_de.md#p212-server-und-spielvertrag-prüfen) · macOS arm64, JDK 25.0.5.1 |
| JADV-209/A | Complete | Spieler und Unterklassen werden unter der abgeleiteten ID gespeichert und als konkreter Typ geladen. | [PersistenceTest](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java) | [P215](ACCEPTANCE_de.md#p215-spieler-json-rundlauf-prüfen) · macOS arm64, JDK 25.0.5.1 |
| JADV-210/A | Complete | Die Kopie behält die Attribut-Map des Spielers. Spieler, Inventar, Stapel und Trank entstehen auch ohne konfiguriertes Speicherverzeichnis neu. | [copiesPlayerAndInventoryInMemory](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java#L69) | [P216](ACCEPTANCE_de.md#p216-kopie-im-speicher-prüfen) · macOS arm64, JDK 25.0.5.1 |
| JADV-210/B | Complete | Kopieren eines Objekts, dessen Klasse den öffentlichen Wiederherstellungsvertrag nicht erfüllt, meldet `IllegalArgumentException`. | [rejectsCopyOfTypeWithoutPublicRestorationContract](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java#L92) | [P216](ACCEPTANCE_de.md#p216-kopie-im-speicher-prüfen) · macOS arm64, JDK 25.0.5.1 |

## Verifikation nach Regel

| Regel | Implementierung | Nachweis |
| --- | --- | --- |
| JADV-206 | [account.proto](../protocol/src/main/resources/account.proto), [server/pom.xml](../server/pom.xml) | [GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) |
| JADV-209 | [Persistence](../server/src/main/java/de/jadventure/application/world/Persistence.java), [PersistenceId](../server/src/main/java/de/jadventure/application/world/PersistenceId.java), [PersistenceBeans](../server/src/main/java/de/jadventure/bootstrap/PersistenceBeans.java) | [PersistenceTest](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java) |
| JADV-210 | [Persistence.copy](../server/src/main/java/de/jadventure/application/world/Persistence.java#L68) | [P216](ACCEPTANCE_de.md#p216-kopie-im-speicher-prüfen) |

---

[English](VERIFICATION.md) · [Deutsch](VERIFICATION_de.md) · [Dokumentation](README_de.md)
