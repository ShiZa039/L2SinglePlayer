// Setting up the server and updating the project in words and buttons: the course of the work, how it ended, the news from GitHub.
// What is true is decided by the core (src-tauri\src\setup*.rs). No DOM and no React here: tests\setup.test.ts runs it.
import type { WordKey } from "./i18n";
import type { Busy, ComponentId, Folder, InstallPlan, Job, JobEnd, JobKind, Order, ProjectState, Setup, StageId, StageView, UpdateAnswer } from "./project";
import type { Line } from "./sleep";

/** 1:05, 12:40, 1:02:05. */
export function clock(seconds: number): string {
	const whole = Math.max(0, Math.floor(seconds));
	const two = (part: number) => String(part).padStart(2, "0");
	const hours = Math.floor(whole / 3600);
	const minutes = Math.floor(whole / 60) % 60;
	return hours > 0 ? `${hours}:${two(minutes)}:${two(whole % 60)}` : `${minutes}:${two(whole % 60)}`;
}

const MB = 2 ** 20;

/** As the browsers and Windows count them. */
export function megabytes(bytes: number): number {
	return Math.round(bytes / MB);
}

/** Up: "about 10 minutes" for nine and a bit. */
export function wholeMinutes(seconds: number): number {
	return Math.max(1, Math.ceil(seconds / 60));
}

/** Down, so that 100 is said only of what is over. */
export function wholePercent(percent: number): number {
	return Math.min(100, Math.max(0, Math.floor(percent)));
}

/** Only the module of the bots is built anew: the server itself is in place. */
export function isRebuild(stages: readonly StageId[]): boolean {
	const own = stages.filter((id) => id !== "asleep");
	return own.length === 1 && own[0] === "bots";
}

/** What goes on, in the title of the card. */
export function jobTitle(kind: JobKind, stages: readonly StageView[]): "setup.job.update" | "setup.job.rebuild" | "setup.job.install" {
	return kind === "update" ? "setup.job.update" : isRebuild(stages.map(({ id }) => id)) ? "setup.job.rebuild" : "setup.job.install";
}

export interface Loaded {
	word: "setup.loadedOf" | "setup.loaded";
	args: { done: number; total?: number };
}

/** How much of the file is here; null - nothing is downloaded, or it is not known yet. */
export function loadedOf({ bytes, total }: Pick<Job["now"], "bytes" | "total">): Loaded | null {
	if (bytes === null) {
		return null;
	}
	const done = megabytes(bytes);
	return total === null ? { word: "setup.loaded", args: { done } } : { word: "setup.loadedOf", args: { done, total: megabytes(total) } };
}

export interface End {
	title: WordKey;
	/** Of the title. */
	tone: "ok" | "attention" | "error";
	/** The places {stage}, {version} and {file} are filled by the page. */
	lines: Line[];
	stage: StageId | null;
	/** The words of the step or of Windows as they are. */
	details: string | null;
	/** The same can be asked for once more. */
	retry: boolean;
}

/** What the launcher does not set up itself. */
function leftToWizard({ verdict }: Pick<ProjectState, "verdict">): Line[] {
	const lines: Line[] = [];
	if (verdict.blocking.includes("client")) {
		lines.push({ word: "setup.left.client", tone: "attention" });
	}
	if (verdict.remarks.includes("llm")) {
		lines.push({ word: "setup.left.llm", tone: "quiet" });
	}
	return lines;
}

/** Whether the same can be asked for once more: there is what to do, and what stood in the way may have gone. */
export function offersRepeat({ kind, result }: JobEnd, setup: Setup | null): boolean {
	if (result.kind === "done") {
		return false;
	}
	if (kind === "install") {
		// The card "Server" says why the plan cannot be done here.
		return setup !== null && setup.install.stages.length > 0 && setup.install.closed === null;
	}
	// Until the channel has another version, the answer will be the same.
	return !(result.kind === "notFit" && result.why === "noLocalDb");
}

