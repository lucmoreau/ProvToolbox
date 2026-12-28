// The Activity tab: the counts the service keeps of its load (ps.statements, ps.records, ps.statements.failed, in the
// activity_log table), as a table per kind and window, and as a chart per window. A known load is made through the API:
// the counts must grow by it exactly, the page must show what the service answers, and its charts must add up.
const { test, expect, open, tab, catalogue, caseValues } = require('./page');

const TYPE = 'application/vnd.kcl.prov-template+json';
const KINDS = ['ps.records', 'ps.statements', 'ps.statements.failed'];
const WINDOWS = ['minute', 'hour', 'day', 'week'];
const STEPS = { minute: 10, hour: 60, day: 1800, week: 21600 };

// Posts a message of several records, as the page does: its answer (one entry per record written), or its status.
async function message(page, beans, status = 200) {
    const r = await page.request.post('provapi/statements/', { headers: { 'Content-Type': TYPE, 'Accept': TYPE }, data: JSON.stringify(beans) });
    expect(r.status(), (await r.text()).slice(0, 300)).toBe(status);
    return status === 200 ? (await r.json()).length : 0;
}

const getJson = async (page, path) => {
    const r = await page.request.get(path, { headers: { 'Accept': 'application/json' } });
    expect(r.status(), path).toBe(200);
    return r.json();
};
const summary = async page => {
    const s = await getJson(page, 'provapi/activity/summary.json');
    return { s, kinds: Object.fromEntries(s.kinds.map(k => [k.kind, k])) };
};
const series = (page, w) => getJson(page, `provapi/activity/series.json?window=${w}`);
const total = (points, kind) => points.filter(p => p.kind === kind).reduce((n, p) => n + p.count, 0);
const count = (kinds, kind, w) => (kinds[kind] ? kinds[kind][w] : 0);

// The chart the page drew: its title and, per trace, its kind, steps and counts (Plotly keeps them on its div).
const chart = page => page.locator('#activity_plot_div').evaluate(div => ({
    title: div.layout && div.layout.title && div.layout.title.text,
    barmode: div.layout && div.layout.barmode,
    showlegend: div.layout && div.layout.showlegend,
    traces: (div.data || []).map(t => ({ name: t.name, type: t.type, x: t.x.map(d => new Date(d).getTime()), y: t.y })),
}));

// The table the page drew: per kind, its description and counts (numbers as the page writes them, 1,234).
async function table(page) {
    const rows = {};
    for (const tr of await page.locator('#activity_summary_body tr').all()) {
        const cells = await tr.locator('td').allInnerTexts();
        const n = i => Number(cells[i].replace(/[^0-9]/g, ''));
        rows[cells[0].trim()] = { description: cells[1], minute: n(2), hour: n(3), day: n(4), week: n(5), seen: cells[6] };
    }
    return rows;
}

