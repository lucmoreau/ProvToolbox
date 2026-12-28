// T53: each module of the generated JavaScript (the directory ROOT, which the test defines with load) can be loaded, and
// exports what it defines. Prints the number of modules.
const fs = require('fs');
const path = require('path');
const files = [];
(function walk(d) {
  for (const f of fs.readdirSync(d)) {
    const p = path.join(d, f);
    if (fs.statSync(p).isDirectory()) walk(p);
    else if (p.endsWith('.js')) files.push(path.relative(ROOT, p).split(path.sep).join('/'));
  }
})(path.join(ROOT, 'org'));
const failures = [];
for (const f of files.sort()) {
  try {
    const exported = load(f);
    for (const [k, v] of Object.entries(exported)) if (v === undefined) failures.push(f + ': ' + k + ' is undefined');
    if (Object.keys(exported).length === 0) failures.push(f + ': exports nothing');
  } catch (e) {
    failures.push(f + ': ' + e.message.split('\n')[0]);
  }
}
if (failures.length > 0) throw new Error('modules that cannot be loaded:\n' + failures.join('\n'));
console.log('modules ' + files.length);
