"""Core 14.11 (user 14.11: "resources from spoil, from quests - molds at the farm, and the stakato quest on high levels gives a lot
of what is needed"): the repeatable quests that pay in crafting resources, with their exchange options, read from the quest
scripts of the datapack (no ids by memory):
  631 Delicious Top Choice Meat (Beast Farm, Tunatun): 120 Top Quality Meat -> one of six rewards (molds, Asofe, Thons, Enria);
  627 Heart in Search of Power (Mysterious Necromancer): 300 Beads of Obedience -> one of Asofe / Thons / Enria / Mold Hardener / adena;
  640 The Zero Hour (Kahman, stakatos): Fangs of Stakato -> any number of exchanges (Enria, Asofe, Thons, Varnish of Purity,
      Synthetic Cokes, Compound Braid, Durable Metal Plate, Mithril Alloy, Oriharukon);
  647 Influx of Machines (Gutenhagen): 500 Destroyed Golem Shards -> a random B-grade weapon recipe (60%).
Core 16.11d (user 16.11: "let them do the quests for the A recipes of weapons and armor and for the S recipes"):
  358 Illegitimate Child of a Goddess (Oltlin, Aden): 108 Snake Scales -> a random A jewelry / shield recipe (the reward comes on talk);
  617 Gather the Flames (Vulcan, Forge of Gods): 1000 Torches -> a random S weapon recipe (60%);
  619 Relics of the Old Empire (Ghost of Adventurer, Imperial Tomb): 1000 Broken Relic Parts -> a random S weapon recipe (60%);
  623 The Finest Food (Jeremy, Goddard): 100 + 100 + 100 ingredients -> a Sealed Tateossian (S jewelry) recipe 33 %, else adena.
  Not taken: 375 (needs the stone of 374 by luck), 376 / 377 (sets of books), 620 (Four Sepulchers), 642 (150 tissues + an egg of 1 %,
  level 75+, once). S armor recipes come from no quest of this datapack - only drop / spoil.
The bots (AiQuest) value these quests by the wished rewards (their resale at the market's price, Core 16.11d) and pick the option they need.
Usage: python kb_craft_quests.py <datapack_dir> <kb_dir>   -> <kb_dir>/craft_quests.json"""
import json, os, re, sys, time


def src(dp, name):
    with open(os.path.join(dp, 'scripts', 'quests', name, name + '.java'), encoding='utf-8') as f:
        return f.read()


def const(s, name):
    m = re.search(r'private static final int %s = (\d+);' % name, s)
    if not m:
        raise SystemExit('constant %s not found' % name)
    return int(m.group(1))


def int_rows(block):
    return [[int(x) for x in re.findall(r'\d+', row)] for row in re.findall(r'\{([\d,\s]+)\}', block)]


def array(s, name):
    m = re.search(r'%s =\s*\{(.*?)\n\t\};' % name, s, re.S)
    if not m:
        raise SystemExit('array %s not found' % name)
    return int_rows(m.group(1))


def q631(dp):
    s = src(dp, 'Q00631_DeliciousTopChoiceMeat')
    meat = const(s, 'TOP_QUALITY_MEAT')
    need = int(re.search(r'getQuestItemsCount\(player, TOP_QUALITY_MEAT\) >= (\d+)', s).group(1))
    options = [dict(event=str(i), item=r[0], count=r[1], cost=need) for i, r in enumerate(array(s, 'REWARDS'))]
    return dict(id=631, collect=meat, need=need, mode='choice', options=options, npc=const(s, 'TUNATUN'))


def q627(dp):
    s = src(dp, 'Q00627_HeartInSearchOfPower')
    bead = const(s, 'BEAD_OF_OBEDIENCE')
    need = int(re.search(r'getQuestItemsCount\(player, BEAD_OF_OBEDIENCE\) == (\d+)', s).group(1))
    options = []
    for ev, item, count, adena in re.findall(r'REWARDS\.put\("(\w+)", new int\[\]\s*\{\s*(\d+),\s*(\d+),\s*(\d+)\s*\}\);', s):
        options.append(dict(event=ev, item=int(item), count=int(count), adena=int(adena), cost=need))
    return dict(id=627, collect=bead, need=need, mode='choice', options=options, npc=const(s, 'NECROMANCER'))


def q640(dp):
    s = src(dp, 'Q00640_TheZeroHour')
    fang = const(s, 'FANG_OF_STAKATO')
    options = [dict(event=str(i), cost=r[0], item=r[1], count=r[2]) for i, r in enumerate(array(s, 'REWARDS'))]
    return dict(id=640, collect=fang, need=min(o['cost'] for o in options), mode='exchange', options=options, npc=const(s, 'KAHMAN'))


