import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { JobEnd, JobKind, PhaseId, ProjectState, Setup, StageId, StageView, StepFailure, UpdateAnswer, Verdict } from "../src/project.ts";
import {
	CHECK_PAUSE_MS,
	channelWord,
	clock,
	closingJob,
	consentOf,
	dueCheck,
	endOf,
	geodataHint,
	helpOf,
	installClosed,
	isRebuild,
	jobTitle,
	loadedOf,
	mayInstall,
	mayRepeat,
	mayUpdate,
	megabytes,
	newsOf,
	offersUpdate,
	orderOf,
	partsOf,
	readStored,
	readTried,
	serverBeyondPlan,
	toStore,
	updatedBy,
	wasTried,
	wholeMinutes,
	wholePercent,
	type News,
	type Stored,
} from "../src/setup.ts";

// The words import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { isWordKey, translate } = await import("../src/i18n/index.ts");
const { setupRu } = await import("../src/i18n/setupRu.ts");
const { setupEn } = await import("../src/i18n/setupEn.ts");

const SHA = "a".repeat(40);
const TIP = "b".repeat(40);
const ON_MAIN: Setup["folder"] = { kind: "git", branch: "main", sha: SHA, channel: true };
const READY: Setup = {
	job: null,
	last: null,
	install: { stages: [], seconds: 0, geodata: null, closed: null },
	folder: ON_MAIN,
	unfinished: false,
	needsSleep: false,
	closed: null,
};
const JOB: NonNullable<Setup["job"]> = { kind: "update", percent: 1, stages: [], now: { phase: "fetch", bytes: null, total: null, slow: false }, seconds: 1 };
const STORED: Stored = { at: 1_000_000, branch: "main", sha: SHA, tip: TIP, kind: "newer", count: 14 };
const UNKNOWN: News = { kind: "unknown" };
const NEWER: News = { kind: "newer", count: 14, at: 1 };
const LATEST: News = { kind: "latest", count: null, at: 1 };

function withStages(...stages: StageId[]): Setup {
	return { ...READY, install: { stages, seconds: 100, geodata: null, closed: null } };
}

/** The plan is there, and this folder cannot have it. */
function shut(why: "path" | "noStep"): Setup {
	const plan = withStages("core", "database", "schema", "bots");
	return { ...plan, install: { ...plan.install, closed: why } };
}

function state(setup: Setup | null, verdict: Partial<Verdict> = {}): Pick<ProjectState, "verdict" | "setup"> {
	const calm: Verdict = {
		world: "ready",
		tone: "quiet",
		action: null,
		wakeFailed: false,
		ready: true,
		blocking: [],
		remarks: [],
		partsReady: 4,
		partsTotal: 4,
		occupied: null,
		missingFiles: [],
	};
	return { setup, verdict: { ...calm, ...verdict } };
}

const views = (...ids: StageId[]): StageView[] => ids.map((id) => ({ id, state: "done", seconds: 1 }));
const ended = (kind: JobKind, result: JobEnd["result"], ...ids: StageId[]): JobEnd => ({ kind, result, stages: views(...ids), seconds: 9 });
const words = (lines: { word: string }[]) => lines.map(({ word }) => word);

test("the time, the megabytes, the minutes and the percent", () => {
	assert.deepEqual([0, 5.9, 65, 600, 3725].map(clock), ["0:00", "0:05", "1:05", "10:00", "1:02:05"]);
	assert.equal(clock(-3), "0:00");
	assert.equal(megabytes(106_623_921), 102);
	assert.deepEqual([0, 59, 60, 61, 549].map(wholeMinutes), [1, 1, 1, 2, 10]);
	// 100 only of what is over.
	assert.deepEqual([-1, 0, 41.6, 99.9, 100, 104].map(wholePercent), [0, 0, 41, 99, 100, 100]);
});

test("a download: with its size, without it, and before the first byte", () => {
	const mb = 2 ** 20;
	assert.deepEqual(loadedOf({ bytes: 34 * mb, total: 106_623_921 }), { word: "setup.loadedOf", args: { done: 34, total: 102 } });
	assert.deepEqual(loadedOf({ bytes: 34 * mb, total: null }), { word: "setup.loaded", args: { done: 34 } });
	// Nothing yet is a number too; "not a download" is not.
	assert.deepEqual(loadedOf({ bytes: 0, total: null }), { word: "setup.loaded", args: { done: 0 } });
	assert.equal(loadedOf({ bytes: null, total: null }), null);
	assert.equal(translate("ru", "setup.loadedOf", { done: 34, total: 102 }), "скачано 34 из 102 МБ");
});

