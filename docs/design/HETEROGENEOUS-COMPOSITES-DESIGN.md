# Heterogeneous composite templates: design

Status: **proposed 2027-01-01 (T95). Nothing is built.** The questions for Luc are numbered H1 to H12 in §12, each with a
recommendation; the design below is written as if every recommendation were accepted.
**Ruled by Luc on 2027-01-02** (§12.1): H1 to H10 and H12. **Open**: H11 and H13.
Revised 2027-01-02, on Luc's word: **a marker is a negative number** (§2, R2), a convention that nothing decides by: whether a
value is a marker is said by the declaration, never by its sign (§9, H13). A member is **a list of two names**, not a name with a dot (§3, H2).
Companion: [HETEROGENEOUS-COMPOSITES-BOARD.md](HETEROGENEOUS-COMPOSITES-BOARD.md), the stages, their tests and the branch rule.
Grounded in `development2_0` at e49a9ce87. §11 says what was read, what was run and what was not.

Abbreviated paths:
`compiler/` is `modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/`;
`service/` is `modules-services2/service-templates-core/src/main/java/org/openprovenance/prov/service/core/`.

## 1. Goal and scope

Today a composite template is a list of records of **one** simple template, some of whose output variables are shared: the
elements that carry the same marker for a shared variable get the same new identifier.

This design lets a composite hold records of **several** simple templates. Its declaration says:

1. which simple templates its elements may be instances of (its **element types**);
2. which output variables, of which element types, are shared with each other (its **shared variables**).

At run time, markers still decide which elements share: the declaration says what *may* be shared, the submission says what *is*.

**In scope**

- The declaration, its checks, and the template that results from it (§3, §4, §5).
- The compilation: SQL, catalogue descriptor, beans and clients in the four target languages, JSON schema, documentation (§6, §7).
- What the two stores (the Java service, the Rust store) must do to record and read such a composite (§8).
- An extension, separated from the rest: an output of one element that is the *input* of another (§9, H5).

**Out of scope**

- Composites of composites.
- Subtypes and flows (T36, T41) as element types. The composite record of a flow (T36 design §14.12) stays as it is: one type.
- How many elements of each type a composite must have (H6).
- `log2prov` for composites: it cannot read today's (T26).

## 2. Today's composite, as the compiler makes it

What follows is read from the code and from the SQL generated for `plead_transforming_composite`.

**Declaration** (`tp_plead.json`; class `configuration/CompositeTemplateCompilerConfig`):

```json
{ "@type": "composite",
  "name": "plead_transforming_composite",
  "fullyQualifiedName": "org.openprovenance.prov.template.library.plead.PleadTransformingComposite",
  "package": "org.openprovenance.prov.template.library.plead",
  "consistsOf": "org.openprovenance.prov.template.library.plead.PleadTransforming",
  "sharing": ["transformed_file", "transforming"] }
```

**Static sharing.** `sharing` names output variables of the one element template. In the bean of inputs of an element, a shared
variable becomes an input: the compiler writes a *variant* of the template's bean of inputs, `Plead_transformingInputs_1`
(`CompilerBeanGenerator.newVariant`; one variant per template and per set of shared variables).

**Dynamic sharing.** The value an element gives to a shared variable is a **marker**: an integer that is compared and never
stored. In `insert_<composite>_array`, for each shared variable, each distinct marker gets one new identifier from the sequence of
the variable's table (`nextval('file_id_seq')`), and every element with that marker is inserted with that identifier. (The
generated SQL calls a marker a token: `_token`, `_<variable>_tokens`. These names are kept.)

**A marker is a negative number**: −1, −2, … An identifier comes from a sequence and is positive, so a reader is not misled: a negative value is
never a node that exists. It is a convention for the reader: nothing in this design tells a marker from an identifier by its
sign; the declaration says which variables hold markers. The convention is in the code in three
places: the JSON schema of a shared variable has `"maximum": -1` and the words "convention: negative integer"
(`CompilerJsonSchema`); `distinctX(v)` gives the elements `v`, `v-1`, `v-2`, … (`CompilerBeanGenerator`), where `shareAllX(v)`
gives them all `v`; and the generated `IdentifierRegistry`, made with `negative`, counts down from −2000. Nothing but the schema
checks it today.

**Stored as**: one row per element in the element template's own table (an element is a record of its template, with its own
hash, its own row of `record_index`, its own relations); one row in `<composite>` (`bean`, `count`, `type`); one row per element
in `<composite>_linker` (`composite`, `simple`).

**What assumes one type**: the field `consistsOf` and the constant `consistsOf` of the generated beans; `List<…Inputs_1> __elements`;
the SQL parameter `_records <t>_type[]`; the linker, whose column `simple` is an identifier in *the* element table; the column
`type` of the composite; the descriptor's `consists_of`; the JSON schema of `__elements`; the CSV reading of a composite without a
count ("the records that follow with one template", `service/dispatch/EnactCsvRecords`).

## 3. The declaration

The `composite` entry is extended, not replaced (H1). `consistsOf` may be a list, and `sharing` may be an object:

