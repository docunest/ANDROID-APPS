#!/usr/bin/env python3
"""Z1 dictaphone ↔ Mac, over the camper network (the Z1's REST API, camper/README.md → Room dictaphone).

Needs only Python 3 (built into macOS). Set once:
    export DICTAPHONE_HOST=192.168.8.23          # shown on the Z1 Dictaphone screen ("Mac: http://…")
    export DICTAPHONE_KEY=k7mx3qpz9w2hn5tr8vbe   # shown there too; only needed to change or delete

    dictaphone-sync.py status
    dictaphone-sync.py list [--other include|only|exclude] [--since 2026-11-30T00:00:00+01:00]
    dictaphone-sync.py pull [--dest ~/Dictaphone] [--other exclude]   # new/changed only; audio + .json + .txt
    dictaphone-sync.py meta 2026-11-30_091500 topic=route rating=5 'tags=["plan","porto"]'   # your own fields
    dictaphone-sync.py meta 2026-11-30_091500 --json '{"summary": "…", "rating": null}'     # null removes
    dictaphone-sync.py transcript 2026-11-30_091500 my-whisper.json   # {"segments":[{start,end,text}],"source":"mac"}
    dictaphone-sync.py delete 2026-11-29_220000 [...] [--hard]       # to the Z1's trash (7 days) or for good
    dictaphone-sync.py keep 2026-11-29_220000                         # a TV-only recording → transcribe it
"""
import argparse, json, os, sys, urllib.error, urllib.parse, urllib.request
from pathlib import Path


def base():
    h = os.environ.get("DICTAPHONE_HOST") or ARGS.host
    if not h:
        sys.exit("Set DICTAPHONE_HOST (the Z1 address shown on its Dictaphone screen) or pass --host")
    if not h.startswith("http"):
        h = "http://" + h
    if h.count(":") < 2:
        h += ":8080"
    return h.rstrip("/") + "/api/dictaphone/v1"


def call(method, path, body=None, raw=False):
    req = urllib.request.Request(base() + path, method=method)
    key = os.environ.get("DICTAPHONE_KEY") or ARGS.key
    if key:
        req.add_header("Authorization", "Bearer " + key)
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, data=data, timeout=60) as r:
            b = r.read()
            return b if raw else json.loads(b or b"{}")
    except urllib.error.HTTPError as e:
        msg = e.read().decode(errors="replace")
        sys.exit(f"{method} {path}: HTTP {e.code} {msg}")
    except urllib.error.URLError as e:
        sys.exit(f"Z1 not reachable at {base()}: {e.reason}")


def recordings(other="include", since=None):
    q = {"other": other, "limit": "5000"}
    if since:
        q["since"] = since
    return call("GET", "/recordings?" + urllib.parse.urlencode(q))["recordings"]


def cmd_status(a):
    print(json.dumps(call("GET", "/status"), indent=1, ensure_ascii=False))


def cmd_list(a):
    for r in recordings(a.other, a.since):
        t = r["transcript"]
        flag = "TV?" if r["where"] == "maybe" else ",".join(r.get("voices") or []) or "-"
        print(f'{r["id"]}  {r["durationSec"] / 60:5.1f} min  speech {r["speechSec"] / 60:4.1f}  {flag:12} '
              f'text {t["done"]}/{t["clips"]}  {json.dumps(r["custom"], ensure_ascii=False) if r["custom"] else ""}')


def download(url_path, dest):
    tmp = dest.with_suffix(dest.suffix + ".part")
    tmp.write_bytes(call("GET", url_path, raw=True))
    tmp.replace(dest)


def cmd_pull(a):
    dest = Path(os.path.expanduser(a.dest))
    got = 0
    for r in recordings(a.other, a.since):
        date, time = r["id"].split("_", 1)
        d = (dest / "_other" / date) if r["where"] == "maybe" else (dest / date)   # TV-only ones apart
        d.mkdir(parents=True, exist_ok=True)
        jf = d / f"{time}.json"
        old = json.loads(jf.read_text()) if jf.exists() else {}
        if old.get("updatedAt") == r["updatedAt"] and (d / f"{time}.m4a").exists():
            continue
        meta = call("GET", f'/recordings/{r["id"]}')
        a_f = d / f"{time}.m4a"
        if not a_f.exists() or a_f.stat().st_size != r["audioBytes"]:
            download(f'/recordings/{r["id"]}/audio', a_f)
        (d / f"{time}.txt").write_bytes(call("GET", f'/recordings/{r["id"]}/transcript', raw=True))
        jf.write_text(json.dumps(meta, indent=1, ensure_ascii=False))
        got += 1
        print("pulled", r["id"])
    print(f"{got} new or changed, saved in {dest}")


def value(v):
    try:
        return json.loads(v)
    except ValueError:
        return v


def cmd_meta(a):
    custom = json.loads(a.json) if a.json else {}
    for kv in a.pairs:
        if "=" not in kv:
            sys.exit(f"expected key=value, got {kv}")
        k, v = kv.split("=", 1)
        custom[k] = value(v)
    r = call("PATCH", f"/recordings/{a.id}", {"custom": custom})
    print(json.dumps(r.get("custom"), indent=1, ensure_ascii=False))


def cmd_transcript(a):
    t = json.loads(Path(a.file).read_text())
    t.setdefault("source", "mac")
    r = call("PATCH", f"/recordings/{a.id}", {"transcript": t})
    print("transcript replaced:", len(r["transcript"]["segments"]), "segments, source", r["transcript"]["source"])


def cmd_delete(a):
    for i in a.ids:
        print(call("DELETE", f"/recordings/{i}" + ("?hard=1" if a.hard else ""))["deleted"], i)


def cmd_keep(a):
    call("POST", f"/recordings/{a.id}/keep", {})
    print("kept", a.id, "(it will be transcribed)")


p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
p.add_argument("--host"); p.add_argument("--key")
sub = p.add_subparsers(dest="cmd", required=True)
sub.add_parser("status").set_defaults(f=cmd_status)
for n, f in (("list", cmd_list), ("pull", cmd_pull)):
    s = sub.add_parser(n); s.set_defaults(f=f)
    s.add_argument("--other", default="include", choices=["include", "only", "exclude"]); s.add_argument("--since")
    if n == "pull":
        s.add_argument("--dest", default="~/Dictaphone")
s = sub.add_parser("meta"); s.set_defaults(f=cmd_meta); s.add_argument("id"); s.add_argument("pairs", nargs="*"); s.add_argument("--json")
s = sub.add_parser("transcript"); s.set_defaults(f=cmd_transcript); s.add_argument("id"); s.add_argument("file")
s = sub.add_parser("delete"); s.set_defaults(f=cmd_delete); s.add_argument("ids", nargs="+"); s.add_argument("--hard", action="store_true")
s = sub.add_parser("keep"); s.set_defaults(f=cmd_keep); s.add_argument("id")
ARGS = p.parse_args()
ARGS.f(ARGS)
