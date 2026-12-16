#!/usr/bin/env python3
"""
kb_goal_roads.py - roads to the goals for the bots (E10, step 1): kb\\goal_roads.json.

A goal road is a walk checked hop by hop on the server geodata from an anchor of the road graph (kb\\routes.json) to a goal the
graph does not reach exactly: a quest NPC, a hunting spot of a quest step, a raid boss, a grand boss. Three steps around the Java
tool GoalRoadGen (kb\\tools\\goalroads, the module's own AiPath.searchNow and the live hop rule of AiMove), like kb_routes.py and
RouteGen:

  1) python kb_goal_roads.py prepare --kb kb --datapack kb\\source\\datapack.zip --sql <core sql\\game folder> --out work
         [--limit N] [--regions 22_22,...] [--no-cases] [--pin setup\\01_core_pin.ps1]
       -> work\\goals.txt   "i key kind ref x y z" (goals in order: quest NPCs, quest spots, raid bosses, grand bosses)
       -> work\\cands.txt   "i group kind id x y z" (anchors per goal: group "hub" - up to 2 nearest arrival / town nodes within
                            HUB_DIST, group "node" - up to 6 nearest nodes of the main graph component within NODE_DIST; none of
                            those - the fallback: "hubfar" up to 2 nearest arrival / town nodes and "nodefar" up to 3 nearest main
                            component nodes within FAR_DIST)
       -> work\\ongraph.txt "i node d" (goals standing on a graph node: within ARRIVE, height within ARRIVE_DZ - no road needed)
       -> work\\cases.txt   "name i kind x y z" (the acceptance cases of the E10 decision: a start named in the decision)
       -> work\\doors.txt   "id zMin zMax x1 y1 x2 y2 x3 y3 x4 y4" (doors closed by default in Doors.xml, as the server spawns them)
       -> work\\water.txt   "x1 y1 x2 y2 minZ maxZ" (WaterZone cuboids, kb_routes.water_cuboids)
       -> work\\meta.json   (names, anchors, parameters, the core commit, the routes.json build)
  2) java GoalRoadGen build <geodata> work <threads> <cells>      -> work\\results.txt, work\\timing.txt
  3) python kb_goal_roads.py assemble --work work --out kb\\goal_roads.json --report <report.json>

     python kb_goal_roads.py doors --datapack kb\\source\\datapack.zip --out work   (only doors.txt and water.txt, for "check")
     python kb_goal_roads.py selftest                                                (the pure rules of this file)

kb\\goal_roads.json (format 1): {"format": 1, "_meta": {...}, "roads": [{id, key, kind, ref, name, to, from {kind, name, xyz}, len,
pts, lanes}], "none": [{key, to, why, detail}]}. Keys: npc:<npc id>@x,y,z, spot:q<quest>/<cond>#<i>, rb:<boss id>, gb:<boss id>.
pts[0] = from.xyz, the last point within ARRIVE of "to"; every hop <= AiMove.HOP and walkable straight by the live rule. The road
goes one way, to the goal. A spot shared by several quest steps is one goal (the key of its first step).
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

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import kb_routes  # noqa: E402  (water_cuboids, Buckets, load_json)

FORMAT = 1
HUB_DIST = 16000      # arrival / town anchors: straight distance at most this...
HUB_LINKS = 2         # ...this many nearest
NODE_DIST = 8000      # main component anchors: straight distance at most this...
NODE_LINKS = 6        # ...this many nearest (the shortest road by the geodata is kept)
FAR_DIST = 40000      # fallback anchors when the rule above gives none: straight distance at most this...
FAR_HUBS = 2          # ...this many nearest arrival / town nodes
FAR_NODES = 3         # ...and this many nearest main component nodes (the shortest road by the geodata is kept)
ARRIVE = 150          # the goal counts as reached this close (2D); a graph node this close (and ARRIVE_DZ in height): ON_GRAPH
ARRIVE_DZ = 200       # ...and at most this far in height
HOP = 2500            # AiMove.HOP (the live walker's longest order)
# The acceptance cases of the E10 decision: (name, goal kind, goal x, y, z, start). A start is an arrival node of routes.json by
# name, or the point of a quest NPC (quest id, cond of the step with that NPC, NPC id) of quest_plan.json.
CASES = (
    ('A', 'spot', -3336, 53135, -3480, ('arrival', 'Swampland')),
    ('B', 'npc', 51210, 82474, -3283, ('quest_npc', 218, 1, 30154)),
    ('Calibus', 'rb', 51632, 153920, -3552, ('arrival', 'Tanor Canyon')),
)
KEY_RE = {
    'npc': re.compile(r'^npc:\d+@-?\d+,-?\d+,-?\d+$'),
    'spot': re.compile(r'^spot:q\d+/\d+#\d+$'),
    'rb': re.compile(r'^rb:\d+$'),
    'gb': re.compile(r'^gb:\d+$'),
}
ROW_RE = re.compile(r'\(\s*(\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*,')


def read_text(path):
    with open(path, encoding='utf-8', errors='replace') as f:
        return f.read().replace('\r\n', '\n').replace('\r', '\n')


def region_of(x, y):
    return '%d_%d' % ((x >> 15) + 20, (y >> 15) + 18)


# ------------------------------------------------------------------------------------------------ goals

def sql_bosses(text):
    """Boss rows of a raidboss_spawnlist.sql / grandboss_data.sql text: [(id, x, y, z)], comments and 0,0,0 rows left out."""
    out = []
    seen = set()
    for line in text.split('\n'):
        cut = line.find('--')
        if cut >= 0:
            line = line[:cut]
        for m in ROW_RE.finditer(line):
            bid, x, y, z = (int(v) for v in m.groups())
            if (x, y, z) == (0, 0, 0) or bid in seen:
                continue
            seen.add(bid)
            out.append((bid, x, y, z))
    return out


def quest_goals(plan):
    """NPC goals and spot goals of quest_plan.json, in file order, without repeats: (key, kind, ref, name, [x, y, z])."""
    npcs, spots = [], []
    npc_keys, spot_xyz = set(), set()
    for q in plan.get('quests', []):
        qid = q['id']
        start = q.get('start') or {}
        places = [(start.get('npc'), start.get('name'), start.get('xyz'))]
        for s in q.get('steps') or []:
            places.append((s.get('npc'), s.get('npc_name'), s.get('xyz')))
        for npc, name, xyz in places:
            if npc is None or not isinstance(xyz, list) or len(xyz) < 3:
                continue
            p = [int(xyz[0]), int(xyz[1]), int(xyz[2])]
            key = 'npc:%d@%d,%d,%d' % (int(npc), p[0], p[1], p[2])
            if key in npc_keys:
                continue
            npc_keys.add(key)
            npcs.append((key, 'npc', qid, name or str(npc), p))
        for s in q.get('steps') or []:
            for i, sp in enumerate(s.get('spots') or []):
                if not isinstance(sp, list) or len(sp) < 3:
                    continue
                p = [int(sp[0]), int(sp[1]), int(sp[2])]
                if tuple(p) in spot_xyz:
                    continue
                spot_xyz.add(tuple(p))
                spots.append(('spot:q%d/%d#%d' % (qid, int(s.get('cond', 0)), i), 'spot', qid, '%s / %s' % (q.get('name', ''), s.get('title', '')), p))
    return npcs, spots


def boss_goals(rows, kind, names):
    return [('%s:%d' % (kind, bid), kind, bid, names.get(bid, str(bid)), [x, y, z]) for bid, x, y, z in rows]


# ------------------------------------------------------------------------------------------------ anchors

def main_component(node_count, edges):
    """Ids of the biggest connected component of the road graph (edges taken both ways)."""
    parent = list(range(node_count))

    def find(a):
        while parent[a] != a:
            parent[a] = parent[parent[a]]
            a = parent[a]
        return a

    for a, b in edges:
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[ra] = rb
    sizes = {}
    for i in range(node_count):
        r = find(i)
        sizes[r] = sizes.get(r, 0) + 1
    if not sizes:
        return set()
    best = max(sorted(sizes), key=lambda r: sizes[r])
    return {i for i in range(node_count) if find(i) == best}


def on_graph(goal, nodes_bucket):
    """The graph node the goal stands on (within ARRIVE, height within ARRIVE_DZ; any component): (id, distance) or None."""
    gx, gy, gz = goal
    for d, nid in nodes_bucket.near(gx, gy, ARRIVE):
        if abs(nodes_bucket.node(nid)[4] - gz) <= ARRIVE_DZ:
            return nid, d
    return None


def pick(goal, hubs, nodes_bucket, main, regions, hub_dist, hub_links, node_dist, node_links, hub_group, node_group):
    gx, gy, gz = goal
    out = []
    used = set()
    near_hubs = sorted((math.hypot(h[2] - gx, h[3] - gy), h[0], h) for h in hubs)
    for d, _, h in near_hubs:
        if d > hub_dist or len(out) >= hub_links:
            break
        if regions is not None and region_of(h[2], h[3]) not in regions:
            continue
        out.append((hub_group, h[1], h[0], h[2], h[3], h[4]))
        used.add(h[0])
    count = 0
    for d, nid in nodes_bucket.near(gx, gy, node_dist):
        if count >= node_links:
            break
        n = nodes_bucket.node(nid)
        if nid in used or nid not in main or (regions is not None and region_of(n[2], n[3]) not in regions):
            continue
        out.append((node_group, 'node', nid, n[2], n[3], n[4]))
        used.add(nid)
        count += 1
    return out


def candidates(goal, hubs, nodes_bucket, main, regions=None):
    """Anchors of a goal: [(group, kind, id, x, y, z)] - hubs first (nearest first), then main component nodes (nearest first); when
    the rule (HUB_DIST / NODE_DIST) gives none - the fallback within FAR_DIST (groups hubfar / nodefar). Call it for a goal that is
    not on the graph (on_graph)."""
    out = pick(goal, hubs, nodes_bucket, main, regions, HUB_DIST, HUB_LINKS, NODE_DIST, NODE_LINKS, 'hub', 'node')
    if out:
        return out
    return pick(goal, hubs, nodes_bucket, main, regions, FAR_DIST, FAR_HUBS, FAR_DIST, FAR_NODES, 'hubfar', 'nodefar')


def nearest_main(goal, nodes, main):
    """The nearest main component node by straight distance (any distance): (id, distance) or None."""
    gx, gy = goal[0], goal[1]
    best = None
    for n in nodes:
        if n[0] in main:
            d = math.hypot(n[2] - gx, n[3] - gy)
            if best is None or d < best[1]:
                best = (n[0], d)
    return best


class NodeBuckets(kb_routes.Buckets):
    """kb_routes.Buckets that also keeps the node rows (id, kind, x, y, z, ...)."""
    def __init__(self, size, rows):
        super().__init__(size)
        self.rows = {}
        for n in rows:
            self.rows[n[0]] = n
            self.add(n[0], n[2], n[3])

    def node(self, nid):
        return self.rows[nid]


# ------------------------------------------------------------------------------------------------ doors and water

def closed_doors(doors_xml):
    """Doors of Doors.xml closed when the server spawns them (default_status close, check_collision true, a node away from 0):
    [(id, zMin, zMax, x1, y1, x2, y2, x3, y3, x4, y4, name)] - zMin / zMax as Door#getZMin / getZMax (nodeZ, nodeZ + height)."""
    out = []
    text = re.sub(r'<!--.*?-->', '', doors_xml, flags=re.S)
    attr_re = re.compile(r'(\w+)="([^"]*)"')
    for m in re.finditer(r'<door\b([^>]*)/?>', text):
        a = dict(attr_re.findall(m.group(1)))
        if a.get('default_status', 'close') == 'open' or a.get('check_collision', 'true') == 'false':
            continue
        try:
            nodes = [tuple(int(v) for v in a['node%d' % k].split(',')) for k in range(1, 5)]
            z0 = int(a['nodeZ'])
            h = int(a['height'])
            did = int(a['id'])
        except (KeyError, ValueError):
            continue
        if nodes[0][0] == 0:
            continue
        out.append((did, z0, z0 + h) + tuple(v for p in nodes for v in p) + (a.get('name', ''),))
    return out


