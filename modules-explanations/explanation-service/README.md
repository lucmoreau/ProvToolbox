# The explanation service

From a record of a provenance store to the sentences that explain it. A store that has no sentence generator of its own, such as the
Rust store ([modules-rust](../../modules-rust/README.md), *Explanations*), posts a record to this service, and passes the answer on.
The generator is ProvToolbox's (`prov-explanations`), the one that the Java service of templates calls in its own process.

It has no database, no login and no address of anyone: it answers, and keeps nothing between two requests. Only the store is to reach it.

## A catalogue

The service is of no catalogue. It is given one when it starts, as jars on its class path and four settings:

| Setting (environment) | |
|---|---|
| `EXPLAINER_CATALOGUE` | the package of the catalogue's generated `CatalogueDispatcher`, as the Java service's `catalogue.package` |
| `EXPLAINER_DESCRIPTOR` | the catalogue's descriptor, `….catalogue.json`: the very file that the store was given |
| `EXPLAINER_LIBRARIES` | the libraries of plans, files of the class path, separated by `,` |
| `EXPLAINER_PLANS` | the plans that explain every record, by name, separated by `,`. Not set: a record is explained by the plan that has the short name of its template, with `-` for `_` (the Java service's strategy `template-based`) |
| `EXPLAINER_KNOWN` | optional: a file with a record and its sentences, checked at the start (below) |
| `EXPLAINER_LEXICON` | the folder of the lexicon, a copy of this service's own (below) |
| `PROV_HOST`, `PROV_API` | what the identifiers and the links of the records' documents start with, as the store's |
| `EXPLAINER_LISTEN` | `127.0.0.1:7094` |
| `EXPLAINER_CALLS` | how many explanations at once (8): one more is answered 503 |
| `EXPLAINER_MAX_BODY` | the longest request, in bytes (16777216) |

At the start the service checks that the builders of the catalogue are those of the descriptor, template by template and variable by
variable, that the libraries of plans are there, and that a small document gives the sentence it should. If not, it says why and ends.
`EXPLAINER_KNOWN` adds a check with the catalogue's own plans. The sentences are compared word for word, and the generator writes some
lists in either order: choose a record without one.

```json
{"template": "….PleadFiltering",
 "records": [{"template": "….PleadFiltering", "id": 1, "values": {"filename": "filtered.csv", …}}],
 "sentences": {"plead-filtering": "Engineer (69) filtered …"}}
```

## The addresses

| | |
|---|---|
| `POST /explain` | `{"descriptor": "sha256:…", "template": "…", "id": 1, "records": [{"template", "id", "values": {…}}, …]}`: the request of the Rust store. A composite has several records; no record gives an empty text. Answered as `application/json` (by plan, its sentences), `text/html` or `text/plain`, by `Accept` |
| `GET /health` | 200 when the service is ready: `{"status": "ok", "descriptor": "sha256:…", "commit": "…"}` |

400: not a request. 406: another type. 409: the store is of another catalogue, or of another version of it. 413: too long. 422: a record
that this catalogue cannot read; the message names the template and the variable, never the value. 503: too many at once.

## The lexicon

English word forms come from `lexAccess2013`, a HSQLDB database in files. A process that opens it for writing locks it, and what goes
wrong is silent: the generator then writes empty sentences. So the service opens a copy of its own, marked read-only, and refuses any
other. `ownCopy.sh ../nlg-wrapper/dictionary <folder>` makes one (411 MB) from the archive that the build of `nlg-wrapper` fetches, and
checks its digest.

## To run it

For the catalogue *plead* of `prov-template-library`, after `mvn install` in ProvToolbox:

```bash
./image.sh -          # target/image: lib/, lexicon/ and nothing else
EXPLAINER_CATALOGUE=org.openprovenance.prov.template.library.plead EXPLAINER_DESCRIPTOR=/path/to/plead.catalogue.json \
EXPLAINER_LIBRARIES=xplain/plead/template-library.json EXPLAINER_PLANS=plead-generic-responsibility \
EXPLAINER_LEXICON=target/image/lexicon PROV_HOST=http://localhost:7071 PROV_API=http://localhost:7071/provapi \
java -cp 'target/image/lib/*:/path/to/prov-template-library.jar' org.openprovenance.prov.explanation.service.Service
```

`./image.sh explanation-service` makes a Docker image. Mount the catalogue's jars at `/app/catalogue`: its template library, its plans
if they are in another jar, and what these need that is not a library of the service. The archetype
[prov-store-rust-archetype](../../modules-tools/prov-store-rust-archetype) does it, beside a Rust store.

`tools/as_store.py` asks the service as a store does; `tools/compare.py` compares its answers with a Java store's, on the same records.
