// The bots that settle the world: how many, how fast, what comes out of it, what is ordered and why it was refused. The order is written by
// step 39 and taken by the server (ADR-2015); the core checks only the bounds of the numbers, the paces and the time are counted here.
// No DOM and no React here: tests\population.test.ts runs it.
import { elsewhere } from "./aside";
import type { WordKey } from "./i18n";
import type { Busy, JobEnd, Order, ProjectState, Setup, StageId, StepFailure } from "./project";
import type { Line } from "./sleep";

/** What is ordered: bots - all of them, first - at once when the player enters, wave - the most in one wave, pause - minutes between two. */
export interface Waves {
	bots: number;
	first: number;
	wave: number;
	pause: number;
}

/** src-tauri\src\population*.rs */
export interface PopulationView {
	state:
		/** No bots: the order can be made. The world may never have worked yet. */
		| { kind: "empty" }
		/** A world of before this version: nobody has counted its bots. It has to work once. */
		| { kind: "unknown" }
		/** The world works, but its server is of an older build and does not read the orders. */
		| { kind: "oldBuild" }
		/** Placed, and the server has not read it yet. */
		| { kind: "ordered"; order: Waves }
		/** Read; waits for the first live player. */
		| { kind: "waiting"; order: Waves }
		/** end - unix time in milliseconds; ours - ordered from here; false - by the administrator in the game. */
		| { kind: "goes"; created: number; all: number; end: number; ours: boolean }
		/** The stop or the cancel is placed and not read yet. */
		| { kind: "stopping" }
		| { kind: "settled"; bots: number };
	/** Why the server did not take the last order made here. */
	refused: "format" | "numbers" | "bots" | "late" | "gm" | null;
	/** About how many bots the memory of the server carries; null - not known. */
	most: number | null;
	work: "order" | "cancel" | null;
	/** details - the words of step 39. */
	failure: StepFailure | null;
	/** noStep - this version of the project cannot do it: nothing is said of it. */
	locked: "noStep" | "notInstalled" | "updating" | null;
}

/** The numbers of bots that are offered, as far as the memory of the server carries them. */
export const BOTS: readonly number[] = [30, 60, 100, 150, 200, 300, 500];
const USUAL_BOTS = 60;
/** So many are offered at the most while nobody knows the memory: a new server carries them. */
const UNKNOWN_MOST = 150;

export const PACES = ["fast", "usual", "smooth", "own"] as const;
export type Pace = (typeof PACES)[number];

type Numbers = readonly [first: number, wave: number, pause: number];
const TABLE: readonly { bots: number; fast: Numbers; usual: Numbers; smooth: Numbers }[] = [
	{ bots: 30, fast: [30, 5, 2], usual: [15, 3, 15], smooth: [5, 2, 15] },
	{ bots: 60, fast: [30, 8, 4], usual: [15, 4, 7], smooth: [5, 3, 9] },
	{ bots: 100, fast: [30, 12, 3], usual: [15, 6, 5], smooth: [5, 3, 5] },
	{ bots: 150, fast: [30, 20, 3], usual: [15, 8, 4], smooth: [5, 4, 4] },
	{ bots: 200, fast: [30, 20, 2], usual: [15, 8, 3], smooth: [5, 4, 3] },
	{ bots: 300, fast: [30, 20, 2], usual: [15, 12, 3], smooth: [5, 4, 2] },
	{ bots: 500, fast: [50, 20, 2], usual: [15, 20, 3], smooth: [5, 10, 3] },
];

export const FIELDS = ["first", "wave", "pause"] as const;
export type Field = (typeof FIELDS)[number];
/** The same bounds are in step 39 and in the server. Nobody at once is a choice too. */
export const LIMITS: Record<Field, { min: number; max: number }> = {
	first: { min: 0, max: 50 },
	wave: { min: 1, max: 20 },
	pause: { min: 1, max: 60 },
};

/** What the player has chosen; own - his numbers as he types them, null - he has not touched them: they are those of "usual". */
export interface Choice {
	/** null - he has not chosen: the usual number, or the most the memory carries. */
	bots: number | null;
	pace: Pace;
	own: Record<Field, string> | null;
}

