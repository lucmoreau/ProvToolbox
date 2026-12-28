-- Run by PostgreSQL's image, with psql, when the database is first made. The three roles of a store:
--   store_owner   owns the database: the store's install and the deployment's SQL run as it (and the Java service,
--                 which installs when it starts)
--   store_server  the Rust server: it records and reads, and can change no definition
--   store_reader  reads only: for a person, a dashboard, a back-up
-- What the owner makes later is granted to the two others by default privileges, and again by install/extra-sql.sh.
-- The passwords come from the container's environment (docker.conf/.env). One that is not set leaves its variable
-- undefined, which is an error here, and the database is then not made.
-- (SQL and not a shell script: a script mounted from the host is not always allowed to run in the container.)
\getenv owner_pass STORE_DB_OWNER_PASS
\getenv server_pass STORE_DB_SERVER_PASS
\getenv reader_pass STORE_DB_READER_PASS
SELECT current_database() AS db \gset
CREATE ROLE store_owner  LOGIN PASSWORD :'owner_pass';
CREATE ROLE store_server LOGIN PASSWORD :'server_pass';
CREATE ROLE store_reader LOGIN PASSWORD :'reader_pass';
ALTER DATABASE :"db" OWNER TO store_owner;
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO store_server, store_reader;
ALTER SCHEMA public OWNER TO store_owner;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO store_server, store_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE store_owner IN SCHEMA public GRANT SELECT, INSERT, UPDATE ON TABLES TO store_server;
ALTER DEFAULT PRIVILEGES FOR ROLE store_owner IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO store_server;
ALTER DEFAULT PRIVILEGES FOR ROLE store_owner IN SCHEMA public GRANT SELECT ON TABLES TO store_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE store_owner IN SCHEMA public GRANT SELECT ON SEQUENCES TO store_reader;
-- the health check waits for this: the server is up during this script, before the roles are there
\! touch "$PGDATA/.roles-made"
