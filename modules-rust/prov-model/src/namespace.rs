use crate::error::ModelError;
use crate::java::{HashMap, Hashtable};
use crate::model::{AttributeKind, Item, Kind, QualifiedName, Statement};
use crate::{PROV_NS, XSD_NS};
use std::sync::Arc;

/// A map of strings of Java: a `Hashtable` in a new namespace, a `HashMap` in a copy
#[derive(Clone, Debug)]
enum Table {
    Hashtable(Hashtable),
    HashMap(HashMap<String, String>),
}

impl Default for Table {
    fn default() -> Self {
        Table::Hashtable(Hashtable::default())
    }
}

impl Table {
    fn get(&self, key: &str) -> Option<&String> {
        match self {
            Table::Hashtable(table) => table.get(key),
            Table::HashMap(map) => map.get(&key.to_string()),
        }
    }

    fn insert(&mut self, key: &str, value: &str) {
        match self {
            Table::Hashtable(table) => table.insert(key, value),
            Table::HashMap(map) => map.insert(key.to_string(), value.to_string()),
        }
    }

    fn entries(&self) -> Vec<(String, String)> {
        match self {
            Table::Hashtable(table) => table.iter().map(|(k, v)| (k.clone(), v.clone())).collect(),
            Table::HashMap(map) => map.iter().map(|(k, v)| (k.clone(), v.clone())).collect(),
        }
    }

    fn copy(&self) -> Table {
        Table::HashMap(HashMap::copy_of(self.entries()))
    }
}

/// The prefixes that a document or a bundle declares
#[derive(Clone, Debug, Default)]
pub struct Namespace {
    /// prefix to namespace
    prefixes: Table,
    /// namespace to the first prefix that stood for it
    namespaces: Table,
    default: Option<String>,
    /// how many prefixes `pre_…` were made
    made: usize,
    pub(crate) parent: Option<Arc<Namespace>>,
}

impl Namespace {
    pub fn new() -> Self {
        Self::default()
    }

    /// `new Namespace(other)`: the same declarations, in tables of another kind, whose order differs
    pub(crate) fn copy(&self) -> Self {
        Namespace { prefixes: self.prefixes.copy(), namespaces: self.namespaces.copy(), default: self.default.clone(), made: 0, parent: None }
    }

    /// Declares a prefix, or the default namespace. If it stands for something already, a prefix `pre_0`, `pre_1`… is made for the
    /// namespace, unless one stands for it.
    pub fn register(&mut self, prefix: Option<&str>, namespace: &str) {
        match prefix {
            None | Some("") if self.default.is_none() => self.default = Some(namespace.to_string()),
            Some(prefix) if !prefix.is_empty() && self.prefixes.get(prefix).is_none() => self.declare(prefix, namespace),
            _ => {
                while self.namespaces.get(namespace).is_none() {
                    let prefix = format!("pre_{}", self.made);
                    self.made += 1;
                    if self.prefixes.get(&prefix).is_none() {
                        self.declare(&prefix, namespace);
                    }
                }
            }
        }
    }

    fn declare(&mut self, prefix: &str, namespace: &str) {
        self.prefixes.insert(prefix, namespace);
        if self.namespaces.get(namespace).is_none() {
            self.namespaces.insert(namespace, prefix);
        }
    }

    pub fn default_namespace(&self) -> Option<&str> {
        self.default.as_deref()
    }

    pub fn declares(&self, prefix: &str) -> bool {
        self.prefixes.get(prefix).is_some()
    }

    /// The prefixes and their namespaces, in Java's order
    pub(crate) fn prefixes(&self) -> Vec<(String, String)> {
        self.prefixes.entries()
    }

    /// The name that `prefix:local` stands for: what is after the first colon is local, and is taken as it is
    pub fn parse(&self, name: &str) -> Result<QualifiedName, ModelError> {
        self.parse_as(name, |local| local.to_string())
    }

    /// The same, for a local part that is not escaped yet
    pub fn parse_unescaped(&self, name: &str) -> Result<QualifiedName, ModelError> {
        self.parse_as(name, escape_local_name)
    }

    fn parse_as(&self, name: &str, local: impl Fn(&str) -> String) -> Result<QualifiedName, ModelError> {
        match name.split_once(':') {
            // as in Java, a name without prefix is not escaped
            None => self.default.as_ref().map(|namespace| QualifiedName::new(namespace, name, None)).ok_or(ModelError::NoDefaultNamespace),
            Some((prefix, rest)) => self.prefixes.get(prefix).map(|namespace| QualifiedName::new(namespace, &local(rest), Some(prefix))).ok_or(ModelError::UnknownPrefix),
        }
    }

    /// How a name is written where these declarations hold
    pub fn write(&self, name: &QualifiedName) -> Result<String, ModelError> {
        if self.default.as_deref() == Some(&*name.namespace) {
            return Ok(name.local.to_string());
        }
        match (self.namespaces.get(&name.namespace), &self.parent) {
            (Some(prefix), _) => Ok(format!("{prefix}:{}", name.local)),
            (None, Some(parent)) => parent.write(name),
            (None, None) => Err(ModelError::UndeclaredNamespace),
        }
    }

