#!/usr/bin/env python3
"""as_store.py: plays the store's part towards the explanation service.

    as_store.py <store> <service> <descriptor> <template> <id> [accept]      (STORE_TOKEN: a bearer, if the store asks for one)

It reads GET <store>/record/<template>/<id>, posts the record to <service>/explain as the store does, and prints the answer."""
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request


def ask(url, body=None, headers=None):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, data=body, headers=headers or {}), timeout=30) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()


def digest(descriptor):
    with open(descriptor, "rb") as f:
        return "sha256:" + hashlib.sha256(f.read()).hexdigest()


def request(store, of, template, number, token=None):
    """The body that the store would send: no records when there is none to see."""
    status, body = ask(f"{store}/record/{template}/{number}", headers={"Authorization": "Bearer " + token} if token else {})
    if status not in (200, 404):
        raise RuntimeError(f"the store answers {status} for {template}/{number}")
    records = json.loads(body)["records"] if status == 200 else []
    return {"descriptor": of, "template": template, "id": number,
            "records": [{k: r[k] for k in ("template", "id", "values")} for r in records]}


def explain(service, body, accept="application/json"):
    return ask(service + "/explain", json.dumps(body).encode(), {"Content-Type": "application/json", "Accept": accept})


if __name__ == "__main__":
    if len(sys.argv) not in (6, 7):
        sys.exit(__doc__)
    store, service, descriptor, template, number = sys.argv[1:6]
    status, answer = explain(service, request(store, digest(descriptor), template, int(number), os.environ.get("STORE_TOKEN")), *sys.argv[6:7])
    print(status, answer.decode())
    sys.exit(0 if status == 200 else 1)
