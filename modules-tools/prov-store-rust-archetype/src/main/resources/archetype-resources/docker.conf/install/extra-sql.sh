#!/bin/bash
# The job store-sql: after the store's own install of the catalogue, the further SQL of the deployment, in the order of
# the files' names, each all or nothing as psql runs a file; then the rights of the server's and the reader's roles on
# everything that is there. Run again, it changes nothing that the files do not change themselves.
set -euo pipefail
shopt -s nullglob
for file in /catalogue/extra/*.sql; do
  echo "store-sql: $(basename "$file")"
  psql -X -q -v ON_ERROR_STOP=1 -f "$file" > /dev/null
done
psql -X -q -v ON_ERROR_STOP=1 <<'SQL'
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO store_server;
-- (no DELETE: a store installed before 2026-12-26 gave it one, on this table, for a value registered again)
REVOKE DELETE ON record_index FROM store_server;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO store_server;
-- a reading that says -- @temporary-tables makes some, for its own connection; they are no tables of the store
GRANT TEMPORARY ON DATABASE :"DBNAME" TO store_server;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO store_reader;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO store_reader;
SQL
echo "store-sql: done"