def write_doors_water(datapack, work):
    with zipfile.ZipFile(datapack) as z:
        doors = closed_doors(z.read('Doors.xml').decode('utf-8', 'replace'))
    water = kb_routes.water_cuboids(datapack)
    os.makedirs(work, exist_ok=True)
    with open(os.path.join(work, 'doors.txt'), 'w', encoding='utf-8', newline='\n') as f:
        for d in doors:
            f.write(' '.join(str(v) for v in d[:11]) + '\n')
    with open(os.path.join(work, 'water.txt'), 'w', encoding='utf-8', newline='\n') as f:
        for c in water:
            f.write('%d %d %d %d %d %d\n' % c)
    return doors, water


# ------------------------------------------------------------------------------------------------ prepare

def core_commit(pin_file):
    if not pin_file or not os.path.exists(pin_file):
        return ''
    m = re.search(r"\$L2CoreCommit\s*=\s*'([0-9a-f]+)'", read_text(pin_file))
    return m.group(1) if m else ''


def find_case_start(start, nodes, plan):
    if start[0] == 'arrival':
        for n in nodes:
            if n[1] == 'arrival' and n[6] == start[1]:
                return 'arrival', n[6], [n[2], n[3], n[4]]
        return None
    qid, cond, npc = start[1], start[2], start[3]
    for q in plan.get('quests', []):
        if q['id'] != qid:
            continue
        for s in q.get('steps') or []:
            if s.get('cond') == cond and s.get('npc') == npc and isinstance(s.get('xyz'), list):
                return 'npc', '%s (quest %d)' % (s.get('npc_name', npc), qid), [int(v) for v in s['xyz'][:3]]
    return None


