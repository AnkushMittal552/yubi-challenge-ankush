#!/usr/bin/env sh
# Regenerates maven-dependencies.sha256 (the checksum lockfile) from the resolved Maven classpath.
set -eu
cd "$(dirname "$0")/../.."
repo="${MAVEN_REPO:-$HOME/.m2/repository}"
tmp="$(mktemp)"
mvn -B -q dependency:list -DoutputAbsoluteArtifactFilename=true -DoutputFile="$tmp" >/dev/null
{
  echo "# SHA-256 of every third-party artifact on the classpath (all test-scope; the runtime jar has zero dependencies)."
  echo "# Verified inside the Docker build. Regenerate with tools/lock/update_lock.sh"
  grep -oE '[^:]+[.]jar' "$tmp" | tr '\\' '/' | sed 's|^.*/repository/||' | sort -u | while read -r f; do
    (cd "$repo" && sha256sum "$f")
  done | sed 's| \*|  |'
} > maven-dependencies.sha256
rm -f "$tmp"
echo "wrote maven-dependencies.sha256"
