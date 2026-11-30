#!/usr/bin/env python3
"""
kb_routes.py - road graph for the bots (R1, ARCHITECTURE 17): kb\\routes.json.

Two steps around the Java tool RouteGen (kb\\tools\\routegen, walks the server geodata with the Mobius GeoEngine):

  1) python kb_routes.py prepare --kb kb --datapack kb\\source\\datapack.zip --out work
       -> work\\nodes.txt (hubs: town gatekeepers, gatekeeper teleport arrivals, hunting spots of every zone)
       -> work\\pairs.txt (node pairs to connect) and work\\spots.json
  2) java RouteGen <geodata dir> work\\nodes.txt work\\pairs.txt work\\edges.txt
  3) python kb_routes.py assemble --kb kb --work work --out kb      -> kb\\routes.json, kb\\build_routes.log

Hunting spots ("zones by real spawn points", R1): the spawn territories (npcs.json spawns: x, y, z, r, count) of the zone's
monsters that lie in the zone, NOT inside a town / peace zone (zones\\*.xml PeaceZone + TownZone polygons), merged into
spots of radius <= SPOT_RADIUS weighted by monster count. A bot is "in the zone" when it is near a spot, not inside the
zone's circle (the circle of Orc Town zone #21 covered the town).
Only the standard library is used (Python 3.8+).
"""
import argparse
import json
import math
import os
import re
import sys
import time
import zipfile

SPOT_RADIUS = 1500        # spawn territories closer than this to a spot's center join it
MAX_SPOTS = 6             # per zone, the biggest ones
SPOT_ZONE_MARGIN = 1500   # territories up to zone radius + this belong to the zone
SPOT_MAX_DZ = 1500
HUB_LINKS = 3             # each zone's main spot is connected to this many nearest hubs...
HUB_MAX_DIST = 30000      # ...within this straight distance
HUB_HUB_DIST = 22000      # hubs closer than this are connected to each other
SPOT_SPOT_DIST = 12000    # spots of one zone are connected to its main spot
ZONE_ZONE_DIST = 9000     # main spots of different zones closer than this are connected


def load_json(path):
    with open(path, encoding='utf-8') as f:
        return json.load(f)


def peace_polygons(datapack):
    """PeaceZone / TownZone polygons from zones/*.xml: (name, minZ, maxZ, [(x, y)...])."""
    polys = []
    zone_re = re.compile(r'<zone\b([^>]*)>(.*?)</zone>', re.S)
    attr_re = re.compile(r'(\w+)="([^"]*)"')
    node_re = re.compile(r'<node\s+X="(-?\d+)"\s+Y="(-?\d+)"')
    with zipfile.ZipFile(datapack) as z:
        for name in z.namelist():
            if not (name.startswith('zones/') and name.endswith('.xml')):
                continue
            text = z.read(name).decode('utf-8', 'replace')
            text = re.sub(r'<!--.*?-->', '', text, flags=re.S)
            for m in zone_re.finditer(text):
                attrs = dict(attr_re.findall(m.group(1)))
                if attrs.get('type') not in ('PeaceZone', 'TownZone') or attrs.get('shape') != 'NPoly':
                    continue
                pts = [(int(x), int(y)) for x, y in node_re.findall(m.group(2))]
                if len(pts) >= 3:
                    polys.append((attrs.get('name', '?'), int(attrs.get('minZ', '-99999')), int(attrs.get('maxZ', '99999')), pts, name))
    return polys


def water_cuboids(datapack):
    """WaterZone cuboids from zones/*.xml: (x1, y1, x2, y2, minZ, maxZ)."""
    out = []
    zone_re = re.compile(r'<zone\b([^>]*)>(.*?)</zone>', re.S)
    attr_re = re.compile(r'(\w+)="([^"]*)"')
    node_re = re.compile(r'<node\s+X="(-?\d+)"\s+Y="(-?\d+)"')
    with zipfile.ZipFile(datapack) as z:
        for name in z.namelist():
            if not (name.startswith('zones/') and name.endswith('.xml')):
                continue
            text = re.sub(r'<!--.*?-->', '', z.read(name).decode('utf-8', 'replace'), flags=re.S)
            for m in zone_re.finditer(text):
                attrs = dict(attr_re.findall(m.group(1)))
                if attrs.get('type') != 'WaterZone' or attrs.get('shape') != 'Cuboid':
                    continue
                pts = node_re.findall(m.group(2))
                if len(pts) >= 2:
                    out.append((int(pts[0][0]), int(pts[0][1]), int(pts[1][0]), int(pts[1][1]), int(attrs.get('minZ', '-99999')), int(attrs.get('maxZ', '99999'))))
    return out


