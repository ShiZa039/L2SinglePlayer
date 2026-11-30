#!/usr/bin/env python3
"""
scorecard.py - "is the bot getting better?" metric from server\\game\\log\\aibots\\debug.log (AiDebugLog).

Usage:  python scorecard.py --log debug.log [--kb kb] [--json out.json]

Per bot and in total:
  minutes      time covered by the bot's STATE lines (one per AiBot tick, 3 s)
  kills/h      KILL "killed ..." lines
  deaths/h     DEATH "killed by ..." lines
  spoil%       kills where the monster was spoiled by the bot / all kills
  spoil%*      the same, only monsters that HAVE a spoil list (needs --kb: npcs.json)
  spoilCast    real Spoil casts (R3 log: 'Spoil cast N/M'; older logs: orders)
  qDone/qGaveUp quests finished / given up (R3), profQ professions earned by quest
  lvl          level at the first / last STATE line
  adena/h      adena change per hour (spending included - a shopping trip lowers it)
  fight/walk/idle/stuck   share of STATE ticks: fighting (AI ATTACK/CAST or autoplay in combat), walking (AI MOVE_TO),
                          idle (anything else), stuck (a STUCK line in the same tick; counted out of walk/idle)
  town_idle    longest streak of idle ticks in a peace zone, minutes (R1 goal: no streak > 2 min)
  tp/gk        teleports in total / paid gatekeeper teleports
Only the standard library is used (Python 3.8+).
"""
import argparse
import json
import os
import re
import sys
from collections import defaultdict

LINE = re.compile(r'^(\d{4}-\d\d-\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) (\S+)\s+(\S+)\s+\| (.*)$')
STATE_LV = re.compile(r' Lv(\d+) ')
STATE_ADENA = re.compile(r' adena (-?\d+) ')
KILL = re.compile(r'^killed (.+?)#\d+ Lv(\d+) ')
TICK_S = 3.0


def seconds(m):
    return int(m.group(2)) * 3600 + int(m.group(3)) * 60 + int(m.group(4)) + int(m.group(5)) / 1000.0


def spoil_names(kb_dir):
    """Names of monsters with a spoil list (npcs.json); None when the KB is not given."""
    if not kb_dir:
        return None
    path = os.path.join(kb_dir, 'npcs.json')
    with open(path, encoding='utf-8') as f:
        data = json.load(f)
    names = set()
    for n in data.get('npcs', []):
        if n.get('spoil'):
            names.add(n.get('name'))
    return names


def new_bot():
    return {'first': None, 'last': None, 'ticks': 0, 'fight': 0, 'walk': 0, 'idle': 0, 'stuck': 0,
            'kills': 0, 'spoiled': 0, 'kills_spoilable': 0, 'spoiled_spoilable': 0, 'deaths': 0,
            'lvl0': None, 'lvl1': None, 'adena0': None, 'adena1': None, 'tp': 0, 'gk': 0,
            'town_idle_run': 0, 'town_idle_max': 0, 'stuck_at': set(), 'spoil_casts': 0, 'quests': 0, 'quests_up': 0, 'prof_q': 0}


