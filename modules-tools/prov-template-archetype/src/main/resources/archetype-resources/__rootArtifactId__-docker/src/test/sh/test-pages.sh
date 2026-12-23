#!/bin/bash

# Tests of the dashboard page (form2.html) in a browser, against the image.
#
# Usage: test-pages.sh
#
# Starts the compose stack (docker.conf/docker-compose.yml, with
# src/test/pages/compose.pages.yml) under its own project name, port and data
# folder, so that it does not touch a running deployment, with no login
# (TPL_SECURITY_MODE=none) and the Querier's test queries
# (src/test/pages/queries); then runs the Playwright tests of src/test/pages in
# a container on the stack's network, and stops the stack (KEEP=true leaves it
# running). The tests read the catalogue from the page (its builders, their
# bindings): for every template they fill the Composer with values of each
# variable's type, submit them, and check what the service stored and what
# the other tabs make of it.
#
# Needs: the image (make image), Docker with compose, and the network for the
# Playwright image and its npm package, and for the page's own CDN scripts.
#
# Environment: ENV_FILE (its TPL_DB_USER, TPL_DB_PASS and POSTGRES_PASSWORD
# are used when set, else test values), COMPOSE_FILE, TPL_CONTEXT, TPL_IMAGE,
# TEST_PORT (18081: the page on http://localhost:TEST_PORT, for a look while
# KEEP=true), TEST_DATA_DIR, TEST_RESULTS (the report and traces, default
# target/pages-test), KEEP, STARTUP_TIMEOUT, TPL_TEST_PAGE (form2.html),
# TPL_TEST_GREP (only the tests whose title matches).

set -u

ENV_FILE=${ENV_FILE:-docker.conf/.env}
COMPOSE_FILE=${COMPOSE_FILE:-docker.conf/docker-compose.yml}
PAGES_FILE=${PAGES_FILE:-src/test/pages/compose.pages.yml}
CONTEXT=${TPL_CONTEXT:?TPL_CONTEXT, the service context such as /book}
TEST_PORT=${TEST_PORT:-18081}
STARTUP_TIMEOUT=${STARTUP_TIMEOUT:-300}
KEEP=${KEEP:-false}
PROJECT="tpl-pages-test"
TEST_DATA_DIR=${TEST_DATA_DIR:-$(pwd)/target/pages-test/data}
TEST_RESULTS=${TEST_RESULTS:-$(pwd)/target/pages-test/results}

BASE="http://localhost:$TEST_PORT$CONTEXT"

# the value of a variable: the environment first, else ENV_FILE
lookup() {
    local name=$1
    if [ -n "${!name+set}" ]; then printf '%s' "${!name}"; return 0; fi
    [ -r "$ENV_FILE" ] || return 1
    local line
    line=$(grep -E "^[[:space:]]*(export[[:space:]]+)?$name=" "$ENV_FILE" | tail -1) || return 1
    line=${line#*=}
    line=${line%\"}; line=${line#\"}
    line=${line%\'}; line=${line#\'}
    printf '%s' "$line"
}

IMAGE=$(lookup TPL_IMAGE)
IMAGE=${IMAGE:-${DEFAULT_IMAGE:?TPL_IMAGE or DEFAULT_IMAGE, the image to test}}
DB_USER=$(lookup TPL_DB_USER); DB_USER=${DB_USER:-tpltest}
DB_PASS=$(lookup TPL_DB_PASS); DB_PASS=${DB_PASS:-tpltest}
PG_PASS=$(lookup POSTGRES_PASSWORD); PG_PASS=${PG_PASS:-tpltest}

compose() {
    TPL_IMAGE=$IMAGE \
    TPL_SECURITY_MODE=none \
    TPL_HTTP_PORT=$TEST_PORT \
    TPL_PUBLIC_URL=http://provtemplates:8080 \
    TPL_DATA_DIR=$TEST_DATA_DIR \
    TPL_PROJECT=$PROJECT \
    TPL_SECURITY_CONFIG= \
    TPL_DB_USER=$DB_USER TPL_DB_PASS=$DB_PASS POSTGRES_PASSWORD=$PG_PASS \
    TPL_CONTEXT=$CONTEXT \
    TPL_TEST_RESULTS=$TEST_RESULTS \
    TPL_TEST_OWNER="$(id -u):$(id -g)" \
        docker compose --project-name "$PROJECT" -f "$COMPOSE_FILE" -f "$PAGES_FILE" "$@"
}

clean_data() {
    # the database files belong to the containers' users: remove them from a container
    [ -d "$TEST_DATA_DIR" ] && docker run --rm --entrypoint sh -v "$TEST_DATA_DIR:/data" postgres:16 -c 'rm -rf /data/* /data/.[!.]*' >/dev/null 2>&1
    rm -rf "$TEST_DATA_DIR"
}

finish() {
    if [ "$KEEP" = true ]; then
        echo "KEEP=true: stack $PROJECT left running on $BASE/form2.html (make test.pages.down to stop it)"
    else
        compose --profile pages down -v --remove-orphans >/dev/null 2>&1
        clean_data
    fi
}
trap finish EXIT

wait_ready() {
    local deadline=$(( $(date +%s) + STARTUP_TIMEOUT )) code state
    while [ "$(date +%s)" -lt "$deadline" ]; do
        code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$BASE/")
        [ "$code" = 200 ] && return 0
        state=$(docker inspect -f '{{.State.Status}} {{.RestartCount}}' "$(compose ps -q provtemplates 2>/dev/null)" 2>/dev/null)
        case "$state" in
            restarting*|exited*|"running "[1-9]*)
                echo "the service container does not stay up ($state):"
                compose logs --no-color --tail 40 provtemplates
                return 1 ;;
        esac
        sleep 3
    done
    echo "the service did not answer $BASE/ within $STARTUP_TIMEOUT s:"
    compose logs --no-color --tail 60 provtemplates
    return 1
}

echo "Page tests, image $IMAGE, on $BASE (project $PROJECT)"

compose --profile pages down -v --remove-orphans >/dev/null 2>&1
clean_data
mkdir -p "$TEST_DATA_DIR" "$TEST_RESULTS"

echo "Starting the stack"
if ! compose up -d >"$TEST_RESULTS/up.log" 2>&1; then
    cat "$TEST_RESULTS/up.log"
    echo "FAILED: the stack did not start"
    exit 1
fi
wait_ready || { echo "FAILED: the service did not start"; exit 1; }
echo "Service up; running the browser tests"

compose --profile pages run --rm playwright
STATUS=$?
compose logs --no-color provtemplates > "$TEST_RESULTS/service.log" 2>&1
if [ $STATUS -eq 0 ]; then
    echo "PASSED (report: $TEST_RESULTS/report/index.html)"
else
    echo "FAILED (report: $TEST_RESULTS/report/index.html, the service's log: $TEST_RESULTS/service.log)"
fi
exit $STATUS
