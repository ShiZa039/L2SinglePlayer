import sys, os, re, glob, json, collections

LOG, KB, JAVA, OUT = sys.argv[1:5]
items = json.load(open(os.path.join(KB, 'items.json'), encoding='utf-8'))['items']
byid = {x['id']: x for x in items}
byname = {}
for x in items:
    byname.setdefault(x['name'], x)
GR = {'NONE': 0, 'D': 1, 'C': 2, 'B': 3, 'A': 4, 'S': 5}
GN = ['NG', 'D', 'C', 'B', 'A', 'S']


def need(l):
    return 5 if l >= 76 else 4 if l >= 61 else 3 if l >= 52 else 2 if l >= 40 else 1 if l >= 20 else 0


def kind(it):
    if it is None:
        return '?'
    r = it.get('roles') or []
    if it['type'] == 'Weapon':
        return 'weapon'
    if it['type'] == 'Armor':
        bp = it.get('bodypart') or ''
        if bp in ('neck', 'rear;lear', 'rfinger;lfinger', 'lear;rear', 'lfinger;rfinger') or 'jewel' in r:
            return 'jewel'
        return 'armor'
    return 'etc'


files = glob.glob(os.path.join(LOG, 'debug*.log'))
files.sort(key=lambda f: -int(re.search(r'debug\.(\d+)\.log$', f).group(1)) if re.search(r'debug\.(\d+)\.log$', f) else 1)
line_re = re.compile(r'^(\S+) (\d\d):(\d\d):(\d\d)\.\d+ (\S+)\s+(\S+)\s+\| (.*)$')
state_re = re.compile(r'Lv(\d+) (\S+) HP .*?adena (\d+).*?\| mode (\S+)')

