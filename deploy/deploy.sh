#!/usr/bin/env bash
# Deploys ask.boaglio.com on this server, from the git clone it is in (run as root from anywhere):
#
#   deploy/deploy.sh install    user, folders, systemd service, settings and API keys files (can be repeated)
#   deploy/deploy.sh deploy     build this checkout (with tests), restart, health check; goes back if it fails
#   deploy/deploy.sh rollback   back to the release before the current one
#   deploy/deploy.sh status
#   deploy/deploy.sh logs
#
# update-ask.sh does "git pull" and "deploy" in one go; this script doesn't pull. It doesn't touch the web server,
# and never deletes anything: old releases stay in /opt/boaglio-ask/releases until you remove them.
set -euo pipefail

APP=boaglio-ask
APP_USER=ask
HOST=ask.boaglio.com
BASE=/opt/$APP
RELEASES=$BASE/releases
CURRENT=$BASE/current.jar
DEPLOYED=$BASE/deployed-commit     # read by update-ask.sh: commit of the last good deploy
CONF=/etc/$APP
ENV_FILE=$CONF/$APP.env
KEYS_FILE=$CONF/api-keys.env
HEALTH_TIMEOUT=60      # seconds to wait for the app after a restart

cd "$(dirname "$0")/.."
usage() { sed -n '2,11p' deploy/deploy.sh; exit 2; }
log()   { printf '==> %s\n' "$*"; }
fail()  { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

[[ $# -eq 1 ]] || usage
[[ $(id -u) -eq 0 ]] || fail "run as root, on the server"

app_port()  { sed -n 's/^SERVER_PORT=//p' "$ENV_FILE" | tr -d "'\"" | tail -1; }
releases()  { find "$RELEASES" -maxdepth 1 -name "$APP-*.jar" -printf '%f\n' | sort; }   # oldest first
switch_to() { ln -sfn "$1" "$CURRENT.new" && mv -T "$CURRENT.new" "$CURRENT"; }

restart_and_check() {
    local waited page
    systemctl restart "$APP"
    for (( waited = 0; waited < HEALTH_TIMEOUT; waited += 2 )); do
        sleep 2
        page=$(curl -fsS --max-time 5 "http://127.0.0.1:$(app_port)/" 2>/dev/null || true)
        # is-active and the name too: another program on this port could be the one that answers
        if systemctl is-active --quiet "$APP" && [[ $page == *"$HOST"* ]]; then
            log "Healthy"
            return 0
        fi
    done
    journalctl -u "$APP" -n 40 --no-pager || true
    return 1
}

cmd_install() {
    [[ -x /usr/bin/java ]] || fail "the service runs /usr/bin/java"
    id "$APP_USER" >/dev/null 2>&1 || useradd --system --home-dir "$BASE" --shell /usr/sbin/nologin "$APP_USER"
    install -d -o root -g root -m 755 "$BASE" "$RELEASES"
    install -d -o root -g "$APP_USER" -m 750 "$CONF"
    if [[ ! -e $ENV_FILE ]]; then
        install -o root -g "$APP_USER" -m 640 "deploy/$APP.env.example" "$ENV_FILE"
        log "Created $ENV_FILE"
        if [[ -n $(ss -ltnH "sport = :$(app_port)") ]]; then
            log "WARNING: port $(app_port) is in use: change it there and in the proxy of the web server"
        fi
    fi
    if [[ ! -e $KEYS_FILE ]]; then
        install -o root -g "$APP_USER" -m 640 deploy/api-keys.env.example "$KEYS_FILE"
        log "Created $KEYS_FILE: write the Groq key there"
    fi
    install -o root -g root -m 644 "deploy/$APP.service" "/etc/systemd/system/$APP.service"
    systemctl daemon-reload
    systemctl enable "$APP" >/dev/null
    log "Installed. Next: check $ENV_FILE and $KEYS_FILE, then deploy"
}

cmd_deploy() {
    local file jars release before
    for file in "$ENV_FILE" "$KEYS_FILE"; do
        [[ -f $file ]] || fail "$file missing: run install first"
        if grep -v '^[[:space:]]*#' "$file" | grep -q change-me; then fail "$file still has 'change-me' values"; fi
    done
    log "Building"
    mvn -B -q clean package
    jars=(target/"$APP"-*.jar)
    [[ -f ${jars[0]} ]] || fail "jar not found in target/"
    release=$RELEASES/$APP-$(date +%Y%m%d-%H%M%S).jar
    before=$(readlink -f "$CURRENT" 2>/dev/null || true)
    install -o root -g root -m 644 "${jars[0]}" "$release"
    switch_to "$release"
    if ! restart_and_check; then
        mv "$release" "$release.failed"      # not a release any more: rollback must not choose it
        [[ -n $before && -f $before ]] || fail "the first release does not start (log above)"
        switch_to "$before"
        restart_and_check || fail "the previous release does not start either (log above)"
        fail "deploy failed, $(basename "$before") is running again"
    fi
    # with local changes the release is not exactly this commit: let update-ask.sh deploy again
    if [[ -z $(git status --porcelain --untracked-files=no) ]]; then
        git rev-parse HEAD > "$DEPLOYED"
    else
        echo "local changes" > "$DEPLOYED"
    fi
    log "Deployed $(basename "$release")"
}

cmd_rollback() {
    local current previous="" r found=""
    current=$(basename "$(readlink -f "$CURRENT")")
    for r in $(releases); do
        if [[ $r == "$current" ]]; then found=1; break; fi
        previous=$r
    done
    [[ -n $found && -n $previous ]] || fail "no release before $current"
    switch_to "$RELEASES/$previous"
    restart_and_check || fail "$previous did not start (log above)"
    log "Running $previous"
}

case $1 in
    install)  cmd_install ;;
    deploy)   cmd_deploy ;;
    rollback) cmd_rollback ;;
    status)   releases; systemctl status "$APP" --no-pager -n 15 || true ;;
    logs)     exec journalctl -u "$APP" -n 100 -f ;;
    *)        usage ;;
esac
