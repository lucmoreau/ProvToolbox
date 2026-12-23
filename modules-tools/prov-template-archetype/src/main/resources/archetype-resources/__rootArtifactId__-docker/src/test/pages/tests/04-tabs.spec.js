// The page's other tabs, on the records the Composer tests stored (and two linked records made here): the Browser and
// its hash checks, the Navigator and the Slicer in each style, the Querier (on the test queries of src/test/pages/queries),
// the Documentation, the Activity, the API and the Instantiater.
const { test, expect, open, tab, catalogue, caseValues } = require('./page');

const JSON_TYPE = 'application/vnd.kcl.prov-template+json';

async function post(page, bean) {
    const r = await page.request.post('provapi/statements/', { headers: { 'Content-Type': JSON_TYPE, 'Accept': JSON_TYPE }, data: JSON.stringify([bean]) });
    expect(r.status(), JSON.stringify(bean)).toBe(200);
    return (await r.json())[0];
}

// Two templates of the catalogue that link: an output of the first is an input of the second, by name.
async function linkedPair(page) {
    const cat = (await catalogue(page)).filter(t => !t.compositeOf);
    for (const a of cat) for (const b of cat) {
        const v = a.outputs.find(o => a.kinds[o] === 'id' && b.inputs.includes(o));
        if (v) return { a, b, v };
    }
    return null;
}

// Two records that link: one of the first template, one of the second using its output.
async function linkedRecords(page) {
    const pair = await linkedPair(page);
    test.skip(!pair, 'no two templates link in the catalogue');
    const { a, b, v } = pair;
    const ra = await post(page, { isA: a.fqn, ...caseValues(a, 1, { emptyOptionals: true }) });
    const rb = await post(page, { isA: b.fqn, ...caseValues(b, 1, { emptyOptionals: true }), [v]: ra[v] });
    return { a, b, v, ra, rb };
}

// Picks an entry of one of the Navigator's or the Slicer's menus.
async function pick(page, menu, label) {
    await page.locator(`#dd-${menu}`).click();
    const item = page.locator(`#dd-${menu}-menu a`).filter({ hasText: label }).first();
    await item.click();
}

const nodes = div => div.locator('g.node title');

test('the Browser: every record listed, with its hash reproduced', async ({ page }) => {
    await open(page, '#tab_browser');
    await tab(page, 'Browser');
    await page.locator('#browser_from_date').fill('2000-01-01T00:00');
    await page.locator('#browser_limit').fill('1000');
    await page.locator('#browser_refresh').click();
    await expect(page.locator('#browser_list tbody tr').first()).toBeVisible();
    await page.evaluate(() => $('#browser_list').DataTable().page.len(-1).draw());
    // the hash of each record, recomputed by the page from the record, is the service's
    const hashes = page.locator('#browser_list div[data-sig]');
    await expect.poll(async () => page.locator('#browser_list div[data-sig] i').count()).toBe(await hashes.count());
    expect(await hashes.count()).toBeGreaterThan(10);
    const failed = await page.locator('#browser_list div[data-sig]').evaluateAll(ds =>
        ds.filter(d => !d.querySelector('i[title="hash reproduced"]')).map(d => d.dataset.template + '/' + d.dataset.id + ': ' + d.innerHTML));
    expect(failed).toEqual([]);
    expect(page.errors).toEqual([]);
});

