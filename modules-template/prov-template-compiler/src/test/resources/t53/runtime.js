// T53: the runtime of the generated JavaScript (resources js/past) has the methods of Java that the generated code calls,
// and the usual operations of JavaScript. The test defines load.
const assert = (c, what) => { if (!c) throw new Error('failed: ' + what); };
const { List, ArrayList, LinkedList } = load('past/util/List.js');
const { Map, HashMap } = load('past/util/Map.js');
const { StringBuilder } = load('past/util/StringBuilder.js');
const { AtomicInteger } = load('past/lang/AtomicInteger.js');
const { IllegalArgumentException } = load('past/exception/IllegalArgumentException.js');

const l = new List();
assert(l.size() === 0 && l.isEmpty() && l.length === 0, 'an empty list');
assert(l.add('a') === true && l.push('b') === 2, 'add and push');
assert(l.size() === 2 && l.get(0) === 'a' && l[1] === 'b' && l.contains('b') && !l.contains('z'), 'size, get, [], contains');
assert(Array.isArray(l) && JSON.stringify(l) === '["a","b"]' && [...l].join() === 'a,b', 'an array');
assert(l.set(0, 'z') === 'a' && l.get(0) === 'z', 'set');
l.addAll(['c']);
assert(l.toString() === '[z, b, c]' && l.map(x => x + x).get(2) === 'cc', 'toString, and map gives a list');
l.clear();
assert(l.size() === 0, 'clear');
assert(List.from(['x', 'y']).size() === 2 && List.from(null).size() === 0 && List.of(3).get(0) === 3, 'from and of');
assert(ArrayList === List && LinkedList === List, 'ArrayList and LinkedList');

const m = new Map();
assert(m.size() === 0 && m.isEmpty(), 'an empty map');
assert(m.put('k', 1) === null && m.put('k', 2) === 1, 'put gives the previous value');
m.put('j', 3);
assert(m.get('k') === 2 && m.get('x') === null && m.containsKey('j') && !m.containsKey('x'), 'get gives null for an absent key');
assert(m.size() === 2 && m.keySet().join() === 'k,j' && m.values().join() === '2,3', 'size, keySet and values');
assert(m.entrySet().map(e => e.getKey() + e.getValue()).join() === 'k2,j3', 'entrySet');
assert(JSON.stringify(m) === '{"k":2,"j":3}' && new Map({ a: 1 }).get('a') === 1 && new Map(m).get('j') === 3, 'JSON, and made from an object or a map');
assert(m.getOrDefault('x', 7) === 7 && HashMap === Map, 'getOrDefault and HashMap');

const sb = new StringBuilder();
assert(sb.append('a').append(null).append(undefined).append(true).append(12).toString() === 'anullnulltrue12', 'append writes as Java does');
assert(sb.length() === 15 && new StringBuilder('x').toString() === 'x', 'length, and made from a text');

const n = new AtomicInteger(7);
assert(n.getAndIncrement() === 7 && n.get() === 8 && n.incrementAndGet() === 9 && n.getAndAdd(-2) === 9 && n.get() === 7, 'AtomicInteger');
assert(new AtomicInteger().get() === 0 && JSON.stringify({ n }) === '{"n":7}', 'AtomicInteger, its value');

const e = new IllegalArgumentException('no');
assert(e instanceof Error && e.name === 'IllegalArgumentException' && e.message === 'no', 'an exception');
console.log('runtime ok');
