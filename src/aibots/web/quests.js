// ADR-0059: the editor page "Quests" - one table over three sources: the offline audit (GET /api/reports/quest_audit),
// the quest lab (GET /api/questlab) and the quest log of the live bots (GET /api/quests). GET only reads; every lab command
// is a POST with the header X-AiMap. Server values go into the page as text only (textContent / new nodes), never as markup.
// The pure functions (QuestsPage) load in the browser and under Node (tools\map_page_test\quests_check.js); the code that
// touches document / window runs only in a browser.
'use strict';

const QuestsPage = (function () {
	const AUDIT_VERDICTS = ['OK', 'WARN', 'FAIL', 'SKIP'];
	const LAB_VERDICTS = ['PASS', 'FAIL', 'SKIP'];
	const EVENT_KINDS = ['TAKEN', 'COND', 'DONE', 'DROPPED', 'PROBLEM', 'REFUSED', 'TIMEOUT'];
	const EVENT_NAMES = { TAKEN: 'взят', COND: 'шаг', DONE: 'сдан', DROPPED: 'брошен', PROBLEM: 'проблема', REFUSED: 'отказ NPC', TIMEOUT: 'таймаут' };
	/** The words of the lab command besides a quest id (AiMapApi.LAB_WORDS). */
	const LAB_WORDS = ['all', 'status', 'stop', 'end', 'clear', 'report'];
	/** The longest quest id of the lab command, digits (AiMapApi.LAB_ID_DIGITS). */
	const LAB_ID_DIGITS = 5;
	const AUDIT_RANK = { OK: 0, WARN: 1, FAIL: 2, SKIP: 3 };
	const LAB_RANK = { PASS: 0, SKIP: 1, FAIL: 2 };
	const MINUTE_MS = 60000;
	const HOUR_MS = 3600000;
	const DAY_MS = 86400000;

	// ------------------------------------------------------------ small helpers

	function isObj(v) {
		return v !== null && typeof v === 'object' && !Array.isArray(v);
	}

	function arr(v) {
		return Array.isArray(v) ? v : [];
	}

	/** A number from a JSON value, or null when there is none (0 is a number; null, '', true are not). */
	function numOr(v) {
		if (typeof v === 'number') return Number.isFinite(v) ? v : null;
		if (typeof v === 'string' && v.trim() !== '') {
			const n = Number(v);
			return Number.isFinite(n) ? n : null;
		}
		return null;
	}

	function str(v) {
		return v === null || v === undefined ? '' : String(v);
	}

	/** A counter: a number of at least 0; a missing or broken value is 0. */
	function count(v) {
		const n = numOr(v);
		return n !== null && n > 0 ? n : 0;
	}

	function pad2(n) {
		return n < 10 ? '0' + n : String(n);
	}

	// ------------------------------------------------------------ the three answers, read defensively

	/** GET /api/quests -> {state, memoryOnly, saved, kept, quests[], events[]}; the same shape again gives the same result. */
	function normLog(j) {
		const out = { state: 'empty', ok: true, error: '', memoryOnly: false, saved: null, kept: null, quests: [], events: [] };
		if (!isObj(j)) return out;
		if (j.ok === false) {
			out.state = 'error';
			out.ok = false;
			out.error = str(j.error);
			return out;
		}
		out.state = 'ok';
		out.memoryOnly = j.memoryOnly === true;
		out.saved = numOr(j.saved);
		out.kept = numOr(j.kept);
		out.quests = arr(j.quests).filter((q) => isObj(q) && numOr(q.id) !== null);
		out.events = arr(j.events).filter(isObj);
		return out;
	}

	/** GET /api/questlab -> {state, run, queue, active[], results[], summary}. */
	function normLab(j) {
		const out = { state: 'empty', ok: true, error: '', run: null, queue: null, active: [], results: [], summary: {} };
		if (!isObj(j)) return out;
		if (j.ok === false) {
			out.state = 'error';
			out.ok = false;
			out.error = str(j.error);
			return out;
		}
		out.state = 'ok';
		out.run = isObj(j.run) ? j.run : null;
		out.queue = numOr(j.queue);
		out.active = arr(j.active).filter((a) => isObj(a) && numOr(a.quest) !== null);
		out.results = arr(j.results).filter((r) => isObj(r) && numOr(r.quest) !== null);
		out.summary = isObj(j.summary) ? j.summary : {};
		return out;
	}

	/** GET /api/reports/quest_audit -> {state: ok|missing|error|empty, made, source, summary, quests[]}. */
	function normAudit(j) {
		const out = { state: 'empty', ok: true, error: '', missing: false, made: '', source: {}, summary: {}, quests: [] };
		if (!isObj(j)) return out;
		if (j.missing === true) {
			out.state = 'missing';
			out.missing = true;
			return out;
		}
		if (j.ok === false) {
			out.state = 'error';
			out.ok = false;
			out.error = str(j.error);
			return out;
		}
		out.state = 'ok';
		out.made = str(j.made);
		out.source = isObj(j.source) ? j.source : {};
		out.summary = isObj(j.summary) ? j.summary : {};
		out.quests = arr(j.quests).filter((q) => isObj(q) && numOr(q.id) !== null);
		return out;
	}

	// ------------------------------------------------------------ the rows of the table

	/** The share of handed-in quests among the taken ones, or null when none was taken. */
	function doneShare(taken, done) {
		const t = count(taken);
		return t > 0 ? count(done) / t : null;
	}

	/** The lab result that came later: a bigger "t" wins, an equal or missing time - the later one in the list. */
	function newer(candidate, old) {
		const a = numOr(candidate.t);
		const b = numOr(old.t);
		return (a === null ? -Infinity : a) >= (b === null ? -Infinity : b);
	}

	/**
	 * One row per quest id over the three sources:
	 * {id, name, audit: {verdict, inPlan, reach, min, max, findings[], errors, warns} | null,
	 *  lab: {verdict, code, cond, step, minutes, bot, t, raw} | null, running: {bot, cond, minutes, x, y, z, name} | null,
	 *  live: {taken, done, dropped, refused, share} | null, lastFail: {...} | null}; sorted by id.
	 */
	function mergeRows(auditJ, labJ, logJ) {
		const audit = normAudit(auditJ);
		const lab = normLab(labJ);
		const log = normLog(logJ);
		const rows = new Map();
		const row = (id) => {
			let r = rows.get(id);
			if (!r) {
				r = { id: id, name: '', audit: null, lab: null, running: null, live: null, lastFail: null };
				rows.set(id, r);
			}
			return r;
		};
		for (const q of audit.quests) {
			const r = row(numOr(q.id));
			const findings = arr(q.findings).filter(isObj);
			r.audit = {
				verdict: str(q.verdict).toUpperCase(),
				inPlan: q.inPlan === true,
				reach: str(q.reach),
				min: numOr(q.min),
				max: numOr(q.max),
				findings: findings,
				errors: findings.filter((f) => str(f.sev) === 'error').length,
				warns: findings.filter((f) => str(f.sev) === 'warn').length
			};
			if (!r.name) r.name = str(q.name);
		}
		for (const q of log.quests) {
			const r = row(numOr(q.id));
			r.live = {
				taken: count(q.taken),
				done: count(q.done),
				dropped: count(q.dropped),
				refused: count(q.refused),
				share: doneShare(q.taken, q.done)
			};
			r.lastFail = isObj(q.lastFail) ? q.lastFail : null;
			if (!r.name) r.name = str(q.name);
		}
		for (const res of lab.results) {
			const r = row(numOr(res.quest));
			if (!r.lab || newer(res, r.lab.raw)) {
				r.lab = {
					verdict: str(res.verdict).toUpperCase(),
					code: str(res.code),
					cond: numOr(res.cond),
					step: numOr(res.step),
					minutes: numOr(res.minutes),
					bot: str(res.bot),
					t: numOr(res.t),
					raw: res
				};
			}
			if (!r.name) r.name = str(res.name);
		}
		for (const a of lab.active) {
			const r = row(numOr(a.quest));
			r.running = { bot: str(a.bot), cond: numOr(a.cond), minutes: numOr(a.minutes), x: numOr(a.x), y: numOr(a.y), z: numOr(a.z), name: str(a.name) };
			if (!r.name) r.name = str(a.name);
		}
		return Array.from(rows.values()).sort((a, b) => a.id - b.id);
	}

	// ------------------------------------------------------------ sorting

	/** The value of a column for sorting, or null (a row without it goes last in both directions). */
	function sortValue(row, key) {
		switch (key) {
			case 'id':
				return row.id;
			case 'name':
				return row.name ? row.name : null;
			case 'audit':
				if (!row.audit) return null;
				return (Object.prototype.hasOwnProperty.call(AUDIT_RANK, row.audit.verdict) ? AUDIT_RANK[row.audit.verdict] : 4) * 10000 + row.audit.findings.length;
			case 'lab':
				if (row.running) return 4;
				if (!row.lab) return null;
				return Object.prototype.hasOwnProperty.call(LAB_RANK, row.lab.verdict) ? LAB_RANK[row.lab.verdict] : 3;
			case 'live':
				return row.live && row.live.share !== null ? row.live.share : null;
			case 'fail':
				return row.lastFail ? numOr(row.lastFail.t) : null;
			default:
				return null;
		}
	}

	/** A sorted copy: numbers as numbers, strings by the Russian alphabet (case-blind), missing values last, ties by id. */
	function sortRows(rows, key, dir) {
		const sign = dir === 'desc' ? -1 : 1;
		return arr(rows).slice().sort((a, b) => {
			const va = sortValue(a, key);
			const vb = sortValue(b, key);
			if (va === null && vb === null) return a.id - b.id;
			if (va === null) return 1;
			if (vb === null) return -1;
			let c;
			if (typeof va === 'string' || typeof vb === 'string') c = String(va).localeCompare(String(vb), 'ru', { sensitivity: 'base', numeric: true });
			else c = va - vb;
			return c !== 0 ? c * sign : a.id - b.id;
		});
	}

	// ------------------------------------------------------------ filters

	/** Audit OK while the lab says FAIL, or audit FAIL while the lab says PASS (a running quest is not counted). */
	function mismatch(row) {
		if (!row.audit || !row.lab) return false;
		const a = row.audit.verdict;
		const l = row.lab.verdict;
		return (a === 'OK' && l === 'FAIL') || (a === 'FAIL' && l === 'PASS');
	}

	/** The row has a failure of a live bot: a last failure or an NPC refusal. */
	function hasFails(row) {
		return row.lastFail !== null || (row.live !== null && row.live.refused > 0);
	}

	/** Every reason / finding code of a row: the lab code, the code of the last failure, the codes of the audit findings. */
	function rowCodes(row) {
		const codes = new Set();
		if (row.lab && row.lab.code) codes.add(row.lab.code);
		if (row.lastFail && str(row.lastFail.code)) codes.add(str(row.lastFail.code));
		if (row.audit) for (const f of row.audit.findings) if (str(f.code)) codes.add(str(f.code));
		return codes;
	}

	/** The sorted codes of all rows (the options of the code filter). */
	function codeOptions(rows) {
		const all = new Set();
		for (const r of arr(rows)) for (const c of rowCodes(r)) all.add(c);
		return Array.from(all).sort();
	}

	/**
	 * f: {text, audit: ''|OK|WARN|FAIL|SKIP|NONE, lab: ''|PASS|FAIL|SKIP|RUN|NONE, code, failsOnly, mismatchOnly}.
	 * The text: digits (a leading "№" / "#" is dropped) match the quest id exactly or a part of the name; other text - a part of the name.
	 */
	function filterRows(rows, f) {
		const flt = isObj(f) ? f : {};
		const raw = str(flt.text).trim().replace(/^[№#]\s*/, '');
		const low = raw.toLowerCase();
		const digits = /^\d+$/.test(raw) ? Number(raw) : null;
		const auditF = str(flt.audit);
		const labF = str(flt.lab);
		const codeF = str(flt.code);
		return arr(rows).filter((r) => {
			if (low) {
				const byId = digits !== null && r.id === digits;
				const byName = r.name.toLowerCase().indexOf(low) >= 0;
				if (!byId && !byName) return false;
			}
			if (auditF) {
				if (auditF === 'NONE') {
					if (r.audit) return false;
				} else if (!r.audit || r.audit.verdict !== auditF) {
					return false;
				}
			}
			if (labF) {
				if (labF === 'RUN') {
					if (!r.running) return false;
				} else if (labF === 'NONE') {
					if (r.lab || r.running) return false;
				} else if (!r.lab || r.lab.verdict !== labF) {
					return false;
				}
			}
			if (codeF && !rowCodes(r).has(codeF)) return false;
			if (flt.failsOnly === true && !hasFails(r)) return false;
			if (flt.mismatchOnly === true && !mismatch(r)) return false;
			return true;
		});
	}

	/** The counters above the table. */
	function counters(rows) {
		const c = {
			total: 0,
			audit: { OK: 0, WARN: 0, FAIL: 0, SKIP: 0, other: 0, none: 0 },
			lab: { PASS: 0, FAIL: 0, SKIP: 0, other: 0, running: 0, none: 0 },
			live: { taken: 0, fails: 0 },
			mismatch: 0
		};
		for (const r of arr(rows)) {
			c.total++;
			if (!r.audit) c.audit.none++;
			else if (AUDIT_VERDICTS.indexOf(r.audit.verdict) >= 0) c.audit[r.audit.verdict]++;
			else c.audit.other++;
			if (r.running) c.lab.running++;
			if (!r.lab && !r.running) c.lab.none++;
			else if (r.lab && LAB_VERDICTS.indexOf(r.lab.verdict) >= 0) c.lab[r.lab.verdict]++;
			else if (r.lab) c.lab.other++;
			if (r.live && r.live.taken > 0) c.live.taken++;
			if (hasFails(r)) c.live.fails++;
			if (mismatch(r)) c.mismatch++;
		}
		return c;
	}

	// ------------------------------------------------------------ the journal

	/** The events of one bot and / or one kind ('' - any); the order is kept (new first, as the server sends). */
	function filterEvents(events, bot, kind) {
		const b = str(bot);
		const k = str(kind);
		return arr(events).filter((e) => isObj(e) && (!b || str(e.bot) === b) && (!k || str(e.ev) === k));
	}

	/** The sorted names of the bots in the events. */
	function eventBots(events) {
		const all = new Set();
		for (const e of arr(events)) if (isObj(e) && str(e.bot)) all.add(str(e.bot));
		return Array.from(all).sort((a, b) => a.localeCompare(b, 'ru', { sensitivity: 'base' }));
	}

	// ------------------------------------------------------------ formats

	function fmtShare(share) {
		return share === null || share === undefined || !Number.isFinite(share) ? '—' : Math.round(share * 100) + ' %';
	}

	/** dd.mm.yyyy hh:mm in local time. */
	function fmtDate(ms) {
		const d = new Date(ms);
		return pad2(d.getDate()) + '.' + pad2(d.getMonth() + 1) + '.' + d.getFullYear() + ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes());
	}

	/** "только что" / "N мин назад" / "N ч назад" within a day, older - the date; no time - "—". */
	function fmtAgo(t, now) {
		const ms = numOr(t);
		if (ms === null || ms <= 0) return '—';
		const d = (numOr(now) === null ? Date.now() : numOr(now)) - ms;
		if (d < MINUTE_MS) return 'только что';
		if (d < HOUR_MS) return Math.floor(d / MINUTE_MS) + ' мин назад';
		if (d < DAY_MS) return Math.floor(d / HOUR_MS) + ' ч назад';
		return fmtDate(ms);
	}

	function fmtMinutes(m) {
		const n = numOr(m);
		return n === null ? '' : Math.round(n) + ' мин';
	}

	/** The link of a place on the main map page, or null without a full place (a missing coordinate, or 0, 0). */
	function mapHref(x, y, z) {
		const a = numOr(x);
		const b = numOr(y);
		const c = numOr(z);
		if (a === null || b === null || c === null) return null;
		if (a === 0 && b === 0) return null;
		return 'index.html?goto=' + Math.round(a) + ',' + Math.round(b) + ',' + Math.round(c);
	}

	function placeHref(o) {
		return isObj(o) ? mapHref(o.x, o.y, o.z) : null;
	}

	function auditText(row) {
		if (!row.audit) return '—';
		const n = row.audit.findings.length;
		return (row.audit.verdict || '?') + (n ? ' · ' + n + ' нах.' : '');
	}

	/** The step of a lab record: its "step", else its "cond". */
	function labStep(lab) {
		return lab.step !== null ? lab.step : lab.cond;
	}

	function labText(row) {
		if (row.running) {
			const parts = ['идёт'];
			if (row.running.cond !== null) parts.push('шаг ' + row.running.cond);
			if (row.running.minutes !== null) parts.push(fmtMinutes(row.running.minutes));
			return parts.join(', ');
		}
		if (!row.lab) return '—';
		const parts = [row.lab.verdict || '?'];
		if (row.lab.code) parts.push(row.lab.code);
		if (labStep(row.lab) !== null) parts.push('шаг ' + labStep(row.lab));
		if (row.lab.minutes !== null) parts.push(fmtMinutes(row.lab.minutes));
		return parts.join(' · ');
	}

	function liveText(live) {
		if (!live) return '—';
		return 'взят ' + live.taken + ' · сдан ' + live.done + ' · брошен ' + live.dropped + ' · отказ NPC ' + live.refused + ' · ' + fmtShare(live.share);
	}

	function failText(lf, now) {
		if (!isObj(lf)) return '—';
		const parts = [];
		if (str(lf.bot)) parts.push(str(lf.bot));
		if (numOr(lf.cond) !== null) parts.push('шаг ' + numOr(lf.cond));
		if (str(lf.code)) parts.push(str(lf.code));
		let s = parts.join(', ');
		if (str(lf.why)) s += (s ? ' — ' : '') + str(lf.why);
		const when = fmtAgo(lf.t, now);
		return (s || '?') + (when !== '—' ? ' · ' + when : '');
	}

	function eventName(ev) {
		const k = str(ev);
		return Object.prototype.hasOwnProperty.call(EVENT_NAMES, k) ? EVENT_NAMES[k] + ' (' + k + ')' : k || '—';
	}

	/** The "run" of the lab as [key, value] pairs, as the server has it; no object - none. */
	function runPairs(run) {
		if (!isObj(run)) return [];
		return Object.keys(run).map((k) => {
			const v = run[k];
			return [k, v !== null && typeof v === 'object' ? JSON.stringify(v) : str(v)];
		});
	}

	/** The summary byCode of the lab as [code, count], most first. */
	function codePairs(byCode) {
		if (!isObj(byCode)) return [];
		return Object.keys(byCode).map((k) => [k, count(byCode[k])]).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]));
	}

	/** The body of POST /api/questlab/command, or null when the server would refuse it (AiMapApi.labSubOk). */
	function labBody(sub) {
		const s = str(sub).trim().toLowerCase();
		if (LAB_WORDS.indexOf(s) >= 0) return { sub: s, rest: '' };
		const re = new RegExp('^\\d{1,' + LAB_ID_DIGITS + '}$');
		if (!re.test(s) || Number(s) <= 0) return null;
		return { sub: String(Number(s)), rest: '' };
	}

	return {
		AUDIT_VERDICTS: AUDIT_VERDICTS,
		LAB_VERDICTS: LAB_VERDICTS,
		EVENT_KINDS: EVENT_KINDS,
		numOr: numOr,
		normLog: normLog,
		normLab: normLab,
		normAudit: normAudit,
		doneShare: doneShare,
		mergeRows: mergeRows,
		sortValue: sortValue,
		sortRows: sortRows,
		mismatch: mismatch,
		hasFails: hasFails,
		codeOptions: codeOptions,
		filterRows: filterRows,
		counters: counters,
		filterEvents: filterEvents,
		eventBots: eventBots,
		fmtShare: fmtShare,
		fmtDate: fmtDate,
		fmtAgo: fmtAgo,
		fmtMinutes: fmtMinutes,
		mapHref: mapHref,
		placeHref: placeHref,
		auditText: auditText,
		labStep: labStep,
		labText: labText,
		liveText: liveText,
		failText: failText,
		eventName: eventName,
		runPairs: runPairs,
		codePairs: codePairs,
		labBody: labBody
	};
})();

