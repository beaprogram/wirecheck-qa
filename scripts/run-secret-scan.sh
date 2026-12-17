#!/usr/bin/env bash
# Scans every commit for secrets with gitleaks. It fails if any commit was left out.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
image=ghcr.io/gitleaks/gitleaks:v8.30.1@sha256:c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f
if [[ "$(git rev-parse --is-shallow-repository)" == true ]]; then printf 'Fetch the full history first.\n' >&2; exit 2; fi
container=
output=$(mktemp)
trap 'if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null 2>&1 || true; fi; rm -f "$output"' EXIT
# The history is copied in, because an empty mount would scan nothing and still report no leaks.
container=$(docker create "$image" git /repo --config /gitleaks.toml --log-opts=--all --redact --no-banner --no-color --verbose)
git clone -q --mirror "file://$root" "$output.git"
docker cp "$output.git" "$container:/repo" >/dev/null 2>&1
docker cp .gitleaks.toml "$container:/gitleaks.toml" >/dev/null 2>&1
rm -rf "$output.git"
status=0
docker start -a "$container" > "$output" 2>&1 || status=$?
cat "$output"
# gitleaks does not count commits that only delete files.
expected=$(git log --all --no-merges --diff-filter=d --name-only --format='commit %H' | awk '/^commit /{ c=$2; next } NF { seen[c] = 1 } END { for (c in seen) n++; print n + 0 }')
scanned=$(sed -nE 's/.* ([0-9]+) commits scanned.*/\1/p' "$output")
if [[ "$status" != 0 ]]; then exit "$status"; fi
if [[ -z "$scanned" || "$scanned" -lt "$expected" ]]; then printf 'FAIL  %s of %s commits scanned\n' "${scanned:-0}" "$expected" >&2; exit 1; fi
printf 'PASS  %s commits scanned, no secrets found\n' "$scanned"