```json
{ "@type": "composite",
  "name": "plead_fit_and_score",
  "fullyQualifiedName": "org.openprovenance.prov.template.library.plead.PleadFitAndScore",
  "package": "org.openprovenance.prov.template.library.plead",
  "consistsOf": [ "org.openprovenance.prov.template.library.plead.PleadTraining",
                  "org.openprovenance.prov.template.library.plead.PleadValidating" ],
  "sharing": { "fit_and_score": [ ["plead_training", "training"], ["plead_validating", "validating"] ] } }
```

- **`consistsOf`**, a list: the element types, by fully qualified name, as today. An element of the composite is a record of one
  of them. Any number of elements of each type, in any order, at least one element in all.
- **`sharing`**, an object: each key is a **shared variable** of the composite, a name of the composite's own. Its value lists
  the **members**, each a list of two: `["<template name>", "<variable>"]`, where the template name is the `name` of an element
  type (H2, ruled by Luc on 2027-01-02: two names, not one name with a dot to take apart). A template may
  have several of its variables in one shared variable, and a shared variable may have a single member.
- The two forms are not mixed: a string goes with a list of names (today's form), a list goes with an object.

Today's form is the particular case of one type, where each shared variable has one member of the same name:

```
"consistsOf": "…PleadTransforming",                 "consistsOf": ["…PleadTransforming"],
"sharing": ["transformed_file", "transforming"]  ≡  "sharing": { "transformed_file": [["plead_transforming", "transformed_file"]],
                                                                 "transforming":     [["plead_transforming", "transforming"]] }
```

A composite in today's form is compiled as today, and what is generated for it does not change (H3). The right-hand form is
accepted, goes through the new path, and is the first test of it: it must store what the left-hand form stores.

### 3.1 What the compiler checks

Each check has a message that names the composite, the shared variable and the member. The compiler stops at the first catalogue
that fails one.

| | Check | Why |
|---|---|---|
| C1 | Each element type is a simple template of the catalogue, named once. | An element is stored in its template's table. |
| C2 | Each member is a list of two names: an element type of this composite, and a variable of it. | |
| C3 | Each member is an output (`@output: true`), an identifier (`@id`) with a table (`@sql.table`). | Only what the store allocates can be allocated once for several elements. |
| C4 | The members of one shared variable have the same `@sql.table`, the same `@type`, and the same prefix in `@id`, bound to the same namespace in the `context` of their bindings. | One identifier, one sequence, and one qualified name: otherwise the elements name two different nodes. |
| C5 | The members of one shared variable are nodes of the same kind in their templates: all entities, all activities or all agents. | A node that is an entity in one element and an activity in another is not a valid document. |
| C6 | A variable is a member of at most one shared variable. | Two shared variables would each allocate it. |
| C7 | No member is `@transient` (T31). | As `PrivacyPolicy.checkComposite` today: the elements are tied together by its value. |
| C8 | Output variables with the same name in two element types have the same SQL type. | They are answered in one column (§6.2). |
| C9 | No element type has a `@unique` variable (H8). | The insert for a composite has no path for a value registered again. |
| C10 | The name of a shared variable is an identifier, is not that of another shared variable, and is not `ID`, `parent`, `count`, `type` or `bean`. | It names methods and columns. |

The compiler also **warns** (H7) when the members of a shared variable give their node, in their templates, an attribute that PROV
allows once: `tmpl:startTime`, `tmpl:endTime`, `prov:value`. The merged node then takes a value from each element (§5, example 1).

## 4. What a composite means

**R1.** A record of the composite is an ordered list of elements. Each element is a record of one element type, and is stored as
a record of that template: same table, same hash, same row of `record_index`, same relations, as if it had been submitted alone.

**R2.** In an element, a member variable is not an output but an input: it carries a **marker**, a negative integer (§2). A
member without a marker is refused, as today; so is a member whose value is zero or positive (H11).

**R3.** For each shared variable, the store allocates one new identifier per distinct marker, in the table of the shared variable.
Every member variable that holds that marker, in any element of any type, is stored with that identifier.

**R4.** Markers are compared within one shared variable and one submission. The same marker in two shared variables, or in two
submissions, ties nothing. A marker is never stored and never answered: what is stored and answered is positive.

**R5.** An output variable that is no member is allocated for its element alone, as today.

**R6.** The answer has the composite's identifier, and the elements in the order they were sent, each with its own template, its
identifier and its outputs, members included, now with their identifiers.

**R7.** All of it is one transaction: every element, the composite and its links, or nothing.

So the declaration bounds what a submission can tie together (R3 applies to members only), and the markers choose, per
submission, what is tied (R3, R4). An element type without any member is allowed: its elements are recorded with the others, in
the same transaction and under the composite's hash, and share nothing.

### 4.1 The template of a composite

The **template of a composite** is the document obtained from one copy of the template of each element type, in which:

- each member variable is replaced by its shared variable;
- every other variable `v` of the type `t` is renamed `t.v`, so that the variables of two types stay apart.

It is what the documentation shows for the composite (§7.5), and what checks C4 and C5 and the warning are computed on. It is a
picture of the declaration, not of every record: a record may have several elements of a type, or none, and its markers may keep
apart what the picture shows joined. The document of a *record* is the merge of the documents of its elements (§8.3).

## 5. Examples

The three examples use the templates of the `plead` catalogue of `prov-template-library` as they are. The figures are drawn by
`provconvert` from the PROV-N files of [heterogeneous-composites/](heterogeneous-composites/) (`render.sh`). Attributes other
than types are left out of the figures of templates.

### Example 1. One activity that trains and validates

A single run fits a pipeline on a training set and scores it on a testing set. `plead_training` and `plead_validating` each
describe half of it, each with an activity of its own:

| `plead_training` | `plead_validating` |
|---|---|
| ![plead_training](heterogeneous-composites/s-plead-training.svg) | ![plead_validating](heterogeneous-composites/s-plead-validating.svg) |

The composite of §3, `plead_fit_and_score`, shares the two activities. Its template:

![The template of plead_fit_and_score](heterogeneous-composites/e1-fit-and-score.svg)

`fit_and_score` is one activity with the types of both, which used both data sets and generated both the pipeline and the score.
The engineer and the organization are inputs of each element: the figure keeps them apart, and a record in which the two
elements name the same engineer has one.

A submission, in JSON, and its answer:

```json
{ "isA": "org.openprovenance.prov.template.library.plead.PleadFitAndScore",
  "__elements": [
    { "isA": "org.openprovenance.prov.template.library.plead.PleadTraining",
      "training": -1, "training_dataset": 201, "filename": "model.pkl", "engineer": 7 },
    { "isA": "org.openprovenance.prov.template.library.plead.PleadValidating",
      "validating": -1, "testing_dataset": 202, "score_value": 0.93, "engineer": 7 } ] }
```

```json
{ "isA": "org.openprovenance.prov.template.library.plead.PleadFitAndScore", "ID": 9, "count": 2,
  "__elements": [
    { "isA": "org.openprovenance.prov.template.library.plead.PleadTraining",   "ID": 41, "pipeline": 203, "training": 501 },
    { "isA": "org.openprovenance.prov.template.library.plead.PleadValidating", "ID": 17, "score": 31,     "validating": 501 } ] }
```

Both elements gave the marker −1 for their member of `fit_and_score`: both are answered activity 501.

The compiler warns here (§3.1): both templates give their activity `tmpl:startTime` and `tmpl:endTime`. If the two elements give
different times, activity 501 has two start times. Today's `plead_transforming_composite` has the same property, between elements
of its one type; nothing checks it.

### Example 2. One preparation step, and markers that decide

A preparation step reads several files; some are transformed, some are filtered; what comes out is one file or several.
`plead_transforming` and `plead_filtering` have the same shape: a file, an activity, a resulting file.

```json
{ "@type": "composite",
  "name": "plead_preparing",
  "fullyQualifiedName": "org.openprovenance.prov.template.library.plead.PleadPreparing",
  "package": "org.openprovenance.prov.template.library.plead",
  "consistsOf": [ "org.openprovenance.prov.template.library.plead.PleadTransforming",
                  "org.openprovenance.prov.template.library.plead.PleadFiltering" ],
  "sharing": {
    "preparing":     [ ["plead_transforming", "transforming"],     ["plead_filtering", "filtering"] ],
    "prepared_file": [ ["plead_transforming", "transformed_file"], ["plead_filtering", "filtered_file"] ] } }
```

Its template:

![The template of plead_preparing](heterogeneous-composites/e2-preparing.svg)

A record of three elements. All three give the same marker for `preparing`; the third gives another marker for `prepared_file`:

| | Type | `file` | marker for `prepared_file` | marker for `preparing` | → resulting file | → activity |
|---|---|---|---|---|---|---|
| 0 | `plead_transforming` | 12 | −1 | −1 | 101 | 501 |
| 1 | `plead_filtering` | 13 | −1 | −1 | 101 | 501 |
| 2 | `plead_filtering` | 14 | −2 | −1 | 102 | 501 |

Negative on the way in, positive on the way out: `file` is a file that exists, the two markers are nodes this record makes.

The document of that record (the merge of its three elements; identifiers shown without their prefix):

![A record of plead_preparing](heterogeneous-composites/e2-preparing-record.svg)

One activity, 501. File 101 is derived from file 12, by a transformation, and from file 13, by a filter; file 102 is derived
from file 14. With other markers the same three elements give three resulting files, or three activities: the declaration is the
same.

In typed Java (§7.1):

```java
Plead_preparingInputs c = new Plead_preparingInputs();
c.__elements.add(transforming12);   // a Plead_transformingInputs_1
c.__elements.add(filtering13);      // a Plead_filteringInputs_1
c.__elements.add(filtering14);
c.shareAllPreparing(-1);            // one activity for every element, whatever its type
c.shareAllPrepared_file(-1);        // one resulting file...
filtering14.filtered_file = -2;     // ...but for the third
```

### Example 3. A pipeline in one record (the extension of §9)

A file is split in two; a pipeline is trained on the first part and validated on the second. Here what is shared is an output of
one element and an **input** of another: `split_file1` of `plead_splitting` is the `training_dataset` of `plead_training`.

```json
{ "@type": "composite",
  "name": "plead_pipeline",
  "fullyQualifiedName": "org.openprovenance.prov.template.library.plead.PleadPipeline",
  "package": "org.openprovenance.prov.template.library.plead",
  "consistsOf": [ "org.openprovenance.prov.template.library.plead.PleadSplitting",
                  "org.openprovenance.prov.template.library.plead.PleadTraining",
                  "org.openprovenance.prov.template.library.plead.PleadValidating" ],
  "sharing": { "training_set": [ ["plead_splitting", "split_file1"] ],
               "testing_set":  [ ["plead_splitting", "split_file2"] ] },
  "feeding": { "training_set": [ ["plead_training", "training_dataset"] ],
               "testing_set":  [ ["plead_validating", "testing_dataset"] ] } }
```

![The template of plead_pipeline](heterogeneous-composites/e3-pipeline.svg)

Three activities, each of its own element; the two parts of the split are the nodes that tie the record together. Without
`feeding`, this takes three submissions, the client carrying the identifiers of the first answer into the next two, and nothing
makes the three one record.

In a submission, the splitting element gives `split_file1` the marker −1, and the training element gives `training_dataset`
the same −1: in this composite `training_dataset` holds a marker, because the declaration feeds it (§9).

## 6. Compilation: the server side

```
 catalogue entry (composite)                       simple templates (bindings, template documents)
        │                                                        │
        ▼                                                        ▼
  ┌──────────────────────────────────────────────────────────────────┐
  │ 1. CompositeModel.resolve  (NEW)   checks C1–C10, warnings       │  stops the compilation on a failed check
  └──────────────────────────────────────────────────────────────────┘
        │  element types · shared variables with their members, table and sequence · variant of each type
        ├──► 2. template of the composite (NEW)  ──► PROV-N, drawing, documentation page      §7.5
        ├──► 3. SQL                               ──► types, functions, linker                §6.2
        ├──► 4. catalogue descriptor              ──► version 2 entry                         §6.3
        ├──► 5. beans and builders (PAST)         ──► Java, Python, JavaScript, Rust          §7.1–7.3
        ├──► 6. enactors, completers, dispatcher  ──► Java (and the other languages)          §7.2
        └──► 7. JSON schema                       ──► `__elements` as one of several          §7.4
```

### 6.1 The model

A new class, `compiler/CompositeModel`, on the pattern of `FlowModel.resolve`: it reads a `CompositeTemplateCompilerConfig` and
the bindings of the element types, makes every check of §3.1, and is the only thing the generators read afterwards.

```
CompositeModel
  name, fullyQualifiedName, package
  types:  [ ElementType { config, bindingsSchema, members: variable → shared variable, variant } ]
  shared: [ SharedVariable { name, sqlTable, sqlType, kind, members: [ (type, variable) ] } ]
  feeds:  [ Feed { shared variable, (type, input variable) } ]                               (§9)
```

`CompositeTemplateCompilerConfig` keeps `consistsOf` and `sharing` for today's form and gains the two new shapes (its JSON takes
a string or a list, a list or an object whose values are lists of pairs); `template-project-schema.json` says so with `oneOf`. `ConfigProcessor` asks the model
whether a composite is of today's form: if so, it takes today's path, untouched.

