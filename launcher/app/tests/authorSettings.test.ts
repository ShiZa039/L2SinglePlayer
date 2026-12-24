// The settings of the bots on the screen "Settings" (ADR-0100, package 2): when the page asks the core, what stays in a field,
// the hint of a number, the tabs and the words. The clock is the test's own (mock.timers), no DOM is needed.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { afterEach, beforeEach, mock, test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { afterPoll, authorTabs, draftAfter, GROUPS, numberHint, parseNumber, rowsOfTab, SettingsPoll, TAB_ROWS, writtenOther } = await import(
	"../src/authorSettings.ts"
);
const { POLL_MS } = await import("../src/schedule.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { en } = await import("../src/i18n/en.ts");
type Settings = import("../src/authorSettings.ts").AuthorSettings;
type Row = import("../src/authorSettings.ts").Row;

/** How long a look at the settings takes here. */
const LOAD_MS = 100;

let shown = true;
let live = false;
let loads: number[] = [];
let atOnce = 0;
let worst = 0;
let poll: InstanceType<typeof SettingsPoll>;

/** Moves the clock in small steps and lets the promises run in between. */
async function wait(ms: number): Promise<void> {
	for (let passed = 0; passed < ms; passed += 50) {
		mock.timers.tick(50);
		await Promise.resolve();
		await Promise.resolve();
		await Promise.resolve();
	}
}

beforeEach(() => {
	mock.timers.enable({ apis: ["setTimeout", "Date"], now: 0 });
	shown = true;
	live = false;
	loads = [];
	atOnce = 0;
	worst = 0;
	poll = new SettingsPoll({
		load: () => {
			loads.push(Date.now());
			worst = Math.max(worst, ++atOnce);
			return new Promise((done) =>
				setTimeout(() => {
					atOnce--;
					done();
				}, LOAD_MS),
			);
		},
		wanted: () => shown,
		live: () => live,
	});
});

afterEach(() => {
	assert.ok(worst <= 1, "two looks at once");
	poll.stop();
	mock.timers.reset();
});

test("a live world: at once when the tab opens, then every 10 seconds after the answer", async () => {
	live = true;
	poll.now();
	await wait(3 * POLL_MS + 3 * LOAD_MS + 50);
	assert.deepEqual(loads, [0, POLL_MS + LOAD_MS, 2 * (POLL_MS + LOAD_MS), 3 * (POLL_MS + LOAD_MS)]);
});

test("a hidden screen is never asked: neither by a tab, the focus, a check of the launcher nor the clock", async () => {
	shown = false;
	live = true;
	poll.now();
	poll.checked();
	await wait(5 * POLL_MS);
	assert.deepEqual(loads, []);
});

test("the screen hidden during the pause: the clock comes and asks nothing", async () => {
	live = true;
	poll.now();
	await wait(LOAD_MS + 50);
	shown = false;
	await wait(3 * POLL_MS);
	assert.deepEqual(loads, [0]);
	shown = true;
	poll.now();
	await wait(50);
	assert.equal(loads.length, 2);
});

test("a sleeping world is read in the rhythm of the checks of the launcher, not on a clock of its own", async () => {
	poll.now();
	await wait(5 * POLL_MS);
	assert.deepEqual(loads, [0], "no timer of its own while the world sleeps");
	poll.checked();
	await wait(LOAD_MS + 50);
	poll.checked();
	await wait(LOAD_MS + 50);
	assert.equal(loads.length, 3);
});

test("a check of the launcher does not add looks to a live world: it has its own clock", async () => {
	live = true;
	poll.now();
	await wait(LOAD_MS + 50);
	poll.checked();
	poll.checked();
	await wait(LOAD_MS + 50);
	assert.deepEqual(loads, [0]);
});

test("never two looks at once: a reason during a look gives one more right after it", async () => {
	live = true;
	poll.now();
	poll.now();
	poll.now();
	await wait(LOAD_MS + 50);
	assert.deepEqual(loads, [0, LOAD_MS]);
});

test("after a write the next look waits the whole pause", async () => {
	live = true;
	poll.now();
	await wait(5000);
	poll.written();
	await wait(POLL_MS - 100);
	assert.deepEqual(loads, [0]);
	await wait(200);
	assert.equal(loads.length, 2);
});

test("stop: nothing more", async () => {
	live = true;
	poll.now();
	await wait(LOAD_MS + 50);
	poll.stop();
	poll.now();
	poll.checked();
	await wait(3 * POLL_MS);
	assert.deepEqual(loads, [0]);
});

function settings(state: Settings["state"], value = "60"): Settings {
	const row: Row = {
		key: "LlmTimeoutSeconds",
		known: true,
		kind: "number",
		value,
		switch: null,
		note: null,
		group: "ai",
		choices: [],
		bounds: { min: 10, max: 600, integer: true },
		unit: "seconds",
	};
	return { state, editable: state === "live", port: 8787, occupiedBy: null, failure: null, rows: [row] };
}

test("a live list that stops answering stays, marked and read only; a sleeping world shows what it says", () => {
	const first = afterPoll(null, settings("live"), 1000);
	assert.deepEqual(first, { settings: settings("live"), at: 1000, stale: false });
	for (const silent of ["noAnswer", "notUnderstood"] as const) {
		const kept = afterPoll(first, settings(silent, "x"), 2000);
		assert.equal(kept.stale, true);
		assert.equal(kept.at, 1000, "the time of the list that is shown");
		assert.equal(kept.settings.editable, false);
		assert.equal(kept.settings.rows[0]!.value, "60");
		assert.equal(afterPoll(kept, settings(silent), 3000).at, 1000, "still the old one");
	}
	assert.deepEqual(afterPoll(first, settings("asleep", "75"), 2000), { settings: settings("asleep", "75"), at: 2000, stale: false });
	assert.equal(afterPoll(null, settings("noAnswer"), 5).stale, false, "nothing older to keep");
	const back = afterPoll(afterPoll(first, settings("noAnswer"), 2000), settings("live", "90"), 3000);
	assert.deepEqual(back, { settings: settings("live", "90"), at: 3000, stale: false });
});

test("a draft: gone after a save, kept after a refusal and when nobody knows", () => {
	assert.equal(draftAfter({ kind: "saved" }, "1,5", "1.5"), null);
	assert.equal(draftAfter({ kind: "refused", text: "нужно число не меньше 0" }, "-1", "60"), "-1");
	assert.equal(draftAfter({ kind: "closed" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "notSent" }, "90", "60"), "90", "nothing was sent: try again");
	assert.equal(draftAfter({ kind: "foreign" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "failed" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "unknown" }, " 90 ", "90"), null, "the list says it was written");
	assert.equal(draftAfter({ kind: "unknown" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "unknown" }, "90", null), "90");
	assert.equal(writtenOther("1,5", "1.5"), "1.5");
	assert.equal(writtenOther(" 60 ", "60"), null);
	assert.equal(writtenOther("60", null), null);
});

test("a look never overwrites a draft: the list and the drafts live apart, and only a write changes a draft", () => {
	const source = readFileSync(new URL("../src/authorSettings.ts", import.meta.url), "utf8");
	const hook = source.slice(source.indexOf("export function useAuthorSettings"));
	const show = hook.slice(hook.indexOf("const show = useCallback"), hook.indexOf("useEffect("));
	assert.doesNotMatch(show, /setDraft/, "showing a list touches no draft");
	assert.equal([...hook.matchAll(/setDrafts\(/g)].length, 1, "only setDraft changes the drafts");
	const write = hook.slice(hook.indexOf("const write = useCallback"));
	assert.match(write, /setDraft\(key, draftAfter\(/);
	assert.match(write, /TYPED\.includes\(row\.kind\)/, "a switch and a list keep no draft");
});

test("the hint of a number: what the server takes, and what it will use", () => {
	const bounds = { min: 10, max: 600, integer: true };
	assert.deepEqual(numberHint("60", bounds), { ok: true, uses: null });
	assert.deepEqual(numberHint(" 60 ", bounds), { ok: true, uses: null });
	assert.deepEqual(numberHint("5", bounds), { ok: true, uses: 10 });
	assert.deepEqual(numberHint("5000", bounds), { ok: true, uses: 600 });
	assert.deepEqual(numberHint("60,7", bounds), { ok: true, uses: 60 }, "(int) cuts the fraction");
	assert.deepEqual(numberHint("1e2", bounds), { ok: true, uses: null });
	assert.deepEqual(numberHint("0", bounds), { ok: true, uses: 10 }, "0 is a number");
	for (const bad of ["", " ", "abc", "-1", "1,2,3", "NaN", "Infinity", "1e999", "0x10", "--1"]) {
		assert.deepEqual(numberHint(bad, bounds), { ok: false, uses: null }, bad);
	}
	assert.deepEqual(numberHint("0.4", { min: 0, max: 10, integer: false }), { ok: true, uses: null });
	assert.deepEqual(numberHint("12.5", { min: 0, max: 10, integer: false }), { ok: true, uses: 10 });
	assert.deepEqual(numberHint("0.2", { min: 0.5, max: 48, integer: false }), { ok: true, uses: 0.5 });
	assert.deepEqual(numberHint("3000000000", { min: 0, max: 2_147_483_647, integer: true }), { ok: true, uses: 2_147_483_647 });
	assert.deepEqual(numberHint("700", { min: 2, max: null, integer: false }), { ok: true, uses: null });
	assert.deepEqual(numberHint("7", null), { ok: true, uses: null }, "a key without bounds");
	assert.equal(parseNumber("1,5"), 1.5);
	assert.equal(parseNumber(".5"), 0.5);
	assert.equal(parseNumber("+3"), 3);
});

function strange(index: number): Row {
	return { ...settings("live").rows[0]!, key: `NewKey${index}`, known: false, kind: "text", group: "other", bounds: null, unit: null };
}

test("\"Other\" without a limit: parts of 12 keys, \"Other 1\", \"Other 2\"..., each key once and in its order", () => {
	for (const [count, parts] of [
		[12, [12]],
		[13, [12, 1]],
		[26, [12, 12, 2]],
	] as const) {
		const rows = [settings("live").rows[0]!, ...Array.from({ length: count }, (_, index) => strange(index))];
		const tabs = authorTabs(rows);
		const other = tabs.filter((tab) => tab.group === "other");
		assert.deepEqual(
			other.map((tab) => tab.id),
			parts.length === 1 ? ["other"] : parts.map((_, index) => `other${index + 1}`),
		);
		assert.deepEqual(
			other.map((tab) => rowsOfTab(rows, tab).length),
			[...parts],
		);
		assert.ok(other.every((tab) => tab.pages === parts.length));
		const keys = other.flatMap((tab) => rowsOfTab(rows, tab).map((row) => row.key));
		assert.deepEqual(keys, rows.slice(1).map((row) => row.key), "each once, in the order of the core");
		assert.ok(tabs.every((tab) => rowsOfTab(rows, tab).length <= TAB_ROWS));
		assert.deepEqual(rowsOfTab(rows, tabs.find((tab) => tab.id === "ai")!), [rows[0]]);
	}
	assert.ok("authorTab.page" in ru && "authorTab.page" in en);
});

test("the words of the reasons of the core and of the new outcomes are in both languages", () => {
	for (const key of [
		"author.reason.notOneLine",
		"author.reason.notAKey",
		"author.reason.noSuchKey",
		"author.outcome.notSent",
		"author.outcome.refusedSilent",
	]) {
		assert.ok(key in ru && key in en, key);
	}
	// The code of a reason, not English words of the core: the page shows ru / en.
	const core = readFileSync(new URL("../src-tauri/src/author_settings.rs", import.meta.url), "utf8");
	for (const code of ["notOneLine", "notAKey", "noSuchKey"]) {
		assert.ok(core.includes(`=> "${code}",`), code);
	}
});

/** The table of the core: key and tab of every row (src-tauri\src\author_settings.rs). */
function coreTable(): { key: string; group: string }[] {
	const source = readFileSync(new URL("../src-tauri/src/author_settings.rs", import.meta.url), "utf8");
	const table = source.slice(source.indexOf("pub const TABLE"));
	const rows = [
		...[...table.matchAll(/known\("(\w+)", Kind::\w+, Tab\w+, (\w+),/g)].map(([, key, group]) => ({ key: key!, group: group! })),
		...[...table.matchAll(/switch\("(\w+)", Tab\w+, (\w+),/g)].map(([, key, group]) => ({ key: key!, group: group! })),
		...[...table.matchAll(/key: "(\w+)",\s*kind: Kind::\w+,\s*tab: Tab\w+,\s*group: (\w+),/g)].map(([, key, group]) => ({ key: key!, group: group! })),
	];
	return rows.map(({ key, group }) => ({ key, group: group.charAt(0).toLowerCase() + group.slice(1) }));
}

test("the tabs: the four of the author in their order, \"Other\" only with a key the launcher does not know, none over 12 rows", () => {
	assert.deepEqual(GROUPS, ["server", "botsLife", "botsEconomy", "ai"]);
	const ids = (rows: Row[]) => authorTabs(rows).map((tab) => tab.id);
	assert.deepEqual(ids([]), GROUPS, "before the first answer too");
	assert.deepEqual(ids([settings("live").rows[0]!]), GROUPS);
	assert.deepEqual(ids([strange(0)]), [...GROUPS, "other"]);
	assert.equal(TAB_ROWS, 12);
	const table = coreTable();
	assert.equal(table.length, 41, "the whole table of the core is read");
	const counts = Object.fromEntries(GROUPS.map((group) => [group, table.filter((row) => row.group === group).length]));
	assert.deepEqual(counts, { server: 11, botsLife: 10, botsEconomy: 8, ai: 12 });
	assert.ok(Object.values(counts).every((count) => count <= 12), "a tab fits the window without scrolling");
	for (const tab of ["launcher", ...GROUPS, "other"]) {
		assert.ok(`authorTab.${tab}` in ru, tab);
	}
});

test("every key of the table has its own name and hint in both languages; both have the same keys", () => {
	assert.deepEqual(Object.keys(en).sort(), Object.keys(ru).sort());
	const table = coreTable();
	const words = new Set(table.flatMap(({ key }) => [`setting.${key}.title`, `setting.${key}.hint`]));
	for (const dictionary of [ru, en]) {
		const settingKeys = Object.keys(dictionary).filter((key) => key.startsWith("setting."));
		assert.deepEqual(new Set(settingKeys), words, "no words of a key that is not in the table");
		for (const key of words) {
			assert.ok((dictionary as Record<string, string>)[key]!.trim().length > 0, key);
		}
	}
	const titles = table.map(({ key }) => (ru as Record<string, string>)[`setting.${key}.title`]);
	assert.equal(new Set(titles).size, titles.length, "two keys with one name");
	assert.equal(ru["author.state.asleep"], "Менять можно, пока мир живой. На спящем мире — в следующей версии лаунчера.");
	assert.equal(ru["author.state.noFile"], "Сначала оживите мир один раз: сервер создаст файл настроек.");
	assert.equal(ru["author.notInFile"], "нет в файле");
	for (const unit of ["seconds", "minutes", "hours", "hourOfDay", "perHour", "perMinute", "adena", "percent", "pixels", "times"]) {
		assert.ok(`unit.${unit}` in ru, unit);
	}
});
