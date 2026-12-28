//! Records as PROV documents, made by the builders that the template compiler generates with the catalogue's crate.
//!
//! The document of a record is made from the values that the store answers to the principal who asks, so access is that of every
//! other reading. As in the Java service, it is a merged document, of one record or of the elements of a composite; and a record
//! that is not there, or that the principal may not see, gives a document without statements.

use crate::http::{Request, Response};
use crate::{bad, drawing, Config, Server};
use prov_model::dot::{self, Layout};
use prov_model::{jsonld, merge, provn, Context, Document, DocumentError, Documents, QualifiedName};
use provstore::Record;
use serde::Deserialize;
use serde_json::json;
use std::sync::Arc;

/// How a document is written.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Format {
    Provn,
    Jsonld,
    Svg,
    /// The drawings of Java's formats `qualified.svg` and `qualified-inv.svg`, which only an address asks for
    QualifiedSvg,
    QualifiedInvalidationSvg,
}

impl Format {
    /// How a drawing is laid out; none for what is not one.
    pub fn layout(self) -> Option<Layout> {
        match self {
            Format::Provn | Format::Jsonld => None,
            Format::Svg => Some(Layout::Plain),
            Format::QualifiedSvg => Some(Layout::Qualified),
            Format::QualifiedInvalidationSvg => Some(Layout::QualifiedInvalidation),
        }
    }

    /// From the extension of an address.
    pub fn of_extension(extension: &str) -> Option<Format> {
        match extension {
            "provn" => Some(Format::Provn),
            "jsonld" => Some(Format::Jsonld),
            "svg" => Some(Format::Svg),
            "qualified.svg" => Some(Format::QualifiedSvg),
            "qualified-inv.svg" => Some(Format::QualifiedInvalidationSvg),
            _ => None,
        }
    }

    /// From the types that a request accepts: the one of the three that it names with the greatest weight (`q`), and among equals the first
    /// of PROV-N, PROV-JSONLD and a drawing, as in the Java service. When it names none of them but has a wildcard that takes one: a drawing
    /// if it names HTML, as a browser does, and else PROV-JSONLD. None if it takes none of them.
    pub fn accepted(accept: Option<&str>) -> Option<Format> {
        const ALL: [Format; 3] = [Format::Provn, Format::Jsonld, Format::Svg];
        let weighed = accept.unwrap_or("").split(',').map(|range| {
            let mut parts = range.split(';').map(|part| part.trim().to_lowercase());
            let media_type = parts.next().unwrap_or_default();
            (media_type, parts.find_map(|part| part.strip_prefix("q=").map(|q| q.trim().parse::<f32>().unwrap_or(1.0))).unwrap_or(1.0))
        });
        let types: Vec<(String, f32)> = weighed.filter(|(media_type, _)| !media_type.is_empty()).collect();
        if types.is_empty() {
            return Some(Format::Jsonld);
        }
        let weight = |media_type: &str| types.iter().find(|(t, _)| t == media_type).map(|(_, q)| *q).filter(|q| *q > 0.0);
        let mut named: Option<(Format, f32)> = None;
        for format in ALL {
            if let Some(q) = weight(format.plain_type()).filter(|q| named.map_or(true, |(_, best)| *q > best)) {
                named = Some((format, q));
            }
        }
        let takes = |media_type: &str| types.iter().any(|(t, q)| *q > 0.0 && (t == "*/*" || t.strip_suffix('*').is_some_and(|family| family.ends_with('/') && media_type.starts_with(family))));
        match named {
            Some((format, _)) => Some(format),
            None if ALL.iter().any(|format| takes(format.plain_type())) => Some(if weight("text/html").is_some() { Format::Svg } else { Format::Jsonld }),
            None => None,
        }
    }

    /// The type of the answer. PROV-N says its character set, as its recommendation asks.
    pub fn media_type(self) -> &'static str {
        match self {
            Format::Provn => "text/provenance-notation;charset=UTF-8",
            other => other.plain_type(),
        }
    }

    fn plain_type(self) -> &'static str {
        match self {
            Format::Provn => "text/provenance-notation",
            Format::Jsonld => "application/ld+json",
            Format::Svg | Format::QualifiedSvg | Format::QualifiedInvalidationSvg => "image/svg+xml",
        }
    }
}

/// The builders of a catalogue, and what an expansion depends on beside the values of a record.
#[derive(Clone)]
pub struct Maker {
    builders: Arc<dyn Documents>,
    context: Arc<Context>,
}

/// Why no document was made: the record, by its template and identifier, and the reason. It holds no value.
#[derive(Debug)]
pub struct NotMade {
    template: String,
    id: i32,
    reason: DocumentError,
}

impl Maker {
    pub fn new(builders: Arc<dyn Documents>, config: &Config) -> Maker {
        Maker { builders, context: Arc::new(Context::new(&config.prov_api)) }
    }

