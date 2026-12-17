#!/usr/bin/env bash
# Runs the Postman collection with Newman. It starts the shipped image, unless BASE_URL names a running app.
# Set WIRECHECK_IMAGE to use an image that was already built.
# Usage: run-postman-tests.sh [Newman options]
set -euo pipefail
umask 077

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
mkdir -p .local
run=$(mktemp -d "$PWD/.local/postman.XXXXXXXX")
project=wirecheck-postman-$(printf '%s' "${run##*.}" | tr '[:upper:]' '[:lower:]')
stack() { docker compose -p "$project" "$@"; }
started=
cleanup() {
    if [[ -n "$started" ]]; then
        stack logs --no-color > "$run/containers.log" 2>&1 || true
        stack down -v >/dev/null 2>&1 || true
    fi
    printf 'Evidence saved in %s\n' "$run"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

npm ci --prefix postman --no-audit --no-fund > "$run/npm.log" 2>&1 || { tail -20 "$run/npm.log"; exit 1; }
if [[ -z "${BASE_URL:-}" ]]; then
    export POSTGRES_PASSWORD="$(openssl rand -hex 24)" POSTGRES_USER=wirecheck POSTGRES_DB=wirecheck
    export POSTGRES_PORT=0 WIRECHECK_PORT=0 WIRECHECK_SETTLEMENT_CRON=-
    if [[ -z "${WIRECHECK_IMAGE:-}" ]]; then
        export WIRECHECK_IMAGE=wirecheck-postman
        docker build -q -t "$WIRECHECK_IMAGE" . > "$run/build.log" 2>&1 || { tail -20 "$run/build.log"; exit 1; }
    fi
    started=1
    stack up -d --no-build app > "$run/compose.log" 2>&1
    BASE_URL="http://$(stack port app 8080)"
    for ((i=0; i<60; i++)); do
        if curl -fsS "$BASE_URL/actuator/health" >/dev/null 2>&1; then break; fi
        sleep 1
    done
fi
postman/node_modules/.bin/newman run postman/wirecheck.postman_collection.json -e postman/local.postman_environment.json \
    --env-var "baseUrl=$BASE_URL" --reporters cli,junit --reporter-junit-export "$run/newman.xml" --color off "$@"
