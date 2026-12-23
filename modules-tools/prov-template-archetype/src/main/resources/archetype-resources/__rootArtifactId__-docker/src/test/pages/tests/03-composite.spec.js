// The composites of the catalogue in the Composer: elements filled with values of each type, the shared variables given
// a token (a negative integer, by convention), both submissions, and the records stored. Then texts with line breaks,
// which a text input cannot hold, posted as the page posts them.
const { test, expect, open, catalogue, caseValues, compose, fill, jsonEncoding, csvEncoding, submit, stored, expectRecord, same } = require('./page');

const ELEMENTS = 3;

// The shared variables of a composite: in the page's schema, those whose token must be a negative integer.
async function sharedVariables(page, fqn) {
    return page.evaluate(fqn => {
        const s = tm.jsonSchema;
        const defs = s.definitions || s;
        const p = defs[fqn].properties.__elements.items.properties;
        return Object.keys(p).filter(k => p[k].maximum === -1);
    }, fqn);
}

// Fills a composite of ELEMENTS elements, and returns the values typed in each.
async function fillComposite(page, c, t, shared, first) {
    await compose(page, c.fqn);
    for (let k = 1; k < ELEMENTS; k++) await page.locator('#template-form ._jsonform-array-addmore').click();
    const elements = [];
    for (let i = 0; i < ELEMENTS; i++) {
        const values = caseValues(t, first + i);
        for (const s of shared) values[s] = -1;
        for (const [v, x] of Object.entries(values)) await fill(page, `__elements[${i}].${v}`, t.types[v], x);
        elements.push(values);
    }
    return elements;
}

// The record of an element: its inputs as typed (shared variables apart: the service gives them their identifier).
const matches = (t, shared, record, values) =>
    t.order.every((v, k) => k === 0 || shared.includes(v) || !(v in values) || same(t.types[v], record[k], values[v]));

async function composites(page) {
    const cat = await catalogue(page);
    return cat.filter(c => c.compositeOf).map(c => [c, cat.find(e => e.fqn === c.compositeOf)]);
}

test('every composite: its encodings, both submissions, and the records of its elements', async ({ page }) => {
    test.setTimeout(300000);
    await open(page);
    const all = await composites(page);
    test.skip(all.length === 0, 'no composite in the catalogue');
    for (const [c, t] of all) {
        const shared = await sharedVariables(page, c.fqn);
        expect(shared.length, c.fqn + ': its shared variables').toBeGreaterThan(0);
        for (const [n, how] of [[0, 'json'], [1, 'csv']]) {
            await test.step(`${c.name}, submitted as ${how}`, async () => {
                const elements = await fillComposite(page, c, t, shared, n * ELEMENTS);

                const json = await jsonEncoding(page);
                expect(json.isA).toBe(c.fqn);
                expect(json.count).toBe(ELEMENTS);
                expect(json.__elements.length).toBe(ELEMENTS);
                json.__elements.forEach((e, i) => { for (const [v, x] of Object.entries(elements[i])) expect(e[v], `element ${i}: ${v}`).toEqual(x); });
                const csv = await csvEncoding(page);
                expect(csv.length, 'CSV encoding: the composite, then its elements').toBe(ELEMENTS + 1);
                expect(csv[0][0]).toBe(c.fqn);
                elements.forEach((values, i) => expectRecord(t, csv[i + 1], values, `CSV encoding, element ${i}`));

                const answer = await submit(page, how);
                expect(answer[0].isA).toBe(c.fqn);
                expect(answer[0].__elements.length).toBe(ELEMENTS);
                const records = [];
                for (const e of answer[0].__elements) records.push(await stored(page, t.fqn, e.ID));
                // every element stored as typed, once
                for (const [i, values] of elements.entries()) {
                    expect(records.filter(r => matches(t, shared, r, values)).length, `element ${i} stored: ${JSON.stringify(values)} in ${JSON.stringify(records)}`).toBe(1);
                }
                // a shared variable: one identifier for all the elements
                for (const s of shared) {
                    const k = t.order.indexOf(s);
                    expect(new Set(records.map(r => r[k])).size, s + ' shared').toBe(1);
                    expect(Number(records[0][k]), s).toBeGreaterThan(0);
                }
                // the composite's provenance has all its elements
                const r = await page.request.get(`provapi/template/${c.fqn}/${answer[0].ID}.provn`);
                expect(r.status()).toBe(200);
                expect((await r.text()).match(/wasGeneratedBy\(/g).length).toBeGreaterThanOrEqual(ELEMENTS);
            });
        }
    }
    expect(page.errors).toEqual([]);
});

test('every composite: the answer gives each element its own identifiers', async ({ page }) => {
    // found by T53: the answer's elements are in another order than the elements submitted
    test.fail(true, 'the identifiers of the answer are not those of the element at the same place');
    await open(page);
    const all = await composites(page);
    test.skip(all.length === 0, 'no composite in the catalogue');
    for (const [c, t] of all) {
        const shared = await sharedVariables(page, c.fqn);
        const elements = await fillComposite(page, c, t, shared, 2);
        const answer = await submit(page, 'json');
        for (const [i, e] of answer[0].__elements.entries()) {
            const record = await stored(page, t.fqn, e.ID);
            expect(matches(t, shared, record, elements[i]), `element ${i}, record ${e.ID}: ${JSON.stringify(record)}`).toBe(true);
        }
    }
});

test('texts with line breaks, posted as the page posts its JSON', async ({ page }) => {
    await open(page);
    const t = (await catalogue(page)).find(e => !e.compositeOf && e.inputs.some(v => e.types[v] === 'xsd:string'));
    test.skip(!t, 'no text in the catalogue');
    const texts = t.inputs.filter(v => t.types[v] === 'xsd:string');
    for (const text of ['two\nlines', 'windows\r\nline', 'a, "quoted"\nsecond line, too', '\n']) {
        const values = caseValues(t, 0);
        for (const v of texts) values[v] = text;
        const r = await page.request.post('provapi/statements/', {
            headers: { 'Content-Type': 'application/vnd.kcl.prov-template+json', 'Accept': 'application/vnd.kcl.prov-template+json' },
            data: JSON.stringify([{ isA: t.fqn, ...values }]),
        });
        expect(r.status(), JSON.stringify(text)).toBe(200);
        const id = (await r.json())[0].ID;
        expectRecord(t, await stored(page, t.fqn, id), values, 'stored ' + JSON.stringify(text));
    }
});
