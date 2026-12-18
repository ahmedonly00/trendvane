#!/usr/bin/env bash
# Runs Maven with JDK 21 inside Docker (no local JDK 21 needed). Testcontainers talks to the host Docker.
# Usage: scripts/mvn.sh verify
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MSYS_NO_PATHCONV=1 docker run --rm \
  -v "$ROOT/backend":/app -v trendvane-m2:/root/.m2 -w /app \
  -v //var/run/docker.sock:/var/run/docker.sock \
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  -e TESTCONTAINERS_RYUK_DISABLED=true \
  --add-host=host.docker.internal:host-gateway \
  maven:3.9-eclipse-temurin-21 mvn -B -q "$@"
