#!/usr/bin/env bash
# make test.store: the store that runs records and reads. Health; a record of a template that can be recorded with no
# value but its texts; the same record sent again under its key, answered the same and recorded once; a unique
# value recorded twice; a reading; a reading that is not there; the record as PROV documents, its drawing, its explanation; the
# page and the described API; who is refused, or sent to sign in. It records in the store it is pointed at: a store of tests, not one in use.
#   STORE_URL            the store, its prefix included (the Makefile gives it)
#   STORE_BEARER         an access token, for a secured store (default: none sent)
#   TEST_TEMPLATE        the template to record (default: the first simple template of the catalogue, by name)
#   TEST_READING         a reading without required parameter to ask (default: none asked)
set -euo pipefail
URL="${STORE_URL:?STORE_URL}"
CATALOGUE="${CATALOGUE:-docker.conf/catalogue/catalogue.json}"
T=application/vnd.kcl.prov-template+json
fail=0
# the token in a file that only this user reads: not on a command line, which other users of the machine can list
auth=()
ok() { printf '  ✓ %s\n' "$*"; }
ko() { printf '  ✗ %s\n' "$*"; fail=1; }
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
if [ -n "${STORE_BEARER:-}" ]; then ( umask 077; printf 'Authorization: Bearer %s\n' "$STORE_BEARER" > "$tmp/auth" ); auth=(-H "@$tmp/auth"); fi

code="$(curl -s -o "$tmp/health" -w '%{http_code}' "$URL/health")"
[ "$code" = 200 ] && ok "health: 200" || ko "health: $code"

bean() { python3 - "$CATALOGUE" "$1" "$$" "$2" <<'PY'
import json, sys, time
d = json.load(open(sys.argv[1])); wanted = sys.argv[2]; run = "%d.%s" % (time.time(), sys.argv[3])
for name, t in sorted(d["templates"].items()):
    if t["kind"] != "simple": continue
    if sys.argv[4] == "unique" and not any(v["unique"] and v["input"] and v["stored"] and v["type"] == "String" for v in t["variables"]): continue
    if wanted and name != wanted and not name.endswith("." + wanted): continue
    bean = {"isA": name}
    for v in t["variables"]:
        if not v["input"]: continue
        if v["type"] == "Integer": bean[v["name"]] = 1
        elif v["sql_type"].lower() == "timestamptz": bean[v["name"]] = "2026-12-23T10:00:00Z"
        else: bean[v["name"]] = "test.store %s %s" % (v["name"], run)
    print(json.dumps([bean])); break
else:
    sys.exit("no such template")
PY
}
bean "${TEST_TEMPLATE:-}" any > "$tmp/bean.json"
key="test.store-$(date +%s)-$$"
post() { curl -s ${auth[@]+"${auth[@]}"} -o "$1" -w '%{http_code}' -X POST "$URL/statements" -H "Content-Type: $T" -H "Accept: $T" -H "Idempotency-Key: $key" --data-binary @"$tmp/bean.json"; }
template="$(python3 -c "import json,sys;print(json.load(open(sys.argv[1]))[0]['isA'])" "$tmp/bean.json")"
code="$(post "$tmp/first")"
if [ "$code" = 200 ]; then ok "a record of $template: 200, $(cut -c1-120 "$tmp/first")"; else ko "a record of $template: $code $(cut -c1-300 "$tmp/first")"; fi
code="$(post "$tmp/second")"
if [ "$code" = 200 ] && python3 - "$tmp/first" "$tmp/second" <<'PY'
import json, sys
a, b = (json.load(open(f))[0] for f in sys.argv[1:3])
sys.exit(0 if a["ID"] == b["ID"] and a["isA"] == b["isA"] else 1)
PY
then ok "the same key again: 200, the same record"; else ko "the same key again: $code $(cut -c1-300 "$tmp/second")"; fi

# a template with a value that is unique, sent twice as two submissions: the second is answered with the first's record
if bean "" unique > "$tmp/unique.json" 2> /dev/null; then
  twice="$(for n in 1 2; do curl -s ${auth[@]+"${auth[@]}"} -w ' %{http_code}\n' -X POST "$URL/statements" -H "Content-Type: $T" -H "Accept: $T" -H "Idempotency-Key: $key-unique-$n" --data-binary @"$tmp/unique.json"; done)"
  [ "$(printf '%s\n' "$twice" | grep -c ' 200$')" = 2 ] && [ "$(printf '%s\n' "$twice" | sort -u | wc -l | tr -d ' ')" = 1 ] \
    && ok "a unique value recorded twice ($(python3 -c "import json,sys;print(json.load(open(sys.argv[1]))[0]['isA'])" "$tmp/unique.json")): 200 twice, the same record" || ko "a unique value recorded twice: $(printf '%s' "$twice" | cut -c1-300)"
fi

code="$(curl -s ${auth[@]+"${auth[@]}"} -o "$tmp/list" -w '%{http_code}' "$URL/query/list-of-queries")"
[ "$code" = 200 ] && ok "the list of readings: 200, $(python3 -c "import json,sys;print(len(json.load(open(sys.argv[1]))))" "$tmp/list" 2>/dev/null || echo '?') readings" || ko "the list of readings: $code"
if [ -n "${TEST_READING:-}" ]; then
  code="$(curl -s ${auth[@]+"${auth[@]}"} -o "$tmp/reading" -w '%{http_code}' -X POST "$URL/query/$TEST_READING/post" -H 'Content-Type: application/json' -d '{}')"
  [ "$code" = 200 ] && ok "the reading $TEST_READING: 200, $(python3 -c "import json,sys;print(len(json.load(open(sys.argv[1])))-1)" "$tmp/reading") rows" || ko "the reading $TEST_READING: $code $(cut -c1-300 "$tmp/reading")"
