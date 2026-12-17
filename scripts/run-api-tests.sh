#!/usr/bin/env bash
set -euo pipefail
umask 077

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
groups=${1:-api}
shift || true
remote=
for option in "$@"; do if [[ "$option" == -Dbrowser.mode=remote ]]; then remote=1; fi; done
case "$groups" in api|smoke|regression|bdd|full|ui) ;; *) printf '%s\n' 'Choose api, smoke, regression, bdd, full, or ui.' >&2; exit 2 ;; esac
mkdir -p .local
run=$(mktemp -d "$PWD/.local/api-$groups.XXXXXXXX")
container=wirecheck-qa-$(printf '%s' "${run##*.}" | tr '[:upper:]' '[:lower:]')
app_pid=
container_id=
chrome() { docker compose -p "$container" --profile browser "$@"; }
cleanup() {
    if [[ -n "$app_pid" ]]; then
        kill "$app_pid" 2>/dev/null || true
        wait "$app_pid" 2>/dev/null || true
    fi
    if [[ -n "$container_id" ]]; then docker rm -f -v "$container_id" >/dev/null 2>&1 || true; fi
    if [[ -n "$remote" ]]; then chrome down -v >/dev/null 2>&1 || true; fi
    printf 'Evidence saved in %s\n' "$run"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

export POSTGRES_PASSWORD="$(openssl rand -hex 24)"
export WIRECHECK_QA_KEY="$(openssl rand -hex 24)"
export WIRECHECK_DUAL_PASSWORD="$(openssl rand -hex 24)"
export WIRECHECK_MAKER_USERNAME=maker WIRECHECK_CHECKER_USERNAME=checker WIRECHECK_COMPLIANCE_USERNAME=compliance
export WIRECHECK_DUAL_USERNAME=qa-dual
# These are the published synthetic credentials from the Flyway demo fixtures.
export WIRECHECK_MAKER_PASSWORD='WireCheck-Demo-Only!'
export WIRECHECK_CHECKER_PASSWORD="$WIRECHECK_MAKER_PASSWORD" WIRECHECK_COMPLIANCE_PASSWORD="$WIRECHECK_MAKER_PASSWORD"

container_id=$(docker run -d --name "$container" -e POSTGRES_PASSWORD -e POSTGRES_DB=wirecheck_qa     -p 127.0.0.1::5432 postgres:16.16@sha256:ce81150802644ddfac1db4da9e63be6f2a3818aa6ee98a7a28838aeea65dc37a)
printf '%s\n' "$container_id" > "$run/container-id"
db_port=$(docker inspect -f '{{(index (index .NetworkSettings.Ports "5432/tcp") 0).HostPort}}' "$container")

# The full plugin name saves Maven from searching ten plugin groups on Maven Central.
# Start clean. An open IDE also writes to target and can hide compilation errors from Maven.
./mvnw -B -pl wire-service clean test-compile org.apache.maven.plugins:maven-dependency-plugin:build-classpath     -DincludeScope=test -Dmdep.outputFile="$run/classpath" > "$run/compile.log" 2>&1 || { tail -35 "$run/compile.log"; exit 1; }
export SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$db_port/wirecheck_qa"
export SPRING_DATASOURCE_USERNAME=postgres SPRING_DATASOURCE_PASSWORD="$POSTGRES_PASSWORD"
for ((i=0; i<30; i++)); do
    if docker exec "$container" pg_isready -h 127.0.0.1 -q; then break; fi
    sleep 1
done
docker exec "$container" pg_isready -h 127.0.0.1 -q
# The Selenium container reaches the app through the Docker host. On Linux that is not the loopback address.
bind=127.0.0.1
if [[ -n "$remote" && $(uname) == Linux ]]; then bind=0.0.0.0; fi
java_bin=${JAVA_HOME:+$JAVA_HOME/bin/}java
"$java_bin" -cp "wire-service/target/test-classes:wire-service/target/classes:$(<"$run/classpath")"     com.wirecheck.QaApplication --spring.profiles.active=qa --server.address="$bind" --server.port=0 \
    --wirecheck.settlement.cron=- --wirecheck.settlement.directory="$run/settlement-files"     > "$run/app.log" 2>&1 &
app_pid=$!

port=
for ((i=0; i<45; i++)); do
    port=$(sed -n 's/^WIRECHECK_QA_PORT=//p' "$run/app.log" | tail -1)
    if [[ "$port" =~ ^[0-9]+$ ]]; then break; fi
    if ! kill -0 "$app_pid" 2>/dev/null; then tail -35 "$run/app.log"; exit 1; fi
    sleep 1
done
if [[ ! "$port" =~ ^[0-9]+$ ]]; then tail -35 "$run/app.log"; exit 1; fi
# Selenium Manager fetches a matching ChromeDriver. Keep it from sending usage statistics.
export SE_AVOID_STATS=true
export BASE_URL="http://127.0.0.1:$port"
if [[ -n "$remote" ]]; then
    SELENIUM_PORT=0 chrome up -d --wait chrome > "$run/chrome.log" 2>&1 || { tail -20 "$run/chrome.log"; exit 1; }
    set -- "$@" "-Dbrowser.remote.url=http://$(chrome port chrome 4444)" "-Dbrowser.base.url=http://host.docker.internal:$port"
fi
select=(-Papi-tests "-Dgroups=$groups")
case "$groups" in bdd|full) select=("-P$groups-tests") ;; esac
./mvnw -B -pl qa-automation "${select[@]}" "$@" "-Dwirecheck.api.reports=$run/reports" clean test | tee "$run/maven.log"
