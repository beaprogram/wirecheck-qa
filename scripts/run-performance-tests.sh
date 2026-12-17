#!/usr/bin/env bash
# Runs the JMeter workload against the shipped image in its own Compose project, then reconciles the database.
# Usage: run-performance-tests.sh [smoke|load|stress|contention]
# Override the profile with PAYERS, READERS, or DURATION in seconds. Set JMETER to use another JMeter 5.6.3.
# Set WIRECHECK_IMAGE to use an image that was already built.
# Every run fails on a request error or a reconciliation difference. MAX_P95_MS, MAX_MEDIAN_MS, and MIN_THROUGHPUT
# add limits for this computer. The load profile has defaults. Set one to an empty value to turn it off.
set -euo pipefail
umask 077

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
profile=${1:-smoke}
options=()
case "$profile" in
    smoke) steps=${PAYERS:-3}; duration=${DURATION:-30} ;;
    load) steps=${PAYERS:-10}; duration=${DURATION:-300}
        : "${MAX_P95_MS=500}" "${MAX_MEDIAN_MS=200}" "${MIN_THROUGHPUT=15}" ;;
    stress) steps=${PAYERS:-10 20 40 80}; duration=${DURATION:-60} ;;
    # Every payment uses one account without pauses. This looks for races and is not a speed measurement.
    contention) steps=${PAYERS:-20}; duration=${DURATION:-60}; options=(-Jlast.account=900001 -Jthink.min=0 -Jthink.range=1) ;;
    *) printf 'Choose smoke, load, stress, or contention.\n' >&2; exit 2 ;;
