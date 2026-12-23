// T53: adds hand-written templates (the datatypes catalogue of the archetype's page tests) to the template folder
// unpacked from prov-template, and their entries to its index.json, which the page form2.html reads.
// Usage: node add-templates.js <source folder, with index.json> <template folder, with index.json>
const fs = require('fs');
const path = require('path');
const [source, target] = process.argv.slice(2);
if (!source || !target) { console.error('usage: node add-templates.js <source> <target>'); process.exit(2); }
for (const entry of fs.readdirSync(source)) {
    if (entry === 'index.json') continue;
    fs.cpSync(path.join(source, entry), path.join(target, entry), { recursive: true });
}
const indexFile = path.join(target, 'index.json');
const index = fs.existsSync(indexFile) ? JSON.parse(fs.readFileSync(indexFile, 'utf8')) : {};
Object.assign(index, JSON.parse(fs.readFileSync(path.join(source, 'index.json'), 'utf8')));
fs.writeFileSync(indexFile, JSON.stringify(index, null, 2) + '\n');
console.log('add-templates: ' + Object.keys(index).length + ' templates in ' + indexFile);