    /// The document of some records, merged as the Java service does, of one record too.
    pub fn document(&self, records: &[Record]) -> Result<Document, NotMade> {
        let documents = records.iter().map(|record| self.builders.document(&record.template, &record.values, &self.context).map_err(|reason| NotMade { template: record.template.clone(), id: record.id, reason }));
        Ok(merge(&documents.collect::<Result<Vec<_>, _>>()?))
    }

    /// The names that a variable gives in some records, each once.
    fn names<'a>(&self, of: impl Iterator<Item = (&'a Record, &'a str)>) -> Result<Vec<QualifiedName>, NotMade> {
        let mut names = Vec::new();
        for (record, variable) in of {
            let name = self.builders.name(&record.template, &record.values, variable, &self.context).map_err(|reason| NotMade { template: record.template.clone(), id: record.id, reason })?;
            names.extend(name.filter(|name| !names.contains(name)));
        }
        Ok(names)
    }
}

/// What a document is asked of: everything, or the nodes that variables name: one variable of every record, or one for each record.
pub(crate) enum Part {
    All,
    Variable(String),
    Variables(Vec<String>),
}

/// The records of a list, as the Java service is asked for them.
#[derive(Deserialize)]
struct Keys {
    key: Vec<Key>,
}

#[derive(Deserialize)]
struct Key {
    #[serde(rename = "isA")]
    template: String,
    #[serde(rename = "ID")]
    id: i32,
}

/// The records that mention a node, of which its document is made, at most: the Java service's number.
const LIVE_RECORDS: i64 = 30;

impl Server {
    /// `GET /template/{template}/{id}.{extension}`, for a document.
    pub(crate) async fn document(&self, template: &str, id: i32, extension: &str, principal: &str) -> provstore::Result<Response> {
        let format = match self.format(extension) {
            Ok(format) => format,
            Err(response) => return Ok(response),
        };
        let records = self.store.get(template, id, principal).await?.map(|read| read.records).unwrap_or_default();
        Ok(self.written(records, format, Part::All).await)
    }

    /// `POST /templates.{extension}`: the document of a list of records. Those that are not there, or not readable, are left out.
    pub(crate) async fn documents_of(&self, request: &Request, extension: &str, principal: &str) -> provstore::Result<Response> {
        let format = match self.format(extension) {
            Ok(format) => format,
            Err(response) => return Ok(response),
        };
        let keys: Keys = match request.json().and_then(|json| serde_json::from_value(json).map_err(|e| e.to_string())) {
            Ok(keys) => keys,
            Err(message) => return Ok(bad(format!("a list of records is {{\"key\": [{{\"isA\": template, \"ID\": identifier}}]}}: {message}"))),
        };
        let mut records = Vec::new();
        for key in &keys.key {
            records.extend(self.store.get(&key.template, key.id, principal).await?.into_iter().flat_map(|read| read.records));
        }
        Ok(self.written(records, format, Part::All).await)
    }

    /// `GET /template/{template}/{id}/{variable}[.{extension}]`: the node that a variable names.
    pub(crate) async fn node_of_variable(&self, request: &Request, template: &str, id: i32, variable: &str, principal: &str) -> provstore::Result<Response> {
        let (variable, format) = match self.format_of(request, variable) {
            Ok(both) => both,
            Err(response) => return Ok(response),
        };
        let records = self.store.get(template, id, principal).await?.map(|read| read.records).unwrap_or_default();
        Ok(self.written(records, format, Part::Variable(variable.to_string())).await)
    }

    /// `GET /live/{relation}/{id}[.{extension}]`: a node, from the records that mention it. This is the address that the names of a
    /// document lead to.
    pub(crate) async fn live(&self, request: &Request, relation: &str, id: &str, principal: &str) -> provstore::Result<Response> {
        let (id, format) = match self.format_of(request, id) {
            Ok(both) => both,
            Err(response) => return Ok(response),
        };
        let Ok(id) = id.parse::<i32>() else { return Ok(Response::text(404, "not found")) };
        let (mut records, mut variables) = (Vec::new(), Vec::new());
        for entry in self.store.mentioning(relation, id, Some(LIVE_RECORDS), principal).await? {
            let template = self.store.catalogue().templates.iter().find(|(_, template)| template.name() == entry.table_name).map(|(fqn, _)| fqn);
            let (Some(template), Some(variable)) = (template, entry.property) else { continue };
            for record in self.store.get(template, entry.key, principal).await?.into_iter().flat_map(|read| read.records) {
                records.push(record);
                variables.push(variable.clone());
            }
        }
        Ok(self.written(records, format, Part::Variables(variables)).await)
    }