def prepare(a):
    t0 = time.time()
    plan = kb_routes.load_json(os.path.join(a.kb, 'quest_plan.json'))
    routes = kb_routes.load_json(os.path.join(a.kb, 'routes.json'))
    npcs = kb_routes.load_json(os.path.join(a.kb, 'npcs.json'))['npcs']
    names = {n['id']: n.get('name', '') for n in npcs}
    rb_rows = sql_bosses(read_text(os.path.join(a.sql, 'raidboss_spawnlist.sql')))
    gb_rows = sql_bosses(read_text(os.path.join(a.sql, 'grandboss_data.sql')))
    npc_goals, spot_goals = quest_goals(plan)
    all_goals = npc_goals + spot_goals + boss_goals(rb_rows, 'rb', names) + boss_goals(gb_rows, 'gb', names)
    regions = set(r.strip() for r in a.regions.split(',') if r.strip()) if a.regions else None
    goals = [g for g in all_goals if regions is None or region_of(g[4][0], g[4][1]) in regions]
    if a.limit > 0:
        goals = goals[:a.limit]

    nodes = routes['nodes']
    edges = [(e['a'], e['b']) for e in routes['edges']]
    main = main_component(len(nodes), edges)
    hubs = [n for n in nodes if n[1] in ('town', 'arrival')]
    bucket = NodeBuckets(NODE_DIST, nodes)

    cases = []
    if not a.no_cases:
        for name, kind, x, y, z, start in CASES:
            goal = next((g for g in all_goals if g[1] == kind and g[4] == [x, y, z]), None)
            if goal is None:
                raise SystemExit('PREPARE FAILED: acceptance case %s - no %s goal at %d,%d,%d' % (name, kind, x, y, z))
            st = find_case_start(start, nodes, plan)
            if st is None:
                raise SystemExit('PREPARE FAILED: acceptance case %s - start %s not found' % (name, start))
            if goal not in goals:
                goals.append(goal)
            cases.append((name, goals.index(goal), st))

    os.makedirs(a.out, exist_ok=True)
    cand_count = 0
    no_anchor = 0
    fallback = 0
    ongraph = 0
    near = []
    with open(os.path.join(a.out, 'goals.txt'), 'w', encoding='utf-8', newline='\n') as fg, \
            open(os.path.join(a.out, 'cands.txt'), 'w', encoding='utf-8', newline='\n') as fc, \
            open(os.path.join(a.out, 'ongraph.txt'), 'w', encoding='utf-8', newline='\n') as fo:
        for i, (key, kind, ref, name, p) in enumerate(goals):
            fg.write('%d %s %s %d %d %d %d\n' % (i, key, kind, ref, p[0], p[1], p[2]))
            og = on_graph(p, bucket)
            if og is not None:
                fo.write('%d %d %d\n' % (i, og[0], int(og[1])))
                ongraph += 1
                near.append(None)
                continue
            cs = candidates(p, hubs, bucket, main, regions)
            if not cs:
                no_anchor += 1
            elif cs[0][0].endswith('far'):
                fallback += 1
            for c in cs:
                fc.write('%d %s %s %d %d %d %d\n' % ((i,) + c))
                cand_count += 1
            if cs:
                c = min(cs, key=lambda c: math.hypot(c[3] - p[0], c[4] - p[1]))
                near.append((c[2], math.hypot(c[3] - p[0], c[4] - p[1])))
            else:
                near.append(nearest_main(p, nodes, main))
    with open(os.path.join(a.out, 'cases.txt'), 'w', encoding='utf-8', newline='\n') as f:
        for name, i, (kind, sname, p) in cases:
            f.write('%s %d %s %d %d %d\n' % (name, i, kind, p[0], p[1], p[2]))
    doors, water = write_doors_water(a.datapack, a.out)
    anchors = {}
    with open(os.path.join(a.out, 'cands.txt'), encoding='utf-8') as f:
        for line in f:
            p = line.split()
            nid = int(p[3])
            anchors[str(nid)] = [nodes[nid][1], nodes[nid][6]]
    for nr in near:
        if nr is not None:
            anchors.setdefault(str(nr[0]), [nodes[nr[0]][1], nodes[nr[0]][6]])
    meta = {
        'generator': 'kb/tools/kb_goal_roads.py + kb/tools/goalroads/GoalRoadGen.java',
        'core': core_commit(a.pin),
        'routes_built': (routes.get('_meta') or {}).get('built', ''),
        'goals': [{'key': g[0], 'kind': g[1], 'ref': g[2], 'name': g[3], 'to': g[4],
                   'near': None if near[i] is None else {'id': near[i][0], 'kind': nodes[near[i][0]][1], 'name': nodes[near[i][0]][6],
                                                         'xyz': nodes[near[i][0]][2:5], 'dist': int(near[i][1])}}
                  for i, g in enumerate(goals)],
        'anchors': anchors,
        'cases': [{'name': n, 'goal': i, 'from': {'kind': k, 'name': s, 'xyz': p}} for n, i, (k, s, p) in cases],
        'params': {'hop': HOP, 'arrive': ARRIVE, 'arrive_dz': ARRIVE_DZ, 'hub_dist': HUB_DIST, 'hub_links': HUB_LINKS,
                   'node_dist': NODE_DIST, 'node_links': NODE_LINKS, 'far_dist': FAR_DIST, 'far_hubs': FAR_HUBS, 'far_nodes': FAR_NODES},
        'limited': a.limit > 0 or regions is not None,
        'prepare': {'goals_all': len(all_goals), 'goals': len(goals), 'npc': len(npc_goals), 'spot': len(spot_goals),
                    'rb': len(rb_rows), 'gb': len(gb_rows), 'candidates': cand_count, 'no_anchor': no_anchor, 'fallback': fallback, 'ongraph': ongraph,
                    'main_component': len(main), 'doors_closed': len(doors), 'water_cuboids': len(water)},
    }
    with open(os.path.join(a.out, 'meta.json'), 'w', encoding='utf-8', newline='\n') as f:
        json.dump(meta, f, ensure_ascii=False)
    print('prepare: goals %d of %d (npc %d, spot %d, rb %d, gb %d), on the graph %d, candidates %d, fallback anchors %d, no anchor %d, '
          'main component %d nodes, closed doors %d, water cuboids %d, cases %d, %.1f s' % (
              len(goals), len(all_goals), len(npc_goals), len(spot_goals), len(rb_rows), len(gb_rows), ongraph, cand_count, fallback,
              no_anchor, len(main), len(doors), len(water), len(cases), time.time() - t0))
    return 0


