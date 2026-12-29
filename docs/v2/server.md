[![UK](../images/uk.png) English](server.md) · [![DE](../images/de.png) Deutsch](server_de.md) · [Guide index](../README.md)

# JAdventure V2 server

## Generate the protocol classes

The Maven module `game-server-v2` builds `de.jadventure:game-server:2.0.0-SNAPSHOT`. From the JAdventure root, use the Maven wrapper with JDK 25. [Server POM](../../game-server-v2/pom.xml) · [Parent POM](../../pom.xml)

```sh
./mvnw -B -ntp -pl game-server-v2 -am clean generate-sources
```

| Step | Input or output |
| --- | --- |
| Select the schema | The server POM resolves `../protocol/src/main/resources` from the module directory and includes only `account.proto`. The schema imports `google/protobuf/struct.proto`, supplied with the Protobuf tooling. |
| Generate Java | `io.github.ascopes:protobuf-maven-plugin:5.1.11` runs its `generate` goal in `generate-sources`. The parent property `protobuf.version` selects `protoc` 4.35.0 and the server's `protobuf-java` 4.35.0 runtime. Maven resolves build tools and dependencies. |
| Compile | The plugin registers `game-server-v2/target/generated-sources/protobuf/` as a Java source root. The schema option `java_package` puts the classes under `de.jadventure.facade.game.client.protocol`. With `java_multiple_files = true`, types such as `Account`, `Transport`, `Roster` and `Play` have their own files. `AccountProtocol` holds the file descriptor. Protobuf message names retain the `org.jadv.protocol` namespace. |

Edit the shared [schema](../../protocol/src/main/resources/account.proto) for a contract change and regenerate. Maven recreates the Java files under `target/` from that input. Review field numbers, presence and compatibility with the existing protocol codec and the [version policy](protocol.md#scope-and-versions). The server module reads the schema from the same checkout.

## Check the generated contract

From the same directory, build both V2 modules along with the existing protocol tests.

```sh
./mvnw -B -ntp -pl protocol,client-v2,game-server-v2 -am clean package
```

Expect a successful `protoc` invocation, Java compilation, and a passing `GeneratedContractTest`. The test decodes the v3 reference payload, checks the Protobuf name `org.jadv.protocol.Account`, verifies that empty `Play` is present, reproduces the selected bytes and checks that clearing `Play` removes its presence. If generation fails, check Maven dependency resolution and the schema path in the server POM before compiling again. [Generated contract test](../../game-server-v2/src/test/java/de/jadventure/facade/game/client/protocol/GeneratedContractTest.java) · [P212](../ACCEPTANCE.md#p212-check-the-v2-server-and-contract)

The package contains the local Quarkus HTTP bootstrap. At this stage the server has no game endpoint or persistence. Follow the [local startup check](../OPERATIONS.md#separate-processes) for the listener on `127.0.0.1:8790`. [Server configuration](../../game-server-v2/src/main/resources/application.properties) · [Client status](client.md) · [JADV-206](../SPECIFICATION.md#v2-server-foundation)

---

[Guide index](../README.md) · [![UK](../images/uk.png) English](server.md) · [![DE](../images/de.png) Deutsch](server_de.md)