The **variant** of an element type is what `CompilerBeanGenerator.newVariant` already makes: the bean of inputs of the template
with its member variables as inputs, named `<T>Inputs_<n>`, one per template and per set of member variables. It is reused as it
is: two composites that share the same variables of a template use the same variant.

### 6.2 SQL

For a composite `c` with element types `t1 … tk`. Nothing changes in the tables, types and functions of the simple templates.

**Per element type**, `insert_<c>__<t>`: what `insert_<c>` is today. Its parameters are the inputs of `t` (`input_<v>`) and its
members (`composite_<v>`); it inserts one row in the table `<t>` and returns its `ID` and the outputs that are no members.

**The array function**, `insert_<c>_array`: two parameters per element type, the elements of that type and, for each, its position
in the submission. For `plead_fit_and_score` (a sketch: not run):

```sql
CREATE OR REPLACE FUNCTION insert_plead_fit_and_score_array(
    _plead_training   plead_training_type[],   _plead_training_ord   INT[],
    _plead_validating plead_validating_type[], _plead_validating_ord INT[])
 RETURNS table(_ord INT, _template TEXT, ID INT, pipeline INT, training INT, score INT, validating INT)
 AS $$
  WITH
    _in_plead_training AS (
        SELECT (_plead_training[_i]).*, _plead_training_ord[_i] AS _ord
        FROM generate_subscripts(_plead_training, 1) AS _i),
    _in_plead_validating AS (
        SELECT (_plead_validating[_i]).*, _plead_validating_ord[_i] AS _ord
        FROM generate_subscripts(_plead_validating, 1) AS _i),

    -- one allocation per shared variable, over the markers of all its members, whatever their type
    _fit_and_score_tokens AS (
        SELECT _token, id, insert_into_activity(id) AS _newid
        FROM (SELECT _token, cast(nextval('activity_id_seq') AS INT) AS id
              FROM (SELECT training   AS _token FROM _in_plead_training
                    UNION
                    SELECT validating AS _token FROM _in_plead_validating) _t0) _t1),

    -- one insertion per element type, in the order sent
    _out_plead_training AS (
        SELECT _ord, _k.id AS _fit_and_score,
               insert_plead_fit_and_score__plead_training(
                   filename, training_dataset, organization, engineer, _k.id, path, time, _start, _end) AS _arecord
        FROM _in_plead_training JOIN _fit_and_score_tokens _k ON training = _k._token
        ORDER BY _ord),
    _out_plead_validating AS (
        SELECT _ord, _k.id AS _fit_and_score,
               insert_plead_fit_and_score__plead_validating(
                   testing_dataset, organization, engineer, _k.id, path, score_value, time, _start, _end) AS _arecord
        FROM _in_plead_validating JOIN _fit_and_score_tokens _k ON validating = _k._token
        ORDER BY _ord)

  SELECT _ord, 'plead_training',   (_arecord).ID, (_arecord).pipeline, _fit_and_score, NULL::INT,        NULL::INT
  FROM _out_plead_training
  UNION ALL
  SELECT _ord, 'plead_validating', (_arecord).ID, NULL::INT,           NULL::INT,      (_arecord).score, _fit_and_score
  FROM _out_plead_validating
  ORDER BY _ord
 $$ language SQL;
```

