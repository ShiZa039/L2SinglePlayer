import sys, os, re, glob, collections

LOGDIR = sys.argv[1]
files = glob.glob(os.path.join(LOGDIR, 'debug*.log'))
def order(f):
    m = re.search(r'debug\.(\d+)\.log$', f)
    return -int(m.group(1)) if m else 1
files.sort(key=order)

lv = {}
cls = {}
grade = {}
grade_ts = {}
karma = collections.Counter()
pk_lines = collections.defaultdict(list)
state_re = re.compile(r'\| at \S+ Lv(\d+) (\S+) ')
eq_re = re.compile(r'weapon grade (\d+)')
killer_re = re.compile(r'killed by the player (\S+)')
killers = collections.Counter()
victims_of = collections.defaultdict(collections.Counter)
death_ctx = collections.Counter()
for f in files:
    with open(f, 'r', encoding='utf-8', errors='replace') as fh:
        for line in fh:
            if ' STATE ' in line[:40]:
                m = state_re.search(line)
                if m:
                    b = line[33:50].strip()
                    lv[b] = int(m.group(1))
                    cls[b] = m.group(2)
                    if 'karma' in line or ' PK' in line:
                        karma[b] += 1
            elif ' EQUIP ' in line[:40]:
                m = eq_re.search(line)
                if m:
                    b = line[33:50].strip()
                    grade[b] = int(m.group(1))
                    grade_ts[b] = line[:19]
            elif ' DEATH ' in line[:40] and 'killed by the player' in line:
                m = killer_re.search(line)
                if m:
                    b = line[33:50].strip()
                    killers[m.group(1)] += 1
                    victims_of[m.group(1)][b] += 1

def need(l):
    return 5 if l >= 76 else 4 if l >= 61 else 3 if l >= 52 else 2 if l >= 40 else 1 if l >= 20 else 0

tab = collections.Counter()
low = []
for b, l in lv.items():
    if b not in grade:
        continue
    g = grade[b]
    n = need(l)
    tab[(n, g)] += 1
    if g < n:
        low.append((l, b, cls[b], g, n, grade_ts[b]))
print('bots with level and equip check:', sum(tab.values()))
print('(need grade, weapon grade) -> bots:')
for k in sorted(tab):
    print('  ', k, tab[k])
low.sort(reverse=True)
print('below grade:', len(low))
for x in low[:40]:
    print('  ', x)
print('karma STATE bots:', karma.most_common(20))
print('player killers:', killers.most_common(20))
for k, _ in killers.most_common(6):
    print('  ', k, 'lv', lv.get(k), cls.get(k), 'victims', victims_of[k].most_common(6))