fi
code="$(curl -s ${auth[@]+"${auth[@]}"} -o "$tmp/none" -w '%{http_code}' -X POST "$URL/query/no-such-reading-$$/post" -H 'Content-Type: application/json' -d '{}')"
[ "$code" = 404 ] && ok "a reading that is not there: 404 ($(cut -c1-80 "$tmp/none"))" || ko "a reading that is not there: $code"

# the record as a PROV document, its drawing, its explanation
id="$(python3 -c "import json,sys;print(json.load(open(sys.argv[1]))[0]['ID'])" "$tmp/first" 2>/dev/null || echo 0)"
ask() { curl -s ${auth[@]+"${auth[@]}"} -o "$tmp/answer" -w '%{http_code} %{content_type}' "$@"; }
for form in "provn text/provenance-notation ^document" "jsonld application/ld+json @context" "svg image/svg+xml <svg"; do
  read -r ext type holds <<< "$form"
  said="$(ask "$URL/template/$template/$id.$ext")"
  case "$said" in "200 $type"*) grep -q -- "$holds" "$tmp/answer" && ok "the record as .$ext: $said" || ko "the record as .$ext: $said, without $holds" ;; *) ko "the record as .$ext: $said $(head -c 200 "$tmp/answer")" ;; esac
done
if [ -n "${WITH_EXPLAINER:-}" ]; then
  said="$(ask -H 'Accept: application/json' -H 'Accept-PROV-explanation: default' "$URL/explanation/template/$template/$id")"
  case "$said" in "200 "*) ok "its explanation: $said, $(head -c 100 "$tmp/answer" | tr '\n' ' ')" ;; *) ko "its explanation: $said $(head -c 200 "$tmp/answer")" ;; esac
fi
# who asks: without a token, nothing is answered but the health; a browser is sent to sign in, a program is not
if [ "${STORE_ACCESS:-open}" != open ]; then
  code="$(curl -s -o /dev/null -w '%{http_code}' "$URL/record/$template/$id")"
  [ "$code" = 401 ] && ok "a program without a token: 401" || ko "a program without a token: $code"
fi
if [ "${STORE_ACCESS:-}" = signin ] && [ -n "${PAGES_URL:-}" ]; then
  said="$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' -H 'Accept: text/html' -H 'Sec-Fetch-Mode: navigate' -H 'Sec-Fetch-Dest: document' "$PAGES_URL/forms.html")"
  case "$said" in 30[0-9]" http"*) ok "a browser without a session: sent to sign in ($(echo "$said" | cut -d'?' -f1))" ;; *) ko "a browser without a session: $said" ;; esac
fi
if [ -n "${PAGES_URL:-}" ]; then
  said="$(ask "$PAGES_URL/forms.html")"
  if [ "${said%% *}" = 200 ]; then
    # every file of this server that the page names
    missing=""; n=0
    for f in $(sed 's/<!--.*-->//' "$tmp/answer" | grep -oE '(src|href)="/[^"]+\.(js|css|png)"' | sed -E 's/.*="([^"]+)"/\1/' | sort -u); do
      n=$((n+1)); [ "$(curl -s ${auth[@]+"${auth[@]}"} -o /dev/null -w '%{http_code}' "$(echo "$PAGES_URL" | cut -d/ -f1-3)$f")" = 200 ] || missing="$missing $f"; done
    [ "$n" -gt 0 ] && [ -z "$missing" ] && ok "the page forms.html, and the $n files of this server that it loads" || ko "the page forms.html: $n files, missing:$missing"
  else ko "the page forms.html: $said"; fi
fi
# every address of the server's description of itself (openapi.json) is one that it knows: not its plain 404, nor 405 or 501
curl -s ${auth[@]+"${auth[@]}"} "$URL/openapi.json" > "$tmp/openapi.json"
python3 - "$tmp/openapi.json" "$URL" "$template" "$id" "$tmp/auth" > "$tmp/described" 2>&1 <<'PY' && ok "$(cat "$tmp/described")" || ko "$(tail -3 "$tmp/described")"
import json, os, sys, urllib.error, urllib.request
d, base, template, ident = json.load(open(sys.argv[1])), sys.argv[2], sys.argv[3], sys.argv[4]
headers = {"Content-Type": "application/json", "Accept": "*/*"}
if os.path.exists(sys.argv[5]):
    headers["Authorization"] = open(sys.argv[5]).read().split(": ", 1)[1].strip()
wrong = []
for path, methods in d["paths"].items():
    at = path.replace("{template}", template).replace("{id}", ident).replace("{relation}", "activity").replace("{count}", "1").replace("{variable}", "none").replace("{reading}", "none").replace("{query}", "none").replace("{name}", "none")
    for method in methods:
        if path == "/statements": continue                  # it was asked above; here nothing is recorded
        body = b"{}" if method == "post" else None
        request = urllib.request.Request(base + at, data=body, method=method.upper(), headers=headers)
        try: status, text = 200, urllib.request.urlopen(request, timeout=60).read(200)
        except urllib.error.HTTPError as e: status, text = e.code, e.read(200)
        if status in (401, 405, 501) or (status == 404 and text.strip() in (b"not found", b"")): wrong.append("%s %s: %d %s" % (method, at, status, text[:60]))
print("the server's description of itself: %d addresses, %s" % (len(d["paths"]), "each one known to it" if not wrong else "not known: " + "; ".join(wrong)))
sys.exit(1 if wrong or not d["paths"] else 0)
PY

[ "$fail" = 0 ] && echo "test.store: passed" || { echo "test.store: FAILED"; exit 1; }
