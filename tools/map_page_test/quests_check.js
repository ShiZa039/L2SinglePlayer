// ADR-0059: a self-check of the pure functions of the editor page "Quests" (src\aibots\web\quests.js) under Node.
// Run from the project root: node tools\map_page_test\quests_check.js
// The data is made up; the page code that touches document / window must not run when the file is loaded here.
'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..', '..');
const PAGE_JS = path.join(ROOT, 'src', 'aibots', 'web', 'quests.js');
const PAGE_HTML = path.join(ROOT, 'src', 'aibots', 'web', 'quests.html');

let total = 0;
const failed = [];

function check(name, cond) {
	total++;
	if (!cond) failed.push(name);
}

function eq(name, actual, expected) {
	const a = JSON.stringify(actual);
	const e = JSON.stringify(expected);
	total++;
	if (a !== e) failed.push(name + ': got ' + a + ', expected ' + e);
}

function finish() {
	for (const f of failed) console.log('FAIL ' + f);
	if (failed.length) {
		console.log('QUESTS PAGE CHECK FAILED (' + failed.length + ' of ' + total + ')');
		process.exitCode = 1;
	} else {
		console.log('QUESTS PAGE CHECK ALL OK (' + total + ')');
		process.exitCode = 0;
	}
}

// ------------------------------------------------------------ load

let Q = null;
try {
	Q = require(PAGE_JS);
} catch (e) {
	failed.push('require quests.js: ' + (e && e.stack ? e.stack : e));
}
check('module exports an object', Q !== null && typeof Q === 'object');
if (!Q) {
	finish();
	return;
}
for (const fn of ['mergeRows', 'sortRows', 'filterRows', 'counters', 'doneShare', 'fmtAgo', 'mapHref', 'labBody', 'runPairs', 'normAudit', 'normLab', 'normLog', 'filterEvents']) {
	check('exports ' + fn, typeof Q[fn] === 'function');
}

// The text rules of the page (by the source text).
const src = fs.readFileSync(PAGE_JS, 'utf8');
check('no innerHTML in the page script', !/innerHTML|outerHTML|insertAdjacentHTML|document\.write/.test(src));
check('every POST carries X-AiMap', /'X-AiMap': '1'/.test(src) && (src.match(/method: 'POST'/g) || []).length === 1);
check('page code runs only with a document', /if \(typeof window !== 'undefined' && typeof document !== 'undefined'\)/.test(src));
check('no BOM in quests.js', src.charCodeAt(0) !== 0xfeff);
const html = fs.readFileSync(PAGE_HTML, 'utf8');
check('quests.html loads quests.js and quests.css', html.indexOf('src="quests.js"') >= 0 && html.indexOf('href="quests.css"') >= 0);
check('no external resources in quests.html', !/(src|href)="(https?:)?\/\//.test(html));
const htmlIds = new Set();
let dupId = '';
for (const m of html.matchAll(/\sid="([^"]+)"/g)) {
	if (htmlIds.has(m[1])) dupId = m[1];
	htmlIds.add(m[1]);
}
check('no duplicate ids in quests.html' + (dupId ? ' (' + dupId + ')' : ''), dupId === '');
const missingIds = [];
for (const m of src.matchAll(/\$\('([A-Za-z0-9_]+)'\)/g)) if (!htmlIds.has(m[1])) missingIds.push(m[1]);
check('every $(id) of the script exists in quests.html' + (missingIds.length ? ' (' + missingIds.join(', ') + ')' : ''), missingIds.length === 0);

// ------------------------------------------------------------ made-up answers