test('the Navigator: from a record, forward to the record that uses its output, in each style', async ({ page }) => {
    await open(page);
    const { a, b, v, ra, rb } = await linkedRecords(page);
    await tab(page, 'Navigator');
    await pick(page, 'navigator-template', a.name);
    await page.locator('#navigator_id').fill(String(ra.ID));
    await page.locator('#navigator_id').dispatchEvent('change');
    await page.locator('#toggle-direction').check();
    await pick(page, 'navigator-property', v);
    await expect(page.locator('#navigator_property')).toHaveValue(v);
    const styles = await page.locator('#navigator_style option').evaluateAll(os => os.map(o => o.value));
    for (const style of styles) {
        await test.step(style, async () => {
            await page.locator('#navigator_style').selectOption(style);
            await page.evaluate(() => { document.querySelector('#navigator_div').innerHTML = ''; });
            await page.locator('#navigator_refresh').click();
            const div = page.locator('#navigator_div');
            await expect(div.locator('svg').first()).toBeVisible();
            expect(await nodes(div).count(), style).toBeGreaterThanOrEqual(2);
            if (style.startsWith('template')) {
                await expect(div).toContainText(`${a.name}_${ra.ID}`);
                await expect(div).toContainText(`${b.name}_${rb.ID}`);
            }
        });
    }
    expect(page.errors).toEqual([]);
});

test('the Slicer: the path from an input of a record to an output of the record that uses it', async ({ page }) => {
    await open(page);
    const { a, b, ra, rb } = await linkedRecords(page);
    const up = a.inputs.find(i => a.kinds[i] === 'id');
    const down = b.outputs.find(o => b.kinds[o] === 'id');
    await tab(page, 'Slicer');
    for (const [side, t, r, p] of [['up', a, ra, up], ['down', b, rb, down]]) {
        await pick(page, `slicer-${side}-template`, t.name);
        await page.locator(`#slicer_${side}_id`).fill(String(r.ID));
        await page.locator(`#slicer_${side}_id`).dispatchEvent('change');
        await pick(page, `slicer-${side}-property`, p);
        await expect(page.locator(`#slicer_${side}_property`)).toHaveValue(p);
    }
    await page.locator('#slicer_refresh').click();
    const div = page.locator('#slicer_div');
    await expect(div.locator('svg').first()).toBeVisible();
    await expect(div).toContainText(`${a.name}_${ra.ID}`);
    await expect(div).toContainText(`${b.name}_${rb.ID}`);
    expect(page.errors).toEqual([]);
});

async function query(page, name, params) {
    await page.locator('#query_name').fill(name);
    await page.locator('#query_params').fill(params);
    const done = page.waitForResponse(r => r.url().includes('/provapi/query/'));
    await page.locator('#query_run').click();
    return done;
}

const tableHead = page => page.locator('#query_result_table thead th').allInnerTexts();

test('the Querier: its queries, a result as a table and a chart, parameters, and errors', async ({ page }) => {
    await open(page);
    await tab(page, 'Querier');
    // the list of the service's queries (TPL_QUERY_CONFIG)
    await page.locator('#query_select').focus();
    await page.locator('#query_select').dispatchEvent('mousedown');
    await expect.poll(() => page.locator('#query_select option').allInnerTexts()).toEqual(expect.arrayContaining(['relations', 'columns_named']));

    // a query with a chart: the tables, with their numbers of records
    await query(page, 'relations', '');
    await expect(page.locator('#query_result_pre')).toContainText('"relation"');
    await expect.poll(() => tableHead(page)).toEqual(['relation', 'estimate', 'records']);
    await expect(page.locator('#query_plot_div g.point').first()).toBeAttached();
    expect(await page.locator('#query_plot_div g.point').count()).toBeGreaterThan(3);

    // a query with another number of columns, and a parameter: given, then its default (id)
    await query(page, 'columns_named', '{"column": "created_at"}');
    await expect.poll(() => tableHead(page)).toEqual(['relation']);
    await expect(page.locator('#query_result_table tbody')).toContainText('record_index');
    await query(page, 'columns_named', '');
    // (the table is in the Table sub-tab, not shown: its rows are there, not visible; ten a page)
    await expect(page.locator('#query_result_table tbody')).toContainText('activity');
    expect(await page.locator('#query_result_table tbody tr').count()).toBeGreaterThan(1);
    await query(page, 'relations', '');
    await expect.poll(() => tableHead(page)).toEqual(['relation', 'estimate', 'records']);

    // errors, reported
    const r = await query(page, 'no_such_query', '');
    expect(r.status()).toBe(404);
    await expect(page.locator('#query_result_pre')).toContainText('404');
    await page.locator('#query_name').fill('relations');
    await page.locator('#query_params').fill('{not json');
    await page.locator('#query_run').click();
    await expect(page.locator('#query_result_pre')).toContainText('Invalid JSON');
    expect(page.errors.filter(e => !/404/.test(e))).toEqual([]);
});

