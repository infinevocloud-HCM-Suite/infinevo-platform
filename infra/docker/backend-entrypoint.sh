#!/bin/sh
# Entrypoint for the Infinevo backend image.
#
# One image, three roles. INFINEVO_ROLE selects which Spring Boot jar to run:
#   app       — web role, serves HTTP (default)
#   worker    — batch role, consumes queue, runs scheduled jobs, health only
#   migration — Flyway runner, applies migrations as migration_user and exits (run-once)
#
# See docs/target-state/04-runtime-containers.md section 3.

set -e

ROLE="${INFINEVO_ROLE:-app}"

case "$ROLE" in
  app)
    APP_DIR="/app/app"
    ;;
  worker)
    APP_DIR="/app/worker"
    ;;
  migration)
    # W-54 / #138. Run-once role: caj-flyway-{env} starts the image with this role, Flyway
    # applies every script, the context closes and the JVM exits. The job reads the exit
    # code, so nothing here may mask it — note `set -e` above and `exec` below.
    # It is never the default: an unset INFINEVO_ROLE must stay 'app'.
    JAR="/app/migration.jar"
    ;;
  *)
    echo "ERROR: INFINEVO_ROLE must be 'app', 'worker' or 'migration', got '${ROLE}'" >&2
    exit 1
    ;;
esac

echo "Starting Infinevo ${ROLE} role..."
if [ -n "${APP_DIR:-}" ]; then
  if [ ! -d "$APP_DIR" ]; then
    echo "ERROR: exploded app directory not found at ${APP_DIR}" >&2
    exit 1
  fi
  cd "$APP_DIR"
  exec java \
    -XX:+UseContainerSupport \
    -XX:MaxRAMPercentage=75.0 \
    ${JAVA_OPTS:-} \
    org.springframework.boot.loader.launch.JarLauncher \
    "$@"
fi

if [ ! -f "$JAR" ]; then
  echo "ERROR: jar not found at ${JAR}" >&2
  exit 1
fi

exec java \
  -XX:+UseContainerSupport \
  -XX:MaxRAMPercentage=75.0 \
  ${JAVA_OPTS:-} \
  -jar "$JAR" \
  "$@"
