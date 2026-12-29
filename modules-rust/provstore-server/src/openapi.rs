//! The description of the server's addresses (OpenAPI 3.0), for a page that shows and tries them.
//!
//! It is made from the catalogue and the configuration: the names of the templates, of the relations that can be searched and of the
//! named queries are those of this server, and an address that it would answer 501 (a document, an explanation) is left out.

use crate::{Server, TEMPLATE_JSON};
use serde_json::{json, Map, Value as Json};

fn parameter(name: &str, place: &str, schema: Json) -> Json {
    json!({"name": name, "in": place, "required": place == "path", "schema": schema})
}

/// An operation: its words, its parameters, the body that it takes, and the types of its answer.
fn operation(tag: &str, summary: &str, parameters: Vec<Json>, body: Option<(&str, Json)>, answers: &[&str]) -> Json {
    let content: Map<String, Json> = answers.iter().map(|media_type| (media_type.to_string(), json!({}))).collect();
    let mut operation = json!({"tags": [tag], "summary": summary, "parameters": parameters, "responses": {
        "200": {"description": "the answer", "content": content},
        "default": {"description": "a refusal: its status, and most often {\"error\": kind, \"message\": text}"}}});
    if let Some((media_type, schema)) = body {
        operation["requestBody"] = json!({"required": true, "content": {media_type: {"schema": schema}}});
    }
    operation
}