test('the Documentation: every template, its text and its picture', async ({ page }) => {
    await open(page);
    for (const t of await catalogue(page)) {
        await test.step(t.fqn, async () => {
            await tab(page, 'Documentation');
            await page.locator('#template-dropdown-documentation-lnk').click();
            await page.locator(`#template-dropdown-documentation a[onclick='tm.insertDocumentation("${t.fqn}")']`).click();
            await expect(page.locator('#documentation')).toContainText(t.fqn);
            if (!t.compositeOf) {
                for (const v of t.inputs) await expect(page.locator('#documentation')).toContainText(v);
                const img = page.locator('#documentation_image img');
                await expect(img).toBeVisible();
                await expect.poll(() => img.evaluate(i => i.complete && i.naturalWidth)).toBeGreaterThan(0);
            }
        });
    }
    expect(page.errors).toEqual([]);
});

test('the Activity: the records written, counted, and charted', async ({ page }) => {
    await open(page);
    await tab(page, 'Activity');
    await page.locator('#activity_refresh_now').click();
    const row = page.locator('#tab_activity tr').filter({ hasText: 'ps.records' }).first();
    await expect(row).toBeVisible();
    const cells = await row.locator('td').allInnerTexts();
    // last minute, last hour, last day, last week: the hour has the records of the tests before
    expect(Number(cells[3]), cells.join(' | ')).toBeGreaterThan(0);
    expect(await page.locator('#tab_activity canvas, #tab_activity svg').count()).toBeGreaterThan(0);
    expect(page.errors).toEqual([]);
});

test('the API: the service\'s OpenAPI description', async ({ page }) => {
    await open(page);
    await tab(page, 'API');
    await expect(page.locator('#tab_api')).toContainText('/provapi/statements');
    expect(page.errors).toEqual([]);
});

test('the Instantiater: a template and bindings from its examples, expanded in each format', async ({ page }) => {
    for (const format of ['jsonld', 'json', 'provn', 'svg']) {
        await test.step(format, async () => {
            await open(page);
            await tab(page, 'Instantiater');
            await page.locator('#templates-examples-lnk').click();
            await page.locator('#template-binaryop-lnk').click();
            await expect(page.locator('#the-url-input')).toHaveValue(/binaryop\.provn$/);
            await page.locator('#bindings-examples-lnk').click();
            await page.locator('#tab_instantiate a').filter({ hasText: 'generic.binaryop.b1' }).click();
            await expect(page.locator('#the-bindings-input')).toHaveValue(/"var"/);
            const [response] = await Promise.all([
                page.waitForResponse(r => /\/provapi\/documents\/r\d+\.\w+$/.test(r.url())),
                page.locator(`#tab_instantiate input[type=submit][value=${format}]`).click(),
            ]);
            expect(response.status(), response.url()).toBe(200);
            expect(response.url()).toMatch(new RegExp(`\\.${format === 'json' ? 'json' : format}$`));
            const body = await response.text();
            expect(body, format).toContain(format === 'svg' ? '<svg' : 'operation1');
        });
    }
    // Clear empties the bindings
    await open(page);
    await tab(page, 'Instantiater');
    await page.locator('#the-bindings-input').fill('{"var": {}}');
    await page.locator('#bindings-examples-lnk').click();
    await page.locator('#tab_instantiate a').filter({ hasText: 'Clear' }).last().click();
    await expect(page.locator('#the-bindings-input')).toHaveValue('');
    expect(page.errors).toEqual([]);
});
