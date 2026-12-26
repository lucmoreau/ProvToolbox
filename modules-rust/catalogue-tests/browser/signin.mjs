// form2.html in a headless browser, delivered by the Rust server, whose people sign in: T84, docs/design/RUST-SIGNIN-DESIGN.md §8.
//
//   node signin.mjs PROGRAM WEBAPP CHROME
//
// PROGRAM: the server of the catalogue plead (plead_catalogue_server); WEBAPP: the directory of a built service-templates (it has form2.html and
// WEB-INF/lib); CHROME: a headless Chrome. It is run by hand: it needs Node 22, PostgreSQL's programs, unzip, and the public sites from which the
// page loads two files. It makes a cluster of PostgreSQL, an issuer and a folder of its own, and removes them.
import { execFileSync, spawn } from 'node:child_process';
import { createHash, generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { cpSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { createServer as listener } from 'node:net';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';

const [program, webapp, chrome] = process.argv.slice(2);
const HOSTILE = 'joe<img src=x onerror="window.ran=1">';
const work = mkdtempSync(join(tmpdir(), 'pss-'));
const started = [];
const checks = [];
const check = (what, ok, more = '') => { checks.push(ok); console.log(`${ok ? 'ok  ' : 'FAIL'} ${what}${ok ? '' : ' ' + JSON.stringify(more)}`); };
const sleep = (ms) => new Promise((done) => setTimeout(done, ms));
const freePort = () => new Promise((done) => { const l = listener(); l.listen(0, '127.0.0.1', () => { const { port } = l.address(); l.close(() => done(port)); }); });
async function until(what, ask, times = 100) {
  for (let i = 0; i < times; i++) { try { const said = await ask(); if (said) return said; } catch { /* not yet */ } await sleep(100); }
  throw new Error(`waited in vain for ${what}`);
}

// ---- the issuer: a page with a button, and the tokens
const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const b64 = (x) => Buffer.from(typeof x === 'string' ? x : JSON.stringify(x)).toString('base64url');
const token = (claims) => { const m = `${b64({ alg: 'RS256', kid: 'k' })}.${b64(claims)}`; return `${m}.${sign('RSA-SHA256', Buffer.from(m), privateKey).toString('base64url')}`; };
const issuerPort = await freePort();
const issuer = `http://127.0.0.1:${issuerPort}`;
const codes = new Map();
const state = { refuse: false, life: 300, loggedOut: 0, signedIn: 0 };
const web = createServer(async (request, response) => {
  const url = new URL(request.url, issuer);
  let body = ''; for await (const chunk of request) body += chunk;
  const json = (status, said) => { response.writeHead(status, { 'Content-Type': 'application/json' }); response.end(JSON.stringify(said)); };
  if (url.pathname === '/.well-known/openid-configuration') return json(200, { issuer, jwks_uri: `${issuer}/keys`, authorization_endpoint: `${issuer}/auth`, token_endpoint: `${issuer}/token`, end_session_endpoint: `${issuer}/logout` });
  if (url.pathname === '/keys') return json(200, { keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'k', use: 'sig', alg: 'RS256' }] });
  if (url.pathname === '/auth') { response.writeHead(200, { 'Content-Type': 'text/html' }); return response.end(`<title>issuer</title><form method="post" action="/enter?${url.searchParams}"><button id="enter">Enter</button></form>`); }
  if (url.pathname === '/enter') {
    const code = randomBytes(8).toString('hex'); codes.set(code, url.searchParams); state.signedIn++;
    response.writeHead(302, { Location: `${url.searchParams.get('redirect_uri')}?code=${code}&state=${url.searchParams.get('state')}` }); return response.end();
  }
  if (url.pathname === '/token') {
    const form = new URLSearchParams(body); const sent = codes.get(form.get('code')); codes.delete(form.get('code'));
    const renewed = form.get('grant_type') === 'refresh_token' && !state.refuse;
    if (!renewed && (!sent || sent.get('code_challenge') !== createHash('sha256').update(form.get('code_verifier')).digest('base64url'))) return json(400, { error: 'invalid_grant' });
    const now = Math.floor(Date.now() / 1000); const claims = { iss: issuer, sub: 'u1', azp: 'store', preferred_username: HOSTILE };
    return json(200, { access_token: token({ ...claims, exp: now + state.life }), id_token: token({ ...claims, aud: 'store', exp: now + 300, nonce: sent?.get('nonce') }), refresh_token: 'r' });
  }
  if (url.pathname === '/logout') { state.loggedOut++; response.writeHead(302, { Location: url.searchParams.get('post_logout_redirect_uri') }); return response.end(); }
  json(404, {});
});

