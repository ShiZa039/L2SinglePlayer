'use strict';
/*
 * ADR-0059: self-check of the pure functions of the route map editor's new layers (src\aibots\web\map_tools.js) under Node, on made-up
 * data - no browser, no server, no Leaflet. Run from the project root: node tools\map_page_test\map_tools_check.js
 * The last line is "MAP TOOLS CHECK ALL OK (N)" or "MAP TOOLS CHECK FAILED (k of N)"; the exit code 0 / 1.
 */
const path = require('path');

let total = 0;
let failed = 0;
function check(ok, what) {
	total++;
	if (!ok) {
		failed++;
		console.log('FAIL: ' + what);
	}
}
function eq(got, want, what) {
	const a = JSON.stringify(got);
	const b = JSON.stringify(want);
	check(a === b, what + ' - got ' + a + ', want ' + b);
}

let T;
try {
	T = require(path.join(__dirname, '..', '..', 'src', 'aibots', 'web', 'map_tools.js'));
} catch (e) {
	console.log('FAIL: map_tools.js does not load under Node: ' + e.message);
	console.log('MAP TOOLS CHECK FAILED (load)');
	process.exit(1);
}

const b64 = (bytes) => Buffer.from(bytes).toString('base64');

// ---------------------------------------------------------------- loads without a browser, exports
for (const name of ['decodeBase64', 'decodeTile', 'squareOrigin', 'cellIndex', 'cellOrigin', 'cellAt', 'codeColor', 'tileRgba', 'isJunk', 'junkCounts', 'selToggle', 'selAddJunk', 'selPrune', 'parseGoto', 'questFailPoints', 'attach']) {
	check(typeof T[name] === 'function', 'exported function ' + name);
}
eq(T.TILE_BYTES, 4096, 'a tile is 64 x 64 bytes');

// ---------------------------------------------------------------- base64
{
	const bytes = [];
	for (let i = 0; i < 300; i++) bytes.push((i * 73 + 11) & 255);
	for (let n = 0; n <= 6; n++) eq(T.decodeBase64(b64(bytes.slice(0, n))), bytes.slice(0, n), 'base64 of ' + n + ' bytes');
	eq(T.decodeBase64(b64(bytes)), bytes, 'base64 of 300 bytes as Buffer encodes them');
	eq(T.decodeBase64('AAEC\r\nAwQF'), [0, 1, 2, 3, 4, 5], 'base64 with a line break inside');
	eq(T.decodeBase64(null), [], 'base64 of null - empty');
	eq(T.decodeBase64(12345), [], 'base64 of a number - empty');
}

