# The archetype of the Rust store, and the explanation service: design

2026-12-28. Ticket T91. Two programs that were written in another repository, for one catalogue, become ProvToolbox's, for any catalogue:

- **`modules-explanations/explanation-service`**: from a record of a store to the sentences that explain it, behind an address. The Rust
  store has no sentence generator, and asks it ([modules-rust](../../modules-rust/README.md), *Explanations*).
- **`modules-tools/prov-store-rust-archetype`**: a project that runs a Rust store for a template library, in containers. It is for the Rust
  store what `prov-template-archetype` is for the Java service.

## 1. Decisions

| | | |
|---|---|---|
| D1 | The service is of no catalogue. The catalogue's jars are added to its class path when it starts, and settings name the package and the plans | It depended on one catalogue's jars, and an image was built for each catalogue. Now one image serves all of them |
| D2 | The check at the start uses a document and a plan of ProvToolbox (`provbasic`); a deployment can add a record of its own (`EXPLAINER_KNOWN`) | A lexicon that cannot be read gives empty sentences without an error, so there must be a check, and it cannot need a catalogue |
| D3 | Plans by the template's name, or plans that are named: the two strategies of the Java service | *plead* has one plan for all its templates |
| D4 | Variables of every type of the compiler, not integers and texts alone | *plead* has a `Double`, *datatypes* a `Boolean` |
| D5 | The digest of the lexicon is that of the database, not of its archive | Each machine makes its own archive of it (`nlg-wrapper/pom.xml`), so an archive's digest holds on one machine only |
| D6 | The archetype's store explains nothing unless libraries of plans are named | A project without plans had an explainer that could not start |
| D7 | No default for the image of the Java service (profiles `viewer`, `compare`) | It is the deployment's own |
| D8 | The two are modules of the normal build. No Docker image is built by Maven | They compile and are tested without Docker, Rust or a database |

## 2. What the service keeps to

It calls nobody and keeps nothing. It is given records, not a way to read them. It says which variable is wrong, never its value. It has
the libraries named in its `pom.xml` and no other (`LibrariesTest`): the generator would bring about 130. It opens a copy of the lexicon of
its own, read-only.

## 3. What was not brought

- The comparison with the 200 or so expected sentences of the other catalogue: its plans and its documents stay with it.
- The scripts around the archetype that belong to that repository: its images, its comparisons of the two stores, its measurements.

## 4. For a repository that has its own copies

1. Compile and install ProvToolbox. Remove the copy of the service and of the archetype.
2. `make explainer.image` for the image, in place of the repository's own `image.sh`.
3. Generate the project from `org.openprovenance.prov:prov-store-rust-archetype`. Compared with the copy: `cataloguePackage` is new, and
   replaces `pagesLogger`; `explanationLibraries` and `explanationPlans` are new; `databaseName` and `serviceContext` have other defaults, so
   a store that exists must name its own.
4. `EXPLAINER_JARS`: the jar of the plans, and what the catalogue's Java needs. `EXPLAINER_KNOWN`: the record and the sentence that the
   service had in its code.
5. The page is `forms.html`, not `form2.html`: links to it change.
6. `STORE_JAVA_IMAGE` is to be named, for the profiles `viewer` and `compare`.
