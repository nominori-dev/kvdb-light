# syntax=docker/dockerfile:1
FROM rust:1-slim-bookworm AS native
WORKDIR /build
COPY kvdb-native/ ./
RUN cargo build --release --locked

FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY kvdb-core/ kvdb-core/
COPY kvdb-dbms/ kvdb-dbms/
COPY --from=native /build/target/release/libkvdb_native.so kvdb-native/target/release/
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw -B -ntp package -pl kvdb-dbms -am -DskipTests -Prust -Dexec.skip
RUN mkdir /data

FROM gcr.io/distroless/java21-debian13:nonroot
WORKDIR /app
COPY --from=build --chown=65532:65532 /data/ /data/
COPY --from=build /build/kvdb-dbms/target/quarkus-app/ /app/

ENV QUARKUS_HTTP_HOST=0.0.0.0 \
    KVDB_DATA_DIR=/data
EXPOSE 8080
USER 65532:65532
ENTRYPOINT ["/usr/bin/java", "-jar", "/app/quarkus-run.jar"]
CMD ["serve"]
