FROM eclipse-temurin:25.0.5.1_2-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS temurin
FROM postgres:17.12-bookworm@sha256:b05ed042e6779f57c6a9b67eb475035c254a7ac8b6dfb1280491aa5bd83da3b8

# Retain the checked JDK intact, including its legal directory, and use the matching PostgreSQL tools.
COPY --from=temurin /opt/java/openjdk /opt/java/openjdk
COPY --chown=postgres:postgres app/ /opt/jadv/app/
COPY game-entrypoint /opt/jadv/game-entrypoint
ENV JAVA_HOME=/opt/java/openjdk
ENV PATH="/opt/java/openjdk/bin:${PATH}"
RUN install -d -o postgres -g postgres -m 0700 /var/lib/jadv /var/lib/jadv/test /var/lib/jadv/backup
WORKDIR /var/lib/jadv
ENTRYPOINT ["/opt/jadv/game-entrypoint"]
CMD ["boot"]