const NOW = 1765600000000; // a fixed "now", ms
const audit = {
	format: 1,
	made: '2026-12-13T10:00:00Z',
	source: { plan_quests: 240, datapack_quests: 344, reach: 'NOT_EVALUATED' },
	summary: { quests: 4, ok: 2, warn: 0, fail: 2, skip: 0, byFinding: { NO_SPAWN: 1 }, skipReasons: {} },
	quests: [
		{ id: 101, name: 'Only In Audit', inPlan: true, verdict: 'OK', min: 1, max: 20, reach: 'NOT_EVALUATED', findings: [] },
		{ id: 303, name: 'Everywhere', inPlan: true, verdict: 'OK', min: 10, max: 30, reach: 'OK',
			findings: [{ code: 'NO_SPAWN', step: 2, what: 'mob', detail: 'no spawn', sev: 'warn' }, { code: 'NO_NPC', step: null, what: 'npc', detail: 'x', sev: 'error' }] },
		{ id: 505, name: 'Audit Fail Lab Pass', inPlan: false, verdict: 'FAIL', findings: [{ code: 'NO_ITEM', step: 1, what: 'w', detail: 'd', sev: 'error' }] },
		{ name: 'no id - dropped' }
	]
};
const lab = {
	format: 1,
	run: { started: 1765590000000, batch: 10, mode: { kind: 'all' } },
	queue: 7,
	active: [{ bot: 'qlab01', quest: 404, name: 'Lab Running', cond: 3, minutes: 12.4, x: 100, y: 200, z: -300 }],
	results: [
		{ quest: 303, name: 'Everywhere', verdict: 'PASS', code: '', cond: 5, step: 5, minutes: 20, bot: 'qlab02', t: 1000 },
		{ quest: 303, name: 'Everywhere', verdict: 'FAIL', code: 'TIMEOUT', cond: 2, step: 2, x: 1, y: 2, z: 3, minutes: 40, bot: 'qlab03', t: 2000 },
		{ quest: 505, verdict: 'PASS', code: '', minutes: 9, t: 5 },
		{ verdict: 'PASS' }
	],
	summary: { pass: 1, fail: 1, skip: 0, left: 7, byCode: { TIMEOUT: 1, NO_PATH: 3 } }
};
const log = {
	format: 1,
	saved: NOW - 5000,
	memoryOnly: false,
	kept: 3,
	quests: [
		{ id: 202, name: 'Only In Log', taken: 4, done: 1, dropped: 2, refused: 1,
			lastFail: { bot: 'Orard', cond: 2, code: 'NO_PATH', why: 'no way', x: 10, y: 20, z: 30, t: NOW - 5 * 60000 } },
		{ id: 303, name: 'Everywhere (log name)', taken: 2, done: 2, dropped: 0, refused: 0 },
		{ id: 10, name: 'beta', taken: 0, done: 0 },
		{ id: 2, name: 'Alpha', taken: 1, done: 0 },
		{ id: 1, name: '', taken: 3, done: 3 }
	],
	events: [
		{ t: NOW - 1000, bot: 'Orard', q: 202, name: 'Only In Log', ev: 'PROBLEM', cond: 2, code: 'NO_PATH', why: 'no way', x: 10, y: 20, z: 30 },
		{ t: NOW - 2000, bot: 'Bel', q: 303, name: 'Everywhere', ev: 'DONE', cond: 5 },
		{ t: NOW - 3000, bot: 'Orard', q: 303, name: 'Everywhere', ev: 'TAKEN', cond: 1 },
		'junk'
	]
};

// ------------------------------------------------------------ merge

const rows = Q.mergeRows(audit, lab, log);
const byId = new Map(rows.map((r) => [r.id, r]));
eq('row ids (sorted, junk dropped)', rows.map((r) => r.id), [1, 2, 10, 101, 202, 303, 404, 505]);

const r101 = byId.get(101);
check('audit only: audit present', r101 && r101.audit && r101.audit.verdict === 'OK');
check('audit only: no lab, no live, no lastFail, not running', r101 && r101.lab === null && r101.live === null && r101.lastFail === null && r101.running === null);
eq('audit only: name', r101.name, 'Only In Audit');

const r202 = byId.get(202);
check('log only: no audit, no lab', r202.audit === null && r202.lab === null && r202.running === null);
eq('log only: live counters', [r202.live.taken, r202.live.done, r202.live.dropped, r202.live.refused], [4, 1, 2, 1]);
eq('log only: share', r202.live.share, 0.25);
eq('log only: lastFail code', r202.lastFail && r202.lastFail.code, 'NO_PATH');
eq('log only: name from the log', r202.name, 'Only In Log');

const r303 = byId.get(303);
check('all three: audit + lab + live', r303.audit !== null && r303.lab !== null && r303.live !== null);
eq('all three: the audit name wins', r303.name, 'Everywhere');
eq('all three: the later lab result wins', [r303.lab.verdict, r303.lab.code, r303.lab.step, r303.lab.bot], ['FAIL', 'TIMEOUT', 2, 'qlab03']);
eq('all three: findings counted', [r303.audit.findings.length, r303.audit.errors, r303.audit.warns], [2, 1, 1]);
check('all three: no lastFail key -> null', r303.lastFail === null);
eq('all three: share 100 %', Q.fmtShare(r303.live.share), '100 %');