/** How the last work of this run of the launcher ended. */
export function endOf(last: JobEnd, state: Pick<ProjectState, "verdict" | "setup">): End {
	const { kind, result, stages } = last;
	const install = kind === "install";
	if (result.kind === "done") {
		// All that the launcher can do here is done, and without the database there is no server yet.
		if (install && serverBeyondPlan(state).includes("database")) {
			return { title: "setup.unfinished.install", tone: "attention", lines: [{ word: "setup.failed.wizardDatabase", tone: "attention" }], stage: null, details: null, retry: false };
		}
		const title = install ? (isRebuild(stages.map(({ id }) => id)) ? "setup.done.rebuild" : "setup.done.install") : result.changed ? "setup.done.update" : "setup.done.same";
		const lines: Line[] = install ? leftToWizard(state) : [{ word: "setup.done.version", tone: "quiet" }];
		return { title, tone: "ok", lines, stage: null, details: null, retry: false };
	}
	const retry = offersRepeat(last, state.setup);
	const title = install ? "setup.unfinished.install" : "setup.unfinished.update";
	if (result.kind !== "failed") {
		return {
			title: install ? "setup.notBegun.install" : "setup.notBegun.update",
			tone: "attention",
			lines: [{ word: result.kind === "notFit" ? `setup.notFit.${result.why}` : `setup.notAsleep.${result.why}`, tone: "attention" }],
			stage: null,
			details: null,
			retry,
		};
	}
	const { failure, stage } = result;
	const lines: Line[] = [{ word: "setup.failed.stage", tone: "error" }];
	if (failure.kind === "noStep") {
		lines.push({ word: "setup.installClosed.noStep", tone: "attention" });
	} else if (failure.kind !== "failed") {
		lines.push({ word: `setup.failed.${failure.kind}`, tone: "attention" });
	}
	if (!install) {
		// By the stage of the bots the files are new already, and nobody puts the old ones back.
		lines.push({ word: stage === "bots" ? "setup.failed.botsLeft" : "setup.failed.back", tone: "quiet" }, { word: "setup.failed.wizardBack", tone: "quiet" });
	} else if (retry) {
		lines.push({ word: "setup.failed.goesOn", tone: "quiet" });
	}
	return { title, tone: "error", lines, stage, details: failure.details, retry };
}

/** The parts of the server as the other pages call them: the database is made in two stages. */
export function partsOf(stages: readonly StageId[]): ("core" | "database" | "bots" | "geodata")[] {
	const parts = { core: ["core"], database: ["database", "schema"], bots: ["bots"], geodata: ["geodata"] } as const satisfies Record<string, readonly StageId[]>;
	return (["core", "database", "bots", "geodata"] as const).filter((part) => parts[part].some((id) => stages.includes(id)));
}

/** Why "Install" is closed; null - it is not. What will not pass by itself goes first: to stop the world for it would be in vain. */
export function installClosed({ closed, install }: Setup): WordKey | null {
	return install.closed ? `setup.installClosed.${install.closed}` : closed && `setup.closed.${closed}`;
}

export interface Help {
	/** The launcher sets these up itself. */
	installs: ComponentId[];
	/** It would, but not now: why. */
	closed: WordKey | null;
	/** These are for the wizard. */
	wizard: ComponentId[];
}

/** What closes the start of the world and is not in the plan of the launcher. */
function beyondPlan({ verdict, setup }: Pick<ProjectState, "verdict" | "setup">): ComponentId[] {
	const parts: ComponentId[] = partsOf(setup?.install.stages ?? []);
	return verdict.blocking.filter((id) => !parts.includes(id));
}

/** The same of the server alone: the game itself (the client) has words of its own. */
export function serverBeyondPlan(state: Pick<ProjectState, "verdict" | "setup">): ComponentId[] {
	return beyondPlan(state).filter((id) => id !== "client");
}

/** What to do about a world that is not set up to the end (Home). */
export function helpOf({ verdict, setup }: Pick<ProjectState, "verdict" | "setup">): Help {
	const others = beyondPlan({ verdict, setup });
	if (verdict.action === "install") {
		return { installs: partsOf(setup?.install.stages ?? []), closed: null, wizard: others };
	}
	const closed = setup && installClosed(setup);
	return closed && others.length < verdict.blocking.length ? { installs: [], closed, wizard: others } : { installs: [], closed: null, wizard: verdict.blocking };
}

