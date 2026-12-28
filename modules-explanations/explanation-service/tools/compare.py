#!/usr/bin/env python3
"""compare.py: the explanations of the same records by a Java store and by another address (a Rust store that calls the
explanation service), both on one database. By hand; it only reads.

    compare.py <java base> <other base> <descriptor> <records file>       bases end with …/explanation/template
                                                                           a line of the file: <template's short name> <id>
The generator puts "from X and Y" in either order, from one time to the next. So when the first answers differ, the Java store
is asked again, up to 20 times, and the other's answer must be exactly one of those that it gives. Exit 1 if one is not."""
import collections
import json
import sys
import time
import urllib.error
import urllib.request

ASK_AGAIN = 20


def get(base, template, number, accept):
    start = time.time()
    try:
        with urllib.request.urlopen(urllib.request.Request(f"{base}/{template}/{number}", headers={"Accept": accept}), timeout=120) as r:
            answer = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        e.read()
        answer = e.code, None
    return answer, (time.time() - start) * 1000


def same(answer, accept):
    """The status, and the exact sentences, one a line; in any order, for a plan's rows come in any (by plan, for JSON)."""
    status, body = answer
    if status != 200:
        return status, None
    return status, ({plan: sorted(text.splitlines()) for plan, text in json.loads(body).items()} if "json" in accept else sorted(body.splitlines()))


def main(java, other, descriptor, records):
    with open(descriptor) as f:
        full = {t["name"]: name for name, t in json.load(f)["templates"].items()}
    with open(records) as f:
        asked = [line.split() for line in f if line.strip()]
    status, again, neither, wrong, said, seen, times = collections.Counter(), collections.Counter(), collections.Counter(), [], set(), set(), ([], [])
    for short, number in asked:
        seen.add(short)
        for accept in ("application/json", "text/html"):
            (a, ta), (b, tb) = get(java, full[short], number, accept), get(other, full[short], number, accept)
            times[0].append(ta)
            times[1].append(tb)
            status[a[0], b[0]] += 1
            ours, tries = same(b, accept), 0
            theirs = same(a, accept)
            while theirs != ours and a[0] == b[0] == 200 and tries < ASK_AGAIN:
                tries += 1
                theirs = same(get(java, full[short], number, accept)[0], accept)
            if tries and theirs == ours:
                again[short] += 1
            if a[0] >= 500 and b[0] >= 500:
                neither[short] += 1
            elif theirs != ours:
                wrong.append((short, number, accept, a, b))
            if "json" in accept and b[0] == 200 and any(line.strip() for lines in ours[1].values() for line in lines):
                said.add(short)
    print(f"{len(asked)} records of {len(seen)} templates, {sum(status.values())} answers; statuses (Java, other): {dict(status)}")
    print(f"equal only when the Java store was asked again (the order of the words): {dict(again)}")
    print(f"answers that fail in both: {dict(neither)}")
    print(f"templates with a sentence: {len(said)}; with none: {sorted(seen - said)}")
    for name, ms in zip(("Java", "other"), times):
        ms.sort()
        print(f"{name}: middle {ms[len(ms) // 2]:.0f} ms, 95th in a hundred {ms[int(len(ms) * .95)]:.0f} ms")
    print(f"DIFFERENT: {len(wrong)}")
    for short, number, accept, a, b in wrong[:10]:
        print(f"  {short} {number} {accept}\n    Java  {a[0]} {(a[1] or '')[:400]}\n    other {b[0]} {(b[1] or '')[:400]}")
    return 1 if wrong else 0


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    sys.exit(main(*sys.argv[1:]))
