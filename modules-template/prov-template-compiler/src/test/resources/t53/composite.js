// T53: T50PythonEnactorTest's composite (COMPOSITE_JAVA), in JavaScript: a BeanEnactor2Composite whose realiser is written
// here, and BeanCompleter3 made from a getter and from a map. It must print what the generated Java prints.
const { BeanChecker2 } = load('org/example/t50/catalogue/integrator/BeanChecker2.js');
const { BeanCompleter2 } = load('org/example/t50/catalogue/integrator/BeanCompleter2.js');
const { BeanCompleter3 } = load('org/example/t50/catalogue/integrator/BeanCompleter3.js');
const { BeanEnactor2Composite } = load('org/example/t50/catalogue/integrator/BeanEnactor2Composite.js');
const { CheckingInputs } = load('org/example/t50/checking/client/integrator/CheckingInputs.js');
const { MakingInputs } = load('org/example/t50/making/client/integrator/MakingInputs.js');
const { MakingInputs_1 } = load('org/example/t50/making/client/integrator/MakingInputs_1.js');
const { Making_compositeInputs } = load('org/example/t50/making/client/integrator/Making_compositeInputs.js');
const { Making_compositeOutputs } = load('org/example/t50/making/client/integrator/Making_compositeOutputs.js');
const { IllegalArgumentException } = load('past/exception/IllegalArgumentException.js');
const { Map } = load('past/util/Map.js');
const { StringBuilder } = load('past/util/StringBuilder.js');
class Rows {
  constructor(...firsts) {
    this.current = 0;
    this.rows = firsts.map(i => new Map({ ID: i, parent: 900, made: i + 1, used_curve: i + 2, used_config: i + 3, report: 'r' + i, used_plot: i + 4 }));
  }
  get(cl, col) { return this.rows[this.current].get(col); }
}
class FromGetter extends BeanCompleter3 {
  constructor(rs) { super(null); this.makeBeanCompleter2(rs); this.rs = rs; }
  next() { this.rs.current++; return this.rs.current < this.rs.rows.length; }
  getValueFromLocation() { return this.rs.rows[0].get('parent'); }
  setValueInLocation() { console.log('location ' + this.rs.current); }
  postEnactmentProcessing(id, template) { console.log('post ' + id + ' ' + template); }
}
class FromMap extends BeanCompleter3 {
  next() { return false; }
  getValueFromLocation() { return 77; }
  setValueInLocation() { console.log('location of a map'); }
}
class Realiser {
  constructor(rs) { this.rs = rs; }
  generic_enact(output, bean, checker, queryInvoker, completeBean) {
    checker(bean);
    const sb = new StringBuilder();
    queryInvoker(sb, bean);
    console.log('query ' + sb.toString());
    completeBean(this.rs, output);
    return output;
  }
  beanCompleterFactory_result(rs) { return new BeanCompleter2(rs.rows[0]); }
  beanCompleterFactory_result_integer_array(rs, extra) { console.log('extra ' + extra.length); return new FromGetter(rs); }
}
function show(o) {
  console.log('composite ' + o.ID + ' ' + o.count + ' ' + o.type + ' ' + o.__elements.size());
  for (const m of o.__elements) console.log('element ' + m.ID + ' ' + m.made + ' ' + m.used_curve + ' ' + m.used_config);
}
function enactor(...firsts) { return new BeanEnactor2Composite(new Realiser(new Rows(...firsts)), new BeanChecker2()); }
const composite = new Making_compositeInputs();
for (const plot of ['p1', 'p2']) { const e = new MakingInputs_1(); e.plot = plot; e.curve = 'c'; e.config = 'f'; e.making = 'm'; e.made = 5; composite.addElements(e); }
show(enactor(10, 20).process_making_composite_inputs(composite));
const one = new MakingInputs(); one.plot = "it's"; one.curve = 'c'; one.config = 'f'; one.making = 'm';
const made = enactor(30).process_making_inputs(one);
console.log('making ' + made.ID + ' ' + made.made);
const c = new CheckingInputs(); c.plot = 'p1'; c.checking = 'k';
console.log('checking ' + enactor(40).process_checking_inputs(c).report);
c.copies = 2;
console.log('checking ' + enactor(50).process_checking_inputs(c).report);
one.plot = null;
try { enactor(60).process_making_inputs(one); } catch (e) { if (e instanceof IllegalArgumentException) console.log('refused'); else throw e; }
show(new FromMap(new Rows(70).rows[0]).process_making_composite_outputs(new Making_compositeOutputs()));
