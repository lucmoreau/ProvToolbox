# Browser sign-in for the provenance server in Rust: design

Status: **approved by Luc 2026-12-26, with every recommendation of S1–S8; built the same day, but for the trial with a real Keycloak (§9.1).** Asked for by Luc: the server signs people in itself, through an OpenID Connect issuer
(Keycloak, for example), with no proxy to do it, and **sign-in is on by default** ("By default server should have signin on").
The questions S1–S8 are in §11, ruled as recommended.

Read with [RUST-PROVENANCE-STORE-DESIGN.md](RUST-PROVENANCE-STORE-DESIGN.md), §8 (the server) and §8.3 (the bearer token), which this
extends. Grounded in `62d090d3e`. §10 says what was looked at and what was not tried.

## 1. The need

The server checks a bearer token, and answers 401 without one. A program sends a token; a person with a browser cannot. So `form2.html`
is of no use on a secured store: its requests are refused, and so are the links it makes to documents and drawings, which the browser opens as
ordinary pages, without an `Authorization` header. (That is also why a sign-in done by the page's own JavaScript would not do.) The
Java service sends the browser to the issuer (pac4j) and keeps a session.

**In scope**: the sign-in and its session; sign-out; the settings; the delivery of the pages by the server (§6); what the pages need to work with it.

**Out of scope**: accounts and passwords (the issuer's); a sign-in with GitHub, which is not OpenID Connect and which the Java
service has apart; sessions shared by several servers, or kept over a restart; sign-out started by the issuer (back-channel logout);
access tokens that are not JWTs.

## 2. The design in one page

1. A setting, `access`, says how the server knows who asks. Its default is `signin`. The server does not start if a setting that this
   needs is missing, and says which. Running without any check is possible, by `"access": "open"` and in no other way (§3).
2. A browser that opens a page without a session is sent to the issuer, and comes back to the page it asked for. Anything else without
   a session or a token is answered 401, as today (§4).
3. The tokens stay in the server's memory. The browser has a cookie that names its session and says nothing else (§5).
4. Each request of a session passes the check that a bearer token passes today: issuer, audience, client, role. The principal is
   taken from the same claim. A record made in the browser and one made by a program with that person's token have the same principal.
5. A request that carries a bearer token is checked as today, with sign-in on or not.
6. The server delivers a folder of files, `form2.html` and what it loads, at the same address as its own (§6).

## 3. How the server knows who asks: the setting `access`

| `access` | Who asks | Needs | |
|---|---|---|---|
| `signin` (default) | a session, or a bearer token | `bearer_issuer`, `signin_client`, `public_url` | this design |
| `token` | a bearer token only | `bearer_issuer` or `bearer_keys` | §8.3 of the store's design, as today |
| `proxy` | the header of a proxy | `principal_header` | as today |
| `open` | nobody is asked: the principal is always `nil` | – | today's default; for tests and comparisons |

- A server that is not told what its `access` needs does not start. For instance, with no setting at all:
  `sign-in is on, and needs bearer_issuer, signin_client and public_url; "access" can be token, proxy or open instead`.
- A setting that belongs to another value of `access` is refused, as `principal_header` beside `bearer_issuer` is today: it would be
  believed to be in force. So `open` with an issuer named does not start.
- With `open`, the log says so at the start, as a warning; and once more if the server listens beyond the loopback address.
- `install` opens no server and asks for none of this.
- A program that uses the library meets the same rule: `Server::new` refuses the same configurations.

**This changes existing set-ups.** A server that names no issuer must now say `"access": "open"` (`PROVSTORE_ACCESS=open`); one that checks tokens
only, `token`; one behind a proxy, `proxy`. In this repository: the guide's first example, both Dockerfiles' comments, and
the configurations of the tests. It is to be said at the head of the guide's section on configuration.

*Why one setting with four values, and not `signin: false`*: with that, a server that had meant to check tokens and lost its issuer's name
would run open. Here each way of running is named, and none is reached by leaving something out.

### The settings of the sign-in

| Name | Default | |
|---|---|---|
| `signin_client` | (required) | the identifier of the client that the issuer has for this server |
| `signin_secret_file` | none | the file of the client's secret; or the secret itself in `PROVSTORE_SIGNIN_SECRET`, and never in the configuration's file. None: a public client, protected by PKCE |
| `signin_scopes` | `openid profile` | what is asked of the issuer; `openid` is required |
| `signin_idle` | 3600 | seconds without a request after which a session ends |
| `signin_max` | 36000 | seconds after which a session ends whatever happens |
| `signin_sessions` | 1000 | sessions open at once |
| `issuer_address` | `bearer_issuer` | where the server itself reaches the issuer, if not at the address that the browser uses |
| `context` | `path_prefix` | the path under which are the pages and the addresses of the sign-in (§4, §6); `path_prefix` is equal to it or under it |
| `pages` | none | the folder of files to deliver (§6) |

Used as they are: `bearer_issuer`, `bearer_ca` (now for every request to the issuer), `bearer_audience`, `bearer_role` and the
other `bearer_*`; `public_url`, the scheme and host by which browsers reach the server. The address of return is made from `public_url`, never from
the `Host` of a request, which the client writes.

If `bearer_clients` is named and `signin_client` is not among them, the server does not start: everybody who signed in would be refused.

**An issuer with two addresses** (containers). The issuer's name, `iss`, is `bearer_issuer`, the address that browsers use. With
`issuer_address`, the server asks for the issuer's configuration there. Of the addresses found in it, those that the server calls
(tokens, keys) are put under `issuer_address` if they start with `bearer_issuer`; those that the browser is sent to (sign-in,
sign-out) are put under `bearer_issuer` if they start with `issuer_address`. The `issuer` it states must still be `bearer_issuer`.

**At the issuer**, the client needs the flow by authorization code; the addresses of return `<public_url><context>/callback` and, after
sign-out, `<public_url><context>/signout`; and, if `bearer_audience` is named, access tokens that carry that audience: Keycloak puts there only what a mapper of the
client adds. The guide is to say this step by step.

## 4. The sign-in

**What is sent to the issuer.** A request without session and without `Authorization` is the navigation of a browser if it is a `GET`, and
`Sec-Fetch-Mode` is `navigate` and `Sec-Fetch-Dest` is `document`. Browsers send these headers over HTTPS and to the loopback address only; without them,
it is one if its `Accept` names `text/html` and it has no `X-Requested-With`. It is answered 302. Every other request is answered 401 with JSON, as today, so a
program, and the page's JavaScript, never receive a page to sign in on. `GET /health` stays open.

| Address, under `context` | |
|---|---|
| `GET /signin?to=…` | goes to the issuer, then to `to`. The redirection of a navigation does the same without passing here |
| `GET /callback` | where the issuer sends the browser back. The Java service has the same address |
| `POST /signout` | ends the session, then the issuer's; `GET`, a page that says so, to which the issuer sends the browser back |
| `GET /session` | 200 with `{"principal": …, "ends_in": seconds}`, or 401: for a page to say who is signed in |

These come before a file of the same name in `pages`.

**The steps.**

1. The server draws `state`, `nonce` and the PKCE verifier (32 bytes of the system's randomness each), and sends the browser to the issuer: `response_type=code`,
   `code_challenge_method=S256`.
2. What it must remember until the return (these three, the address asked for, the time) goes in a cookie, encrypted and
   authenticated (AES-256-GCM of `ring`, with a key drawn at the start of the server), for ten minutes, one cookie per attempt so that two tabs can sign
   in at once. *Why not in memory*: anybody can start a sign-in, so anybody could fill it.
3. At `/callback`, the cookie of that `state` must be there and be opened; `iss`, if the issuer sends it, must be the issuer. The cookie is cleared.
4. The code is exchanged for tokens, with the verifier, and the secret if there is one (`client_secret_basic`, or `client_secret_post` if
   the issuer's configuration lists that and not the first).
5. The ID token is checked: signature by the issuer's keys, `iss`, `aud` (with `azp` if there are several), `exp`, `nonce`.
6. The access token passes the check of §8.3, `Bearer::check`, unchanged; its `sub` is the ID token's.
7. A session is made, under a new name, and the browser is sent to the address it first asked for.

**The address asked for** is a path under `context`, else the server goes to `context` itself: not `//elsewhere`, no backslash, no control character. The server does
not redirect to another site at anybody's request.

**When it fails**, a small page says so in plain words, with a link to try again: 400 for a return that nobody asked for, or too late, or whose cookie is
missing (cookies refused by the browser end here, and do not loop); 403 for a person whom the check of step 6 does not let in, with their name and a button to
sign out, so that they can come back as another; 503 when the issuer does not answer. No session is made. What the issuer says of an error goes to the log, not into the page.

**The issuer is asked at the first sign-in**, not at the start: the server starts whether or not the issuer answers, as with the keys today.

## 5. The session

**The cookie.** 32 random bytes; `HttpOnly`, `SameSite=Lax`, `Path=<context>`, `Secure` if `public_url` is `https://`; no expiry of its own. Its name has a digest of
`public_url` and `context`: browsers do not tell apart the ports of a host, and two stores on one machine would otherwise sign each other out. (`Strict` would not do:
the browser returning from the issuer would not send it, and would be sent back there.)

**In the server's memory**, by the digest of the cookie: the access token, the refresh token, the ID token (for the sign-out), the principal,
three times. Never on disk, never in a log. After a restart, people go through the issuer again, most often without typing anything.

**A request of a session.** If the access token is about to expire, it is first renewed with the refresh token: once for several requests at a time. Then the check of
§8.3 is made on the access token, at each request. So a role taken away at the issuer counts from the next renewal, that is after the life of an access token at most.

| | |
|---|---|
| the issuer refuses to renew, or there is no refresh token | the session ends; the request is treated as one without session (302 or 401) |
| the issuer does not answer | 503; the session stays |
| the renewed token is of another `sub` | the session ends |
| idle for `signin_idle`, or older than `signin_max` | the session ends |
| `signin_sessions` are open | those that ended are dropped; then a person who has 20 loses the oldest; else 503 to the new one |

**Both a token and a session**: the token decides (S5).

**Sign-out.** The session is dropped first, whatever follows; then the browser is sent to the issuer's `end_session_endpoint` with
`id_token_hint` and the address to return to. It also ends the person's session at the issuer, hence elsewhere. An issuer without that address: the server's own session only.

**Against other sites.** A cookie is sent by the browser whoever wrote the page that asks, which a bearer token is not. So, for requests by a session:

- Any method but `GET` and `HEAD` needs an `Origin` equal to that of `public_url`; without `Origin`, `Sec-Fetch-Site: same-origin`; else 403, and nothing is done.
  `SameSite=Lax` alone would let through a sister host of the same domain, or another port of the same machine. No `GET` of the server writes a record.
- The answers of the server carry `Access-Control-Allow-Origin: *` today. Browsers do not give a page of another site an answer obtained with cookies on that basis; to a
  session, the header is not sent at all.
- `X-Frame-Options: SAMEORIGIN`, `X-Content-Type-Options: nosniff`; `Cache-Control: private, no-cache`, and `no-store` on the addresses of the sign-in.
- **What a record holds must not run as a script.** The drawing of a document is an SVG, with links made from the names in the record, opened at the server's own address: in a
  browser that has a session, a script in it would act as the reader. Documents, drawings and explanations are therefore sent with `Content-Security-Policy: script-src 'none'; object-src 'none'; base-uri 'none'`.
  The tables of `form2.html` are to be looked at for the same reason, in stage SI5: they make their links as HTML from what the server answers, without escaping it.

**The log** says that a session was opened, renewed or ended, why a sign-in failed, and how many are open; not who, and never a token, a code, a cookie or the secret.
The secret has a type of its own, which prints as `(hidden)`: `Config` can be printed.

## 6. The pages

With `pages`, the server delivers the files of a folder, read only, under `context`. The page and the server then have one address, which the cookie needs, and nothing
else has to stand in front of them to join the two.

- The addresses of the server come first; a path that is none of them is looked for in the folder. In the layout of the Java service, `context` is `/x`, `path_prefix`
  `/x/provapi`: `/x/form2.html`, `/x/webjars/…`, `/x/callback`, `/x/provapi/statements`.
- `GET` and `HEAD`. A directory gives its `index.html`, and is never listed. A name that starts with a dot, `..`, and a link that leads out of the folder: 404.
  `ETag` and 304; the type from a short list of extensions, else `application/octet-stream`.
- A session is needed for them too (or whatever `access` asks): only `/health` and the sign-in are open. With `access: token` a browser cannot open a page, so `pages` is refused.
- **What fills the folder** is not the server's work. `form2.html` is a source that Maven completes (the context, the versions of the webjars): the files are those of the web
  application of a built service, its `webjars` laid out as files. The guide gives the commands. The page also loads two files from public sites (jsDelivr and DataTables), as with the Java service.

**In the page**, small changes, in its two copies (`service-templates` and the archetype), which must still work with the Java service: on a 401, a line "your session
has ended" with a link to sign in again, instead of a request that fails in silence, and what was typed is kept, the link opening a new tab; who is signed in, and "Sign out", if `GET /session` answers;
what the tables show escaped as text. What the page offers and the server lacks is T83, not this.

## 7. How it is made

In `provstore-server`: `signin.rs` (the flow, the pages of failure), `session.rs`, `pages.rs`; `auth.rs` gives its agent, its keys and its check to the
first. `http.rs` gains 302, 303, 304, and `HEAD`.

**The library** (S2). The crate `openidconnect` was suggested. Looked at 2026-12-26 in the index of crates.io:

| | |
|---|---|
| 4.1.0, the latest | needs Rust 1.88; this workspace promises 1.75 |
| 4.0.1 | needs Rust 1.65 by its own statement; that of its dependencies was not checked. It is no longer the latest: a correction may come for 4.1 only |
| both | bring a second implementation of the signatures (`rsa`, `p256`, `p384`, `ed25519-dalek`) beside `ring`. About 100 packages that `Cargo.lock` does not have (it has 147); some are of other systems or optional |

What it would do is mostly there: discovery, keys and their renewal, signatures and claims, tested in `tests/access.rs`. What is missing is the address of the issuer with its
parameters, one `POST` for the tokens, the ID token's `nonce` and `aud`, and the PKCE digest. The session, the cookies, `Origin` and the pages are ours with either. **Recommended: write it**, with `ring` and
`ureq`, no new dependency. The cost is that no one else maintains these lines: hence the tests of §8, among them each attack that the protocol's checks are there for.

## 8. How it is tested

With an issuer made by the test, as in `access.rs`, extended to sign in; and a client that keeps cookies.

- The whole way: page asked, issuer, return, the page asked for with its query; a record posted, its principal; the same person's bearer token reads it.
- Each step refused: another `state`; the return in another browser; the same return twice; a cookie altered, too old, or of before a restart; ID token of another key,
  client, issuer or `nonce`, or expired; access token without the role or the audience; a wrong verifier.
- `to` naming another site, in every form listed in §4.
- The session: renewed once for eight requests together; refused, not answered, of another person; idle; too old; one too many; sign-out, after which the cookie is worth nothing.
- A `POST` from another origin, another port, and without `Origin`: refused, and nothing recorded.
- A program without a token gets 401 and never a redirection; with one, all the tests of §8.3 unchanged, under `token` and under `signin`.
- Every combination of `access` and settings that does not start, with its message.
- The files: `..` in each of its writings, dot files, links out, `HEAD`, 304.
- No token, code, cookie or secret in the log, at any step.
- In a headless browser: `form2.html` delivered by the server, sign-in, a record, its drawing opened, the session ended, sign-out; and a record whose values hold a script, which does not run.
- With a real Keycloak in a container, on data made for the test. It needs an image and Docker: only on Luc's word.

## 9. Stages

| | Stage | Needs | Size |
|---|---|---|---|
| SI1 | The setting `access`, its default, its refusals; the tests, guide and images that start a server follow. Until SI3, `signin` is refused as not built yet | – | S |
| SI2 | The issuer: its configuration, its two addresses, the exchange of the code, the ID token | SI1 | M |
| SI3 | Navigations, cookies, session, sign-out, `Origin`, the headers | SI2 | L |
| SI4 | Renewal, ends and limits of sessions | SI3 | M |
| SI5 | The folder of pages; the changes of `form2.html`; the test in a browser | SI3 | M |
| SI6 | The guide, with the set-up of a Keycloak client; a real Keycloak; the final check | all | M |

Sizes compare the stages with each other. The branch is not to be merged between SI1 and SI3: the default would then be a way of running that does not exist.

### 9.1 As built (2026-12-26)

SI1 to SI6, in `provstore-server`: `issuer.rs`, `signin.rs`, `session.rs`, `pages.rs`, and the changes of `auth.rs`, `http.rs`, `lib.rs`. No new dependency. Where it differs from the text as first written:

- After the sign-out the browser comes back to a page that says "You are signed out" (`GET /signout`), not to the first page, which would at once have asked to sign in again.
- A file has an `ETag`, not a date.
- The page of a person who is not let in has a link to the issuer's sign-out, without an ID token: the issuer may ask to confirm.
- `Content-Security-Policy: script-src 'none'` is on every answer of the server but the pages, not on documents only.
- In `form2.html`, the line that says that the session has ended links to the page itself, which works with the Java service too.
- The sign-out of `form2.html` is a button that makes its form when it is pressed. As a form of the page, which it was at first (`bebf4823b`), it broke the Composer: `TemplateManager.js` draws in every `form` of the page, and empties them all.

*Tested* (`tests/signin.rs`, 4 tests, and unit tests in the modules): the cases of §8, with an issuer made by the test. *In a headless Chrome* (`catalogue-tests/browser/signin.mjs`, run by hand, 15 checks): `form2.html` delivered by the
server, the sign-in, the Composer's form, a record, a principal's name and a value that hold HTML and a script, the drawing, another site's page, the session lost and opened again in another tab, the sign-out.

*Reported from a trial with a real Keycloak 26.0, made for another repository and not repeated here*: the sign-in and the return, a role, a person without it (403), requests of another site (403), the sign-out here and at Keycloak, a session that outlives its token, and an issuer with two addresses; nothing differed from the guide.

*Not tested here*: a real Keycloak, or any issuer but the tests' (it needs a container, on Luc's word); the exchange of the code over HTTPS (the same agent fetches the keys over HTTPS, which is tested); an issuer with two addresses
(only the rewriting of its addresses is); another browser than Chrome; the archetype's copy of the page, which has the same change and was not run; the Java service with the changed page.

*Seen on the way*: the links of the page's Browser name a template by its table and are refused (T83). At `SIGTERM`, a connection that a browser keeps open holds the server for the ten seconds that it gives to requests under way.

## 10. What was looked at, and what was not

**Read**: the server (`auth.rs`, `lib.rs`, `http.rs`, `program.rs`) and its tests; the Java service's configuration of pac4j, its `web-with-security.xml` and `KeycloakLoginTest`, whose cases are
taken up in §8; `form2.html`, its requests and links; the index of crates.io. The packages of `openidconnect` were counted by resolving a crate of its own that depends on it (feature `ureq`).

**Not tried**: nothing here was run against an issuer. That Keycloak states its addresses as §3 supposes; that a script can in fact be put in a
drawing (taken as possible from reading), or reach the tables of the page, whose columns are mostly identifiers, names and hashes; that `form2.html` works from files alone.

**A limit to know.** The server speaks HTTP, not HTTPS. Without a proxy to sign in, there may still be one for HTTPS; without either, the session's cookie travels in clear, as the bearer token does today.
It is without danger on the loopback address only (S7, S8).

## 11. Questions for Luc

**Ruled 2026-12-26: every recommendation accepted.**

| | Question | Recommendation | Alternative |
|---|---|---|---|
| **S1** | Sign-in is on by default, as you ruled. How is it turned off? | **`access`, with four named values** (§3). Set-ups that check tokens only, or stand behind a proxy, must add one line too. | Infer `token` and `proxy` from their settings, as today, and ask for an explicit word for `open` only: fewer set-ups change, but one that names an issuer runs without sign-in and nothing says so. |
| **S2** | The library `openidconnect`, or our own lines? | **Our own**, on the check that exists (§7). | `openidconnect` 4.0.1, or 4.1.0 with the workspace moved to Rust 1.88: others watch over the protocol; about 100 more packages. |
| **S3** | Does the server deliver the pages? | **Yes** (§6). | No: something in front must join the page and the server at one address. |
| **S4** | The address of return: `/callback`, as the Java service? | **Yes**: a client already set up at the issuer for that service can serve, if both are at the same address. | A path of our own, `/signin/return`. |
| **S5** | A request with both a token and a session: who is it by? | **The token's principal**: what a request says of itself comes first, and tokens stay checked as today. The Java service takes the session's. | The session's, as in Java. |
| **S6** | How long is a session? | **An hour without a request, ten hours in all**; the issuer can end it sooner. | Other values; they are settings. |
| **S7** | HTTPS by the server itself? | **Not in this work**, but worth a decision of its own if there is to be nothing in front of the server on a network. `rustls` is there already. | Add it as a stage before SI6. |
| **S8** | `public_url` in `http://` on a host that is not the loopback address: tokens and cookies in clear. | **Start, with a warning in the log**: an inner network may be so. | Refuse to start, unless a setting accepts it. |

## Log

| Date | |
|---|---|
| 2026-12-26 | Written, at Luc's request; approved the same day, with every recommendation. |
| 2026-12-26 | SI1 to SI6 built (§9.1). A real Keycloak was not tried. |
