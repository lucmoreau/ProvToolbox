# A Rust provenance store

This project was generated from the archetype `org.openprovenance.prov:prov-store-rust-archetype`. It runs the Rust
provenance store of ProvToolbox for the catalogue of one template library, with its database, in containers: a server
built for that catalogue, which answers a record as CSV, as a PROV document (PROV-N, PROV-JSONLD) and as a drawing (SVG); a
service that explains records; and ProvToolbox's page `forms.html`. `store.mk` has the values it was generated with.

Nothing here is run by a Maven build. Every step is a `make` target, called by hand.

## From nothing to a store that answers

```bash
make image PROVTOOLBOX_SRC=/path/to/ProvToolbox CATALOGUE_CRATE=/path/to/crate      # the server's image
make catalogue STORE_READINGS=/path/to/readings STORE_EXTRA_SQL=/path/to/more.sql
make pages PROVTOOLBOX_SRC=/path/to/ProvToolbox      # forms.html and what it loads
make explainer.image PROVTOOLBOX_SRC=/path/to/ProvToolbox      # the explanation service's image, if the store explains records
make env                                             # docker.conf/.env, passwords drawn at random
```

**People sign in to a new store**, so it does not start until `docker.conf/.env` names the issuer (Keycloak, for example) and
its client: see *Security*. For a store of tests on your own machine, `make env STORE_ACCESS=open` instead: nobody is asked who
they are. Then:

```bash
make docker.up                                       # the database, the installation, the server with its page, the explainer
make test.store
```

