#!/usr/bin/env sh
# One command: ./run.sh [run|stress|serve|test] [extra args]
# Uses Docker when available (pinned images), else a local JDK 21+ and Maven 3.9.
set -eu
cd "$(dirname "$0")"
cmd="${1:-run}"; [ $# -gt 0 ] && shift
mkdir -p results
if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
  if [ "$cmd" = "test" ]; then exec docker build --target test -t bondstream:test .; fi   # full Maven suite
  docker build -t bondstream:local .
  port=""; [ "$cmd" = "serve" ] && port="-p 8080:8080"
  # shellcheck disable=SC2086
  exec docker run --rm $port --user "$(id -u):$(id -g)" -v "$PWD/results:/app/results" bondstream:local "$cmd" "$@"
else
  echo "docker not available: falling back to local Maven" >&2
  if [ "$cmd" = "test" ]; then exec mvn -B verify; fi
  mvn -B -q package -DskipTests
  exec java -XX:+UseParallelGC -jar target/bondstream.jar "$cmd" "$@"
fi