    /// The declarations that the names of `items` need. The order of the visit decides which namespace keeps a prefix that two of them use.
    pub(crate) fn gathered(items: &[Item]) -> Self {
        let mut result = Namespace::new();
        result.declare("prov", PROV_NS);
        result.declare("xsd", XSD_NS);
        for item in items {
            match item {
                Item::Statement(statement) => result.gather(statement),
                Item::Bundle(bundle) => {
                    result.gather_name(&bundle.id);
                    bundle.statements.iter().for_each(|statement| result.gather(statement));
                }
            }
        }
        result
    }

    fn gather_name(&mut self, name: &QualifiedName) {
        self.register(name.prefix.as_deref(), &name.namespace)
    }

    fn gather(&mut self, statement: &Statement) {
        use AttributeKind::*;
        let arguments = &statement.arguments;
        statement.id.iter().for_each(|name| self.gather_name(name));
        let visited: Vec<&Option<QualifiedName>> = match statement.kind {
            Kind::Used | Kind::SpecializationOf | Kind::QualifiedSpecializationOf => vec![&arguments[1], &arguments[0]],
            Kind::WasStartedBy | Kind::WasEndedBy => vec![&arguments[0], &arguments[2], &arguments[1]],
            _ => arguments.iter().collect(),
        };
        visited.into_iter().flatten().for_each(|name| self.gather_name(name));
        let kinds = match statement.kind {
            Kind::WasAssociatedWith | Kind::WasInvalidatedBy | Kind::Used | Kind::WasGeneratedBy => [Location, Role, Type, Value, Other],
            Kind::WasStartedBy | Kind::WasEndedBy => [Location, Type, Role, Value, Other],
            _ => [Location, Type, Value, Role, Other],
        };
        for attribute in statement.attributes.in_order(&kinds) {
            self.gather_name(&attribute.datatype);
            if attribute.kind == Other {
                self.gather_name(&attribute.element);
            }
            if let crate::Value::Name(name) = &attribute.value {
                self.gather_name(name);
            }
        }
    }
}

/// `QualifiedNameUtils.escapeProvLocalName`: the characters that PROV-N does not take in a local name
pub fn escape_local_name(local: &str) -> String {
    if local == "-" {
        return "\\-".to_string();
    }
    let mut result = String::with_capacity(local.len());
    for c in local.chars() {
        match c {
            '=' | '\'' | '(' | ')' | ',' | ':' | ';' | '[' | ']' => result.extend(['\\', c]),
            '<' => result.push_str("%3C"),
            '>' => result.push_str("%3E"),
            '\\' => result.push_str("%5C"),
            // UnicodeEscaper.outsideOf(32, 0xFFFF)
            c if (c as u32) < 32 || (c as u32) > 0xffff => result.push_str(&format!("\\u{:04X}", c as u32)),
            c => result.push(c),
        }
    }
    if result.ends_with('.') {
        result.pop();
        result.push_str("\\.");
    } else if result.starts_with('.') {
        result.insert(0, '\\');
    }
    result
}
/// `unescapeProvLocalName`: the local part of a name without the escapes of PROV-N; an error for a `\u` that four hexadecimal digits do not follow
pub(crate) fn unescape_local_name(local: &str) -> Result<String, ModelError> {
    let mut result: Vec<u16> = Vec::with_capacity(local.len());
    let mut rest = local;
    while let Some(c) = rest.chars().next() {
        let escaped = match rest.as_bytes() {
            [b'\\', c @ (b'=' | b'\'' | b'(' | b')' | b',' | b'-' | b':' | b';' | b'[' | b']' | b'.'), ..] => Some((u16::from(*c), 2)),
            [b'%', b'3', b'C' | b'c', ..] => Some((u16::from(b'<'), 3)),
            [b'%', b'3', b'E' | b'e', ..] => Some((u16::from(b'>'), 3)),
            [b'%', b'5', b'C' | b'c', ..] => Some((u16::from(b'\\'), 3)),
            [b'\\', b'u', ..] => {
                let digits = rest[1..].trim_start_matches('u');
                let digits = digits.strip_prefix('+').unwrap_or(digits);
                let four = digits.get(..4).filter(|four| four.bytes().all(|b| b.is_ascii_hexdigit())).ok_or(ModelError::NotAnEscape)?;
                Some((u16::from_str_radix(four, 16).map_err(|_| ModelError::NotAnEscape)?, rest.len() - digits.len() + 4))
            }
            _ => None,
        };
        let length = match escaped {
            Some((unit, length)) => {
                result.push(unit);
                length
            }
            None => {
                result.extend_from_slice(c.encode_utf16(&mut [0; 2]));
                c.len_utf8()
            }
        };
        rest = &rest[length..];
    }
    // (half of a pair is written ? by Java)
    Ok(char::decode_utf16(result).map(|c| c.unwrap_or('?')).collect())
}

