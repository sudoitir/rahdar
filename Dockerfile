# syntax=docker/dockerfile:1
# Rahdar: one image, the React SPA baked into the Spring Boot jar.
#
# Both build stages run on the runner's own platform. Their output is identical on every
# architecture, and building them under QEMU for arm64 was ten times slower for no different bytes.

# ── 1. Frontend ──────────────────────────────────────────────────────────────
FROM --platform=$BUILDPLATFORM node:26-bookworm-slim@sha256:91800df00693b328158b9ed5ed77eb28d63afdba500fed37789eed57dc17e214 AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

# ── 2. Jar ───────────────────────────────────────────────────────────────────
# The `frontend` profile is skipped: the stage above already built dist.
FROM --platform=$BUILDPLATFORM maven:3.10.3-eclipse-temurin-25@sha256:76d19431f9ac48f100fc7b0ba10590c643816dfbe302edc8edeca954c4772cbd AS app
WORKDIR /src
# A download that Maven Central refuses is tried again from a mirror, as in CI.
COPY scripts/ci/retry-resolution.sh ./scripts/ci/
COPY .github/ci/maven-mirror.xml ./.github/ci/
COPY pom.xml ./
RUN scripts/ci/retry-resolution.sh mvn -q -e -B dependency:go-offline
COPY src/ ./src/
COPY --from=web /web/dist/ ./src/main/resources/static/
COPY --from=web /web/sourcemaps/ ./src/main/resources/console-sourcemaps/
# Sources are formatted and checked in development and CI; the formatter is dozens of downloads of no use here.
RUN scripts/ci/retry-resolution.sh mvn -q -B clean package -DskipTests -Dspotless.skip
# Unpacked: app.jar beside its libraries in lib/. Run as one file, every class is read through one lock of Spring Boot's
# nested jar, and on a busy machine the threads that wait for it can hold every carrier the one that has it needs:
# Rahdar then hangs for good moments after its start.
RUN cp target/rahdar-exec.jar app.jar && java -Djarmode=tools -jar app.jar extract --destination /unpacked

# ── 3. Runtime (Ubuntu 26.04 LTS "resolute") ─────────────────────────────────
# Distribution security updates are applied here: a fix reaches the archive days before a new
# base image carries it, and the image scan fails on a fixable high finding. The base is Temurin
# 25.0.5, which carries the OpenJDK fixes the previous pin did not.
# - apt is upgraded first with retries off, so a cached layer cannot keep a vulnerable apt.
# - resolute-security is enabled because the release pocket lacks some fixes (libbrotli1).
# - Pebble ships outside any package and Rahdar never runs it, so it goes with its Go runtime.
FROM eclipse-temurin:25-jre-resolute@sha256:1e7c7628a7039379d9c207e91f9532e13cfae43482c2f5c82b6efc901a0d853f AS runtime
# The date the system packages were last upgraded. The upgrade layer is cached on its instruction and the base digest,
# so it keeps the packages of the day it was built; changing this date rebuilds it.
ARG PACKAGES_UPGRADED_ON=2026-12-18
RUN groupadd -r rahdar && useradd -r -g rahdar rahdar \
    && printf '%s\n' \
        'deb http://archive.ubuntu.com/ubuntu resolute-updates main universe' \
        'deb http://security.ubuntu.com/ubuntu resolute-security main universe' \
        > /etc/apt/sources.list.d/rahdar-security.list \
    && echo "System packages upgraded on ${PACKAGES_UPGRADED_ON}" \
    && apt-get update \
    && apt-get install -y --only-upgrade --no-install-recommends -o Acquire::Retries=0 apt libapt-pkg7.0 \
    && apt-get upgrade -y --no-install-recommends -o Acquire::Retries=0 \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && rm -rf /usr/bin/pebble /var/lib/pebble
WORKDIR /app
# The libraries first, in a layer of their own: most releases change only app.jar, so an update downloads little.
COPY --from=app /unpacked/lib/ lib/
COPY --from=app /unpacked/app.jar app.jar
USER rahdar
EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=50"
# Compact object headers are here and not in JAVA_OPTS, which an install replaces with its own; JAVA_OPTS comes after,
# so it can still turn them off.
ENTRYPOINT ["sh", "-c", "exec java -XX:+UseCompactObjectHeaders $JAVA_OPTS -jar app.jar"]
