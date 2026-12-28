// Long chains of records, and lattices whose paths double at each step, walked by the Navigator, the Slicer and a query
// of the Querier (queries/ancestors.sql): the service's recursive queries (backward and forward traversals), with their
// bounds. The records are made through the
// service's API; the templates are found in the catalogue: one whose output can be its own input (a link), one that
// joins two such outputs (a join), one that starts a chain (a start).
const { test, expect, open, tab, catalogue, caseValues, pick, post, query } = require('./page');

const CHAIN = 20;      // links after the start: CHAIN + 1 records
const LATTICE = 40;    // levels joined after the first two: each joins the two before, so paths grow as Fibonacci's numbers

// The templates of a chain, in a table T: link (input `in` and output `out` in T), join (two inputs and an output in T),
// start (an output in T, no input in T).
async function chainTemplates(page) {
    const cat = (await catalogue(page)).filter(t => !t.compositeOf);
    const ids = (t, list, table) => list.filter(v => t.kinds[v] === 'id' && t.tables[v] === table);
    for (const link of cat) {
        for (const out of link.outputs) {
            const table = link.tables[out];
            const ins = ids(link, link.inputs, table);
            if (link.kinds[out] !== 'id' || !table || ins.length === 0) continue;
            const join = cat.find(j => ids(j, j.inputs, table).length >= 2 && ids(j, j.outputs, table).length >= 1);
            const start = cat.find(s => ids(s, s.outputs, table).length >= 1 && ids(s, s.inputs, table).length === 0);
            return {
                table, link: { t: link, in: ins[0], out },
                join: join && { t: join, ins: ids(join, join.inputs, table).slice(0, 2), out: ids(join, join.outputs, table)[0] },
                start: start && { t: start, out: ids(start, start.outputs, table)[0] },
            };
        }
    }
    return null;
}

// A record of a template, its compulsory inputs given (values of case i), and the given identifiers.
async function record(page, t, i, ids) {
    const r = await post(page, { isA: t.fqn, ...caseValues(t, i, { emptyOptionals: true }), ...ids });
    return { t, ID: r.ID, r, node: `${t.name}_${r.ID}` };
}

// The start of a chain: a record of the start template, or else of the link with an identifier no record made.
async function root(page, c) {
    return c.start ? record(page, c.start.t, 0, {}) : record(page, c.link.t, 0, { [c.link.in]: 999999 });
}
const outOf = (c, rec) => rec.r[rec.t === c.link.t ? c.link.out : rec.t === (c.join && c.join.t) ? c.join.out : c.start.out];

async function chain(page, c, n) {
    const records = [await root(page, c)];
    for (let i = 1; i <= n; i++) records.push(await record(page, c.link.t, i, { [c.link.in]: outOf(c, records[i - 1]) }));
    return records;
}

// The graph a tab (navigator or slicer) drew: its nodes, and the notice of bounds that cut it, if any.
async function drawn(page, prefix) {
    const div = page.locator(`#${prefix}_div`);
    // a graph, or (a slice) the message that there is none: an empty picture and the message
    await expect(div.locator('svg').or(div.locator('p.text-danger')).first()).toBeVisible({ timeout: 60000 });
    const notice = div.locator('.alert-warning');
    return { nodes: (await div.locator('g.node title').allTextContents()).sort(), notice: (await notice.count()) ? await notice.innerText() : null };
}

async function bounds(page, prefix, depth, nodes) {
    await page.locator(`#${prefix}_max_depth`).fill(depth === undefined ? '' : String(depth));
    await page.locator(`#${prefix}_max_nodes`).fill(nodes === undefined ? '' : String(nodes));
}

