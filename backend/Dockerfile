# syntax=docker/dockerfile:1.7
ARG CORRETTO_BUILD_IMAGE=amazoncorretto:21.0.13-al2023@sha256:c846698de3d37ba3d6652d469bc3bcef46d9ce84148dcdea574a07c5ff3baf17
ARG CORRETTO_RUNTIME_IMAGE=amazoncorretto:21.0.13-al2023-headless@sha256:ffc954d9f2bb0d7d3d1ff01ad420ec3f4d44334275b6e39002f60f365bf7e1a8
FROM ${CORRETTO_BUILD_IMAGE} AS build
ARG AL2023_RELEASE=2023.12.20261204
RUN dnf upgrade --releasever=${AL2023_RELEASE} --refresh -y \
    && dnf install --releasever=${AL2023_RELEASE} -y unzip \
    && dnf clean all \
    && rm -rf /var/cache/dnf
WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw
RUN --mount=type=cache,target=/root/.m2/repository ./mvnw -B -ntp -DskipTests dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2/repository ./mvnw -B -ntp -DskipTests package

FROM ${CORRETTO_RUNTIME_IMAGE} AS runtime
ARG AL2023_RELEASE=2023.12.20261204
RUN dnf upgrade --releasever=${AL2023_RELEASE} --refresh -y \
    && dnf install --releasever=${AL2023_RELEASE} -y curl-minimal \
    && dnf clean all \
    && rm -rf /var/cache/dnf \
    && mkdir -p /app /var/lib/licitahub/private-documents \
    && chown -R 10001:10001 /app /var/lib/licitahub
WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/target/licitahub-0.1.0.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=4s --start-period=90s --retries=3 \
  CMD curl --fail --silent http://127.0.0.1:8081/actuator/health >/dev/null || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-Dfile.encoding=UTF-8", "-jar", "/app/app.jar"]
