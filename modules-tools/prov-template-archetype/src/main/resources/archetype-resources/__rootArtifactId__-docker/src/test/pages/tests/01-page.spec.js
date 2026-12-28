// The page opens with no JavaScript error, without JSweet, and knows its catalogue.
const { test, expect, open, catalogue } = require('./page');

test('the page opens without error and loads no JSweet', async ({ page }) => {
    const scripts = [];
    page.on('request', r => { if (r.resourceType() === 'script') scripts.push(r.url()); });
    await open(page);
    expect(scripts.some(u => /past-bundle\.js$/.test(u)), 'past-bundle.js loaded').toBe(true);
    expect(scripts.filter(u => /j4ts|candies|\/js\/bundle\.js$/.test(u)), 'no JSweet script').toEqual([]);
    for (const name of ['Composer', 'Documentation', 'CSV Logger', 'Browser', 'Navigator', 'Slicer', 'Querier', 'Activity', 'Instantiater', 'API']) {
        await expect(page.getByRole('tab', { name, exact: true })).toBeVisible();
    }
    expect(page.errors).toEqual([]);
});

test('the catalogue: every builder has its names, and every variable its type', async ({ page }) => {
    await open(page);
    const cat = await catalogue(page);
    expect(cat.length).toBeGreaterThan(0);
    for (const t of cat) {
        expect(t.fqn, 'fully qualified name').toMatch(/\./);
        expect(t.name).toBeTruthy();
        if (t.compositeOf) {
            expect(cat.map(c => c.fqn), t.fqn + ': the template it is composed of').toContain(t.compositeOf);
        } else {
            expect(Object.keys(t.types).length, t.fqn + ': its bindings ' + t.cbindings).toBeGreaterThan(0);
            for (const v of t.inputs.concat(t.outputs)) expect(t.types[v], t.fqn + ': type of ' + v).toBeTruthy();
        }
    }
    console.log(cat.map(t => t.fqn + (t.compositeOf ? ' (composite)' : ' ' + JSON.stringify(t.types))).join('\n'));
    expect(page.errors).toEqual([]);
});
