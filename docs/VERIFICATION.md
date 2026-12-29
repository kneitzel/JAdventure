[English](VERIFICATION.md) · [Deutsch](VERIFICATION_de.md) · [Guide index](README.md)

# Verification

## Assessments

### V2 server foundation

| Outcome ID | Status | Observation | Check | Environment |
| --- | --- | --- | --- | --- |
| JADV-206/A | Complete | The build generates Java types, the reference frame remains compatible and the HTTP listener starts. | [GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) | [P212](ACCEPTANCE.md#p212-check-the-server-and-contract) · macOS arm64, JDK 25.0.5.1 |
| JADV-209/A | Complete | Players and their subclasses save under the derived ID and reload as their concrete type. | [PersistenceTest](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java) | [P215](ACCEPTANCE.md#p215-check-the-player-json-round-trip) · macOS arm64, JDK 25.0.5.1 |
| JADV-210/A | Complete | The copy retains the player's attribute map and has a fresh player, inventory, stack and potion without a configured store directory. | [copiesPlayerAndInventoryInMemory](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java#L69) | [P216](ACCEPTANCE.md#p216-check-an-in-memory-copy) · macOS arm64, JDK 25.0.5.1 |
| JADV-210/B | Complete | Copying an object whose class does not meet the public restoration contract raises `IllegalArgumentException`. | [rejectsCopyOfTypeWithoutPublicRestorationContract](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java#L92) | [P216](ACCEPTANCE.md#p216-check-an-in-memory-copy) · macOS arm64, JDK 25.0.5.1 |

## Verification by rule

| Rule | Implementation | Evidence |
| --- | --- | --- |
| JADV-206 | [account.proto](../protocol/src/main/resources/account.proto), [server/pom.xml](../server/pom.xml) | [GeneratedContractTest](../server/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) |
| JADV-209 | [Persistence](../server/src/main/java/de/jadventure/application/world/Persistence.java), [PersistenceId](../server/src/main/java/de/jadventure/application/world/PersistenceId.java), [PersistenceBeans](../server/src/main/java/de/jadventure/bootstrap/PersistenceBeans.java) | [PersistenceTest](../server/src/test/java/de/jadventure/application/world/PersistenceTest.java) |
| JADV-210 | [Persistence.copy](../server/src/main/java/de/jadventure/application/world/Persistence.java#L68) | [P216](ACCEPTANCE.md#p216-check-an-in-memory-copy) |

---

[English](VERIFICATION.md) · [Deutsch](VERIFICATION_de.md) · [Guide index](README.md)
