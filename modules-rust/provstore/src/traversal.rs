//! Traversals: from a node of a record, backward to what it was derived from, forward to what was derived from it, and the slice
//! between two nodes. PostgreSQL does the walk, by functions installed with the catalogue.
//!
//! The functions that do not depend on the catalogue are files of the Java service (`service-templates-core/src/main/sql/traversal`),
//! which it installs when it starts and which this store embeds: one source. What depends on the catalogue is computed here from
//! the descriptor, as the Java service computes it from its dispatcher: the table of predecessors, the table of dispatch, the
//! indexes, and the functions that add the semantic types.

use crate::descriptor::{Catalogue, Simple, Template};
use crate::error::{Error, Result};
use crate::pool::Pooled;
use crate::store::Store;
use serde::Serialize;
use std::collections::{BTreeMap, BTreeSet};

macro_rules! traversal_file {
    ($name:literal) => {
        include_str!(concat!("../../../modules-services2/service-templates-core/src/main/sql/traversal/", $name, ".sql"))
    };
}

/// The kinds of PROV statements, in the order of the Java enumeration `StatementOrBundle.Kind`: a relation is known in the database
/// by its position here.
pub const KINDS: [&str; 22] = [
    "PROV_ENTITY", "PROV_ACTIVITY", "PROV_AGENT", "PROV_USAGE", "PROV_GENERATION", "PROV_INVALIDATION", "PROV_START", "PROV_END", "PROV_COMMUNICATION",
    "PROV_DERIVATION", "PROV_ASSOCIATION", "PROV_ATTRIBUTION", "PROV_DELEGATION", "PROV_INFLUENCE", "PROV_ALTERNATE", "PROV_SPECIALIZATION", "PROV_MENTION",
    "PROV_MEMBERSHIP", "PROV_BUNDLE", "PROV_DICTIONARY_INSERTION", "PROV_DICTIONARY_REMOVAL", "PROV_DICTIONARY_MEMBERSHIP",
];

/// The position of derivation among the kinds: the relation that a traversal follows when none is said.
pub const DERIVATION: i32 = 9;

fn simples(catalogue: &Catalogue) -> impl Iterator<Item = &Simple> {
    catalogue.templates.values().filter_map(|t| if let Template::Simple(s) = t { Some(s) } else { None })
}

/// The column of the variable at a position of the descriptor, which counts from 1.
fn column(simple: &Simple, position: usize) -> Option<String> {
    simple.variables.get(position.checked_sub(1)?).map(|v| v.sql.to_lowercase())
}

/// The rows of `predecessor_table`: (template, output, input, relation).
pub(crate) fn predecessors(catalogue: &Catalogue) -> Vec<(String, String, String, i32)> {
    let mut rows = Vec::new();
    for simple in simples(catalogue) {
        for (input, pairs) in &simple.typed_successors {
            for pair in pairs.chunks(2) {
                if let (Some(input), Some(output), Some(kind)) = (column(simple, *input), column(simple, pair[0] as usize), pair.get(1)) {
                    rows.push((simple.name.clone(), output, input, *kind));
                }
            }
        }
    }
    rows.sort();
    rows
}

/// The rows of `backward_dispatch`: (source template, source property, target template, target property), a source being an
/// input of a record and a target the output of a record that the input can hold.
pub(crate) fn dispatch(catalogue: &Catalogue) -> BTreeSet<[String; 4]> {
    // template → property → table of nodes
    let of = |input: bool| -> BTreeMap<&str, BTreeMap<String, &str>> {
        simples(catalogue)
            .map(|s| {
                let properties = s.variables.iter().filter(|v| if input { v.input } else { v.output }).filter_map(|v| Some((v.sql.to_lowercase(), v.table.as_deref()?))).collect::<BTreeMap<_, _>>();
                (s.name.as_str(), properties)
            })
            .filter(|(_, properties)| !properties.is_empty())
            .collect()
    };
    let (inputs, outputs) = (of(true), of(false));
    // the inputs of a template that are subjects of its own relations
    let subjects: BTreeMap<&str, BTreeSet<String>> =
        simples(catalogue).map(|s| (s.name.as_str(), s.typed_successors.values().flat_map(|pairs| pairs.chunks(2)).filter_map(|pair| column(s, pair[0] as usize)).collect())).collect();
    let tables: BTreeSet<&str> = inputs.values().chain(outputs.values()).flat_map(|properties| properties.values().copied()).collect();
    let mut rows = BTreeSet::new();
    for table in tables {
        let in_table = |all: &BTreeMap<&str, BTreeMap<String, &str>>, template: &str| -> Vec<String> {
            all.get(template).map(|properties| properties.iter().filter(|(_, t)| **t == table).map(|(p, _)| p.clone()).collect()).unwrap_or_default()
        };
        let templates: BTreeSet<&str> = inputs.keys().chain(outputs.keys()).copied().collect();
        let mut targets: Vec<(&str, Vec<String>)> = Vec::new();
        for template in &templates {
            let mut produced = in_table(&outputs, template);
            if produced.is_empty() {
                // a template with no output in this table: its inputs there that are subjects of its relations stand for outputs
                produced = in_table(&inputs, template).into_iter().filter(|p| subjects.get(template).is_some_and(|s| s.contains(p))).collect();
            }
            targets.push((template, produced));
        }
        for source in &templates {
            for source_property in in_table(&inputs, source) {
                for (target, properties) in &targets {
                    for target_property in properties {
                        if source != target || source_property != *target_property {
                            rows.insert([source.to_string(), source_property.clone(), target.to_string(), target_property.clone()]);
                        }
                    }
                }
            }
        }
    }
    rows
}

