# syntax=docker/dockerfile:1

# ---- 1. Build the jar -------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Dependencies change far less often than source. Resolving them from pom.xml alone
# lets Docker reuse this layer until the pom changes.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp dependency:go-offline

COPY src ./src
# Tests run in CI (they need Docker for Testcontainers), not during the image build.
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests

# ---- 2. Split the jar into layers -------------------------------------------
# Third-party libraries, the Spring Boot loader and the application's own classes
# become separate image layers. A code-only change then ships a few hundred KB
# instead of the whole ~80 MB jar.
FROM eclipse-temurin:21-jre AS layers
WORKDIR /workspace
COPY --from=build /workspace/target/*.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# ---- 3. Runtime image --------------------------------------------------------
FROM eclipse-temurin:21-jre
WORKDIR /application

# Never run a network-facing process as root. The UID is numeric and fixed so that
# Kubernetes can verify "runAsNonRoot" without resolving a user name.
RUN groupadd --system --gid 10001 seatsurge \
    && useradd --system --uid 10001 --gid seatsurge --no-create-home seatsurge

COPY --from=layers /workspace/extracted/dependencies/ ./
COPY --from=layers /workspace/extracted/spring-boot-loader/ ./
COPY --from=layers /workspace/extracted/snapshot-dependencies/ ./
COPY --from=layers /workspace/extracted/application/ ./

USER 10001:10001
EXPOSE 8080

# Size the heap from the container's memory limit rather than the host's, and die
# loudly on OutOfMemoryError so the orchestrator restarts a clean instance.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["java", "-jar", "application.jar"]
