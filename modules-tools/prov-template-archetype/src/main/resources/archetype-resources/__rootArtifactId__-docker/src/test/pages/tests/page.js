// What the page tests share: opening the page, watching its errors, reading the catalogue, test values of each type,
// filling the Composer, and comparing what the service stored with what was typed.
const { test: base, expect } = require('@playwright/test');

const PAGE = process.env.PAGE || 'form2.html';

// Errors the page may log that are not its faults: the icons of a catalogue that has none; the stylesheet the
// documentation fragment links to as ../css/provtemplate.css, out of the service's context once in the page; the 404
// by which the Querier learns that a query has no chart (query.plot), which the browser logs (both found by T53).
const IGNORED = [/icons\//, /favicon/, /\/css\/provtemplate\.css/, /404.*\/provapi\/query\.plot\//];

// A page with its errors collected: page.errors lists uncaught exceptions, console errors and failed requests.
const test = base.extend({
    page: async ({ page }, use) => {
        const errors = [];
        page.on('pageerror', e => errors.push('exception: ' + e.message));
        page.on('console', m => {
            if (m.type() === 'error' && !IGNORED.some(r => r.test(m.text() + ' ' + (m.location().url || '')))) errors.push('console: ' + m.text() + ' ' + (m.location().url || ''));
        });
        page.on('response', r => { if (r.status() >= 500) errors.push('HTTP ' + r.status() + ' ' + r.url()); });
        page.errors = errors;
        await use(page);
    },
});

// Opens the page and waits until it has its builders and its JSON schema.
async function open(page, hash = '') {
    await page.goto(PAGE + hash);
    await page.waitForFunction(() => typeof builders !== 'undefined' && builders.length > 0 && tm && tm.jsonSchema);
}

async function tab(page, name) {
    await page.getByRole('tab', { name, exact: true }).click();
}

// The catalogue as the page has it: for each builder, its names, whether it is a composite (of which template), its
// inputs and outputs, and each variable's type, kind (id or value) and table, from its bindings (the webjar's cbindings).
async function catalogue(page) {
    return page.evaluate(async () => {
        const list = v => (v == null ? null : [...v]);
        const result = [];
        for (const b of builders) {
            const entry = {
                fqn: b.getFullyQualifiedName(), name: b.getName(), templateName: b.getTemplateName(),
                compositeOf: b.isCompositeOf() || null, inputs: list(b.getInputs()), outputs: list(b.getOutputs()),
                compulsory: typeof b.getCompulsoryInputs === 'function' ? list(b.getCompulsoryInputs()) : null,
                order: list(b.getPropertyOrder()), types: {}, kinds: {}, tables: {}, cbindings: null,
            };
            if (!entry.compositeOf && tm.cbindings_url_prefix) {
                entry.cbindings = tm.cbindings_url_prefix + b.getCBindings();
                const response = await fetch(entry.cbindings);
                if (response.ok) {
                    const cb = await response.json();
                    for (const [v, decl] of Object.entries(cb.var)) {
                        const d = Array.isArray(decl[0]) ? decl[0][0] : decl[0];
                        entry.types[v] = d['@type'];
                        entry.kinds[v] = Array.isArray(decl[0]) ? 'value' : 'id';
                        entry.tables[v] = d['@sql.table'] || null;
                    }
                }
            }
            result.push(entry);
        }
        return result;
    });
}

// Test values of each type: ordinary ones and the awkward ones a form, a CSV line or SQL may get wrong. (A text input
// holds no line break: line breaks are tried in the JSON submissions of 03-composite.)
const VALUES = {
    'xsd:string': ['plain', 'with, a comma', 'with "double" and \'single\' quotes', 'accents: é, ü, 漢字', ',"', 'semi;colon and back\\slash', 'x'.repeat(300)],
    'xsd:int': [0, 7, -42, 2147483647, -2147483648],
    'xsd:double': [16, 16.5, -0.25, 10000000000, 3.141592653589793, 1e-7],
    'xsd:boolean': [true, false],
    'xsd:dateTime': ['2026-12-23T10:00:00Z', '2026-12-23T10:00:00.123+01:00', '1999-01-01T00:00:00-05:00'],
};

// The values of case i for a template's inputs: of their type (an identifier: a number); with emptyOptionals, only the
// compulsory ones. Booleans are always given: the form's checkbox has no third state.
function caseValues(t, i, { emptyOptionals = false } = {}) {
    const values = {};
    for (const v of t.inputs) {
        if (emptyOptionals && !(t.compulsory || []).includes(v) && t.types[v] !== 'xsd:boolean') continue;
        const type = t.types[v];
        // an identifier of no record a run makes (its tables count from 1), so that a record of a test links to none
        // and the walks of the chains (05) find only the records they made
        if (t.kinds[v] === 'id') values[v] = 1000000 + i;
        else if (VALUES[type]) values[v] = VALUES[type][i % VALUES[type].length];
        else throw new Error(`no test values for type ${type} of ${t.fqn}.${v} (see T70)`);
    }
    return values;
}

// How many cases cover every test value of every type of a template.
function caseCount(t) {
    return Math.max(1, ...t.inputs.filter(v => t.kinds[v] === 'value').map(v => (VALUES[t.types[v]] || []).length));
}

// Chooses a template in the Composer, as a user does, from its menu.
async function compose(page, fqn) {
    await tab(page, 'Composer');
    await page.locator('#template-dropdown-composer-lnk').click();
    await page.locator(`#template-dropdown-composer a[onclick='tm.updateForm("${fqn}")']`).click();
    await expect(page.locator('#template-form form [name="isA"]')).toHaveValue(fqn);
}

// Fills the field of a variable (name, or __elements[i].name in a composite) with a value of its type.
async function fill(page, name, type, value) {
    const field = page.locator(`#template-form form [name="${name}"]`);
    if (type === 'xsd:boolean') await field.setChecked(value);
    else await field.fill(String(value));
    await field.dispatchEvent('change');
}

// The page's JSON encoding of the form.
async function jsonEncoding(page) {
    return JSON.parse(await page.locator('#json_result').innerText());
}

// The page's CSV encoding of the form, parsed: its records.
async function csvEncoding(page) {
    return parseCsv((await page.locator('#csv_result').innerText()).trim());
}

// Submits the form (json or csv button) and returns the service's answer, the array of records it enacted.
async function submit(page, how) {
    const box = page.locator('#enact_result');
    await page.evaluate(() => { document.querySelector('#enact_result').innerHTML = ''; });
    const response = page.waitForResponse(r => /\/provapi\/statements\/?$/.test(r.url()) && r.request().method() === 'POST');
    await page.locator(how === 'csv' ? '#button-submit-csv' : '#button-submit-json').click();
    const r = await response;
    expect(r.status(), `submission (${how}): ${(await r.text()).slice(0, 300)}`).toBe(200);
    await expect(box).toContainText('"ID"');
    return JSON.parse(await box.innerText());
}

// The record the service stored, as its CSV line, parsed.
async function stored(page, fqn, id) {
    const r = await page.request.get(`provapi/template/${fqn}/${id}.csv`);
    expect(r.status(), `record ${fqn}/${id}`).toBe(200);
    return parseCsv((await r.text()).trim())[0];
}

// A CSV parser (RFC 4180: quoted fields, doubled quotes, line breaks in quotes). Returns the records, arrays of fields;
// an empty unquoted field is null.
function parseCsv(text) {
    const records = []; let record = []; let field = ''; let quoted = false; let wasQuoted = false;
    const end = () => { record.push(wasQuoted || field !== '' ? field : null); field = ''; wasQuoted = false; };
    for (let i = 0; i < text.length; i++) {
        const c = text[i];
        if (quoted) {
            if (c === '"' && text[i + 1] === '"') { field += '"'; i++; }
            else if (c === '"') quoted = false;
            else field += c;
        } else if (c === '"' && field === '') { quoted = true; wasQuoted = true; }
        else if (c === ',') end();
        else if (c === '\r' && text[i + 1] === '\n') continue;
        else if (c === '\n') { end(); records.push(record); record = []; }
        else field += c;
    }
    end(); records.push(record);
    return records;
}

// Whether a field read back (CSV text) is the value typed, by its type.
function same(type, field, value) {
    if (value === undefined || value === null) return field === null || field === '';
    switch (type) {
        case 'xsd:int': case 'xsd:double': return field !== null && Number(field) === Number(value);
        case 'xsd:boolean': return field === String(value);
        case 'xsd:dateTime': return field !== null && Date.parse(field) === Date.parse(value);
        default: return field === String(value);
    }
}

// Checks a CSV record (as the page wrote it, or as the service stored it) against the values typed, in the builder's
// property order (isA first); a variable not typed must be empty, unless it is an output.
function expectRecord(t, record, values, what) {
    expect(record[0], what + ': the template').toBe(t.fqn);
    t.order.forEach((v, k) => {
        if (v === 'isA' || (t.outputs.includes(v) && !(v in values))) return;
        expect(same(t.types[v], record[k], values[v]),
            `${what}: ${v} (${t.types[v]}) is ${JSON.stringify(record[k])}, typed ${JSON.stringify(values[v])}`).toBe(true);
    });
}

// Picks an entry of one of the Navigator's or the Slicer's menus (dd-<menu>), by its text.
async function pick(page, menu, label) {
    await page.locator(`#dd-${menu}`).click();
    const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    // the whole entry: a template's name, or a property's, marked (input) or (output) in a forward search
    await page.locator(`#dd-${menu}-menu a`).filter({ hasText: new RegExp(`^\\s*${escaped}( \\((input|output)\\))?\\s*$`) }).first().click();
}

// Posts a record to the service, as the page does, and returns the service's answer for it.
async function post(page, bean) {
    const type = 'application/vnd.kcl.prov-template+json';
    const r = await page.request.post('provapi/statements/', { headers: { 'Content-Type': type, 'Accept': type }, data: JSON.stringify([bean]) });
    expect(r.status(), JSON.stringify(bean) + ': ' + (await r.text()).slice(0, 300)).toBe(200);
    return (await r.json())[0];
}

// Runs a query of the Querier tab, its parameters as JSON text, and returns the service's answer.
async function query(page, name, params) {
    await page.locator('#query_name').fill(name);
    await page.locator('#query_params').fill(params);
    const done = page.waitForResponse(r => r.url().includes('/provapi/query/'));
    await page.locator('#query_run').click();
    return done;
}

module.exports = { pick, post, query, test, expect, PAGE, open, tab, catalogue, VALUES, caseValues, caseCount, compose, fill, jsonEncoding, csvEncoding, submit, stored, parseCsv, same, expectRecord };