- The table of markers of a shared variable is the **union** of the markers of its members: this is the whole of heterogeneous sharing.
  `UNION` removes duplicates, as `DISTINCT ON` does today.
- The answer has one row per element, with its position and its template, and one column per **output variable name** of any
  element type (hence C8). A member is answered under its own name in its own type: `training` and `validating` above hold the
  same identifier. A column that is not of the row's type is null.
- A join, not a left join, ties an element to its markers: an element without a marker for a member disappears from the answer.
  The stores refuse it before, as today, and check that the answer has as many rows as the submission.
- Within a type, rows are inserted in the order sent, so that identifiers grow with positions, as the correction of the order of
  a composite's elements (Rust store design, §6.3) made them for one type.

Two parameters per type rather than one JSON parameter for all (H4): the arrays are typed by the tables' own types, and the
signature can be compared with the descriptor, as is done today.

**The linker**, `<c>_linker(ID SERIAL, composite INT, simple INT, template TEXT NOT NULL, created_at)`. `template` is new, and
necessary: `simple` is an identifier in the table of the element's type, and two tables have the same identifiers. Rows are
inserted in the order sent, so that `ORDER BY ID` is that order, as the stores read it today.

**The composite**, `<c>(ID, bean, count, type)`, unchanged; `type` is null: the types of the elements are in the linker.

