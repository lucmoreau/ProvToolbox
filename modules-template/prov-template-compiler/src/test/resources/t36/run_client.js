// T34, T71: writes a record through the generated builder of the T36 fixture's approval template, in JavaScript, then the CSV of a
// bean, then a record with a reference that is no pseudonym, which a template that has one refuses.
// The test defines load (node's require, or the bundle's pastRequire) and REF, the approver's reference.
const { ApprovalBuilder } = load('org/example/t36/approval/client/common/ApprovalBuilder.js');
const { StringBuilder } = load('past/util/StringBuilder.js');
const builder = new ApprovalBuilder();
const log = ref => {
  const sb = new StringBuilder();
  builder.logApproval(sb, 'a1', 'ex:agent', 'Ann', ref, 'o1', 'a note', '{"k":1}', 3);
  return sb.toString().trim();
};
console.log('log: ' + log(REF));
const bean = builder.newBean();
bean.approver = 'ex:agent'; bean.order = 'o1'; bean.level = 3;
console.log('csv: ' + bean.process(builder.args2csv()));
try {
  log('Jane Smith');
} catch (e) {
  console.log('refused: ' + e.message);
}
