//! Records as PROV documents, made by the builders that the template compiler generates with the catalogue's crate.
//!
//! The document of a record is made from the values that the store answers to the principal who asks, so access is that of every
//! other reading. As in the Java service, it is a merged document, of one record or of the elements of a composite; and a record
//! that is not there, or that the principal may not see, gives a document without statements.

use crate::http::Response;
use crate::{bad, Config, Server};
use prov_model::{jsonld, merge, provn, Context, Document, DocumentError, Documents};
use provstore::Record;
use serde_json::json;
use std::sync::Arc;

/// How a document is written.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Format {
    Provn,
    Jsonld,
    Svg,
}

impl Format {
    /// From the extension of an address.
    pub fn of_extension(extension: &str) -> Option<Format> {
        match extension {
            "provn" => Some(Format::Provn),
            "jsonld" => Some(Format::Jsonld),
            "svg" => Some(Format::Svg),
            _ => None,
        }
    }

    pub fn media_type(self) -> &'static str {
        match self {
            Format::Provn => "text/provenance-notation",
            Format::Jsonld => "application/ld+json",
            Format::Svg => "image/svg+xml",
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
}

impl Server {
    /// `GET /template/{template}/{id}.{extension}`, for a document.
    pub(crate) async fn document(&self, template: &str, id: i32, extension: &str, principal: &str) -> provstore::Result<Response> {
        let format = match self.format(extension) {
            Ok(format) => format,
            Err(response) => return Ok(response),
        };
        let records = self.store.get(template, id, principal).await?.map(|read| read.records).unwrap_or_default();
        Ok(self.written(records, format, |document| document).await)
    }

    /// The format that an extension names, if this server writes it.
    pub(crate) fn format(&self, extension: &str) -> Result<Format, Response> {
        let unsupported = |message: String| Err(Response::json(501, &json!({"error": "unsupported", "message": message})));
        if self.documents.is_none() {
            return unsupported(format!("this server answers a record as csv, not as {extension}: it was not built for a catalogue"));
        }
        match Format::of_extension(extension) {
            Some(Format::Svg) => unsupported("this server draws no document".into()),
            Some(format) => Ok(format),
            None => Err(bad(format!("unknown extension {extension}"))),
        }
    }

    /// The answer that is a document: made of these records, of which `select` keeps what was asked. The work is done on a thread for
    /// long work, so that a large document does not hold the other requests.
    pub(crate) async fn written(&self, records: Vec<Record>, format: Format, select: impl FnOnce(Document) -> Document + Send + 'static) -> Response {
        let maker = self.documents.clone().expect("a format is only given by a server that makes documents");
        let made = tokio::task::spawn_blocking(move || {
            maker.document(&records).map(select).map(|document| match format {
                Format::Jsonld => Ok(jsonld::write(&document)),
                _ => provn::write(&document),
            })
        });
        match made.await {
            Ok(Ok(Ok(text))) => Response::new(200, format.media_type(), text.into_bytes()),
            Ok(Ok(Err(error))) => not_made(&error.to_string()),
            Ok(Err(error)) => {
                log::warn!("{}/{} has no document: {}", error.template, error.id, error.reason);
                Response::json(500, &json!({"error": "no document", "template": error.template, "id": error.id, "message": error.reason.to_string()}))
            }
            Err(_) => not_made("the document could not be made"),
        }
    }
}

/// A document that failed for another reason than the values of a record.
fn not_made(message: &str) -> Response {
    log::warn!("a document was not written: {message}");
    Response::json(500, &json!({"error": "no document", "message": message}))
}