// ---------------------------------------------------------------- tiles: squares, cells
eq(T.squareOrigin('20_18'), { tx: 20, ty: 18, x: 0, y: 0 }, 'square 20_18 starts at 0, 0');
eq(T.squareOrigin('22_22'), { tx: 22, ty: 22, x: 65536, y: 131072 }, 'square 22_22 starts at 2 * 32768, 4 * 32768');
eq(T.squareOrigin('16_10'), { tx: 16, ty: 10, x: -131072, y: -262144 }, 'square 16_10 starts below zero');
eq(T.squareOrigin('x_1'), null, 'a broken square key - null');
eq(T.squareOrigin(''), null, 'an empty square key - null');
{
	// The tile of 22_22 with code 8 (NOPATH) at row 1, column 2 and 1 (covered) at the last byte.
	const tile = new Array(4096).fill(0);
	tile[1 * 64 + 2] = 8;
	tile[4095] = 1;
	const got = T.decodeTile(b64(tile), 0);
	eq(got.length, 4096, 'decoded tile has 4096 bytes');
	eq(got[66], 8, 'byte (row 1, column 2) is index 66');
	eq(got[4095], 1, 'the last byte survives');
	const sq = T.squareOrigin('22_22');
	eq(T.cellOrigin('22_22', T.cellIndex(2, 1)), { x: sq.x + 2 * 512, y: sq.y + 1 * 512, col: 2, row: 1 }, 'byte (row 1, column 2) is the cell at X0 + 2*512, Y0 + 1*512');
	eq(T.cellOrigin('20_18', 0), { x: 0, y: 0, col: 0, row: 0 }, 'byte 0 of 20_18 is at 0, 0');
	eq(T.cellOrigin('20_18', 4095), { x: 63 * 512, y: 63 * 512, col: 63, row: 63 }, 'byte 4095 is the far corner cell');
	eq(T.cellOrigin('20_18', 4096), null, 'byte 4096 is outside');
	eq(T.cellOrigin('20_18', -1), null, 'byte -1 is outside');
	const at = T.cellAt(sq.x + 2 * 512 + 100, sq.y + 1 * 512 + 511);
	eq([at.key, at.index], ['22_22', 66], 'a world point inside that cell maps back to byte 66');
	eq(T.cellAt(-1, -1).key, '19_17', 'a point just below zero is in the square 19_17');
	eq(T.cellAt(-1, -1).index, 63 * 64 + 63, '... in its far corner cell');
	eq(T.cellIndex(64, 0), -1, 'column 64 - outside');
	eq(T.cellIndex(0, -1), -1, 'row -1 - outside');
	const rgba = T.tileRgba(got);
	eq(rgba.length, 4096 * 4, 'the picture is 64 x 64 RGBA');
	eq(Array.from(rgba.slice(66 * 4, 66 * 4 + 4)), T.codeColor(8), 'the pixel of byte 66 has the colour of NOPATH');
	eq(rgba[3], 0, 'a cell with no counted places is transparent');
}
{
	// A tile shorter than 4096 bytes (or broken) does not throw: the rest is the fill.
	let short = null;
	let threw = false;
	try {
		short = T.decodeTile(b64([7, 7, 7]), 255);
	} catch (e) {
		threw = true;
	}
	check(!threw, 'a short tile does not throw');
	eq(short && short.length, 4096, 'a short tile is still 4096 bytes');
	eq(short && [short[0], short[2], short[3], short[4095]], [7, 7, 255, 255], 'a short tile: its bytes, then the fill');
	eq(Array.from(T.decodeTile('', 0).slice(0, 3)), [0, 0, 0], 'an empty tile is all fill');
	eq(T.decodeTile('%%%***', 0).length, 4096, 'a garbage tile is 4096 bytes of fill');
	const long = T.decodeTile(b64(new Array(5000).fill(3)), 0);
	eq([long.length, long[4095]], [4096, 3], 'a longer tile is cut to 4096');
}

// ---------------------------------------------------------------- colours
eq(T.codeColor(0), [0, 0, 0, 0], 'code 0 (no places) is transparent');
eq(T.codeColor(42), [0, 0, 0, 0], 'an unknown code is transparent');
eq(T.codeColor(-1), [0, 0, 0, 0], 'a negative code is transparent');
check(T.codeColor(1)[3] > 0 && T.codeColor(1)[3] < 128, 'covered is light (half-transparent or less)');
{
	const seen = new Set();
	for (let c = 2; c <= 9; c++) {
		const col = T.codeColor(c);
		check(col[3] > T.codeColor(1)[3], 'hole code ' + c + ' is more opaque than covered');
		seen.add(col.slice(0, 3).join(','));
	}
	eq(seen.size, 8, 'every hole reason has a colour of its own');
}
eq(T.COVER_CODES.map((c) => c.name), ['NO_LAND', 'COVERED', 'WATER', 'DROPPED', 'ENTRANCE', 'ONEWAY', 'FLOOR', 'ISLAND', 'NOPATH', 'NO_GRID'], 'the codes in the order of the report');
eq(T.codeOf('ISLAND'), 7, 'ISLAND is byte 7');
eq(T.codeOf('nonsense'), -1, 'an unknown reason name is -1');