esac
jmeter=${JMETER:-jmeter}
"$jmeter" -j /dev/null --version 2>&1 | grep -q '5\.6\.3' || { printf 'JMeter 5.6.3 is needed. Install it or set JMETER.\n' >&2; exit 2; }
revision=$(git rev-parse --short HEAD)
if [[ -n "$(git status --porcelain -- Dockerfile docker-compose.yml pom.xml wire-service)" ]]; then revision=$revision-modified; fi
mkdir -p .local
run=$(mktemp -d "$PWD/.local/performance-$profile.XXXXXXXX")
project=wirecheck-performance-$(printf '%s' "${run##*.}" | tr '[:upper:]' '[:lower:]')
stack() { docker compose -p "$project" "$@"; }
monitor=
cleanup() {
    if [[ -n "$monitor" ]]; then kill "$monitor" 2>/dev/null || true; fi
    stack logs --no-color > "$run/containers.log" 2>&1 || true
    stack down -v >/dev/null 2>&1 || true
    printf 'Evidence saved in %s\n' "$run"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

export POSTGRES_PASSWORD="$(openssl rand -hex 24)" POSTGRES_USER=wirecheck POSTGRES_DB=wirecheck
export POSTGRES_PORT=0 WIRECHECK_PORT=0 WIRECHECK_SETTLEMENT_CRON=-
export WIRECHECK_MAKER_USERNAME=maker WIRECHECK_CHECKER_USERNAME=checker WIRECHECK_COMPLIANCE_USERNAME=compliance
# These are the published synthetic credentials from the Flyway demo fixtures.
export WIRECHECK_MAKER_PASSWORD='WireCheck-Demo-Only!'
export WIRECHECK_CHECKER_PASSWORD="$WIRECHECK_MAKER_PASSWORD" WIRECHECK_COMPLIANCE_PASSWORD="$WIRECHECK_MAKER_PASSWORD"

if [[ -z "${WIRECHECK_IMAGE:-}" ]]; then
    export WIRECHECK_IMAGE=wirecheck-release:$revision
    docker build -q --build-arg "REVISION=$revision" -t "$WIRECHECK_IMAGE" . > "$run/build.log" 2>&1 || { tail -20 "$run/build.log"; exit 1; }
fi
stack up -d --no-build app > "$run/compose.log" 2>&1
address=$(stack port app 8080)
for ((i=0; i<60; i++)); do
    if curl -fsS "http://$address/actuator/health" >/dev/null 2>&1; then break; fi
    sleep 1
done
curl -fsS "http://$address/actuator/health" >/dev/null
sql() { stack exec -T db psql -q -v ON_ERROR_STOP=1 -U wirecheck -d wirecheck "$@"; }
sql < performance/accounts.sql

# Each step gets its own number, which keeps its idempotency keys and creditor accounts apart.
load() {
    local number=$1 name=$2 payers=$3 seconds=$4
    "$jmeter" -n -t performance/wirecheck.jmx -j "$run/$name.log" -l "$run/$name.jtl" -e -o "$run/$name" \
        "-Jhost=${address%:*}" "-Jport=${address##*:}" "-Jrun=$number" "-Jpayers=$payers" \
        "-Jreaders=${READERS:-$(((payers + 1) / 2))}" "-Jduration=$seconds" ${options[@]+"${options[@]}"} > "$run/$name-console.log" 2>&1 \
        || { tail -20 "$run/$name-console.log"; exit 1; }
}
responses() { awk -F, -v label="$1" -v code="$2" 'FNR > 1 && $3 == label && $4 == code { n++ } END { print n + 0 }' "$run"/*.jtl; }

printf 'Revision %s, profile %s, JMeter 5.6.3\n' "$revision" "$profile" | tee "$run/summary.md"
load 0 warm-up 5 30
while true; do docker stats --no-stream --format '{{.Name}} {{.CPUPerc}} {{.MemUsage}}' "$project-app-1" "$project-db-1"; done >> "$run/containers-stats.txt" 2>/dev/null &
monitor=$!
number=0
for payers in $steps; do
    number=$((number + 1))
    : > "$run/containers-stats.txt"
    load "$number" "$payers-payers" "$payers" "$duration"
    cp "$run/containers-stats.txt" "$run/$payers-payers-stats.txt"
    {
        printf '\n%s payers for %s s. Average CPU: app %s, database %s, where 100%% is one core.\n\n' "$payers" "$duration" \
            "$(awk '/-app-1/ { sum += $2; n++ } END { printf "%.0f%%", n ? sum / n : 0 }' "$run/$payers-payers-stats.txt")" \
            "$(awk '/-db-1/ { sum += $2; n++ } END { printf "%.0f%%", n ? sum / n : 0 }' "$run/$payers-payers-stats.txt")"
        printf '| Request | Samples | Errors | Median ms | p95 ms | p99 ms | Max ms | Requests/s |\n| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |\n'
        jq -r '[.[]] | sort_by(.transaction == "Total", .transaction)[] | [.transaction, .sampleCount, .errorCount, (.medianResTime | round), (.pct2ResTime | round), (.pct3ResTime | round), (.maxResTime | round), (.throughput * 10 | round / 10)] | "| " + (map(tostring) | join(" | ")) + " |"' "$run/$payers-payers/statistics.json"
    } | tee -a "$run/summary.md"
done
kill "$monitor" 2>/dev/null || true
monitor=

# A breached gate names the metric, its limit, and the measured value.
failed=
gate() {
    local step=$1 name=$2 compare=$3 limit=$4 actual=$5 unit=$6 result=PASS
    if [[ -z "$limit" ]]; then return; fi
    if ! awk -v a="$actual" -v l="$limit" -v c="$compare" 'BEGIN { exit !(c == "<" ? a + 0 < l + 0 : a + 0 >= l + 0) }'; then result=FAIL; failed=1; fi
    printf '%s  %s payers, %s: limit %s %s %s, actual %s %s\n' "$result" "$step" "$name" "$compare" "$limit" "$unit" "$actual" "$unit"
}
total() { jq -r ".Total.$2 * 10 | round / 10" "$run/$1-payers/statistics.json"; }
if [[ -n "${MAX_P95_MS:-}${MAX_MEDIAN_MS:-}${MIN_THROUGHPUT:-}" ]]; then
    printf '\n' | tee -a "$run/summary.md"
    for payers in $steps; do
        gate "$payers" 'p95 response time' '<' "${MAX_P95_MS:-}" "$(total "$payers" pct2ResTime)" ms
        gate "$payers" 'median response time' '<' "${MAX_MEDIAN_MS:-}" "$(total "$payers" medianResTime)" ms
        gate "$payers" 'throughput' '>=' "${MIN_THROUGHPUT:-}" "$(total "$payers" throughput)" requests/s
    done > "$run/gates.txt"
    tee -a "$run/summary.md" < "$run/gates.txt"
fi
errors=$(awk -F, 'FNR > 1 && $8 != "true" { n++ } END { print n + 0 }' "$run"/*.jtl)
sql -At -v "created=$(responses 'Create wire' 201)" -v "repeated=$(responses 'Repeat key' 201)" -v "released=$(responses 'Release wire' 200)" \
    -v "settled=$(responses 'Settle wire' 200)" -v "returned=$(responses 'Return wire' 200)" < performance/reconcile.sql > "$run/reconciliation.txt"
{
    printf '\n| Check after the run | Expected | Actual | Result |\n| --- | ---: | ---: | --- |\n'
    printf 'Requests with an error|0|%s\n' "$errors" | cat - "$run/reconciliation.txt" | awk -F'|' '{ printf "| %s | %s | %s | %s |\n", $1, $2, $3, ($2 == $3 ? "Pass" : "FAIL") }'
} | tee -a "$run/summary.md"
while IFS='|' read -r _ check expected actual result _; do
    if [[ "$result" == *FAIL* ]]; then printf 'FAIL %s: expected%s, actual%s\n' "${check% }" "${expected% }" "${actual% }" | tee -a "$run/gates.txt"; failed=1; fi
done < "$run/summary.md"
if stack logs --no-color app | grep -q ' ERROR '; then printf 'The app logged errors.\n' | tee -a "$run/summary.md"; failed=1; fi
[[ -z "$failed" ]]