def in_poly(x, y, pts):
    inside = False
    j = len(pts) - 1
    for i in range(len(pts)):
        xi, yi = pts[i]
        xj, yj = pts[j]
        if ((yi > y) != (yj > y)) and (x < (xj - xi) * (y - yi) / float(yj - yi) + xi):
            inside = not inside
        j = i
    return inside


class Peace:
    def __init__(self, polys):
        self.polys = []
        for name, zmin, zmax, pts, src in polys:
            xs = [p[0] for p in pts]
            ys = [p[1] for p in pts]
            self.polys.append((min(xs), max(xs), min(ys), max(ys), zmin - 300, zmax + 300, pts, name))

    def at(self, x, y, z):
        for x0, x1, y0, y1, z0, z1, pts, name in self.polys:
            if x0 <= x <= x1 and y0 <= y <= y1 and z0 <= z <= z1 and in_poly(x, y, pts):
                return name
        return None


def zone_spots(zone, npcs_by_id, peace, stats):
    cx, cy, cz = zone['center']
    terr = []
    for mob in zone.get('mobs', []):
        npc = npcs_by_id.get(mob['id'])
        if not npc:
            continue
        for s in npc.get('spawns') or []:
            d = math.hypot(s['x'] - cx, s['y'] - cy)
            if d > zone['radius'] + SPOT_ZONE_MARGIN or abs(s['z'] - cz) > SPOT_MAX_DZ:
                continue
            if peace.at(s['x'], s['y'], s['z']):
                stats['peace_territories'] += 1
                continue
            terr.append([s['x'], s['y'], s['z'], max(1, s.get('count', 1)), mob['id']])
    terr.sort(key=lambda t: -t[3])
    spots = []  # [sum_x*w, sum_y*w, sum_z*w, w, set(mob ids)]
    for x, y, z, w, mid in terr:
        best = None
        for sp in spots:
            sx, sy, sz = sp[0] / sp[3], sp[1] / sp[3], sp[2] / sp[3]
            if math.hypot(x - sx, y - sy) <= SPOT_RADIUS and abs(z - sz) <= 600:
                best = sp
                break
        if best is None:
            spots.append([x * w, y * w, z * w, w, {mid}])
        else:
            best[0] += x * w
            best[1] += y * w
            best[2] += z * w
            best[3] += w
            best[4].add(mid)
    spots.sort(key=lambda s: -s[3])
    out = []
    for s in spots[:MAX_SPOTS]:
        out.append([int(s[0] / s[3]), int(s[1] / s[3]), int(s[2] / s[3]), int(s[3])])
    return out