// ---- the browser, by its own protocol
async function browser(port) {
  const { webSocketDebuggerUrl } = await until('the browser', async () => (await fetch(`http://127.0.0.1:${port}/json/version`)).json());
  const socket = new WebSocket(webSocketDebuggerUrl); await new Promise((done) => { socket.onopen = done; });
  let next = 0; const waiting = new Map();
  socket.onmessage = ({ data }) => { const said = JSON.parse(data); const w = waiting.get(said.id); if (w) { waiting.delete(said.id); said.error ? w[1](new Error(said.error.message)) : w[0](said.result); } };
  const send = (method, params = {}, sessionId) => new Promise((...w) => { const id = ++next; waiting.set(id, w); socket.send(JSON.stringify({ id, method, params, sessionId })); });
  return {
    async tab(address) {
      const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
      const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
      const tab = {
        go: (to) => send('Page.navigate', { url: to }, sessionId),
        async run(expression) {
          const { result, exceptionDetails } = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true }, sessionId);
          if (exceptionDetails) throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
          return result.value;
        },
        until: (what, expression) => until(what, () => tab.run(expression)),
      };
      await send('Page.enable', {}, sessionId); await tab.go(address);
      return tab;
    },
    cookies: async () => (await send('Storage.getCookies')).cookies,
  };
}