**`insert_<c>_and_linker`**, same parameters as the array function: calls it, inserts the composite with its `count`, inserts the
links, and answers the rows of the array function with `parent`, the composite's identifier.

`CompilerSqlComposer` gains the generators of these four, beside today's (`generateSQLInsertArrayFunction`,
`generateSQLInsertCompositeAndLinkerFunction`, `CompilerSQL.generateSQLCompositeAndLinkerTable`), which stay for today's form. The
search functions (`search_records_for_<table>`) are over the tables of simple templates and do not change.

### 6.3 The catalogue descriptor

A catalogue with a composite of the new form is written with `"descriptor_version": 2`, and that composite as:

```json
"org.openprovenance.prov.template.library.plead.PleadFitAndScore": {
  "name": "plead_fit_and_score",
  "kind": "composite",
  "consists_of": [ "org.openprovenance.prov.template.library.plead.PleadTraining",
                   "org.openprovenance.prov.template.library.plead.PleadValidating" ],
  "sharing": { "fit_and_score": { "table": "activity",
                                  "members": [ { "template": "plead_training",   "variable": "training" },
                                               { "template": "plead_validating", "variable": "validating" } ] } },
  "outputs": [ "pipeline", "training", "score", "validating" ],
  "linker": "plead_fit_and_score_linker"
}
```

`outputs` is the order of the columns that the functions answer after `ID`. A catalogue without such a composite is written as
today, version 1, byte for byte. A reader of version 1 refuses version 2, as the rule of the descriptor says it must.

## 7. Compilation: the client side

### 7.1 Beans

The beans are written through PAST, once for the four languages.

- **Element interface.** For a composite `c`, three interfaces: `<C>Element` (beans), `<C>InputsElement`, `<C>OutputsElement`.
  `<C>InputsElement` declares, for each shared variable `s`, `void share<S>(Integer marker)`.
- **Variants.** The variant `<T>Inputs_<n>` of each element type implements `<C>InputsElement`: `share<S>` assigns the members
  of `s` that the type has, and does nothing if it has none. `<T>Bean` and `<T>Outputs` implement the other two. A class that
  exists today gains an `implements`, in a catalogue that declares such a composite, and in no other.
- **Composite beans.** `<C>Bean`, `<C>Inputs`, `<C>Outputs` as today, with `List<<C>…Element> __elements`. No constant
  `consistsOf`, and `type` is left null: each element has its own `isA`. `<C>Inputs` has `shareAll<S>(v)` and `distinct<S>(v)`
  for each shared variable, which call `share<S>` on each element, `distinct<S>` counting down from `v` as today (§2); `addElements(Object)` accepts the classes of its types.
- **In Rust** an interface with a closed set of implementations is an `enum`, one case per element type, read and written by its
  `isA`. PAST has no such notion today: it gains one (an interface that lists its implementations), which the Java, Python and
  JavaScript emitters write as an interface or as nothing, and the Rust emitter as an enum. This is the part of the compiler
  most likely to cost more than it looks (§10).

