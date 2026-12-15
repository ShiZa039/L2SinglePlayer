import re, glob, os, sys, collections

LOG = sys.argv[1]
files = glob.glob(os.path.join(LOG, 'debug*.log'))
files.sort(key=lambda f: -int(re.search(r'debug\.(\d+)\.log$', f).group(1)) if re.search(r'\.(\d+)\.log$', f) else 1)
lv = {}
gap = collections.Counter()
gap_bots = collections.defaultdict(set)
watch = collections.Counter()
pause = 0
resumed = 0
coach_bots = set()
cat = collections.Counter()
catbots = set()
resall = 0
deaths_bot = collections.Counter()
paused_now = {}
timeout_soon = 0
timeouts = 0
last_resume = {}
st = re.compile(r'\| at \S+ Lv(\d+) ')
ch = re.compile(r'chose zone #(-?\d+) (.*?) lvl (\d+)-(\d+) ')


def secs(l):
    return int(l[11:13]) * 3600 + int(l[14:16]) * 60 + int(l[17:19])


for f in files:
    with open(f, encoding='utf-8', errors='replace') as fh:
        for l in fh:
            c = l[24:33].strip()
            b = l[33:50].strip()
            msg = l[52:]
            if c == 'STATE':
                m = st.search(l)
                if m:
                    lv[b] = int(m.group(1))
            elif c == 'ZONE':
                m = ch.match(msg)
                if m and b in lv:
                    g = lv[b] - int(m.group(4))
                    k = '<=0' if g <= 0 else '1-3' if g <= 3 else '4-6' if g <= 6 else '7-9' if g <= 9 else '10+'
                    gap[k] += 1
                    gap_bots[k].add(b)
            elif c == 'STUCK' and 'WATCHDOG' in msg and 'no exp' in msg:
                watch[l[11:13]] += 1
            elif c == 'QUEST':
                if 'PAUSED until' in msg:
                    pause += 1
                    coach_bots.add(b)
                elif msg.startswith('RESUMED'):
                    resumed += 1
                    last_resume[b] = secs(l)
                elif 'PROBLEM (CONFUSED): timeout' in msg or 'GIVEN UP [TIMEOUT]' in msg:
                    timeouts += 1
                    if b in last_resume and 0 <= secs(l) - last_resume[b] <= 600:
                        timeout_soon += 1
            elif c == 'DEATH':
                if msg.startswith('killed by'):
                    deaths_bot[b] += 1
                    if 'Cat Gang' in msg:
                        cat[msg[10:].split(' at ')[0]] += 1
                        catbots.add(b)
                elif 'resurrected by the allies' in msg:
                    resall += 1
print('chose zone: bot level minus zone max level ->', dict(gap), 'total', sum(gap.values()), 'bots per bucket', {k: len(v) for k, v in gap_bots.items()})
print('watchdog no-exp per hour', sorted(watch.items()), 'total', sum(watch.values()))
print('quest PAUSED lines', pause, 'bots', len(coach_bots), 'RESUMED', resumed)
print('step timeouts', timeouts, 'of them within 10 min after RESUMED', timeout_soon)
print('deaths to Cat Gang', dict(cat), 'bots', len(catbots), 'resurrected by allies (all)', resall)
print('deaths per bot: top', deaths_bot.most_common(10), 'bots with 20+ deaths', sum(1 for v in deaths_bot.values() if v >= 20))
