#!/usr/bin/env bash
# make test.roles: what each role of the database can and cannot do. The server's role records and reads, and can
# change no definition; the reader's reads and can write nothing. Each statement that must be refused is tried in a
# transaction that is rolled back, so nothing is changed when one is, wrongly, accepted.
set -euo pipefail
: "${ENV_FILE:?}" "${COMPOSE_FILE:?}" "${STORE_PROJECT:?}" "${STORE_DB_NAME:?}"
pass() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -1; }
q() { # role, password variable, statement
  docker compose --project-name "$STORE_PROJECT" -f "$COMPOSE_FILE" --env-file "$ENV_FILE" exec -T -e PGPASSWORD="$(pass "$2")" store-db \
    psql -X -tA -h 127.0.0.1 -U "$1" -d "$STORE_DB_NAME" -v ON_ERROR_STOP=1 -c "BEGIN; $3; ROLLBACK;" 2>&1
}
fail=0
refused() { if out="$(q "$1" "$2" "$4")"; then printf '  ✗ %s: %s was ACCEPTED\n' "$1" "$3"; fail=1; else printf '  ✓ %s: %s refused (%s)\n' "$1" "$3" "$(printf '%s' "$out" | grep -m1 -o 'permission denied[^"]*\|must be owner[^"]*' || printf '%s' "$out" | head -1 | cut -c1-80)"; fi; }
accepted() { if out="$(q "$1" "$2" "$4")"; then printf '  ✓ %s: %s\n' "$1" "$3"; else printf '  ✗ %s: %s was REFUSED: %s\n' "$1" "$3" "$(printf '%s' "$out" | head -1 | cut -c1-120)"; fail=1; fi; }

accepted store_server STORE_DB_SERVER_PASS "reads record_index" "SELECT count(*) FROM record_index"
accepted store_server STORE_DB_SERVER_PASS "writes record_index" "INSERT INTO record_index (key, table_name, principal) SELECT 0, 'test.roles', 'test.roles' WHERE false"
refused  store_server STORE_DB_SERVER_PASS "CREATE TABLE" "CREATE TABLE test_roles_x (a int)"
refused  store_server STORE_DB_SERVER_PASS "ALTER TABLE" "ALTER TABLE record_index ADD COLUMN test_roles_x int"
refused  store_server STORE_DB_SERVER_PASS "DROP TABLE" "DROP TABLE record_index"
refused  store_server STORE_DB_SERVER_PASS "TRUNCATE" "TRUNCATE record_index"
refused  store_server STORE_DB_SERVER_PASS "DELETE from record_index" "DELETE FROM record_index WHERE false"
table="$(q store_reader STORE_DB_READER_PASS "SELECT 'table:' || min(table_name) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name <> 'record_index'" | sed -n 's/^table://p')"
refused  store_server STORE_DB_SERVER_PASS "DELETE from the records ($table)" "DELETE FROM \"$table\""
refused  store_server STORE_DB_SERVER_PASS "CREATE FUNCTION" "CREATE FUNCTION test_roles_f() RETURNS int LANGUAGE sql AS 'SELECT 1'"
accepted store_server STORE_DB_SERVER_PASS "a temporary table, for a reading that needs one" "CREATE TEMPORARY TABLE test_roles_t (a int)"
accepted store_reader STORE_DB_READER_PASS "reads record_index" "SELECT count(*) FROM record_index"
refused  store_reader STORE_DB_READER_PASS "INSERT" "INSERT INTO record_index (key, table_name, principal) VALUES (0, 'test.roles', 'test.roles')"
refused  store_reader STORE_DB_READER_PASS "CREATE TABLE" "CREATE TABLE test_roles_x (a int)"

[ "$fail" = 0 ] && echo "test.roles: passed" || { echo "test.roles: FAILED"; exit 1; }
