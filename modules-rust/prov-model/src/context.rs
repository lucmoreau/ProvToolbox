use crate::model::QualifiedName;
use std::collections::BTreeMap;
use std::fmt;

type Identifiers = Box<dyn Fn() -> String + Send + Sync>;

/// What an expansion depends on, beside the values of the record: the variables of the templates' prefixes, and where new identifiers come from
pub struct Context {
    variables: BTreeMap<String, String>,
    identifiers: Identifiers,
}

impl fmt::Debug for Context {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Context").field("variables", &self.variables).finish_non_exhaustive()
    }
}

impl Context {
    /// The context of a service: `prov_api` is what `${PROV_API}` stands for, the address at which its nodes are found
    pub fn new(prov_api: &str) -> Self {
        Context { variables: BTreeMap::from([("PROV_API".to_string(), prov_api.to_string())]), identifiers: Box::new(random_uuid) }
    }

    /// Adds a variable: `${name}` in the prefixes of a template
    pub fn with_variable(mut self, name: &str, value: &str) -> Self {
        self.variables.insert(name.to_string(), value.to_string());
        self
    }

    /// Takes new identifiers from a function instead of chance: for tests
    pub fn with_identifiers(mut self, identifiers: impl Fn() -> String + Send + Sync + 'static) -> Self {
        self.identifiers = Box::new(identifiers);
        self
    }

    /// The text with its variables replaced; one that is not defined is left as it is written, unless it has a default, `${name:-default}`
    pub fn substitute(&self, text: &str) -> String {
        let mut result = String::with_capacity(text.len());
        let mut rest = text;
        while let Some(start) = rest.find("${") {
            let Some(end) = rest[start..].find('}').map(|i| start + i) else { break };
            result.push_str(&rest[..start]);
            let inside = &rest[start + 2..end];
            let (name, default) = inside.split_once(":-").map_or((inside, None), |(name, default)| (name, Some(default)));
            result.push_str(self.variables.get(name).map(String::as_str).or(default).unwrap_or(&rest[start..=end]));
            rest = &rest[end + 1..];
        }
        result + rest
    }

    /// A new name `uuid:…`, for what a record gives no name to
    pub fn new_uuid(&self) -> QualifiedName {
        QualifiedName::new("urn:uuid:", &(self.identifiers)(), Some("uuid"))
    }
}

/// A random UUID (version 4)
fn random_uuid() -> String {
    // (declared here, for the crate libc does not have it for musl)
    extern "C" {
        fn getentropy(buffer: *mut libc::c_void, length: libc::size_t) -> libc::c_int;
    }
    let mut bytes = [0u8; 16];
    // Safety: writes at most the length given
    let failed = unsafe { getentropy(bytes.as_mut_ptr().cast(), bytes.len()) } != 0;
    assert!(!failed, "the system gives no random bytes");
    bytes[6] = bytes[6] & 0x0f | 0x40;
    bytes[8] = bytes[8] & 0x3f | 0x80;
    let hex: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
    format!("{}-{}-{}-{}-{}", &hex[..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..])
}
