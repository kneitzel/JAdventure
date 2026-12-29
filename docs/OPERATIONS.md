[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Guide index](README.md)

# Operations

## Contents

1. [Start the server locally](#start-the-server-locally)
2. [Snapshot directory](#snapshot-directory)

## Start the server locally
<!-- doc: id=v2.start kind=troubleshooting audience=operator -->
<!-- relates: JADV-206 -->

Use JDK 25. On macOS arm64 the wrapper selects the configured Temurin
25.0.5.1+2. Run from the project root.

```sh
./mvnw -B -ntp clean package
java -jar server/target/quarkus-app/quarkus-run.jar
```

Check the listener on `127.0.0.1:8790` with `curl -i http://127.0.0.1:8790/`.
HTTP 404 indicates that the listener is running. If the port is occupied,
start Java with `-Dquarkus.http.port=8791` before `-jar`. Press Ctrl+C to
stop your process.

## Snapshot directory
<!-- doc: id=v2.snapshots kind=troubleshooting audience=operator -->
<!-- relates: JADV-209 -->

For local file operations create a writable directory and pass
`-Djadventure.v2.persistence.directory=/path/to/snapshots` before `-jar`.
To back up snapshots, copy the directory with the server stopped. Use an
empty temporary directory for tests.

---

[English](OPERATIONS.md) · [Deutsch](OPERATIONS_de.md) · [Guide index](README.md)
