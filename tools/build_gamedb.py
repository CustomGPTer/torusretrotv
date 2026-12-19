#!/usr/bin/env python3
"""Builds the offline game catalogue in app/src/main/assets/gamedb from libretro-database.

Usage: build_gamedb.py <libretro-database checkout> <output dir>
Each system gets <id>.db (gzip-compressed text, so the Android build leaves it alone) with one line per known file:
crc32<TAB>serial<TAB>title<TAB>year<TAB>publisher<TAB>developer<TAB>genre<TAB>players<TAB>rating
"""
import gzip, os, re, sys

SYSTEMS = {
    "nes": "Nintendo - Nintendo Entertainment System",
    "snes": "Nintendo - Super Nintendo Entertainment System",
    "md": "Sega - Mega Drive - Genesis",
    "gb": "Nintendo - Game Boy",
    "gbc": "Nintendo - Game Boy Color",
    "gba": "Nintendo - Game Boy Advance",
    "n64": "Nintendo - Nintendo 64",
    "ps1": "Sony - PlayStation",
    "psp": "Sony - PlayStation Portable",
    "zx": "Sinclair - ZX Spectrum +3",
    "amiga": "Commodore - Amiga",
}
MAIN = ["no-intro", "redump"]
META = {"releaseyear": (3, "releaseyear"), "publisher": (4, "publisher"), "developer": (5, "developer"), "genre": (6, "genre"), "maxusers": (7, "users"), "esrb": (8, "esrb_rating")}
TOKEN = re.compile(r'"((?:[^"\\]|\\.)*)"|(\(|\))|([^\s()"]+)')

def blocks(path):
    """Yields each top-level 'game ( ... )' block as a dict; rom/disc entries go in a list."""
    text = open(path, encoding="utf-8", errors="replace").read()
    toks = [(m.group(1), m.group(2), m.group(3)) for m in TOKEN.finditer(text)]
    i = 0
    def value(i):
        s, p, w = toks[i]
        return (s if s is not None else w), i + 1
    def group(i):
        d, roms = {}, []
        while i < len(toks):
            s, p, w = toks[i]
            if p == ")": return d, roms, i + 1
            key = w if w is not None else s; i += 1
            if i < len(toks) and toks[i][1] == "(":
                sub, _, i = group(i + 1)
                if key in ("rom", "disk"): roms.append(sub)
            elif i < len(toks):
                v, i = value(i); d.setdefault(key, v)
        return d, roms, i
    while i < len(toks):
        s, p, w = toks[i]
        if w == "game" and i + 1 < len(toks) and toks[i + 1][1] == "(":
            d, roms, i = group(i + 2); d["_roms"] = roms; yield d
        else: i += 1

def clean(v): return (v or "").replace("\t", " ").replace("\n", " ").strip()

def build(db, out):
    os.makedirs(out, exist_ok=True)
    md = os.path.join(db, "metadat")
    for sid, name in SYSTEMS.items():
        rows = {}
        for folder in MAIN:
            p = os.path.join(md, folder, name + ".dat")
            if not os.path.exists(p): continue
            for g in blocks(p):
                title = clean(g.get("name") or g.get("comment"))
                serial = clean(g.get("serial"))
                for r in g["_roms"] or [{}]:
                    crc = (r.get("crc") or "").upper()
                    ser = clean(r.get("serial")) or serial
                    if not crc and not ser: continue
                    rows.setdefault(crc or ("S:" + ser), [crc, ser, title, "", "", "", "", "", ""])
        bycrc = {r[0]: r for r in rows.values() if r[0]}
        byname = {}
        for r in rows.values(): byname.setdefault(r[2], []).append(r)
        for folder, (col, field) in META.items():
            p = os.path.join(md, folder, name + ".dat")
            if not os.path.exists(p): continue
            for g in blocks(p):
                v = clean(g.get(field))
                if not v: continue
                targets = []
                for r in g["_roms"]:
                    c = (r.get("crc") or "").upper()
                    if c in bycrc: targets.append(bycrc[c])
                if not targets: targets = byname.get(clean(g.get("comment") or g.get("name")), [])
                for t in targets:
                    if not t[col]: t[col] = v
        lines = sorted("\t".join(r) for r in rows.values())
        with gzip.open(os.path.join(out, sid + ".db"), "wt", encoding="utf-8", compresslevel=9) as f:
            f.write("\n".join(lines) + "\n")
        print(f"{sid}: {len(lines)} entries")

if __name__ == "__main__":
    build(sys.argv[1], sys.argv[2])
