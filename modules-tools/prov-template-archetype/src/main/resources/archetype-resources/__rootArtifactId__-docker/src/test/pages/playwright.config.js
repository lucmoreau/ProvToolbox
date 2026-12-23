// The page tests (make test.pages): run in the Playwright image, on the compose stack's network.
// BASE_URL is the service's address seen from there (http://provtemplates:8080/<context>), PAGE the page under test.
const { defineConfig } = require('@playwright/test');

module.exports = defineConfig({
    testDir: './tests',
    // the tests share one database: they run one after the other, in the order of their files
    workers: 1,
    fullyParallel: false,
    timeout: 120000,
    expect: { timeout: 20000 },
    retries: 0,
    outputDir: '/results/artifacts',
    reporter: [['list'], ['html', { outputFolder: '/results/report', open: 'never' }], ['junit', { outputFile: '/results/junit.xml' }]],
    use: {
        baseURL: (process.env.BASE_URL || 'http://provtemplates:8080/').replace(/\/?$/, '/'),
        browserName: 'chromium',
        headless: true,
        viewport: { width: 1600, height: 1000 },
        // an action (a click, a fill) that cannot be done fails, rather than waiting for the whole test's time
        actionTimeout: 20000,
        navigationTimeout: 30000,
        trace: 'retain-on-failure',
        screenshot: 'only-on-failure',
    },
});