test("only the bots are built anew: other words, whether the world falls asleep first or not", () => {
	assert.equal(isRebuild(["bots"]), true);
	assert.equal(isRebuild(["asleep", "bots"]), true);
	assert.equal(isRebuild(["schema", "bots"]), false);
	assert.equal(isRebuild([]), false);
	assert.equal(isRebuild(["asleep"]), false);
	assert.equal(jobTitle("install", views("asleep", "bots")), "setup.job.rebuild");
	assert.equal(jobTitle("install", views("core", "bots")), "setup.job.install");
	// The bots are one of the stages of an update: it is an update.
	assert.equal(jobTitle("update", views("bots")), "setup.job.update");
});

test("an installation that is done says what is left to the wizard", () => {
	const done = { kind: "done", changed: true } as const;
	const end = endOf(ended("install", done, "core", "bots"), state(READY, { blocking: ["client"], remarks: ["llm"] }));
	assert.equal(end.title, "setup.done.install");
	assert.equal(end.tone, "ok");
	assert.equal(end.retry, false);
	assert.deepEqual(words(end.lines), ["setup.left.client", "setup.left.llm"]);
	assert.deepEqual(endOf(ended("install", done, "core"), state(READY)).lines, []);
	// The wizard has not finished the database: "the server is installed" would not be true.
	const half = endOf(ended("install", done, "core"), state(READY, { blocking: ["database", "bots"] }));
	assert.equal(half.title, "setup.unfinished.install");
	assert.deepEqual(words(half.lines), ["setup.failed.wizardDatabase"]);
	assert.equal(half.retry, false);
	assert.equal(endOf(ended("install", done, "bots"), state(READY)).title, "setup.done.rebuild");
});

test("an update that is done: another version or the same", () => {
	assert.equal(endOf(ended("update", { kind: "done", changed: true }, "bots"), state(READY)).title, "setup.done.update");
	assert.equal(endOf(ended("update", { kind: "done", changed: false }), state(READY)).title, "setup.done.same");
});

test("a failure names the stage and gives the words of the step as they are", () => {
	const failure: StepFailure = { kind: "failed", details: "SETUP 02 FAILED: own words" };
	const install = endOf(ended("install", { kind: "failed", stage: "schema", failure }), state(withStages("schema", "bots")));
	assert.deepEqual([install.title, install.tone, install.stage, install.details, install.retry], ["setup.unfinished.install", "error", "schema", failure.details, true]);
	assert.deepEqual(words(install.lines), ["setup.failed.stage", "setup.failed.goesOn"]);
	const update = endOf(ended("update", { kind: "failed", stage: "download", failure }), state(READY));
	assert.deepEqual(words(update.lines), ["setup.failed.stage", "setup.failed.back", "setup.failed.wizardBack"]);
	for (const kind of ["notStarted", "timedOut", "busy", "closed"] as const) {
		const other = endOf(ended("update", { kind: "failed", stage: "replace", failure: { kind, details: null } }), state(READY));
		assert.equal(other.lines[1]!.word, `setup.failed.${kind}`);
		assert.equal(other.details, null);
	}
	// Everything has come into its place meanwhile: nothing to repeat, and no words about it.
	const over = endOf(ended("install", { kind: "failed", stage: "schema", failure }), state(READY));
	assert.equal(over.retry, false);
	assert.deepEqual(words(over.lines), ["setup.failed.stage"]);
	assert.match(translate("ru", "setup.failed.goesOn"), /«Повторить».*журнале/);
});

test("an update that fell at the bots: the files are new, and nobody puts the old ones back", () => {
	const failure: StepFailure = { kind: "failed", details: "SETUP 09 FAILED" };
	const at = (stage: StageId) => endOf(ended("update", { kind: "failed", stage, failure }), state(READY));
	assert.deepEqual(words(at("bots").lines), ["setup.failed.stage", "setup.failed.botsLeft", "setup.failed.wizardBack"]);
	assert.equal(at("bots").retry, true);
	for (const stage of ["download", "replace"] as const) {
		assert.deepEqual(words(at(stage).lines), ["setup.failed.stage", "setup.failed.back", "setup.failed.wizardBack"], stage);
	}
	// The bots of an installation are no such case.
	assert.deepEqual(words(endOf(ended("install", { kind: "failed", stage: "bots", failure }), state(withStages("bots"))).lines), ["setup.failed.stage", "setup.failed.goesOn"]);
});

