#!/usr/bin/env bash
# Deploys one image tag to the hosted demo and runs PAT. If PAT fails, it redeploys the previous good tag.
# Usage: deploy-hosted.sh REVISION [PREVIOUS_GOOD_REVISION]
# Needs BASE_URL, RENDER_DEPLOY_HOOK_URL, and WIRECHECK_PAT_PASSWORD. Each tag is a full commit ID and never moves.
# FORCE_PAT_FAILURE=true asks PAT for a migration that does not exist, which rehearses the rollback.
# The exit status is 0 only when the new tag passed. A rollback always fails the run, even when it works.
set -euo pipefail
umask 077

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
revision=${1:?Give the commit to deploy}
previous=${2:-}
image=${WIRECHECK_IMAGE_NAME:-ghcr.io/beaprogram/wirecheck-qa}
: "${BASE_URL:?Set BASE_URL to the origin of the app}" "${RENDER_DEPLOY_HOOK_URL:?Set the RENDER_DEPLOY_HOOK_URL secret}"
: "${WIRECHECK_PAT_PASSWORD:?Set the WIRECHECK_PAT_PASSWORD secret}"
mkdir -p .local
run=$(mktemp -d "$PWD/.local/deploy.XXXXXXXX")
cleanup() {
    if [[ -d "$run/previous" ]]; then
        cp -R "$run/previous/.local" "$run/previous-evidence" 2>/dev/null || true
        git worktree remove --force "$run/previous" || true
    fi
}
trap cleanup EXIT
say() { printf '%s\n' "$1" | tee -a "$run/summary.txt"; }
stop() {
    say "FAIL  $1"
    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then printf '::error title=Hosted deployment::%s\n' "$1"; fi
    exit 1
}
# The hook URL works like a password, so it goes through standard input and never appears in a process list or log.
deploy() {
    say "INFO  Deploying $image:$1"
    printf 'url = "%s&imgURL=%s"\n' "$RENDER_DEPLOY_HOOK_URL" "$(jq -rn --arg url "$image:$1" '$url | @uri')" \
        | curl -fsS -o /dev/null -X POST -K -
}

schema=${PAT_SCHEMA:-}
if [[ "${FORCE_PAT_FAILURE:-}" == true ]]; then
    schema=9999
    say "INFO  Rehearsal: PAT will ask for migration $schema, which does not exist"
fi
if deploy "$revision" && PAT_SCHEMA=$schema ./scripts/run-hosted-pat.sh "$revision"; then
    say "PASS  $image:$revision is live and passed PAT"
    exit 0
fi

if [[ -z "$previous" ]]; then
    stop "$image:$revision failed, and no earlier tag has passed PAT. Nothing was rolled back."
fi
say "INFO  $image:$revision failed. Rolling back to $image:$previous"
# The previous release is checked with its own PAT suite, because it does not have newer features.
git worktree add -q --detach "$run/previous" "$previous"
if deploy "$previous" && PAT_SCHEMA= "$run/previous/scripts/run-hosted-pat.sh" "$previous"; then
    stop "$image:$revision failed. Rolled back to $image:$previous, which is live and passed PAT."
fi
stop "$image:$revision failed, and the rollback to $image:$previous failed too. The hosted demo needs attention."
