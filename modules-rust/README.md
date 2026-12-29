# The provenance store in Rust

A store for the records of provenance templates, on PostgreSQL, that works on the same database as the Java service
(`modules-services2`): the same tables, the same hashes, the same answers for the endpoints the two share. The design, with what
was compared and what was not, is in [`docs/design/RUST-PROVENANCE-STORE-DESIGN.md`](../docs/design/RUST-PROVENANCE-STORE-DESIGN.md);
the stages in which it was built, in [`RUST-PROVENANCE-STORE-BOARD.md`](../docs/design/RUST-PROVENANCE-STORE-BOARD.md).
A record can also be had as a PROV document, in PROV-JSONLD, PROV-N or SVG: see *Records as PROV documents*, and
[its design](../docs/design/RUST-PROV-DOCUMENTS-DESIGN.md).

| Crate | |
|---|---|
| `provstore-api` | the catalogue descriptor, and the trait `TemplateInput` that the beans of a compiled catalogue implement |
| `provstore` | the store: recording, reading, named queries, traversals; asynchronous (`tokio`), and `provstore::blocking` |
| `provstore-server` | the store over HTTP: a program for any catalogue, and the library of which a catalogue's own service is made |
| `prov-model` | PROV documents, and their serialisations in PROV-JSONLD, PROV-N and Graphviz's text, the same bytes as Java's |
| `catalogue-tests` | the store with the crates that the template compiler generates; outside the workspace, as it needs the Maven build |

It needs: Rust 1.75 or later, PostgreSQL 14 or later, and a catalogue compiled by the template compiler, which writes, for a
catalogue `x`, the SQL script `x.sql` and beside it the descriptor `x.catalogue.json`. This guide uses the catalogue *plead* of
`prov-template-library`, which the Maven build of that module writes in
`modules-template/prov-template-library/target/template_library/template_library_cli/src/main/resources/`
(`prov-template-library-plead.sql`, `prov-template-library-plead.catalogue.json`): below, `$R` is that directory.

## From a catalogue to a first record

Build the server, in `modules-rust`:

```bash
cargo build --release -p provstore-server
```

Make a database and say where it is, in a file `server.json`:

```bash
createdb provenance
```

```json
{
  "database": "host=127.0.0.1 user=me dbname=provenance",
  "descriptor": "$R/prov-template-library-plead.catalogue.json",
  "listen": "127.0.0.1:7071",
  "access": "open"
}
```

(`"access": "open"`: nobody is asked who they are, which is for a trial on one machine. Without it, people sign in, and the server does not
start until it knows with whom: see *Who asks*.)