const r404 = byId.get(404);
check('lab running only: running, no result', r404.running !== null && r404.lab === null);
eq('lab running only: name from active', r404.name, 'Lab Running');
eq('labText running', Q.labText(r404), 'идёт, шаг 3, 12 мин');
eq('labText result', Q.labText(r303), 'FAIL · TIMEOUT · шаг 2 · 40 мин');
eq('labText none', Q.labText(r101), '—');
eq('lab result without a step: shows nothing for the step', Q.labText(byId.get(505)), 'PASS · 9 мин');

eq('lab results with an equal time: the later in the list wins',
	Q.mergeRows(null, { results: [{ quest: 7, verdict: 'FAIL' }, { quest: 7, verdict: 'PASS' }] }, null)[0].lab.verdict, 'PASS');

// ------------------------------------------------------------ empty, missing, broken answers

eq('all null -> no rows', Q.mergeRows(null, null, null), []);
eq('all {} -> no rows', Q.mergeRows({}, {}, {}), []);
eq('arrays not arrays -> no rows', Q.mergeRows({ quests: 'x' }, { results: 5, active: null }, { quests: {}, events: 'y' }), []);
const missingAudit = { missing: true, name: 'quest_audit' };
eq('missing audit -> state missing', Q.normAudit(missingAudit).state, 'missing');
eq('missing audit + others -> rows of the others', Q.mergeRows(missingAudit, lab, log).map((r) => r.id), [1, 2, 10, 202, 303, 404, 505]);
check('missing audit -> no row has audit', Q.mergeRows(missingAudit, lab, log).every((r) => r.audit === null));
eq('error answer -> state error', Q.normLab({ ok: false, error: 'boom' }).state, 'error');
eq('normalize twice = once (log)', JSON.stringify(Q.normLog(Q.normLog(log))), JSON.stringify(Q.normLog(log)));
eq('normalize twice = once (lab)', JSON.stringify(Q.normLab(Q.normLab(lab))), JSON.stringify(Q.normLab(lab)));
eq('normalize twice = once (audit missing)', Q.normAudit(Q.normAudit(missingAudit)).state, 'missing');
eq('lab without run -> run null', Q.normLab({ queue: 0 }).run, null);
eq('lab queue 0 is kept (zero is a value)', Q.normLab({ queue: 0 }).queue, 0);
eq('runPairs(null)', Q.runPairs(null), []);
eq('runPairs(undefined)', Q.runPairs(undefined), []);
eq('runPairs(object)', Q.runPairs(lab.run), [['started', '1765590000000'], ['batch', '10'], ['mode', '{"kind":"all"}']]);
eq('log memoryOnly read', Q.normLog({ memoryOnly: true }).memoryOnly, true);
eq('log memoryOnly missing -> false', Q.normLog({}).memoryOnly, false);
eq('failText without lastFail', Q.failText(null, NOW), '—');
eq('failText', Q.failText(r202.lastFail, NOW), 'Orard, шаг 2, NO_PATH — no way · 5 мин назад');
eq('failText with no fields', Q.failText({}, NOW), '?');
eq('liveText null', Q.liveText(null), '—');
eq('counters of no rows', Q.counters([]).total, 0);
eq('codePairs', Q.codePairs(lab.summary.byCode), [['NO_PATH', 3], ['TIMEOUT', 1]]);
eq('codePairs(missing)', Q.codePairs(undefined), []);

// ------------------------------------------------------------ filters