### 7.2 Builders, enactors, completers

Every generated class that today takes *the* builder, converter or completer of the one element type takes one per type, and
chooses by the element's template:

| Generated today by | For a composite | Change |
|---|---|---|
| `common/CompilerCommon` | `args2csv`, `args2Records`, `toBean(List<Object[]>)`, `isCompositeOf` | each record after the header is read and written by the builder of its first field, the template; `isCompositeOf` answers a list |
| `CompilerBeanCompleter2Composite` | fills each element's outputs from the answer, by position | by position, with the completer of the element's type |
| `CompilerBeanEnactor2Composite`, `…WithPrincipal` | one enactor per composite | unchanged in shape |
| `CompilerCompositeConfigurations`, `CompilerTableConfigurator` | tables from a composite to one converter | tables from a composite to a map by type |
| `CompilerSqlIntegration` (composite enactors and completers, forms 1, 3 and 4) | writes the call of `insert_<c>_and_linker` with one array | one array and one list of positions per type; reads `_ord`, `_template` and the columns of `outputs` |
| `CompilerCatalogueDispatcher` (linkers) | composite → linker table, element table | composite → linker table, and a table per type |
| `CompilerIntegrator`, `CompilerProcessor` | `process(bean, count, type, __elements)` | unchanged |

This table is from reading the generators' names and the generated Java of `plead`; the first stage of the board confirms it,
class by class, before anything is written.

### 7.3 CSV

The header record of a composite is `template, bean, count, type`, then one record per element, each beginning with its own
template. For a composite of the new form the **count is compulsory**: "the records that follow with one template" has no
meaning. `type` is empty.

### 7.4 JSON schema

`CompilerJsonSchema` writes `__elements.items` as a reference to the definition of the one element type, with the shared
variables added to its inputs. For the new form: `items` is `oneOf` the definitions of the variants, each with `isA` as a
constant, which is what tells them apart; `isA` is required in each element. A member keeps what a shared variable has today:
required, `"maximum": -1`, and its description marked as a shared variable.

### 7.5 Documentation

The documentation of a composite of the new form has: its element types, each linked to its own page; a table of the shared
variables and their members; the warnings of §3.1; and **the template of the composite** (§4.1), written as PROV-N and drawn, as
the figures of §5 are. The compiler makes that document from the templates of the element types by renaming variables; it is
written beside the catalogue's other template files.

## 8. The stores

### 8.1 The Java service

- **Submission, JSON** (`service/TemplateLogic.enactComposite`): each element is already converted by the order of properties of
  its own `isA`. New: `checkTemplates` refuses an element whose template is not an element type of the composite, before
  anything is stored; the elements are handed to the generated enactor with their positions.
- **Submission, CSV** (`dispatch/EnactCsvRecords`): §7.3.
- **Reading** (`TemplateQuery.queryComposite`, and the replay of a submission key): the elements are read through the linker in
  the order of its rows, each from the table its row names, with the properties of its template.
- **Search with composites** (`queryTemplatesRecords`, `include_composite`): the join of a record to a linker gains
  `AND link.template = '<table>'`. Without it a record of one type is taken for the element that has the same identifier in
  another type.
- **Hash**: unchanged in form (`RecordCsv.hashed`): a header with the composite's identifier, name and number of elements, then
  the line of each element in order. Each element has its own hash, as a record of its template.
- **Resend** under a submission key with another number of elements: refused, as today (`ReshapedResendException`). A resend
  with the same number of elements of other types is answered with the first record, as a resend with other values is.

### 8.2 The Rust store

The store is driven by the descriptor. `provstore-api/src/descriptor.rs` reads version 2 (`Composite.consists_of` a list,
`sharing` with members, `outputs`; `elements_of` answers by template). Recording sends, per element type, one JSON parameter
turned into `<t>_type[]` as today, and the positions. Reading, hashing, verifying, access control (a composite visible and each
element by itself), traversals and relations are per element and already go by the element's template once the linker says which
it is. The typed API gains the enum of §7.1.

### 8.3 Documents

The document of a record of a composite is, in both stores, the merge of the documents of its elements, each made by the builder
of its own template. Nothing changes: the shared identifiers are what makes the merged nodes, as in the figure of example 2.

### 8.4 Privacy

`PrivacyPolicy.checkComposite` makes check C7 for each member. The privacy register lists a composite's elements under their own
templates, as today.

### 8.5 Traversals, backward and forward

Read in `service/TemplateQuery` (the recursive functions and the table of dispatch), in the files of
`service-templates-core/src/main/sql/traversal/`, and in `modules-rust/provstore/src/traversal.rs`. Nothing was run.

**How a traversal walks.** It never reads a composite nor a linker. A node is a triple (identifier of a record, template,
property). One hop backward goes from an input of a record to every record, of any template, that has the same value in an
output column of the same table of nodes (`backward_dispatch`, computed over the simple templates, table by table); inside a
record, `predecessor_table` says which inputs an output comes from. Forward is the transpose. Both stores refuse a traversal
that starts from a composite: it starts from a record of a simple template.

**So, for the walk itself, nothing changes**, and nothing is to be generated:

