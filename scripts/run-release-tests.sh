#!/usr/bin/env bash
# Checks the shipped image: startup order, end-to-end journeys, post-application tests, and an upgrade.
# Usage: run-release-tests.sh [Maven options]
# It builds both images, unless CURRENT_IMAGE and BASELINE_IMAGE name images that were already built.
# The upgrade starts from the latest v* tag before HEAD. Set BASELINE to a tag or commit to override it.
set -euo pipefail
umask 077

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
# HEAD^ keeps a tagged release from being upgraded from itself.
baseline=${BASELINE:-$(git describe --tags --abbrev=0 --match 'v*' HEAD^ 2>/dev/null || true)}
if [[ -z "$baseline" ]]; then printf 'No v* tag before HEAD. Fetch the tags or set BASELINE.\n' >&2; exit 2; fi
baseline_commit=$(git rev-parse --short --verify "$baseline^{commit}")
revision=$(git rev-parse HEAD)
if [[ -n "$(git status --porcelain -- Dockerfile docker-compose.yml pom.xml wire-service)" ]]; then revision=$revision-modified; fi
remote=
for option in "$@"; do if [[ "$option" == -Dbrowser.mode=remote ]]; then remote=1; fi; done
mkdir -p .local
run=$(mktemp -d "$PWD/.local/release.XXXXXXXX")
project=wirecheck-release-$(printf '%s' "${run##*.}" | tr '[:upper:]' '[:lower:]')
stack() { docker compose -p "$project" --profile browser "$@"; }
cleanup() {
    stack logs --no-color > "$run/containers.log" 2>&1 || true
    stack down -v >/dev/null 2>&1 || true
    printf 'Evidence saved in %s\n' "$run"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
pass() { printf 'PASS  %s\n' "$1" | tee -a "$run/summary.txt"; }
fail() { printf 'FAIL  %s\n' "$1" | tee -a "$run/summary.txt"; exit 1; }

export POSTGRES_PASSWORD="$(openssl rand -hex 24)" POSTGRES_USER=wirecheck POSTGRES_DB=wirecheck
export POSTGRES_PORT=0 WIRECHECK_PORT=0 SELENIUM_PORT=0 SE_AVOID_STATS=true
export WIRECHECK_MAKER_USERNAME=maker WIRECHECK_CHECKER_USERNAME=checker WIRECHECK_COMPLIANCE_USERNAME=compliance
# These are the published synthetic credentials from the Flyway demo fixtures.
export WIRECHECK_MAKER_PASSWORD='WireCheck-Demo-Only!'
export WIRECHECK_CHECKER_PASSWORD="$WIRECHECK_MAKER_PASSWORD" WIRECHECK_COMPLIANCE_PASSWORD="$WIRECHECK_MAKER_PASSWORD"
unset WIRECHECK_QA_KEY
# The machine users of a hosted demo get new passwords in every run. The app receives only their hashes.
export WIRECHECK_PAT_USERNAME=pat WIRECHECK_PAT_PASSWORD="$(openssl rand -hex 24)" WIRECHECK_RESET_PASSWORD="$(openssl rand -hex 24)"
hash() { printf '%s' "$1" | htpasswd -niBC 10 user | sed -n 's/^user://p'; }
export WIRECHECK_PAT_PASSWORD_HASH="$(hash "$WIRECHECK_PAT_PASSWORD")" WIRECHECK_RESET_PASSWORD_HASH="$(hash "$WIRECHECK_RESET_PASSWORD")"

start() {
    WIRECHECK_IMAGE=$1 stack up -d --no-build app >> "$run/compose.log" 2>&1
    export BASE_URL="http://$(stack port app 8080)"
    for ((i=0; i<60; i++)); do
        if curl -fsS "$BASE_URL/actuator/health" >/dev/null 2>&1; then return; fi
        sleep 1
    done
    fail "The app from $1 did not become healthy"
}
history() { stack exec -T db psql -U wirecheck -d wirecheck -Atc "SELECT installed_rank, version, checksum, installed_on, success FROM flyway_schema_history ORDER BY installed_rank"; }
# Lists every row of every table, apart from the migration history.
database() {
    local table
    for table in accounts business_holidays demo_users sanctions_watchlist wire_events wires; do
        printf '== %s\n' "$table"
        stack exec -T db psql -U wirecheck -d wirecheck -Atc "SELECT t::text FROM $table t ORDER BY 1"
    done
}
get() { curl -fsS -u "checker:$WIRECHECK_CHECKER_PASSWORD" "$BASE_URL/api/v1/$1"; }
post() { curl -fsS -u "$1:$WIRECHECK_MAKER_PASSWORD" -X POST "$BASE_URL/api/v1/$2" "${@:3}"; }
suite() {
    local name=$1 group=$2; shift 2
    if [[ -n "$remote" ]]; then
        stack up -d --wait chrome >> "$run/compose.log" 2>&1 || fail "Start the Selenium container"
        # Chrome forces HTTPS for the host name "app" because .app is on its HSTS preload list.
        set -- "$@" "-Dbrowser.remote.url=http://$(stack port chrome 4444)" "-Dbrowser.base.url=http://$project-app-1:8080"
    fi
    if ./mvnw -B -pl qa-automation -Papi-tests "-Dgroups=$group" "-Dwirecheck.api.reports=$run/$name" \
        "-Dpat.revision=$revision" "-Dpat.schema=$latest" "$@" clean test > "$run/$name.log" 2>&1; then
        pass "$name: $(grep -E 'Tests run:.*Skipped: [0-9]+$' "$run/$name.log" | sed 's/^\[INFO\] //')"
    else
        grep -E '^\[ERROR\]   |Tests run:' "$run/$name.log" || tail -20 "$run/$name.log"
        fail "$name"
    fi
}

printf 'Release %s, upgrade baseline %s (%s)\n' "$revision" "$baseline" "$baseline_commit" | tee "$run/summary.txt"
current=${CURRENT_IMAGE:-wirecheck-release:$revision}
previous=${BASELINE_IMAGE:-wirecheck-release:$baseline_commit}
if [[ -z "${CURRENT_IMAGE:-}" ]]; then
    docker build -q --build-arg "REVISION=$revision" -t "$current" . > "$run/build.log" 2>&1 || { tail -20 "$run/build.log"; fail "Build $current"; }
    mkdir "$run/baseline"
    git archive "$baseline_commit" | tar -x -C "$run/baseline"
    docker build -q -t "$previous" "$run/baseline" >> "$run/build.log" 2>&1 || { tail -20 "$run/build.log"; fail "Build $previous"; }
    rm -rf "$run/baseline"
fi
pass "Both images are ready"

# The database comes first. Without it the app must stop instead of reporting healthy.
if WIRECHECK_IMAGE=$current stack run --rm --no-deps -T app > "$run/app-without-database.log" 2>&1; then
    fail "The app kept running without a database"
fi
grep -q 'APPLICATION FAILED TO START\|Application run failed' "$run/app-without-database.log" || fail "Unexpected startup failure"
pass "The app refuses to start before the database"

start "$current"
history > "$run/migrations-first-start.txt"
expected=$(for file in wire-service/src/main/resources/db/migration/V*__*.sql; do file=${file##*/V}; printf '%s|t\n' "${file%%__*}"; done | sort -n)
[[ "$(cut -d'|' -f2,5 "$run/migrations-first-start.txt")" == "$expected" ]] || fail "Migration order on an empty database"
pass "An empty database receives the migrations in order: $(cut -d'|' -f2 "$run/migrations-first-start.txt" | xargs)"

latest=$(cut -d'|' -f2 "$run/migrations-first-start.txt" | tail -1)
database > "$run/database-seed.txt"

suite e2e e2e "$@"
database > "$run/database-before-pat.txt"
suite pat pat "$@"
database | cmp -s - "$run/database-before-pat.txt" || fail "PAT changed the database"
pass "PAT leaves every table unchanged"

stack restart app >> "$run/compose.log" 2>&1
start "$current"
history | cmp -s - "$run/migrations-first-start.txt" || fail "A restart changed the migration history"
pass "A restart applies no migration again"

# Upgrade a database that already holds wires from the baseline.
stack down -v >> "$run/compose.log" 2>&1
start "$previous"
history > "$run/migrations-baseline.txt"
submit() {
    post maker wires -H 'Content-Type: application/json' -H "Idempotency-Key: $1" -d "{\"debtorAccountId\":\"00000000-0000-4000-8000-000000000101\",\"amount\":$2,\"currency\":\"CAD\",\"creditorName\":\"$3\",\"creditorInstitution\":\"000\",\"creditorTransit\":\"00002\",\"creditorAccount\":\"$4\",\"purpose\":\"Synthetic upgrade check\"}" | jq -r .id
}
released=$(submit upgrade-released 40.00 'Fixture Upgrade Released' 7001)
post checker "wires/$released/release" >/dev/null
pending=$(submit upgrade-pending 11000.00 'Fixture Upgrade Pending' 7002)
held=$(submit upgrade-held 60.00 'Fixture Screening Match' 7003)
approved=$(submit upgrade-approved 80.00 'Fixture Upgrade Approved' 7004)
settled=$(submit upgrade-settled 90.10 'Fixture Upgrade Settled' 7005)
returned=$(submit upgrade-returned 70.20 'Fixture Upgrade Returned' 7006)
for id in "$settled" "$returned"; do post checker "wires/$id/release" >/dev/null; done
# The image has no test clock. This settles both wires a week ago and returns one, so their business date is already closed.
stack exec -T db psql -q -v ON_ERROR_STOP=1 -U wirecheck -d wirecheck -c "WITH wire AS (
    UPDATE wires SET status = 'SETTLED', version = version + 1 WHERE id IN ('$settled', '$returned') RETURNING id)
    INSERT INTO wire_events (wire_id, from_status, to_status, actor, reason, occurred_at)
    SELECT id, 'RELEASED', 'SETTLED', 'compliance', 'PACS002_SETTLED', now() - interval '7 days' FROM wire;
  WITH wire AS (
    UPDATE wires SET status = 'RETURNED', version = version + 1 WHERE id = '$returned' RETURNING id, debtor_account_id, amount),
  credit AS (UPDATE accounts a SET available_balance = available_balance + wire.amount FROM wire WHERE a.id = wire.debtor_account_id)
    INSERT INTO wire_events (wire_id, from_status, to_status, actor, reason, occurred_at)
    SELECT id, 'SETTLED', 'RETURNED', 'compliance', 'PACS004_RETURNED | FIXTURE', now() - interval '7 days' FROM wire"
snapshot() {
    get accounts/00000000-0000-4000-8000-000000000101 | jq -S .
    for id in "$released" "$pending" "$held" "$approved" "$settled" "$returned"; do get "wires/$id" | jq -S .; get "wires/$id/events" | jq -S .; done
    get "wires/$released/pacs008"
}
snapshot > "$run/before-upgrade.txt"
export WIRECHECK_SETTLEMENT_CRON='*/5 * * * * *'
start "$current"
snapshot > "$run/after-upgrade.txt"
diff "$run/before-upgrade.txt" "$run/after-upgrade.txt" > "$run/upgrade.diff" || fail "The upgrade changed existing records"
pass "The upgrade keeps 6 wires, their audit events, the message file, and the balance"
history > "$run/migrations-after-upgrade.txt"
head -n "$(wc -l < "$run/migrations-baseline.txt")" "$run/migrations-after-upgrade.txt" | cmp -s - "$run/migrations-baseline.txt" \
    || fail "The upgrade changed an applied migration"
pending_count=$(($(wc -l < "$run/migrations-after-upgrade.txt") - $(wc -l < "$run/migrations-baseline.txt")))
pass "Applied migrations are unchanged. New migrations in this upgrade: $pending_count"
post checker "wires/$pending/approve" | jq -e '.status == "APPROVED"' >/dev/null || fail "Approve a wire created before the upgrade"
post checker "wires/$approved/release" | jq -e '.status == "RELEASED"' >/dev/null || fail "Release a wire created before the upgrade"
pass "Wires created before the upgrade can be approved and released"
suite pat-after-upgrade pat "$@"

# The schedule runs every five seconds here. Later runs and a restart must leave the files as they are.
files() { stack cp app:/data/settlement "$run/$1" >> "$run/compose.log" 2>&1; }
for ((i=0; i<30; i++)); do
    if [[ -n "$(stack exec -T app ls /data/settlement)" ]]; then break; fi
    sleep 1
done
sleep 2
files settlement-files
stack restart app >> "$run/compose.log" 2>&1
start "$current"
sleep 7
files settlement-files-later
diff -r "$run/settlement-files" "$run/settlement-files-later" > "$run/settlement.diff" || fail "A later run changed a settlement file"
pass "The scheduled job writes $(ls "$run/settlement-files" | wc -l | xargs) settlement files and never rewrites them"
suite settlement-job settlement-job "-Dsettlement.files=$run/settlement-files" "-Dsettlement.wire=$settled" "-Dsettlement.returned=$returned" "$@"

# The nightly reset must give visitors the same data as a new installation.
./scripts/run-demo-reset.sh > "$run/reset.log" 2>&1 || { cat "$run/reset.log"; fail "Reset the demo data"; }
database | cmp -s - "$run/database-seed.txt" || fail "The reset data differs from the seed"
# The job still runs every five seconds, so the latest business date can be there again as an empty file.
(($(stack exec -T app ls /data/settlement | wc -l) <= 1)) || fail "The reset left settlement files behind"
pass "The demo reset restores the exact seed and removes the wires"