(Write the directory in full in place of `$R`: the file is not a shell's.) Install the catalogue, once; it is all installed or
nothing is, and installing again changes no data:

```bash
target/release/provstore-server install $R/prov-template-library-plead.sql server.json
```

The installation needs a role that owns the database. The server can run with one that has less: it reads and adds, changes
`record_index` only, and deletes nothing. Grant this again after an installation that added templates:

```sql
CREATE ROLE recorder LOGIN;
GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA public TO recorder;
GRANT UPDATE ON record_index TO recorder;
GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO recorder;
```

A named query that makes temporary tables also needs the right `TEMPORARY` on the database, which PostgreSQL gives to all by default.

*A database filled by ProvToolbox 2.6.0 or before.* A record with a comma, a double quote or a line break in a text was hashed on another line
than today's, so its check fails though nobody changed it. After the catalogue is installed, compute these hashes again, once; on a copy of the database first:

```bash
target/release/provstore-server renew-hashes server.json            # reads only, and says what it would do
target/release/provstore-server renew-hashes --write server.json    # replaces the hashes
```

A hash is replaced only if it is that of the record as it is now, on its former line. Any other is left, and listed on the standard output (row of
`record_index`, template, identifier, reason; tabs between them): the record was changed, or its hash was never its own. Doing it again changes nothing more. A
record with a signed receipt is left and listed too, as its signature covers the former hash; `--drop-signatures` replaces its hash and removes the
signature. The program needs `SELECT` on the tables and `UPDATE` on `record_index`. The database may be one that the Java service uses: the two stores keep the same hashes.

Start the server:

```bash
target/release/provstore-server server.json
```

Record a transformation of file 1 by method 2. The answer has the identifier of the record (`ID`), and those that the store
gave to what the record made: the transformed file, and the activity.

```bash
curl -i -X POST http://127.0.0.1:7071/statements \
  -H 'Content-Type: application/vnd.kcl.prov-template+json' -H 'Accept: application/vnd.kcl.prov-template+json' \
  -H 'Accept-PROV-hash: SHA3-512' \
  -d '{"isA": "org.openprovenance.prov.template.library.plead.PleadTransforming", "filename": "clean.csv", "file": 1, "method": 2, "organization": 3, "engineer": 4, "n_rows": 1200, "n_cols": 14, "path": "/data/clean.csv", "time": "2026-12-23T10:00:00Z", "start": "2026-12-23T09:58:00Z", "end": "2026-12-23T10:00:00Z"}'
```

```
HTTP/1.1 200 OK
Content-Type: application/vnd.kcl.prov-template+json
Location: /template/org.openprovenance.prov.template.library.plead.PleadTransforming/1
PROV-Hash: eyJTSEEzLTUxMiI6IjM1M2YzZmYw…

[{"ID":1,"isA":"org.openprovenance.prov.template.library.plead.PleadTransforming","transformed_file":1,"transforming":1}]
```

Record a filtering of the file that the transformation made (`"file": 1` is the `transformed_file` above), under a key: sent
again under the same key, by a client that had no answer, it records nothing and is answered as the first time.

```bash
curl -X POST http://127.0.0.1:7071/statements \
  -H 'Content-Type: application/vnd.kcl.prov-template+json' -H 'Accept: application/vnd.kcl.prov-template+json' \
  -H 'Idempotency-Key: filtering-2026-12-23-001' \
  -d '{"isA": "org.openprovenance.prov.template.library.plead.PleadFiltering", "filename": "filtered.csv", "file": 1, "method": 5, "organization": 3, "engineer": 4, "n_rows": 800, "n_cols": 14, "path": "/data/filtered.csv", "time": "2026-12-23T11:00:00Z", "start": "2026-12-23T10:58:00Z", "end": "2026-12-23T11:00:00Z"}'
```

```
[{"ID":1,"filtered_file":2,"filtering":2,"isA":"org.openprovenance.prov.template.library.plead.PleadFiltering"}]
```

## Reading

```bash
N=org.openprovenance.prov.template.library.plead
curl http://127.0.0.1:7071/template/$N.PleadFiltering/1.csv     # the line that the hash covers
curl http://127.0.0.1:7071/record/$N.PleadFiltering/1           # the record as JSON
curl http://127.0.0.1:7071/hash/template/$N.PleadFiltering/1    # the hash kept
curl http://127.0.0.1:7071/rehash/template/$N.PleadFiltering/1  # the hash of the record as it is now, and whether it is the one kept
curl http://127.0.0.1:7071/template/plead_filtering/last/5.json # the latest records of the principal
curl http://127.0.0.1:7071/mentioning/file/1                    # the records that mention file 1: `table_name` and `key` say which; `id` and `created_at` are the file's
curl -X POST http://127.0.0.1:7071/templates/records -d '{"base_relation": "file", "limit": 10}'   # a search, as CSV
curl http://127.0.0.1:7071/openapi.json                         # the addresses of this server, described (OpenAPI 3.0)
```

The description has the names of the catalogue's templates and of the named queries, and leaves out what this server would answer
501. Like every address but `/health`, it asks for a token when the server checks tokens.

The server above answers 501 to a record asked as a PROV document: for that, build the service of the catalogue, which follows.

## Records as PROV documents

A document is made by code that the template compiler generates from the template. So the service that answers documents is built
for one catalogue: it is a program of the crate that the compiler writes for it (for *plead*,
`modules-template/prov-template-library/target/rust/plead`; below, `$C`). In that directory:

```bash
cargo build --release --features server
```

gives `target/release/plead_catalogue_server`. It does all that `provstore-server` does, with the same configuration, but for two
things: it holds its catalogue, so that `descriptor` is not needed (one that is given must be the same file, or the program does
not start), and `install` is not given a script. `renew-hashes` is the same.

```bash
target/release/plead_catalogue_server install server.json
target/release/plead_catalogue_server server.json
```

```bash
curl http://127.0.0.1:7071/template/$N.PleadFiltering/1.provn                  # also .jsonld, .svg, .qualified.svg and .qualified-inv.svg
curl http://127.0.0.1:7071/template/$N.PleadFiltering/1/filtered_file.provn    # only the node that a variable names
curl http://127.0.0.1:7071/live/file/2.provn                                   # a node, from the records that mention it (30 at most)
curl -X POST http://127.0.0.1:7071/templates.jsonld \
  -d "{\"key\": [{\"isA\": \"$N.PleadTransforming\", \"ID\": 1}, {\"isA\": \"$N.PleadFiltering\", \"ID\": 1}]}"   # several records, merged
```

Without extension, `/live/…` and the address of a variable answer in the format that `Accept` asks for: PROV-JSONLD by default, SVG for a browser.
A record that is not there, or that the caller may not read, gives a document without statements, as in the Java service.

**When a template changes**, compile the catalogue again, build the service again and deploy it again: the server is as old as the
crate that it was built from.

**The settings of the compiler** that make this, in the configuration of the catalogue, beside `rust_dir` and `rust_crate`: `rust_prov_model`
and `rust_store_server` say where cargo finds these two crates (a path from the root of the generated crate, or an absolute one).
With the first alone, the crate has the documents and no server. `sqlFile` is needed for the server.

**Names.** The identifiers in a document are addresses, under what `prov_api` says: `https://prov.example/api/live/file/2`. Give it
the address by which the service is reached, prefix included; a service that takes the place of a Java one must have the value that
the Java one had (`PROV_API`), or the same records get other identifiers.

**Times** are written in the time zone of the machine, as by the Java service: set `TZ` (`TZ=Europe/London`) to have another. The
zones are read from the system, which must have them (`tzdata`); the server says at its start which zone it writes.

**The layouts of a drawing** are those of Java's `prov-dot`, by the extension: `.svg` is the plain one, of the Java service. `.qualified.svg`
draws nearly every relation with a point, a box for its identifier and its attributes, and dashed lines to the statements that it refers to; `.qualified-inv.svg`
is the same, with an invalidation laid out between its entity and its activity. In these two, values are cut at 20 characters, not 100. The Java
service does not serve them: there, they are formats of template expansion. `Accept` always gives the plain one.

**Drawings** are made by the program `dot` of [Graphviz](https://graphviz.org), which must be installed, with fonts. The server finds it in `PATH`, or where
the setting `dot` says; without it, SVG is answered 501 and the rest works. A drawing is stopped after `dot_timeout` seconds and answered 504, and
`dot_at_once` drawings are made at a time, the others waiting. Fifty records take 0.1 s, five hundred 2 s, five thousand five minutes:
read a large document in another format.

**What is not covered.** Documents are written and not read: there is no reader of PROV-N or PROV-JSONLD here, and no RDF, XML or
JSON of PROV. A template's statements `wasStartedBy`, `wasEndedBy`, `wasInformedBy`, `mentionOf`, qualified `alternateOf` and dictionaries are **left out
of the documents without a word**, by the Java builder and so by this one.

## A first traversal

Backward from the filtered file: what it was made from.

```bash
curl -X POST http://127.0.0.1:7071/traversal/backward \
  -d '{"from": {"template": "org.openprovenance.prov.template.library.plead.PleadFiltering", "id": 1, "property": "filtered_file"}}'
```

```
{"edges":[{"in_id":1,"in_property":"file","in_template":"org.openprovenance.prov.template.library.plead.PleadFiltering","in_type":"None1",
           "out_id":1,"out_property":"transformed_file","out_template":"org.openprovenance.prov.template.library.plead.PleadTransforming","out_type":"None1"}],
 "truncated":false}
```

One connection: the record `PleadFiltering` 1 used, as its `file`, what the record `PleadTransforming` 1 made as its
`transformed_file`. `/traversal/forward` answers what was made from a node, with connections of the same form;
`/traversal/slice`, with `from` and `to`, what lies between two nodes. `relations` (kinds by name, `["wasDerivedFrom"]` by
default; `null` for all), `max_depth` (100) and `max_nodes` (2000) bound the walk. **`"truncated": true` says that a bound was
reached: such an answer is not the whole of what there is.**

## Named queries

With `"queries": ["/path/to/queries"]` in the configuration, a file `recent.sql` of that directory is the query `recent`:
`POST /query/recent/post` with a JSON object of its parameters (`:name` in the text; a default as `--@default name=value`);
`GET /query/list-of-queries` lists them. A value is never written into the text: each is bound. A query runs in a transaction
that can only read.

## Who asks

A principal reads the records it made and those granted to it (`access_control`); those named in `readers` read every record. How the
server knows who asks is said by `access`:

| `access` | Who asks | Needs |
|---|---|---|
| `signin` (default) | a person who signed in with a browser, or a program with a bearer token | `bearer_issuer`, `signin_client`, `public_url` |
| `token` | a program with a bearer token, and nobody else | `bearer_issuer` or `bearer_keys` |
| `proxy` | whom the header of a proxy names | `principal_header` |
| `open` | nobody is asked: every request is by the principal `nil` | |

A server that lacks what its `access` needs does not start, and says what is missing; nor does one that is given a setting of another
`access`. So no server is open because something was forgotten. **A configuration written before 2026-12-26 needs one more line**: `"access": "open"` if it
names no issuer and no header, `"token"` if it names an issuer or keys, `"proxy"` if it names a header (`PROVSTORE_ACCESS` in the environment).

**People sign in with a browser**, through an issuer that speaks OpenID Connect (Keycloak, for example), and nothing needs to stand in front of the server for it:

```json
{
  "bearer_issuer": "https://login.example.org/realms/main",
  "bearer_audience": ["store"],
  "signin_client": "store-web",
  "public_url": "https://store.example.org",
  "path_prefix": "/x/provapi",
  "context": "/x",
  "pages": "/srv/store/pages"
}
```

- *What happens.* Whoever opens a page, or the address of a record, without a session is sent to the issuer, and comes back to what they asked for. The server keeps the tokens in its
  memory and gives the browser a cookie that names the session. At each request the person's access token passes the check described below for a bearer
  token, so the principal is the same as for a program that sends that person's token. A program, or the script of a page, without session or token is answered 401 and never sent to a page.
- *At the issuer*, a client (`signin_client`) with: the flow by authorization code ("Standard flow" in Keycloak); the address of return `https://store.example.org/x/callback`; the address after signing out
  `https://store.example.org/x/signout`; and, if `bearer_audience` is named, that audience in its access tokens, which Keycloak puts there only if a mapper of the client
  ("Audience") adds it. The access tokens must be JWTs. If `bearer_clients` is named, this client is among them.
- *The secret*, if the client has one (it is not public): in `PROVSTORE_SIGNIN_SECRET`, or in a file that `signin_secret_file` names; it is refused in the configuration. PKCE is used with or without.
- *Addresses*, under `context`: `GET /signin?to=/x/forms.html` signs in and goes there; `POST /signout` ends the session, and the issuer's; `GET /session` says
  `{"principal": …, "ends_in": seconds}`, or 401.
- *A session ends* after `signin_idle` seconds without a request, after `signin_max` in all, when the issuer refuses to renew its token, and when the server stops. A role that is taken away
  counts from the next renewal, which comes when the access token ends.
- *Other sites.* A request of a session that is not a `GET` is refused (403) unless its `Origin` is `public_url`: that must be what the browser shows, port included.
- *An issuer with two addresses*: if this server does not reach it where browsers do (containers), `issuer_address` says where, and `bearer_issuer` stays the name in the tokens.
- *Pages.* `pages` names a folder whose files are delivered under `context`, to who is signed in. For `forms.html`, they are those of a built web application of the Java service, `W`, and of its webjars:

```bash
mkdir pages && cp $W/*.html $W/*.js $W/favicon.ico pages/
for jar in $W/WEB-INF/lib/*.jar; do unzip -qo $jar 'META-INF/resources/*' -d jars 2>/dev/null; done; cp -R jars/META-INF/resources/* pages/
```

  The page has the context of that application written in it: `context` is the same, and `path_prefix` is that and `/provapi`. What it offers that this server does not have is listed in T83 of `TODO.md`.

**The server speaks HTTP, not HTTPS**: cookies and tokens cross the network in clear unless what carries the connection encrypts it. With a `public_url` in `http://` that is not of the machine itself, it starts and warns.

**A bearer token is checked by the server itself**, with `access` `signin` or `token`. Name the issuer of the tokens (`bearer_issuer`), or their keys
(`bearer_keys`), or both: every request then carries `Authorization: Bearer <token>`, a signed JWT, and the principal is a
claim of the token (`preferred_username`, as for the Java service, unless `bearer_principal_claim` names another). A request that has both a token and a session is by the token's principal.

```json
{ "access": "token", "bearer_issuer": "https://login.example.org/realms/main", "bearer_audience": ["store"], "bearer_role": "recorder" }
```

- *The keys.* With `bearer_issuer` alone, those the issuer publishes: the server asks
  `<issuer>/.well-known/openid-configuration` for its `jwks_uri`. With `bearer_keys`, a file (a JWKS, or one JWK), read when
  the server starts, or the address of a JWKS. Keys that are fetched are fetched again after `bearer_keys_refresh` seconds,
  and when a token names a key that the server does not have, at most once a minute. If the issuer does not answer, the keys
  fetched before are kept for `bearer_keys_max_age` seconds, a day by default; after that, or if none was ever fetched, a
  request with a token is answered 503 until the issuer answers.
- *A private certificate authority.* Keys are fetched over HTTPS from an issuer whose certificate is of a public authority. If
  it is of an authority of your own, name in `bearer_ca` the file of that authority's certificate, in PEM (several one after
  the other, if there are several). They are trusted beside the public ones, for all that is asked of the issuer. The file is read when the server
  starts. It holds the authority's certificate, not the issuer's own.
- *What is checked.* The signature (RSA, ECDSA P-256 and P-384, Ed25519; never a shared secret, never an unsigned token); the
  expiry, which a token must have, and `nbf` if it has one, within `bearer_leeway` seconds; `iss`, if `bearer_issuer` is named;
  `aud`, if `bearer_audience` is; `azp` (or `client_id`), if `bearer_clients` is; the role, if `bearer_role` is, in the claim
  that `bearer_roles_claim` names.
- *Refusals*, as JSON. No token, or one that is not valid: 401, `{"error": "unauthorized", "message": …}`, with
  `WWW-Authenticate: Bearer` (and `error="invalid_token"` if a token was sent). A valid token of a client that is not let in,
  or without the role: 403, `{"error": "forbidden", "message": …}`. No keys to check with: 503,
  `{"error": "keys unavailable", "message": …}`.
- *Open.* `GET /health` is answered without a token. Nothing else is.

**By a header that a proxy sets.** Behind a proxy that authenticates, with `"access": "proxy"`, name in `principal_header` the header in which the proxy
gives the user: the server then takes the principal from it, and from nothing else. **That header is believed: the server must
then be reachable by the proxy only, and the proxy must remove the header from what it receives.**

## Where it answers

With `"path_prefix": "/x/provapi"`, every path of the server is under that prefix, `/x/provapi/statements`,
`/x/provapi/query/…`, and is answered nowhere else (404): for clients that call the Java service under such a path, with
nothing in front of the server to rewrite it. `GET /health` is answered under the prefix and at the root too, for what watches
the server without knowing the prefix. The `Location` of an answer is `public_url`, the prefix, and the path of the record:
`public_url` is given without the prefix.

## Explanations

The server writes no sentence about a record; it can ask a program of yours to, the *explainer*, and pass its answer on.
ProvToolbox has one, for any catalogue: [explanation-service](../modules-explanations/explanation-service/README.md). The archetype
[prov-store-rust-archetype](../modules-tools/prov-store-rust-archetype) generates a project that runs the store and its explainer in containers.
Name its address: `"explainer": "http://127.0.0.1:7072"`. Then

```bash
curl -H 'Accept: text/plain' http://127.0.0.1:7071/explanation/template/$N.PleadFiltering/1
```

is answered so: the server reads the record as the caller may see it, and sends it to the explainer:

```
POST /explain
Content-Type: application/json
Accept: text/plain                    (the caller's; and the caller's Accept-PROV-explanation, if there is one)

{"descriptor": "sha256:…", "template": "….PleadFiltering", "id": 1,
 "records": [{"template": "….PleadFiltering", "id": 1, "values": {"filename": "filtered.csv", …}}]}
```

- `descriptor` is the SHA-256 of the bytes of the file `x.catalogue.json` that the server was started with: an explainer made
  for another catalogue, or another version of it, can refuse (409) instead of writing a wrong sentence. Both must be given
  the very same file.
- `records` holds the record; or the elements of a composite, in order, those that the caller may see. It is empty when there
  is no such record or the caller may not see it: the two are not told apart, as in the Java service.
- `"partial": true` is there too when a composite has other elements, which the caller may not see; it is left out otherwise.
- The explainer is told neither who asks nor their token.
- An answer 200 is passed on, with its `Content-Type`. A 406, for a type that the explainer does not write, is answered 406,
  `{"error": "not acceptable", "message": …}`. A 422, for a record that it cannot explain, and a 500 are answered 500,
  `{"error": "explanation failed"}`: asking again would not help. Anything else (another status, a redirection, no answer in
  `explainer_timeout` seconds, an answer cut or too large, more than `explainer_calls` calls at once) is answered 503,
  `{"error": "explanations unavailable"}`; the reason is in the log. The call is not made again.
- Without `explainer`, the address is answered 501.

Whatever the explainer does, records are made and read: a call keeps no connection to the database. `GET /health` stays 200,
and says of the explainer `"ok"`, `"unavailable"` or `"unknown"` (not asked lately: ask again), from `GET <explainer>/health`,
which answers 200 when it is ready. The records travel in clear unless the address is `https://`, with a certificate of a
public authority.

## Configuration

A JSON object; each value can be given, or replaced, by a variable of the environment: `PROVSTORE_DATABASE`,
`PROVSTORE_DESCRIPTOR`, … (a list as its items separated by `:`). A name that is not one of these is refused.

| Name | Default | |
|---|---|---|
| `database` | (required) | `host=… port=… user=… password=… dbname=…`, or a `postgresql://` URL |
| `descriptor` | (required) | the file `x.catalogue.json`; not needed by the service of a catalogue |
| `listen` | `127.0.0.1:7071` | |
| `connections` | 8 | connections to PostgreSQL |
| `queries` | none | directories of named queries |
| `readers` | none | principals who read every record |
| `access` | `signin` | how the server knows who asks: `signin`, `token`, `proxy` or `open`; see *Who asks* |
| `principal_header` | none | see *Who asks* |
| `max_body` | 16777216 | the largest body of a request, in bytes |
| `public_url` | empty | what the `Location` of an answer starts with; for a sign-in, the scheme and host by which browsers reach the server |
| `all_or_nothing` | false | the records of one request all recorded, or none; by default each is recorded or not on its own, as by the Java service |
| `path_prefix` | empty | what every path starts with, as `/x/provapi`; see *Where it answers* |
| `bearer_issuer` | none | the issuer of the bearer tokens (`iss`); see *Who asks* |
| `bearer_keys` | none | the keys that sign the tokens: a file, or the `http(s)://` address of a JWKS |
| `bearer_ca` | none | a PEM file of certificate authorities trusted when keys are fetched, beside the public ones |
| `bearer_audience` | none | audiences, one of which a token must have (`aud`) |
| `bearer_clients` | none | clients to which a token may have been issued (`azp`, or `client_id`) |
| `bearer_role` | none | the role that a token must have |
| `bearer_roles_claim` | `realm_access.roles` | the claim where the roles are: a name, or a path of names |
| `bearer_principal_claim` | `preferred_username` | the claim that gives the principal |
| `bearer_leeway` | 30 | seconds by which the issuer's clock and the server's may differ |
| `bearer_keys_refresh` | 3600 | seconds after which fetched keys are fetched again |
| `bearer_keys_max_age` | 86400 | seconds for which fetched keys are kept when they cannot be fetched again |
| `issuer_address` | `bearer_issuer` | where this server reaches the issuer, if not where browsers do |
| `signin_client` | none | the client of the issuer by which people sign in |
| `signin_secret_file` | none | the file of its secret; or `PROVSTORE_SIGNIN_SECRET`, in the environment only |
| `signin_scopes` | `openid profile` | what is asked of the issuer |
| `signin_idle` | 3600 | seconds without a request after which a session ends |
| `signin_max` | 36000 | seconds after which a session ends in any case |
| `signin_sessions` | 1000 | sessions open at once (20 for one person) |
| `context` | `path_prefix` | the path of the pages and of the sign-in; `path_prefix` is equal to it or under it |
| `pages` | none | a folder of files delivered under `context` |
| `explainer` | none | the address of the program that explains a record; see *Explanations* |
| `explainer_timeout` | 10 | seconds that it is given to answer |
| `explainer_calls` | 8 | calls of it that may be under way at once (256 at most) |
| `explainer_max_answer` | 16777216 | its largest answer, in bytes |
| `prov_api` | `http://localhost:8080/ems/provapi` | what the identifiers in documents start with; see *Records as PROV documents* |
| `dot` | the one in `PATH` | Graphviz's program, which draws documents: a path or a name; an empty text for no drawings |
| `dot_timeout` | 30 | seconds that a drawing may take |
| `dot_at_once` | the number of processors | drawings made at a time |

In the environment, `PROVSTORE_BEARER_AUDIENCE` and `PROVSTORE_BEARER_CLIENTS` are lists separated by commas (an audience is
often an address, which has a colon).

A named query is run in a transaction that is read only, and rolled back: a query file cannot change the store. A query that
makes temporary tables (PostgreSQL takes that for a write) says so by a line of its own, `-- @temporary-tables`; it is then run
in a transaction that may write, rolled back all the same. A query that writes without that line is refused (501).

The server ends in order at `SIGTERM` or `SIGINT`: it takes no new connection and lets the requests under way end. It logs, on
its standard error, one line a request (the endpoint, the template and identifier, the status, the time), and no value of a record.

## In a container

From the root of the repository:

```bash
docker build -f modules-rust/Dockerfile -t provstore-server .
```

The image holds the program and nothing else. The catalogue is given in a volume, the rest in the environment:

```bash
docker run --rm -v $R:/catalogue:ro -e PROVSTORE_DATABASE='host=db user=me dbname=provenance' \
  -e PROVSTORE_DESCRIPTOR=/catalogue/prov-template-library-plead.catalogue.json \
  provstore-server install /catalogue/prov-template-library-plead.sql
docker run --rm -v $R:/catalogue:ro -e PROVSTORE_DATABASE='host=db user=me dbname=provenance' -e PROVSTORE_ACCESS=open \
  -e PROVSTORE_DESCRIPTOR=/catalogue/prov-template-library-plead.catalogue.json \
  -p 127.0.0.1:7071:7071 provstore-server
```

That image is `provstore-server`, for any catalogue and without PROV documents. The image of a catalogue's own service is built from the
crate that the compiler generated, which is named as a second context of the build (Docker's BuildKit does this):

```bash
docker build -f modules-rust/Dockerfile.catalogue --build-context catalogue=$C --build-arg CRATE=plead_catalogue -t plead-store .
```

It has the program, Graphviz, a font (Liberation, with which Graphviz measures Latin, Greek and Cyrillic text; add others to the
`Dockerfile` for other scripts) and the time zones, some 63 MB in all, and no volume is needed. `--build-arg JOBS=2` limits the cores of the build.
Another version of Graphviz, or another font, draws the same nodes and edges elsewhere by a little.

```bash
docker run --rm -e PROVSTORE_DATABASE='host=db user=me dbname=provenance' plead-store install
docker run --rm -e PROVSTORE_DATABASE='host=db user=me dbname=provenance' -e PROVSTORE_ACCESS=open -e TZ=Europe/London \
  -e PROVSTORE_PROV_API=https://prov.example/api -p 127.0.0.1:7071:7071 plead-store
```

In both images the server listens on every interface of the container; `-p 127.0.0.1:7071:7071` gives it to the host's loopback
address only.

## In a Rust program

The template compiler writes a crate for a catalogue (for *plead*: `modules-template/prov-template-library/target/rust/plead`),
with a bean of inputs and a bean of outputs for each template. With the crate's feature `store`, a bean of inputs is recorded as
it is, and the answer is the template's bean of outputs:

```rust
use plead_catalogue::org::openprovenance::prov::template::library::plead::client::integrator as beans;
use beans::plead_transforming_inputs::PleadTransformingInputs;
use provstore::descriptor::Catalogue;
use provstore::{Store, StoreConfig, Submission};

let config = StoreConfig::new("host=127.0.0.1 user=me dbname=provenance")?;
let catalogue = Catalogue::from_json(plead_catalogue::catalogue::DESCRIPTOR)?;
Store::install(&config, &catalogue, plead_catalogue::catalogue::SQL).await?;   // once
let store = Store::connect(config, catalogue).await?;

let mut inputs = PleadTransformingInputs::new();
inputs.filename = Some("clean.csv".into());
inputs.file = Some(1);
inputs.method = Some(2);
let made = store.record(&inputs, &Submission::by("joe").key("order-17")).await?;
println!("record {}, file {:?}, hash {:?}", made.id, made.outputs.transformed_file, made.hash);
```

A record is also written as a PROV document without any store or server, from its bean (the crate needs `rust_prov_model` only; add
`prov-model` to your dependencies):

```rust
use plead_catalogue::org::openprovenance::prov::template::library::plead::client::common as common;
use common::{plead_transforming_bean::PleadTransformingBean, plead_transforming_document::PleadTransformingDocument};
use prov_model::{jsonld, provn, Context};

let mut bean = PleadTransformingBean::new();
bean.transformed_file = Some(1);
bean.filename = Some("clean.csv".into());
let document = PleadTransformingDocument::from_bean(&Context::new("https://prov.example/api"), &bean)?;
println!("{}", jsonld::write(&document));
println!("{}", provn::write(&document)?);
```

`prov_model::merge` puts several documents together, as the server does for a list.

The interfaces that a catalogue's configuration declares (`interfaces`) are traits of the crate, in the module of their package, and its beans
implement them: a function that takes a `&mut dyn` of the trait works on the beans of several templates. A getter gives an `Option`, and
a setter takes one: `None` removes the value. An interface that exists only in Java has no trait.

`store.begin()` opens a transaction for several records; `store.get`, `recent`, `search`, `mentioning`, `verify`, `query`,
`backward`, `forward` and `slice` are the questions of the server; `provstore::blocking::Store` is the same without `async`.
`cargo doc --no-deps --open` has the rest.

## Calls of your own

An application that keeps data of its own beside the records, in the same database, can answer HTTP calls for it from the same server, with
the same sign-in. It implements the trait `Extension` of `provstore-server`, and its program hands it over:

```rust
fn main() -> std::process::ExitCode {
    let linked = Linked { descriptor: catalogue::DESCRIPTOR, sql: catalogue::SQL, documents: Arc::new(CatalogueDocuments) };
    provstore_server::run_with(Some(linked), vec![Arc::new(Letters)])
}
```

[`provstore-server/examples/letters.rs`](provstore-server/examples/letters.rs) is a whole one: letters scanned, in a table of the
application's (`cargo run --example letters configuration.json`). `Linked` is what the generated program of a catalogue gives to `run`.

- **Address.** `segment` is the first segment under `path_prefix`; all that follows it is the extension's, for every method. A segment that the server
  has, or another extension, refuses the start.
- **Who asks** is known before the call: `caller.principal`, whether it is among `readers`, and whether nobody is asked at all (`open`). With
  `access` at `proxy`, a request without the header comes as `nil`: refuse `nil` if a person is needed.
- **Database.** `call.database.connection()` is one of a few connections that are the extension's only (`limits`: 2 by default). Name the schema in
  the SQL. PostgreSQL has to allow them beside the store's (`connections`). A connection that is dropped in a transaction, in a statement, or after a
  statement such as `SET`, is closed. Errors are PostgreSQL's (`provstore::postgres`); as a `provstore::Error` they print with their words.
- **Tables** are the application's to create; `check` can refuse the start when they are not there. `install` does not look at extensions.
- **Limits.** `body` is the largest body, `max_body` by default; it can be larger, and who asks is then known before such a body is read. It is held in memory. `time`
  (60 seconds) is for the whole call, beyond which the answer is 504, and for each statement. Code that computes for long without an `await` is not interrupted.
- **Answers** are of any status, type and bytes. The server adds `nosniff` and a `Content-Security-Policy` without scripts, and what `marks` gives, on its own refusals there too. It does **not** add
  `Access-Control-Allow-Origin`, unlike at its own addresses: give it, if pages of other sites may read the answer. A call that panics is answered 500.
- **Log.** One line for each request: the segment, then what the answer says for it (`said`). Put nothing in it that a person sent.
- **Description.** `description` adds paths and schemas to `/openapi.json`.

A request whose body is refused before it is read (413, 411, or without a sign-in) is answered at once, at every address of the server. What the client still sends is then read and thrown
away, for 30 seconds and 256 MiB at most, so that the answer reaches a client that is still sending; beyond that the connection is closed, and the
client may see it broken instead of the answer.

## Tests

```bash
cargo test --workspace                 # needs PostgreSQL (initdb, pg_ctl, psql: PROVSTORE_PG_BIN, or the PATH)
(cd catalogue-tests && cargo test)     # needs the Maven build of prov-template-library
mvn test -pl modules-core/prov-model,modules-template/prov-template-compiler,modules-template/prov-template-library,modules-services2/service-templates-core,modules-rust
```

In the Maven build, this module is under the profile `rust`, which is on when `~/.cargo/bin/cargo` exists: the ordinary build then runs all these tests. With a cargo elsewhere on the
`PATH`, ask for it (`-Prust`); to leave the module out, `-P '!rust'`; `-DskipTests` skips its tests with the others. Without cargo the build is as if the module were not there.

The tests make a PostgreSQL cluster of their own and remove it; none touches another database. Those that compare with the Java
store, or with the Java service over HTTP, need the Maven build of `service-templates-core` and a `java`; those of drawings need Graphviz. A test that lacks what it needs says so and passes: the
last command, from the root of the repository, is the one that runs them all.

The page `forms.html`, delivered by the server to a person who signs in, is checked in a headless browser by a program that is run by hand: `catalogue-tests/browser/signin.mjs`, which says what it needs.
