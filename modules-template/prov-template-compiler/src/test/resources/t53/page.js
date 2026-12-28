// T53: what the page of the archetype (forms.html, form2.html and TemplateManager.js) does with the generated classes, in
// JavaScript; PageMain.java does the same in Java, and both must print the same. load is require (with NODE_PATH set to
// the generated JavaScript) or pastRequire (once the bundle is loaded, as in a browser).
const { Logger } = load('org/example/t50/catalogue/client/logger/Logger.js');
const { List } = load('past/util/List.js');

function text(o) {
  if (Array.isArray(o)) return '[' + o.map(text).join(', ') + ']';
  return String(o);
}

function call(o, m) {
  if (typeof o[m] !== 'function') return 'absent';
  try {
    return o[m]();
  } catch (e) {
    if (e.name === 'UnsupportedOperationException') return 'unsupported';
    throw e;
  }
}

function kind(o) {
  return o === null || o === undefined ? 'null' : typeof o === 'number' ? 'number' : typeof o === 'string' ? 'text' : 'other';
}

// the menus of Composer, Navigator and Slicer
const builders = new Logger().getBuilders();
for (const b of builders) {
  console.log('builder ' + b.getName() + ' ' + b.getFullyQualifiedName() + ' ' + b.getTemplateName() + ' ' + call(b, 'getCBindings')
      + ' ' + call(b, 'getBaseRelations') + ' ' + call(b, 'isCompositeOf'));
  console.log('  order ' + text(b.getPropertyOrder()) + ' inputs ' + text(call(b, 'getInputs')) + ' outputs ' + text(call(b, 'getOutputs'))
      + ' compulsory ' + text(call(b, 'getCompulsoryInputs')) + ' foreign ' + text(call(b, 'getForeign')));
}
const [making, checking, composite] = builders;

// Composer: a bean filled from the form, and its CSV
const bean = making.newBean();
bean.plot = 'p,1'; bean.curve = "it's"; bean.config = null; bean.making = 'm'; bean.made = 12;
console.log('csv ' + bean.process(making.aArgs2CsVConverter));
console.log('sql ' + making.getSQLInsert() + ' ' + making.getSQLInsertStatement() + ' ' + bean.process(making.aBean2SqlConverter));

// the answer of the service, a CSV record of texts: the bean made from it
const record = ['t50.Making', 'p', 'c', 'f', 'm', '12', '13', null];
const rebuilt = making.record2bean(record);
console.log('bean ' + rebuilt.isA + ' ' + rebuilt.plot + ' ' + rebuilt.made + ' ' + kind(rebuilt.made) + ' ' + rebuilt.used_curve + ' ' + rebuilt.used_config);
console.log('csv again ' + making.aRecord2CsvConverter(record));
console.log('to bean ' + making.toBean(record).used_curve + ' ' + making.aRecord2BeanConverter(record).made);
const checked = checking.record2bean(['t50.Checking', 'p', 'k', '3', 'r9', '8']);
console.log('checking ' + checked.copies + ' ' + kind(checked.copies) + ' ' + checked.report + ' ' + kind(checked.report) + ' ' + checked.used_plot);

// the Logger's own methods
console.log('log ' + Logger.logMaking('p', 'c', 'f', 'm', 1, 2, 3));
console.log('log ' + Logger.logChecking('p', 'k', 2, 'r', 5));
console.log('bean ' + Logger.beanChecking('p', 'k', 2, 'r', 5).copies + ' ' + Logger.beanMaking('p', 'c', 'f', 'm', 1, 2, 3).used_config);

// a composite: its CSV, from a bean with two elements, and the bean made from the records of the service
const cbean = composite.newBean();
cbean.type = 't50.Making';
cbean.count = 2;
for (const p of ['p1', 'p2']) {
  const e = making.newBean();
  e.plot = p; e.curve = 'c'; e.config = 'f'; e.making = 'm';
  cbean.addElements(e);
}
console.log('composite csv ' + cbean.process(composite.aArgs2CsVConverter));
const records = [
  ['t50.MakingComposite', null, '2', 't50.Making'],
  ['t50.Making', 'p1', 'c', 'f', 'm', '21', '22', '23'],
  ['t50.Making', 'p2', 'c', 'f', 'm', '31', '32', '33']];
// as in Java, a list (the page makes one, of the runtime)
const back = composite.aRecord2BeanConverter(List.from(records));
console.log('composite ' + back.isA + ' ' + back.count + ' ' + kind(back.count) + ' ' + back.type + ' ' + back.__elements.size());
for (const e of back.__elements) console.log('  element ' + e.plot + ' ' + e.made + ' ' + kind(e.made) + ' ' + e.used_config);