def prepare(a):
    t0 = time.time()
    kb = a.kb
    zones = load_json(os.path.join(kb, 'hunting_zones.json'))['zones']
    npcs = load_json(os.path.join(kb, 'npcs.json'))['npcs']
    travel = load_json(os.path.join(kb, 'travel.json'))
    npcs_by_id = {n['id']: n for n in npcs}
    peace = Peace(peace_polygons(a.datapack))
    stats = {'peace_territories': 0, 'zones_without_spots': 0, 'zones_center_in_peace': 0}

    nodes = []  # (id, kind, x, y, z, ref, name)

    def add(kind, x, y, z, ref, name):
        nodes.append((len(nodes), kind, int(x), int(y), int(z), ref, name))
        return len(nodes) - 1

    town_nodes = {}
    arrival_nodes = {}
    for ti, t in enumerate(travel['towns']):
        town_nodes[ti] = add('town', t['x'], t['y'], t['z'], ti, t.get('name', str(t['gk'])))
    for ti, t in enumerate(travel['towns']):
        for e in t['edges']:
            if e['to'] >= 0:
                continue
            key = (e['x'] // 200, e['y'] // 200)
            if key not in arrival_nodes:
                arrival_nodes[key] = add('arrival', e['x'], e['y'], e['z'], -1, e['name'])
    spots_by_zone = {}
    zone_main = {}
    for z in zones:
        cx, cy, cz = z['center']
        if peace.at(cx, cy, cz):
            stats['zones_center_in_peace'] += 1
        spots = zone_spots(z, npcs_by_id, peace, stats)
        if not spots:
            stats['zones_without_spots'] += 1
            continue
        spots_by_zone[z['id']] = spots
        ids = [add('spot', s[0], s[1], s[2], z['id'], '%s #%d' % (z['name'], i)) for i, s in enumerate(spots)]
        zone_main[z['id']] = ids

    hubs = [n for n in nodes if n[1] in ('town', 'arrival')]
    pairs = set()

    def pair(a_, b_):
        if a_ != b_:
            pairs.add((min(a_, b_), max(a_, b_)))

    for zid, ids in zone_main.items():
        main = nodes[ids[0]]
        for other in ids[1:]:
            if math.hypot(nodes[other][2] - main[2], nodes[other][3] - main[3]) <= SPOT_SPOT_DIST:
                pair(main[0], other)
        near = sorted(hubs, key=lambda h: math.hypot(h[2] - main[2], h[3] - main[3]))
        for h in near[:HUB_LINKS]:
            if math.hypot(h[2] - main[2], h[3] - main[3]) <= HUB_MAX_DIST:
                pair(main[0], h[0])
    for i, h in enumerate(hubs):
        for g in hubs[i + 1:]:
            if math.hypot(h[2] - g[2], h[3] - g[3]) <= HUB_HUB_DIST:
                pair(h[0], g[0])
    mains = [nodes[ids[0]] for ids in zone_main.values()]
    for i, m in enumerate(mains):
        for n in mains[i + 1:]:
            if math.hypot(m[2] - n[2], m[3] - n[3]) <= ZONE_ZONE_DIST:
                pair(m[0], n[0])

    os.makedirs(a.out, exist_ok=True)
    with open(os.path.join(a.out, 'nodes.txt'), 'w', encoding='utf-8') as f:
        for n in nodes:
            f.write('%d %s %d %d %d %d\n' % n[:6])
    with open(os.path.join(a.out, 'nodes_meta.json'), 'w', encoding='utf-8') as f:
        json.dump([{'id': n[0], 'kind': n[1], 'x': n[2], 'y': n[3], 'z': n[4], 'ref': n[5], 'name': n[6]} for n in nodes], f, ensure_ascii=False)
    with open(os.path.join(a.out, 'pairs.txt'), 'w', encoding='utf-8') as f:
        for p in sorted(pairs, key=lambda p: math.hypot(nodes[p[0]][2] - nodes[p[1]][2], nodes[p[0]][3] - nodes[p[1]][3])):
            f.write('%d %d\n' % p)
    with open(os.path.join(a.out, 'water.txt'), 'w', encoding='utf-8') as f:
        for c in water_cuboids(a.datapack):
            f.write('%d %d %d %d %d %d\n' % c)
    with open(os.path.join(a.out, 'spots.json'), 'w', encoding='utf-8') as f:
        json.dump({'spots': {str(k): v for k, v in spots_by_zone.items()}, 'stats': stats}, f)
    print('nodes %d (towns %d, arrivals %d, spots %d), pairs %d, zones with spots %d/%d, %s, %.1f s' % (
        len(nodes), len(town_nodes), len(arrival_nodes), sum(len(v) for v in zone_main.values()), len(pairs),
        len(spots_by_zone), len(zones), stats, time.time() - t0))


def assemble(a):
    meta = load_json(os.path.join(a.work, 'nodes_meta.json'))
    spots = load_json(os.path.join(a.work, 'spots.json'))
    edges = []
    tried = ok = oneway = 0
    with open(os.path.join(a.work, 'edges.txt'), encoding='utf-8') as f:
        for line in f:
            p = line.split()
            if len(p) < 4:
                continue
            tried += 1
            na, nb, status = int(p[0]), int(p[1]), p[2]
            if status not in ('OK', 'ONEWAY'):
                continue
            ok += 1
            length = int(p[3])
            rest = p[4:]
            cut = rest.index('|') if '|' in rest else len(rest)
            pts = [[int(v) for v in t.split(',')] for t in rest[:cut]]
            back = [[int(v) for v in t.split(',')] for t in rest[cut + 1:]]
            if status == 'ONEWAY':
                oneway += 1
            edge = {'a': na, 'b': nb, 'len': length, 'pts': pts}
            if status == 'ONEWAY':
                edge['oneway'] = True
            else:
                edge['back'] = back
            edges.append(edge)
    # Connected components (both directions for the count).
    parent = list(range(len(meta)))

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    for e in edges:
        ra, rb = find(e['a']), find(e['b'])
        if ra != rb:
            parent[ra] = rb
    linked = set()
    for e in edges:
        linked.add(e['a'])
        linked.add(e['b'])
    comps = {}
    for n in meta:
        if n['id'] in linked:
            comps.setdefault(find(n['id']), []).append(n['id'])
    out = {
        '_meta': {
            'generator': 'kb/tools/kb_routes.py + kb/tools/routegen/RouteGen.java',
            'built': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
            'note': 'nodes: town = gatekeeper of travel.json towns[ref], arrival = gatekeeper teleport target, spot = hunting spot of zone ref '
                    '(spawn territories outside towns); edges: walkable chains of hops a->b (pts) and b->a (back), every hop passes the GeoEngine '
                    'move check (doors not checked); oneway = no back (a cliff to climb), len = path length; '
                    'zones: spots [x, y, z, monsters] per hunting zone id, biggest first',
            'nodes': len(meta), 'edges': len(edges), 'pairs_tried': tried, 'oneway': oneway, 'components': len(comps),
            'spot_stats': spots.get('stats'),
        },
        'nodes': [[n['id'], n['kind'], n['x'], n['y'], n['z'], n['ref'], n['name']] for n in meta],
        'edges': edges,
        'zones': spots['spots'],
    }
    path = os.path.join(a.out, 'routes.json')
    with open(path, 'w', encoding='utf-8') as f:
        f.write('{"_meta": ' + json.dumps(out['_meta'], ensure_ascii=False) + ',\n"nodes": [\n')
        f.write(',\n'.join(json.dumps(n, ensure_ascii=False) for n in out['nodes']))
        f.write('\n],\n"edges": [\n')
        f.write(',\n'.join(json.dumps(e, separators=(',', ':')) for e in out['edges']))
        f.write('\n],\n"zones": ' + json.dumps(out['zones'], separators=(',', ':')) + '\n}\n')
    biggest = sorted(comps.values(), key=len, reverse=True)
    with open(os.path.join(a.out, 'build_routes.log'), 'w', encoding='utf-8') as f:
        f.write('routes.json: nodes %d, edges %d of %d pairs (%d one-way), components %d, biggest %s\n' % (
            len(meta), len(edges), tried, oneway, len(comps), [len(c) for c in biggest[:8]]))
        f.write('spot stats: %s\n' % spots.get('stats'))
        unlinked_towns = [n['name'] for n in meta if n['kind'] == 'town' and n['id'] not in linked]
        f.write('towns without a walking edge: %s\n' % unlinked_towns)
    print(open(os.path.join(a.out, 'build_routes.log'), encoding='utf-8').read())


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='cmd', required=True)
    p = sub.add_parser('prepare')
    p.add_argument('--kb', required=True)
    p.add_argument('--datapack', required=True)
    p.add_argument('--out', required=True)
    s = sub.add_parser('assemble')
    s.add_argument('--kb', required=True)
    s.add_argument('--work', required=True)
    s.add_argument('--out', required=True)
    a = ap.parse_args()
    prepare(a) if a.cmd == 'prepare' else assemble(a)
    return 0


if __name__ == '__main__':
    sys.exit(main())