// The Navigator from a record's variable, backward or forward, within bounds (none if not given).
async function navigate(page, rec, variable, forward, { depth, nodes } = {}) {
    await tab(page, 'Navigator');
    await pick(page, 'navigator-template', rec.t.name);
    await page.locator('#navigator_id').fill(String(rec.ID));
    await page.locator('#navigator_id').dispatchEvent('change');
    await page.locator('#toggle-direction').setChecked(forward);
    await pick(page, 'navigator-property', variable);
    await expect(page.locator('#navigator_property')).toHaveValue(variable);
    await page.locator('#navigator_style').selectOption('template.D');
    await bounds(page, 'navigator', depth, nodes);
    await page.evaluate(() => { document.querySelector('#navigator_div').innerHTML = ''; });
    const started = Date.now();
    await page.locator('#navigator_refresh').click();
    const graph = await drawn(page, 'navigator');
    return { ...graph, ms: Date.now() - started };
}

// The Slicer from a record's variable (upstream) to another's (downstream), within bounds (none if not given).
async function slice(page, up, upVariable, down, downVariable, { depth, nodes } = {}) {
    await tab(page, 'Slicer');
    for (const [side, rec, v] of [['up', up, upVariable], ['down', down, downVariable]]) {
        await pick(page, `slicer-${side}-template`, rec.t.name);
        await page.locator(`#slicer_${side}_id`).fill(String(rec.ID));
        await page.locator(`#slicer_${side}_id`).dispatchEvent('change');
        await pick(page, `slicer-${side}-property`, v);
        await expect(page.locator(`#slicer_${side}_property`)).toHaveValue(v);
    }
    await page.locator('#slicer_style').selectOption('template.D');
    await bounds(page, 'slicer', depth, nodes);
    await page.evaluate(() => { document.querySelector('#slicer_div').innerHTML = ''; });
    const started = Date.now();
    await page.locator('#slicer_refresh').click();
    const graph = await drawn(page, 'slicer');
    return { ...graph, ms: Date.now() - started };
}

const nodesOf = records => records.map(r => r.node).sort();

// The records an output of a record depends on, the record included, by the test query `ancestors` (the service's
// recursive backward traversal) run in the Querier, within a depth (its default if not given): as nodes' names.
async function ancestors(page, rec, variable, depth) {
    await tab(page, 'Querier');
    const params = { id: rec.ID, template: rec.t.name, property: variable, ...(depth === undefined ? {} : { depth }) };
    const r = await query(page, 'ancestors', JSON.stringify(params));
    expect(r.status(), await r.text()).toBe(200);
    await expect(page.locator('#query_result_pre')).toContainText(rec.t.name);
    const answer = await r.json();
    const rows = Array.isArray(answer[0]) ? answer.slice(1) : answer.map(o => [o.template, o.id]);
    return rows.map(([template, id]) => `${template}_${id}`).sort();
}
const variableOf = (c, rec) => rec.t === c.link.t ? c.link.out : rec.t === (c.join && c.join.t) ? c.join.out : c.start.out;

test.describe.configure({ mode: 'serial' });

let c, line;

test(`a chain of ${CHAIN + 1} records: the Navigator walks it whole, backward from its end and forward from its start`, async ({ page }) => {
    await open(page);
    c = await chainTemplates(page);
    test.skip(!c, 'no template of the catalogue takes its own output');
    line = await chain(page, c, CHAIN);
    const first = line[0], last = line[CHAIN];

    const backward = await navigate(page, last, c.link.out, false);
    expect(backward.nodes).toEqual(nodesOf(line));
    expect(backward.notice).toBeNull();

    const forward = await navigate(page, first, variableOf(c, first), true);
    expect(forward.nodes).toEqual(nodesOf(line));
    expect(forward.notice).toBeNull();

    // from the middle: what it depends on, and what depends on it
    const middle = line[CHAIN / 2];
    expect((await navigate(page, middle, c.link.out, false)).nodes).toEqual(nodesOf(line.slice(0, CHAIN / 2 + 1)));
    expect((await navigate(page, middle, c.link.out, true)).nodes).toEqual(nodesOf(line.slice(CHAIN / 2)));

    // the recursive query in the Querier: the same records, and fewer within a depth
    expect(await ancestors(page, last, c.link.out)).toEqual(nodesOf(line));
    expect(await ancestors(page, middle, c.link.out)).toEqual(nodesOf(line.slice(0, CHAIN / 2 + 1)));
    const near = await ancestors(page, last, c.link.out, 3);
    expect(near.length).toBeGreaterThan(1);
    expect(near).toEqual(nodesOf(line.slice(line.length - near.length)));
    expect(page.errors).toEqual([]);
});

