"""Market prices of the bots for an x25 server (Core 16.11c; 16.11d - enchant scrolls) -> kb/market_prices.json.

User 16.11 08:09 - the prices of 16.11b (reference price x 1.1-1.4) are far below an x25 market. His anchors:
  Dark Crystal Robe set ~200-300kk: Robe (full body) 90-120kk, Gloves 70-110kk (the scarcest part - recipes and pieces drop worst),
  Boots 15-20kk, Helmet 15-25kk; Arcana Mace without SA 300-400kk, with SA ~750kk. "From this scale all the other prices."

Model (per item, the reference price from gear.json):  mid = reference x K[grade][kind] x SLOT[slot] x special factors
  kind: weapon / armor / jewel. SLOT only for B+ armor (from C down the GM shop sells it at half the reference price).
  Special: SA weapon (" - " in the name) x SA; Sealed x SEALED; No grade - C not in the GM shop (duals, SA) x NOT_IN_GM_SHOP.
  Epic jewels: their own mid (EPIC, no reference price fits them).
  Parts / recipes (trade.json) of C+ gear: their value x the K x SLOT of their product (the dearest one) - the gloves' pieces are
  scarce like the gloves. Materials, crystals, gems - not in the table (their trade.json value stays).
  low / high = mid x (1 -+ SPREAD) - the bots ask between them by their greed (AiBazaarBot.ask), buy at most at mid.
Check with the anchors: DC Robe 5.08M x 20.7 = 105kk; DC Gloves 1.16M x 20.7 x 3.7 = 89kk; Boots x 0.73 = 17.5kk; Helmet 1.74M x 20.7 x 0.56
= 20kk; Arcana Mace 48.8M x 7.2 = 351kk, with SA x 2.14 = 752kk.
Usage: python gen_market_prices.py <kb_dir>   (writes <kb_dir>/market_prices.json)
"""
import json
import os
import sys

GRADES = ['NONE', 'D', 'C', 'B', 'A', 'S']
# market / reference price (mid) - S weapon and A armor are the user's anchors, the rest scaled from them (tune here).
# Core 18.11 (user 18.11: "B cheaper, but still twice as dear as C"; 18.11 run - 99 of 100 bots of Lv 55-71 still in C, ~86k adena an
# hour, B at 3-40kk): B on the same multiplier as C - its reference prices are already ~2x the C ones, so a B piece costs ~2x its C
# neighbour: Sword of Damascus 10.5kk vs Samurai Longsword 4.9kk, Doom Plate 3.8kk vs Full Plate 1.7kk. Was B 3.0 / 5.0 / 5.0.
# A / S stay on the user's x25 anchors.
K = {
    'weapon': {'C': 0.8, 'B': 0.8, 'A': 5.0, 'S': 7.2},
    'armor': {'C': 0.8, 'B': 0.8, 'A': 20.7, 'S': 25.0},
    'jewel': {'C': 0.8, 'B': 0.8, 'A': 12.0, 'S': 15.0},
}
# B+ armor piece vs the body piece of its set (DC: gloves 89kk of 1.16M, boots 17.5kk, helmet 20kk - the user's shares).
SLOT = {'chest': 1.0, 'legs': 1.0, 'gloves': 3.7, 'feet': 0.73, 'head': 0.56, 'shield': 0.56}
SA = 2.14              # Arcana Mace 750kk with SA / 351kk without
SEALED = 0.6           # Sealed B+ pieces need unsealing
NOT_IN_GM_SHOP = 1.5   # C gear the GM shop does not sell (duals, SA versions)
SPREAD = 0.15          # low / high around mid (the user's ranges are +-14-22%)
# Epic jewels - mid in adena (Claude's estimate for x25, not from the user - tune here).
EPIC = {
    'Ring of Queen Ant': 150_000_000,
    'Ring of Core': 100_000_000,
    'Earring of Orfen': 100_000_000,
    'Earring of Zaken': 400_000_000,
    'Necklace of Frintezza': 1_000_000_000,
    'Ring of Baium': 1_200_000_000,
    'Earring of Antharas': 2_000_000_000,
    'Necklace of Valakas': 2_500_000_000,
}
# Core 16.11d: enchant scrolls - the bots never read them, they sell / swap them (user: "the difference in resources, adena, enchant
# scrolls"). No NPC sells them; mid in adena - Claude's estimate for x25, not from the user - tune here.
SCROLLS = {
    'Scroll: Enchant Weapon (Grade D)': 60_000, 'Scroll: Enchant Armor (Grade D)': 12_000,
    'Scroll: Enchant Weapon (Grade C)': 300_000, 'Scroll: Enchant Armor (Grade C)': 50_000,
    'Scroll: Enchant Weapon (Grade B)': 1_200_000, 'Scroll: Enchant Armor (Grade B)': 180_000,
    'Scroll: Enchant Weapon (Grade A)': 4_000_000, 'Scroll: Enchant Armor (Grade A)': 600_000,
    'Scroll: Enchant Weapon (Grade S)': 12_000_000, 'Scroll: Enchant Armor (Grade S)': 2_000_000,
    'Blessed Scroll: Enchant Weapon (Grade D)': 400_000, 'Blessed Scroll: Enchant Armor (Grade D)': 80_000,
    'Blessed Scroll: Enchant Weapon (Grade C)': 2_000_000, 'Blessed Scroll: Enchant Armor (Grade C)': 350_000,
    'Blessed Scroll: Enchant Weapon (Grade B)': 8_000_000, 'Blessed Scroll: Enchant Armor (Grade B)': 1_200_000,
    'Blessed Scroll: Enchant Weapon (Grade A)': 25_000_000, 'Blessed Scroll: Enchant Armor (Grade A)': 4_000_000,
    'Blessed Scroll: Enchant Weapon (Grade S)': 70_000_000, 'Blessed Scroll: Enchant Armor (Grade S)': 12_000_000,
}
JEWEL_SLOTS = ('finger', 'ear', 'neck')