# ------------------------------------------------------------------------------------------------ assemble

def parse_pts(fields):
    return [[int(v) for v in f.split(',')] for f in fields]


def read_results(path):
    """results.txt of GoalRoadGen: roads, nones, attempts, cases, goals on the graph."""
    roads, nones, attempts, cases, ongraph = {}, {}, {}, [], {}
    with open(path, encoding='utf-8') as f:
        for line in f:
            p = line.rstrip('\r\n').split(' ')
            if not p or not p[0]:
                continue
            if p[0] == 'R':
                roads.setdefault(int(p[1]), []).append({'group': p[2], 'anchor': int(p[3]), 'len': int(p[4]), 'lanes': int(p[5]), 'pts': parse_pts(p[7:7 + int(p[6])])})
            elif p[0] == 'N':
                nones[int(p[1])] = (p[2], ' '.join(p[3:]))
            elif p[0] == 'O':
                ongraph[int(p[1])] = (int(p[2]), int(p[3]))
            elif p[0] == 'A':
                attempts.setdefault(int(p[1]), []).append({'anchor': int(p[2]), 'verdict': p[3], 'cells': int(p[4]), 'detail': ' '.join(p[5:])})
            elif p[0] == 'C':
                cases.append({'name': p[1], 'verdict': p[2], 'len': int(p[3]), 'cells': int(p[4]), 'detail': ' '.join(p[5:])})
    return roads, nones, attempts, cases, ongraph