    /// The last part of an address without its extension, and the format: the extension's, or else what the request accepts.
    fn format_of<'a>(&self, request: &Request, last: &'a str) -> Result<(&'a str, Format), Response> {
        match last.split_once('.') {
            Some((name, extension)) => Ok((name, self.format(extension)?)),
            None => match Format::accepted(request.header("accept")) {
                Some(format) => Ok((last, self.writes(format)?)),
                None => Err(Response::json(406, &json!({"error": "not acceptable", "message": "a document is written as text/provenance-notation, application/ld+json or image/svg+xml"}))),
            },
        }
    }

    /// The format that an extension names, if this server writes it.
    pub(crate) fn format(&self, extension: &str) -> Result<Format, Response> {
        match Format::of_extension(extension) {
            None if self.documents.is_some() => Err(bad(format!("unknown extension {extension}"))),
            None => Err(unsupported(&format!("this server answers a record as csv, not as {extension}"))),
            Some(format) => self.writes(format),
        }
    }

    fn writes(&self, format: Format) -> Result<Format, Response> {
        if self.documents.is_none() {
            return Err(unsupported("this server answers a record as csv, not as a document: it was not built for a catalogue"));
        }
        if format.layout().is_some() && self.dot.is_none() {
            return Err(unsupported("this server draws no document: it was started without the program dot of Graphviz"));
        }
        Ok(format)
    }

    /// The answer that is a document: made of these records, of which the part asked for is kept. The work is done on a thread for
    /// long work, so that a large document does not hold the other requests; Graphviz is another program.
    pub(crate) async fn written(&self, records: Vec<Record>, format: Format, part: Part) -> Response {
        let maker = self.documents.clone().expect("a format is only given by a server that makes documents");
        let made = tokio::task::spawn_blocking(move || {
            let mut document = maker.document(&records)?;
            let names = match &part {
                Part::All => None,
                Part::Variable(variable) => Some(maker.names(records.iter().map(|record| (record, variable.as_str())))?),
                Part::Variables(variables) => Some(maker.names(records.iter().zip(variables.iter().map(String::as_str)))?),
            };
            if let Some(names) = names {
                document = document.select(&names);
            }
            Ok(match (format, format.layout()) {
                (_, Some(layout)) => dot::write_as(&document, layout, Some(layout.longest_value())),
                (Format::Provn, _) => provn::write(&document),
                _ => Ok(jsonld::write(&document)),
            })
        });
        match made.await {
            Ok(Ok(Ok(text))) if format.layout().is_some() => match self.dot.as_ref().expect("a format is only given if it is written").svg(text).await {
                Ok(drawing) => Response::new(200, format.media_type(), drawing),
                Err(drawing::Failure::TooLong(seconds)) => {
                    log::warn!("a document was not drawn in {seconds} s: Graphviz was stopped");
                    Response::json(504, &json!({"error": "no drawing", "message": format!("the document was not drawn in {seconds} s; it can be read as provn or jsonld")}))
                }
                Err(drawing::Failure::Refused(reason)) => not_made(&reason),
            },
            Ok(Ok(Ok(text))) => Response::new(200, format.media_type(), text.into_bytes()),
            Ok(Ok(Err(error))) => not_made(&error.to_string()),
            Ok(Err(NotMade { reason: reason @ DocumentError::NotAName(_), .. })) => bad(reason.to_string()),
            Ok(Err(error)) => {
                log::warn!("{}/{} has no document: {}", error.template, error.id, error.reason);
                Response::json(500, &json!({"error": "no document", "template": error.template, "id": error.id, "message": error.reason.to_string()}))
            }
            Err(_) => not_made("the document could not be made"),
        }
    }
}

fn unsupported(message: &str) -> Response {
    Response::json(501, &json!({"error": "unsupported", "message": message}))
}

/// A document that failed for another reason than the values of a record.
fn not_made(message: &str) -> Response {
    log::warn!("a document was not written: {message}");
    Response::json(500, &json!({"error": "no document", "message": message}))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_format_is_chosen_as_the_java_service_does() {
        for (accept, format) in [
            (None, Some(Format::Jsonld)),
            (Some(""), Some(Format::Jsonld)),
            (Some("*/*"), Some(Format::Jsonld)),
            (Some("text/plain, image/*"), Some(Format::Jsonld)),
            (Some("text/provenance-notation"), Some(Format::Provn)),
            (Some("application/ld+json, text/provenance-notation"), Some(Format::Provn)),
            (Some("application/ld+json, text/provenance-notation;q=0.1"), Some(Format::Jsonld)),
            (Some("text/provenance-notation;q=0.5 , image/svg+xml; q=0.8"), Some(Format::Svg)),
            (Some("text/provenance-notation;q=0"), None),
            (Some("image/svg+xml, Application/LD+json"), Some(Format::Jsonld)),
            (Some("image/svg+xml"), Some(Format::Svg)),
            (Some("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"), Some(Format::Svg)),
            (Some("text/html"), None),
            (Some("application/json, text/plain"), None),
            (Some("audio/*"), None),
        ] {
            assert_eq!(Format::accepted(accept), format, "{accept:?}");
        }
    }

    #[test]
    fn a_layout_is_asked_for_by_the_extension() {
        for (extension, layout) in [("svg", Some(Layout::Plain)), ("qualified.svg", Some(Layout::Qualified)), ("qualified-inv.svg", Some(Layout::QualifiedInvalidation)), ("provn", None)] {
            assert_eq!(Format::of_extension(extension).unwrap().layout(), layout, "{extension}");
        }
        assert_eq!(Format::of_extension("qualified"), None);
        assert_eq!(Format::of_extension("qualified.provn"), None);
    }
}