/** What to do with the geodata by hand; null - it is in place, or the launcher puts it there itself. */
export function geodataHint({ geodata }: InstallPlan): "setup.geodata.none" | "setup.geodata.packed" | "setup.geodata.l2d" | null {
	return geodata === null || geodata === "zip" ? null : `setup.geodata.${geodata}`;
}

export type Channel = "main" | "stage";
/** An archive says nothing of the channel it came from. */
export const ZIP_CHANNELS: readonly Channel[] = ["main", "stage"];

const CHANNELS: Record<string, "setup.channel.main" | "setup.channel.stage" | "setup.channel.dev" | undefined> = {
	main: "setup.channel.main",
	stage: "setup.channel.stage",
	dev: "setup.channel.dev",
};

export function channelWord(branch: string): "setup.channel.main" | "setup.channel.stage" | "setup.channel.dev" | "setup.channel.other" {
	return (Object.hasOwn(CHANNELS, branch) && CHANNELS[branch]) || "setup.channel.other";
}

/** Who updates this folder: the launcher from its channel, the launcher from the channel picked by the player, or only the wizard. */
export function updatedBy(folder: Folder): "channel" | "pick" | "wizard" {
	return folder.kind === "zip" ? "pick" : folder.kind === "git" && folder.channel ? "channel" : "wizard";
}

/** The last answer of GitHub, kept between the runs of the launcher. */
export interface Stored {
	/** Date.now() of it. */
	at: number;
	branch: string;
	sha: string;
	tip: string | null;
	kind: "latest" | "newer" | "noBranch";
	count: number | null;
}

/** null - GitHub said nothing: there is nothing to keep. */
export function toStore({ kind, branch, sha, tip, count }: UpdateAnswer, at: number): Stored | null {
	const answered = kind === "latest" || kind === "newer" || kind === "noBranch";
	return answered && branch !== null && sha !== null ? { at, branch, sha, tip, kind, count } : null;
}

export type News = { kind: "unknown" } | { kind: "latest" | "newer" | "noBranch"; count: number | null; at: number };

/** What the kept answer says of the folder as it is now: it may have been updated since, or stand on another channel. */
export function newsOf(folder: Folder | null, stored: Stored | null): News {
	if (folder?.kind !== "git" || !stored || stored.branch !== folder.branch) {
		return { kind: "unknown" };
	}
	const { at, count, kind } = stored;
	if (folder.sha === stored.tip) {
		return { kind: "latest", count: null, at };
	}
	return folder.sha === stored.sha ? { kind, count, at } : { kind: "unknown" };
}

/** GitHub is asked at the start not more often than this. */
export const CHECK_PAUSE_MS = 6 * 3_600_000;

/** An answer, or its want, counts as a try; "closed" does not: nobody was asked. */
export function wasTried(kind: UpdateAnswer["kind"]): boolean {
	return kind !== "closed";
}

/** Whether the launcher asks GitHub by itself at its start. `tried` - when it was asked last, whether it answered or not. */
export function dueCheck(enabled: boolean, folder: Folder | null, tried: number | null, now: number): boolean {
	const passed = tried === null ? Number.POSITIVE_INFINITY : now - tried;
	// A time ahead of the clock: the clock was put back.
	return enabled && folder !== null && updatedBy(folder) === "channel" && (passed < 0 || passed >= CHECK_PAUSE_MS);
}

const ANSWER_KEY = "l2sp.update";
const TRIED_KEY = "l2sp.updateTried";
const CHECKS_KEY = "l2sp.updateCheck";
const OFF = "off";

const isText = (value: unknown): value is string => typeof value === "string";
const isNumber = (value: unknown): value is number => typeof value === "number" && Number.isFinite(value);

