// T36, T71: runs the JavaScript the compiler emits for the typed beans of two subtypes and their dispatcher, with the runtime's
// JsonText: conversions, round trips, refusals, the dispatcher (as check_typed_beans.py does in Python).
// The test defines load: node's require, or the bundle's pastRequire.
const INTEGRATOR = 'org/example/t36/approval/client/integrator/';
const { ApprovalInputs } = load(INTEGRATOR + 'ApprovalInputs.js');
const { Approval_bigInputs } = load(INTEGRATOR + 'Approval_bigInputs.js');
const { Approval_smallInputs } = load(INTEGRATOR + 'Approval_smallInputs.js');
const { Subtypes } = load('org/example/t36/catalogue/common/Subtypes.js');
const assert = require('assert');
let bad = 0;
const check = (title, f) => { try { f(); } catch (e) { bad++; console.log('FAIL ' + title + ': ' + e.message); } };
const eq = (title, got, want) => check(title, () => assert.deepStrictEqual(got, want));
const raises = (title, f, fragment) => check(title, () => assert.throws(f, e => e.message.includes(fragment)));
const inputs = (name, hash) => { const g = new ApprovalInputs(); g.approver_name = name; g.customer_hash = hash; return g; };

const b = new Approval_bigInputs();
b.approver = 'ex:agent/1'; b.order = 'ex:order/7'; b.level = 4;
b.priceBefore = 12.5; b.unitCode = 'kg'; b.payload = '{ "a" : [1, 2.0] }';
b.customer_hashOther.put('note', 'hello');
b.customer_hashOther.put('n', 3);
const g = b.toGeneral();
eq('copied and fixed', [g.approver, g.approver_name], ['ex:agent/1', 'Admin']);
eq('the carrier text', g.customer_hash, '{"priceBefore":12.5,"unit":"kg","payload":{"a":[1,2]},"note":"hello","n":3}');
const b2 = Approval_bigInputs.fromGeneral(g);
eq('declared values', [b2.priceBefore, b2.unitCode, b2.payload], [12.5, 'kg', '{"a":[1,2]}']);
eq('other keys', JSON.stringify(b2.customer_hashOther), '{"note":"hello","n":3}');
eq('round trip', b2.toGeneral().customer_hash, g.customer_hash);
eq('declared keys first', Approval_bigInputs.fromGeneral(inputs('Admin', '{"note":"x","payload":[true],"priceBefore":1,"7":[1,{"q":null}],"unit":"m"}')).toGeneral().customer_hash,
  '{"priceBefore":1,"unit":"m","payload":[true],"note":"x","7":[1,{"q":null}]}');
eq('an absent optional value', Approval_bigInputs.fromGeneral(inputs('Admin', '{"priceBefore":2}')).toGeneral().customer_hash, '{"priceBefore":2}');
raises('a required value is absent (from)', () => Approval_bigInputs.fromGeneral(inputs('Admin', null)), 'the required value priceBefore is absent');
raises('a required value is absent (to)', () => new Approval_bigInputs().toGeneral(), 'the required value priceBefore is absent');
b.customer_hashOther.put('priceBefore', 9);
raises('a clash', () => b.toGeneral(), 'the key priceBefore is declared');
raises('another subtype', () => Approval_bigInputs.fromGeneral(inputs('Other', '{"priceBefore":1}')), "approver_name is not the subtype's Admin");
raises('a string for a number', () => Approval_bigInputs.fromGeneral(inputs('Admin', '{"priceBefore":"cheap"}')), 'priceBefore');

const small = new Approval_smallInputs();
small.lineCount = 3;
const gs = small.toGeneral();
eq('small: fixed values', [gs.approver_name, gs.level, gs.customer_hash], ['Other', 1, '{"lineCount":3}']);
eq('small: back', Approval_smallInputs.fromGeneral(gs).lineCount, 3);
eq('which', [Subtypes.whichApproval(g), Subtypes.whichApproval(gs), Subtypes.whichApproval(inputs('Nobody', null))], ['t31.approval_big', 't31.approval_small', null]);
eq('from', [Subtypes.fromGeneralApproval(g).constructor.name, Subtypes.fromGeneralApproval(gs).constructor.name], ['Approval_bigInputs', 'Approval_smallInputs']);
raises('no subtype matches', () => Subtypes.fromGeneralApproval(inputs('Nobody', null)), 'no subtype of t31.Approval');
console.log('checks done, ' + bad + ' failed');
process.exitCode = bad ? 1 : 0;
