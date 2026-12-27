// T87: loads in node a JSweet bundle made as a CommonJS module, with the runtimes it needs as global scripts (j4ts; the toolbox's candy).
// usage: node run_client_module.js <j4ts bundle.js> <prov-jsweet-candy-java.js> <client bundle.js>
// A builder with a pseudonym writes a record with a reference and refuses one with a name; exit status 0 when both are so.
const out = (...a) => process.stdout.write(a.join(' ') + '\n');
global.print = out;   // j4ts's System writes the console through print, which node does not have
const vm = require('vm'), fs = require('fs'), path = require('path');
const [j4ts, candy, bundle] = process.argv.slice(2);
vm.runInThisContext(fs.readFileSync(j4ts, 'utf8'));
vm.runInThisContext(fs.readFileSync(candy, 'utf8'));
const client = require(path.resolve(bundle));
const builder = new client.com.example.t36.approval.client.common.ApprovalBuilder();
const log = ref => {
  const sb = new java.lang.StringBuilder();
  builder.logApproval(sb, 'a1', 'ex:agent', 'Ann', ref, 'o1', 'a note', '{"k":1}', 3);
  return sb.toString().trim();
};
const line = log('hr:person/12');
out('log: ' + line);
let refused = '';
try { log('Jane Smith'); } catch (e) { refused = e.message; }
out('refused: ' + refused);
process.exit(line === 't31.Approval,a1,ex:agent,Ann,hr:person/12,o1,a note,"{""k"":1}",3' && refused.includes('value refused') ? 0 : 1);
