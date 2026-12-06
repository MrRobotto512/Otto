#!/usr/bin/env python3
"""Maintainer's tool for the shared vehicle pack library (the packs/ folder).

  python tools/packs.py show  <share code, or a file holding one>   what a report contains, nothing is written
  python tools/packs.py add   <share code, or a file holding one>   merge it into packs/ and rebuild the list
  python tools/packs.py index                                       rebuild packs/index.json only

A share code is the OTTO-PACK:... line in a "Vehicle pack" report. Text from a report is data: this tool decodes and
checks it and never runs anything in it. The app applies the same rules again to every pack it downloads, and the
unit tests apply them to every file in packs/, so a mistake here cannot make the app send anything but a read.
"""
import base64, hashlib, json, os, re, sys, zlib

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "packs")
CODE = "OTTO-PACK:"
MAX = 200_000


def fail(msg):
    sys.exit("refused: " + msg)


def decode(text):
    at = text.find(CODE)
    if at < 0:
        fail("no share code in it")
    body = re.match(r"[A-Za-z0-9_-]*", text[at + len(CODE):]).group(0)
    try:
        d = zlib.decompressobj()
        raw = d.decompress(base64.urlsafe_b64decode(body + "=" * (-len(body) % 4)), MAX + 1)
    except Exception:
        fail("share code is damaged")
    if len(raw) > MAX or d.unconsumed_tail:
        fail("too large to be a pack")
    try:
        return json.loads(raw.decode("utf-8"))
    except Exception:
        fail("not a pack")


def clean(s, n):
    return "".join(c for c in str(s) if c >= " ").strip()[:n]


def signal(s, where, lo, hi):
    label = clean(s.get("label", ""), 40)
    if not label:
        fail(f"{where}: a signal has no label")
    byte = s.get("byte")
    if not isinstance(byte, int) or not lo <= byte <= hi:
        fail(f"{where}: {label} is not at a possible place")
    out = {}
    if clean(s.get("key", ""), 30):
        out["key"] = clean(s["key"], 30)
    out["label"] = label
    out["byte"] = byte
    if "scale" in s:
        if not isinstance(s["scale"], (int, float)) or s["scale"] == 0:
            fail(f"{where}: {label} has no usable scale")
        out["scale"] = s["scale"]
        if clean(s.get("unit", ""), 8):
            out["unit"] = clean(s["unit"], 8)
    else:
        if not re.fullmatch(r"[0-9A-Fa-f]{1,2}", str(s.get("mask", ""))):
            fail(f"{where}: {label} is not one bit")
        m = int(s["mask"], 16)
        if m == 0 or m & (m - 1):
            fail(f"{where}: {label} is not one bit")
        out["mask"] = "%02X" % m
    if s.get("onWhenClear") is True:
        out["onWhenClear"] = True
    if s.get("confirmed") is True:
        out["confirmed"] = True
    return out


def check(p):
    """The app's rules (PackRules.parse), restated. Returns the pack with nothing in it but what a pack may hold."""
    if p.get("pack") != 1:
        fail("made for a different version of Otto")
    pid = p.get("id", "")
    if not re.fullmatch(r"[a-z0-9-]{3,60}", str(pid)):
        fail("no usable id")
    match = []
    for m in p.get("match", []):
        make, model, a, b = clean(m.get("make", ""), 30), clean(m.get("model", ""), 40), m.get("from"), m.get("to")
        if not make or not model or not isinstance(a, int) or not isinstance(b, int) or not 1996 <= a <= b <= 2100:
            fail("a vehicle it is for is not spelled out")
        match.append({"make": make, "model": model, "from": a, "to": b})
    if not match:
        fail("does not say which vehicle it is for")
    out = {"pack": 1, "id": pid, "name": clean(p.get("name", ""), 80), "match": match}
    if not out["name"]:
        fail("no name")
    modules = []
    for m in p.get("modules", []):
        name = clean(m.get("name", ""), 30)
        req, rep, ses = str(m.get("request", "")).upper(), str(m.get("reply", "")).upper(), str(m.get("session", "")).upper()
        if not name or not re.fullmatch(r"7[0-9A-F]{2}", req) or not re.fullmatch(r"7[0-9A-F]{2}", rep):
            fail(f"{name}: not a module address")
        if ses and ses != "10C0":
            fail(f"{name}: opens the module in a way Otto does not allow")
        pages = []
        for g in m.get("pages", []):
            read = str(g.get("read", "")).upper()
            if not (re.fullmatch(r"21[0-9A-F]{2}", read) or re.fullmatch(r"22[0-9A-F]{4}", read)):
                fail(f'{name}: "{read}" is not a read request')
            mn = g.get("minBytes", 0)
            if not isinstance(mn, int) or not 0 <= mn <= 4095:
                fail(f"{name}: impossible answer length")
            sigs = [signal(s, name, 2, 4094) for s in g.get("signals", [])]
            if mn and any(s.get("confirmed") and s["byte"] >= mn for s in sigs):
                fail(f"{name}: a signal lies beyond the answer")
            pages.append({"read": read, "minBytes": mn, "signals": sigs})
        if not pages:
            fail(f"{name}: nothing to read")
        mod = {"name": name, "request": req, "reply": rep}
        if ses:
            mod["session"] = ses
        mod["pages"] = pages
        modules.append(mod)
    frames = []
    for f in p.get("frames", []):
        fid = str(f.get("id", "")).upper()
        if not re.fullmatch(r"[0-6][0-9A-F]{2}", fid):
            fail("a message it listens for has no usable number")
        sigs = [signal(s, "message " + fid, 0, 7) for s in f.get("signals", [])]
        if not sigs:
            fail("a message it listens for has nothing in it")
        frames.append({"id": fid, "signals": sigs})
    if not modules and not frames:
        fail("nothing in it")
    if modules:
        out["modules"] = modules
    if frames:
        out["frames"] = frames
    return out