fn sha1_hex(data: &[u8]) -> String {
    let mut h: [u32; 5] = [0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0];
    let mut message = data.to_vec();
    message.push(0x80);
    while message.len() % 64 != 56 {
        message.push(0);
    }
    message.extend(((data.len() as u64) * 8).to_be_bytes());
    for block in message.chunks(64) {
        let mut w = [0u32; 80];
        for (k, word) in block.chunks(4).enumerate() {
            w[k] = u32::from_be_bytes([word[0], word[1], word[2], word[3]]);
        }
        for k in 16..80 {
            w[k] = (w[k - 3] ^ w[k - 8] ^ w[k - 14] ^ w[k - 16]).rotate_left(1);
        }
        let [mut a, mut b, mut c, mut d, mut e] = h;
        for (k, word) in w.iter().enumerate() {
            let (f, constant) = match k {
                0..=19 => ((b & c) | (!b & d), 0x5A827999),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDC),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let next = a.rotate_left(5).wrapping_add(f).wrapping_add(e).wrapping_add(constant).wrapping_add(*word);
            (e, d, c, b, a) = (d, c, b.rotate_left(30), a, next);
        }
        for (state, value) in h.iter_mut().zip([a, b, c, d, e]) {
            *state = state.wrapping_add(value);
        }
    }
    h.iter().map(|word| format!("{word:08x}")).collect()
}

/// The name of the index of a table for traversals, on its `id` or on a column: the Java service's, cut to PostgreSQL's 63
/// characters with a suffix that keeps it distinct.
fn index_name(table: &str, column: Option<&str>) -> String {
    const PREFIX: &str = "ix_traversal_";
    let body = column.map_or(table.to_string(), |c| format!("{table}__{c}"));
    if PREFIX.len() + body.len() <= 63 {
        return format!("{PREFIX}{body}");
    }
    let suffix = format!("_{}", &sha1_hex(format!("{table}:{}", column.unwrap_or("")).as_bytes())[..8]);
    let kept: String = body.chars().take(63 - PREFIX.len() - suffix.len()).collect();
    format!("{PREFIX}{kept}{suffix}")
}

fn quoted(text: &str) -> String {
    text.replace('\'', "''")
}

/// The table of predecessors, emptied and filled again.
fn predecessors_sql(catalogue: &Catalogue) -> String {
    let mut sql = String::from("CREATE TABLE if not exists predecessor_table  (template text, output text, input text, rel integer, relname text);\n\ntruncate predecessor_table;\n");
    let rows: Vec<String> = predecessors(catalogue)
        .iter()
        .map(|(template, output, input, kind)| format!("('{}', '{}', '{}', {kind}, '{}')", quoted(template), quoted(output), quoted(input), KINDS.get(*kind as usize).copied().unwrap_or("")))
        .collect();
    if !rows.is_empty() {
        sql.push_str(&format!("\ninsert into predecessor_table (template, output, input, rel, relname)\nvalues\n{}\n;\n", rows.join(",\n")));
    }
    sql
}