def q647(dp):
    s = src(dp, 'Q00647_InfluxOfMachines')
    shard = const(s, 'DESTROYED_GOLEM_SHARD')
    lo, hi = (int(x) for x in re.search(r'giveItems\(player, getRandom\((\d+), (\d+)\), 1\)', s).groups())
    ev = re.search(r'event\.equals\("(32069-06\.htm)"\)', s).group(1)
    need = int(re.search(r'getQuestItemsCount\(partyMember, DESTROYED_GOLEM_SHARD\) < (\d+)', s).group(1))
    options = [dict(event=ev, item=i, count=1, cost=need, chance=round(1.0 / (hi - lo + 1), 4)) for i in range(lo, hi + 1)]
    return dict(id=647, collect=shard, need=need, mode='random', options=options, npc=const(s, 'GUTENHAGEN'))


def const_any(s, name):
    """A constant, final or not (Q619: `private static int RELICS = 7254;`)."""
    m = re.search(r'private static (?:final )?int %s = (\d+);' % name, s)
    if not m:
        raise SystemExit('constant %s not found' % name)
    return int(m.group(1))


def flat_array(s, name):
    m = re.search(r'%s =\s*\{(.*?)\};' % name, s, re.S)
    if not m:
        raise SystemExit('array %s not found' % name)
    return [int(x) for x in re.findall(r'\b\d+\b', m.group(1))]


def random_options(event, ids, need):
    return [dict(event=event, item=i, count=1, cost=need, chance=round(1.0 / len(ids), 4)) for i in ids]


def q358(dp):
    s = src(dp, 'Q00358_IllegitimateChildOfTheGoddess')
    scale = const(s, 'SCALE')
    need = int(re.search(r'getQuestItemsCount\(player, SCALE\) < (\d+)', s).group(1))
    npc = int(re.search(r'addStartNpc\((\d+)\)', s).group(1))
    # The reward is given on talk (no link): event ''.
    return dict(id=358, collect=scale, need=need, mode='random', options=random_options('', flat_array(s, 'REWARD'), need), npc=npc)


def q617(dp):
    s = src(dp, 'Q00617_GatherTheFlames')
    torch = const(s, 'TORCH')
    m = re.search(r'event\.equals\("(31539-05\.htm)"\)\)\s*\{\s*if \(getQuestItemsCount\(player, TORCH\) >= (\d+)\)', s)
    ev, need = m.group(1), int(m.group(2))
    return dict(id=617, collect=torch, need=need, mode='random', options=random_options(ev, flat_array(s, 'REWARD'), need), npc=const(s, 'VULCAN'))


def q619(dp):
    s = src(dp, 'Q00619_RelicsOfTheOldEmpire')
    relics = const_any(s, 'RELICS')
    m = re.search(r'case "(31538-09\.htm)":\s*\{\s*if \(getQuestItemsCount\(player, RELICS\) >= (\d+)\)', s)
    ev, need = m.group(1), int(m.group(2))
    return dict(id=619, collect=relics, need=need, mode='random', options=random_options(ev, flat_array(s, 'RECIPES'), need), npc=const_any(s, 'GHOST_OF_ADVENTURER'))


def q623(dp):
    s = src(dp, 'Q00623_TheFinestFood')
    leaf = const(s, 'LEAF_OF_FLAVA')
    ev = re.search(r'event\.equals\("(31521-05\.htm)"\)', s).group(1)
    need = int(re.search(r'getQuestItemsCount\(player, LEAF_OF_FLAVA\) >= (\d+)', s).group(1))
    body = s[s.index('final int luck = getRandom(100);'):]
    body = body[:body.index('st.exitQuest')]
    options, low = [], 0
    for cond, block in re.findall(r'(?:if|else if) \(luck < (\d+)\)\s*\{(.*?)\}', body, re.S):
        item = re.search(r'giveItems\(player, (\d+), 1\)', block)
        adena = int(re.search(r'giveAdena\(player, (\d+)', block).group(1))
        options.append(dict(event=ev, item=int(item.group(1)) if item else 0, count=1 if item else 0, adena=adena, cost=need, chance=round((int(cond) - low) / 100.0, 4)))
        low = int(cond)
    rest = re.search(r'else\s*\{\s*giveAdena\(player, (\d+)', body[body.rindex('else'):])
    options.append(dict(event=ev, item=0, count=0, adena=int(rest.group(1)), cost=need, chance=round((100 - low) / 100.0, 4)))
    return dict(id=623, collect=leaf, need=need, mode='random', options=options, npc=const(s, 'JEREMY'))


def main():
    dp, kb = sys.argv[1], sys.argv[2]
    quests = [q631(dp), q627(dp), q640(dp), q647(dp), q358(dp), q617(dp), q619(dp), q623(dp)]
    out = {'_meta': {'generator': 'kb/tools/kb_craft_quests.py', 'built': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                     'note': 'repeatable quests paying in crafting resources: collect = quest item, need = items for one reward; '
                             'mode choice = one option per turn-in (event = the dialog link), exchange = any number of options while '
                             'the items last, random = one random option (chance)'},
           'quests': quests}
    with open(os.path.join(kb, 'craft_quests.json'), 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print('craft_quests.json: ' + ', '.join('%d (%s, %d options)' % (q['id'], q['mode'], len(q['options'])) for q in quests))


if __name__ == '__main__':
    main()
