// The Composer, for every template of the catalogue (composites in 03-composite): the form filled with values of each
// variable's type, its JSON and CSV encodings, both submissions, and what the service stored, its provenance and its
// explanation.
const { test, expect, open, catalogue, caseValues, caseCount, compose, fill, jsonEncoding, csvEncoding, submit, stored, expectRecord, same, parseCsv } = require('./page');

const simple = async page => (await catalogue(page)).filter(t => !t.compositeOf);

test('every template: the encodings of the form and the records stored, for values of each type', async ({ page }) => {
    test.setTimeout(600000);
    await open(page);
    for (const t of await simple(page)) {
        const n = caseCount(t);
        // the cases: every test value of every type, then one with the compulsory inputs only
        for (let i = 0; i <= n; i++) {
            const values = caseValues(t, i, { emptyOptionals: i === n });
            const how = i % 2 ? 'csv' : 'json';
            await test.step(`${t.name}, case ${i}, submitted as ${how}: ${JSON.stringify(values).slice(0, 160)}`, async () => {
                await compose(page, t.fqn);
                for (const [v, x] of Object.entries(values)) await fill(page, v, t.types[v], x);

                const json = await jsonEncoding(page);
                for (const [v, x] of Object.entries(values)) expect(json[v], `JSON encoding of ${v}`).toEqual(x);
                const csv = await csvEncoding(page);
                expect(csv.length, 'CSV encoding: one record').toBe(1);
                expectRecord(t, csv[0], values, 'CSV encoding');

                const answer = await submit(page, how);
                expect(answer[0].isA).toBe(t.fqn);
                for (const o of t.outputs) expect(typeof answer[0][o], `answer: output ${o}`).toBe('number');
                expectRecord(t, await stored(page, t.fqn, answer[0].ID), values, `stored (${how})`);
                await expect(page.locator('#prov_link a')).toHaveCount(3);
            });
        }
    }
    expect(page.errors).toEqual([]);
});

// Every literal of a PROV-N document: its text and its type.
function literals(provn) {
    return [...provn.matchAll(/"((?:[^"\\]|\\.)*)" %% (\w+:\w+)/g)].map(m => ({ text: m[1].replace(/\\(.)/g, '$1'), type: m[2] }));
}

// The literals of the provenance of a record of each template, for one case: [template, variable, value, literals].
async function provenanceLiterals(page) {
    const found = [];
    for (const t of await simple(page)) {
        const values = caseValues(t, 1);
        await compose(page, t.fqn);
        for (const [v, x] of Object.entries(values)) await fill(page, v, t.types[v], x);
        const answer = await submit(page, 'json');
        const r = await page.request.get(`provapi/template/${t.fqn}/${answer[0].ID}.provn`);
        expect(r.status()).toBe(200);
        const ls = literals(await r.text());
        for (const [v, x] of Object.entries(values)) if (t.kinds[v] === 'value') found.push([t, v, x, ls]);
    }
    return found;
}

const typed = ([t, v, x, ls]) => ls.some(l => l.type === t.types[v] && same(t.types[v], l.text, x));
const describe = ([t, v, x, ls]) => `${t.name}.${v}: ${JSON.stringify(x)} as ${t.types[v]}, in ${JSON.stringify(ls.map(l => l.text + ' ' + l.type))}`;

test('every template: the provenance of a record has each value, with the type its template declares', async ({ page }) => {
    await open(page);
    const found = (await provenanceLiterals(page)).filter(([t, v]) => t.types[v] !== 'xsd:dateTime');
    for (const f of found) expect(typed(f), describe(f)).toBe(true);
});

test('every template: the provenance of a record types its dates xsd:dateTime', async ({ page }) => {
    // found by T53: the expansion types a value from its Java class, and a date is a String there
    test.fail(true, 'an xsd:dateTime value is typed xsd:string in the provenance');
    await open(page);
    const found = (await provenanceLiterals(page)).filter(([t, v]) => t.types[v] === 'xsd:dateTime');
    test.skip(found.length === 0, 'no xsd:dateTime in the catalogue');
    for (const f of found) expect(typed(f), describe(f)).toBe(true);
});