const ids = (list) => list.map((r) => r.id);
eq('mismatch: audit OK + lab FAIL, audit FAIL + lab PASS', ids(Q.filterRows(rows, { mismatchOnly: true })), [303, 505]);
check('mismatch: running only is not a mismatch', !Q.mismatch(r404));
check('mismatch: audit only is not a mismatch', !Q.mismatch(r101));
check('mismatch: audit OK + lab PASS is not', !Q.mismatch(Q.mergeRows({ quests: [{ id: 9, verdict: 'OK' }] }, { results: [{ quest: 9, verdict: 'PASS' }] }, null)[0]));
eq('text: id exactly', ids(Q.filterRows(rows, { text: '303' })), [303]);
eq('text: № before the id', ids(Q.filterRows(rows, { text: '№ 303' })), [303]);
eq('text: a part of an id is not an id match', ids(Q.filterRows(rows, { text: '30' })), []);
eq('text: name, any case', ids(Q.filterRows(rows, { text: 'only in' })), [101, 202]);
eq('fails only', ids(Q.filterRows(rows, { failsOnly: true })), [202]);
eq('audit verdict FAIL', ids(Q.filterRows(rows, { audit: 'FAIL' })), [505]);
eq('audit none', ids(Q.filterRows(rows, { audit: 'NONE' })), [1, 2, 10, 202, 404]);
eq('lab running', ids(Q.filterRows(rows, { lab: 'RUN' })), [404]);
eq('lab none', ids(Q.filterRows(rows, { lab: 'NONE' })), [1, 2, 10, 101, 202]);
eq('lab PASS', ids(Q.filterRows(rows, { lab: 'PASS' })), [505]);
eq('code from lab', ids(Q.filterRows(rows, { code: 'TIMEOUT' })), [303]);
eq('code from last failure', ids(Q.filterRows(rows, { code: 'NO_PATH' })), [202]);
eq('code from audit finding', ids(Q.filterRows(rows, { code: 'NO_ITEM' })), [505]);
eq('filters combine', ids(Q.filterRows(rows, { audit: 'OK', lab: 'FAIL' })), [303]);
eq('no filter object', Q.filterRows(rows, undefined).length, rows.length);
eq('code options', Q.codeOptions(rows), ['NO_ITEM', 'NO_NPC', 'NO_PATH', 'NO_SPAWN', 'TIMEOUT']);

const c = Q.counters(rows);
eq('counters total', c.total, 8);
eq('counters audit', [c.audit.OK, c.audit.WARN, c.audit.FAIL, c.audit.SKIP, c.audit.none], [2, 0, 1, 0, 5]);
eq('counters lab', [c.lab.PASS, c.lab.FAIL, c.lab.SKIP, c.lab.running, c.lab.none], [1, 1, 0, 1, 5]);
eq('counters live (taken 0 is not "taken")', [c.live.taken, c.live.fails], [4, 1]);
eq('counters mismatch', c.mismatch, 2);

// ------------------------------------------------------------ sorting

eq('sort id asc (numbers, not strings)', ids(Q.sortRows(rows, 'id', 'asc')), [1, 2, 10, 101, 202, 303, 404, 505]);
eq('sort id desc', ids(Q.sortRows(rows, 'id', 'desc')), [505, 404, 303, 202, 101, 10, 2, 1]);
const named = Q.sortRows(rows.filter((r) => [1, 2, 10].indexOf(r.id) >= 0), 'name', 'asc');
eq('sort name asc: case-blind, empty name last', ids(named), [2, 10, 1]);
eq('sort name desc: empty name still last', ids(Q.sortRows(rows.filter((r) => [1, 2, 10].indexOf(r.id) >= 0), 'name', 'desc')), [10, 2, 1]);
eq('sort live share asc: no share last', ids(Q.sortRows(rows, 'live', 'asc')), [2, 202, 1, 303, 10, 101, 404, 505]);
eq('sort live share desc: no share last', ids(Q.sortRows(rows, 'live', 'desc')), [1, 303, 202, 2, 10, 101, 404, 505]);
eq('sort audit asc: OK < FAIL, ties by findings, none last', ids(Q.sortRows(rows, 'audit', 'asc')), [101, 303, 505, 1, 2, 10, 202, 404]);
eq('sort lab asc: PASS < FAIL < running', ids(Q.sortRows(rows, 'lab', 'asc')), [505, 303, 404, 1, 2, 10, 101, 202]);
eq('sort last failure', ids(Q.sortRows(rows, 'fail', 'desc')).slice(0, 1), [202]);
const before = ids(rows);
Q.sortRows(rows, 'id', 'desc');
eq('sortRows does not change its input', ids(rows), before);

// ------------------------------------------------------------ formats