def kind_of(g):
    if g['slot'] == 'weapon':
        return 'weapon'
    if g['slot'] in JEWEL_SLOTS:
        return 'jewel'
    return 'armor'


def factor(g):
    """market / reference of a gear item, None below C or without a reference price."""
    if g['grade'] not in ('C', 'B', 'A', 'S') or g.get('coupon') or g.get('temp'):
        return None
    k = kind_of(g)
    f = K[k][g['grade']]
    if k == 'armor' and g['grade'] != 'C':
        f *= SLOT.get(g['slot'], 1.0)
    if k == 'weapon' and ' - ' in g['name']:
        f *= SA
    if g.get('sealed'):
        f *= SEALED
    if g['grade'] == 'C' and not g.get('gm'):
        f *= NOT_IN_GM_SHOP
    return f


def rnd(v):
    """Round to 3 significant digits (12 345 678 -> 12 300 000), at least 1 000."""
    v = max(1000, int(v))
    s = len(str(v)) - 3
    return int(round(v / 10 ** s) * 10 ** s) if s > 0 else v


def main(kb):
    gear = json.load(open(os.path.join(kb, 'gear.json'), encoding='utf-8'))
    items = gear['items'] if isinstance(gear, dict) and 'items' in gear else gear
    items = list(items.values()) if isinstance(items, dict) else items
    by_id = {g['id']: g for g in items}
    out = {}
    for g in items:
        if g['name'] in EPIC:
            mid = EPIC[g['name']]
        else:
            f = factor(g)
            if f is None or g['price'] <= 0:
                continue
            mid = g['price'] * f
        out[str(g['id'])] = [rnd(mid * (1 - SPREAD)), rnd(mid), rnd(mid * (1 + SPREAD))]
    goods = 0
    trade = json.load(open(os.path.join(kb, 'trade.json'), encoding='utf-8'))['items']
    for iid, t in trade.items():
        if t.get('cls') not in ('part', 'recipe') or not t.get('value'):
            continue
        best = None
        for p in t.get('products', []):
            g = by_id.get(p)
            f = factor(g) if g else None
            if f is not None and g['name'] not in EPIC:
                best = f if best is None else max(best, f)
        if best is None:
            continue
        mid = t['value'] * best
        out[str(iid)] = [rnd(mid * (1 - SPREAD)), rnd(mid), rnd(mid * (1 + SPREAD))]
        goods += 1
    scrolls = 0
    try:
        all_items = json.load(open(os.path.join(kb, 'items.json'), encoding='utf-8'))['items']
        all_items = all_items.values() if isinstance(all_items, dict) else all_items
    except OSError:
        all_items = []
    for it in all_items:
        mid = SCROLLS.get(it.get('name'))
        if mid:
            out[str(it['id'])] = [rnd(mid * (1 - SPREAD)), rnd(mid), rnd(mid * (1 + SPREAD))]
            scrolls += 1
    meta = {
        'source': 'kb/tools/gen_market_prices.py (Core 16.11c; 18.11 - B = 2 x C) from gear.json + trade.json',
        'anchors': 'user 16.11: DC Robe 90-120kk, DC Gloves 70-110kk, DC Boots 15-20kk, DC Helmet 15-25kk; Arcana Mace 300-400kk, SA ~750kk',
        'K': K, 'SLOT': SLOT, 'SA': SA, 'SEALED': SEALED, 'NOT_IN_GM_SHOP': NOT_IN_GM_SHOP, 'SPREAD': SPREAD,
        'epic_mid': EPIC, 'scrolls_mid': SCROLLS, 'gear': len(out) - goods - scrolls, 'parts_recipes': goods, 'enchant_scrolls': scrolls,
        'format': 'item id -> [low, mid, high] adena, no enchant (AiBazaar: +12% a level)',
    }
    with open(os.path.join(kb, 'market_prices.json'), 'w', encoding='utf-8') as f:
        json.dump({'_meta': meta, 'items': out}, f, ensure_ascii=False, indent=0)
    print('market_prices.json: %d gear, %d parts / recipes, %d enchant scrolls' % (len(out) - goods - scrolls, goods, scrolls))
    for name in ('Dark Crystal Robe', 'Dark Crystal Gloves - Robe', 'Dark Crystal Boots - Robe', 'Dark Crystal Helmet', 'Arcana Mace', 'Arcana Mace - Acumen'):
        g = next((x for x in items if x['name'] == name), None)
        if g and str(g['id']) in out:
            print('  %-28s %s' % (name, out[str(g['id'])]))


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'kb')
