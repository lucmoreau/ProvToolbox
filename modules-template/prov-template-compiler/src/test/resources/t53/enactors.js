// T53: T50PythonEnactorTest's calls of the enactors of t50/one.json and t50/two.json, in JavaScript; they must print
// what the generated Java prints. The test defines load (require, or pastRequire), PROCESS (the name of process for
// the inputs of making: it is overloaded with two templates) and CHECKING (whether the catalogue has the template checking).
const { BeanHistory } = load('org/example/t50/catalogue/integrator/BeanHistory.js');
const { BeanLocalEnactor3 } = load('org/example/t50/catalogue/integrator/BeanLocalEnactor3.js');
const { LocalEnactor } = load('org/example/t50/catalogue/integrator/LocalEnactor.js');
const { MakingBean } = load('org/example/t50/making/client/common/MakingBean.js');
const { MakingInputs } = load('org/example/t50/making/client/integrator/MakingInputs.js');
const { AtomicInteger } = load('past/lang/AtomicInteger.js');
const { List } = load('past/util/List.js');
const { Map } = load('past/util/Map.js');

function making(plot) {
  const i = new MakingInputs();
  i.plot = plot;
  i.curve = 'curve';
  return i;
}

function show(o) {
  console.log('making ' + o.ID + ' ' + o.made + ' ' + o.used_curve + ' ' + o.used_config);
}

function checking(e) {
  const { CheckingInputs } = load('org/example/t50/checking/client/integrator/CheckingInputs.js');
  const c = new CheckingInputs();
  c.plot = 'p1';
  const k = e.process_checking_inputs(c);
  console.log('checking ' + k.ID + ' ' + (typeof k.report === 'string') + ' ' + k.report + ' ' + k.used_plot);
}

function run(e) {
  show(e[PROCESS](making('p1')));
  if (CHECKING) checking(e);
  show(e[PROCESS](making('p2')));
  for (const b of e.getHistory()) {
    if (b instanceof MakingBean) console.log('history ' + b.plot + ' ' + b.curve + ' ' + b.made + ' ' + b.used_curve + ' ' + b.used_config);
  }
  console.log('usage ' + e.getDelegator().getCounterMap().get('usage').get());
  console.log('used_curve ' + e.getDelegator().getRecordedValues().get('used_curve').get(1));
}

run(new LocalEnactor(false));
run(new LocalEnactor(true));
const counters = new Map();
counters.put('generation', new AtomicInteger(7));
counters.put('usage', new AtomicInteger(42));
run(new BeanHistory(new BeanLocalEnactor3(counters, new Map(), false), new List()));
console.log('counters ' + counters.get('generation').get() + ' ' + counters.get('usage').get());
