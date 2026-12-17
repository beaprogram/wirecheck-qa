#!/usr/bin/env bash
# Restores the seeded data of a hosted demo, then checks the result with the read-only PAT user.
# Usage: BASE_URL=https://example.test WIRECHECK_RESET_PASSWORD=... WIRECHECK_PAT_PASSWORD=... run-demo-reset.sh
set -euo pipefail

BASE_URL=${BASE_URL:?Set BASE_URL to the origin of the app}
BASE_URL=${BASE_URL%/}
export WIRECHECK_RESET_PASSWORD=${WIRECHECK_RESET_PASSWORD:?Set the password of the demo-reset user}
export WIRECHECK_PAT_PASSWORD=${WIRECHECK_PAT_PASSWORD:?Set the password of the PAT user}
token() {
    jq -n --arg name "$1" --arg variable "$2" '{username: $name, password: env[$variable]}' \
        | curl -fsS -m 60 -H 'Content-Type: application/json' --data-binary @- "$BASE_URL/api/auth/token" | jq -r .accessToken
}
call() { printf 'header = "Authorization: Bearer %s"\n' "$1" | curl -fsS -m 60 -K - "${@:2}"; }

# A sleeping app needs time to start.
started=$SECONDS
until [[ "$(curl -fsS -m 30 "$BASE_URL/actuator/health" 2>/dev/null | jq -r .status 2>/dev/null || true)" == UP ]]; do
    if ((SECONDS - started > ${WAIT_SECONDS:-600})); then printf 'FAIL  %s did not wake up\n' "$BASE_URL"; exit 1; fi
    sleep 5
done

viewer=$(token pat WIRECHECK_PAT_PASSWORD)
printf 'INFO  Wires on the first page before the reset: %s\n' "$(call "$viewer" "$BASE_URL/api/v1/wires" | jq '.items | length')"
call "$(token demo-reset WIRECHECK_RESET_PASSWORD)" -X POST --retry 3 --retry-all-errors "$BASE_URL/api/v1/demo-reset"

viewer=$(token pat WIRECHECK_PAT_PASSWORD)
account() { call "$viewer" "$BASE_URL/api/v1/accounts/00000000-0000-4000-8000-000000000$1" | jq -r '"\(.availableBalance * 100) \(.reservedBalance * 100) \(.status)"'; }
actual="wires $(call "$viewer" "$BASE_URL/api/v1/wires" | jq '.items | length'), $(account 101), $(account 102), $(account 103), $(account 104)"
expected='wires 0, 500000000 0 ACTIVE, 500000000 0 ACTIVE, 500000 0 FROZEN, 2500 0 ACTIVE'
if [[ "$actual" != "$expected" ]]; then
    printf 'FAIL  The demo data does not match the seed\n  expected: %s\n  actual:   %s\n' "$expected" "$actual"
    exit 1
fi
printf 'PASS  %s holds no wires, and all four accounts have their seeded balances\n' "$BASE_URL"