test('the Activity: a known load counted exactly, in the table and the charts of each window, refreshed and paused', async ({ page }) => {
    await open(page);
    const simple = (await catalogue(page)).find(t => !t.compositeOf);
    const bean = i => ({ isA: simple.fqn, ...caseValues(simple, i, { emptyOptionals: true }) });

    // the load: messages of one record, a message of three, and messages that fail (a template the service has not)
    const before = (await summary(page)).kinds;
    let records = 0;
    for (let i = 0; i < 4; i++) records += await message(page, [bean(i)]);
    records += await message(page, [bean(4), bean(5), bean(6)]);
    for (let i = 0; i < 2; i++) await message(page, [{ isA: 'org.example.NoSuchTemplate' }], 400);
    expect(records).toBe(7);
    const delta = { 'ps.statements': 5, 'ps.records': records, 'ps.statements.failed': 2 };

    // the service's counts: grown by the load exactly, in every window (the load is seconds old: in the last minute too)
    const { s, kinds: after } = await summary(page);
    expect(s.enabled).toBe(true);
    expect(s.windows).toEqual(WINDOWS);
    for (const kind of KINDS) {
        expect(after[kind], kind).toBeDefined();
        expect(after[kind].description, kind).toBeTruthy();
        for (const w of ['hour', 'day', 'week']) expect(count(after, kind, w) - count(before, kind, w), `${kind} ${w}`).toBe(delta[kind]);
        expect(count(after, kind, 'minute'), `${kind} minute`).toBeGreaterThanOrEqual(delta[kind]);
        const k = after[kind];
        expect(k.minute <= k.hour && k.hour <= k.day && k.day <= k.week, `${kind}: ${JSON.stringify(k)}`).toBe(true);
        expect(Date.now() - new Date(k.last_seen).getTime(), `${kind} last seen`).toBeLessThan(60000);
    }

    // the series of each window: steps of its width, from the start of the window; adding up to the summary's counts
    // (the run's store holds the run's load only: all of it in the last hour)
    for (const w of WINDOWS) {
        const sr = await series(page, w);
        expect(sr.window).toBe(w);
        expect(sr.step_seconds).toBe(STEPS[w]);
        for (const p of sr.points) expect(new Date(p.step).getTime() % (STEPS[w] * 1000), `${w} ${p.step}`).toBe(0);
        for (const kind of KINDS) {
            if (w === 'minute') expect(total(sr.points, kind), `${kind} ${w}`).toBeGreaterThanOrEqual(delta[kind]);
            else expect(total(sr.points, kind), `${kind} ${w}`).toBe(count(after, kind, w));
        }
    }

    // the page: its table is the service's summary, its chart per window the service's series
    await tab(page, 'Activity');
    await page.locator('#activity_pause').click();       // no refresh of its own while it is checked
    await expect(page.locator('#activity_pause')).toHaveText('Resume');
    for (const w of WINDOWS) {
        await test.step(`the ${w}`, async () => {
            await page.locator('#activity_window').selectOption(w);
            await page.locator('#activity_refresh_now').click();
            await expect(page.locator('#activity_status')).toContainText('paused');
            const expected = (await summary(page)).kinds;
            const sr = await series(page, w);
            await expect.poll(async () => (await chart(page)).title).toContain(`over the last ${w} (per ${STEPS[w]} s step)`);
            const rows = await table(page);
            for (const kind of KINDS) {
                for (const c of WINDOWS) expect(rows[kind][c], `the table: ${kind} ${c}`).toBe(expected[kind][c]);
                expect(rows[kind].description).toBe(expected[kind].description);
                expect(rows[kind].seen).toMatch(/^\d+ s ago$/);
            }
            const ch = await chart(page);
            // the title and the legend, apart
            const [title, legend] = await Promise.all(['.gtitle', '.legend'].map(c => page.locator(`#activity_plot_div ${c}`).first().boundingBox()));
            expect(title.y + title.height, `the title (${JSON.stringify(title)}) above the legend (${JSON.stringify(legend)})`).toBeLessThanOrEqual(legend.y);
            expect(ch.barmode).toBe('stack');
            expect(ch.showlegend).toBe(true);
            expect(ch.traces.map(t => t.name)).toEqual(KINDS);
            for (const t of ch.traces) {
                expect(t.type).toBe('bar');
                // dense: a bar per step of the window, steps apart; together the kind's series
                expect(t.x.length, `${w} steps`).toBeGreaterThanOrEqual(Math.floor({ minute: 60, hour: 3600, day: 86400, week: 604800 }[w] / STEPS[w]));
                for (let i = 1; i < t.x.length; i++) expect(t.x[i] - t.x[i - 1]).toBe(STEPS[w] * 1000);
                expect(t.y.reduce((a, b) => a + b, 0), `the chart: ${t.name} ${w}`).toBeGreaterThanOrEqual(total(sr.points, t.name) - (w === 'minute' ? delta[t.name] : 0));
                if (w !== 'minute') expect(t.y.reduce((a, b) => a + b, 0), `the chart: ${t.name} ${w}`).toBe(total(sr.points, t.name));
            }
        });
    }

    // paused: no refresh; resumed, every second (the field), with the new load
    const asked = [];
    page.on('request', r => { if (r.url().includes('/activity/summary.json')) asked.push(Date.now()); });
    await page.locator('#activity_refresh').fill('1');
    await page.locator('#activity_refresh').dispatchEvent('change');
    await page.waitForTimeout(2500);
    expect(asked.length, 'refreshes while paused').toBe(0);
    await message(page, [bean(7)]);
    await page.locator('#activity_window').selectOption('hour');
    await page.locator('#activity_pause').click();
    await expect(page.locator('#activity_pause')).toHaveText('Pause');
    await expect(page.locator('#activity_status')).toContainText('every 1 s');
    await expect.poll(() => asked.length, { timeout: 10000 }).toBeGreaterThanOrEqual(3);
    await expect.poll(async () => (await table(page))['ps.records'].hour).toBe(count(after, 'ps.records', 'hour') + 1);
    // a hidden tab is not refreshed
    await tab(page, 'Composer');
    const n = asked.length;
    await page.waitForTimeout(2500);
    expect(asked.length, 'refreshes while the tab is hidden').toBeLessThanOrEqual(n + 1);
    expect(page.errors).toEqual([]);
});
