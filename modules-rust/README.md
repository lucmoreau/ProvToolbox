# The provenance store in Rust

A store for the records of provenance templates, on PostgreSQL, that works on the same database as the Java service
(`modules-services2`): the same tables, the same hashes, the same answers for the endpoints the two share. The design, with what
was compared and what was not, is in [`docs/design/RUST-PROVENANCE-STORE-DESIGN.md`](../docs/design/RUST-PROVENANCE-STORE-DESIGN.md);
the stages in which it was built, in [`RUST-PROVENANCE-STORE-BOARD.md`](../docs/design/RUST-PROVENANCE-STORE-BOARD.md).

| Crate | |
|---|---|
| `provstore-api` | the catalogue descriptor, and the trait `TemplateInput` that the beans of a compiled catalogue implement |
| `provstore` | the store: recording, reading, named queries, traversals; asynchronous (`tokio`), and `provstore::blocking` |
| `provstore-server` | the store over HTTP |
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
  "listen": "127.0.0.1:7071"
}
```

(Write the directory in full in place of `$R`: the file is not a shell's.) Install the catalogue, once; it is all installed or
nothing is, and installing again changes no data:

```bash
target/release/provstore-server install $R/prov-template-library-plead.sql server.json
```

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
curl http://127.0.0.1:7071/mentioning/file/1                    # the records that mention file 1
curl -X POST http://127.0.0.1:7071/templates/records -d '{"base_relation": "file", "limit": 10}'   # a search, as CSV
```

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

The server has no login of its own. By default it listens on the loopback address only, and every request is by the principal
`nil`. A principal reads the records it made and those granted to it (`access_control`); those named in `readers` read every
record. The principal is told to the server in one of two ways, never both.

**By a bearer token, which the server checks itself.** Name the issuer of the tokens (`bearer_issuer`), or their keys
(`bearer_keys`), or both: every request then carries `Authorization: Bearer <token>`, a signed JWT, and the principal is a
claim of the token (`preferred_username`, as for the Java service, unless `bearer_principal_claim` names another). Nothing
needs to stand in front of the server for this.

```json
{ "bearer_issuer": "https://login.example.org/realms/main", "bearer_audience": ["store"], "bearer_role": "recorder" }
```

- *The keys.* With `bearer_issuer` alone, those the issuer publishes: the server asks
  `<issuer>/.well-known/openid-configuration` for its `jwks_uri`. With `bearer_keys`, a file (a JWKS, or one JWK), read when
  the server starts, or the address of a JWKS. Keys that are fetched are fetched again after `bearer_keys_refresh` seconds,
  and when a token names a key that the server does not have, at most once a minute. If the issuer does not answer, the keys
  fetched before are kept for `bearer_keys_max_age` seconds, a day by default; after that, or if none was ever fetched, a
  request with a token is answered 503 until the issuer answers.
- *A private certificate authority.* Keys are fetched over HTTPS from an issuer whose certificate is of a public authority. If
  it is of an authority of your own, name in `bearer_ca` the file of that authority's certificate, in PEM (several one after
  the other, if there are several). They are trusted for the fetch beside the public ones. The file is read when the server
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

The server speaks HTTP, not HTTPS: a token travels in clear unless what carries the connection encrypts it.

**By a header that a proxy sets.** Behind a proxy that authenticates, name in `principal_header` the header in which the proxy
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
  `{"error": "not acceptable", "message": …}`. Anything else (another status, a redirection, no answer in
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
| `descriptor` | (required) | the file `x.catalogue.json` |
| `listen` | `127.0.0.1:7071` | |
| `connections` | 8 | connections to PostgreSQL |
| `queries` | none | directories of named queries |
| `readers` | none | principals who read every record |
| `principal_header` | none | see *Who asks* |
| `max_body` | 16777216 | the largest body of a request, in bytes |
| `public_url` | empty | what the `Location` of an answer starts with |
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
| `explainer` | none | the address of the program that explains a record; see *Explanations* |
| `explainer_timeout` | 10 | seconds that it is given to answer |
| `explainer_calls` | 8 | calls of it that may be under way at once (256 at most) |
| `explainer_max_answer` | 16777216 | its largest answer, in bytes |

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
docker run --rm -v $R:/catalogue:ro -e PROVSTORE_DATABASE='host=db user=me dbname=provenance' \
  -e PROVSTORE_DESCRIPTOR=/catalogue/prov-template-library-plead.catalogue.json \
  -p 127.0.0.1:7071:7071 provstore-server
```

In the image the server listens on every interface of the container; `-p 127.0.0.1:7071:7071` gives it to the host's loopback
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

`store.begin()` opens a transaction for several records; `store.get`, `recent`, `search`, `mentioning`, `verify`, `query`,
`backward`, `forward` and `slice` are the questions of the server; `provstore::blocking::Store` is the same without `async`.
`cargo doc --no-deps --open` has the rest.

## Tests

```bash
cargo test --workspace                 # needs PostgreSQL (initdb, pg_ctl, psql: PROVSTORE_PG_BIN, or the PATH)
(cd catalogue-tests && cargo test)     # needs the Maven build of prov-template-library
mvn test -Prust -pl modules-template/prov-template-compiler,modules-template/prov-template-library,modules-services2/service-templates-core,modules-rust
```

The tests make a PostgreSQL cluster of their own and remove it; none touches another database. Those that compare with the Java
store need the Maven build of `service-templates-core` and a `java`. A test that lacks what it needs says so and passes: the
last command, from the root of the repository, is the one that runs them all.
