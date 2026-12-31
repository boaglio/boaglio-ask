#!/usr/bin/env bash
# Updates ask.boaglio.com on this server, from the git clone it is in (run as root from anywhere):
# git pull, build with tests, restart, health check; the previous release comes back if the new one fails.
#
#   deploy/update-ask.sh            does nothing when the last commit is already deployed
#   deploy/update-ask.sh --force    builds and deploys it anyway
#
# The first time, run "deploy/deploy.sh install" and write the Groq key.
set -euo pipefail

APP=boaglio-ask
DEPLOYED=/opt/$APP/deployed-commit      # written by deploy.sh

cd "$(dirname "$0")/.."
log()  { printf '==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

# in a function, so that bash has read everything before git pull changes this file
main() {
    local force="" commit
    case "$#:${1:-}" in
        0:)        ;;
        1:--force) force=1 ;;
        *)         sed -n '2,8p' deploy/update-ask.sh; exit 2 ;;
    esac
    [[ $(id -u) -eq 0 ]] || fail "run as root, on the server"

    log "git pull"
    git pull --ff-only
    commit=$(git rev-parse HEAD)
    if [[ -z $force && $(cat "$DEPLOYED" 2>/dev/null || true) == "$commit" ]]; then
        log "Already deployed: $(git log -1 --format='%h %s')  (--force to deploy it again)"
        exit 0
    fi
    if ! cmp -s "deploy/$APP.service" "/etc/systemd/system/$APP.service"; then
        log "WARNING: deploy/$APP.service is not the installed one: run deploy/deploy.sh install, and then this with --force"
    fi
    log "Deploying $(git log -1 --format='%h %s')"
    deploy/deploy.sh deploy
    exit 0
}

main "$@"
