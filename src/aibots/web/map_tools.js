'use strict';
/*
 * ADR-0059 (iteration 2 of plan 12.12e): the new layers and edit tools of the route map editor - graph coverage, broken edges, hot
 * spots, quest failures, walls / node moves / one-way closings drawn from the edit list, the learned-road junk filter and the
 * multi-selection for a mass delete. Loaded before map.js.
 *
 * Two parts. The pure functions on top touch no document / window / L when the file loads - tools\map_page_test\map_tools_check.js
 * runs them under Node (module.exports at the bottom). The page part starts only when map.js calls attach(window.AiMapPage): that
 * one object is how this file reaches the map, its layer groups and the helpers of map.js (no code is copied). map.js calls back
 * the hooks of window.AiMapTools (layerToggled, reloadAll, showTab, mapClick, drawEdit, learned*, nodeButtons), each guarded.
 *
 * Nothing here changes the server on its own: GET only reads; a POST goes out only from a button the owner pressed, a delete of
 * more than one object asks first (the armed button of map.js: the first click arms it, the second acts).
 */
(function (root) {
	// ------------------------------------------------------------------ pure: coverage tiles
	// A world square (tile tx_ty) of 32768 x 32768 starts at ((tx - 20) * 32768, (ty - 18) * 32768) - the formula of map.js / _meta.world.
	const SPAN = 32768;
	const TX0 = 20;
	const TY0 = 18;
	// The coverage report: 64 x 64 cells of 512 per square, byte = row * 64 + column, column from the smallest world X, row from the smallest world Y.
	const CELLS = 64;
	const CELL = 512;
	const TILE_BYTES = CELLS * CELLS;
	const NO_PCT = 255;
	const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

	/** Base64 to bytes without atob / Buffer (the same in the browser and Node); stray characters are skipped, '=' ends it. */
	function decodeBase64(text) {
		const out = [];
		let acc = 0;
		let bits = 0;
		const s = typeof text === 'string' ? text : '';
		for (let i = 0; i < s.length; i++) {
			const ch = s[i];
			if (ch === '=') break;
			const v = B64.indexOf(ch);
			if (v < 0) continue;
			acc = ((acc << 6) | v) & 0xffffff;
			bits += 6;
			if (bits >= 8) {
				bits -= 8;
				out.push((acc >> bits) & 255);
			}
		}
		return out;
	}

	/** A tile of exactly 4096 bytes: a shorter (or broken) one is padded with {@code fill}, a longer one cut. */
	function decodeTile(text, fill) {
		const t = new Uint8Array(TILE_BYTES);
		t.fill(fill === undefined ? 0 : fill);
		const bytes = decodeBase64(text);
		const n = Math.min(bytes.length, TILE_BYTES);
		for (let i = 0; i < n; i++) t[i] = bytes[i];
		return t;
	}

	/** "tx_ty" -> { tx, ty, x, y } (the world corner with the smallest X and Y), or null. */
	function squareOrigin(key) {
		const m = /^(\d{1,3})_(\d{1,3})$/.exec(String(key));
		if (!m) return null;
		const tx = Number(m[1]);
		const ty = Number(m[2]);
		return { tx, ty, x: (tx - TX0) * SPAN, y: (ty - TY0) * SPAN };
	}

	/** The byte index of (column, row) in a tile, -1 outside. */
	function cellIndex(col, row) {
		if (!Number.isInteger(col) || !Number.isInteger(row) || col < 0 || row < 0 || col >= CELLS || row >= CELLS) return -1;
		return row * CELLS + col;
	}

	/** The world corner (smallest X and Y) of byte {@code index} of square {@code key}, or null. */
	function cellOrigin(key, index) {
		const sq = squareOrigin(key);
		if (!sq || !Number.isInteger(index) || index < 0 || index >= TILE_BYTES) return null;
		const col = index % CELLS;
		const row = Math.floor(index / CELLS);
		return { x: sq.x + col * CELL, y: sq.y + row * CELL, col, row };
	}

	/** The square and the byte of a world point. */
	function cellAt(x, y) {
		const tx = Math.floor(x / SPAN) + TX0;
		const ty = Math.floor(y / SPAN) + TY0;
		const sq = squareOrigin(tx + '_' + ty);
		if (!sq) return null;
		const col = Math.floor((x - sq.x) / CELL);
		const row = Math.floor((y - sq.y) / CELL);
		return { key: tx + '_' + ty, index: cellIndex(col, row), col, row };
	}

	// The byte of `cls` is the index here (the report's "codes" list in the same order). a - alpha 0..255 of the cell on the map.
	const COVER_CODES = [
		{ name: 'NO_LAND', ru: 'нет учтённых мест', rgb: null, a: 0 },
		{ name: 'COVERED', ru: 'покрыто', rgb: [134, 239, 172], a: 70 },
		{ name: 'WATER', ru: 'вода', rgb: [59, 130, 246], a: 165 },
		{ name: 'DROPPED', ru: 'узел выброшен при сборке графа', rgb: [168, 85, 247], a: 175 },
		{ name: 'ENTRANCE', ru: 'за NPC-входом', rgb: [20, 184, 166], a: 175 },
		{ name: 'ONEWAY', ru: 'достижимо только в одну сторону', rgb: [234, 179, 8], a: 175 },
		{ name: 'FLOOR', ru: 'другой этаж', rgb: [249, 115, 22], a: 175 },
		{ name: 'ISLAND', ru: 'отрезанный кусок (остров)', rgb: [236, 72, 153], a: 175 },
		{ name: 'NOPATH', ru: 'узел рядом, пути нет', rgb: [239, 68, 68], a: 185 },
		{ name: 'NO_GRID', ru: 'нет узла рядом', rgb: [148, 163, 184], a: 175 },
	];

	/** [r, g, b, a] of a cell code; 0 and unknown codes are transparent. */
	function codeColor(code) {
		const c = COVER_CODES[code];
		if (!c || !c.rgb) return [0, 0, 0, 0];
		return [c.rgb[0], c.rgb[1], c.rgb[2], c.a];
	}

	/** The code of a reason name ("WATER" -> 2), -1 unknown. */
	function codeOf(name) {
		return COVER_CODES.findIndex((c) => c.name === name);
	}

	function codeCss(code) {
		const c = codeColor(code);
		return 'rgba(' + c[0] + ', ' + c[1] + ', ' + c[2] + ', ' + (c[3] / 255).toFixed(2) + ')';
	}

	/** The RGBA pixels (64 x 64, row 0 first) of a `cls` tile - row 0 is the smallest world Y, drawn on top (north up). */
	function tileRgba(cls) {
		const out = new Uint8ClampedArray(TILE_BYTES * 4);
		for (let i = 0; i < TILE_BYTES; i++) {
			const c = codeColor(cls[i]);
			out[i * 4] = c[0];
			out[i * 4 + 1] = c[1];
			out[i * 4 + 2] = c[2];
			out[i * 4 + 3] = c[3];
		}
		return out;
	}

	/** The areas sorted by their covered share ('asc' - the worst first), a copy; an area with no share goes last. */
	function sortAreas(areas, dir) {
		const list = Array.isArray(areas) ? areas.filter((a) => a && typeof a === 'object') : [];
		const key = (a) => (typeof a.pct === 'number' && isFinite(a.pct) ? a.pct : null);
		return list.sort((a, b) => {
			const x = key(a);
			const y = key(b);
			if (x === null && y === null) return 0;
			if (x === null) return 1;
			if (y === null) return -1;
			return dir === 'desc' ? y - x : x - y;
		});
	}

	// ------------------------------------------------------------------ pure: learned roads (junk and the selection)
	const JUNK_RU = { SHORT: 'короткая (меньше 4 точек или 800)', ON_GRAPH: 'повторяет ребро графа', WALL: 'идёт сквозь стену' };

	/** A road the server marked as potential junk ("junk": true, or a reason in "why"). */
	function isJunk(r) {
		return !!r && (r.junk === true || (typeof r.why === 'string' && r.why !== ''));
	}

	/** Shown on the map: everything, or only the potential junk with the filter on. */
	function learnedShown(r, onlyJunk) {
		return !onlyJunk || isJunk(r);
	}

	/** { total, junk, SHORT, ON_GRAPH, WALL, other } of the layer's roads. */
	function junkCounts(routes) {
		const c = { total: 0, junk: 0, SHORT: 0, ON_GRAPH: 0, WALL: 0, other: 0 };
		for (const r of Array.isArray(routes) ? routes : []) {
			c.total++;
			if (!isJunk(r)) continue;
			c.junk++;
			if (r.why === 'SHORT' || r.why === 'ON_GRAPH' || r.why === 'WALL') c[r.why]++;
			else c.other++;
		}
		return c;
	}

	/** Adds a key to the selection or takes it out; @return true when it is selected now. An empty key is never selected. */
	function selToggle(sel, key) {
		if (typeof key !== 'string' || key === '') return false;
		if (sel.has(key)) {
			sel.delete(key);
			return false;
		}
		sel.add(key);
		return true;
	}

	/** Selects every potential junk road shown with the filter; @return how many were added. */
	function selAddJunk(sel, routes, onlyJunk) {
		let added = 0;
		for (const r of Array.isArray(routes) ? routes : []) {
			if (!isJunk(r) || !learnedShown(r, onlyJunk) || typeof r.key !== 'string' || r.key === '' || sel.has(r.key)) continue;
			sel.add(r.key);
			added++;
		}
		return added;
	}

	/** Drops the selected keys the layer no longer has (deleted, or the list reloaded); @return how many were dropped. */
	function selPrune(sel, routes) {
		const have = new Set((Array.isArray(routes) ? routes : []).map((r) => r && r.key));
		let dropped = 0;
		for (const k of [...sel]) {
			if (have.has(k)) continue;
			sel.delete(k);
			dropped++;
		}
		return dropped;
	}

	/** The list cut into pieces of at most n (the server takes 5 000 keys a request). */
	function chunks(list, n) {
		const out = [];
		for (let i = 0; i < list.length; i += n) out.push(list.slice(i, i + n));
		return out;
	}

	/** A learned road's flat [x, y, x, y ...] cut where it jumps more than 2500 (a teleport or an SoE) - as map.js learnedParts. */
	function learnedPieces(pts) {
		const out = [];
		let cur = [];
		const flat = Array.isArray(pts) ? pts : [];
		for (let i = 0; i + 1 < flat.length; i += 2) {
			const p = [flat[i], flat[i + 1]];
			const last = cur[cur.length - 1];
			if (last && Math.hypot(p[0] - last[0], p[1] - last[1]) > 2500) {
				if (cur.length > 1) out.push(cur);
				cur = [];
			}
			cur.push(p);
		}
		if (cur.length > 1) out.push(cur);
		return out;
	}

	// ------------------------------------------------------------------ pure: the rest
	/**
	 * "?goto=x,y[,z]" of the page address (sent by the Quests page) -> [x, y, z|null], or null for no goto or anything else in it.
	 * The world is about +-330 000: a number past a million is a mistake, not a place.
	 */
	function parseGoto(search) {
		const m = /(?:^|[?&])goto=([^&#]*)/.exec(String(search || ''));
		if (!m) return null;
		let v;
		try {
			v = decodeURIComponent(m[1].replace(/\+/g, ' '));
		} catch (e) {
			return null;
		}
		const p = /^\s*(-?\d{1,7})\s*[,;\s]\s*(-?\d{1,7})\s*(?:[,;\s]\s*(-?\d{1,6})\s*)?$/.exec(v);
		if (!p) return null;
		const x = Number(p[1]);
		const y = Number(p[2]);
		if (Math.abs(x) > 1000000 || Math.abs(y) > 1000000) return null;
		return [x, y, p[3] === undefined ? null : Number(p[3])];
	}

	/** The screen angle in degrees (0 - east, 90 - south: world Y grows down the screen) of the way from a to b. */
	function arrowAngle(a, b) {
		return (Math.atan2(b[1] - a[1], b[0] - a[0]) * 180) / Math.PI;
	}

	/** A hot spot's circle: the radius (px) and the fill grow with its cases against the busiest one. */
	function hotLook(count, max) {
		const share = max > 0 && count > 0 ? Math.min(1, count / max) : 0;
		return { radius: Math.round(5 + 13 * Math.sqrt(share)), opacity: Number((0.3 + 0.6 * share).toFixed(2)) };
	}

	const HOT_RU = { BOUNCES: 'отскоки', FROZEN: 'застыл', REPEATED: 'застревал снова', CAUGHT: 'пойман', JITTER: 'дёрганье на месте' };

	/** "застыл 3, отскоки 1" - the reasons of a hot spot, the most cases first. */
	function whyText(why, names) {
		if (!why || typeof why !== 'object') return '—';
		const list = Object.entries(why).filter((e) => typeof e[1] === 'number' && e[1] > 0).sort((a, b) => b[1] - a[1]);
		return list.length ? list.map((e) => ((names && names[e[0]]) || e[0]) + ' ' + e[1]).join(', ') : '—';
	}

	const okPoint = (x, y) => typeof x === 'number' && typeof y === 'number' && isFinite(x) && isFinite(y) && !(x === 0 && y === 0);

	/**
	 * The places of quest failures: the last failure of every quest of the live bots (/api/quests) and the failed runs of the quest
	 * lab with a place (/api/questlab). A missing key or a record without a place is skipped, never an error.
	 */
	function questFailPoints(quests, lab) {
		const out = [];
		for (const q of quests && Array.isArray(quests.quests) ? quests.quests : []) {
			const f = q && q.lastFail;
			if (!f || !okPoint(f.x, f.y)) continue;
			out.push({ src: 'bot', quest: q.id, name: q.name || '', bot: f.bot || '', cond: f.cond, code: f.code || '', why: f.why || '', x: f.x, y: f.y, z: typeof f.z === 'number' ? f.z : null, t: f.t });
		}
		for (const r of lab && Array.isArray(lab.results) ? lab.results : []) {
			if (!r || r.verdict !== 'FAIL' || !okPoint(r.x, r.y)) continue;
			out.push({ src: 'lab', quest: r.quest, name: r.name || '', bot: r.bot || '', cond: r.cond, code: r.code || '', why: r.why || '', step: r.step, x: r.x, y: r.y, z: typeof r.z === 'number' ? r.z : null, t: r.t, minutes: r.minutes });
		}
		return out;
	}

	// ------------------------------------------------------------------ the page part (browser only)
	let P = null; // window.AiMapPage, given by map.js
	const ST = {
		onlyJunk: false,
		sel: new Set(),
		data: { coverage: null, badEdges: null, hotspots: null, questFails: null },
		busy: {},
		areaSort: 'asc',
		moving: null,
		mark: null,
		markTimer: 0,
	};
	const LIST_MAX = 300; // rows of a list on the side panel; the map shows all
	const COVERAGE_CMD = 'powershell -NoProfile -ExecutionPolicy Bypass -File tools\\coverage_test\\run.ps1 -Publish';
	const EDGES_HINT = 'Отчёта проверки рёбер ещё нет: его пишет харнесс проверки графа (при остановленном сервере), затем «Обновить».';

	const tip = (text) => P.h('span', {}, text); // tooltip content as a text node, never as HTML
	const say = (e) => P.toast(e && e.message ? e.message : String(e), true);
	const xyz = (x, y, z) => x + ', ' + y + (z !== null && z !== undefined ? ', ' + z : '');

	/** A GET / POST through map.js api(); the new handlers answer an error as {"ok":false,"error"} with HTTP 200. */
	async function call(path, body) {
		const j = await P.api(path, body);
		if (j && j.ok === false) throw new Error(j.error || j.why || path);
		return j;
	}

	function attach(page) {
		P = page;
		ST.onlyJunk = !!P.store.get('onlyJunk', false);
		renderJunk();
		renderSel();
		for (const id of Object.keys(LOADERS)) renderBox(id);
		gotoFromUrl();
		setInterval(() => {
			if (P.layerOn('hotspots')) load('hotspots', true);
		}, 30000);
	}

	// Lazily: a layer is asked when it is switched on or its tab is opened, again on "reload all" and (hot spots) every 30 s while on.
	const LOADERS = {
		coverage: async () => (ST.data.coverage = await call('api/reports/coverage')),
		badEdges: async () => (ST.data.badEdges = await call('api/reports/edges')),
		hotspots: async () => (ST.data.hotspots = await call('api/hotspots')),
		questFails: async () => {
			const [q, lab] = await Promise.all([call('api/quests').catch(() => null), call('api/questlab').catch(() => null)]);
			if (!q && !lab) throw new Error('нет ответа /api/quests и /api/questlab');
			ST.data.questFails = { points: questFailPoints(q, lab), quests: !!q, lab: !!lab };
		},
	};
	const DRAW = { coverage: drawCoverage, badEdges: drawBad, hotspots: drawHot, questFails: drawQuestFails };
	const RENDER = { coverage: renderCoverage, badEdges: renderBad, hotspots: renderHot, questFails: renderQuestFails };

	async function load(id, quiet) {
		if (!P || ST.busy[id]) return;
		ST.busy[id] = true;
		try {
			await LOADERS[id]();
			DRAW[id]();
			renderBox(id);
		} catch (e) {
			if (!quiet) say(e);
		} finally {
			ST.busy[id] = false;
		}
	}

	function renderBox(id) {
		if (P && document.getElementById(BOX[id])) RENDER[id]();
	}
	const BOX = { coverage: 'covBox', badEdges: 'badBox', hotspots: 'hotBox', questFails: 'qfBox' };

	function layerToggled(id, on) {
		if (P && on && LOADERS[id] && !ST.data[id]) load(id);
		if (P && id === 'learned') renderJunk();
	}

	function reloadAll() {
		if (!P) return;
		const tab = document.getElementById('tab-reports');
		const open = !!tab && tab.classList.contains('on');
		for (const id of Object.keys(LOADERS)) if (P.layerOn(id) || open || ST.data[id]) load(id);
	}

	function showTab(id) {
		if (!P || id !== 'reports') return;
		for (const k of Object.keys(LOADERS)) if (!ST.data[k]) load(k, true);
		renderJunk();
	}

	/** Moves the map to a point and puts a mark there for a minute. */
	function goTo(x, y, mark) {
		const map = P.map;
		map.setView(P.ll(x, y), Math.max(map.getZoom(), -1));
		if (!mark) return;
		if (ST.mark) map.removeLayer(ST.mark);
		clearTimeout(ST.markTimer);
		ST.mark = L.marker(P.ll(x, y), { icon: L.divIcon({ className: 'gotomark', html: P.h('i', {}), iconSize: null }), interactive: false, keyboard: false, zIndexOffset: 2000 }).addTo(map);
		ST.markTimer = setTimeout(() => {
			if (ST.mark) map.removeLayer(ST.mark);
			ST.mark = null;
		}, 60000);
	}

	function gotoFromUrl() {
		const search = root.location ? root.location.search : '';
		if (!/[?&]goto=/.test(search)) return;
		const p = parseGoto(search);
		if (!p) {
			P.toast('Адрес goto не понят (нужно goto=x,y или x,y,z) — карта осталась на месте', true);
			return;
		}
		goTo(p[0], p[1], true);
		P.toast('Точка из адреса: ' + xyz(p[0], p[1], p[2]));
	}

	function when(t) {
		return P.when(t);
	}

	function swatch(css, cls) {
		return P.h('i', { class: 'sw' + (cls ? ' ' + cls : ''), style: 'background:' + css });
	}

	// ------------------------------------------------------------------ coverage
	function drawCoverage() {
		const g = P.G.coverage;
		g.clearLayers();
		const j = ST.data.coverage;
		if (!j || j.missing || !j.regions || typeof j.regions !== 'object') {
			P.setCount('coverage', j && j.missing ? 'нет отчёта' : '');
			return;
		}
		// One 64 x 64 picture per world square (~140): a canvas turned into an image overlay, pixels not smoothed (map.css .cov-tile).
		const cv = document.createElement('canvas');
		cv.width = CELLS;
		cv.height = CELLS;
		const ctx = cv.getContext('2d');
		for (const [key, t] of Object.entries(j.regions)) {
			const sq = squareOrigin(key);
			if (!sq || !t || typeof t.cls !== 'string') continue;
			const img = ctx.createImageData(CELLS, CELLS);
			img.data.set(tileRgba(decodeTile(t.cls, 0)));
			ctx.clearRect(0, 0, CELLS, CELLS);
			ctx.putImageData(img, 0, 0);
			const bounds = L.latLngBounds(P.ll(sq.x, sq.y), P.ll(sq.x + SPAN, sq.y + SPAN));
			g.addLayer(L.imageOverlay(cv.toDataURL(), bounds, { className: 'cov-tile', interactive: false }));
		}
		const s = j.summary || {};
		P.setCount('coverage', typeof s.pct === 'number' ? s.pct.toFixed(1) + ' %' : '');
	}

	function renderCoverage() {
		const box = document.getElementById('covBox');
		const j = ST.data.coverage;
		const reload = P.btn('Обновить', () => load('coverage'));
		if (!j) {
			box.replaceChildren(P.h('div', { class: 's' }, 'Отчёт ещё не загружен — включите слой «Покрытие графа» или нажмите «Обновить».'), P.h('div', { class: 'btns' }, reload));
			return;
		}
		if (j.missing) {
			box.replaceChildren(
				P.h('div', { class: 's' }, 'Отчёта покрытия нет. Соберите его (только при остановленном сервере):'),
				P.h('code', { class: 'cmd' }, COVERAGE_CMD),
				P.h('div', { class: 'btns' }, reload, P.btn('Копировать команду', () => navigator.clipboard.writeText(COVERAGE_CMD).then(() => P.toast('Скопировано')))));
			return;
		}
		const s = j.summary || {};
		const holes = s.holes || {};
		const only = j.params && Array.isArray(j.params.regionsOnly) && j.params.regionsOnly.length ? j.params.regionsOnly : null;
		const kids = [
			P.h('div', { class: 't' }, 'Покрыто ' + (typeof s.pct === 'number' ? s.pct.toFixed(1) : '?') + ' %'),
			P.h('div', { class: 's' }, 'мест учтено ' + P.fmt(s.sites) + ', связано с графом ' + P.fmt(s.linked) + ', рядом с узлом ' + P.fmt(s.near) + ' · отчёт от ' + when(j.made)),
			only ? P.h('div', { class: 's warn' }, 'Отчёт только по части мира: ' + only.join(', ')) : null,
		];
		const legend = P.h('div', { class: 'legend' }, P.h('div', {}, swatch(codeCss(1)), 'покрыто'));
		for (let c = 2; c < COVER_CODES.length; c++) {
			const n = holes[COVER_CODES[c].name];
			legend.append(P.h('div', {}, swatch(codeCss(c)), COVER_CODES[c].ru + ' (' + COVER_CODES[c].name + ') — ' + P.fmt(typeof n === 'number' ? n : 0)));
		}
		kids.push(legend, P.h('div', { class: 'btns' }, reload));
		// The areas: name, kind, covered share, holes - sorted by the share (a click on the head turns the order).
		const KIND = { owner: 'владельца', dungeon: 'подземелье', town: 'город', region: 'область' };
		const areas = sortAreas(j.areas, ST.areaSort);
		if (areas.length) {
			const head = P.h('tr', {}, P.h('th', {}, 'Область'), P.h('th', {}, 'вид'), P.h('th', { class: 'clickable', title: 'Сортировать' }, '% ' + (ST.areaSort === 'asc' ? '↑' : '↓')), P.h('th', {}, 'дыр'));
			head.children[2].addEventListener('click', () => {
				ST.areaSort = ST.areaSort === 'asc' ? 'desc' : 'asc';
				renderCoverage();
			});
			const rows = areas.map((a) => {
				const hs = a.holes && typeof a.holes === 'object' ? a.holes : {};
				const total = Object.values(hs).reduce((x, v) => x + (typeof v === 'number' ? v : 0), 0);
				const top = Object.entries(hs).filter((e) => e[1] > 0).sort((x, y) => y[1] - x[1])[0];
				return P.h('tr', {}, P.h('td', {}, String(a.name || '?')), P.h('td', {}, KIND[a.kind] || String(a.kind || '')), P.h('td', {}, typeof a.pct === 'number' ? a.pct.toFixed(1) : '—'), P.h('td', { title: whyText(hs) }, P.fmt(total) + (top ? ' · ' + top[0] : '')));
			});
			kids.push(P.h('div', { class: 't sub' }, 'Области (' + areas.length + ')'), P.h('table', { class: 'tt' }, head, rows));
		}
		if (Array.isArray(j.areasUnresolved) && j.areasUnresolved.length) kids.push(P.h('div', { class: 's' }, 'Не нашлись на карте: ' + j.areasUnresolved.join(', ')));
		const hl = Array.isArray(j.holes) ? j.holes.filter((x) => x && okPoint(x.x, x.y)) : [];
		if (hl.length) {
			kids.push(P.h('div', { class: 't sub' }, 'Самые большие дыры (' + hl.length + ')'));
			kids.push(P.h('div', { class: 'list' }, hl.slice(0, LIST_MAX).map((x) => {
				const c = codeOf(x.why);
				return P.h('div', { class: 'item clickable', title: 'Показать на карте', onclick: () => goTo(x.x, x.y, true) },
					P.h('div', { class: 't' }, swatch(codeCss(c >= 0 ? c : 0)), (c >= 0 ? COVER_CODES[c].ru : String(x.why || '?')) + ' · мест ' + P.fmt(x.sites)),
					P.h('div', { class: 's' }, (x.area ? x.area + ' · ' : '') + xyz(x.x, x.y, x.z)));
			})));
		}
		box.replaceChildren(...kids.filter(Boolean));
	}

	// ------------------------------------------------------------------ broken edges
	const VERDICT_RU = { BROKEN: 'непроходимо', DETOUR: 'проходит только обходом (поиск пути)' };
	const goodP = (p) => Array.isArray(p) && p.length >= 2 && typeof p[0] === 'number' && typeof p[1] === 'number';

	function drawBad() {
		const g = P.G.badEdges;
		g.clearLayers();
		const j = ST.data.badEdges;
		if (!j || j.missing) {
			P.setCount('badEdges', j && j.missing ? 'нет отчёта' : '');
			return;
		}
		let n = 0;
		for (const b of Array.isArray(j.bad) ? j.bad : []) {
			if (!b || !goodP(b.at) || !goodP(b.to)) continue;
			const color = b.verdict === 'BROKEN' ? '#ef4444' : '#f59e0b';
			const line = L.polyline([P.ll(b.at[0], b.at[1]), P.ll(b.to[0], b.to[1])], { renderer: P.R.main, color, weight: 5, opacity: 0.95, bubblingMouseEvents: false });
			line.on('click', (ev) => P.pick(ev, () => selectBad(b)));
			g.addLayer(line);
			// The stretch is a hop of a few hundred units - a dot keeps it visible from far away.
			const dot = L.circleMarker(P.ll((b.at[0] + b.to[0]) / 2, (b.at[1] + b.to[1]) / 2), { renderer: P.R.main, radius: 4, weight: 1, color: '#000', fillColor: color, fillOpacity: 1, bubblingMouseEvents: false });
			dot.on('click', (ev) => P.pick(ev, () => selectBad(b)));
			g.addLayer(dot);
			n++;
		}
		P.setCount('badEdges', n);
		P.restack('badEdges');
	}

	function selectBad(b) {
		P.closeCard();
		P.S.sel = { kind: 'badEdge', b };
		P.highlight([P.ll(b.at[0], b.at[1]), P.ll(b.to[0], b.to[1])], '#ffffff', 9);
		const edge = b.kind !== 'learned';
		P.card(edge ? 'Битое ребро графа' : 'Битая выученная дорога', [
			['вид', edge ? 'ребро графа' : 'выученная дорога'],
			edge ? ['узлы', '#' + b.a + ' → #' + b.b] : ['ключ', String(b.key || '?')],
			['отрезок', typeof b.seg === 'number' ? '№ ' + (b.seg + 1) : '?'],
			['вердикт', VERDICT_RU[b.verdict] || String(b.verdict || '?')],
			['причина', String(b.why || '—')],
			['от', b.at.join(', ')],
			['до', b.to.join(', ')],
		], [...P.gmButtons([['GM к началу', b.at[0], b.at[1], b.at[2]], ['GM к концу', b.to[0], b.to[1], b.to[2]]])]);
	}

	function renderBad() {
		const box = document.getElementById('badBox');
		const j = ST.data.badEdges;
		const reload = P.btn('Обновить', () => load('badEdges'));
		if (!j || j.missing) {
			box.replaceChildren(P.h('div', { class: 's' }, j ? EDGES_HINT : 'Отчёт ещё не загружен — включите слой «Битые рёбра» или нажмите «Обновить».'), P.h('div', { class: 'btns' }, reload));
			return;
		}
		const s = j.summary || {};
		const bad = (Array.isArray(j.bad) ? j.bad : []).filter((b) => b && goodP(b.at) && goodP(b.to));
		box.replaceChildren(
			P.h('div', { class: 's' }, 'рёбер ' + P.fmt(s.edges) + ': непроходимых ' + P.fmt(s.broken) + ', обходом ' + P.fmt(s.detour)),
			P.h('div', { class: 's' }, 'выученных дорог ' + P.fmt(s.learned) + ': непроходимых ' + P.fmt(s.learnedBroken) + ', обходом ' + P.fmt(s.learnedDetour) + (s.unchecked ? ' · не проверено ' + P.fmt(s.unchecked) : '')),
			P.h('div', { class: 's' }, 'отчёт от ' + when(j.made)),
			P.h('div', { class: 'legend' }, P.h('div', {}, swatch('#ef4444'), 'непроходимо (BROKEN)'), P.h('div', {}, swatch('#f59e0b'), 'только обходом (DETOUR)')),
			P.h('div', { class: 'btns' }, reload),
			P.h('div', { class: 'list' }, bad.slice(0, LIST_MAX).map((b) => P.h('div', { class: 'item clickable', onclick: () => {
				goTo(b.at[0], b.at[1], false);
				selectBad(b);
			} },
			P.h('div', { class: 't' }, swatch(b.verdict === 'BROKEN' ? '#ef4444' : '#f59e0b'), (b.kind === 'learned' ? 'выученная ' + (b.key || '') : 'ребро #' + b.a + ' → #' + b.b) + ' · отрезок ' + (typeof b.seg === 'number' ? b.seg + 1 : '?')),
			P.h('div', { class: 's' }, String(b.why || '') + ' · ' + b.at.join(', '))))),
			bad.length > LIST_MAX ? P.h('div', { class: 's' }, 'В списке первые ' + LIST_MAX + ' из ' + bad.length + '; на карте — все.') : null);
	}

	// ------------------------------------------------------------------ hot spots
	function drawHot() {
		const g = P.G.hotspots;
		g.clearLayers();
		const j = ST.data.hotspots;
		const spots = j && Array.isArray(j.spots) ? j.spots.filter((s) => s && okPoint(s.x, s.y)) : [];
		const max = spots.reduce((m, s) => Math.max(m, s.count || 0), 0);
		// The biggest drawn first: a big circle lies under the small ones next to it, they stay clickable.
		for (const s of [...spots].sort((a, b) => (b.count || 0) - (a.count || 0))) {
			const look = hotLook(s.count || 0, max);
			const m = L.circleMarker(P.ll(s.x, s.y), { renderer: P.R.main, radius: look.radius, color: '#fff', weight: 1, fillColor: '#f43f5e', fillOpacity: look.opacity, bubblingMouseEvents: false });
			m.bindTooltip(tip('горячая точка: ' + (s.count || 0) + ' случ. · ' + whyText(s.why, HOT_RU)), { className: 'lbl', direction: 'top' });
			m.on('click', (ev) => P.pick(ev, () => selectHot(s)));
			g.addLayer(m);
		}
		P.setCount('hotspots', spots.length);
		P.restack('hotspots');
	}

	async function dismissHot(ids) {
		const r = await call('api/hotspots/dismiss', ids.length === 1 ? { id: ids[0] } : { ids });
		P.toast('Убрано горячих точек: ' + (r.removed || 0) + (Array.isArray(r.missing) && r.missing.length ? ', уже не было ' + r.missing.length : ''));
		if (P.S.sel && P.S.sel.kind === 'hot') P.closeCard();
		await load('hotspots');
	}

	function wallHere(s) {
		goTo(s.x, s.y, true);
		P.startDraw(null, 'wall');
		P.toast('Режим «Стена»: кликайте точки стены, Enter — готово');
	}

	function selectHot(s) {
		P.closeCard();
		P.S.sel = { kind: 'hot', s };
		P.G.sel.addLayer(L.circleMarker(P.ll(s.x, s.y), { renderer: P.R.sel, radius: 20, color: '#fff', weight: 2, fill: false, interactive: false }));
		P.card('Горячая точка', [
			['случаев', String(s.count || 0)],
			['причины', whyText(s.why, HOT_RU)],
			['ботов', String(s.bots || 0)],
			['цель', s.goal ? String(s.goal) : '—'],
			['первый раз', when(s.first)],
			['последний', when(s.last)],
			['где', xyz(s.x, s.y, s.z)],
			['что это', 'подсказка детектора: боты здесь дёргаются, застывают или застревают снова. Стену ставите вы.'],
		], [
			P.btn('Начать стену здесь', async () => wallHere(s), 'primary'),
			P.btn('Убрать точку', () => dismissHot([s.id])),
			...P.gmButtons([['GM сюда', s.x, s.y, s.z]]),
		]);
	}

	function renderHot() {
		const box = document.getElementById('hotBox');
		const j = ST.data.hotspots;
		const reload = P.btn('Обновить', () => load('hotspots'));
		if (!j) {
			box.replaceChildren(P.h('div', { class: 's' }, 'Ещё не загружено.'), P.h('div', { class: 'btns' }, reload));
			return;
		}
		const spots = Array.isArray(j.spots) ? j.spots.filter((s) => s && okPoint(s.x, s.y)) : [];
		const sorted = [...spots].sort((a, b) => (b.count || 0) - (a.count || 0));
		box.replaceChildren(
			P.h('div', { class: 's' }, 'Где боты дёргаются, застывают и застревают (только подсказка — на ходьбу не влияет). Точек ' + P.fmt(j.total !== undefined ? j.total : spots.length) + (j.max ? ' из ' + P.fmt(j.max) : '') + '; пока слой включён — обновляется раз в 30 с.'),
			P.h('div', { class: 'btns' }, reload),
			P.h('div', { class: 'list' }, sorted.slice(0, LIST_MAX).map((s) => P.h('div', { class: 'item' },
				P.h('div', { class: 't clickable', onclick: () => {
					goTo(s.x, s.y, false);
					selectHot(s);
				} }, (s.count || 0) + ' случ. · ботов ' + (s.bots || 0)),
				P.h('div', { class: 's' }, whyText(s.why, HOT_RU) + ' · ' + when(s.last) + (s.goal ? ' · цель: ' + s.goal : '')),
				P.h('div', { class: 'btns' }, P.btn('Показать', async () => {
					goTo(s.x, s.y, false);
					selectHot(s);
				}), P.btn('Убрать', () => dismissHot([s.id])))))),
			sorted.length > LIST_MAX ? P.h('div', { class: 's' }, 'В списке первые ' + LIST_MAX + ' из ' + sorted.length + '.') : null);
	}

	// ------------------------------------------------------------------ quest failures
	function drawQuestFails() {
		const g = P.G.questFails;
		g.clearLayers();
		const d = ST.data.questFails;
		const pts = d ? d.points : [];
		for (const f of pts) {
			const label = P.h('span', {}, '№' + f.quest + ' · ' + (f.code || '?'));
			const m = L.marker(P.ll(f.x, f.y), { icon: L.divIcon({ className: 'qfail' + (f.src === 'lab' ? ' lab' : ''), html: label, iconSize: null }), bubblingMouseEvents: false, keyboard: false });
			m.bindTooltip(tip((f.src === 'lab' ? 'лаборатория: ' : (f.bot || 'бот') + ': ') + (f.name || 'квест ' + f.quest) + ' — ' + (f.why || f.code || '?')), { className: 'lbl', direction: 'top', offset: [0, -10] });
			m.on('click', (ev) => P.pick(ev, () => selectQuestFail(f)));
			g.addLayer(m);
		}
		P.setCount('questFails', pts.length);
	}

	function selectQuestFail(f) {
		P.closeCard();
		P.S.sel = { kind: 'questFail', f };
		P.G.sel.addLayer(L.circleMarker(P.ll(f.x, f.y), { renderer: P.R.sel, radius: 12, color: '#fff', weight: 2, fill: false, interactive: false }));
		P.card('Квест ' + f.quest + (f.name ? ' · ' + f.name : ''), [
			['откуда', f.src === 'lab' ? 'провал лаборатории квестов' : 'последний отказ живого бота'],
			f.bot ? ['бот', f.bot] : null,
			f.cond !== undefined && f.cond !== null ? ['шаг (cond)', String(f.cond)] : null,
			f.step !== undefined && f.step !== null ? ['шаг', String(f.step)] : null,
			['код', f.code || '—'],
			['причина', f.why || '—'],
			f.t ? ['когда', when(f.t)] : null,
			typeof f.minutes === 'number' ? ['шёл', f.minutes + ' мин'] : null,
			['где', xyz(f.x, f.y, f.z)],
		], [...P.gmButtons([['GM сюда', f.x, f.y, f.z]])], P.h('div', { class: 'out' }, P.h('a', { href: 'quests.html', class: 'link' }, 'Страница «Квесты» →')));
	}

	function renderQuestFails() {
		const box = document.getElementById('qfBox');
		const d = ST.data.questFails;
		const reload = P.btn('Обновить', () => load('questFails'));
		if (!d) {
			box.replaceChildren(P.h('div', { class: 's' }, 'Ещё не загружено.'), P.h('div', { class: 'btns' }, reload));
			return;
		}
		box.replaceChildren(
			P.h('div', { class: 's' }, 'Места последних отказов живых ботов и провалов лаборатории. Подробнее — ', P.h('a', { href: 'quests.html', class: 'link' }, 'страница «Квесты»'), '.'),
			!d.quests ? P.h('div', { class: 's warn' }, 'Журнал квестов (/api/quests) не ответил.') : null,
			!d.lab ? P.h('div', { class: 's warn' }, 'Лаборатория (/api/questlab) не ответила.') : null,
			P.h('div', { class: 'legend' }, P.h('div', {}, swatch('#f59e0b'), 'живой бот'), P.h('div', {}, swatch('#c084fc'), 'лаборатория')),
			P.h('div', { class: 'btns' }, reload),
			P.h('div', { class: 'list' }, d.points.slice(0, LIST_MAX).map((f) => P.h('div', { class: 'item clickable', onclick: () => {
				goTo(f.x, f.y, false);
				selectQuestFail(f);
			} },
			P.h('div', { class: 't' }, '№' + f.quest + ' · ' + (f.code || '?') + (f.src === 'lab' ? ' · лаборатория' : '')),
			P.h('div', { class: 's' }, (f.name ? f.name + ' · ' : '') + (f.bot ? f.bot + ' · ' : '') + (f.why || ''))))),
			d.points.length ? null : P.h('div', { class: 's' }, 'Мест отказов с координатами нет.'));
	}

	// ------------------------------------------------------------------ learned roads: junk filter, multi-selection, "make it a road"
	/** The look of a learned road over the default of map.js: selected - bright yellow, potential junk - pink dashes. */
	function learnedStyle(r) {
		if (r && typeof r.key === 'string' && ST.sel.has(r.key)) return { color: '#facc15', weight: 4, opacity: 0.95, dashArray: null };
		if (isJunk(r)) return { color: '#fb7185', weight: 2, opacity: 0.8, dashArray: '5 5' };
		return null;
	}

	function learnedVisible(r) {
		return learnedShown(r, ST.onlyJunk);
	}

	/** Shift + click on a learned road: into the selection or out of it. */
	function learnedShift(r) {
		if (!P) return;
		if (typeof r.key !== 'string' || r.key === '') {
			P.toast('У этой дороги нет ключа — сервер старше страницы', true);
			return;
		}
		selToggle(ST.sel, r.key);
		P.restyleLearned(r);
		renderSel();
	}

	function learnedLoaded() {
		if (!P) return;
		selPrune(ST.sel, P.S.learned.routes);
		renderJunk();
		renderSel();
	}

	function learnedRows(r) {
		return [
			['мусор?', isJunk(r) ? 'потенциально — ' + (JUNK_RU[r.why] || r.why || 'да') : 'нет'],
			r.key ? ['ключ', String(r.key)] : null,
		];
	}

	function learnedButtons(r) {
		const selected = typeof r.key === 'string' && ST.sel.has(r.key);
		return [
			P.btn('Сделать дорогой', async () => makeRoad(r), 'primary'),
			P.btn(selected ? 'Убрать из выбора' : 'В выбор (Shift+клик)', async () => {
				learnedShift(r);
				P.selectLearned(r);
			}),
		];
	}

	/** A learned road -> the draft of a new road edit with its points (the longest piece between jumps); the learned road stays. */
	function makeRoad(r) {
		const pieces = learnedPieces(r.pts);
		if (!pieces.length) throw new Error('В пути меньше двух точек');
		let best = pieces[0];
		for (const p of pieces) if (p.length > best.length) best = p;
		const pts = best.map((p) => [p[0], p[1], null]); // the height comes from the geodata as for drawn points (/api/check)
		const last = pts[pts.length - 1];
		if (Array.isArray(r.end) && best === pieces[pieces.length - 1] && Math.hypot(last[0] - r.end[0], last[1] - r.end[1]) <= 50) last[2] = r.end[2];
		const note = 'из выученной: ' + (r.to || '') + (r.by ? ' (' + r.by + ')' : '');
		P.startDraftWith('road', pts, note, 'Дорога из выученного пути: ' + pts.length + ' точек' + (pieces.length > 1 ? ' (путь рвался телепортом — взят самый длинный кусок)' : '') + '. Проверьте и нажмите «Сохранить» — уйдёт правкой «Новая дорога». Выученный путь остаётся; удалить его — отдельно.');
	}

	function renderJunk() {
		const box = document.getElementById('junkBox');
		if (!P || !box) return;
		const c = junkCounts(P.S.learned.routes);
		const cb = P.h('input', { type: 'checkbox', checked: ST.onlyJunk });
		cb.addEventListener('change', () => {
			ST.onlyJunk = cb.checked;
			P.store.set('onlyJunk', ST.onlyJunk);
			P.drawLearned();
		});
		box.replaceChildren(
			P.h('label', { class: 'chk' }, cb, 'только потенциально мусорные'),
			P.h('div', { class: 's' }, 'всего ' + P.fmt(c.total) + ', мусорных ' + P.fmt(c.junk) + ': коротких ' + P.fmt(c.SHORT) + ', по графу ' + P.fmt(c.ON_GRAPH) + ', сквозь стену ' + P.fmt(c.WALL) + (c.other ? ', других ' + P.fmt(c.other) : '')),
			P.h('div', { class: 'legend' }, P.h('div', {}, swatch('#4ade80'), 'выученный путь'), P.h('div', {}, P.h('i', { class: 'sw dash', style: 'border-color:#fb7185' }), 'потенциально мусорный'), P.h('div', {}, swatch('#facc15'), 'в выборе')),
			P.h('div', { class: 's' }, 'Сервер сам ничего не удаляет. Shift + клик по дороге — в выбор (ещё раз — из выбора); выбранные удаляются кнопкой.'),
			P.h('div', { class: 'btns' }, P.btn('Выбрать все мусорные', async () => selectAllJunk())));
	}

	function selectAllJunk() {
		const n = selAddJunk(ST.sel, P.S.learned.routes, ST.onlyJunk);
		for (const r of P.S.learned.routes) P.restyleLearned(r);
		renderSel();
		P.toast(n ? 'В выбор добавлено мусорных: ' + n : 'Новых мусорных для выбора нет');
	}

	function clearSel() {
		ST.sel.clear();
		for (const r of P.S.learned.routes) P.restyleLearned(r);
		renderSel();
	}

	async function deleteSel() {
		const keys = [...ST.sel];
		if (!keys.length) throw new Error('Ничего не выбрано');
		let removed = 0;
		for (const part of chunks(keys, 5000)) removed += (await call('api/learned/delete-many', { keys: part })).removed || 0;
		P.toast('Удалено выученных путей: ' + removed + (removed < keys.length ? ' (остальных уже не было)' : ''));
		ST.sel.clear();
		if (P.S.sel && P.S.sel.kind === 'learned') P.closeCard();
		await P.loadLearned();
	}

	/** The floating "Selected N" bar over the map. */
	function renderSel() {
		const bar = document.getElementById('learnedSel');
		if (!P || !bar) return;
		const n = ST.sel.size;
		if (!n) {
			bar.replaceChildren();
			bar.classList.add('hidden');
			return;
		}
		bar.replaceChildren(
			P.h('b', {}, 'Выбрано выученных путей: ' + n),
			P.btn('Удалить выбранные', () => deleteSel(), 'danger', 'Точно удалить ' + n + '?'),
			P.btn('Снять выбор', async () => clearSel()),
			P.btn('Выбрать все мусорные', async () => selectAllJunk()));
		bar.classList.remove('hidden');
	}

	// ------------------------------------------------------------------ edits on the map: walls, moved nodes, one-way closings
	/** Draws the edit types map.js does not know; @return true when drawn here (map.js then skips it). */
	function drawEdit(e, group) {
		if (!P || !e || !Array.isArray(e.pts) || e.pts.length < 2) return false;
		const label = e.note || e.id;
		const show = (ev) => P.pick(ev, () => P.showEdit(e));
		const a = e.pts[0];
		const b = e.pts[e.pts.length - 1];
		if (e.type === 'wall') {
			const line = L.polyline(e.pts.map((p) => P.ll(p[0], p[1])), { renderer: P.R.main, color: '#f43f5e', weight: 7, opacity: 0.9, lineCap: 'butt', bubblingMouseEvents: false });
			line.bindTooltip(tip('стена: ' + label), { className: 'lbl', sticky: true });
			line.on('click', show);
			group.addLayer(line);
			return true;
		}
		if (e.type === 'move') {
			const line = L.polyline([P.ll(a[0], a[1]), P.ll(b[0], b[1])], { renderer: P.R.main, color: '#22d3ee', weight: 2, dashArray: '3 5', bubblingMouseEvents: false });
			line.bindTooltip(tip('сдвиг узла: ' + label), { className: 'lbl', sticky: true });
			line.on('click', show);
			group.addLayer(line);
			group.addLayer(L.circleMarker(P.ll(a[0], a[1]), { renderer: P.R.main, radius: 4, color: '#22d3ee', weight: 1, fill: false, interactive: false }));
			const to = L.circleMarker(P.ll(b[0], b[1]), { renderer: P.R.main, radius: 6, color: '#083344', weight: 1, fillColor: '#22d3ee', fillOpacity: 1, bubblingMouseEvents: false });
			to.on('click', show);
			group.addLayer(to);
			return true;
		}
		if (e.type === 'block' && e.oneway) {
			const line = L.polyline([P.ll(a[0], a[1]), P.ll(b[0], b[1])], { renderer: P.R.main, color: '#ef4444', weight: 3, dashArray: '4 6', bubblingMouseEvents: false });
			line.bindTooltip(tip('закрыто в одну сторону (по стрелке): ' + label), { className: 'lbl', sticky: true });
			line.on('click', show);
			group.addLayer(line);
			const arrow = P.h('span', { style: 'transform:rotate(' + arrowAngle(a, b).toFixed(1) + 'deg)' }, '➤');
			group.addLayer(L.marker(P.ll((a[0] + b[0]) / 2, (a[1] + b[1]) / 2), { icon: L.divIcon({ className: 'owarrow', html: arrow, iconSize: null }), interactive: false, keyboard: false }));
			return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ move a node
	function nodeButtons(n) {
		if (!P) return [];
		return [P.btn('Сдвинуть узел', async () => {
			ST.moving = n;
			P.closeCard();
			P.setMode('move');
			P.toast('Кликните новое место узла #' + n.id + ' (Esc — отмена)');
		})];
	}

	/** A map click in the "move a node" mode: the new place, then a card to confirm; @return true when the click was taken here. */
	function mapClick(x, y) {
		if (!P || P.S.mode !== 'move') return false;
		const n = ST.moving;
		ST.moving = null;
		P.setMode('select');
		if (!n) return true;
		P.closeCard();
		P.S.sel = { kind: 'move', n };
		P.highlight([P.ll(n.x, n.y), P.ll(x, y)], '#22d3ee', 3);
		P.G.sel.addLayer(L.circleMarker(P.ll(x, y), { renderer: P.R.sel, radius: 7, color: '#fff', weight: 2, fillColor: '#22d3ee', fillOpacity: 1, interactive: false }));
		P.card('Сдвинуть узел #' + n.id + '?', [
			['откуда', xyz(n.x, n.y, n.z)],
			['куда', xyz(x, y) + ' (высота — по геодате)'],
			['сдвиг', P.fmt(Math.hypot(x - n.x, y - n.y))],
			['как', 'правка «move»; её можно удалить на вкладке «Правки»'],
		], [
			P.btn('Сдвинуть', async () => {
				const r = await call('api/edits/add', { type: 'move', pts: [[n.x, n.y, n.z], [x, y, null]], note: 'сдвиг узла #' + n.id });
				P.toast('Сохранено: ' + r.edit.result);
				P.closeCard();
				await P.afterEdit(r);
			}, 'primary'),
			P.btn('Отмена', async () => P.closeCard()),
		]);
		return true;
	}

	const api = {
		// pure (map_tools_check.js)
		decodeBase64, decodeTile, squareOrigin, cellIndex, cellOrigin, cellAt, codeColor, codeOf, tileRgba, sortAreas, isJunk, learnedShown, junkCounts,
		selToggle, selAddJunk, selPrune, chunks, learnedPieces, parseGoto, arrowAngle, hotLook, whyText, questFailPoints,
		COVER_CODES, TILE_BYTES, CELL, CELLS, SPAN, NO_PCT,
		// hooks of map.js
		attach, layerToggled, reloadAll, showTab, mapClick, drawEdit, nodeButtons,
		learnedStyle, learnedVisible, learnedShift, learnedLoaded, learnedRows, learnedButtons,
	};
	if (typeof module !== 'undefined' && module.exports) module.exports = api;
	if (root && typeof root === 'object') root.AiMapTools = api;
})(typeof window !== 'undefined' ? window : this);
