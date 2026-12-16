"""Craft KB harness, part 1 (14.12, owner): the real kb/crafting.json and kb/trade.json against their git HEAD versions (read only:
git show HEAD:<file>) and kb/hunting_zones.json.
  crafting.json - every D / C gear recipe (crafters armD, armC, weapD, weapC; jewels included) lists its recipe item in "ing" exactly once,
                  count 1, and its name in "ingNames" at the same place; everything else of it equals HEAD; the B / A / S recipes and the
                  resource / supply recipes (res, cons) equal HEAD in every field; the crafters (pages) equal HEAD;
  trade.json    - the same goods as HEAD, the old fields of each equal HEAD (values and key order), the new key "mobs" is the last;
                  goods with a spawned drop / spoil source in a hunting zone (kb/item_sources.json) have rows, the others an empty list;
                  each row [zone, npc, level, "drop" | "spoil", eff, count] names an existing zone, a monster of that zone with that level
                  and count, a real source of the item; best yield first, at most 12; examples 1941 Brigandine Temper,
                  2186 Recipe: Brigandine Tunic.
Usage: python check.py <project_dir>. Prints "  ok   ..." / "  FAIL ..." lines and the count; exit code 0 = all ok, 1 = a failure.
Reads files only; line endings do not matter (JSON)."""
import json, os, subprocess, sys

root = sys.argv[1]
ok = 0
bad = 0


def check(cond, what):
    global ok, bad
    if cond:
        ok += 1
        print('  ok   ' + what)
    else:
        bad += 1
        print('  FAIL ' + what)


def kb(name):
    with open(os.path.join(root, 'kb', name), encoding='utf-8') as fh:
        return json.load(fh)


def head(name):
    out = subprocess.run(['git', '-C', root, 'show', 'HEAD:kb/' + name], capture_output=True)
    if out.returncode != 0:
        raise SystemExit('cannot read HEAD:kb/' + name + ': ' + out.stderr.decode('utf-8', 'replace'))
    return json.loads(out.stdout.decode('utf-8'))


GEAR_DC = ('armD', 'armC', 'weapD', 'weapC')

print('K1 crafting.json: the D / C gear recipes consume the recipe item, the rest equals HEAD')
now = kb('crafting.json')
old = head('crafting.json')
check(now['crafters'] == old['crafters'], 'crafters and their pages equal HEAD')
check(set(now['recipes']) == set(old['recipes']), 'the same recipe ids as HEAD (%d)' % len(now['recipes']))
cat = {}
for c in now['crafters']:
    for p in c['pages']:
        for r in p['recipes']:
            cat[str(r)] = c['category']
check(all(k in cat for k in now['recipes']), 'every recipe is on a crafter page')
per_cat = {}
dc_ok = 0
dc_bad = []
same_ok = 0
same_bad = []
for k, r in now['recipes'].items():
    o = old['recipes'].get(k)
    c = cat.get(k)
    if o is None or c is None:
        continue
    if c in GEAR_DC:
        per_cat[c] = per_cat.get(c, 0) + 1
        at = [n for n, (i, _) in enumerate(r['ing']) if i == r['recipeItem']]
        good = len(at) == 1 and r['ing'][at[0]][1] == 1 and len(r['ingNames']) == len(r['ing'])
        good = good and r['ingNames'][at[0]].startswith('Recipe')
        # Without the recipe item the recipe is HEAD's, field by field.
        if good:
            rest = dict(r, ing=[w for n, w in enumerate(r['ing']) if n != at[0]], ingNames=[w for n, w in enumerate(r['ingNames']) if n != at[0]])
            good = rest == o and not any(i == r['recipeItem'] for i, _ in o['ing'])
        if good:
            dc_ok += 1
        else:
            dc_bad.append(k)
    else:
        if r == o:
            same_ok += 1
        else:
            same_bad.append(k)
check(not dc_bad and dc_ok > 0, 'D / C gear: the recipe item once, count 1, its name at the same place, the rest = HEAD: %d ok, bad %s' % (dc_ok, dc_bad[:10]))
check(per_cat.get('armD', 0) == 52 and per_cat.get('armC', 0) == 92 and per_cat.get('weapD', 0) == 50 and per_cat.get('weapC', 0) == 81,
      'D / C gear recipes per crafter: %s (expected armD 52, armC 92, weapD 50, weapC 81)' % sorted(per_cat.items()))
check(not same_bad and same_ok > 0, 'B / A / S and res / cons recipes equal HEAD in every field: %d ok, bad %s' % (same_ok, same_bad[:10]))
# The names come from the item names: the recipe item's name is the one the datapack gives it (trade.json has the same name).
trade = kb('trade.json')['items']
names_ok = all(r['ingNames'][0] == trade[str(r['recipeItem'])]['name'] for k, r in now['recipes'].items() if cat.get(k) in GEAR_DC and str(r['recipeItem']) in trade)
check(names_ok, 'the recipe item names in ingNames equal the trade.json names of those items')
# Jewels are sold by the D / C armorsmiths and got the recipe item too.
jewel_pages = [p for c in now['crafters'] if c['category'] in ('armD', 'armC') for p in c['pages'] if p['title'] == 'Jewelry']
check(len(jewel_pages) == 2 and all(now['recipes'][str(i)]['ing'][0] == [now['recipes'][str(i)]['recipeItem'], 1] for p in jewel_pages for i in p['recipes']),
      'D / C jewelry pages: every jewel recipe consumes its recipe item')
