#!/bin/sh
# Entrypoint of the API image. Without an argument it starts the server. With `seed`, `ingest`,
# `enrich` or `migrate` as first argument it runs that command of the server jar, with the same
# arguments and exit code as the wrappers of the repository.
#
# JAVA_OPTS replaces the default JVM options below when it is set.
set -eu

if [ -z "${JAVA_OPTS:-}" ]; then
  case "${1:-}" in
    # Same cap as ./ingest: the importers stream their files, so a full import needs no more.
    ingest) JAVA_OPTS="-Xmx1g" ;;
    seed | enrich | migrate) JAVA_OPTS="" ;;
    # The server sizes its heap from the memory limit of the container.
    *) JAVA_OPTS="-XX:MaxRAMPercentage=70" ;;
  esac
fi

# JAVA_OPTS holds several options, so it must be split into words.
# shellcheck disable=SC2086
exec java $JAVA_OPTS -jar /app/server.jar "$@"