def parse(log_path, spoilable):
    bots = defaultdict(new_bot)
    days = {}
    with open(log_path, encoding='utf-8', errors='replace') as f:
        for raw in f:
            m = LINE.match(raw.rstrip('\n'))
            if not m:
                continue
            day = m.group(1)
            if day not in days:
                days[day] = len(days)
            t = days[day] * 86400 + seconds(m)
            cat, name, msg = m.group(6), m.group(7), m.group(8)
            if name == '-':
                continue
            b = bots[name]
            if cat == 'STUCK':
                b['stuck_at'].add(int(t // TICK_S))
            elif cat == 'KILL':
                k = KILL.match(msg)
                if k:
                    b['kills'] += 1
                    mine = 'spoiled by me' in msg
                    b['spoiled'] += 1 if mine else 0
                    if spoilable is not None and k.group(1) in spoilable:
                        b['kills_spoilable'] += 1
                        b['spoiled_spoilable'] += 1 if mine else 0
            elif cat == 'DEATH' and msg.startswith('killed by'):
                b['deaths'] += 1
            elif cat == 'TELEPORT':
                b['tp'] += 1
                if msg.startswith('gatekeeper'):
                    b['gk'] += 1
            elif cat == 'COMBAT' and (msg.startswith('Spoil cast ') or (msg.startswith('Spoil on') and ', try ' in msg)):
                b['spoil_casts'] += 1  # R3: a real cast ('Spoil cast N/M'); logs before R3 wrote 'Spoil on ..., try N/4' per order.
            elif cat == 'QUEST' and ' DONE in ' in msg:
                b['quests'] += 1
            elif cat == 'QUEST' and ' GIVEN UP: ' in msg:
                b['quests_up'] += 1
            elif cat == 'QUEST' and msg.startswith('PROFESSION at ') and 'CHANGED to' in msg:
                b['prof_q'] += 1
            elif cat == 'STATE':
                b['first'] = t if b['first'] is None else b['first']
                b['last'] = t
                b['ticks'] += 1
                lv = STATE_LV.search(msg)
                ad = STATE_ADENA.search(msg)
                if lv:
                    b['lvl0'] = int(lv.group(1)) if b['lvl0'] is None else b['lvl0']
                    b['lvl1'] = int(lv.group(1))
                if ad:
                    b['adena0'] = int(ad.group(1)) if b['adena0'] is None else b['adena0']
                    b['adena1'] = int(ad.group(1))
                parts = msg.split(' | ')
                ai = next((p for p in parts if p.startswith('AI ')), '')
                auto = next((p for p in parts if p.startswith('auto')), '')
                tail = parts[-1] if parts else ''
                stuck = int(t // TICK_S) in b['stuck_at'] or int(t // TICK_S) - 1 in b['stuck_at']
                if ai.startswith('AI ATTACK') or ai.startswith('AI CAST') or ' combat' in auto:
                    b['fight'] += 1
                    kind = 'fight'
                elif stuck:
                    b['stuck'] += 1
                    kind = 'stuck'
                elif ai.startswith('AI MOVE_TO'):
                    b['walk'] += 1
                    kind = 'walk'
                else:
                    b['idle'] += 1
                    kind = 'idle'
                peace = tail.rstrip().endswith('peace')
                if kind == 'idle' and peace:
                    b['town_idle_run'] += 1
                    b['town_idle_max'] = max(b['town_idle_max'], b['town_idle_run'])
                else:
                    b['town_idle_run'] = 0
    return bots


def row(name, b, with_kb):
    minutes = max(0.05, ((b['last'] or 0) - (b['first'] or 0)) / 60.0)
    hours = minutes / 60.0
    ticks = max(1, b['ticks'])
    r = {
        'bot': name,
        'minutes': round(minutes, 1),
        'kills': b['kills'],
        'kills_h': round(b['kills'] / hours, 1),
        'deaths_h': round(b['deaths'] / hours, 1),
        'spoil_pct': round(100.0 * b['spoiled'] / b['kills'], 1) if b['kills'] else 0.0,
        'spoil_casts': b['spoil_casts'],
        'quests': b['quests'], 'quests_up': b['quests_up'], 'prof_q': b['prof_q'],
        'lvl': '%s->%s' % (b['lvl0'], b['lvl1']),
        'adena_h': int(((b['adena1'] or 0) - (b['adena0'] or 0)) / hours),
        'fight': round(100.0 * b['fight'] / ticks, 1),
        'walk': round(100.0 * b['walk'] / ticks, 1),
        'idle': round(100.0 * b['idle'] / ticks, 1),
        'stuck': round(100.0 * b['stuck'] / ticks, 1),
        'town_idle_min': round(b['town_idle_max'] * TICK_S / 60.0, 1),
        'tp': b['tp'],
        'gk': b['gk'],
    }
    if with_kb:
        r['spoil_pct_spoilable'] = round(100.0 * b['spoiled_spoilable'] / b['kills_spoilable'], 1) if b['kills_spoilable'] else 0.0
    return r


def total(bots, with_kb):
    agg = new_bot()
    minutes = 0.0
    for b in bots.values():
        if b['first'] is None:
            continue
        minutes += (b['last'] - b['first']) / 60.0
        for k in ('ticks', 'fight', 'walk', 'idle', 'stuck', 'kills', 'spoiled', 'kills_spoilable', 'spoiled_spoilable', 'deaths', 'tp', 'gk', 'spoil_casts', 'quests', 'quests_up', 'prof_q'):
            agg[k] += b[k]
        agg['town_idle_max'] = max(agg['town_idle_max'], b['town_idle_max'])
    hours = max(0.001, minutes / 60.0)
    ticks = max(1, agg['ticks'])
    r = {
        'bot': 'ALL',
        'minutes': round(minutes, 1),
        'kills': agg['kills'],
        'kills_h': round(agg['kills'] / hours, 1),
        'deaths_h': round(agg['deaths'] / hours, 1),
        'spoil_pct': round(100.0 * agg['spoiled'] / agg['kills'], 1) if agg['kills'] else 0.0,
        'spoil_casts': agg['spoil_casts'],
        'quests': agg['quests'], 'quests_up': agg['quests_up'], 'prof_q': agg['prof_q'],
        'lvl': '',
        'adena_h': '',
        'fight': round(100.0 * agg['fight'] / ticks, 1),
        'walk': round(100.0 * agg['walk'] / ticks, 1),
        'idle': round(100.0 * agg['idle'] / ticks, 1),
        'stuck': round(100.0 * agg['stuck'] / ticks, 1),
        'town_idle_min': round(agg['town_idle_max'] * TICK_S / 60.0, 1),
        'tp': agg['tp'],
        'gk': agg['gk'],
    }
    if with_kb:
        r['spoil_pct_spoilable'] = round(100.0 * agg['spoiled_spoilable'] / agg['kills_spoilable'], 1) if agg['kills_spoilable'] else 0.0
    return r


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--log', required=True)
    ap.add_argument('--kb', help='kb folder (npcs.json) for spoil%% of spoilable monsters')
    ap.add_argument('--json', help='write the rows here')
    a = ap.parse_args()
    spoilable = spoil_names(a.kb)
    bots = parse(a.log, spoilable)
    rows = [row(n, b, spoilable is not None) for n, b in sorted(bots.items()) if b['first'] is not None]
    rows.append(total(bots, spoilable is not None))
    cols = ['bot', 'minutes', 'kills', 'kills_h', 'deaths_h', 'spoil_pct'] + (['spoil_pct_spoilable'] if spoilable is not None else []) + \
           ['spoil_casts', 'quests', 'quests_up', 'prof_q', 'lvl', 'adena_h', 'fight', 'walk', 'idle', 'stuck', 'town_idle_min', 'tp', 'gk']
    head = {'spoil_pct': 'spoil%', 'spoil_pct_spoilable': 'spoil%*', 'town_idle_min': 'townIdle', 'kills_h': 'kill/h', 'deaths_h': 'death/h', 'adena_h': 'adena/h', 'spoil_casts': 'spoilCast', 'quests': 'qDone', 'quests_up': 'qGaveUp', 'prof_q': 'profQ'}
    widths = [max(len(head.get(c, c)), *(len(str(r.get(c, ''))) for r in rows)) for c in cols]
    print('  '.join(head.get(c, c).rjust(w) for c, w in zip(cols, widths)))
    for r in rows:
        print('  '.join(str(r.get(c, '')).rjust(w) for c, w in zip(cols, widths)))
    if a.json:
        with open(a.json, 'w', encoding='utf-8') as f:
            json.dump(rows, f, ensure_ascii=False, indent=1)
    return 0


if __name__ == '__main__':
    sys.exit(main())
