[English](RIGHTS.md) · [Deutsch](RIGHTS_de.md) · [Guide index](README.md)

# Rights and notices

| Input | Origin and handling |
| --- | --- |
| Application and schema | JAdventure, MIT. The original licence is retained. [MIT](../legal/shared/JAdventure-MIT.txt) |
| Maven Wrapper | Apache Software Foundation, Wrapper 3.2.0 and Maven 3.9.11. Original notices and the documented local Temurin selection are retained. [NOTICE](../legal/wrapper/NOTICE.txt) · [Apache 2.0](../legal/shared/Apache-2.0.txt) |
| Protobuf | Google and contributors. Protobuf and protoc 4.35.0 use BSD-3-Clause, and the Ascopes Protobuf Maven Plugin 5.1.11 uses Apache 2.0. The compiler and plugin stay in the build toolchain. [Protobuf](../legal/shared/Protobuf-LICENSE.txt) |
| Server runtime | Quarkus 3.40.2.1, Jackson 2.21.8 and catalogued transitive components. Original archives retain notices and terms. Review access to required sources separately for each delivery. [Inventar](../legal/server/credits.tsv) · [Sources](../legal/server/SOURCES.txt) |
| Build and tests | Lombok 1.18.48 (MIT with embedded notices) and JUnit Jupiter 6.1.3 (EPL 2.0) remain outside the server runtime. |

## Local review

Review the complete change including new files before use and delivery. Record the source, scope and rights finding. Local Git checks bind the manual finding to the reviewed tree. The checksums alone grant no approval.

```sh
python3 scripts/check-rights.py install
python3 scripts/check-rights.py doctor
python3 scripts/check-rights.py inputs
python3 scripts/check-rights.py packages
```

For a future delivery, review original notices, corresponding sources and the exact package files. The inventory requires a separate decision for project `JAdventure-v2`.

---

[English](RIGHTS.md) · [Deutsch](RIGHTS_de.md) · [Guide index](README.md)