H = collections.defaultdict(collections.Counter)
hbots = collections.defaultdict(set)
hmode = collections.defaultdict(dict)
first_state, last_state = {}, {}
wgrade = {}
equips = collections.Counter()
equip_rel = collections.Counter()
crafted = collections.Counter()
crafted_kind = collections.Counter()
crafted_final = collections.Counter()
crafters = collections.Counter()
lacks = collections.Counter()
lack_reason = collections.Counter()
lack_bots = collections.defaultdict(set)
crystallized = collections.Counter()
prio = {}
smith = collections.Counter()
smith_samples = []
ench = collections.Counter()
ench_samples = {}
q_bots = collections.defaultdict(set)
q_done = collections.Counter()
q_problem = collections.defaultdict(collections.Counter)
q_given = collections.defaultdict(collections.Counter)
q_trouble = collections.defaultdict(set)
q_names = {}
q_last = {}
q_aside = collections.Counter()
lvlcheck = {}
due_quest = collections.Counter()
paid_prof = []
prof_dec = collections.Counter()
prof_dec_samples = {}
prof_changed = []
prof_buyafter = []
rescue = collections.defaultdict(collections.Counter)
goalroad_req = collections.Counter()
goalroad_lines = collections.Counter()
goalroad_samples = []
stuck_kind = collections.Counter()
stuck_bot = collections.Counter()
trip_noneed_weapon = set()
trip_noneed_lines = 0
gear_shop = 0
weapon_trip_bots = set()
deaths_by_mob = collections.Counter()
idle_long = collections.Counter()
kill_first = collections.Counter()
first_ts = last_ts = None
n = 0
for f in files:
    with open(f, encoding='utf-8', errors='replace') as fh:
        for line in fh:
            n += 1
            m = line_re.match(line)
            if not m:
                continue
            day, hh, mi, ss, c, bot, msg = m.groups()
            ts = f'{day} {hh}:{mi}:{ss}'
            if first_ts is None:
                first_ts = ts
            last_ts = ts
            hour = hh
            if c == 'STATE':
                sm = state_re.search(msg)
                if sm:
                    mode = re.sub(r'\(.*', '', sm.group(4))
                    rec = (ts, int(sm.group(1)), sm.group(2), int(sm.group(3)), mode)
                    first_state.setdefault(bot, rec)
                    last_state[bot] = rec
                    hbots[hour].add(bot)
                    hmode[hour][bot] = mode
                continue
            H[hour][c] += 1
            if c == 'KILL':
                w = msg.split(' ')[0]
                kill_first[w] += 1
                if not msg.startswith('SWEEP'):
                    H[hour]['kills'] += 1
            elif c == 'DEATH' and msg.startswith('killed by'):
                if 'killed by the player' in msg:
                    H[hour]['death_pc'] += 1
                else:
                    H[hour]['death_mob'] += 1
                    deaths_by_mob[msg[10:].split(' at ')[0]] += 1
            elif c == 'STUCK':
                stuck_bot[bot] += 1
                k = re.sub(r'\d+', 'N', msg.split(':')[1] if ':' in msg else msg)[:60]
                stuck_kind[k] += 1
            elif c == 'IDLE':
                im = re.match(r'stands idle (\d+) s', msg)
                if im and int(im.group(1)) >= 300:
                    idle_long[bot] += 1
                    H[hour]['idle300'] += 1
            elif c == 'EQUIP':
                em = re.search(r'weapon grade (\d+)', msg)
                if em:
                    wgrade[bot] = int(em.group(1))
                em = re.match(r'equips (.+?)\((\d+)\) score gain', msg)
                if em:
                    it = byid.get(int(em.group(2)))
                    k = kind(it)
                    g = GR.get(it['grade'], 0) if it else 0
                    equips[(k, GN[g])] += 1
                    lv = last_state.get(bot, (0, 0))[1]
                    rel = 'below' if g < need(lv) else 'at' if g == need(lv) else 'above'
                    equip_rel[(k, rel)] += 1
                    H[hour]['equips'] += 1
            elif c == 'CRAFT':
                cm = re.match(r'SUCCESS (.+?) x(\d+) \(recipe (\d+)', msg)
                if cm:
                    it = byname.get(cm.group(1))
                    k = kind(it)
                    crafted[cm.group(1)] += int(cm.group(2))
                    crafted_kind[k] += 1
                    crafters[bot] += 1
                    if k in ('weapon', 'armor', 'jewel'):
                        crafted_final[(cm.group(1), it['grade'] if it else '?', bot)] += 1
                    H[hour]['craft'] += 1
                    continue
                cm = re.match(r'CRAFT_BUY: goal \[(.+?)\] not ready - still lacks (.+?) x(\d+) \((.+?)\)', msg)
                if cm:
                    lacks[cm.group(2)] += 1
                    lack_reason[cm.group(4)] += 1
                    lack_bots[cm.group(2)].add(bot)
                    continue
                cm = re.match(r'crystallized (.+?) ->', msg)
                if cm:
                    crystallized[cm.group(1)] += 1
                    continue
                cm = re.match(r'PRIORITY Lv (\d+): (.*?) -> (.*?)( \[set (.*?)\])? - (.*)$', msg)
                if cm:
                    sg = re.search(r'set grade (\w+)', cm.group(6))
                    prio[bot] = (int(cm.group(1)), cm.group(3), cm.group(5), sg.group(1) if sg else None, cm.group(6)[:120])
            elif c == 'SMITH':
                if msg.startswith('special ability') or msg.startswith('AUGMENT'):
                    smith[msg.split(' ')[0]] += 1
                    if len(smith_samples) < 12:
                        smith_samples.append(ts + ' ' + bot + ' ' + msg[:220])
            elif c == 'LEVEL':
                lm = re.match(r'level check: Lv (\d+) (\S+) \(tier (\d)\), next profession (.*?), due (\w+), adena (\d+)', msg)
                if lm:
                    lvlcheck[bot] = (ts, int(lm.group(1)), lm.group(2), int(lm.group(3)), lm.group(5) == 'true', int(lm.group(6)))
                elif msg.startswith('profession due, earned by the class quests'):
                    due_quest[bot] += 1
                elif msg.startswith('paid '):
                    paid_prof.append(ts + ' ' + bot + ' ' + msg[:160])
            if 'enchant' in msg.lower() and c in ('ENCHANT', 'EQUIP', 'SMITH', 'GEAR'):
                k = c + ' ' + re.sub(r'\d+', 'N', msg)[:70]
                ench[k] += 1
                ench_samples.setdefault(k, ts + ' ' + bot + ' ' + msg[:200])
            if 'GOAL ROAD' in msg or 'goal road' in msg:
                if 'GOAL ROAD request' in msg:
                    goalroad_req[hour] += 1
                else:
                    goalroad_lines[c + ' ' + re.sub(r'\d+', 'N', msg)[:60]] += 1
                    if len(goalroad_samples) < 8:
                        goalroad_samples.append(ts + ' ' + c + ' ' + bot + ' ' + msg[:260])
            if 'NO WAY' in msg or 'no way' in msg:
                H[hour]['noway'] += 1
            if c == 'TRIP':
                if 'NOT NEEDED' in msg:
                    trip_noneed_lines += 1
                    if 'weapon before the saving' in msg:
                        trip_noneed_weapon.add(bot)
                if '-> GEAR_SHOP' in msg or 'GEAR_SHOP' in msg.split(' ')[:3]:
                    gear_shop += 1
                if 'weapon before the saving' in msg and 'NOT NEEDED' not in msg:
                    weapon_trip_bots.add(bot)
            if 'PROFESSION' in msg:
                pm = re.match(r'PROFESSION (\S+) -> (\S+): (EARN by quest|BUY at the Class Manager) \((.*)\)', msg)
                if pm:
                    k = pm.group(3) + ' | ' + re.sub(r'\d+', 'N', pm.group(4))[:60]
                    prof_dec[k] += 1
                    prof_dec_samples.setdefault(k, ts + ' ' + bot + ' ' + msg[:250])
                elif msg.startswith('PROFESSION at'):
                    prof_changed.append(ts + ' ' + bot + ' ' + msg[:200])
                elif msg.startswith('PROFESSION:'):
                    prof_buyafter.append(ts + ' ' + bot + ' ' + msg[:160])
            if c == 'QUEST':
                qm = re.match(r'QUEST #(\d+)(?: (.*?))?(: | DONE| PROBLEM \((\w+)\)| GIVEN UP \[(\w+)\]| TROUBLE| REFUSED| CROWDED| NEEDS HELP)', msg)
                if qm:
                    qid = int(qm.group(1))
                    if qm.group(2):
                        q_names.setdefault(qid, qm.group(2))
                    q_bots[qid].add(bot)
                    tag = qm.group(3)
                    if tag == ' DONE':
                        q_done[qid] += 1
                        H[hour]['qdone'] += 1
                    elif tag.startswith(' PROBLEM'):
                        q_problem[qid][qm.group(4)] += 1
                    elif tag.startswith(' GIVEN UP'):
                        q_given[qid][qm.group(5)] += 1
                    elif tag == ' TROUBLE':
                        tm = re.search(r'TROUBLE at cond (-?\d+): (\d+) bots', msg)
                        if tm:
                            q_trouble[qid].add(int(tm.group(1)))
                    cm2 = re.search(r'cond (-?\d+) -> (-?\d+)', msg)
                    q_last[bot] = (ts, qid, int(cm2.group(2)) if cm2 else (q_last.get(bot, (0, 0, None))[2] if q_last.get(bot, (0, 0))[1] == qid else None), msg[:150])
                    if 'put aside - the profession quest comes first' in msg:
                        q_aside[qid] += 1
            if c == 'RESCUE':
                rm = re.search(r'quest #(\d+)', msg)
                if rm:
                    rk = re.sub(r'\d+', 'N', msg.split(':')[0])[:40]
                    rescue[int(rm.group(1))][rk] += 1

