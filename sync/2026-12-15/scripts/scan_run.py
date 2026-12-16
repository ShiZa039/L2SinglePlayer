import sys, os, re, glob, collections

LOGDIR = sys.argv[1]
OUT = sys.argv[2]

files = glob.glob(os.path.join(LOGDIR, 'debug*.log'))
def order(f):
    m = re.search(r'debug\.(\d+)\.log$', f)
    return -int(m.group(1)) if m else 1
files.sort(key=order)

line_re = re.compile(r'^(\d{4}-\d\d-\d\d) (\d\d):(\d\d):(\d\d)\.\d+ (\S+)\s+(\S+)\s+\| (.*)$')
cat = collections.Counter()
per_hour = collections.defaultdict(collections.Counter)
bots_hour = collections.defaultdict(set)
first_state = {}
last_state = {}
state_re = re.compile(r'Lv(\d+) (\S+) HP (\d+)/(\d+) .*?adena (\d+)')
sys_msgs = collections.Counter()
sys_samples = {}
stuck_kinds = collections.Counter()
stuck_bots = collections.Counter()
death_bots = collections.Counter()
death_by = collections.Counter()
death_player = 0
death_mob = 0
death_hour = collections.Counter()
kill_hour = collections.Counter()
levelups = collections.Counter()
prof = []
errors = collections.Counter()
error_samples = {}
words = {k: collections.Counter() for k in ['ENCHANT', 'SPARE', 'DYNAMIC', 'TROUBLE', 'NO WAY', 'GMSHOP', 'FARM', 'PARALLEL', 'TIMEOUT', 'GOALROAD', 'NOGRADE']}
word_samples = collections.defaultdict(list)
perf = []
pvp_pairs = collections.Counter()
chat_admin = []
coach = collections.Counter()
rescue = collections.Counter()
llm = collections.Counter()
llm_ms = []
quests_done = 0
quests_fail = collections.Counter()
trip = collections.Counter()
first_ts = None
last_ts = None
nlines = 0
bad_lines = 0

def norm(msg):
    m = re.sub(r'\d[\d ,.]*', '#', msg)
    m = re.sub(r'#\S*', '#', m)
    return m[:110]

def sample(key, line, store, n=3):
    lst = store.setdefault(key, [])
    if len(lst) < n:
        lst.append(line[:400])

for f in files:
    with open(f, 'r', encoding='utf-8', errors='replace') as fh:
        for line in fh:
            nlines += 1
            m = line_re.match(line)
            if not m:
                bad_lines += 1
                continue
            day, hh, mi, ss, c, bot, msg = m.groups()
            ts = f'{day} {hh}:{mi}:{ss}'
            if first_ts is None:
                first_ts = ts
            last_ts = ts
            hour = f'{day[5:]} {hh}'
            cat[c] += 1
            per_hour[hour][c] += 1
            if c == 'STATE':
                bots_hour[hour].add(bot)
                sm = state_re.search(msg)
                if sm:
                    rec = (ts, int(sm.group(1)), sm.group(2), int(sm.group(5)))
                    if bot not in first_state:
                        first_state[bot] = rec
                    last_state[bot] = rec
                continue
            low = msg.lower()
            if c == 'SYS':
                k = norm(msg)
                sys_msgs[k] += 1
                sample(k, line, sys_samples, 2)
                if msg.startswith('PERF'):
                    perf.append(ts + ' ' + msg[:300])
            if c == 'STUCK':
                stuck_bots[bot] += 1
                stuck_kinds[norm(msg)[:70]] += 1
            if c == 'DEATH' and msg.startswith('killed by'):
                death_bots[bot] += 1
                death_hour[hour] += 1
                who = msg[len('killed by '):].split(' at ')[0]
                death_by[who] += 1
            if c == 'DEATH' and 'killed by the player' in msg:
                death_player += 1
            if c == 'KILL':
                kill_hour[hour] += 1
            if c == 'LEVEL' and ('level up' in low or 'leveled up' in low or 'new level' in low):
                levelups[bot] += 1
            if 'PROFESSION' in msg and ('->' in msg) and c in ('QUEST', 'LEVEL', 'SYS'):
                if 'changed' in low or 'got' in low or 'became' in low or 'now' in low:
                    prof.append(line[:250])
            if ('exception' in low) or ('error' in low and c != 'CHAT') or ('failed' in low and c in ('SYS', 'LLM')):
                k = c + ' ' + norm(msg)[:90]
                errors[k] += 1
                sample(k, line, error_samples, 2)
            if 'enchant' in low and c not in ('MARKET', 'TRIP', 'CHAT', 'STORY', 'LIFE', 'SHOP', 'CRAFT', 'WH'):
                words['ENCHANT'][c + ' ' + norm(msg)[:80]] += 1
                sample('ENCHANT ' + c + ' ' + norm(msg)[:80], line, word_samples, 2)
            if 'spare' in low:
                words['SPARE'][c + ' ' + norm(msg)[:80]] += 1
                sample('SPARE ' + c + ' ' + norm(msg)[:80], line, word_samples, 2)
            if 'dynamic' in low:
                words['DYNAMIC'][c + ' ' + norm(msg)[:80]] += 1
                sample('DYNAMIC ' + c + ' ' + norm(msg)[:80], line, word_samples, 3)
            if 'TROUBLE' in msg:
                words['TROUBLE'][norm(msg)[:90]] += 1
                sample('TROUBLE ' + norm(msg)[:90], line, word_samples, 2)
            if 'NO WAY' in msg:
                words['NO WAY'][c] += 1
            if 'gm shop' in low or 'gmshop' in low:
                words['GMSHOP'][c + ' ' + norm(msg)[:80]] += 1
            if c == 'FARM':
                words['FARM'][norm(msg)[:80]] += 1
                sample('FARM ' + norm(msg)[:80], line, word_samples, 1)
            if 'parallel' in low:
                words['PARALLEL'][c + ' ' + norm(msg)[:60]] += 1
            if 'timeout' in low or 'timed out' in low:
                words['TIMEOUT'][c + ' ' + norm(msg)[:80]] += 1
                sample('TIMEOUT ' + c + ' ' + norm(msg)[:80], line, word_samples, 2)
            if 'goal road' in low or 'road geodata' in low and c == 'SYS':
                words['GOALROAD'][c + ' ' + norm(msg)[:80]] += 1
            if c == 'PVP' and ' on ' in msg and msg.startswith('cast'):
                tgt = msg.split(' on ')[1].split(' (')[0]
                pvp_pairs[(bot, tgt)] += 1
            if c == 'CHAT' and ('Admin' in line):
                if len(chat_admin) < 60:
                    chat_admin.append(line[:300])
            if c == 'COACH':
                coach[norm(msg)[:60]] += 1
            if c == 'RESCUE':
                rescue[norm(msg)[:50]] += 1
            if c == 'LLM':
                if msg.startswith('request'):
                    kind = msg.split(' ')[1]
                    llm['req ' + kind + (' PAR' if 'parallel slot' in msg else '')] += 1
                elif msg.startswith('HTTP'):
                    mm = re.match(r'HTTP (\d+) after (\d+) ms', msg)
                    if mm:
                        llm['http ' + mm.group(1)] += 1
                        llm_ms.append(int(mm.group(2)))
                else:
                    llm[norm(msg)[:60]] += 1
            if c == 'QUEST':
                if 'finished quest' in low or 'completed' in low or 'QUEST DONE' in msg:
                    quests_done += 1
            if c == 'TRIP':
                trip[norm(msg)[:40]] += 1