export const FIRST_CHOICE: Choice = { bots: null, pace: "usual", own: null };

const CHOICE_KEY = "l2sp.withPopulation";
const OFF = "off";

/** The bots come with the server unless the player said no. */
export function storedPopulationChoice(): boolean {
	return localStorage.getItem(CHOICE_KEY) !== OFF;
}

export function savePopulationChoice(takes: boolean): void {
	if (takes) {
		localStorage.removeItem(CHOICE_KEY);
	} else {
		localStorage.setItem(CHOICE_KEY, OFF);
	}
}

/** The memory of the server carries so many; nobody knows - it does. */
function carries(bots: number, most: number | null): boolean {
	return most === null || bots <= most;
}

function offered(most: number | null): number[] {
	return BOTS.filter((count) => count <= (most ?? UNKNOWN_MOST));
}

/** Some of the numbers are not shown: the memory of the server does not carry them. */
export function isShort(most: number | null): most is number {
	return BOTS.some((count) => !carries(count, most));
}

/** The number of bots that is chosen now; null - the memory carries none of those offered. */
export function botsOf({ bots }: Choice, most: number | null): number | null {
	if (bots !== null && carries(bots, most)) {
		return bots;
	}
	const near = offered(most).filter((count) => count <= (bots ?? USUAL_BOTS));
	return near.at(-1) ?? null;
}

/** The numbers to choose from: only what the memory carries. One that was ordered past them stands among them. */
export function counts({ bots }: Choice, most: number | null): number[] {
	const numbers = offered(most);
	return bots === null || numbers.includes(bots) || !carries(bots, most) ? numbers : [...numbers, bots].sort((a, b) => a - b);
}

function waves(bots: number, [first, wave, pause]: Numbers): Waves {
	return { bots, first, wave, pause };
}

/** The numbers of a pace; of a number of bots that is not in the table - by the next one in it. */
export function paced(bots: number, pace: Exclude<Pace, "own">): Waves {
	const row = TABLE.find((one) => bots <= one.bots) ?? TABLE[TABLE.length - 1]!;
	return waves(bots, row[pace]);
}

/** What stands in the three fields. */
export function fieldsOf({ own }: Choice, bots: number): Record<Field, string> {
	const { first, wave, pause } = paced(bots, "usual");
	return own ?? { first: String(first), wave: String(wave), pause: String(pause) };
}

/** null - it is not a whole number of these bounds. Zero is a number. */
export function numberOf(field: Field, typed: string): number | null {
	const plain = typed.trim();
	const { min, max } = LIMITS[field];
	const number = /^\d{1,4}$/.test(plain) ? Number(plain) : NaN;
	return number >= min && number <= max ? number : null;
}

/** What would be ordered; null - a number of the player is wrong, or the memory carries nobody. */
export function wavesOf(choice: Choice, most: number | null): Waves | null {
	const bots = botsOf(choice, most);
	if (bots === null) {
		return null;
	}
	if (choice.pace !== "own") {
		return paced(bots, choice.pace);
	}
	const typed = fieldsOf(choice, bots);
	const [first, wave, pause] = FIELDS.map((field) => numberOf(field, typed[field]));
	return first == null || wave == null || pause == null ? null : { bots, first, wave, pause };
}

/** The choice an order was made of, for "Change". */
export function choiceOf(order: Waves): Choice {
	const { bots, first, wave, pause } = order;
	const same = (["usual", "fast", "smooth"] as const).find((pace) => {
		const one = paced(bots, pace);
		return one.first === first && one.wave === wave && one.pause === pause;
	});
	return { bots, pace: same ?? "own", own: same ? null : { first: String(first), wave: String(wave), pause: String(pause) } };
}

/** What "Setup" begins with: what the player has chosen on the page, or what he ordered with the installation that broke off, or the usual. */
export function installChoice(chosen: Choice | null, setup: Pick<Setup, "last"> | null): Choice {
	const ordered = setup?.last?.population;
	return chosen ?? (ordered ? choiceOf(ordered) : FIRST_CHOICE);
}

/** How many waves bring `rest` bots, at random from one to `wave` in each: the same formula is in AiPopulation.java, and
 * tools\population_test\waves_table.txt holds the two together. */