/** null - there is none, or it is spoiled. */
export function readStored(text: string | null): Stored | null {
	let kept: Partial<Record<keyof Stored, unknown>> | null;
	try {
		kept = JSON.parse(text ?? "null");
	} catch {
		return null;
	}
	const { at, branch, sha, tip, kind, count } = kept ?? {};
	const known = kind === "latest" || kind === "newer" || kind === "noBranch";
	if (!isNumber(at) || !isText(branch) || !isText(sha) || !known) {
		return null;
	}
	return { at, branch, sha, tip: isText(tip) ? tip : null, kind, count: isNumber(count) ? count : null };
}

export function storedAnswer(): Stored | null {
	return readStored(localStorage.getItem(ANSWER_KEY));
}

export function saveAnswer(stored: Stored): void {
	localStorage.setItem(ANSWER_KEY, JSON.stringify(stored));
}

/** null - there was none, or it is spoiled. */
export function readTried(text: string | null): number | null {
	return text !== null && /^\d+$/.test(text) ? Number(text) : null;
}

export function lastTried(): number | null {
	return readTried(localStorage.getItem(TRIED_KEY));
}

export function saveTried(at: number): void {
	localStorage.setItem(TRIED_KEY, String(at));
}

export function checksUpdates(): boolean {
	return localStorage.getItem(CHECKS_KEY) !== OFF;
}

export function saveChecksUpdates(checks: boolean): void {
	if (checks) {
		localStorage.removeItem(CHECKS_KEY);
	} else {
		localStorage.setItem(CHECKS_KEY, OFF);
	}
}

/** "There is an update" on Home. */
export function offersUpdate(setup: Setup | null, news: News): boolean {
	return setup !== null && setup.job === null && updatedBy(setup.folder) === "channel" && news.kind === "newer";
}

/** Nothing stands in the way of any work. */
function free(setup: Setup, busy: Busy | null): boolean {
	return setup.job === null && setup.closed === null && busy === null;
}

export function mayInstall(setup: Setup, busy: Busy | null): boolean {
	return free(setup, busy) && setup.install.closed === null && setup.install.stages.length > 0;
}

/** Without news the button works too: the step looks for itself. */
export function mayUpdate(setup: Setup, busy: Busy | null, news: News, picked: Channel | null): boolean {
	const by = updatedBy(setup.folder);
	const wanted = by === "pick" ? picked !== null : by === "channel" && (setup.unfinished || (news.kind !== "latest" && news.kind !== "noBranch"));
	return free(setup, busy) && wanted;
}

/** The last work once more. An update that broke off is repeated whatever GitHub says. */
export function mayRepeat(kind: JobKind, setup: Setup, busy: Busy | null, picked: Channel | null): boolean {
	return kind === "install" ? mayInstall(setup, busy) : mayUpdate({ ...setup, unfinished: true }, busy, { kind: "unknown" }, picked);
}

/** `sleep` - the player agreed that the world falls asleep first. */
export function orderOf(kind: JobKind, setup: Setup, picked: Channel | null, sleep: boolean): Order {
	return kind === "install" ? { kind, sleep } : { kind, sleep, channel: setup.folder.kind === "zip" ? picked : null };
}

export interface ConsentWords {
	title: WordKey;
	go: WordKey;
	lines: WordKey[];
}

/** The question before the work while the world is awake. */
export function consentOf(kind: JobKind, setup: Setup): ConsentWords {
	const what = kind === "update" ? "update" : isRebuild(setup.install.stages) ? "rebuild" : "install";
	return { title: `setup.ask.${what}`, go: `setup.ask.${what}.go`, lines: ["setup.ask.saved", "setup.ask.after"] };
}

/** The question before the window closes in the middle of the work. */
export function closingJob({ kind, now }: Pick<Job, "kind" | "now">): { title: WordKey; text: WordKey[] } {
	const install = kind === "install";
	const title = install ? "close.install.title" : "close.update.title";
	if (now.phase === "look") {
		return { title, text: ["close.update.look"] };
	}
	if (now.phase === "asleep") {
		// Without the launcher nobody closes the neighbours of the game server either.
		return { title, text: [install ? "close.install.asleep" : "close.update.asleep", "close.stopping.followed"] };
	}
	return { title, text: [install ? "close.install.goes" : "close.update.goes"] };
}