test("no file of the step, and the database of the wizard", () => {
	const fell = (kind: StepFailure["kind"], setup: Setup) =>
		endOf(ended("install", { kind: "failed", stage: "database", failure: { kind, details: kind === "noStep" ? "setup\\32_local_db.ps1" : null } }), state(setup));
	// The plan is closed for the same reason: there is no "Repeat", and nothing is said of it.
	const noStep = fell("noStep", shut("noStep"));
	assert.deepEqual([noStep.retry, noStep.details], [false, "setup\\32_local_db.ps1"]);
	assert.deepEqual(words(noStep.lines), ["setup.failed.stage", "setup.installClosed.noStep"]);
	const wizard = fell("wizardDatabase", withStages("schema", "bots"));
	assert.equal(wizard.retry, true);
	assert.deepEqual(words(wizard.lines), ["setup.failed.stage", "setup.failed.wizardDatabase", "setup.failed.goesOn"]);
	// The step as the wizard calls it.
	const { s_db } = JSON.parse(readFileSync(new URL("../../../setup/00_wizard_text.json", import.meta.url), "utf8").replace(/^\uFEFF/, "")).ru;
	assert.equal(s_db, "2. База данных");
	assert.match(translate("ru", "setup.failed.wizardDatabase", { file: "" }), /шаг «База данных»/);
});

test("the new version does not fit the folder: nothing to repeat; it is not known: once more", () => {
	const end = (why: "noLocalDb" | "unknown") => endOf(ended("update", { kind: "notFit", why }), state(READY));
	for (const why of ["noLocalDb", "unknown"] as const) {
		assert.deepEqual([end(why).title, end(why).tone, end(why).stage, end(why).details], ["setup.notBegun.update", "attention", null, null]);
		assert.deepEqual(words(end(why).lines), [`setup.notFit.${why}`]);
		assert.ok(isWordKey(`setup.notFit.${why}`));
	}
	assert.equal(end("noLocalDb").retry, false);
	assert.equal(end("unknown").retry, true);
});

test("what closes the installation leaves the update open", () => {
	for (const why of ["path", "noStep"] as const) {
		const setup = shut(why);
		assert.equal(mayInstall(setup, null), false);
		assert.equal(mayRepeat("install", setup, null, null), false);
		assert.equal(mayUpdate(setup, null, NEWER, null), true);
		assert.equal(mayRepeat("update", setup, null, null), true);
		assert.equal(installClosed(setup), `setup.installClosed.${why}`);
		assert.ok(isWordKey(`setup.installClosed.${why}`));
		// It would not pass by itself: to stop the world for it would be in vain.
		assert.equal(installClosed({ ...setup, closed: "world" }), `setup.installClosed.${why}`);
		assert.equal(endOf(ended("install", { kind: "notAsleep", why: "left" }), state(setup)).retry, false);
		assert.deepEqual(helpOf(state(setup, { blocking: ["core", "database", "bots", "client"] })), {
			installs: [],
			closed: `setup.installClosed.${why}`,
			wizard: ["client"],
		});
	}
	assert.equal(installClosed(READY), null);
	assert.equal(installClosed({ ...READY, closed: "busy" }), "setup.closed.busy");
});

test("the world did not fall asleep: every reason has words, and the work can be asked for again", () => {
	for (const why of ["unknown", "forced", "left", "cancelled", "refused"] as const) {
		const end = endOf(ended("update", { kind: "notAsleep", why }), state(READY));
		assert.equal(end.title, "setup.notBegun.update");
		assert.deepEqual(words(end.lines), [`setup.notAsleep.${why}`]);
		assert.ok(isWordKey(`setup.notAsleep.${why}`));
		assert.equal(end.retry, true);
	}
	assert.equal(endOf(ended("install", { kind: "notAsleep", why: "left" }), state(withStages("bots"))).title, "setup.notBegun.install");
});