test('the bounds of the Navigator: a walk cut by its depth or its number of nodes, which it says', async ({ page }) => {
    test.skip(!line, 'no chain');
    await open(page);
    const last = line[CHAIN];
    for (const [what, b] of [['depth', { depth: 5 }], ['nodes', { nodes: 6 }]]) {
        await test.step(`max ${what}`, async () => {
            const cut = await navigate(page, last, c.link.out, false, b);
            expect(cut.notice, 'the notice of the bounds').not.toBeNull();
            expect(cut.nodes.length).toBeGreaterThanOrEqual(2);
            expect(cut.nodes.length).toBeLessThan(line.length);
            // the nearest records, from the end backward
            expect(cut.nodes).toEqual(nodesOf(line.slice(line.length - cut.nodes.length)));
        });
    }
    // bounds the chain fits in: no notice
    const whole = await navigate(page, last, c.link.out, false, { depth: CHAIN + 1, nodes: 1000 });
    expect(whole.nodes).toEqual(nodesOf(line));
    expect(whole.notice).toBeNull();
    expect(page.errors).toEqual([]);
});

test('the Slicer: the whole chain between its ends, and no path within bounds too small, said', async ({ page }) => {
    test.skip(!line, 'no chain');
    await open(page);
    const first = line[0], last = line[CHAIN];
    const whole = await slice(page, first, variableOf(c, first), last, c.link.out);
    expect(whole.nodes).toEqual(nodesOf(line));
    expect(whole.notice).toBeNull();

    // a part of the chain: from its fifth record to its fifteenth
    const part = await slice(page, line[5], c.link.out, line[15], c.link.out);
    expect(part.nodes).toEqual(nodesOf(line.slice(5, 16)));

    const short = await slice(page, first, variableOf(c, first), last, c.link.out, { depth: 3 });
    expect(short.notice, 'the notice of the bounds').not.toBeNull();
    expect(short.nodes).toEqual([]);
    await expect(page.locator('#slicer_div p.text-danger')).toHaveText('No path found within these bounds.');
    expect(page.errors).toEqual([]);
});

test(`a lattice of ${LATTICE + 2} records whose paths double: each record drawn once, quickly`, async ({ page }) => {
    test.setTimeout(300000);
    await open(page);
    c = c || await chainTemplates(page);
    test.skip(!c || !c.join, 'no template of the catalogue joins two of its outputs');
    // x0 the root, x1 a link from it, then each x(i) joins x(i-1) and x(i-2): about 1.6^i paths from x(i) back to x0
    const xs = [await root(page, c)];
    xs.push(await record(page, c.link.t, 1, { [c.link.in]: outOf(c, xs[0]) }));
    for (let i = 2; i < LATTICE + 2; i++) {
        xs.push(await record(page, c.join.t, i, { [c.join.ins[0]]: outOf(c, xs[i - 1]), [c.join.ins[1]]: outOf(c, xs[i - 2]) }));
    }
    const top = xs[xs.length - 1];

    const backward = await navigate(page, top, c.join.out, false);
    expect(backward.nodes).toEqual(nodesOf(xs));
    expect(backward.notice).toBeNull();
    expect(backward.ms, 'the walk takes').toBeLessThan(30000);

    const forward = await navigate(page, xs[0], variableOf(c, xs[0]), true);
    expect(forward.nodes).toEqual(nodesOf(xs));

    const sliced = await slice(page, xs[0], variableOf(c, xs[0]), top, c.join.out);
    expect(sliced.nodes).toEqual(nodesOf(xs));
    expect(sliced.ms, 'the slice takes').toBeLessThan(30000);

    const started = Date.now();
    expect(await ancestors(page, top, c.join.out)).toEqual(nodesOf(xs));
    const queried = Date.now() - started;
    console.log(`lattice of ${xs.length}: backward ${backward.ms} ms, forward ${forward.ms} ms, slice ${sliced.ms} ms, query ${queried} ms`);
    expect(page.errors).toEqual([]);
});