/// The table of dispatch, emptied and filled again, and its indexes.
fn dispatch_sql(rows: &BTreeSet<[String; 4]>) -> String {
    let mut sql = String::from(
        "CREATE TABLE IF NOT EXISTS backward_dispatch (\n    source_template  text NOT NULL,\n    source_property  text NOT NULL,\n    target_template  text NOT NULL,\n    target_property  text NOT NULL\n);\n\nTRUNCATE backward_dispatch;\n\n",
    );
    if !rows.is_empty() {
        let values: Vec<String> = rows.iter().map(|r| format!("    ('{}', '{}', '{}', '{}')", quoted(&r[0]), quoted(&r[1]), quoted(&r[2]), quoted(&r[3]))).collect();
        sql.push_str(&format!("INSERT INTO backward_dispatch\n    (source_template, source_property, target_template, target_property)\nVALUES\n{}\n;\n\n", values.join(",\n")));
    }
    sql.push_str("CREATE INDEX IF NOT EXISTS backward_dispatch_src_idx\n    ON backward_dispatch (source_template, source_property);\n");
    sql.push_str("CREATE INDEX IF NOT EXISTS backward_dispatch_tgt_idx\n    ON backward_dispatch (target_template, target_property);\n");
    sql
}

/// The indexes that the single steps of a traversal read: of each table of the dispatch, on `id` and on each of its columns there.
pub(crate) fn indexes(rows: &BTreeSet<[String; 4]>) -> BTreeMap<String, (String, String)> {
    let mut found = BTreeMap::new();
    for row in rows {
        for (table, column) in [(&row[2], &row[3]), (&row[0], &row[1])] {
            found.insert(index_name(table, None), (table.clone(), "id".to_string()));
            found.insert(index_name(table, Some(column)), (table.clone(), column.clone()));
        }
    }
    found
}

fn indexes_sql(rows: &BTreeSet<[String; 4]>) -> String {
    indexes(rows).iter().map(|(name, (table, column))| format!("CREATE INDEX IF NOT EXISTS {name} ON {table} ({column});\n")).collect()
}

const BOUNDS: &str = "    __param_max_depth           integer    DEFAULT 100,\n    __param_max_nodes           integer    DEFAULT NULL";

/// A function that answers what another does, with the semantic type of each end: the Java service's `generateTypedWrapperFunction`.
fn typed(name: &str, more_parameters: Option<&str>, call: &str, types: &BTreeMap<String, String>, flagged: bool) -> String {
    let case = |template: &str, id: &str, alias: &str| -> String {
        if types.is_empty() {
            return format!("        'None1' AS {alias}");
        }
        let mut sql = format!("        COALESCE(\n            CASE bt.{template}\n");
        for (table, column) in types {
            sql.push_str(&format!("                WHEN '{table}' THEN (SELECT {column} FROM {table} WHERE id = bt.{id})\n"));
        }
        sql.push_str(&format!("                ELSE 'None1'\n            END,\n            'None2'\n        ) AS {alias}"));
        sql
    };
    let mut sql = format!("CREATE OR REPLACE FUNCTION public.{name}(\n    __param_id       integer,\n    __param_template text,\n    __param_property text");
    match more_parameters {
        Some(more) => sql.push_str(&format!(",\n{more}\n")),
        None => sql.push('\n'),
    }
    sql.push_str(")\nRETURNS TABLE(\n    in_id        integer,\n    in_template  text,\n    in_property  text,\n    in_type      text,\n    out_id       integer,\n    out_template text,\n    out_property text,\n");
    sql.push_str(if flagged { "    out_type     text,\n    truncated    boolean\n" } else { "    out_type     text\n" });
    sql.push_str(")\nLANGUAGE sql\nAS $$\n    SELECT\n        bt.in_id,\n        bt.in_template,\n        bt.in_property,\n");
    sql.push_str(&case("in_template", "in_id", "in_type"));
    sql.push_str(",\n        bt.out_id,\n        bt.out_template,\n        bt.out_property,\n");
    sql.push_str(&case("out_template", "out_id", "out_type"));
    sql.push_str(if flagged { ",\n        bt.truncated\n" } else { "\n" });
    sql.push_str(&format!("    FROM {call} bt\n$$;\n"));
    sql
}

