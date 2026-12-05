# syntax=docker/dockerfile:1
#
# One-command run:   docker build -t bondstream . && docker run --rm bondstream
# Full test suite:   docker build --target test .          (Maven: unit, property, golden, concurrency, API tests)
#
# Design for a fast cold start: the runtime has zero third-party dependencies, so the default image is built with
# plain javac + jlink (no Maven download) and runs on a 2-module custom JRE on the bare Ubuntu base, which is the
# very first layer of the JDK image. A cold build therefore downloads ONE image (~214 MB compressed).
#
# Pinning: every image by digest; Maven by version + SHA-256; Maven plugins/libraries by exact version in pom.xml
# (maven-enforcer bans ranges/SNAPSHOTs) and library jars by SHA-256 in maven-dependencies.sha256.

ARG JDK_IMAGE=eclipse-temurin:21.0.13.1_2-jdk-noble@sha256:43151467884a80872f6b3683c08969a8d07188ce3d0c357da52bb7e931c350c1
ARG BASE_IMAGE=ubuntu:noble@sha256:168a88cc61bdd95c8f871e3903d4e0a525e340c2b28a70dadd6d1503ecc7c391

# ---- build: compile, package (reproducible timestamp) and jlink a minimal runtime ----
FROM ${JDK_IMAGE} AS build
WORKDIR /src
COPY src/main src/main
RUN find src/main/java -name '*.java' | sort > /tmp/sources \
 && javac --release 21 -encoding UTF-8 -d /classes @/tmp/sources \
 && cp -r src/main/resources/. /classes/ \
 && jar --create --file /bondstream.jar --main-class bondstream.app.Main --date=2026-12-06T00:00:00Z -C /classes . \
 && jlink --add-modules "$(jdeps --print-module-deps --ignore-missing-deps /bondstream.jar)" \
          --strip-debug --no-man-pages --no-header-files --compress=zip-6 --output /jre \
 && /jre/bin/java -jar /bondstream.jar help > /dev/null

# ---- test (opt-in target): the whole Maven suite inside the same pinned JDK ----
FROM ${JDK_IMAGE} AS test
ADD --checksum=sha256:7a9cdf674fc1703d6382f5f330b3d110ea1b512b51f1652846d9e4e8a588d766 \
    https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.tar.gz /tmp/maven.tar.gz
RUN tar -xzf /tmp/maven.tar.gz -C /opt && ln -s /opt/apache-maven-3.9.9/bin/mvn /usr/local/bin/mvn
WORKDIR /src
COPY pom.xml maven-dependencies.sha256 ./
COPY .mvn .mvn
# resolve in its own layer, then verify every library jar against the checksum lockfile
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:resolve dependency:resolve-plugins \
 && cd /root/.m2/repository && grep -v '^#' /src/maven-dependencies.sha256 | sha256sum -c --quiet -
COPY src src
COPY tests tests
COPY data data
RUN --mount=type=cache,target=/root/.m2 mvn -B verify

# ---- runtime (default target): custom JRE + jar + sample data, non-root ----
FROM ${BASE_IMAGE} AS runtime
COPY --from=build /jre /opt/jre
COPY --from=build /bondstream.jar /app/bondstream.jar
COPY data /app/data
ENV PATH=/opt/jre/bin:$PATH
WORKDIR /app
RUN mkdir -p /app/results && chmod 0777 /app/results
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseParallelGC", "-XX:MaxRAMPercentage=75", "-jar", "/app/bondstream.jar"]
CMD ["run", "--data", "data/sample", "--out", "results"]