try {
  // the folder of the pages: this checkout's form2.html, completed as the built one was, and the files of the webjars
  const pages = join(work, 'pages'); mkdirSync(pages);
  const built = readFileSync(join(webapp, 'form2.html'), 'utf8');
  const context = built.match(/href="([^"]*)\/webjars\/bootstrap\//)[1];
  for (const file of readdirSync(webapp)) if (!['WEB-INF', 'META-INF'].includes(file)) cpSync(join(webapp, file), join(pages, file), { recursive: true });
  for (const jar of readdirSync(join(webapp, 'WEB-INF/lib'))) { try { execFileSync('unzip', ['-qo', join(webapp, 'WEB-INF/lib', jar), 'META-INF/resources/*', '-d', join(work, 'jars')], { stdio: 'ignore' }); } catch { /* none in this jar */ } }
  cpSync(join(work, 'jars/META-INF/resources'), pages, { recursive: true });
  // (each name takes the value that it had when the page was built: read where the line of the source and the built line differ)
  const source = readFileSync(join(dirname(fileURLToPath(import.meta.url)), '../../../modules-services2/service-templates/src/main/webapp.filter/form2.html'), 'utf8');
  const values = { 'service.context': context }; const builtLines = built.split('\n');
  for (const line of source.split('\n').filter((l) => /\$\{[\w.-]+\}/.test(l))) {
    const names = []; const pattern = new RegExp('^' + line.split(/\$\{([\w.-]+)\}/).map((part, i) => (i % 2 ? (names.push(part), '(.*?)') : part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))).join('') + '$');
    const found = builtLines.map((l) => l.match(pattern)).find(Boolean); if (found) names.forEach((name, i) => { values[name] ??= found[i + 1]; });
  }
  writeFileSync(join(pages, 'form2.html'), source.replace(/\$\{([\w.-]+)\}/g, (all, name) => values[name] ?? all));

  // the database, the issuer, the server, the browser
  const data = join(work, 'pg'); const dbPort = await freePort(); const quiet = { stdio: 'ignore' };
  execFileSync('initdb', ['-D', data, '-U', 'provstore', '-A', 'trust', '-E', 'UTF8', '--no-locale'], quiet);
  execFileSync('pg_ctl', ['-D', data, '-o', `-p ${dbPort} -c listen_addresses=127.0.0.1 -c unix_socket_directories= -c fsync=off`, '-l', join(work, 'pg.log'), '-w', 'start'], quiet);
  started.push(() => execFileSync('pg_ctl', ['-D', data, '-m', 'immediate', '-w', 'stop'], quiet));
  execFileSync('createdb', ['-h', '127.0.0.1', '-p', dbPort, '-U', 'provstore', 'pages']);
  await new Promise((done) => web.listen(issuerPort, '127.0.0.1', done)); started.push(() => { web.closeAllConnections(); web.close(); });
  const port = await freePort(); const own = `http://localhost:${port}`;
  const env = { ...process.env, PROVSTORE_DATABASE: `host=127.0.0.1 port=${dbPort} user=provstore dbname=pages`, PROVSTORE_LISTEN: `127.0.0.1:${port}`, PROVSTORE_BEARER_ISSUER: issuer, PROVSTORE_BEARER_LEEWAY: '0', PROVSTORE_SIGNIN_CLIENT: 'store', PROVSTORE_PUBLIC_URL: own, PROVSTORE_PATH_PREFIX: `${context}/provapi`, PROVSTORE_CONTEXT: context, PROVSTORE_PAGES: pages };
  execFileSync(program, ['install'], { env, stdio: 'ignore' });
  let log = ''; const server = spawn(program, [], { env }); server.stderr.on('data', (d) => { log += d; }); started.push(() => server.kill());
  await until('the server', async () => (await fetch(`${own}/health`)).ok);
  const debug = await freePort(); const shell = spawn(chrome, [`--remote-debugging-port=${debug}`, `--user-data-dir=${join(work, 'profile')}`, '--no-first-run', 'about:blank'], { stdio: 'ignore' }); started.push(() => shell.kill());
  const chromium = await browser(debug);

  // the way in
  const page = `${own}${context}/form2.html`;
  const tab = await chromium.tab(`${page}?a=b`);
  await tab.until('the page of the issuer', `!!document.getElementById('enter')`);
  await tab.run(`document.getElementById('enter').click()`);
  await tab.until('the page', `location.href.startsWith(${JSON.stringify(page)}) && document.readyState === 'complete' && typeof tm === 'object'`);
  check('the browser is back at the page asked for, with its query', (await tab.run('location.href')) === `${page}?a=b`);
  await tab.until('who is signed in', `document.getElementById('session_line').style.display === ''`);
  check('the page says who is signed in, as text', (await tab.run(`document.getElementById('session_principal').textContent`)) === HOSTILE && !(await tab.run('window.ran')));
  const cookie = (await chromium.cookies()).filter((c) => c.name.startsWith('provstore_'));
  check('one cookie, which a script cannot read', cookie.length === 1 && cookie[0].httpOnly && cookie[0].sameSite === 'Lax' && (await tab.run('document.cookie')) === '', cookie);
  check('the page has its templates', (await tab.run(`document.querySelectorAll('.dropdown-menu a').length`)) > 5);

  // the Composer: the template manager draws in every form of the page, and empties them all, so the sign-out must not be one
  await tab.run(`document.querySelector('#template-dropdown-composer a[data-tmpl*="ransforming"]').click()`); await sleep(500);
  check('the Composer draws the form of a template, and the way out is still there', await tab.run(`!!document.querySelector('#template-form form [name="isA"]') && !!document.querySelector('#session_line button')`), await tab.run(`document.getElementById('session_line').innerHTML.slice(0, 300)`));

  // a record, whose value and principal hold HTML
  const record = { isA: 'org.openprovenance.prov.template.library.plead.PleadTransforming', filename: '"><script>window.opener.ran=1;window.ran=1</script><img src=x onerror="window.ran=1">', file: 1, method: 2, n_rows: 3 };
  const type = 'application/vnd.kcl.prov-template+json';
  const post = (body) => `new Promise((done) => { const x = new XMLHttpRequest(); x.open('POST', SUBMISSION_URL.replace(/\\/$/, '')); x.setRequestHeader('Content-Type', '${type}'); x.setRequestHeader('Accept', '${type}'); x.onloadend = () => done({ status: x.status, text: x.responseText }); x.send(${JSON.stringify(JSON.stringify(body))}); })`;
  const made = await tab.run(post(record));
  check('the page records', made.status === 200, made);
  const id = JSON.parse(made.text)[0].ID;
  await tab.run(`(() => { const s = document.getElementById('browser_base_relation'); if (![...s.options ?? []].some((o) => o.value === 'file')) { const o = document.createElement('option'); o.value = 'file'; s.appendChild(o); } s.value = 'file'; submitBrowse(); })()`);
  await tab.until('the table', `document.querySelectorAll('#browser_list tbody a').length > 0`); await sleep(500);
  const table = await tab.run(`document.getElementById('browser_list').textContent`);
  check('the table of the Browser has the principal as text, and nothing of it runs', table.includes(HOSTILE) && !(await tab.run('window.ran')), table);

  // its drawing, opened as a link of the page opens it
  // (not by the link of the table: it names the template by its table, which neither this server nor the Java service takes, T83)
  const link = `${own}${context}/provapi/template/${record.isA}/${id}.svg`;
  await tab.run(`window.open(${JSON.stringify(link)}, '_blank'); true`);
  const drawing = await chromium.tab(link);
  await drawing.until('the drawing', `document.documentElement?.nodeName === 'svg'`);
  check('the drawing opens in the session, and no script of it runs', !(await tab.run('window.ran')) && (await drawing.run(`document.documentElement.textContent`)).includes('<script>') && !(await drawing.run('window.ran')), link);
  const inline = await drawing.run(`(() => { const s = document.createElementNS('http://www.w3.org/2000/svg', 'script'); s.textContent = 'window.ran=1'; document.documentElement.appendChild(s); return !!window.ran; })()`);
  check('were there one, it would not run', inline === false);

  // another site's page
  const evil = await chromium.tab(`${issuer}/auth?x=1`);
  await evil.until('the other page', `!!document.getElementById('enter')`);
  const crossed = await evil.run(`fetch(${JSON.stringify(`${own}${context}/provapi/statements`)}, { method: 'POST', credentials: 'include', mode: 'no-cors', headers: { 'Content-Type': 'text/plain' }, body: '{}' }).then((r) => r.type)`);
  const read = await evil.run(`fetch(${JSON.stringify(`${own}${context}/session`)}, { credentials: 'include' }).then((r) => r.text(), () => 'unread')`);
  check('another site reads nothing of the session', crossed === 'opaque' && read === 'unread', { crossed, read });

  // the session over: the page says so, and keeps what was typed; signed in again in another tab, it goes on
  await tab.run(`(() => { const i = document.createElement('input'); i.id = 'typed'; i.value = 'kept'; document.body.appendChild(i); })()`);
  const name = cookie[0].value; server.kill('SIGKILL'); await sleep(500);
  const second = spawn(program, [], { env }); second.stderr.on('data', (d) => { log += d; }); started.push(() => second.kill());
  await until('the server again', async () => (await fetch(`${own}/health`)).ok);
  const refused = await tab.run(post(record));
  check('without session, a request is refused and the page says it', refused.status === 401 && (await tab.run(`document.getElementById('session_over').style.display`)) === '', refused);
  const again = await chromium.tab(await tab.run(`document.querySelector('#session_over a').href`));
  await again.until('the issuer', `!!document.getElementById('enter')`); await again.run(`document.getElementById('enter').click()`);
  await again.until('the page', `typeof tm === 'object'`);
  const resumed = await tab.run(post(record));
  check('signed in again in another tab, the first goes on, with what was typed', resumed.status === 200 && (await tab.run(`document.getElementById('session_over').style.display`)) === 'none' && (await tab.run(`document.getElementById('typed').value`)) === 'kept', resumed);

  // the way out
  await tab.run(`document.querySelector('#session_line button').click()`);
  await tab.until('the end', `document.body?.textContent.includes('You are signed out')`);
  check('signed out, here and at the issuer', state.loggedOut === 1 && !(await chromium.cookies()).some((c) => c.name.startsWith('provstore_')));
  await tab.go(page); await tab.until('the issuer', `!!document.getElementById('enter')`);
  check('and the page asks to sign in', true);
  check('no cookie or token in the log', !log.includes(name) && !log.includes('eyJ') && !log.includes('joe'), log.slice(0, 500));
} catch (e) {
  check('the whole way', false, String(e.stack ?? e));
} finally {
  for (const stop of started.reverse()) { try { stop(); } catch { /* it ended */ } }
  await sleep(500);
  rmSync(work, { recursive: true, force: true });
}
console.log(`${checks.filter(Boolean).length} of ${checks.length}`);
process.exit(checks.every(Boolean) ? 0 : 1);