export function wavesFor(rest: number, wave: number): number {
	return Math.ceil((2 * rest) / (wave + 1));
}

/** A bot of the first wave comes in about so many seconds. */
const BOT_SECONDS = 2;

/** About how many minutes the whole order takes from the first entry. */
export function minutesOf({ bots, first, wave, pause }: Waves): number {
	const now = Math.min(first, bots - 1);
	return (wavesFor(bots - now, wave) - 1) * pause + (now * BOT_SECONDS) / 60;
}

export interface Span {
	word: WordKey;
	args: Record<string, number>;
}

const FORMS: Partial<Record<Intl.LDMLPluralRule, "one" | "few">> = { one: "one", few: "few" };

function counted(unit: "minutes" | "hours", count: number, lang: "ru" | "en"): Span {
	const form = FORMS[new Intl.PluralRules(lang).select(count)] ?? "many";
	return { word: `population.${unit}.${form}`, args: { count } };
}

/** The time in words, roughly, as the waves are: to 5 minutes in the first hour, to 15 after it. */
export function spanOf(minutes: number, lang: "ru" | "en"): Span[] {
	const to = (step: number) => Math.round(minutes / step) * step;
	const rough = minutes < 10 ? Math.max(1, Math.round(minutes)) : minutes < 57.5 ? to(5) : to(15);
	const [hours, rest] = [Math.floor(rough / 60), rough % 60];
	return [...(hours > 0 ? [counted("hours", hours, lang)] : []), ...(rest > 0 ? [counted("minutes", rest, lang)] : [])];
}

/** How they come, in one line. */
export function howOf({ bots, first, wave, pause }: Waves): { word: WordKey; args: Record<string, number> } {
	if (first >= bots - 1) {
		return { word: "population.how.once", args: {} };
	}
	return first === 0 ? { word: "population.how.waves", args: { wave, pause } } : { word: "population.how", args: { first, wave, pause } };
}

/** What step 39 says in English, and the same for the player. tests\population.test.ts looks them up in the step. */
export const REASONS = [
	["the server is not set up", "population.reason.notSetUp"],
	["the bots are of an older build", "population.reason.oldBuild"],
	["the world is being changed", "population.reason.changes"],
	["the numbers are out of range", "population.reason.numbers"],
	["step 39 already runs", "population.reason.runs"],
] as const satisfies readonly (readonly [string, WordKey])[];

/** null - these words are not known: only what the step says is shown. */
export function populationReason({ kind, details }: StepFailure): WordKey | null {
	if (kind === "noStep") {
		return null;
	}
	return kind === "failed" ? (REASONS.find(([said]) => details?.includes(said))?.[1] ?? null) : `population.failed.${kind === "timedOut" || kind === "busy" || kind === "closed" ? kind : "notStarted"}`;
}

/** The installation came to its end without the order: the world is ready all the same. */
export function notPlaced(also: JobEnd["also"][number]): { stage: StageId; lines: Line[]; details: string | null } {
	const reason = populationReason(also.failure);
	return { stage: also.stage, lines: [{ word: "population.notPlaced", tone: "attention" }, ...(reason ? [{ word: reason, tone: "attention" } as const] : [])], details: also.failure.details };
}

/** Whether "Install" offers to settle the world too. */
export function offersPopulation(setup: Setup, view: PopulationView | null): boolean {
	return view !== null && view.locked !== "noStep" && view.state.kind === "empty" && setup.install.stages.length > 0 && setup.install.closed === null && elsewhere(setup) === null;
}

/** What "Install" orders with the server. wrong - the tick is on, and a number of the player is wrong: nothing is begun with it. */
export function withInstall(setup: Setup, view: PopulationView | null, takes: boolean, choice: Choice): { waves: Waves | null; wrong: boolean } {
	const most = view?.most ?? null;
	if (!offersPopulation(setup, view) || !takes || botsOf(choice, most) === null) {
		return { waves: null, wrong: false };
	}
	const order = wavesOf(choice, most);
	return { waves: order, wrong: order === null };
}