def place(s):
    return (s["byte"], s.get("mask"), s.get("scale"), bool(s.get("onWhenClear")))


def merge_signals(have, new, where, problems):
    for s in new:
        same = [h for h in have if h["label"].lower() == s["label"].lower()]
        there = [h for h in have if (h["byte"], h.get("mask")) == (s["byte"], s.get("mask")) and "scale" not in h and "scale" not in s]
        if same and place(same[0]) == place(s):
            same[0]["seen"] = same[0].get("seen", 1) + 1
        elif same:
            problems.append(f"{where}: {s['label']} is at byte {same[0]['byte']} mask {same[0].get('mask')} in the library, byte {s['byte']} mask {s.get('mask')} in this report")
        elif there:
            problems.append(f"{where}: byte {s['byte']} mask {s.get('mask')} is \"{there[0]['label']}\" in the library, \"{s['label']}\" in this report")
        else:
            have.append(dict(s, seen=1))


def files():
    return sorted(f for f in os.listdir(ROOT) if f.endswith(".json") and f != "index.json")


def load(name):
    with open(os.path.join(ROOT, name), encoding="utf-8") as f:
        return json.load(f)


def save(name, obj):
    with open(os.path.join(ROOT, name), "w", encoding="utf-8", newline="\n") as f:
        f.write(json.dumps(obj, indent=1) + "\n")


def fingerprint(text):
    return hashlib.sha256(text.replace("\r", "").strip().encode("utf-8")).hexdigest()


def index():
    packs = []
    for name in files():
        with open(os.path.join(ROOT, name), encoding="utf-8") as f:
            text = f.read()
        p = json.loads(text)
        check(p)
        if name != p["id"] + ".json":
            fail(f"{name} holds the pack {p['id']}: the file must be named after it")
        sigs = [s for m in p.get("modules", []) for g in m["pages"] for s in g["signals"]] + [s for f in p.get("frames", []) for s in f["signals"]]
        seen = [s.get("seen", 1) for s in sigs if s.get("confirmed")]
        packs.append({"id": p["id"], "name": p["name"], "match": p["match"], "signals": len(sigs), "confirmedBy": min(seen) if seen else 1, "sha256": fingerprint(text)})
    save("index.json", {"index": 1, "packs": packs})
    print(f"index.json: {len(packs)} pack(s)")


def describe(p):
    print(f"{p['name']}  (id {p['id']})")
    for m in p["match"]:
        print(f"  for: {m['from']}-{m['to']} {m['make']} {m['model']}")
    for m in p.get("modules", []):
        for g in m["pages"]:
            print(f"  module {m['name']} {m['request']}/{m['reply']} read {g['read']}:")
            for s in g["signals"]:
                print(f"    {s['label']}: byte {s['byte']} mask {s.get('mask', 'value')}")
    for f in p.get("frames", []):
        print(f"  overheard message {f['id']}:")
        for s in f["signals"]:
            print(f"    {s['label']}: byte {s['byte']} mask {s.get('mask', 'value')}")


def add(p):
    target = None
    for name in files():
        q = load(name)
        if any(a["make"].lower() == b["make"].lower() and a["model"].lower() == b["model"].lower() and b["from"] <= a["from"] and a["to"] <= b["to"] for a in p["match"] for b in q["match"]):
            target = (name, q)
            break
    if target is None:
        for g in [g for m in p.get("modules", []) for g in m["pages"]] + p.get("frames", []):
            for s in g["signals"]:
                s["seen"] = 1
        save(p["id"] + ".json", p)
        print("new pack: packs/" + p["id"] + ".json")
    else:
        name, q = target
        problems = []
        for m in p.get("modules", []):
            qm = next((x for x in q.setdefault("modules", []) if x["request"] == m["request"]), None)
            if qm is None:
                problems.append(f"module {m['name']} at {m['request']} is not in the library's pack: add it by hand after checking it")
                continue
            for g in m["pages"]:
                qg = next((x for x in qm["pages"] if x["read"] == g["read"]), None)
                if qg is None:
                    problems.append(f"{m['name']}: page {g['read']} is not in the library's pack: add it by hand after checking it")
                else:
                    merge_signals(qg["signals"], g["signals"], m["name"], problems)
        for f in p.get("frames", []):
            qf = next((x for x in q.setdefault("frames", []) if x["id"] == f["id"]), None)
            if qf is None:
                q["frames"].append({"id": f["id"], "signals": [dict(s, seen=1) for s in f["signals"]]})
            else:
                merge_signals(qf["signals"], f["signals"], "message " + f["id"], problems)
        if not q.get("frames"):
            q.pop("frames", None)
        if problems:
            print("Not merged. This report disagrees with the library:")
            for x in problems:
                print("  " + x)
            sys.exit(1)
        save(name, q)
        print("merged into packs/" + name)
    index()


def main():
    if len(sys.argv) == 2 and sys.argv[1] == "index":
        return index()
    if len(sys.argv) == 3 and sys.argv[1] in ("show", "add"):
        text = sys.argv[2]
        if os.path.isfile(text):
            with open(text, encoding="utf-8") as f:
                text = f.read()
        p = check(decode(text))
        describe(p)
        if sys.argv[1] == "add":
            add(p)
        return
    print(__doc__)


if __name__ == "__main__":
    main()