# java log: whole day
jbought = []
jquest = []
jroad = collections.defaultdict(collections.Counter)
jroad_fail = []
jpat = re.compile(r'^(\S+) (\d\d):\d\d:\d\d,\d+\t(\w+)\t\d+\t\S+\t(.*)$')
with open(JAVA, encoding='utf-8', errors='replace') as fh:
    for line in fh:
        m = jpat.match(line)
        if not m:
            continue
        hh, msg = m.group(2), m.group(4)
        bm = re.match(r'AiBot: (\S+) bought profession (\S+) -> (\S+) at Lv (\d+) for (\d+) adena', msg)
        if bm:
            jbought.append((hh,) + bm.groups())
            continue
        bm = re.match(r'AiBot: (\S+) became (\S+) by the class quest at (.*)\.$', msg)
        if bm:
            jquest.append((hh,) + bm.groups())
            continue
        if 'GOAL ROAD' in msg:
            k = msg.split('GOAL ROAD ')[1].split(' ')[0]
            jroad[hh][k] += 1
            if k == 'failed' and len(jroad_fail) < 10:
                jroad_fail.append(hh + ' ' + msg[:260])

with open(OUT, 'w', encoding='utf-8') as o:
    w = lambda *a: print(*a, file=o)
    w('lines', n, 'from', first_ts, 'to', last_ts)
    w('\n== per hour: bots, kills, deaths mob/pc, per bot-hour, stuck, idle>=300, noway, qdone, equips, craft')
    for h in sorted(H):
        b = len(hbots[h])
        d = H[h]['death_mob'] + H[h]['death_pc']
        w(f"{h}  bots {b:4}  kills {H[h]['kills']:6}  deaths {H[h]['death_mob']:4}/{H[h]['death_pc']:4}  d/bot-h {d / max(1, b):.2f}  kills/bot-h {H[h]['kills'] / max(1, b):5.1f}  stuck {H[h]['STUCK']:6}  idle300 {H[h]['idle300']:5}  noway {H[h]['noway']:5}  qdone {H[h]['qdone']:4}  equips {H[h]['equips']:4}  craft {H[h]['craft']:4}")
    w('\n== mode distribution per hour (last STATE of each bot in the hour), %')
    allm = collections.Counter()
    for h in hmode:
        allm.update(hmode[h].values())
    top = [k for k, _ in allm.most_common(12)]
    w('hour ' + ' '.join(f'{k[:9]:>9}' for k in top))
    for h in sorted(hmode):
        cc = collections.Counter(hmode[h].values())
        t = sum(cc.values())
        w(h + '   ' + ' '.join(f'{100 * cc[k] / t:9.0f}' for k in top) + f'   n={t}')
    w('\n== bots', len(first_state), 'levels gained', sum(last_state[b][1] - first_state[b][1] for b in first_state))
    w('level distribution end:', sorted(collections.Counter((r[1] // 10) * 10 for r in last_state.values()).items()))
    w('adena start', sum(r[3] for r in first_state.values()), 'end', sum(last_state[b][3] for b in first_state))
    cls_changes = [(b, first_state[b][2], last_state[b][2], last_state[b][1]) for b in first_state if first_state[b][2] != last_state[b][2]]
    w('class changes in the window:', len(cls_changes))
    w('\n== weapon grade vs need at the end (need, have) -> bots')
    tab = collections.Counter()
    for b, g in wgrade.items():
        if b in last_state:
            tab[(GN[need(last_state[b][1])], GN[min(g, 5)])] += 1
    for k in sorted(tab, key=lambda k: (GN.index(k[0]), GN.index(k[1]))):
        w('  ', k, tab[k])
    w('armor set grade from PRIORITY (need, set) -> bots')
    tab2 = collections.Counter()
    for b, p in prio.items():
        if b in last_state and p[3]:
            tab2[(GN[need(last_state[b][1])], p[3])] += 1
    for k in sorted(tab2):
        w('  ', k, tab2[k])
    w('equips by (kind, grade):', sorted(equips.items(), key=lambda x: -x[1]))
    w('equips vs level grade:', sorted(equip_rel.items(), key=lambda x: -x[1]))
    w('\n== CRAFT success lines by kind', dict(crafted_kind), 'crafters', len(crafters), crafters.most_common(10))
    w('crafted items (count):'); [w(f'  {v:5} {k}') for k, v in crafted.most_common(40)]
    w('crafted final gear:'); [w(f'  {v:3} {k}') for k, v in crafted_final.most_common(40)]
    w('CRAFT_BUY lacks reasons', dict(lack_reason))
    w('lacking items:'); [w(f'  {v:5} {k}  bots {len(lack_bots[k])}') for k, v in lacks.most_common(30)]
    w('crystallized:', crystallized.most_common(15))
    w('smith:', dict(smith)); [w('  ', s) for s in smith_samples]
    w('\n== enchant'); [w(f'  {v:5} {k} | {ench_samples[k]}') for k, v in ench.most_common(25)]
    w('\n== professions (java0, whole day): bought', len(jbought), 'by class quest', len(jquest))
    bh = collections.Counter(x[0] for x in jbought)
    qh = collections.Counter(x[0] for x in jquest)
    w('bought per hour', sorted(bh.items()))
    w('quest per hour', sorted(qh.items()))
    w('bought by tier fee', collections.Counter(x[5] for x in jbought))
    lvls = collections.defaultdict(list)
    for x in jbought:
        lvls[x[5]].append(int(x[4]))
    for fee, l in lvls.items():
        l.sort()
        w(f'  fee {fee}: levels min {l[0]} p50 {l[len(l) // 2]} max {l[-1]} n {len(l)}')
    w('became by class quest:'); [w('  ', x) for x in jquest]
    w('debug: PROFESSION decisions'); [w(f'  {v:4} {k} | {prof_dec_samples[k]}') for k, v in prof_dec.most_common(20)]
    w('debug: PROFESSION at NPC'); [w('  ', x) for x in prof_changed[:30]]
    w('debug: PROFESSION: buys after all'); [w('  ', x) for x in prof_buyafter[:40]]
    w('count buys-after-all kinds', collections.Counter(re.sub(r'\d+', 'N', x.split(' ', 3)[3]) for x in prof_buyafter))
    w('paid in debug window', len(paid_prof)); [w('  ', x) for x in paid_prof[:10]]
    w('\n== profession state at the end (level check)')
    over = []
    for b, r in lvlcheck.items():
        ts, lv, cl, tier, due, ad = r
        profl = [20, 40, 76][tier] if tier < 3 else 999
        if lv >= profl:
            over.append((lv - profl, b, lv, cl, tier, ad, due_quest.get(b, 0), q_last.get(b)))
    over.sort(reverse=True)
    w('bots past the profession level:', len(over), 'tiers', collections.Counter(x[4] for x in over))
    for x in over[:60]:
        ql = x[7]
        w(f'  +{x[0]:2} {x[1]:12} Lv{x[2]} {x[3]:18} tier{x[4]} adena {x[5]:9}  dueQuestLines {x[6]:4}  last quest: ' + (f'#{ql[1]} {q_names.get(ql[1], "")} cond {ql[2]} @ {ql[0][11:]} | {ql[3][:90]}' if ql else '-'))
    w('\n== class quests (ids 211-235, 401-420)')
    for qid in sorted(q_bots):
        if not (211 <= qid <= 235 or 401 <= qid <= 420):
            continue
        w(f'  #{qid} {q_names.get(qid, ""):32} bots {len(q_bots[qid]):3} done {q_done[qid]:3} problems {dict(q_problem[qid])} given {dict(q_given[qid])} trouble conds {sorted(q_trouble[qid])} aside {q_aside[qid]} rescue {dict(rescue[qid].most_common(4))}')
    w('\n== other quests: done top'); [w(f'  {v:4} #{k} {q_names.get(k, "")}') for k, v in q_done.most_common(25)]
    w('quests with trouble:', {k: sorted(v) for k, v in q_trouble.items()})
    w('quests given up:', sorted(((sum(v.values()), k, q_names.get(k, ''), dict(v)) for k, v in q_given.items()), reverse=True)[:25])
    w('\n== goal roads: debug request lines per hour', sorted(goalroad_req.items()))
    w('goal road other lines'); [w(f'  {v:6} {k}') for k, v in goalroad_lines.most_common(15)]
    [w('  ', s) for s in goalroad_samples]
    w('java GOAL ROAD per hour'); [w('  ', h, dict(jroad[h])) for h in sorted(jroad)]
    w('java GOAL ROAD failed samples'); [w('  ', s) for s in jroad_fail]
    w('\n== stuck kinds'); [w(f'  {v:6} {k}') for k, v in stuck_kind.most_common(20)]
    w('stuck top bots', stuck_bot.most_common(12))
    w('idle>=300 top bots', idle_long.most_common(12))
    w('\n== trips: NOT NEEDED lines', trip_noneed_lines, 'bots with "weapon before saving" NOT NEEDED', len(trip_noneed_weapon), 'GEAR_SHOP lines', gear_shop, 'bots with a weapon-plan trip that went', len(weapon_trip_bots))
    w('top mob killers of bots', deaths_by_mob.most_common(15))
    w('KILL first words', kill_first.most_common(8))