test("Home: what the launcher does itself and what is left to the wizard", () => {
	const all = withStages("core", "database", "schema", "bots", "geodata");
	assert.deepEqual(partsOf(all.install.stages), ["core", "database", "bots", "geodata"]);
	assert.deepEqual(partsOf(["schema"]), ["database"]);
	const blocking: Verdict["blocking"] = ["core", "database", "bots", "client"];
	assert.deepEqual(helpOf(state(all, { action: "install", blocking })), { installs: ["core", "database", "bots", "geodata"], closed: null, wizard: ["client"] });
	// It would, but not now.
	assert.deepEqual(helpOf(state({ ...all, closed: "busy" }, { blocking })), { installs: [], closed: "setup.closed.busy", wizard: ["client"] });
	// The launcher cannot help: the words about the wizard, as before.
	assert.deepEqual(helpOf(state({ ...READY, closed: "busy" }, { blocking: ["client"] })), { installs: [], closed: null, wizard: ["client"] });
	assert.deepEqual(helpOf(state(null, { blocking })), { installs: [], closed: null, wizard: blocking });
	// A database the plan does not name is not "in place".
	assert.deepEqual(serverBeyondPlan(state(withStages("bots"), { blocking: ["database", "bots", "client"] })), ["database"]);
	assert.deepEqual(serverBeyondPlan(state(READY)), []);
});

test("the geodata: only what the launcher cannot put in place itself needs words", () => {
	const hint = (geodata: Setup["install"]["geodata"]) => geodataHint({ stages: [], seconds: 0, geodata, closed: null });
	assert.deepEqual([null, "zip", "none", "packed", "l2d"].map((one) => hint(one as Setup["install"]["geodata"])), [
		null,
		null,
		"setup.geodata.none",
		"setup.geodata.packed",
		"setup.geodata.l2d",
	]);
});

test("the channels: the names of three, and who updates the folder", () => {
	assert.deepEqual(["main", "stage", "dev", "feature/x", "constructor"].map(channelWord), [
		"setup.channel.main",
		"setup.channel.stage",
		"setup.channel.dev",
		"setup.channel.other",
		"setup.channel.other",
	]);
	assert.equal(updatedBy(ON_MAIN), "channel");
	assert.equal(updatedBy({ ...ON_MAIN, branch: "feature/x", channel: false }), "wizard");
	assert.equal(updatedBy({ kind: "zip" }), "pick");
	assert.equal(updatedBy({ kind: "own" }), "wizard");
});

test("the kept answer is good for the same folder only", () => {
	assert.deepEqual(newsOf(ON_MAIN, STORED), { kind: "newer", count: 14, at: STORED.at });
	// Updated since, by the launcher or by the wizard.
	assert.deepEqual(newsOf({ ...ON_MAIN, sha: TIP }, STORED), { kind: "latest", count: null, at: STORED.at });
	// Neither: nobody knows.
	assert.deepEqual(newsOf({ ...ON_MAIN, sha: "c".repeat(40) }, STORED), UNKNOWN);
	assert.deepEqual(newsOf({ ...ON_MAIN, branch: "stage" }, STORED), UNKNOWN);
	assert.deepEqual(newsOf({ kind: "zip" }, STORED), UNKNOWN);
	assert.deepEqual(newsOf(null, STORED), UNKNOWN);
	assert.deepEqual(newsOf(ON_MAIN, null), UNKNOWN);
	assert.equal(newsOf(ON_MAIN, { ...STORED, kind: "noBranch", tip: null }).kind, "noBranch");
});

test("only an answer of GitHub is kept, and a spoiled one is no answer", () => {
	const answer = (kind: UpdateAnswer["kind"]): UpdateAnswer => ({ kind, branch: "main", sha: SHA, tip: TIP, count: null, details: null });
	assert.deepEqual(toStore(answer("newer"), 5), { at: 5, branch: "main", sha: SHA, tip: TIP, kind: "newer", count: null });
	for (const kind of ["noAnswer", "noGit", "closed"] as const) {
		assert.equal(toStore(answer(kind), 5), null, kind);
	}
	assert.equal(toStore({ ...answer("latest"), sha: null }, 5), null);
	assert.deepEqual(readStored(JSON.stringify(STORED)), STORED);
	assert.deepEqual(readStored(JSON.stringify({ ...STORED, count: 0 })), { ...STORED, count: 0 });
	for (const spoiled of [null, "", "{", "null", "7", "[]", "{}", JSON.stringify({ ...STORED, at: "now" }), JSON.stringify({ ...STORED, kind: "noAnswer" }), JSON.stringify({ ...STORED, sha: 1 })]) {
		assert.equal(readStored(spoiled), null, String(spoiled));
	}
});

