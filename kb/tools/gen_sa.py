"""Core 14.11 (user 14.11: "add every level and colour of SA crystals to the GM shop - let them buy and insert it themselves"):
the blacksmith's exchanges for L2_Bot_Build bots, from the datapack multisells:
  - bestow: weapon + Soul Crystal + gemstones + adena -> the weapon with a special ability (multisell 1005 - the blacksmiths of
    the towns, C and B grade; 311262510 / 311262501 - the Blacksmith of Mammon, A and S grade, flag "mammon");
  - unseal: a crafted Sealed glove / boot -> the piece of the armor type (multisell 1002, the town blacksmiths, free).
Plus the GM shop page of soul crystals: every colour (Red / Green / Blue), stage 0 - 12 and grade 13, at CRYSTAL_PRICE(stage)
(kb/tools/gen_gmshop.py writes the multisell from crystals()).
Usage: python gen_sa.py <datapack_dir> <kb_dir>   -> <kb_dir>/special_abilities.json"""
import json, os, re, sys, time, glob, xml.etree.ElementTree as ET

BESTOW_LISTS = {1005: False, 311262510: True, 311262501: True}  # list -> Blacksmith of Mammon only
UNSEAL_LIST = 1002
GM_SHOP_CRYSTALS = 9100402


def crystal_price(stage):
    """GM shop price of a soul crystal of this stage: 5 000 adena at stage 0, x1.6 per stage (stage 5 ~52 k, 8 ~215 k,
    10 ~550 k, 12 ~1.4 kk, grade 13 ~2.25 kk) - about the adena of the blacksmith's own fee for the grade."""
    return int(round(5000 * (1.6 ** stage), -2))


def load_items(dp):
    items = {}
    for f in glob.glob(os.path.join(dp, 'stats', 'items', '*.xml')):
        for it in ET.parse(f).getroot().findall('item'):
            d = {s.get('name'): s.get('val') for s in it.findall('set')}
            items[int(it.get('id'))] = dict(type=it.get('type'), name=it.get('name'), **d)
    return items


def crystals(items):
    """[(id, name, colour, stage, price)] of the GM shop page, colour by colour, stage up."""
    out = []
    for iid, d in items.items():
        n = d['name']
        m = re.match(r'^(Red|Green|Blue) Soul Crystal(?: - Stage (\d+)|: Grade (13))?$', n)
        if not m:
            continue
        stage = int(m.group(2) or m.group(3) or 0)
        out.append((iid, n, m.group(1).lower(), stage, crystal_price(stage)))
    order = {'red': 0, 'green': 1, 'blue': 2}
    out.sort(key=lambda x: (order[x[2]], x[3]))
    return out


def parse_list(path):
    root = ET.parse(path).getroot()
    npcs = [int(n.text) for n in root.findall('npcs/npc')]
    rows = []
    for item in root.findall('item'):
        ings = [(int(i.get('id')), int(i.get('count'))) for i in item.findall('ingredient')]
        prods = [(int(i.get('id')), int(i.get('count'))) for i in item.findall('production')]
        rows.append((ings, prods))
    return npcs, rows


def main():
    dp, kb = sys.argv[1], sys.argv[2]
    items = load_items(dp)
    crys = crystals(items)
    crystal_ids = {c[0] for c in crys}
    bestow = []
    for lst, mammon in BESTOW_LISTS.items():
        npcs, rows = parse_list(os.path.join(dp, 'multisell', '%d.xml' % lst))
        for ings, prods in rows:
            weapon = [i for i in ings if items.get(i[0], {}).get('type') == 'Weapon']
            crystal = [i for i in ings if i[0] in crystal_ids]
            gem = [i for i in ings if items.get(i[0], {}).get('name', '').startswith('Gemstone')]
            adena = sum(c for i, c in ings if i == 57)
            if len(weapon) != 1 or len(crystal) != 1 or len(prods) != 1:
                continue
            pname = items[prods[0][0]]['name']
            sa = pname.split(' - ', 1)[1] if ' - ' in pname else pname
            bestow.append(dict(weapon=weapon[0][0], crystal=crystal[0][0], gem=gem[0][0] if gem else 0, gems=gem[0][1] if gem else 0,
                               adena=adena, product=prods[0][0], sa=sa, grade=items[weapon[0][0]].get('crystal_type', 'NONE'),
                               list=lst, mammon=mammon, npcs=npcs))
    unseal = []
    npcs, rows = parse_list(os.path.join(dp, 'multisell', '%d.xml' % UNSEAL_LIST))
    for ings, prods in rows:
        if len(ings) != 1 or len(prods) != 1:
            continue
        to = items.get(prods[0][0], {})
        m = re.search(r' - (Heavy Armor|Light Armor|Robe)$', to.get('name', ''))
        if not m:
            continue
        unseal.append(dict(sealed=ings[0][0], to=prods[0][0], atype={'Heavy Armor': 'HEAVY', 'Light Armor': 'LIGHT', 'Robe': 'MAGIC'}[m.group(1)],
                           slot=to.get('bodypart', ''), list=UNSEAL_LIST, npcs=npcs))
    out = {
        '_meta': {'generator': 'kb/tools/gen_sa.py', 'built': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                  'note': 'bestow: blacksmith multisells (weapon + soul crystal + gems + adena -> weapon with SA), mammon = only the Blacksmith of Mammon; '
                          'unseal: multisell 1002 (Sealed gloves / boots -> the armor-type piece); crystals: GM shop 50100 page (multisell %d)' % GM_SHOP_CRYSTALS,
                  'bestow': len(bestow), 'unseal': len(unseal), 'crystals': len(crys)},
        'gm_shop_multisell': GM_SHOP_CRYSTALS,
        'crystals': [dict(id=i, name=n, color=c, stage=s, price=p) for i, n, c, s, p in crys],
        'bestow': bestow,
        'unseal': unseal,
    }
    with open(os.path.join(kb, 'special_abilities.json'), 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print('special_abilities.json: %d bestow (%d at town blacksmiths), %d unseal, %d crystals in the GM shop'
          % (len(bestow), sum(1 for b in bestow if not b['mammon']), len(unseal), len(crys)))


if __name__ == '__main__':
    main()
