#!/usr/bin/env python3
"""Teleport prices of the server (Core 07.11b, user 07.11): "every teleport to a town is free, to any other place exactly 1000 adena".

One rule for the players (the datapack teleporter lists) and for the bots (kb/teleports.json and kb/travel.json, the journey planner):
  - the destination lies inside a town zone (zones/*.xml, type TownZone)  -> 0 adena;
  - any other destination that cost adena                                 -> FEE (1000);
  - a destination that was free stays free; fees paid in items (Nobles tokens, marks) are not touched.

Writes:
  <out-datapack>/teleporters/<the same relative path>.xml  - only the files with a changed price (the server overlay, setup\\10 step 3);
  <kb>/teleports.json, <kb>/travel.json                     - fees by the same rule (rewritten in place).
Run after kb_teleports.py / build_kb.py (they read the original prices from the datapack).

Usage: python teleport_fees.py --datapack <dist/game/data dir or kb/source/datapack.zip> --kb kb --out-datapack src/datapack [--fee 1000]
"""
import argparse
import io
import json
import os
import re
import sys
import zipfile
import xml.etree.ElementTree as ET

ADENA = 57
LOCATION = re.compile(r'<location\b[^>]*?/>')
ATTR = re.compile(r'(\w+)="([^"]*)"')


class Source:
    """The datapack as a folder or as a zip (paths inside may start with any prefix before 'zones/' / 'teleporters/')."""

    def __init__(self, path):
        self.zip = zipfile.ZipFile(path) if zipfile.is_zipfile(path) else None
        self.root = None if self.zip else path

    def files(self, folder):
        if self.zip:
            for n in self.zip.namelist():
                i = n.find(folder + '/')
                if (i >= 0) and n.endswith('.xml') and ((i == 0) or (n[i - 1] == '/')):
                    yield n[i:], n
        else:
            base = os.path.join(self.root, folder)
            for d, _, fs in os.walk(base):
                for f in fs:
                    if f.endswith('.xml'):
                        full = os.path.join(d, f)
                        yield os.path.relpath(full, self.root).replace(os.sep, '/'), full

    def read(self, key):
        if self.zip:
            return self.zip.read(key).decode('utf-8')
        with open(key, encoding='utf-8', newline='') as f:  # keep CRLF of the datapack files
            return f.read()


def town_zones(src):
    zones = []
    for rel, key in src.files('zones'):
        try:
            root = ET.fromstring(src.read(key))
        except ET.ParseError:
            continue
        if root.get('enabled') == 'false':
            continue
        for z in root.iter('zone'):
            if z.get('type') != 'TownZone':
                continue
            nodes = [(int(n.get('X')), int(n.get('Y'))) for n in z.iter('node')]
            if not nodes:
                continue
            zones.append(dict(name=z.get('name'), shape=z.get('shape'), minz=int(z.get('minZ', -99999)), maxz=int(z.get('maxZ', 99999)), nodes=nodes))
    return zones


def inside(zone, x, y, z, slack=600):
    if not (zone['minz'] - slack <= z <= zone['maxz'] + slack):
        return False
    nodes = zone['nodes']
    if zone['shape'] == 'Cuboid' or len(nodes) == 2:
        xs = [a for a, _ in nodes]
        ys = [b for _, b in nodes]
        return min(xs) <= x <= max(xs) and min(ys) <= y <= max(ys)
    c = False
    n = len(nodes)
    for i in range(n):
        x1, y1 = nodes[i]
        x2, y2 = nodes[(i + 1) % n]
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            c = not c
    return c


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--datapack', required=True)
    ap.add_argument('--kb', required=True)
    ap.add_argument('--out-datapack', required=True)
    ap.add_argument('--fee', type=int, default=1000)
    a = ap.parse_args()
    src = Source(a.datapack)
    towns = town_zones(src)
    if not towns:
        sys.exit('no TownZone found in %s/zones - wrong datapack path?' % a.datapack)

    def town_of(x, y, z):
        for t in towns:
            if inside(t, x, y, z):
                return t['name']
        return None

    def rule(x, y, z, fee):
        if fee <= 0:
            return 0
        return 0 if town_of(x, y, z) else a.fee

    # 1. Datapack teleporter lists (players).
    files = changed = locs = 0
    for rel, key in src.files('teleporters'):
        text = src.read(key)
        files += 1

        def fix(m):
            nonlocal locs
            tag = m.group(0)
            at = dict(ATTR.findall(tag))
            if ('x' not in at) or (int(at.get('feeId', ADENA)) != ADENA):
                return tag
            fee = int(at.get('feeCount', 0))
            new = rule(int(at['x']), int(at['y']), int(at['z']), fee)
            if new == fee:
                return tag
            locs += 1
            return re.sub(r'feeCount="\d+"', 'feeCount="%d"' % new, tag)

        out = LOCATION.sub(fix, text)
        if out != text:
            changed += 1
            dst = os.path.join(a.out_datapack, rel.replace('/', os.sep))
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            with open(dst, 'w', encoding='utf-8', newline='') as f:
                f.write(out)
    print('datapack: %d teleporter files, %d changed, %d destinations repriced (towns 0, others %d)' % (files, changed, locs, a.fee))

    # 2. The bots' knowledge: teleports.json (every teleporter) and travel.json (town gatekeepers).
    p = os.path.join(a.kb, 'teleports.json')
    if os.path.exists(p):
        tp = json.load(open(p, encoding='utf-8'))
        n = 0
        for t in tp.get('teleporters', []):
            for d in t.get('dests', []):
                new = rule(d['x'], d['y'], d['z'], d.get('fee', 0))
                if new != d.get('fee', 0):
                    d['fee'] = new
                    n += 1
        tp.setdefault('_meta', {})['fees'] = 'teleport_fees.py: towns 0, others %d' % a.fee
        json.dump(tp, open(p, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))  # compact, like kb_teleports.py
        print('teleports.json: %d destinations repriced' % n)
    p = os.path.join(a.kb, 'travel.json')
    if os.path.exists(p):
        tr = json.load(open(p, encoding='utf-8'))
        n = 0
        for t in tr.get('towns', []):
            for e in t.get('edges', []):
                new = rule(e['x'], e['y'], e['z'], e.get('fee', 0))
                if new != e.get('fee', 0):
                    e['fee'] = new
                    n += 1
        json.dump(tr, open(p, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))  # compact, like kb_teleports.py
        print('travel.json: %d town hops repriced' % n)


if __name__ == '__main__':
    main()
