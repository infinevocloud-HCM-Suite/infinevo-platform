# Production backend image — W-49.
#
# Three stages: dependencies (cached), build, slim JRE runtime.
# One image, three roles: INFINEVO_ROLE=app (default), worker, or migration.
# See docs/target-state/04-runtime-containers.md section 4.
#
# The migration role (W-54, closes #138) carries the Flyway runner W-06 built so that
# caj-flyway-{env} can apply migrations in Azure as migration_user. It is a third jar in
# the same image, not a second image: the jars must come from one reactor build so the
# schema Flyway applies and the code that reads it are always the same commit.
#
# Build context is the REPOSITORY ROOT (same as the dev Dockerfile and compose.yml):
#   docker build -f infra/docker/backend.Dockerfile -t infinevo-backend .
#
# No secrets in this image. All configuration via environment variables.

# ── Stage 1: resolve dependencies (cached unless a POM changes) ──────────────
FROM maven:3.10.2-eclipse-temurin-27 AS deps

WORKDIR /build

# Copy only POMs so that a source change does not re-download every dependency.
COPY code/backend/pom.xml .
COPY code/backend/shared/pom.xml      shared/
COPY code/backend/core/pom.xml        core/
COPY code/backend/hrms/pom.xml        hrms/
COPY code/backend/payroll/pom.xml     payroll/
COPY code/backend/app/pom.xml         app/
COPY code/backend/worker/pom.xml      worker/
COPY code/backend/migration/pom.xml   migration/

# `|| echo` rather than `|| true` (review F-11): go-offline is genuinely unreliable on a
# multi-module reactor, so a failure here must not fail the build — but it must be VISIBLE
# in the build log, because stage 2 will then re-resolve everything and take minutes for a
# reason nobody can see.
# Limit parallel artifact downloads (-Dmaven.artifact.threads=2) and retry with
# *.lastUpdated cleanup to avoid transient HTTP 429 rate-limits from Maven Central.
RUN set -eu; \
    for attempt in 1 2 3; do \
      if mvn -B -q -Dmaven.artifact.threads=2 dependency:go-offline -DskipTests; then \
        break; \
      fi; \
      [ ! -d /root/.m2/repository ] || find /root/.m2/repository -name '*.lastUpdated' -delete; \
      if [ "$attempt" -eq 3 ]; then \
        echo "WARN: dependency:go-offline did not complete; stage 2 will resolve from the network"; \
      else \
        sleep $((attempt * 10)); \
      fi; \
    done

# ── Stage 2: compile and package ─────────────────────────────────────────────
FROM deps AS build

COPY code/backend/ .

# Package the full reactor. app, worker and migration each produce a repackaged fat jar.
# Tests are skipped here — they ran in CI's backend job before the images job.
RUN set -eu; \
    for attempt in 1 2 3; do \
      [ ! -d /root/.m2/repository ] || find /root/.m2/repository -name '*.lastUpdated' -delete; \
      if mvn -B -U -q -Dmaven.artifact.threads=2 package -DskipTests; then \
        break; \
      fi; \
      if [ "$attempt" -eq 3 ]; then \
        exit 1; \
      fi; \
      sleep $((attempt * 10)); \
    done

# Resolve each fat jar to a fixed name here, where a wrong match can still fail loudly.
# `COPY app-*.jar` in the runtime stage fails with an opaque error if the glob ever
# matches a second artifact, and silently copies the wrong one if it matches a sources or
# javadoc jar (review F-11). Assert exactly one match instead.
RUN set -eu; \
    for module in app worker migration; do \
      count=$(ls -1 "${module}"/target/"${module}"-*.jar 2>/dev/null | wc -l); \
      [ "$count" -eq 1 ] || { echo "ERROR: expected exactly one ${module} jar, found ${count}"; exit 1; }; \
      cp "${module}"/target/"${module}"-*.jar "/build/${module}.jar"; \
    done

# Deduplicate BOOT-INF/lib between app and worker into /build/shared-lib so the runtime
# image does not store ~80 MB of identical dependencies twice (see ci.yml image threshold).
RUN set -eu; \
    mkdir -p /build/shared-lib /build/extracted/app /build/extracted/worker; \
    (cd /build/extracted/app && jar xf /build/app.jar); \
    (cd /build/extracted/worker && jar xf /build/worker.jar); \
    for role in app worker; do \
      for f in /build/extracted/"${role}"/BOOT-INF/lib/*.jar; do \
        base=$(basename "$f"); \
        if [ ! -f "/build/shared-lib/${base}" ]; then \
          mv "$f" "/build/shared-lib/${base}"; \
        else \
          rm "$f"; \
        fi; \
        ln -s "/app/lib/${base}" "$f"; \
      done; \
    done

# ── Stage 3: slim runtime ───────────────────────────────────────────────────
# Pinned by digest (2026-11-23). As a floating tag this image changed under us and took
# the backend image over its CI size limit with no change in this repository. Dependabot
# proposes a new digest (.github/dependabot.yml); the images job then shows its size.
FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70 AS runtime

# Non-root user (04-runtime-containers.md section 4).
RUN addgroup -g 1000 infinevo && \
    adduser -u 1000 -G infinevo -D -h /app infinevo

WORKDIR /app

# Copy shared libs once, exploded app/worker directories (with symlinks into /app/lib),
# and migration.jar. The entrypoint selects which role to run.
COPY --from=build --chown=infinevo:infinevo /build/shared-lib       /app/lib
COPY --from=build --chown=infinevo:infinevo /build/extracted/app    /app/app
COPY --from=build --chown=infinevo:infinevo /build/extracted/worker /app/worker
COPY --from=build --chown=infinevo:infinevo /build/migration.jar    /app/migration.jar

# Entrypoint script: reads INFINEVO_ROLE and launches the corresponding jar.
COPY --chown=infinevo:infinevo infra/docker/backend-entrypoint.sh /app/entrypoint.sh
RUN chmod +x /app/entrypoint.sh

USER infinevo

# The two SERVER roles this image can run: app on 8080, worker on 8082 (review F-12).
# EXPOSE is documentation — it publishes nothing — but it is the image's self-description,
# and listing only 8080 contradicted the worker role this same image exists to serve.
# The migration role listens on nothing: web-application-type=none, it runs once and exits
# (code/backend/migration/src/main/resources/application.yml:3), so it adds no port here.
EXPOSE 8080 8082

ENTRYPOINT ["/app/entrypoint.sh"]