// ---------------------------------------------------------------- areas
eq(T.sortAreas([{ name: 'a', pct: 50 }, { name: 'b' }, { name: 'c', pct: 10 }, null], 'asc').map((a) => a.name), ['c', 'a', 'b'], 'areas by % ascending, no % last, junk skipped');
eq(T.sortAreas([{ name: 'a', pct: 50 }, { name: 'c', pct: 10 }], 'desc').map((a) => a.name), ['a', 'c'], 'areas by % descending');
eq(T.sortAreas(undefined, 'asc'), [], 'no areas - empty');

// ---------------------------------------------------------------- learned roads: junk and the selection
const routes = [
	{ key: '1:10:10', junk: false, why: '', pts: [0, 0, 100, 0, 200, 0, 300, 0] },
	{ key: '2:20:20', junk: true, why: 'SHORT', pts: [0, 0, 10, 0] },
	{ key: '3:30:30', junk: true, why: 'ON_GRAPH', pts: [0, 0, 500, 0] },
	{ key: '4:40:40', junk: true, why: 'WALL', pts: [0, 0, 900, 0] },
	{ key: '5:50:50', why: 'WALL', pts: [] }, // an older server: a reason, no flag
	{ junk: true, why: 'SHORT' }, // no key: never selectable
];
eq(routes.map((r) => T.isJunk(r)), [false, true, true, true, true, true], 'junk: the flag or a reason');
eq(T.isJunk(null), false, 'null is not junk');
eq(routes.filter((r) => T.learnedShown(r, true)).length, 5, 'the junk filter shows only the junk');
eq(routes.filter((r) => T.learnedShown(r, false)).length, 6, 'without the filter everything is shown');
eq(T.junkCounts(routes), { total: 6, junk: 5, SHORT: 2, ON_GRAPH: 1, WALL: 2, other: 0 }, 'junk counts by reason');
eq(T.junkCounts(null), { total: 0, junk: 0, SHORT: 0, ON_GRAPH: 0, WALL: 0, other: 0 }, 'junk counts of nothing');
{
	const sel = new Set();
	eq(T.selToggle(sel, '1:10:10'), true, 'shift+click adds');
	eq(T.selToggle(sel, '2:20:20'), true, 'shift+click adds another');
	eq(T.selToggle(sel, '1:10:10'), false, 'shift+click again takes it out');
	eq([...sel], ['2:20:20'], 'the selection after add, add, remove');
	eq(T.selToggle(sel, ''), false, 'an empty key is not selected');
	eq(T.selToggle(sel, undefined), false, 'no key is not selected');
	eq(sel.size, 1, 'nothing added by empty keys');
	eq(T.selAddJunk(sel, routes, true), 3, 'select all junk adds the junk with keys not yet selected');
	eq([...sel].sort(), ['2:20:20', '3:30:30', '4:40:40', '5:50:50'], 'all junk with keys selected, the good road not');
	eq(T.selAddJunk(sel, routes, false), 0, 'select all junk again adds nothing');
	eq(T.selPrune(sel, routes.filter((r) => r.key !== '3:30:30')), 1, 'a road gone from the layer leaves the selection');
	check(!sel.has('3:30:30'), '... the gone key is out');
	eq(T.selPrune(sel, []), 3, 'an empty layer empties the selection');
	eq(T.chunks([1, 2, 3, 4, 5], 2), [[1, 2], [3, 4], [5]], 'keys cut into requests');
}
eq(T.learnedPieces([0, 0, 100, 0, 9000, 0, 9100, 0, 9200, 0]), [[[0, 0], [100, 0]], [[9000, 0], [9100, 0], [9200, 0]]], 'a learned road cut at a jump over 2500');
eq(T.learnedPieces([0, 0, 5000, 0]), [], 'one point on each side of a jump - no piece');
eq(T.learnedPieces(null), [], 'no points - no piece');

