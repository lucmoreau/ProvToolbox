//! The orders of Java's hashed collections.
//!
//! ProvToolbox writes prefixes and attributes in the order in which `java.util.HashMap`, `HashSet` and `Hashtable` give them. That
//! order depends on the hash of the keys, on the size of the table and on the order of insertion: these three are reproduced here,
//! as they are from JDK 19 on.

use std::collections::HashMap as Index;

/// The `hashCode()` of the Java object that a value stands for
pub trait JavaHash {
    fn java_hash(&self) -> i32;
}

/// `String.hashCode()`: over UTF-16 units
impl JavaHash for str {
    fn java_hash(&self) -> i32 {
        self.encode_utf16().fold(0i32, |h, unit| h.wrapping_mul(31).wrapping_add(unit as i32))
    }
}

impl JavaHash for String {
    fn java_hash(&self) -> i32 {
        self.as_str().java_hash()
    }
}

/// The hash of several fields, as the `HashCodeBuilder(17, 37)` of the Java beans computes it
pub fn hash_of(fields: &[i32]) -> i32 {
    fields.iter().fold(17i32, |h, field| h.wrapping_mul(37).wrapping_add(*field))
}

/// A `java.util.HashMap`: [`iter`](Self::iter) gives the entries in Java's order.
#[derive(Clone, Debug)]
pub struct HashMap<K, V> {
    entries: Vec<(K, V)>,
    /// where the entries of a hash are, for a reading that does not depend on the number of entries
    index: Index<i32, Vec<usize>>,
    /// the size of Java's table, a power of two; 0 until the first insertion
    capacity: usize,
}

impl<K: JavaHash + Eq, V> Default for HashMap<K, V> {
    fn default() -> Self {
        HashMap { entries: vec![], index: Index::new(), capacity: 0 }
    }
}

impl<K: JavaHash + Eq, V> HashMap<K, V> {
    pub fn new() -> Self {
        Self::default()
    }

    /// `new HashMap(capacity)`
    pub fn with_capacity(capacity: usize) -> Self {
        HashMap { capacity: capacity.max(1).next_power_of_two(), ..Self::default() }
    }

    /// `new HashMap(other)`, or `putAll` into a new map: the table is given its size from the number of entries
    pub fn copy_of(entries: Vec<(K, V)>) -> Self {
        let mut map = Self::with_capacity((entries.len() as f64 / 0.75).ceil() as usize);
        for (k, v) in entries {
            map.insert(k, v);
        }
        map
    }

    fn position(&self, key: &K) -> Option<usize> {
        self.index.get(&key.java_hash())?.iter().copied().find(|i| self.entries[*i].0 == *key)
    }

    pub fn get(&self, key: &K) -> Option<&V> {
        self.position(key).map(|i| &self.entries[i].1)
    }

    pub fn get_mut(&mut self, key: &K) -> Option<&mut V> {
        self.position(key).map(|i| &mut self.entries[i].1)
    }

    pub fn contains_key(&self, key: &K) -> bool {
        self.position(key).is_some()
    }

    pub fn insert(&mut self, key: K, value: V) {
        if let Some(i) = self.position(&key) {
            self.entries[i].1 = value; // the first key is kept, as in Java
            return;
        }
        if self.capacity == 0 {
            self.capacity = 16;
        }
        self.index.entry(key.java_hash()).or_default().push(self.entries.len());
        self.entries.push((key, value));
        while self.entries.len() * 4 > self.capacity * 3 {
            self.capacity *= 2;
        }
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// The entries in Java's order: by bucket, then by insertion
    pub fn iter(&self) -> impl Iterator<Item = (&K, &V)> {
        let mask = self.capacity.max(1) as u32 - 1;
        let mut order: Vec<usize> = (0..self.entries.len()).collect();
        order.sort_by_key(|i| {
            let hash = self.entries[*i].0.java_hash() as u32;
            (hash ^ (hash >> 16)) & mask
        });
        order.into_iter().map(move |i| (&self.entries[i].0, &self.entries[i].1))
    }
}

/// A `java.util.HashSet` made from a collection
#[derive(Clone, Debug)]
pub struct HashSet<K>(HashMap<K, ()>);

impl<K: JavaHash + Eq> HashSet<K> {
    /// `new HashSet(collection)`
    pub fn copy_of(elements: impl ExactSizeIterator<Item = K>) -> Self {
        let mut map = HashMap::with_capacity((elements.len().max(12) as f64 / 0.75).ceil() as usize);
        for e in elements {
            map.insert(e, ());
        }
        HashSet(map)
    }

    pub fn iter(&self) -> impl Iterator<Item = &K> {
        self.0.iter().map(|(k, _)| k)
    }

    pub fn contains(&self, element: &K) -> bool {
        self.0.contains_key(element)
    }

    pub fn len(&self) -> usize {
        self.0.len()
    }

    pub fn is_empty(&self) -> bool {
        self.0.is_empty()
    }
}

/// `HashSet.equals`: the same elements, in any order
impl<K: JavaHash + Eq> PartialEq for HashSet<K> {
    fn eq(&self, other: &Self) -> bool {
        self.len() == other.len() && self.iter().all(|e| other.contains(e))
    }
}

/// A `java.util.Hashtable` of strings: its order is not the one of a `HashMap`
#[derive(Clone, Debug)]
pub struct Hashtable {
    buckets: Vec<Vec<(String, String)>>,
    count: usize,
}

impl Default for Hashtable {
    fn default() -> Self {
        Hashtable { buckets: vec![vec![]; 11], count: 0 }
    }
}

impl Hashtable {
    fn bucket(key: &str, size: usize) -> usize {
        (key.java_hash() & 0x7fff_ffff) as usize % size
    }

    pub fn get(&self, key: &str) -> Option<&String> {
        self.buckets[Self::bucket(key, self.buckets.len())].iter().find(|(k, _)| k == key).map(|(_, v)| v)
    }

    pub fn insert(&mut self, key: &str, value: &str) {
        let at = Self::bucket(key, self.buckets.len());
        if let Some(entry) = self.buckets[at].iter_mut().find(|(k, _)| k == key) {
            entry.1 = value.to_string();
            return;
        }
        if self.count >= self.buckets.len() * 3 / 4 {
            self.rehash();
        }
        let at = Self::bucket(key, self.buckets.len());
        self.buckets[at].insert(0, (key.to_string(), value.to_string()));
        self.count += 1;
    }

    fn rehash(&mut self) {
        let size = self.buckets.len() * 2 + 1;
        let mut buckets = vec![vec![]; size];
        for (k, v) in std::mem::take(&mut self.buckets).into_iter().rev().flatten() {
            buckets[Self::bucket(&k, size)].insert(0, (k, v));
        }
        self.buckets = buckets;
    }

    /// The entries in Java's order: from the last bucket to the first
    pub fn iter(&self) -> impl Iterator<Item = (&String, &String)> {
        self.buckets.iter().rev().flatten().map(|(k, v)| (k, v))
    }
}