with open(OUT, 'w', encoding='utf-8') as o:
    w = lambda *a: print(*a, file=o)
    w('files', len(files), 'lines', nlines, 'unparsed', bad_lines, 'from', first_ts, 'to', last_ts)
    w('\n== categories'); [w(f'{v:9} {k}') for k, v in cat.most_common(60)]
    w('\n== per hour: bots in STATE, KILL, DEATH(killed by), STUCK, PVP, LLM')
    for h in sorted(per_hour):
        pc = per_hour[h]
        w(f'{h}  bots {len(bots_hour[h]):4}  kill {kill_hour[h]:6}  death {death_hour[h]:5}  stuck {pc["STUCK"]:6}  pvp {pc["PVP"]:6}  llm {pc["LLM"]:5}  lines {sum(pc.values()):8}')
    w('\n== bots seen', len(first_state))
    lv_gain = collections.Counter()
    gains = []
    for b, f0 in first_state.items():
        l1 = last_state[b]
        gains.append((l1[1] - f0[1], b, f0[1], l1[1], f0[2], l1[2], f0[3], l1[3]))
    gains.sort(reverse=True)
    tot = sum(g[0] for g in gains)
    w('total levels gained', tot, 'avg', round(tot / max(1, len(gains)), 2))
    w('level distribution at the end:', sorted(collections.Counter((g[3] // 10) * 10 for g in gains).items()))
    w('bots gained 0 levels:', sum(1 for g in gains if g[0] == 0))
    w('top gainers:'); [w('  ', g) for g in gains[:12]]
    w('adena: total start', sum(g[6] for g in gains), 'end', sum(g[7] for g in gains))
    w('class changes:'); [w('  ', g[1], g[4], '->', g[5]) for g in gains if g[4] != g[5]][:80]
    w('\n== deaths total (killed by)', sum(death_bots.values()), 'by players', death_player)
    w('top dead bots:', death_bots.most_common(15))
    w('top killers:', death_by.most_common(25))
    w('\n== stuck top bots:', stuck_bots.most_common(15))
    w('stuck kinds:'); [w(f'{v:7} {k}') for k, v in stuck_kinds.most_common(25)]
    w('\n== SYS messages'); [w(f'{v:7} {k}') for k, v in sys_msgs.most_common(80)]
    w('\n== errors'); [w(f'{v:7} {k}') for k, v in errors.most_common(60)]
    w('\n== error samples')
    for k, v in errors.most_common(25):
        for s in error_samples.get(k, []):
            w('  ', s.rstrip())
    for name, cnt in words.items():
        w(f'\n== {name}'); [w(f'{v:7} {k}') for k, v in cnt.most_common(30)]
    w('\n== word samples')
    for k, lst in word_samples.items():
        for s in lst:
            w('  ', s.rstrip())
    w('\n== PERF'); [w('  ', p) for p in perf[::6]]
    if perf: w('   last', perf[-1])
    w('\n== PVP top pairs (casts)', sum(pvp_pairs.values())); [w('  ', k, v) for k, v in pvp_pairs.most_common(20)]
    w('\n== COACH'); [w(f'{v:7} {k}') for k, v in coach.most_common(25)]
    w('\n== RESCUE'); [w(f'{v:7} {k}') for k, v in rescue.most_common(25)]
    w('\n== LLM'); [w(f'{v:7} {k}') for k, v in llm.most_common(40)]
    if llm_ms:
        s = sorted(llm_ms)
        w('LLM ms p50', s[len(s) // 2], 'p90', s[int(len(s) * .9)], 'max', s[-1], 'n', len(s))
    w('\n== quests finished (QUEST lines)', quests_done)
    w('\n== TRIP'); [w(f'{v:7} {k}') for k, v in trip.most_common(25)]
    w('\n== professions'); [w('  ', p.rstrip()) for p in prof[:60]]
    w('\n== chat with Admin'); [w('  ', p.rstrip()) for p in chat_admin]