test("GitHub is asked at the start: switched on, on a channel, six hours after the last try", () => {
	const tried = 1_000_000;
	const now = tried + CHECK_PAUSE_MS;
	assert.equal(CHECK_PAUSE_MS, 21_600_000);
	assert.equal(dueCheck(true, ON_MAIN, null, now), true);
	assert.equal(dueCheck(true, ON_MAIN, tried, now), true);
	assert.equal(dueCheck(true, ON_MAIN, tried, now - 1), false);
	assert.equal(dueCheck(false, ON_MAIN, null, now), false);
	assert.equal(dueCheck(false, ON_MAIN, tried, now), false);
	assert.equal(dueCheck(true, { kind: "zip" }, null, now), false);
	assert.equal(dueCheck(true, { ...ON_MAIN, channel: false }, null, now), false);
	assert.equal(dueCheck(true, null, null, now), false);
	// The clock was put back: the kept time says nothing.
	assert.equal(dueCheck(true, ON_MAIN, tried, tried - 1), true);
	// Zero is a time too.
	assert.equal(dueCheck(true, ON_MAIN, 0, 1), false);
});

test("a try without an answer counts and does not lose the last answer", () => {
	for (const kind of ["latest", "newer", "noBranch", "noAnswer", "noGit"] as const) {
		assert.equal(wasTried(kind), true, kind);
	}
	// Nobody was asked.
	assert.equal(wasTried("closed"), false);
	assert.deepEqual([null, "", "x", "-5", "1.5", "0", "1782000000000"].map(readTried), [null, null, null, null, null, 0, 1_782_000_000_000]);
	// The time and the answer are kept apart: an answer is written over only by an answer.
	const hook = readFileSync(new URL("../src/ui/SetupUpdate.tsx", import.meta.url), "utf8");
	assert.match(hook, /if \(wasTried\(answer\.kind\)\) \{\s*saveTried\(now\);\s*\}\s*const next = toStore\(answer, now\);\s*if \(next\) \{\s*saveAnswer\(next\);/);
	assert.match(hook, /dueCheck\(enabled, folder, lastTried\(\), Date\.now\(\)\)/);
});

test("Update: open for news and for what broke off, closed for the latest version", () => {
	const may = (setup: Partial<Setup>, news: News, picked: "main" | null = null) => mayUpdate({ ...READY, ...setup }, null, news, picked);
	assert.equal(may({}, NEWER), true);
	assert.equal(may({}, LATEST), false);
	assert.equal(may({ unfinished: true }, LATEST), true);
	// Without Git or without an answer the step looks for itself.
	assert.equal(may({}, UNKNOWN), true);
	assert.equal(may({}, { ...LATEST, kind: "noBranch" }), false);
	assert.equal(may({ folder: { kind: "zip" } }, UNKNOWN), false);
	assert.equal(may({ folder: { kind: "zip" } }, UNKNOWN, "main"), true);
	assert.equal(may({ folder: { kind: "own" }, unfinished: true }, NEWER), false);
	assert.equal(may({ closed: "world" }, NEWER), false);
	assert.equal(may({ job: JOB }, NEWER), false);
	assert.equal(mayUpdate(READY, "wake", NEWER, null), false);
});

test("Install and Repeat", () => {
	assert.equal(mayInstall(withStages("bots"), null), true);
	assert.equal(mayInstall(withStages("bots"), "install"), false);
	assert.equal(mayInstall({ ...withStages("bots"), closed: "busy" }, null), false);
	assert.equal(mayInstall(READY, null), false);
	// An update that fell after the files were replaced: GitHub says "the latest", and it is to be repeated all the same.
	assert.equal(mayRepeat("update", { ...READY, folder: { ...ON_MAIN, sha: TIP } }, null, null), true);
	assert.equal(mayRepeat("update", { ...READY, folder: { kind: "zip" } }, null, null), false);
	assert.equal(mayRepeat("install", withStages("bots"), null, null), true);
});

test("what goes to the core: the channel only for an archive, the consent as it was given", () => {
	assert.deepEqual(orderOf("install", READY, "stage", true), { kind: "install", sleep: true });
	assert.deepEqual(orderOf("update", READY, "stage", false), { kind: "update", sleep: false, channel: null });
	assert.deepEqual(orderOf("update", { ...READY, folder: { kind: "zip" } }, "stage", false), { kind: "update", sleep: false, channel: "stage" });
});

test("the question about the sleep names what comes after it", () => {
	assert.equal(consentOf("update", READY).title, "setup.ask.update");
	assert.equal(consentOf("install", withStages("bots")).title, "setup.ask.rebuild");
	assert.deepEqual(consentOf("install", withStages("core", "bots")), {
		title: "setup.ask.install",
		go: "setup.ask.install.go",
		lines: ["setup.ask.saved", "setup.ask.after"],
	});
	for (const kind of ["install", "update"] as const) {
		const { title, go } = consentOf(kind, withStages("bots"));
		assert.ok(isWordKey(title) && isWordKey(go));
	}
});

test("the news on Home: a new version for a folder the launcher updates, and not in the middle of the work", () => {
	assert.equal(offersUpdate(READY, NEWER), true);
	assert.equal(offersUpdate(READY, LATEST), false);
	assert.equal(offersUpdate({ ...READY, job: JOB }, NEWER), false);
	assert.equal(offersUpdate({ ...READY, folder: { kind: "own" } }, NEWER), false);
	assert.equal(offersUpdate(null, NEWER), false);
});

test("before the window closes: what happens to the work without the launcher", () => {
	const at = (kind: JobKind, phase: PhaseId) => closingJob({ kind, now: { phase, bytes: null, total: null, slow: false } });
	assert.deepEqual(at("install", "build"), { title: "close.install.title", text: ["close.install.goes"] });
	assert.deepEqual(at("update", "asleep"), { title: "close.update.title", text: ["close.update.asleep", "close.stopping.followed"] });
	assert.deepEqual(at("update", "compile"), { title: "close.update.title", text: ["close.update.goes"] });
	assert.deepEqual(at("install", "asleep").text[0], "close.install.asleep");
	// The look comes before the sleep: the world is not touched yet.
	assert.deepEqual(at("update", "look"), { title: "close.update.title", text: ["close.update.look"] });
	// To put the world to sleep and to close is not offered in the middle of the work.
	const question = readFileSync(new URL("../src/ui/CloseQuestion.tsx", import.meta.url), "utf8");
	assert.match(question, /more=\{!state\?\.setup\?\.job && offersSleep/);
});

test("every stage, state and phase of the core has words", () => {
	// By hand: a word that is made of a name is seen neither by tsc nor by the test of the unused words.
	const stages: Record<StageId, true> = { look: true, asleep: true, download: true, replace: true, core: true, database: true, schema: true, bots: true, geodata: true };
	const states: Record<StageView["state"], true> = { waiting: true, running: true, done: true, skipped: true, failed: true };
	const phases: Record<PhaseId, true> = {
		look: true,
		asleep: true,
		checks: true,
		git: true,
		java: true,
		ant: true,
		mobius: true,
		build: true,
		dbDownload: true,
		dbUnpack: true,
		dbMake: true,
		unpackServer: true,
		dbRoot: true,
		dbImport: true,
		sources: true,
		hooks: true,
		compile: true,
		deploy: true,
		rules: true,
		geodata: true,
		fetch: true,
		snapshot: true,
		check: true,
	};
	const names = (start: string) => Object.keys(setupRu).filter((key) => key.startsWith(start)).map((key) => key.slice(start.length)).sort();
	assert.deepEqual(names("setup.stage."), Object.keys(stages).sort());
	assert.deepEqual(names("setup.state."), Object.keys(states).sort());
	assert.deepEqual(names("setup.phase."), Object.keys(phases).sort());
	assert.deepEqual(names("setup.closed."), ["busy", "unknown", "world"]);
	assert.deepEqual(names("setup.installClosed."), ["noStep", "path"]);
	assert.deepEqual(names("setup.notFit."), ["noLocalDb", "unknown"]);
	assert.deepEqual(Object.keys(setupEn).sort(), Object.keys(setupRu).sort());
});

test("the words are for a beginner", () => {
	for (const [key, text] of Object.entries(setupRu)) {
		assert.doesNotMatch(text, /репозитор|коммит|ветк/i, key);
	}
	for (const [key, text] of Object.entries(setupEn)) {
		assert.doesNotMatch(text, /repositor|commit|branch/i, key);
	}
});