eq('doneShare(0, 0)', Q.doneShare(0, 0), null);
eq('doneShare(missing)', Q.doneShare(undefined, 3), null);
eq('doneShare(4, 1)', Q.doneShare(4, 1), 0.25);
eq('doneShare("2", "1") from strings', Q.doneShare('2', '1'), 0.5);
eq('fmtShare(null)', Q.fmtShare(null), '—');
eq('fmtShare(0)', Q.fmtShare(0), '0 %');
eq('fmtShare(0.666)', Q.fmtShare(0.666), '67 %');
eq('fmtAgo 30 s', Q.fmtAgo(NOW - 30000, NOW), 'только что');
eq('fmtAgo in the future', Q.fmtAgo(NOW + 30000, NOW), 'только что');
eq('fmtAgo 5 min', Q.fmtAgo(NOW - 5 * 60000, NOW), '5 мин назад');
eq('fmtAgo 59 min', Q.fmtAgo(NOW - 59 * 60000 - 59000, NOW), '59 мин назад');
eq('fmtAgo 3 h', Q.fmtAgo(NOW - 3 * 3600000, NOW), '3 ч назад');
check('fmtAgo 3 days -> a date', /^\d{2}\.\d{2}\.\d{4} \d{2}:\d{2}$/.test(Q.fmtAgo(NOW - 3 * 86400000, NOW)));
eq('fmtAgo missing', Q.fmtAgo(undefined, NOW), '—');
eq('fmtAgo 0', Q.fmtAgo(0, NOW), '—');
eq('fmtAgo garbage', Q.fmtAgo('abc', NOW), '—');
eq('fmtMinutes', Q.fmtMinutes(12.6), '13 мин');
eq('fmtMinutes(0) is a value', Q.fmtMinutes(0), '0 мин');
eq('fmtMinutes(missing)', Q.fmtMinutes(undefined), '');

eq('mapHref', Q.mapHref(1, 2, 3), 'index.html?goto=1,2,3');
eq('mapHref negative and rounded', Q.mapHref(-80123.6, 150000.2, -3500.5), 'index.html?goto=-80124,150000,-3500');
eq('mapHref without z', Q.mapHref(1, 2, undefined), null);
eq('mapHref 0, 0', Q.mapHref(0, 0, 0), null);
eq('mapHref of strings', Q.mapHref('10', '20', '30'), 'index.html?goto=10,20,30');
eq('placeHref of an event', Q.placeHref(log.events[0]), 'index.html?goto=10,20,30');
eq('placeHref of an event without a place', Q.placeHref(log.events[1]), null);
eq('placeHref(null)', Q.placeHref(null), null);

eq('labBody id', Q.labBody('35'), { sub: '35', rest: '' });
eq('labBody id with spaces and zeros', Q.labBody(' 0035 '), { sub: '35', rest: '' });
eq('labBody word', Q.labBody(' ALL '), { sub: 'all', rest: '' });
eq('labBody stop', Q.labBody('stop'), { sub: 'stop', rest: '' });
eq('labBody 0', Q.labBody('0'), null);
eq('labBody too long', Q.labBody('123456'), null);
eq('labBody text', Q.labBody('abc'), null);
eq('labBody empty', Q.labBody(''), null);
eq('labBody negative', Q.labBody('-5'), null);
eq('labBody number', Q.labBody(404), { sub: '404', rest: '' });

// ------------------------------------------------------------ the journal

const evs = Q.normLog(log).events;
eq('junk event dropped', evs.length, 3);
eq('filterEvents bot', Q.filterEvents(evs, 'Orard', '').map((e) => e.t), [NOW - 1000, NOW - 3000]);
eq('filterEvents kind', Q.filterEvents(evs, '', 'DONE').map((e) => e.bot), ['Bel']);
eq('filterEvents bot + kind', Q.filterEvents(evs, 'Orard', 'DONE'), []);
eq('filterEvents none', Q.filterEvents(evs, '', '').length, 3);
eq('filterEvents(not an array)', Q.filterEvents(null, 'x', ''), []);
eq('eventBots', Q.eventBots(evs), ['Bel', 'Orard']);
eq('eventName known', Q.eventName('DONE'), 'сдан (DONE)');
eq('eventName unknown', Q.eventName('NEW_KIND'), 'NEW_KIND');
eq('eventName missing', Q.eventName(undefined), '—');

finish();