/// The functions with semantic types: the single step, and the three traversals that the store asks.
fn typed_sql(catalogue: &Catalogue) -> String {
    let types: BTreeMap<String, String> = simples(catalogue)
        .filter_map(|s| {
            let variable = s.semantic_type.as_ref()?;
            let column = s.variables.iter().find(|v| &v.name == variable).map_or(variable.clone(), |v| v.sql.to_lowercase());
            Some((s.name.clone(), column))
        })
        .collect();
    let relations = format!("    __param_selected_relations  integer[]  DEFAULT NULL,\n{BOUNDS}");
    let downstream = format!(
        "    __param_downstream_id        integer,\n    __param_downstream_template  text,\n    __param_downstream_property  text,\n    __param_selected_relations   integer[]  DEFAULT NULL,\n{BOUNDS}"
    );
    let mut sql = typed("backwardtraversal_typed", None, "backwardtraversal(__param_id, __param_template, __param_property)", &types, false);
    for (name, signature, parameters, call) in [
        ("backwardtraversal_star_typed", "integer, text, text, integer[]", &relations, "backwardtraversal_star_flagged(__param_id, __param_template, __param_property, __param_selected_relations, __param_max_depth, __param_max_nodes)"),
        ("forward_traversal_star_typed", "integer, text, text, integer[]", &relations, "forward_traversal_star_from_input_flagged(__param_id, __param_template, __param_property, __param_selected_relations, __param_max_depth, __param_max_nodes)"),
        (
            "slice_traversal_star_typed",
            "integer, text, text, integer, text, text, integer[]",
            &downstream,
            "slice_traversal_star_flagged(__param_id, __param_template, __param_property, __param_downstream_id, __param_downstream_template, __param_downstream_property, __param_selected_relations, __param_max_depth, __param_max_nodes)",
        ),
    ] {
        sql.push_str(&format!("DROP FUNCTION IF EXISTS public.{name}({signature});\nDROP FUNCTION IF EXISTS public.{name}({signature}, integer, integer);\n"));
        sql.push_str(&typed(name, Some(parameters), call, &types, true));
    }
    sql
}

/// What is installed for traversals, in the order that the Java service installs it when it starts.
pub(crate) fn scripts(catalogue: &Catalogue) -> Vec<String> {
    let rows = dispatch(catalogue);
    vec![
        predecessors_sql(catalogue),
        dispatch_sql(&rows),
        indexes_sql(&rows),
        [traversal_file!("backward_traversal"), traversal_file!("backwardtraversal_star_flagged")].concat(),
        [
            traversal_file!("forward_traversal"),
            traversal_file!("forward_traversal_star_flagged"),
            traversal_file!("traversal_star_entity_capped"),
            traversal_file!("forward_traversal_star_from_input_bounded"),
            traversal_file!("backward_traversal_star_from_output_bounded"),
        ]
        .concat(),
        [traversal_file!("slice_traversal_star_bounded"), traversal_file!("traversal_star_wrappers_flagged")].concat(),
        typed_sql(catalogue),
    ]
}

/// The functions that a traversal of this store calls, by name: what the check on opening looks for.
pub(crate) const FUNCTIONS: [&str; 8] = [
    "backwardtraversal",
    "forwardtraversal",
    "backwardtraversal_star_flagged",
    "forward_traversal_star_from_input_flagged",
    "slice_traversal_star_flagged",
    "backwardtraversal_star_typed",
    "forward_traversal_star_typed",
    "slice_traversal_star_typed",
];

/// What the database lacks for traversals, or has of another catalogue.
pub(crate) async fn verify(connection: &mut Pooled, catalogue: &Catalogue, missing: &mut Vec<String>, different: &mut Vec<String>) -> Result<()> {
    for function in FUNCTIONS {
        if connection.query("SELECT 1 FROM pg_proc WHERE proname = $1::text AND pronamespace = 'public'::regnamespace", &[&function]).await?.is_empty() {
            missing.push(format!("the function {function}"));
        }
    }
    let has = |rows: Vec<tokio_postgres::Row>| !rows.is_empty();
    if has(connection.query("SELECT 1 WHERE to_regclass('predecessor_table') IS NOT NULL", &[]).await?) {
        let mut found: Vec<(String, String, String, i32)> =
            connection.query("SELECT template, output, input, rel FROM predecessor_table", &[]).await?.iter().map(|r| (r.get(0), r.get(1), r.get(2), r.get(3))).collect();
        found.sort();
        if found != predecessors(catalogue) {
            different.push("the table predecessor_table is that of another catalogue".into());
        }
    } else {
        missing.push("the table predecessor_table".into());
    }
    if has(connection.query("SELECT 1 WHERE to_regclass('backward_dispatch') IS NOT NULL", &[]).await?) {
        let found: BTreeSet<[String; 4]> = connection
            .query("SELECT source_template, source_property, target_template, target_property FROM backward_dispatch", &[])
            .await?
            .iter()
            .map(|r| [r.get(0), r.get(1), r.get(2), r.get(3)])
            .collect();
        if found != dispatch(catalogue) {
            different.push("the table backward_dispatch is that of another catalogue".into());
        }
    } else {
        missing.push("the table backward_dispatch".into());
    }
    Ok(())
}

