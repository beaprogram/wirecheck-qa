#!/usr/bin/env bash
# Waits for a hosted revision, runs the read-only PAT suite against it, and reports response times.
# Usage: BASE_URL=https://example.test WIRECHECK_PAT_PASSWORD=... run-hosted-pat.sh REVISION [Maven options]
# The wait covers a deployment and a cold start. PAT runs once, and a failed or skipped check fails the script.
# Response times are only reported, unless MAX_P95_MS sets a limit for this environment.
set -euo pipefail
umask 077

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
revision=${1:?Give the expected revision}
shift
BASE_URL=${BASE_URL:?Set BASE_URL to the origin of the app}
export BASE_URL=${BASE_URL%/}
: "${WIRECHECK_PAT_PASSWORD:?Set the password of the PAT user}"
export WIRECHECK_PAT_PASSWORD WIRECHECK_PAT_USERNAME=${WIRECHECK_PAT_USERNAME:-pat}
# The release needs every migration in its own source. PAT_SCHEMA replaces that number to rehearse a failure.
schema=${PAT_SCHEMA:-$(ls wire-service/src/main/resources/db/migration | sed -n 's/^V\([0-9]*\)__.*/\1/p' | sort -n | tail -1)}
mkdir -p .local
run=$(mktemp -d "$PWD/.local/hosted-pat.XXXXXXXX")
trap 'printf "Evidence saved in %s\n" "$run"' EXIT

limit=${WAIT_SECONDS:-1200}
started=$SECONDS
running=
while true; do
    running=$(curl -fsS -m 30 "$BASE_URL/actuator/info" 2>/dev/null | jq -r '.app.revision // empty' 2>/dev/null || true)
    health=$(curl -fsS -m 30 "$BASE_URL/actuator/health" 2>/dev/null | jq -r '.status // empty' 2>/dev/null || true)
    if [[ "$running" == "$revision" && "$health" == UP ]]; then break; fi
    if ((SECONDS - started > limit)); then
        printf 'FAIL  %s is not ready after %s s. Expected revision %s, found %s. Health: %s\n' "$BASE_URL" "$limit" "$revision" "${running:-none}" "${health:-none}" | tee "$run/summary.txt"
        exit 1
    fi
    sleep 5
done
printf 'PASS  %s runs %s after %s s\n' "$BASE_URL" "$revision" "$((SECONDS - started))" | tee "$run/summary.txt"

if ./mvnw -B -ntp -pl qa-automation -Papi-tests -Dgroups=pat "-Dwirecheck.api.reports=$run/reports" "-Dpat.revision=$revision" \
    "-Dpat.schema=$schema" "$@" clean test > "$run/pat.log" 2>&1 && grep -qE 'Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0$' "$run/pat.log"; then
    printf 'PASS  PAT: %s\n' "$(grep -E 'Tests run:.*Skipped: [0-9]+$' "$run/pat.log" | sed 's/^\[INFO\] //')" | tee -a "$run/summary.txt"
else
    grep -E '^\[ERROR\]   |Tests run:.*Skipped: [0-9]+$' "$run/pat.log" | tee -a "$run/summary.txt" || tail -20 "$run/pat.log"
    printf 'FAIL  PAT\n' | tee -a "$run/summary.txt"
    exit 1
fi

token=$(jq -n '{username: env.WIRECHECK_PAT_USERNAME, password: env.WIRECHECK_PAT_PASSWORD}' \
    | curl -fsS -H 'Content-Type: application/json' --data-binary @- "$BASE_URL/api/auth/token" | jq -r .accessToken)
for ((i=0; i<20; i++)); do
    printf 'header = "Authorization: Bearer %s"\n' "$token" | curl -fsS -o /dev/null -w '%{time_total}\n' -K - "$BASE_URL/api/v1/wires"
done | sort -n > "$run/response-times.txt"
read -r median p95 < <(awk '{ t[NR] = $1 * 1000 } END { printf "%.0f %.0f\n", (t[10] + t[11]) / 2, t[19] }' "$run/response-times.txt")
printf 'INFO  20 wire lists: median %s ms, p95 %s ms\n' "$median" "$p95" | tee -a "$run/summary.txt"
if [[ -n "${MAX_P95_MS:-}" ]] && ((p95 >= MAX_P95_MS)); then
    printf 'FAIL  p95 response time: limit < %s ms, actual %s ms\n' "$MAX_P95_MS" "$p95" | tee -a "$run/summary.txt"
    exit 1
fi
