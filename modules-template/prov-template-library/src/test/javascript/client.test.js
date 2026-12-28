// T67, T71: the JavaScript of the library's catalogues (target/past-js), as the page forms.html loads it: npm test (node --test).
const test = require('node:test'), assert = require('node:assert'), fs = require('fs'), path = require('path');
const TARGET = path.resolve(__dirname, '../../../target');
require(path.join(TARGET, 'past-js/past-bundle.js'));
const PACKAGE = 'org/openprovenance/prov/template/library/';

test('every module of the bundle can be loaded', () => {
  const names = Object.keys(globalThis.__pastModules);
  assert.ok(names.length > 100, names.length + ' modules');
  for (const name of names) assert.ok(pastRequire(name), name);
});

for (const [catalogue, name, change] of [['plead', 'Plead_approving', b => { b.signature = 'a,funny,signature'; }], ['ptm', 'Ptm_instantiating', () => { }]]) {
  test(name + ': the CSV of an example', () => {
    const Builder = pastRequire(PACKAGE + catalogue + '/client/common/' + name + 'Builder.js')[name + 'Builder'];
    const bean = Builder.examplar();
    change(bean);
    const csv = bean.process(new Builder().args2csv());
    assert.ok(csv.startsWith(bean.isA + ','), csv);
    assert.ok(!bean.signature || csv.includes('"a,funny,signature"'), csv);
    fs.writeFileSync(path.join(TARGET, name + '.json'), JSON.stringify(bean, null, 2));
  });
}

for (const catalogue of ['plead', 'ptm', 'pg', 'datatypes', 'registry']) {
  const logger = PACKAGE + catalogue + '/client/logger/Logger.js';
  test('the Logger of ' + catalogue, { skip: !globalThis.__pastModules[logger] }, () => {
    assert.ok(new (pastRequire(logger).Logger)());
  });
}