def read_timing(path):
    goal_ms, total = {}, {}
    if not os.path.exists(path):
        return goal_ms, total
    with open(path, encoding='utf-8') as f:
        for line in f:
            p = line.split()
            if len(p) >= 2 and p[0] == 'G':
                goal_ms[int(p[1])] = int(p[2])
            elif len(p) >= 2 and p[0] == 'T':
                total = {'seconds': int(p[1]), 'threads': int(p[2]), 'cells': int(p[3])}
    return goal_ms, total


def build_file(meta, roads, nones, timing_total, ongraph):
    """The goal_roads.json object (format 1) from the prepared goals and the generator's results."""
    out_roads, out_none = [], []
    counts = {'goals': len(meta['goals']), 'road': 0, 'none': 0, 'door': 0, 'water': 0, 'budget': 0, 'nogeo': 0, 'island': 0, 'other': 0, 'ongraph': 0, 'roads': 0, 'hops': 0}
    rid = 0
    for i, g in enumerate(meta['goals']):
        if i in ongraph:
            counts['ongraph'] += 1  # The goal stands on a graph node: no road needed, not a fail.
            continue
        rs = roads.get(i, [])
        if rs:
            counts['road'] += 1
            for r in rs:
                rid += 1
                kind, name = meta['anchors'][str(r['anchor'])]
                fkind = kind if kind in ('arrival', 'town') else 'node'
                out_roads.append({'id': rid, 'key': g['key'], 'kind': g['kind'], 'ref': g['ref'], 'name': g['name'], 'to': g['to'],
                                  'from': {'kind': fkind, 'name': name, 'xyz': r['pts'][0]}, 'len': r['len'], 'pts': r['pts'], 'lanes': r['lanes']})
                counts['roads'] += 1
                counts['hops'] += len(r['pts']) - 1
            continue
        if i not in nones:
            raise SystemExit('ASSEMBLE FAILED: no result for goal %d %s in results.txt' % (i, g['key']))
        why, detail = nones[i]
        counts['none'] += 1
        head = why.split(':')[0]
        bucket = {'BEHIND_DOOR': 'door', 'WATER': 'water', 'BUDGET': 'budget', 'NO_GEODATA': 'nogeo', 'ISLAND': 'island'}.get(head, 'other')
        counts[bucket] += 1
        out_none.append({'key': g['key'], 'to': g['to'], 'why': why, 'detail': detail})
    return {
        'format': FORMAT,
        '_meta': {
            'generator': meta['generator'],
            'built': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
            'core': meta['core'],
            'routes_built': meta['routes_built'],
            'params': {'limit': timing_total.get('cells', 0), 'hop': meta['params']['hop'], 'arrive': meta['params']['arrive']},
            'counts': counts,
            'time_s': timing_total.get('seconds', 0),
            'threads': timing_total.get('threads', 0),
            'note': 'roads: one way, from an anchor of kb/routes.json (from.kind arrival / town / node, kept as coordinates) to the goal; '
                    'pts[0] = from.xyz, every hop <= hop and walkable straight by the live rule (AiMove.reach "direct", closed doors of '
                    'Doors.xml as walls, no deep water); lanes = bit (slot + 2) set when lane slot -2..2 (AiMove.lanes) walks every hop; '
                    'none: goals without a road and why; goals standing on a graph node (counts.ongraph) need no road and are in neither list',
        },
        'roads': out_roads,
        'none': out_none,
    }


def dump_file(obj, path):
    """One road / one none per line (diff-friendly), compact numbers."""
    tmp = path + '.tmp'
    with open(tmp, 'w', encoding='utf-8', newline='\n') as f:
        f.write('{"format": %d,\n"_meta": %s,\n"roads": [\n' % (obj['format'], json.dumps(obj['_meta'], ensure_ascii=False)))
        f.write(',\n'.join(json.dumps(r, ensure_ascii=False, separators=(',', ':')) for r in obj['roads']))
        f.write('\n],\n"none": [\n')
        f.write(',\n'.join(json.dumps(n, ensure_ascii=False, separators=(',', ':')) for n in obj['none']))
        f.write('\n]}\n')
    os.replace(tmp, path)