/// A node of a record: the value of one of its variables that is an entity, an activity or an agent.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, serde::Deserialize)]
pub struct Node {
    /// The template of the record, by its full name.
    pub template: String,
    /// The identifier of the record.
    pub id: i32,
    /// The variable.
    pub property: String,
}

impl Node {
    pub fn new(template: &str, id: i32, property: &str) -> Node {
        Node { template: template.to_string(), id, property: property.to_string() }
    }
}

/// How far a traversal goes, and by which relations.
#[derive(Debug, Clone, PartialEq, Serialize, serde::Deserialize)]
pub struct Bounds {
    /// The kinds of relation to follow, by their positions in [`KINDS`]; all of them if none is said.
    pub relations: Option<Vec<i32>>,
    /// The longest path; no limit if none.
    pub max_depth: Option<i32>,
    /// The number of nodes at which the walk stops; no limit if none.
    pub max_nodes: Option<i32>,
}

impl Default for Bounds {
    /// Those of the Java service when a request says nothing: derivations, to a depth of 100, 2,000 nodes.
    fn default() -> Bounds {
        Bounds { relations: Some(vec![DERIVATION]), max_depth: Some(100), max_nodes: Some(2000) }
    }
}

/// A connection of a traversal, the Java service's `TemplateConnection`: `in_` is the record that used a node, by an input, and
/// `out_` the record that made it, by an output; whichever way the walk went.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Serialize)]
pub struct Edge {
    pub in_id: i32,
    /// The template by its full name; none for a table that is of no template of the catalogue.
    pub in_template: Option<String>,
    pub in_property: Option<String>,
    pub in_type: Option<String>,
    pub out_id: i32,
    pub out_template: Option<String>,
    pub out_property: Option<String>,
    pub out_type: Option<String>,
}

/// What a traversal answers.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Traversal {
    pub edges: Vec<Edge>,
    /// The walk reached a bound: there is more than these edges. An answer that was cut is never to be read as complete.
    pub truncated: bool,
}

enum Walk<'a> {
    Backward,
    Forward,
    Slice(&'a Node),
}

impl Store {
    fn table(&self, node: &Node) -> Result<(String, String)> {
        let template = self.inner.catalogue.templates.get(&node.template).ok_or_else(|| Error::UnknownTemplate(format!("no template {} in this catalogue", node.template)))?;
        let Template::Simple(simple) = template else {
            return Err(Error::Invalid(format!("{} is a composite: a traversal starts from a record of {}", node.template, template.name())));
        };
        let variable = simple.variables.iter().find(|v| v.name == node.property && v.table.is_some());
        let variable = variable.ok_or_else(|| Error::Invalid(format!("the template {} has no variable {} that is a node", simple.name, node.property)))?;
        Ok((simple.name.clone(), variable.sql.to_lowercase()))
    }