for k in ('79', '124', '165', '52'):
    r = now['recipes'][k]
    check(r['ing'][0] == [r['recipeItem'], 1] and r['ing'][1:] == old['recipes'][k]['ing'], 'recipe %s %s (%s): ing %s' % (k, r['name'], r['grade'], r['ing']))
for k, r in now['recipes'].items():
    if cat.get(k) in ('armB', 'weapB'):
        check(r == old['recipes'][k] and any(i == r['recipeItem'] for i, _ in r['ing']), 'a B gear recipe as HEAD (with its datapack recipe item): %s %s' % (k, r['name']))
        break
for k, r in now['recipes'].items():
    if cat.get(k) == 'cons' and r['grade'] in ('D', 'C'):
        check(r == old['recipes'][k], 'a D / C supply recipe as HEAD (not gear): %s %s' % (k, r['name']))
        break
for k, r in now['recipes'].items():
    if cat.get(k) == 'res':
        check(r == old['recipes'][k] and not any(i == r['recipeItem'] for i, _ in r['ing']), 'a resource recipe as HEAD (no recipe item): %s %s' % (k, r['name']))
        break

print('K2 trade.json: old fields equal HEAD, the new key "mobs"')
told = head('trade.json')['items']
check(set(trade) == set(told), 'the same goods as HEAD (%d)' % len(trade))
old_same = sum(1 for i in told if i in trade and {f: v for f, v in trade[i].items() if f != 'mobs'} == told[i] and list(trade[i])[:-1] == list(told[i]))
check(old_same == len(told), 'old fields and their order equal HEAD: %d / %d' % (old_same, len(told)))
check(all(list(g)[-1] == 'mobs' and isinstance(g['mobs'], list) for g in trade.values()), 'every good has "mobs" (a list) as its last key')
zones = {z['id']: {m['id']: m for m in z['mobs']} for z in kb('hunting_zones.json')['zones']}
sources = {it['id']: it['sources'] for it in kb('item_sources.json')['items']}
mob_in_zones = set(m for z in zones.values() for m in z)
row_bad = []
order_bad = []
want_rows = 0
have_rows = 0
missing = []
for i, g in trade.items():
    src = [s for s in sources.get(int(i), []) if s['how'] in ('drop', 'spoil') and s.get('spawned') and s['npc'] in mob_in_zones]
    if src:
        want_rows += 1
        if g['mobs']:
            have_rows += 1
        else:
            missing.append(i)
    elif g['mobs']:
        row_bad.append((i, 'rows without a source'))
    if len(g['mobs']) > 12:
        row_bad.append((i, 'more than 12'))
    eff = {}
    for s in src:
        eff[(s['npc'], s['how'])] = eff.get((s['npc'], s['how']), 0) + s['eff']
    for w in g['mobs']:
        zid, npc, lvl, how, e, cnt = w
        m = zones.get(zid, {}).get(npc)
        if m is None or m['level'] != lvl or m['count'] != cnt or lvl <= 0 or how not in ('drop', 'spoil') or abs(eff.get((npc, how), -1) - e) > 0.0001:
            row_bad.append((i, w))
    ys = [w[4] * w[5] for w in g['mobs']]
    if ys != sorted(ys, reverse=True):
        order_bad.append(i)
    # The cut keeps the best: nothing left out yields more than the last row.
    if len(g['mobs']) == 12:
        allrows = [e * cnt for (npc, how), e in eff.items() for z in zones.values() if npc in z for cnt in [z[npc]['count']]]
        if sorted(allrows, reverse=True)[11] > ys[-1] + 1e-9:
            order_bad.append(i)
check(want_rows > 0 and not missing, 'goods with a spawned drop / spoil source in a zone have rows: %d / %d, missing %s' % (have_rows, want_rows, missing[:10]))
check(not row_bad, 'every row names a zone, its monster with that level and count, a real source with that eff; <= 12 rows: bad %s' % row_bad[:5])
check(not order_bad, 'rows sorted by yield (eff x count), the 12 best kept: bad %s' % order_bad[:10])
for i in ('1941', '2186'):
    g = trade[i]
    check(len(g['mobs']) > 0, '%s %s: %d rows, first %s' % (i, g['name'], len(g['mobs']), g['mobs'][:1]))
check(any(w[3] == 'drop' for g in trade.values() for w in g['mobs']) and any(w[3] == 'spoil' for g in trade.values() for w in g['mobs']), 'both kinds occur: drop and spoil')
print('K3 GiranCrafters window text (src/datapack, read only)')
with open(os.path.join(root, 'src', 'datapack', 'scripts', 'custom', 'GiranCrafters', 'GiranCrafters.java'), encoding='utf-8') as fh:
    text = fh.read()
check('<font color=\\"FF9966\\">D, C, B, A and S gear recipes need the recipe itself - it is used up.</font><br1>' in text, 'the window says D, C, B, A and S gear recipes need the recipe')
check('B, A and S recipes need' not in text, 'the old B / A / S line is gone')
check('if (!c.category().equals("res") && !c.category().equals("cons"))\n' in text.replace('\r\n', '\n'), 'the line is shown by every gear crafter (not res / cons)')
check(all(ord(ch) < 128 for ch in text), 'GiranCrafters.java is ASCII (the NA client has no Cyrillic)')
print('CHECK.PY %d ok, %d failed' % (ok, bad))
sys.exit(0 if bad == 0 else 1)