def goal_record(i, g, roads, nones, ongraph, attempts, goal_ms):
    """One goal of the report: roads, or why not (ON_GRAPH / the none reason) and the nearest anchor with its straight distance."""
    rs = roads.get(i, [])
    if i in ongraph:
        why, detail = 'ON_GRAPH', 'stands on graph node %d (%d away)' % ongraph[i]
    elif rs:
        why, detail = '', ''
    else:
        why, detail = nones[i]
    return {'key': g['key'], 'to': g['to'], 'roads': len(rs), 'from': [r['group'] + ':' + str(r['anchor']) for r in rs], 'why': why,
            'detail': detail, 'near': None if rs or i in ongraph else g.get('near'), 'ms': goal_ms.get(i, 0), 'attempts': attempts.get(i, [])}


def case_records(meta, cases, roads, nones, ongraph):
    """The acceptance cases (results.txt "C" lines, in the order of meta.json "cases") with their goal and what the anchor rule gave it."""
    if len(cases) != len(meta.get('cases', [])):
        raise SystemExit('ASSEMBLE FAILED: %d case results for %d cases' % (len(cases), len(meta.get('cases', []))))
    out = []
    for cs, m in zip(cases, meta['cases']):
        if cs['name'] != m['name']:
            raise SystemExit('ASSEMBLE FAILED: case %s answered as %s' % (m['name'], cs['name']))
        i = m['goal']
        rs = roads.get(i, [])
        if i in ongraph:
            rule = 'ON_GRAPH node %d (%d away)' % ongraph[i]
        elif rs:
            rule = '%d road(s): ' % len(rs) + ', '.join('%s %s len %d' % (r['group'], meta['anchors'][str(r['anchor'])][1] or 'node %d' % r['anchor'], r['len']) for r in rs)
        else:
            rule = '%s %s' % nones[i]
        out.append(dict(cs, **{'goal': meta['goals'][i]['key'], 'from': m['from'], 'anchor_rule': rule}))
    return out