test('a record answered as CSV', async ({ page }) => {
    await open(page);
    const t = (await simple(page))[0];
    const values = caseValues(t, 2);
    await compose(page, t.fqn);
    for (const [v, x] of Object.entries(values)) await fill(page, v, t.types[v], x);
    await page.locator('#toggle-accept-format').check();
    const response = page.waitForResponse(r => /\/provapi\/statements\/?$/.test(r.url()));
    await page.locator('#button-submit-json').click();
    const r = await response;
    expect(r.status()).toBe(200);
    expect(r.headers()['content-type']).toContain('text/csv');
    // the answer: a record of the template with its outputs (as in a JSON answer); the page shows the bean it rebuilds
    const answer = parseCsv((await r.text()).trim());
    expect(answer.length).toBe(1);
    expect(answer[0][0]).toBe(t.fqn);
    for (const o of t.outputs) expect(Number(answer[0][t.order.indexOf(o)]), 'output ' + o).toBeGreaterThan(0);
    await expect(page.locator('#enact_result')).toContainText('Reconstructed bean');
    await expect(page.locator('#enact_result')).toContainText(t.fqn);
    expect(page.errors).toEqual([]);
});

// Received as CSV, the answer has no ID: the page takes the record from the answer's Location, for its links and its
// explanation; those of the previous submission go.
test('a record received as CSV: its provenance links and its explanation, from its Location', async ({ page }) => {
    await open(page);
    const t = (await simple(page))[0];
    await compose(page, t.fqn);
    for (const [v, x] of Object.entries(caseValues(t, 3))) await fill(page, v, t.types[v], x);
    await page.locator('#toggle-explanations').check();
    const before = (await submit(page, 'json'))[0].ID;
    await expect(page.locator('#prov_xplain')).not.toBeEmpty();
    await page.locator('#toggle-accept-format').check();
    for (const how of ['csv', 'json']) {
        await test.step(`submitted as ${how}, received as CSV`, async () => {
            await page.evaluate(() => { document.querySelector('#enact_result').innerHTML = ''; });
            const response = page.waitForResponse(r => /\/provapi\/statements\/?$/.test(r.url()) && r.request().method() === 'POST');
            await page.locator(how === 'csv' ? '#button-submit-csv' : '#button-submit-json').click();
            const r = await response;
            expect(r.status()).toBe(200);
            expect(r.headers()['content-type']).toContain('text/csv');
            const location = r.headers()['location'];
            const m = /\/provapi\/template\/([^/]+)\/(\d+)$/.exec(location || '');
            expect(m, `Location ${location}`).not.toBeNull();
            expect(m[1]).toBe(t.fqn);
            expect(Number(m[2])).not.toBe(before);
            await expect(page.locator('#enact_result')).toContainText('Reconstructed bean');
            await expect(page.locator('#prov_link a')).toHaveCount(3);
            for (const a of await page.locator('#prov_link a').all()) {
                expect(await a.getAttribute('href')).toMatch(new RegExp(`/provapi/template/${t.fqn}/${m[2]}\\.(svg|provn|jsonld)$`));
            }
            await expect(page.locator('#prov_xplain')).not.toBeEmpty();
            expect((await page.locator('#prov_xplain').innerText()).trim().length).toBeGreaterThan(10);
        });
    }
    expect(page.errors).toEqual([]);
});

test('a record: its provenance in each format, its explanation, the CSV Logger', async ({ page }) => {
    await open(page);
    const t = (await simple(page))[0];
    const values = caseValues(t, 3);
    await compose(page, t.fqn);
    for (const [v, x] of Object.entries(values)) await fill(page, v, t.types[v], x);
    await page.locator('#toggle-explanations').check();
    const answer = await submit(page, 'json');
    const id = answer[0].ID;
    await expect(page.locator('#prov_link a')).toHaveCount(3);
    for (const a of await page.locator('#prov_link a').all()) {
        const href = await a.getAttribute('href');
        expect(href).toMatch(new RegExp(`/provapi/template/${t.fqn}/${id}\\.(svg|provn|jsonld)$`));
        const r = await page.request.get(href.replace(/^\//, new URL(page.url()).origin + '/'));
        expect(r.status(), href).toBe(200);
        expect((await r.body()).length, href).toBeGreaterThan(50);
    }
    // the explanation, in words
    await expect(page.locator('#prov_xplain')).not.toBeEmpty();
    expect((await page.locator('#prov_xplain').innerText()).trim().length).toBeGreaterThan(10);
    // the CSV Logger has the record, with its outputs, as the service stored it
    await page.getByRole('tab', { name: 'CSV Logger', exact: true }).click();
    const logged = parseCsv((await page.locator('#csv_log').innerText()).trim()).filter(r => r[0] === t.fqn);
    expect(logged.length).toBeGreaterThan(0);
    const last = logged[logged.length - 1];
    const record = await stored(page, t.fqn, id);
    t.order.forEach((v, k) => {
        if (k > 0) expect(same(t.types[v], last[k], record[k]), `${v}: logged ${JSON.stringify(last[k])}, stored ${JSON.stringify(record[k])}`).toBe(true);
    });
    expect(page.errors).toEqual([]);
});