    async fn walk(&self, from: &Node, walk: Walk<'_>, bounds: &Bounds, principal: &str) -> Result<Traversal> {
        for (bound, name) in [(bounds.max_depth, "max_depth"), (bounds.max_nodes, "max_nodes")] {
            if bound.is_some_and(|b| b < 1) {
                return Err(Error::Invalid(format!("{name} must be a positive integer, or none")));
            }
        }
        if let Some(kind) = bounds.relations.iter().flatten().find(|k| !(0..KINDS.len() as i32).contains(k)) {
            return Err(Error::Invalid(format!("{kind} is not a kind of relation")));
        }
        let (table, column) = self.table(from)?;
        // going forward, the function answers the ends the other way round: turned here, as the Java service turns them
        let (first, second) = if matches!(walk, Walk::Forward) { ("out", "in") } else { ("in", "out") };
        let columns = format!("tc.{first}_id, tc.{first}_template, tc.{first}_property, tc.{first}_type, tc.{second}_id, tc.{second}_template, tc.{second}_property, tc.{second}_type, tc.truncated");
        // a connection is answered if the principal may see the records of both its ends; the walk itself goes through every
        // record, and says that it was cut whoever asks
        let visible = if self.inner.readers.contains(principal) {
            "TRUE".to_string()
        } else {
            let end = |end: &str| {
                format!(
                    "EXISTS (SELECT 1 FROM record_index ri LEFT JOIN access_control ac ON ac.record = ri.id AND ac.authorized = $1::text \
                     WHERE ri.key = tc.{end}_id AND ri.table_name = tc.{end}_template AND ri.principal IS NOT NULL AND (ri.principal = $1::text OR ac.record IS NOT NULL))"
                )
            };
            format!("({} AND {})", end("in"), end("out"))
        };
        let mut connection = self.inner.pool.get().await?;
        let rows = match walk {
            Walk::Slice(to) => {
                let (to_table, to_column) = self.table(to)?;
                let sql = format!(
                    "SELECT DISTINCT {columns}, {visible} AND $1::text IS NOT NULL FROM slice_traversal_star_typed($2::int, $3::text, $4::text, $5::int, $6::text, $7::text, $8::int[], $9::int, $10::int) AS tc"
                );
                connection.query(&sql, &[&principal, &from.id, &table, &column, &to.id, &to_table, &to_column, &bounds.relations, &bounds.max_depth, &bounds.max_nodes]).await?
            }
            Walk::Backward | Walk::Forward => {
                let function = if matches!(walk, Walk::Forward) { "forward_traversal_star_typed" } else { "backwardtraversal_star_typed" };
                let sql = format!("SELECT DISTINCT {columns}, {visible} AND $1::text IS NOT NULL FROM {function}($2::int, $3::text, $4::text, $5::int[], $6::int, $7::int) AS tc");
                connection.query(&sql, &[&principal, &from.id, &table, &column, &bounds.relations, &bounds.max_depth, &bounds.max_nodes]).await?
            }
        };
        let full = |table: Option<String>| table.and_then(|t| self.inner.by_table.get(&t).cloned());
        let mut truncated = false;
        let mut edges = Vec::new();
        for row in &rows {
            truncated |= row.get::<_, Option<bool>>(8).unwrap_or(false);
            if !row.get::<_, Option<bool>>(9).unwrap_or(false) {
                continue;
            }
            if let (Some(in_id), Some(out_id)) = (row.get::<_, Option<i32>>(0), row.get::<_, Option<i32>>(4)) {
                edges.push(Edge { in_id, in_template: full(row.get(1)), in_property: row.get(2), in_type: row.get(3), out_id, out_template: full(row.get(5)), out_property: row.get(6), out_type: row.get(7) });
            }
        }
        edges.sort();
        Ok(Traversal { edges, truncated })
    }

    /// From a node, backward: the records that it was derived from, and those that they were derived from, to the bounds.
    pub async fn backward(&self, from: &Node, bounds: &Bounds, principal: &str) -> Result<Traversal> {
        self.walk(from, Walk::Backward, bounds, principal).await
    }

    /// From a node, forward: the records that were derived from it.
    pub async fn forward(&self, from: &Node, bounds: &Bounds, principal: &str) -> Result<Traversal> {
        self.walk(from, Walk::Forward, bounds, principal).await
    }

    /// The connections that are both forward of a node and backward of another: what lies between the two.
    pub async fn slice(&self, upstream: &Node, downstream: &Node, bounds: &Bounds, principal: &str) -> Result<Traversal> {
        self.walk(upstream, Walk::Slice(downstream), bounds, principal).await
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_name_of_an_index_is_the_java_service_s() {
        assert_eq!(sha1_hex(b"abc"), "a9993e364706816aba3e25717850c26c9cd0d89d");
        assert_eq!(sha1_hex(b""), "da39a3ee5e6b4b0d3255bfef95601890afd80709");
        assert_eq!(sha1_hex(&[b'a'; 200]).len(), 40);
        assert_eq!(index_name("plead_approving", None), "ix_traversal_plead_approving");
        assert_eq!(index_name("plead_approving", Some("pipeline")), "ix_traversal_plead_approving__pipeline");
        let long = index_name("a_template_with_a_very_long_name_indeed", Some("and_a_column_with_a_long_name_too"));
        assert_eq!(long.len(), 63);
        assert!(long.starts_with("ix_traversal_a_template_with_a_very_long_name_indeed__") && long.as_bytes()[54] == b'_');
        assert_ne!(long, index_name("a_template_with_a_very_long_name_indeed", Some("and_a_column_with_a_long_name_two")));
    }
}