def assemble(a):
    meta = kb_routes.load_json(os.path.join(a.work, 'meta.json'))
    roads, nones, attempts, cases, ongraph = read_results(os.path.join(a.work, 'results.txt'))
    goal_ms, total = read_timing(os.path.join(a.work, 'timing.txt'))
    obj = build_file(meta, roads, nones, total, ongraph)
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    dump_file(obj, a.out)
    c = obj['_meta']['counts']
    ms = sorted(goal_ms.values())
    report = {
        'format': 1,
        'built': obj['_meta']['built'],
        'file': os.path.abspath(a.out),
        'limited': meta.get('limited', False),
        'counts': c,
        'prepare': meta.get('prepare', {}),
        'time': {'seconds': total.get('seconds', 0), 'threads': total.get('threads', 0), 'cells': total.get('cells', 0),
                 'goal_ms_avg': int(sum(ms) / len(ms)) if ms else 0, 'goal_ms_median': ms[len(ms) // 2] if ms else 0,
                 'goal_ms_max': ms[-1] if ms else 0},
        'cases': case_records(meta, cases, roads, nones, ongraph),
        'goals': [goal_record(i, g, roads, nones, ongraph, attempts, goal_ms) for i, g in enumerate(meta['goals'])],
    }
    with open(a.report, 'w', encoding='utf-8', newline='\n') as f:
        json.dump(report, f, ensure_ascii=False, indent=1)
    print('assemble: goals=%d road=%d none=%d (door=%d water=%d budget=%d nogeo=%d island=%d other=%d) ongraph=%d roads=%d hops=%d -> %s' % (
        c['goals'], c['road'], c['none'], c['door'], c['water'], c['budget'], c['nogeo'], c['island'], c['other'], c['ongraph'], c['roads'], c['hops'], a.out))
    for g in report['goals']:
        if g['why'] and g['why'] != 'ON_GRAPH':
            nr = g['near'] or {}
            print('NO ROAD %s %s: %s %s | nearest anchor %s %s %s at %s' % (g['key'], g['to'], g['why'], g['detail'][:160], nr.get('id'), nr.get('kind'), nr.get('name'), nr.get('dist')))
    for cs in report['cases']:
        print('CASE %s %s from %s %s: %s len=%d cells=%d %s | anchor rule: %s' % (cs['name'], cs['goal'], cs['from']['name'], cs['from']['xyz'], cs['verdict'], cs['len'], cs['cells'], cs['detail'], cs['anchor_rule']))
    return 0


def doors_cmd(a):
    doors, water = write_doors_water(a.datapack, a.out)
    print('doors: closed %d, water cuboids %d -> %s' % (len(doors), len(water), a.out))
    return 0


# ------------------------------------------------------------------------------------------------ self-test

def selftest(_a):
    ok = [0]
    bad = []

    def check(cond, what):
        if cond:
            ok[0] += 1
        else:
            bad.append(what)
            print('FAIL ' + what)

    sql = ("INSERT IGNORE INTO `raidboss_spawnlist` (`boss_id`,`loc_x`,`loc_y`,`loc_z`) VALUES\n"
           "(25001,-54416,146480,-2887,0,129600,86400,95986,514), -- Greyclaw Kutus (23)\n"
           "-- (25002,1,2,3,0,0,0), -- commented out\n"
           "(25003, 0, 0, 0, 0, 1, 1), -- no place\n"
           "(25001,9,9,9,0,0,0), -- the same boss again\n"
           "  `currentHp` decimal(8,0) DEFAULT NULL,\n"
           "INSERT IGNORE INTO grandboss_data VALUES (25512, 96320, -110912, -3328, 8191, 0, 0, 0, 0);\n")
    rows = sql_bosses(sql)
    check(rows == [(25001, -54416, 146480, -2887), (25512, 96320, -110912, -3328)], 'sql rows: comments, 0,0,0, repeats, column types: %s' % rows)

    plan = {'quests': [
        {'id': 7, 'name': 'Q', 'start': {'npc': 100, 'name': 'Al', 'xyz': [1, 2, 3]},
         'steps': [{'cond': 1, 'npc': 101, 'npc_name': 'Bo', 'xyz': [4, 5, 6], 'title': 't1'},
                   {'cond': 2, 'npc': 100, 'npc_name': 'Al', 'xyz': [1, 2, 3], 'title': 't2'},
                   {'cond': 3, 'title': 'hunt', 'spots': [[10, 20, 30, 1], [40, 50, 60, 2]]}]},
        {'id': 8, 'name': 'R', 'start': {'npc': 100, 'xyz': [1, 2, 3]},
         'steps': [{'cond': 1, 'title': 'h', 'spots': [[40, 50, 60, 1], [70, 80, 90, 1]]}, {'cond': 2, 'title': 'ask'}]}]}
    npcs_g, spots_g = quest_goals(plan)
    check([g[0] for g in npcs_g] == ['npc:100@1,2,3', 'npc:101@4,5,6'], 'npc goals once per npc and place: %s' % [g[0] for g in npcs_g])
    check([g[0] for g in spots_g] == ['spot:q7/3#0', 'spot:q7/3#1', 'spot:q8/1#1'], 'spot goals once per place, key of the first step: %s' % [g[0] for g in spots_g])
    check(all(KEY_RE[g[1]].match(g[0]) for g in npcs_g + spots_g + boss_goals(rows, 'rb', {})), 'every key matches its kind pattern')
    check(boss_goals([(25001, 1, 2, 3)], 'gb', {25001: 'X'})[0] == ('gb:25001', 'gb', 25001, 'X', [1, 2, 3]), 'boss goal record')

    comp = main_component(7, [(0, 1), (1, 2), (3, 4), (5, 5)])
    check(comp == {0, 1, 2}, 'main component = the biggest one: %s' % sorted(comp))

    nodes = [[0, 'town', 0, 0, 0, 0, 'T0'], [1, 'arrival', 10000, 0, 0, -1, 'A1'], [2, 'arrival', 15000, 0, 0, -1, 'A2'],
             [3, 'town', 17000, 0, 0, 0, 'T3'], [4, 'grid', 100, 0, 0, 0, ''], [5, 'grid', 1000, 0, 0, 0, ''], [6, 'grid', 2000, 0, 0, 0, ''],
             [7, 'grid', 3000, 0, 0, 0, ''], [8, 'grid', 4000, 0, 0, 0, ''], [9, 'grid', 5000, 0, 0, 0, ''], [10, 'grid', 6000, 0, 0, 0, ''],
             [11, 'grid', 7000, 0, 0, 0, ''], [12, 'grid', 9000, 0, 0, 0, ''], [13, 'grid', 500, 500, 0, 0, '']]
    hubs = [n for n in nodes if n[1] in ('town', 'arrival')]
    bucket = NodeBuckets(NODE_DIST, nodes)
    main = set(range(14)) - {13}
    check(on_graph([0, 0, 0], bucket) == (0, 0.0), 'ON_GRAPH: a goal on a node')
    check(on_graph([120, 0, 50], bucket) == (4, 20.0), 'ON_GRAPH: a goal within %d (height within %d) of a node' % (ARRIVE, ARRIVE_DZ))
    check(on_graph([0, 0, 1000], bucket) is None, 'not ON_GRAPH: a node right below, another floor')
    check(on_graph([300, 0, 0], bucket) is None, 'not ON_GRAPH: the nearest node farther than %d' % ARRIVE)
    cs = candidates([0, 0, 1000], hubs, bucket, main)
    check([c[2] for c in cs if c[0] == 'hub'] == [0, 1], 'hubs: two nearest within %d (a node of another floor counts): %s' % (HUB_DIST, cs))
    check([c[2] for c in cs if c[0] == 'node'] == [4, 5, 6, 7, 8, 9], 'nodes: six nearest of the main component within %d, not off the main component: %s' % (NODE_DIST, [c[2] for c in cs]))
    check(candidates([0, 0, 1000], hubs, bucket, main, {'99_99'}) == [], 'regions filter drops anchors outside')
    far = candidates([40000, 0, 0], hubs, bucket, main)
    check([(c[0], c[2]) for c in far] == [('hubfar', 3), ('hubfar', 2), ('nodefar', 1), ('nodefar', 12), ('nodefar', 11)],
          'fallback: nothing within %d / %d - %d hubs and %d main nodes within %d: %s' % (HUB_DIST, NODE_DIST, FAR_HUBS, FAR_NODES, FAR_DIST, far))
    check(candidates([100000, 0, 0], hubs, bucket, main) == [], 'fallback: nothing within %d - no anchor' % FAR_DIST)
    check(nearest_main([100000, 0, 0], nodes, main) == (3, 83000.0), 'nearest main node at any distance (for the report)')

    doors = closed_doors('<list><door id="1" name="a" height="100" pos="5,5,5" node1="1,1" node2="1,9" node3="2,9" node4="2,1" nodeZ="-10" />'
                         '<door id="2" name="b" height="100" pos="5,5,5" node1="1,1" node2="1,9" node3="2,9" node4="2,1" nodeZ="0" default_status="open" />'
                         '<!-- <door id="3" name="c" height="1" pos="5,5,5" node1="1,1" node2="1,9" node3="2,9" node4="2,1" nodeZ="0" /> -->'
                         '<door id="4" name="d" height="1" pos="5,5,5" node1="1,1" node2="1,9" node3="2,9" node4="2,1" nodeZ="0" check_collision="false" /></list>')
    check([d[:3] for d in doors] == [(1, -10, 90)], 'closed doors: default close only, comments, no collision: %s' % [d[:3] for d in doors])

    meta = {'generator': 'g', 'core': 'c', 'routes_built': 'r', 'params': {'hop': HOP, 'arrive': ARRIVE},
            'goals': [{'key': 'npc:1@0,0,0', 'kind': 'npc', 'ref': 7, 'name': 'n', 'to': [0, 0, 0]},
                      {'key': 'rb:2', 'kind': 'rb', 'ref': 2, 'name': 'b', 'to': [5, 5, 5]},
                      {'key': 'gb:3', 'kind': 'gb', 'ref': 3, 'name': 'g', 'to': [9, 9, 9]},
                      {'key': 'npc:4@1,1,1', 'kind': 'npc', 'ref': 8, 'name': 'o', 'to': [1, 1, 1]}],
            'anchors': {'4': ['arrival', 'Here'], '5': ['grid', '']}}
    obj = build_file(meta, {0: [{'group': 'hub', 'anchor': 4, 'len': 100, 'lanes': 31, 'pts': [[100, 0, 0], [0, 0, 0]]},
                                {'group': 'node', 'anchor': 5, 'len': 50, 'lanes': 1, 'pts': [[50, 0, 0], [0, 0, 0]]}]},
                     {1: ('BEHIND_DOOR:17', 'door 17'), 2: ('BUDGET', 'x')}, {'cells': 8000000, 'seconds': 3, 'threads': 8}, {3: (6, 1)})
    check(obj['format'] == FORMAT and set(obj) == {'format', '_meta', 'roads', 'none'}, 'file: format and the three keys')
    check([r['id'] for r in obj['roads']] == [1, 2] and all(r['pts'][0] == r['from']['xyz'] for r in obj['roads']), 'roads: ids, pts[0] = from.xyz')
    check([r['from']['kind'] for r in obj['roads']] == ['arrival', 'node'], 'from.kind: arrival / town kept, other nodes - node')
    c = obj['_meta']['counts']
    check((c['goals'], c['road'], c['none'], c['door'], c['budget'], c['ongraph'], c['roads'], c['hops']) == (4, 1, 2, 1, 1, 1, 2, 2), 'counts: %s' % c)
    check(all(r['key'] != 'npc:4@1,1,1' for r in obj['roads'] + obj['none']), 'ON_GRAPH goal: neither a road nor a none')
    check([n['why'] for n in obj['none']] == ['BEHIND_DOOR:17', 'BUDGET'], 'none: why kept')
    tmp = os.path.join(os.environ.get('TEMP', '.'), 'kb_goal_roads_selftest_%d.json' % os.getpid())
    dump_file(obj, tmp)
    back = kb_routes.load_json(tmp)
    os.remove(tmp)
    check(back['roads'] == obj['roads'] and back['none'] == obj['none'] and back['format'] == FORMAT, 'dump_file round trip')
    check(region_of(-3336, 53135) == '19_19' and region_of(51210, 82474) == '21_20', 'region of a point')

    if bad:
        print('PART python FAILED %d/%d' % (len(bad), ok[0] + len(bad)))
        return 1
    print('PART python OK %d' % ok[0])
    return 0


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='cmd', required=True)
    p = sub.add_parser('prepare')
    p.add_argument('--kb', required=True)
    p.add_argument('--datapack', required=True)
    p.add_argument('--sql', required=True, help='the core sql\\game folder (raidboss_spawnlist.sql, grandboss_data.sql)')
    p.add_argument('--out', required=True)
    p.add_argument('--limit', type=int, default=0, help='only the first N goals (0 = all); the acceptance cases are added')
    p.add_argument('--regions', default='', help='only goals and anchors in these geodata regions (X_Y,...)')
    p.add_argument('--no-cases', action='store_true', help='without the acceptance cases')
    p.add_argument('--pin', default='', help='setup\\01_core_pin.ps1 (the core commit for _meta)')
    s = sub.add_parser('assemble')
    s.add_argument('--work', required=True)
    s.add_argument('--out', required=True)
    s.add_argument('--report', required=True)
    d = sub.add_parser('doors')
    d.add_argument('--datapack', required=True)
    d.add_argument('--out', required=True)
    sub.add_parser('selftest')
    a = ap.parse_args()
    if a.cmd == 'prepare':
        return prepare(a)
    if a.cmd == 'assemble':
        return assemble(a)
    if a.cmd == 'doors':
        return doors_cmd(a)
    return selftest(a)


if __name__ == '__main__':
    sys.exit(main())