pub(crate) fn description(server: &Server) -> Json {
    const JSON: &str = "application/json";
    let (catalogue, config) = (server.store.catalogue(), &server.config);
    // (an enumeration may not be empty)
    let one_of = |names: Vec<String>| if names.is_empty() { json!({"type": "string"}) } else { json!({"type": "string", "enum": names}) };
    let integer = || json!({"type": "integer", "format": "int32"});
    let id = || parameter("id", "path", integer());
    let template = || parameter("template", "path", json!({"$ref": "#/components/schemas/Template"}));
    let searched = || parameter("relation", "path", json!({"$ref": "#/components/schemas/Searched"}));
    let table = || parameter("relation", "path", json!({"$ref": "#/components/schemas/Table"}));
    let count = || parameter("count", "path", integer());
    let schema = |name: &str| json!({"$ref": format!("#/components/schemas/{name}")});

    let mut paths = Map::new();
    let mut get = |path: &str, operation: Json| paths.insert(path.to_string(), json!({"get": operation}));
    get("/health", operation("server", "Whether the server and its database answer", vec![], None, &[JSON]));
    get("/template/{template}/{id}.csv", operation("records", "A record, as the line that its hash covers", vec![template(), id()], None, &["text/csv"]));
    get("/record/{template}/{id}", operation("records", "A record, with its values; for a composite, its elements", vec![template(), id()], None, &[JSON]));
    get("/hash/template/{template}/{id}", operation("records", "The hash kept for a record", vec![template(), id()], None, &[JSON]));
    get("/rehash/template/{template}/{id}", operation("records", "The hash of a record as it is now, beside the check of the one kept", vec![template(), id()], None, &[JSON]));
    get("/template/{relation}/last/{count}.json", operation("search", "The identifiers of the caller's latest records of a template", vec![table(), count()], None, &[JSON]));
    get("/template/{relation}/records/{count}.json", operation("search", "The caller's latest records of a template", vec![table(), count()], None, &[JSON]));
    get("/mentioning/{relation}/{id}", operation("search", "The records that mention a node", vec![searched(), id(), parameter("limit", "query", integer())], None, &[JSON]));
    get("/query/list-of-queries", operation("queries", "The names of the named queries", vec![], None, &[JSON]));
    if server.explainer.is_some() {
        get("/explanation/template/{template}/{id}", operation("records", "What the explainer says of a record", vec![template(), id()], None, &["*/*"]));
    }
    let formats: Vec<(&str, &str)> = [("provn", "text/provenance-notation"), ("jsonld", "application/ld+json"), ("svg", "image/svg+xml"), ("qualified.svg", "image/svg+xml"), ("qualified-inv.svg", "image/svg+xml")]
        .into_iter()
        .filter(|(extension, _)| server.documents.is_some() && (!extension.ends_with("svg") || server.dot.is_some()))
        .collect();
    for (extension, media_type) in &formats {
        get(&format!("/template/{{template}}/{{id}}.{extension}"), operation("documents", "A record as a PROV document", vec![template(), id()], None, &[media_type]));
        let variable = parameter("variable", "path", json!({"type": "string"}));
        get(&format!("/template/{{template}}/{{id}}/{{variable}}.{extension}"), operation("documents", "The node that a variable of a record names", vec![template(), id(), variable], None, &[media_type]));
        get(&format!("/live/{{relation}}/{{id}}.{extension}"), operation("documents", "A node, from the records that mention it", vec![searched(), id()], None, &[media_type]));
    }

    let mut post = |path: &str, operation: Json| paths.insert(path.to_string(), json!({"post": operation}));
    let mut record = operation("records", "Records one record, or several", vec![], Some((TEMPLATE_JSON, schema("Submission"))), &[TEMPLATE_JSON]);
    record["parameters"] = json!([
        {"name": "Idempotency-Key", "in": "header", "required": false, "schema": {"type": "string"}, "description": "for one record: sent again under the same key, it is not recorded again"},
        {"name": "Accept-PROV-hash", "in": "header", "required": false, "schema": {"type": "string"}, "description": "SHA3-512: the answer has the hash of each record"}]);
    post("/statements", record);
    post("/templates/records", operation("search", "The records that have a node of a relation, the latest first", vec![], Some((JSON, schema("Search"))), &["text/csv"]));
    for (extension, media_type) in &formats {
        post(&format!("/templates.{extension}"), operation("documents", "Several records, merged in one PROV document", vec![], Some((JSON, schema("Records"))), &[media_type]));
    }
    post("/query/{name}/post", operation("queries", "The answer to a named query; its parameters are a JSON object", vec![parameter("name", "path", one_of(server.store.queries()))], Some((JSON, json!({"type": "object"}))), &[JSON]));
    for (direction, words) in [("backward", "What a node was made from"), ("forward", "What was made from a node")] {
        post(&format!("/traversal/{direction}"), operation("traversals", words, vec![], Some((JSON, schema("Walk"))), &[JSON]));
    }
    post("/traversal/slice", operation("traversals", "What lies between two nodes", vec![], Some((JSON, schema("Slice"))), &[JSON]));

    let bound = |value: i32| json!({"type": "integer", "nullable": true, "default": value});
    let relations = json!({"type": "array", "nullable": true, "items": {"type": "string", "enum": provstore::traversal::KINDS}, "default": ["wasDerivedFrom"]});
    let mut description = json!({
        "openapi": "3.0.3",
        "info": {"title": catalogue.name.as_deref().map_or("provenance store".to_string(), |name| format!("provenance store: {name}")), "version": env!("CARGO_PKG_VERSION")},
        "servers": [{"url": match format!("{}{}", config.public_url, config.path_prefix) { url if url.is_empty() => "/".to_string(), url => url }}],
        "paths": paths,
        "components": {"schemas": {
            "Template": one_of(catalogue.templates.keys().cloned().collect()),
            "Table": one_of(catalogue.templates.values().filter(|t| matches!(t, provstore_api::descriptor::Template::Simple(_))).map(|t| t.name().to_string()).collect()),
            "Searched": one_of(catalogue.search.clone()),
            "Record": {"type": "object", "required": ["isA"], "properties": {"isA": schema("Template")}, "additionalProperties": true},
            "Submission": {"oneOf": [schema("Record"), {"type": "array", "items": schema("Record")}]},
            "Records": {"type": "object", "properties": {"key": {"type": "array", "items": {"type": "object", "properties": {"isA": schema("Template"), "ID": integer()}}}}},
            "Search": {"type": "object", "required": ["base_relation"], "properties": {"base_relation": schema("Searched"), "from_date": {"type": "string"}, "to_date": {"type": "string"}, "limit": integer()}},
            "Node": {"type": "object", "required": ["template", "id", "property"], "properties": {"template": schema("Template"), "id": integer(), "property": {"type": "string"}}},
            "Walk": {"type": "object", "required": ["from"], "properties": {"from": schema("Node"), "relations": relations.clone(), "max_depth": bound(100), "max_nodes": bound(2000)}},
            "Slice": {"type": "object", "required": ["from", "to"], "properties": {"from": schema("Node"), "to": schema("Node"), "relations": relations, "max_depth": bound(100), "max_nodes": bound(2000)}}
        }}
    });
    for mounted in &server.extensions {
        for (place, added) in [("/paths", &mounted.description.paths), ("/components/schemas", &mounted.description.schemas)] {
            if let Some(Json::Object(all)) = description.pointer_mut(place) {
                all.extend(added.clone());
            }
        }
    }
    if server.bearer.is_some() {
        description["components"]["securitySchemes"] = json!({"bearer": {"type": "http", "scheme": "bearer", "bearerFormat": "JWT"}});
        description["security"] = json!([{"bearer": []}]);
        if let Some(signin) = &server.signin {
            description["components"]["securitySchemes"]["session"] = json!({"type": "apiKey", "in": "cookie", "name": signin.cookie_name()});
            description["security"] = json!([{"bearer": []}, {"session": []}]);
        }
    }
    description
}