// ------------------------------------------------------------ the page (browser only)

if (typeof window !== 'undefined' && typeof document !== 'undefined') {
	(function (Q) {
		const REFRESH_MS = 10000;
		const LOG_LIMIT = 500;
		const CARD_LIMIT = 200;
		const AUDIT_HINT = 'powershell -NoProfile -ExecutionPolicy Bypass -File tools\\quest_audit_test\\run.ps1 -Publish';
		const RUN_ALL_CONFIRM = 'Прогнать в лаборатории все квесты?\n\nПолный прогон — до ~16 часов, пачками по 10 ботов. Лучше запускать, когда обычных ботов в мире нет.';
		const END_CONFIRM = 'Убрать всех ботов лаборатории (команда end)?';
		const CLEAR_CONFIRM = 'Стереть все результаты лаборатории (команда clear)?';

		const $ = (id) => document.getElementById(id);
		const state = {
			audit: null,
			lab: null,
			log: null,
			rows: [],
			sort: { key: 'id', dir: 'asc' },
			sel: null,
			cardLog: null,
			err: { audit: '', lab: '', log: '' },
			timer: 0
		};
		let lastTable = '';
		let lastCard = '';
		let lastLab = '';
		let lastLog = '';

		// ------------------------------------------------------------ helpers

		function text(el, value) {
			const s = value === null || value === undefined ? '' : String(value);
			if (el && el.textContent !== s) el.textContent = s;
		}

		function make(tag, cls, value) {
			const el = document.createElement(tag);
			if (cls) el.className = cls;
			if (value !== undefined && value !== null) el.textContent = String(value);
			return el;
		}

		function cell(tag, cls, value) {
			const s = value === null || value === undefined || value === '' ? '—' : value;
			return make(tag, cls, s);
		}

		/** The link "на карте", or a dash without a place. */
		function placeNode(o) {
			const href = Q.placeHref(o);
			if (!href) return make('span', 'muted', '—');
			const a = make('a', 'place', 'на карте');
			a.href = href;
			a.title = href.substring(href.indexOf('=') + 1);
			return a;
		}

		function badge(verdict, extraCls) {
			const v = verdict || '?';
			return make('span', 'b b-' + (extraCls || v.toLowerCase()), v);
		}

		function questButton(id, label) {
			const b = make('button', 'linkbtn', label);
			b.type = 'button';
			b.addEventListener('click', () => select(id));
			return b;
		}

		function errText(e) {
			return e && e.message ? e.message : String(e);
		}

		async function getJson(path) {
			const r = await fetch(path, { cache: 'no-store' });
			let j = null;
			try {
				j = await r.json();
			} catch (e) {
				j = null;
			}
			if (!r.ok) throw new Error((j && j.error) || ('сервер ответил ' + r.status));
			if (!j) throw new Error('сервер ответил не JSON');
			if (j.ok === false) throw new Error(j.error || 'сервер вернул ошибку');
			return j;
		}

		async function post(path, body) {
			const r = await fetch(path, {
				method: 'POST',
				headers: { 'X-AiMap': '1', 'Content-Type': 'application/json' },
				body: JSON.stringify(body || {}),
				cache: 'no-store'
			});
			let j = null;
			try {
				j = await r.json();
			} catch (e) {
				j = null;
			}
			if (!r.ok) throw new Error((j && j.error) || ('сервер ответил ' + r.status));
			if (!j) throw new Error('сервер ответил не JSON');
			if (j.ok === false) throw new Error(j.error || 'команда не принята');
			return j;
		}

		function setOptions(sel, values, labelOf, anyLabel) {
			const keep = sel.value;
			const list = values.slice();
			if (keep && list.indexOf(keep) < 0) list.push(keep);
			const shape = JSON.stringify(list);
			if (sel.dataset.shape === shape) return;
			sel.dataset.shape = shape;
			const opts = [];
			const any = make('option', '', anyLabel);
			any.value = '';
			opts.push(any);
			for (const v of list) {
				const o = make('option', '', labelOf ? labelOf(v) : v);
				o.value = v;
				opts.push(o);
			}
			sel.replaceChildren(...opts);
			sel.value = keep;
		}

		// ------------------------------------------------------------ the summary table

		function readFilters() {
			return {
				text: $('fText').value,
				audit: $('fAudit').value,
				lab: $('fLab').value,
				code: $('fCode').value,
				failsOnly: $('fFails').checked,
				mismatchOnly: $('fMismatch').checked
			};
		}

		function renderNotes() {
			const log = Q.normLog(state.log);
			text($('memLine'), log.memoryOnly ? 'Журнал не пишется на диск (файл новее или не читается) — после перезапуска сервера его не будет.' : '');

			const audit = Q.normAudit(state.audit);
			const line = $('auditLine');
			const hint = $('auditHint');
			if (audit.state === 'missing') {
				text(line, 'Отчёта аудита нет. Его даёт проверка без игры (читает только файлы, сервер можно не останавливать):');
				text(hint, AUDIT_HINT);
				hint.hidden = false;
			} else if (audit.state === 'ok') {
				const src = audit.source;
				const reach = src.reach === 'NOT_EVALUATED'
					? 'достижимость не оценена (NOT_EVALUATED: нет отчёта reach)'
					: 'достижимость: ' + (src.reach === undefined || src.reach === null || src.reach === '' ? '—' : String(src.reach));
				text(line, 'Аудит от ' + (audit.made || '—') + ' · квестов в плане ' + (src.plan_quests === undefined ? '—' : src.plan_quests)
					+ ', в датапаке ' + (src.datapack_quests === undefined ? '—' : src.datapack_quests) + ' · ' + reach);
				hint.hidden = true;
			} else {
				text(line, state.audit === null && !state.err.audit ? 'Аудит загружается…' : '');
				hint.hidden = true;
			}
			const errs = [];
			if (state.err.audit) errs.push('Аудит: ' + state.err.audit);
			if (state.err.log) errs.push('Журнал: ' + state.err.log);
			if (state.err.lab) errs.push('Лаборатория: ' + state.err.lab);
			text($('sumErr'), errs.join('\n'));
		}

		function renderCounters(shownCount) {
			const c = Q.counters(state.rows);
			const box = $('counters');
			const chip = (label, parts) => {
				const el = make('span', 'chip');
				el.appendChild(make('b', '', label));
				el.appendChild(document.createTextNode(' ' + parts));
				return el;
			};
			const a = c.audit;
			const l = c.lab;
			const items = [
				chip('Всего', String(c.total)),
				chip('Аудит:', 'OK ' + a.OK + ' · WARN ' + a.WARN + ' · FAIL ' + a.FAIL + ' · SKIP ' + a.SKIP + (a.other ? ' · другое ' + a.other : '') + ' · нет ' + a.none),
				chip('Лаборатория:', 'PASS ' + l.PASS + ' · FAIL ' + l.FAIL + ' · SKIP ' + l.SKIP + (l.other ? ' · другое ' + l.other : '') + ' · идёт ' + l.running + ' · не гонялся ' + l.none),
				chip('Живые боты:', 'брали ' + c.live.taken + ' · с отказами ' + c.live.fails),
				chip('Расхождения:', String(c.mismatch))
			];
			const shape = JSON.stringify(c);
			if (box.dataset.shape !== shape) {
				box.dataset.shape = shape;
				box.replaceChildren(...items);
			}
			text($('shown'), 'показано ' + shownCount + ' из ' + c.total);
		}

		function renderHead() {
			for (const b of document.querySelectorAll('#qTable th button[data-sort]')) {
				const on = b.dataset.sort === state.sort.key;
				const th = b.parentElement;
				th.setAttribute('aria-sort', on ? (state.sort.dir === 'asc' ? 'ascending' : 'descending') : 'none');
				text(b.querySelector('.arrow'), on ? (state.sort.dir === 'asc' ? ' ▲' : ' ▼') : '');
			}
		}

		function renderTable() {
			setOptions($('fCode'), Q.codeOptions(state.rows), null, 'любой код');
			const shown = Q.sortRows(Q.filterRows(state.rows, readFilters()), state.sort.key, state.sort.dir);
			renderCounters(shown.length);
			renderHead();
			const now = Date.now();
			const shape = JSON.stringify([shown, state.sel, Math.floor(now / 60000)]);
			if (shape === lastTable) return;
			lastTable = shape;
			const trs = shown.map((r) => {
				const tr = document.createElement('tr');
				tr.className = 'qrow' + (r.id === state.sel ? ' sel' : '');
				tr.tabIndex = 0;
				tr.appendChild(make('td', 'num', r.id));
				tr.appendChild(cell('td', 'qname', r.name));
				const au = make('td', 'nowrap');
				if (r.audit) {
					au.appendChild(badge(r.audit.verdict));
					if (r.audit.findings.length) au.appendChild(make('span', 'muted', ' · ' + r.audit.findings.length + ' нах.'));
					if (!r.audit.inPlan) au.appendChild(make('span', 'muted', ' · вне плана'));
				} else {
					au.appendChild(make('span', 'muted', '—'));
				}
				tr.appendChild(au);
				const lb = make('td', 'nowrap');
				if (r.running) {
					lb.appendChild(badge('идёт', 'run'));
					const rest = Q.labText(r).replace(/^идёт,?\s*/, '');
					if (rest) lb.appendChild(document.createTextNode(' ' + rest));
				} else if (r.lab) {
					lb.appendChild(badge(r.lab.verdict));
					const rest = Q.labText(r).split(' · ').slice(1).join(' · ');
					if (rest) lb.appendChild(document.createTextNode(' ' + rest));
				} else {
					lb.appendChild(make('span', 'muted', '—'));
				}
				tr.appendChild(lb);
				tr.appendChild(make('td', r.live ? 'live' : 'live muted', Q.liveText(r.live)));
				tr.appendChild(make('td', r.lastFail ? 'fail' : 'fail muted', Q.failText(r.lastFail, now)));
				tr.addEventListener('click', () => select(r.id));
				tr.addEventListener('keydown', (ev) => {
					if (ev.key === 'Enter' || ev.key === ' ') {
						ev.preventDefault();
						select(r.id);
					}
				});
				return tr;
			});
			$('qBody').replaceChildren(...trs);
			text($('qEmpty'), shown.length ? '' : (state.rows.length ? 'Под фильтры не попал ни один квест.' : 'Данных пока нет: ни аудита, ни лаборатории, ни журнала.'));
		}

		function sortBy(key) {
			if (state.sort.key === key) state.sort.dir = state.sort.dir === 'asc' ? 'desc' : 'asc';
			else state.sort = { key: key, dir: 'asc' };
			renderTable();
		}

		// ------------------------------------------------------------ the card of one quest

		function select(id) {
			if (state.sel !== id) {
				state.sel = id;
				state.cardLog = null;
				text($('qOut'), '');
				text($('qErr'), '');
			}
			renderTable();
			renderCard();
			loadCardLog();
			const card = $('qCard');
			if (card.scrollIntoView && card.getBoundingClientRect().top > window.innerHeight) card.scrollIntoView({ block: 'start' });
		}

		async function loadCardLog() {
			const id = state.sel;
			if (id === null) return;
			try {
				const j = await getJson('/api/quests?quest=' + encodeURIComponent(id) + '&limit=' + CARD_LIMIT);
				if (state.sel !== id) return;
				const log = Q.normLog(j);
				state.cardLog = { id: id, events: log.events.filter((e) => Q.numOr(e.q) === null || Q.numOr(e.q) === id) };
				renderCard();
			} catch (e) {
				if (state.sel === id) text($('qErr'), 'Журнал квеста: ' + errText(e));
			}
		}

		function kvBox(pairs) {
			const box = make('div', 'kv');
			for (const [k, v] of pairs) {
				box.appendChild(make('span', 'k', k));
				if (v instanceof Node) {
					const holder = make('span', 'v');
					holder.appendChild(v);
					box.appendChild(holder);
				} else {
					box.appendChild(cell('span', 'v', v));
				}
			}
			return box;
		}

		function eventsTable(events, withQuest, now) {
			const table = make('table', 'grid events');
			const head = document.createElement('thead');
			const hr = document.createElement('tr');
			const cols = withQuest ? ['Когда', 'Бот', 'Квест', 'Событие', 'Шаг', 'Код', 'Причина', 'Место'] : ['Когда', 'Бот', 'Событие', 'Шаг', 'Код', 'Причина', 'Место'];
			for (const h of cols) hr.appendChild(make('th', '', h));
			head.appendChild(hr);
			table.appendChild(head);
			const body = document.createElement('tbody');
			for (const e of events) {
				const tr = document.createElement('tr');
				const when = make('td', 'num', Q.fmtAgo(e.t, now));
				if (Q.numOr(e.t) !== null && Q.numOr(e.t) > 0) when.title = Q.fmtDate(Q.numOr(e.t));
				tr.appendChild(when);
				tr.appendChild(cell('td', 'nowrap', e.bot));
				if (withQuest) {
					const qc = make('td', '');
					const qid = Q.numOr(e.q);
					if (qid !== null) qc.appendChild(questButton(qid, qid + (e.name ? ' ' + e.name : '')));
					else qc.appendChild(make('span', 'muted', '—'));
					tr.appendChild(qc);
				}
				tr.appendChild(make('td', 'ev ev-' + String(e.ev || '').toLowerCase(), Q.eventName(e.ev)));
				tr.appendChild(cell('td', 'num', Q.numOr(e.cond) === null ? '' : Q.numOr(e.cond)));
				tr.appendChild(cell('td', 'nowrap', e.code));
				tr.appendChild(cell('td', 'why', e.why));
				const pl = make('td', 'nowrap');
				pl.appendChild(placeNode(e));
				tr.appendChild(pl);
				body.appendChild(tr);
			}
			table.appendChild(body);
			return table;
		}

		function renderCard() {
			const id = state.sel;
			$('qRun').disabled = id === null;
			if (id === null) {
				text($('qTitle'), 'Квест не выбран');
				if (lastCard !== 'none') {
					lastCard = 'none';
					$('cardBody').replaceChildren(make('p', 'note', 'Щёлкните строку таблицы — здесь появятся находки аудита, запись лаборатории и события журнала по квесту.'));
				}
				return;
			}
			const row = state.rows.find((r) => r.id === id) || null;
			text($('qTitle'), '№ ' + id + (row && row.name ? ' — ' + row.name : ''));
			const now = Date.now();
			const shape = JSON.stringify([id, row, state.cardLog, Math.floor(now / 60000), Q.normAudit(state.audit).state]);
			if (shape === lastCard) return;
			lastCard = shape;
			const parts = [];

			// the audit
			parts.push(make('h3', '', 'Аудит без игры'));
			if (row && row.audit) {
				const a = row.audit;
				const lv = a.min !== null || a.max !== null ? (a.min === null ? '?' : a.min) + '–' + (a.max === null ? '?' : a.max) : '';
				parts.push(kvBox([
					['Вердикт', badge(a.verdict)],
					['В плане ботов', a.inPlan ? 'да' : 'нет'],
					['Уровни', lv],
					['Достижимость', a.reach],
					['Находки', a.findings.length + (a.findings.length ? ' (ошибок ' + a.errors + ', предупреждений ' + a.warns + ')' : '')]
				]));
				if (a.findings.length) {
					const table = make('table', 'grid');
					const head = document.createElement('thead');
					const hr = document.createElement('tr');
					for (const h of ['Код', 'Шаг', 'Что', 'Подробность', 'Серьёзность']) hr.appendChild(make('th', '', h));
					head.appendChild(hr);
					table.appendChild(head);
					const body = document.createElement('tbody');
					for (const f of a.findings) {
						const tr = document.createElement('tr');
						tr.appendChild(cell('td', 'nowrap', f.code));
						tr.appendChild(cell('td', 'num', Q.numOr(f.step) === null ? '' : Q.numOr(f.step)));
						tr.appendChild(cell('td', '', f.what));
						tr.appendChild(cell('td', 'why', f.detail));
						tr.appendChild(make('td', 'sev sev-' + String(f.sev || ''), f.sev === 'error' ? 'ошибка' : f.sev === 'warn' ? 'предупреждение' : (f.sev || '—')));
						body.appendChild(tr);
					}
					table.appendChild(body);
					parts.push(table);
				}
			} else {
				const st = Q.normAudit(state.audit).state;
				parts.push(make('p', 'note', st === 'ok' ? 'Квеста нет в отчёте аудита.' : st === 'missing' ? 'Отчёта аудита нет (подсказка — над таблицей).' : 'Аудит не загружен.'));
			}

			// the lab
			parts.push(make('h3', '', 'Лаборатория'));
			if (row && row.running) {
				const rn = row.running;
				parts.push(kvBox([
					['Сейчас', badge('идёт', 'run')],
					['Бот', rn.bot],
					['Шаг', rn.cond === null ? '' : rn.cond],
					['Идёт', Q.fmtMinutes(rn.minutes)],
					['Место', placeNode(rn)]
				]));
			}
			if (row && row.lab) {
				const raw = row.lab.raw;
				const pairs = [['Вердикт', badge(row.lab.verdict)]];
				for (const k of Object.keys(raw)) {
					if (k === 'verdict' || k === 'x' || k === 'y' || k === 'z') continue;
					const v = raw[k];
					if (k === 't' && Q.numOr(v) !== null) pairs.push(['t', Q.fmtAgo(v, now) + ' (' + Q.fmtDate(Q.numOr(v)) + ')']);
					else pairs.push([k, v !== null && typeof v === 'object' ? JSON.stringify(v) : (v === null || v === undefined ? '' : String(v))]);
				}
				pairs.push(['Место', placeNode(raw)]);
				parts.push(kvBox(pairs));
			} else if (!row || !row.running) {
				parts.push(make('p', 'note', 'В лаборатории квест не гонялся.'));
			}

			// the live bots
			parts.push(make('h3', '', 'Живые боты'));
			if (row && row.live) {
				const lf = row.lastFail;
				const pairs = [
					['Взят', row.live.taken],
					['Сдан', row.live.done],
					['Брошен', row.live.dropped],
					['Отказ NPC', row.live.refused],
					['Доля сданных', Q.fmtShare(row.live.share)],
					['Последний отказ', lf ? Q.failText(lf, now) : '']
				];
				if (lf) pairs.push(['Место отказа', placeNode(lf)]);
				parts.push(kvBox(pairs));
			} else {
				parts.push(make('p', 'note', 'Живые боты этот квест не брали (с начала журнала).'));
			}

			// the events of the quest
			parts.push(make('h3', '', 'События журнала'));
			if (!state.cardLog || state.cardLog.id !== id) {
				parts.push(make('p', 'note', 'загружаю…'));
			} else if (!state.cardLog.events.length) {
				parts.push(make('p', 'note', 'Событий по квесту нет.'));
			} else {
				const wrap = make('div', 'scroll');
				wrap.appendChild(eventsTable(state.cardLog.events, false, now));
				parts.push(wrap);
			}
			$('cardBody').replaceChildren(...parts);
		}

		// ------------------------------------------------------------ the lab

		function renderLab() {
			const lab = Q.normLab(state.lab);
			text($('labErr'), state.err.lab);
			const now = Date.now();
			const shape = JSON.stringify([lab, Math.floor(now / 60000)]);
			if (shape === lastLab) return;
			lastLab = shape;

			const s = lab.summary;
			const n = (v) => (Q.numOr(v) === null ? '—' : Q.numOr(v));
			const pairs = [
				['Очередь', lab.queue === null ? '—' : lab.queue],
				['Итог', 'PASS ' + n(s.pass) + ' · FAIL ' + n(s.fail) + ' · SKIP ' + n(s.skip) + ' · осталось ' + n(s.left)]
			];
			const run = Q.runPairs(lab.run);
			$('labRun').replaceChildren(kvBox(pairs.concat(run.map(([k, v]) => ['run.' + k, v]))));
			text($('labRunNote'), lab.state === 'ok' && !lab.run ? 'Прогона нет (сервер не отдал run).' : '');

			const trs = lab.active.map((a) => {
				const tr = document.createElement('tr');
				tr.appendChild(cell('td', 'nowrap', a.bot));
				const qc = make('td', '');
				const qid = Q.numOr(a.quest);
				qc.appendChild(questButton(qid, qid + (a.name ? ' ' + a.name : '')));
				tr.appendChild(qc);
				tr.appendChild(cell('td', 'num', Q.numOr(a.cond) === null ? '' : Q.numOr(a.cond)));
				tr.appendChild(cell('td', 'num', Q.fmtMinutes(a.minutes)));
				const pl = make('td', 'nowrap');
				pl.appendChild(placeNode(a));
				tr.appendChild(pl);
				return tr;
			});
			$('labActive').replaceChildren(...trs);
			text($('labActiveEmpty'), lab.active.length ? '' : 'Сейчас ни один квест не идёт.');

			const codes = Q.codePairs(s.byCode).map(([k, v]) => {
				const tr = document.createElement('tr');
				tr.appendChild(make('td', 'nowrap', k));
				tr.appendChild(make('td', 'num', v));
				return tr;
			});
			$('labCodes').replaceChildren(...codes);
			text($('labCodesEmpty'), codes.length ? '' : 'Кодов пока нет.');
		}

		async function labCommand(sub, confirmText, btn, out, err) {
			text(err, '');
			const body = Q.labBody(sub);
			if (!body) {
				text(err, 'Номер квеста — целое число от 1 до 99999.');
				return;
			}
			if (confirmText && !window.confirm(confirmText)) return;
			if (btn) btn.disabled = true;
			text(out, 'отправляю «' + body.sub + '»…');
			try {
				const j = await post('/api/questlab/command', body);
				const lines = Array.isArray(j.lines) ? j.lines.map((l) => (l === null || l === undefined ? '' : String(l))) : [];
				text(out, lines.length ? lines.join('\n') : '(сервер ничего не ответил)');
				refreshLive();
			} catch (e) {
				text(out, '');
				text(err, errText(e));
			} finally {
				if (btn) btn.disabled = false;
			}
		}

		// ------------------------------------------------------------ the journal

		function renderLog() {
			const log = Q.normLog(state.log);
			text($('logErr'), state.err.log);
			setOptions($('lBot'), Q.eventBots(log.events), null, 'все боты');
			const events = Q.filterEvents(log.events, $('lBot').value, $('lKind').value);
			const now = Date.now();
			const shape = JSON.stringify([events, Math.floor(now / 60000)]);
			const info = [];
			if (log.kept !== null) info.push('в журнале событий: ' + log.kept);
			if (log.saved !== null && log.saved > 0) info.push('записан на диск ' + Q.fmtAgo(log.saved, now));
			info.push('показано ' + events.length + ' из ' + log.events.length + ' последних');
			text($('logInfo'), info.join(' · '));
			if (shape === lastLog) return;
			lastLog = shape;
			if (!events.length) {
				$('logTable').replaceChildren();
				text($('logEmpty'), log.events.length ? 'Под фильтр не попало ни одно событие.' : 'Событий пока нет.');
				return;
			}
			text($('logEmpty'), '');
			$('logTable').replaceChildren(eventsTable(events, true, now));
		}

		// ------------------------------------------------------------ the loop

		function renderAll() {
			state.rows = Q.mergeRows(state.audit, state.lab, state.log);
			renderNotes();
			renderTable();
			renderCard();
			renderLab();
			renderLog();
		}

		function renderSafe() {
			try {
				renderAll();
				return '';
			} catch (e) {
				return 'страница не смогла показать ответ: ' + errText(e);
			}
		}

		function showConn(drawErr) {
			const conn = $('conn');
			if (state.err.log && state.err.lab) {
				conn.className = 'err';
				text(conn, 'нет связи с сервером: ' + state.err.log);
			} else if (drawErr) {
				conn.className = 'err';
				text(conn, drawErr);
			} else {
				conn.className = state.err.log || state.err.lab ? 'warn' : '';
				text(conn, 'обновлено ' + new Date().toLocaleTimeString('ru-RU') + (state.err.log || state.err.lab ? ' (не всё — см. ошибки)' : ''));
			}
		}

		async function refreshLive() {
			clearTimeout(state.timer);
			try {
				const got = await Promise.allSettled([getJson('/api/quests?limit=' + LOG_LIMIT), getJson('/api/questlab')]);
				if (got[0].status === 'fulfilled') {
					state.log = got[0].value;
					state.err.log = '';
				} else {
					state.err.log = errText(got[0].reason);
				}
				if (got[1].status === 'fulfilled') {
					state.lab = got[1].value;
					state.err.lab = '';
				} else {
					state.err.lab = errText(got[1].reason);
				}
				showConn(renderSafe());
				if (state.sel !== null) loadCardLog();
			} finally {
				clearTimeout(state.timer);
				if ($('auto').checked) state.timer = setTimeout(refreshLive, REFRESH_MS);
			}
		}

		async function loadAudit() {
			try {
				state.audit = await getJson('/api/reports/quest_audit');
				state.err.audit = '';
			} catch (e) {
				state.err.audit = errText(e);
			}
			const drawErr = renderSafe();
			if (drawErr) showConn(drawErr);
		}

		function init() {
			for (const b of document.querySelectorAll('#qTable th button[data-sort]')) b.addEventListener('click', () => sortBy(b.dataset.sort));
			for (const id of ['fText', 'fAudit', 'fLab', 'fCode', 'fFails', 'fMismatch']) {
				$(id).addEventListener('input', renderTable);
				$(id).addEventListener('change', renderTable);
			}
			$('fReset').addEventListener('click', () => {
				$('fText').value = '';
				$('fAudit').value = '';
				$('fLab').value = '';
				$('fCode').value = '';
				$('fFails').checked = false;
				$('fMismatch').checked = false;
				renderTable();
			});
			$('reload').addEventListener('click', () => {
				loadAudit();
				refreshLive();
			});
			$('auto').addEventListener('change', () => {
				if ($('auto').checked) refreshLive();
				else clearTimeout(state.timer);
			});
			$('qRun').addEventListener('click', () => {
				if (state.sel !== null) labCommand(String(state.sel), '', $('qRun'), $('qOut'), $('qErr'));
			});
			$('labAll').addEventListener('click', () => labCommand('all', RUN_ALL_CONFIRM, $('labAll'), $('labOut'), $('labCmdErr')));
			$('labStatus').addEventListener('click', () => labCommand('status', '', $('labStatus'), $('labOut'), $('labCmdErr')));
			$('labStop').addEventListener('click', () => labCommand('stop', '', $('labStop'), $('labOut'), $('labCmdErr')));
			$('labEnd').addEventListener('click', () => labCommand('end', END_CONFIRM, $('labEnd'), $('labOut'), $('labCmdErr')));
			$('labClear').addEventListener('click', () => labCommand('clear', CLEAR_CONFIRM, $('labClear'), $('labOut'), $('labCmdErr')));
			const runOne = () => labCommand($('labOne').value, '', $('labOneGo'), $('labOut'), $('labCmdErr'));
			$('labOneGo').addEventListener('click', runOne);
			$('labOne').addEventListener('keydown', (ev) => {
				if (ev.key === 'Enter') runOne();
			});
			$('lBot').addEventListener('change', renderLog);
			$('lKind').addEventListener('change', renderLog);
			renderAll();
			loadAudit();
			refreshLive();
		}

		init();
	})(QuestsPage);
}

if (typeof module !== 'undefined') module.exports = QuestsPage;