| Step | What it does |
|---|---|
| `make image` | builds ProvToolbox's own `modules-rust/Dockerfile.catalogue`: the server of one catalogue, from the crate that the template compiler wrote for it (its settings `rust_dir`, `rust_crate` and `rust_store_server`), with Graphviz for the drawings. An image that exists can be named instead: `STORE_IMAGE=…` |
| `make catalogue` | takes the catalogue's SQL and its descriptor out of the template library's jar, and copies the deployment's further SQL and its readings, into `docker.conf/catalogue` and `docker.conf/readings`. A container reads nothing outside this folder |
| `make pages` | the page `forms.html` as ProvToolbox's own archetype makes it, and the files it loads. It needs the JavaScript of the catalogue in the template library's jar (the compiler's setting `javascript_dir`) |
| `make install` | the database and the installation without the server. Run again, it changes no data |
| `make docker.up` | the whole stack. `PROFILES=viewer`, `PROFILES=compare` or both add the Java service (below) |
| `make docker.down` | removes the containers. The data stays (`STORE_DATA_DIR`, by default `docker.conf/deploy`) |
| `make docker.destroy` | removes the containers and the data |

## What runs

| Service | |
|---|---|
| `store-db` | PostgreSQL 16, not published. Three roles: `store_owner` installs, `store_server` records and reads, can change no definition and delete nothing, but may make temporary tables (`make test.roles`), `store_reader` only reads |
| `store-install` | runs once and ends: the store's own install of the catalogue |
| `store-sql` | runs once and ends: `docker.conf/catalogue/extra/*.sql` in the order of their names, then the roles' rights |
| `store` | the Rust server, on `127.0.0.1:$STORE_PORT`, read-only file system, no capability, not root. It signs people in, checks the tokens of programs, and delivers the page `<context>/forms.html` itself: nothing stands in front of it. `PAGES=no` leaves the page out |
| `explainer` | explains a record in sentences: the Java libraries of ProvToolbox behind one address, without a database, on a network that only the store is on. The store asks it, and answers `…/explanation/template/<template>/<id>`; if it does not answer, the store works and that address answers 503. `EXPLAINER_IMAGE` names its image; `EXPLAINER=no`, or a project generated without libraries of plans, leaves it out, and the address answers 501 |
| `store-viewer` | profile `viewer`: the Java service of the same catalogue on the same database, on `127.0.0.1:$STORE_VIEWER_PORT`, for comparisons, and for the pages that the Rust store does not serve |
| `store-java`, `store-java-db` | profile `compare`: the Java service on a database of its own, on `127.0.0.1:$STORE_JAVA_PORT` |

The order of the installation is the order in which the Java service installs when it starts: the catalogue, then the
library's further SQL, then the deployment's.

## The addresses

The Rust server answers under the paths of the Java service, its context and `/provapi`, so that a client has the same
address for both: `http://127.0.0.1:$STORE_PORT<context>/provapi/statements`, `…/provapi/query/<reading>/post`,
`…/provapi/health` (and `/health`, at the root, for what watches the server). `STORE_PATH_PREFIX` in `docker.conf/.env`
names another prefix; empty, the server's paths are at its root.

The identifiers in a PROV document start with `STORE_PROV_HOST` and `/provapi`: by default the store's address as browsers
show it (`STORE_PUBLIC_URL`) and the context, so that a node of a drawing opens in a browser.

**Swagger.** The server describes its own addresses, at `<context>/provapi/openapi.json`, and the page's API tab shows them.
`make test.store` asks every one of them.

## The page

`<STORE_PUBLIC_URL><context>/forms.html` (by default `http://localhost:$STORE_PORT<context>/forms.html`) is ProvToolbox's own page, unchanged but for what the Rust store does not
serve, which is disabled and says so:

| | |
|---|---|
| works | the Composer (submission in JSON, documents, drawing, explanation), Documentation, CSV Logger, Browser, Querier, API |
| disabled | the tabs Navigator, Slicer, Activity and Instantiater; in the Composer, submission in CSV and answers in CSV |

`make pages` stops if the page or the catalogue's JavaScript asks for something that it does not know, rather than make a page
that fails in the browser. The page loads two libraries (DataTables, sha3) from public addresses, as with the Java service: the
Browser tab needs the network.

The page says who is signed in, and signs them out. With `STORE_ACCESS=token` there is no page: a browser cannot open one with
a bearer token.

## Security

`STORE_ACCESS`, in `docker.conf/.env`, says how the server knows who asks:

| | Who asks | Needs |
|---|---|---|
| `signin`, **the default** | a person who signed in with a browser; or a program with a bearer token | the issuer, the client by which people sign in, the clients let in, the role |
| `token` | a program with a bearer token, and nobody else | the issuer, the clients let in, the role |
| `open` | nobody is asked: every request is by the principal `nil`. For tests and comparisons | |

A store that lacks what its choice needs is not started, and says what is missing; nor is one that is `open` with an issuer
named. So no store is open because something was forgotten. In every case the port is published on the host's loopback address
only. Do not publish an open store further: whoever reaches the port can record and read.

**People sign in** at the issuer. The server sends a browser without a session there, takes it back to the page asked for, keeps
the person's tokens in its memory, and gives the browser a cookie. At each request the person's token passes the checks below,
so the principal of a record is the person (`preferred_username`). In Keycloak, the client needs:

- "Standard flow" on, and the other flows off; a secret (`PROVSTORE_SIGNIN_SECRET`), or a public client;
- the valid redirect URI `<STORE_PUBLIC_URL><context>/callback`, and the valid post logout redirect URI
  `<STORE_PUBLIC_URL><context>/signout`;
- a mapper "Audience", if `PROVSTORE_BEARER_AUDIENCE` is named, that adds it to the access token;

and its people the role `PROVSTORE_BEARER_ROLE`. Then, in `docker.conf/.env` (`env.example` says what each setting is):

```bash
PROVSTORE_BEARER_ISSUER=https://login.example.org/realms/main
PROVSTORE_BEARER_CLIENTS=store-web,store-recorder
PROVSTORE_BEARER_ROLE=provwriter
PROVSTORE_SIGNIN_CLIENT=store-web
PROVSTORE_SIGNIN_SECRET=…
STORE_PUBLIC_URL=https://store.example.org
```

- `STORE_PUBLIC_URL` is what browsers show, port included: a request of a session that writes and comes from another address is
  refused (403).
- Sessions are in the server's memory: after a restart, people go through the issuer again.
- If the container does not reach the issuer where browsers do, `PROVSTORE_ISSUER_ADDRESS` says where it does.

**A program sends a bearer token**, with `signin` or `token`. The server checks the token's
signature by a key of its issuer, its expiry, its issuer, the client it was issued to, a role, and, if one is named, its
audience. `/health` alone is answered without a token. With one:

```bash
STORE_BEARER=<an access token> make test.store
```

- The server asks the issuer for its keys when the first token comes. If the issuer has never answered, a request with a
  token is answered 503; if it stops answering, the keys fetched are kept for `PROVSTORE_BEARER_KEYS_MAX_AGE` seconds.
- An issuer over HTTPS whose certificate is of a public authority needs nothing more. If it is of a private one (an
  organisation's own), name the file of that authority's certificate in `STORE_ISSUER_CA`: it is mounted into the
  container and trusted beside the public ones, only for what is asked of the issuer. It is the authority's certificate, not the
  issuer's own, and the issuer's must be for the host that is asked. The server reads the file when it starts: after a
  change of it, `make docker.down` and `make docker.up`. With a file that is missing the container is not made; with
  one that holds no certificate, or that the server's user cannot read, the server does not start. With the wrong
  authority it starts, answers 503 to every token, and says why in its log.
- The server speaks HTTP: a token or a cookie travels in clear between the client and the port. The port stays on the loopback
  address; what carries it further must encrypt it.
- A program that reads what others recorded needs its principal in `STORE_READERS`.

The profiles `viewer` and `compare` run the Java service without security (`TPL_SECURITY_MODE=none`), for local use.
They are refused unless `STORE_ACCESS` is `open`: they would be a way in without a login.

## The explanations

The container `explainer` runs ProvToolbox's explanation service, whose image is of no catalogue. `make catalogue` puts into
`docker.conf/explainer` what makes it this catalogue's: the template library's jar, and the jars named by `EXPLAINER_JARS` (the plans, if
they are in a jar of their own; what the catalogue's Java needs). `store.mk` names the libraries of plans and, unless each template has a
plan of its name, the plans. `EXPLAINER_KNOWN` names a file with a record and the sentences it must give: the service then checks them when
it starts. After a change, `make catalogue` and `make docker.up`; the reason why it does not start is in `make docker.logs`.

## The viewer's image

`store-viewer` and `store-java` run the image named by `STORE_JAVA_IMAGE`, which has no default: `make docker.up` with one of these
profiles asks for it. It is an image of the service that ProvToolbox's `prov-template-archetype` generates, with its
configuration inside, whose `jdbc.url` names the host `store-db` and this store's database. The Java
service installs the catalogue's SQL each time it starts. So on the store's database (`store-viewer`) its image must
hold **the same catalogue, compiled by the same ProvToolbox**, as what `make catalogue` took: otherwise it would
replace the catalogue's functions by its own, and the Rust server would then refuse to start on a database that is no
longer its catalogue's.

## More than one stack

`STORE_PROJECT` names the compose project and `STORE_PORT` its port: two stacks of this folder need two of each, and
two data directories (`STORE_DATA_DIR` in the environment).