/** The arguments of a command: the numbers of an order go to the core one by one. */
export function argsOf(order: Order): Record<string, unknown> {
	const { kind, ...args } = order;
	return kind === "orderPopulation" && "waves" in args ? { ...args.waves } : args;
}

export interface PopulationButton {
	/** choose and change open the window of the choice, stop - the question. */
	act: "choose" | "change" | "cancel" | "stop";
	word: WordKey;
}

export interface PopulationShown {
	/** What is ordered. */
	order: Waves | null;
	lines: Line[];
	/** The words of step 39 or of Windows as they are. */
	details: string | null;
	buttons: PopulationButton[];
	/** wait - an order is being written; lock - `lines` say why; closed - another press is on its way. */
	mark: "wait" | "lock" | "closed" | null;
}

type Seen = Pick<ProjectState, "population" | "setup"> & { verdict: Pick<ProjectState["verdict"], "ready" | "world"> };

const CHOOSE: PopulationButton = { act: "choose", word: "population.go" };
const ORDERED: PopulationButton[] = [{ act: "change", word: "population.change" }, { act: "cancel", word: "population.cancel" }];

/** What Home says of the bots of the world; null - nothing: there is no server yet, this version cannot do it, or the world is settled. */
export function homePopulation(state: Seen, busy: Busy | null, refused: { details: string } | null = null, pressed: StepFailure | null = null): PopulationShown | null {
	const { population, setup, verdict } = state;
	if (!population || !verdict.ready || population.locked === "noStep" || population.locked === "notInstalled" || (setup?.job && !setup.job.background)) {
		return null;
	}
	const { state: now, work, locked } = population;
	const awake = verdict.world === "running";
	const writes = work ?? (busy === "orderPopulation" ? "order" : busy === "cancelPopulation" ? "cancel" : null);
	const failure = writes ? null : (pressed ?? population.failure);
	const lines: Line[] = [];
	let order: Waves | null = null;
	let buttons: PopulationButton[] = [];
	switch (now.kind) {
		case "settled":
			return null;
		case "empty":
			lines.push({ word: "population.empty", tone: "quiet" });
			buttons = [CHOOSE];
			break;
		case "unknown":
			return { order, lines: [{ word: "population.unknown", tone: "quiet" }], details: null, buttons, mark: null };
		case "oldBuild":
			return { order, lines: [{ word: "population.oldBuild", tone: "attention" }], details: null, buttons, mark: null };
		case "ordered":
		case "waiting":
			order = now.order;
			lines.push({ word: !awake ? "population.waits.world" : now.kind === "ordered" ? "population.waits.server" : "population.waits.player", tone: "quiet" });
			buttons = ORDERED;
			break;
		case "goes":
			lines.push({ word: "population.goes", args: { created: now.created, all: now.all }, tone: "ok" });
			if (!awake) {
				lines.push({ word: "population.goes.asleep", tone: "quiet" });
			}
			if (now.ours) {
				buttons = [{ act: "stop", word: "population.stop" }];
			} else {
				lines.push({ word: "population.goes.gm", tone: "quiet" });
			}
			break;
		case "stopping":
			lines.push({ word: awake ? "population.stopping" : "population.stopping.asleep", tone: "quiet" });
			break;
	}
	if (writes) {
		lines.push({ word: `population.writes.${writes}`, tone: "attention" });
		return { order, lines, details: null, buttons, mark: "wait" };
	}
	if (failure || refused) {
		const reason = failure && populationReason(failure);
		lines.push({ word: "population.failed", tone: "attention" }, ...(reason ? [{ word: reason, tone: "attention" } as const] : []));
	} else if (population.refused) {
		lines.push({ word: `population.refused.${population.refused}`, tone: "attention" });
	}
	if (locked === "updating") {
		lines.push({ word: "population.locked.updating", tone: "quiet" });
	}
	return { order, lines, details: refused?.details ?? failure?.details ?? null, buttons, mark: locked ? "lock" : busy ? "closed" : null };
}

/** The window of the choice is of use: the world can still take an order. */
export function mayOrder(view: PopulationView | null): boolean {
	const kind = view?.state.kind;
	return kind === "empty" || kind === "ordered" || kind === "waiting";
}