- An element is a row of its own template's table, and a member is still an output of that template in the catalogue (it is an
  input only in the variant bean). The dispatch already pairs every input with the outputs of *all* templates in the same table:
  it needs no new row.
- A shared node is an output of several rows. Backward from a record that uses file 101 of example 2, the walk reaches the
  transforming row and the filtering row, and from them files 12 and 13. Today's composite already gives several producer rows;
  what is new is that they are of several templates. Forward from file 12 reaches 101 through the transforming row, and then
  the consumers of 101; it does not reach file 13: the walk does not pass from one producer of a node to another.
- Neither a marker nor the column `template` of the linker is ever read by a traversal.

**With `feeding` (§9)**, a fed input holds the identifier that another element's output was given, which is what a traversal
follows: backward from the pipeline of example 3, the walk reaches the training set, the splitting element and the file that
was split, inside one record. No change is needed for it either.

**What does assume one type: the roots.** `backwardtraversal_star_roots` and `forward_traversal_star_roots` take an array of
identifiers with *one* template and *one* property, so that the elements of a composite are walked as one root, an ancestor
they share being expanded once. The elements of a heterogeneous composite are rows of several templates, and their members
have several names. In this repository these functions are called only with one row; an application that roots a traversal at
a composite's elements calls them once per element type, and takes the union of the edges (H12).

## 9. Extension: an output that feeds an input (H5)

Not in the request, which is about output variables; example 3 shows why it comes with several types. It is the last stage of
the board and is not needed by the others.

**Declaration.** `feeding` maps a shared variable to **input** variables of element types, each written as a member is: a list of
two names. Checks: the shared variable exists;
each fed variable is an input, an identifier, of the same table, type, prefix and kind as the shared variable (C4, C5); a
variable is fed by at most one shared variable.

**Meaning** (H13). **The declaration decides**: in an element of this composite, a fed input holds a marker of its shared
variable, always, as a member does. It is stored with the identifier that the shared variable allocates for that marker. A
marker that no *member* holds in the same submission is refused: nothing in the record made that node. What a value is never
depends on the value: a variable named in `sharing` or in `feeding` holds a marker, every other variable holds what it holds
today.

What this gives up: in such a composite a fed input cannot name a node that exists. A training element whose data set is a file
recorded before is submitted by itself, as today, or in a composite whose declaration does not feed that input.

**Compilation.** A fed input needs nothing of its own: the field of the bean and the column of the type are those of the input,
and hold the marker. The array function joins the input to the table of markers of its shared variable, as it does a member,
and passes the allocated identifier to the insert. That table is still made from the members alone: a fed input allocates
nothing. In the JSON schema a fed input is described as a member is (required, `"maximum": -1`, marked as shared).

**Two other designs, not taken** (H13):

- *A field of its own.* The variant has, beside the input `v`, a field `v__marker`; an element gives one or the other, and is
  refused with both or neither. One declaration then covers both cases, element by element. It costs a field in the beans of
  four languages, a parameter more per fed input in SQL, a column in CSV, and a `COALESCE` between the two.
- *The sign.* One field, a negative value being a marker and a positive one an identifier. Withdrawn: Luc does not want the
  sign of a value to decide what it is (2027-01-02).

**A defect this gives a meaning to.** Today a composite that lists an *input* in `sharing` has SQL that does not load (`TODO.md`,
under T53, found with `"sharing": ["measuring", "operator"]`: `insert_<composite>` uses `input_operator`, its parameter is
`composite_operator`, and `_operator_tokens` is never made). With this design an input is never in `sharing`: the compiler
refuses it (C3) with a message, in today's form too, instead of writing SQL that fails when the service starts.

## 10. Risks

| Risk | What limits it |
|---|---|
| The generated SQL of the new form is wrong in a way the sketch does not show (evaluation of the CTEs, order) | its stage runs it on PostgreSQL before any client is written: order, markers across types, and the one-type composite against today's |
| A sum of classes in PAST, for Rust | a stage of its own, after Java works; until then the Rust store records through its JSON call |
| A place that assumes one type is missed | the first stage lists them from the code; the test catalogue is compiled and its four languages built |
| The change touches today's composites | today's form takes today's path; generated files of the library are compared before and after each stage |
| Two types, same identifier, mistaken for each other in a query | the linker's `template`; a test with two element types whose tables hold the same identifiers |
| A merged node with two values of an attribute that PROV allows once | the compile-time warning (H7) |

## 11. What was read, run, and not

*Read*: the declaration classes and schema; `ConfigProcessor`, `CompilerBeanGenerator`, `CompilerSQL` and `CompilerSqlComposer` where
they handle `sharing` and `consistsOf`; for the convention of markers, `CompilerJsonSchema`, the generator of `distinctX` and
`CompilerIdentifierRegistry`; the SQL and the Java generated for `plead_transforming_composite`; the Java service's
`TemplateLogic`, `EnactCsvRecords`, `RecordCsv`, and `TemplateQuery` where it names composites; the traversals (§8.5); the Rust descriptor; the Rust store
design.

*Run*: `provconvert`, on the PROV-N files of the figures.

*Not run, not checked*: the SQL of §6.2; the generators of §7.2 beyond their names and what they generate for `plead`; the Python
and JavaScript emitters; `forms.html`, which composes composites in the browser and will need its own look; the merge of a node
with two start times; whether anything but the JSON schema refuses, today, a marker that is not negative (none was found).