// ---------------------------------------------------------------- goto
eq(T.parseGoto('?goto=-14000,123000,-3500'), [-14000, 123000, -3500], 'goto x,y,z');
eq(T.parseGoto('?goto=-14000,123000'), [-14000, 123000, null], 'goto x,y');
eq(T.parseGoto('?a=1&goto=10%2C20%2C30'), [10, 20, 30], 'goto URL-encoded, not first');
eq(T.parseGoto('?goto=10+20'), [10, 20, null], 'goto with a space');
eq(T.parseGoto(''), null, 'no address - no move');
eq(T.parseGoto('?x=1'), null, 'no goto - no move');
eq(T.parseGoto('?goto='), null, 'empty goto - no move');
eq(T.parseGoto('?goto=abc,def'), null, 'goto letters - no move');
eq(T.parseGoto('?goto=10'), null, 'goto one number - no move');
eq(T.parseGoto('?goto=1,2,3,4'), null, 'goto four numbers - no move');
eq(T.parseGoto('?goto=1e5,2'), null, 'goto with an exponent - no move');
eq(T.parseGoto('?goto=%E0%A4%A'), null, 'goto broken URL encoding - no move');
eq(T.parseGoto('?goto=5000000,1'), null, 'goto far outside the world - no move');
eq(T.parseGoto('?goto=<script>,1'), null, 'goto with markup - no move');

// ---------------------------------------------------------------- the rest
eq(Math.round(T.arrowAngle([0, 0], [10, 0])), 0, 'arrow east - 0 degrees');
eq(Math.round(T.arrowAngle([0, 0], [0, 10])), 90, 'arrow to bigger world Y - 90 degrees (down the screen)');
eq(Math.round(T.arrowAngle([0, 0], [-10, 0])), 180, 'arrow west - 180 degrees');
check(T.hotLook(100, 100).radius > T.hotLook(1, 100).radius, 'a busier hot spot is bigger');
check(T.hotLook(100, 100).opacity > T.hotLook(1, 100).opacity, 'a busier hot spot is brighter');
eq(T.hotLook(0, 0), { radius: 5, opacity: 0.3 }, 'no cases - the smallest circle');
eq(T.whyText({ FROZEN: 1, JITTER: 3, BOUNCES: 0 }, { FROZEN: 'застыл', JITTER: 'дёрганье' }), 'дёрганье 3, застыл 1', 'reasons, most first, zero left out');
eq(T.whyText(null), '—', 'no reasons - a dash');
{
	const quests = { quests: [
		{ id: 101, name: 'A', lastFail: { bot: 'Orard', cond: 2, code: 'NO_NPC', why: 'npc gone', x: 100, y: 200, z: -300, t: 5 } },
		{ id: 102, name: 'B' },
		{ id: 103, name: 'C', lastFail: { bot: 'X', code: 'STUCK' } },
		{ id: 104, name: 'D', lastFail: { bot: 'Y', code: 'STUCK', x: 0, y: 0 } },
	], events: [] };
	const lab = { active: [], results: [
		{ quest: 201, name: 'E', verdict: 'FAIL', code: 'TIMEOUT', x: 1, y: 2, z: 3 },
		{ quest: 202, name: 'F', verdict: 'PASS', x: 1, y: 2 },
		{ quest: 203, name: 'G', verdict: 'FAIL', code: 'X' },
	] };
	const pts = T.questFailPoints(quests, lab);
	eq(pts.map((p) => [p.src, p.quest, p.code, p.x, p.y]), [['bot', 101, 'NO_NPC', 100, 200], ['lab', 201, 'TIMEOUT', 1, 2]], 'quest failure places: only with a place, lab only FAIL');
	eq(T.questFailPoints(null, null), [], 'no answers - no places');
	eq(T.questFailPoints({}, { results: 'x' }), [], 'missing keys - no places, no error');
}

console.log(failed ? 'MAP TOOLS CHECK FAILED (' + failed + ' of ' + total + ')' : 'MAP TOOLS CHECK ALL OK (' + total + ')');
process.exit(failed ? 1 : 0);