## 12. Questions for Luc

| | Question | Recommendation | Alternative |
|---|---|---|---|
| **H1** | Extend the `composite` entry, or a new `@type`? | **Extend**: `consistsOf` a list, `sharing` an object. A composite is one notion, and today's form is its case of one type. | A new `@type` (`"mixed"`): no field with two shapes, but two notions to explain and to keep in step. |
| **H2** | How does `sharing` name a member? | **Ruled, 2027-01-02: a list of two names**, `["<template name>", "<variable>"]`. A template may give two variables: two members. | Was proposed: `<template name>.<variable>`. Also: an object from fully qualified name to variable. |
| **H3** | Do today's composites move to the new path? | **No**: today's form is compiled as today, and nothing generated for it changes. Once the new path is proven equal on one type, moving them is a separate decision. | Move them at once: one path, but every generated composite changes, and so do its stored functions. |
| **H4** | The SQL array function: typed arrays with positions, or one JSON parameter? | **Typed arrays with positions**, two parameters per type. | One `jsonb` parameter, turned into records by `isA` in SQL: keeps order by itself, but the signature no longer says what is sent. |
| **H5** | Build `feeding` (§9)? | **Yes, as the last stage.** A pipeline cannot be one record without it. | Leave it: the design and the first stages do not depend on it. |
| **H6** | Should a declaration say how many elements of each type (exactly one training, at least one validating)? | **Not now.** Any number, at least one element. | `"consistsOf": [{"template": …, "min": 1, "max": 1}]`, checked by the stores. |
| **H7** | A shared node that takes an attribute PROV allows once from several elements (start time, value) | **A warning when compiling**, naming the attribute and the members. No check at run time. | The store refuses a record whose elements differ on it: it must then know which inputs feed which attribute. |
| **H8** | An element type with a `@unique` variable | **Refused** when compiling, until T77 and T92 are settled. | Allowed, with the insert that does not handle a repeated value, as today's composites. |
| **H9** | Where do the examples live? | **A test catalogue** in the compiler's tests, then in the Rust catalogue tests. `plead_fit_and_score` and `plead_preparing` enter `tp_plead.json` only on your word: they add files to the library, and tables to its stores. | In the library from the start. |
| **H10** | Languages | **All four are written, through PAST.** Tested: Java and Rust against a database; Python and JavaScript loaded and a composite built, as T50 and T53 test today's. | Java and Rust only, the two others refusing the new form. |
| **H11** | A member given a value that is not negative | **Refused by both stores**, for a composite of the new form, before anything is stored: it keeps the convention, and a positive value there is most likely an identifier given by mistake. It decides nothing else: a member is a marker whatever its sign. Today's form is left as it is (H3): only its JSON schema says it. | A convention only, as today: any integer ties. |
| **H12** | Traversals rooted at the elements of a composite: the roots functions take one template and one property (§8.5) | **Leave them.** One call per element type, and the union of the edges: the same edges, an ancestor shared by two types being expanded once per call. Nothing in this repository calls them with more than one row. | Roots given as three arrays (identifiers, templates, properties), so that a heterogeneous composite is one root: the nine functions of `sql/traversal` and their wrappers change, in both stores. |
| **H13** | How is a fed input said to hold a marker and not an identifier (§9)? | **By the declaration**: a fed input always holds a marker in that composite, as a member does. Nothing is read from the value; no field, no parameter more. A fed input cannot then name a node that exists. | A field of its own, `v__marker`, beside the input: one or the other, per element; more to generate in four languages and in SQL. (By the sign of the value: withdrawn.) |

### 12.1 Rulings, 2027-01-02

| | Ruling |
|---|---|
| H1 | **One type**: the `composite` entry is extended. Luc's condition: today's composite is compiled with today's code. It is: that is H3, and the first rule of the board. |
| H2 | **A list of two names**, `["<template name>", "<variable>"]`. |
| H3 | **As recommended**: today's form takes today's path, and nothing generated for it changes. |
| H4 | **As recommended**: typed arrays with positions. |
| H5 | **Yes, and last**: `feeding` is built as the last stage (HC11). |
| H6 | **Not now.** A ticket is filed when the implementation ends (board, HC12). |
| H7 | **As recommended**: a warning when compiling. |
| H8 | **As recommended**: an element type with a `@unique` variable is refused when compiling. |
| H9 | **As recommended**: a test catalogue; the library only on Luc's word. |
| H10 | **As recommended**: the four languages, through PAST. |
| H12 | **A separate ticket, T96**: roots of a traversal that are rows of several templates and properties. Luc's remark: the problem is there with today's composite. It is, in part: its elements are of one template, but a call takes one property, and its elements have several outputs. T95 leaves the roots functions as they are. |

Open: **H11** (a member that is not negative: refused, or a convention only) and **H13** (how a fed input is said to hold a marker).
H13 concerns HC11 alone; H11 concerns the stores (HC7, HC8). Nothing else waits.

**H11 is not final** (Luc, 2027-01-02): the alternative, a convention only, may be neither viable nor elegant. Neither answer is
taken as decided; it is looked at again when the stores are reached (HC7), with what the code then shows.
