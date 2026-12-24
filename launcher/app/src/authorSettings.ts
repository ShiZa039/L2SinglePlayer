// The settings of the bots (life.ini) on the screen "Settings" (ADR-0100, package 2): what the core says of them
// (src-tauri\src\author_settings.rs), when the page asks again, and the pure rules of a row. The core makes the rows ready: their
// kind, bounds and unit; the words are in the dictionaries ("setting.<Key>.*").
// The pure part needs no DOM: tests\authorSettings.test.ts runs it on a clock of its own.
import { useCallback, useEffect, useRef, useState } from "react";
import { Answers, POLL_MS } from "./schedule";

export type ScreenState =
	| "live"
	| "foreign"
	| "notServed"
	| "noSettings"
	| "noAnswer"
	| "notUnderstood"
	| "asleep"
	| "waking"
	| "noFile"
	| "unreadable"
	| "off"
	| "occupied"
	| "silent"
	| "unknown"
	| "noRoot";
export type Kind = "number" | "bool" | "choice" | "text";
/** The tabs of the launcher; "other" - the keys it does not know. */
export type Group = "server" | "botsLife" | "botsEconomy" | "ai" | "other";
export type Unit = "seconds" | "minutes" | "hours" | "hourOfDay" | "perHour" | "perMinute" | "adena" | "percent" | "pixels" | "times";

/** What the server will use: a value out of them is put into them. */
export interface Bounds {
	min: number;
	max: number | null;
	/** The fraction is cut, and nothing goes over 2 147 483 647. */
	integer: boolean;
}

export interface Row {
	key: string;
	/** The launcher has its words for it; otherwise its name and the comment of the server are shown. */
	known: boolean;
	kind: Kind;
	/** As in the file; null - not in the file (the world sleeps). */
	value: string | null;
	/** For "bool": true / false; null - a value of its own. */
	switch: boolean | null;
	/** The comment of the server, for a key the launcher does not know. */
	note: string | null;
	group: Group;
	choices: string[];
	bounds: Bounds | null;
	unit: Unit | null;
}

export interface AuthorSettings {
	state: ScreenState;
	/** Only "live": a change goes to the server. */
	editable: boolean;
	port: number | null;
	occupiedBy: string | null;
	/** The kind of the trouble and the HTTP code, never a body. */
	failure: string | null;
	rows: Row[];
}

export type Outcome =
	| { kind: "saved" }
	/** The words of the server as they are. */
	| { kind: "refused"; text: string }
	| { kind: "unknown" }
	| { kind: "closed" }
	/** The server did not take the connection in time: nothing was sent, a second try may go. */
	| { kind: "notSent" }
	| { kind: "foreign" }
	| { kind: "failed" };

export interface SettingAnswer {
	outcome: Outcome;
	settings: AuthorSettings;
}

/** The commands of the core for the settings (src-tauri\src\main.rs). */
export interface SettingsCore {
	settings: () => Promise<AuthorSettings>;
	setSetting: (key: string, value: string) => Promise<SettingAnswer>;
}

/** The tabs of the author's settings in their order; "other" only when there is a key the launcher does not know. */
export const GROUPS: Group[] = ["server", "botsLife", "botsEconomy", "ai"];

/** The most lines a tab has: more would need a scroll bar (1280 x 800, styles.css ".setting"). */
export const TAB_ROWS = 12;

/** A tab of the author: a group, or a part of it when it has more than TAB_ROWS keys ("Other 1", "Other 2"...). */
export interface AuthorTab {
	id: string;
	group: Group;
	/** From 0. */
	page: number;
	pages: number;
}

/** The four of the author always (before the first answer too), "other" only with a key the launcher does not know. */
export function authorTabs(rows: Row[]): AuthorTab[] {
	const tabs: AuthorTab[] = [];
	for (const group of [...GROUPS, "other" as const]) {
		const count = rows.filter((row) => row.group === group).length;
		const pages = group === "other" ? Math.ceil(count / TAB_ROWS) : Math.max(1, Math.ceil(count / TAB_ROWS));
		for (let page = 0; page < pages; page++) {
			tabs.push({ id: pages > 1 ? `${group}${page + 1}` : group, group, page, pages });
		}
	}
	return tabs;
}

/** The keys of one tab, in the order the core gave them. */
export function rowsOfTab(rows: Row[], tab: AuthorTab): Row[] {
	return rows.filter((row) => row.group === tab.group).slice(tab.page * TAB_ROWS, (tab.page + 1) * TAB_ROWS);
}

const INT_MAX = 2_147_483_647;

/** "1,5", " 2 ", "1e3": as the server reads a number (AiConsole.problem: "," is ".", NaN and infinity are not numbers). */
export function parseNumber(text: string): number | null {
	const plain = text.trim().replace(",", ".");
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(plain)) {
		return null;
	}
	const value = Number(plain);
	return Number.isFinite(value) ? value : null;
}

/** What the server uses of a number it takes (AiLife.readConfig: (int) cuts, then the bounds). */
export function usedNumber(value: number, bounds: Bounds): number {
	let used = bounds.integer ? Math.min(Math.trunc(value), INT_MAX) : value;
	used = Math.max(bounds.min, used);
	return bounds.max === null ? used : Math.min(bounds.max, used);
}

export interface NumberHint {
	/** The server takes it: a number not below 0. */
	ok: boolean;
	/** The server will use another number: out of the bounds or with a fraction it cuts. null - the same. */
	uses: number | null;
}

/** Only a hint: the server decides. Not a number, or below 0 - "Save" is closed; out of the bounds - a warning, not a lock. */
export function numberHint(text: string, bounds: Bounds | null): NumberHint {
	const value = parseNumber(text);
	if (value === null || value < 0) {
		return { ok: false, uses: null };
	}
	const used = bounds ? usedNumber(value, bounds) : value;
	return { ok: true, uses: used === value ? null : used };
}

/** What is shown: the last good answer, kept with a mark when the live world stops answering for a while. */
export interface View {
	settings: AuthorSettings;
	/** When the shown list came (ms of Date.now). */
	at: number;
	/** The live world did not answer this time: the list is older, and nothing changes until it answers again. */
	stale: boolean;
}

const SILENT: ScreenState[] = ["noAnswer", "notUnderstood"];

export function afterPoll(previous: View | null, next: AuthorSettings, at: number): View {
	const wasLive = previous?.settings.state === "live";
	if (previous && wasLive && SILENT.includes(next.state)) {
		return { settings: { ...previous.settings, editable: false }, at: previous.at, stale: true };
	}
	return { settings: next, at, stale: false };
}

/** What stays in a field after a write: the typed text after a refusal, nothing after a save. */
export function draftAfter(outcome: Outcome, typed: string, fresh: string | null): string | null {
	switch (outcome.kind) {
		case "saved":
			return null;
		case "unknown":
			// Written after all: the list says so.
			return fresh !== null && fresh === typed.trim() ? null : typed;
		default:
			return typed;
	}
}

/** After a save: what the server wrote, if it is not what was typed ("1,5" -> "1.5", "TRUE" -> "true"). */
export function writtenOther(typed: string, fresh: string | null): string | null {
	return fresh !== null && fresh !== typed.trim() ? fresh : null;
}

/** "14:05" of a moment. */
export function clockOf(at: number): string {
	const time = new Date(at);
	const two = (value: number) => String(value).padStart(2, "0");
	return `${two(time.getHours())}:${two(time.getMinutes())}`;
}

export interface PollOptions {
	/** Never rejects. */
	load: () => Promise<void>;
	/** The screen of the settings is shown on a tab of the author, and the window is seen. */
	wanted: () => boolean;
	/** The world lives with its pages open, and the last answer is a live list: the page asks every POLL_MS itself. */
	live: () => boolean;
}

/**
 * When the page asks the core: at once when a tab of the author opens, the window gets the focus or is seen again; every POLL_MS
 * while the world lives; with the checks of the launcher while it does not (one look at the file per check). Never two at once,
 * nothing while the screen is not seen.
 */
export class SettingsPoll {
	private readonly options: PollOptions;
	private loading = false;
	private again = false;
	private timer: ReturnType<typeof setTimeout> | undefined;
	private stopped = false;

	constructor(options: PollOptions) {
		this.options = options;
	}

	/** A tab of the author is opened, the window has the focus or is seen again. */
	now(): void {
		if (this.options.wanted()) {
			this.run();
		}
	}

	/** The launcher checked the project: a world that does not live is read in its rhythm. */
	checked(): void {
		if (this.options.wanted() && !this.options.live()) {
			this.run();
		}
	}

	/** A write answered with a fresh list: the next look comes after the pause. */
	written(): void {
		this.arm();
	}

	stop(): void {
		this.stopped = true;
		clearTimeout(this.timer);
	}

	private run(): void {
		if (this.stopped) {
			return;
		}
		if (this.loading) {
			this.again = true;
			return;
		}
		clearTimeout(this.timer);
		this.loading = true;
		void this.options.load().then(() => {
			this.loading = false;
			if (this.again) {
				this.again = false;
				this.now();
				return;
			}
			this.arm();
		});
	}

	private arm(): void {
		clearTimeout(this.timer);
		if (this.stopped || this.loading || !this.options.live()) {
			return;
		}
		this.timer = setTimeout(() => {
			if (this.options.wanted() && this.options.live()) {
				this.run();
			}
		}, POLL_MS);
	}
}

/** The last write of a row and what came of it. */
export type RowNote =
	| { kind: "outcome"; outcome: Outcome; written: string | null }
	/** The core did not send it: the words of its refusal. */
	| { kind: "rejected"; details: string };

export interface AuthorScreen {
	view: View | null;
	/** The command failed: the page is open outside the launcher, or the core broke. */
	failure: string | null;
	drafts: Record<string, string>;
	setDraft: (key: string, text: string | null) => void;
	/** The key being written; one at a time. */
	busy: string | null;
	notes: Record<string, RowNote>;
	write: (key: string, value: string) => void;
}

interface Watch {
	/** The screen of the settings on a tab of the author. */
	shown: boolean;
	/** The time of the last check of the launcher: the rhythm of a world that does not live. */
	checkedAt: number | null;
	/** The pages of the game server are open (the check of the launcher). */
	pagesOpen: boolean;
}

function without<T>(record: Record<string, T>, key: string): Record<string, T> {
	const rest = { ...record };
	delete rest[key];
	return rest;
}

/** Only a field keeps a draft: a switch and a list go to the server at once. */
const TYPED: Kind[] = ["number", "text"];

export function useAuthorSettings(core: SettingsCore, { shown, checkedAt, pagesOpen }: Watch): AuthorScreen {
	const [view, setView] = useState<View | null>(null);
	const [failure, setFailure] = useState<string | null>(null);
	const [drafts, setDrafts] = useState<Record<string, string>>({});
	const [busy, setBusy] = useState<string | null>(null);
	const [notes, setNotes] = useState<Record<string, RowNote>>({});
	const last = useRef<View | null>(null);
	const watch = useRef({ shown, pagesOpen });
	watch.current = { shown, pagesOpen };
	const answers = useRef(new Answers<AuthorSettings | null>());
	const poll = useRef<SettingsPoll | null>(null);
	const writing = useRef(false);

	const show = useCallback((settings: AuthorSettings) => {
		const next = afterPoll(last.current, settings, Date.now());
		last.current = next;
		setView(next);
		setFailure(null);
	}, []);

	useEffect(() => {
		const load = async () => {
			const settings = await answers.current.ofCheck(() =>
				core.settings().catch((error: unknown) => {
					setFailure(String(error));
					return null;
				}),
			);
			if (settings) {
				show(settings);
			}
		};
		const visible = () => document.visibilityState === "visible";
		const current = new SettingsPoll({
			load,
			wanted: () => watch.current.shown && visible(),
			live: () => watch.current.pagesOpen && last.current?.settings.state === "live",
		});
		poll.current = current;
		const onFocus = () => current.now();
		const onVisibility = () => visible() && current.now();
		window.addEventListener("focus", onFocus);
		document.addEventListener("visibilitychange", onVisibility);
		return () => {
			current.stop();
			window.removeEventListener("focus", onFocus);
			document.removeEventListener("visibilitychange", onVisibility);
		};
	}, [core, show]);

	useEffect(() => {
		if (shown) {
			poll.current?.now();
		}
	}, [shown]);

	useEffect(() => {
		poll.current?.checked();
	}, [checkedAt, pagesOpen]);

	const setDraft = useCallback((key: string, text: string | null) => {
		setDrafts((all) => (text === null ? without(all, key) : { ...all, [key]: text }));
	}, []);

	const write = useCallback(
		async (key: string, value: string) => {
			if (writing.current) {
				return;
			}
			writing.current = true;
			setBusy(key);
			setNotes((all) => without(all, key));
			try {
				const answer = await answers.current.ofCommand(() => core.setSetting(key, value));
				show(answer.settings);
				const row = answer.settings.rows.find((one) => one.key.toLowerCase() === key.toLowerCase());
				const fresh = row?.value ?? null;
				const written = answer.outcome.kind === "saved" ? writtenOther(value, fresh) : null;
				setNotes((all) => ({ ...all, [key]: { kind: "outcome", outcome: answer.outcome, written } }));
				if (row && TYPED.includes(row.kind)) {
					setDraft(key, draftAfter(answer.outcome, value, fresh));
				}
			} catch (error) {
				setNotes((all) => ({ ...all, [key]: { kind: "rejected", details: String(error) } }));
			}
			writing.current = false;
			setBusy(null);
			poll.current?.written();
		},
		[core, show, setDraft],
	);

	return { view, failure, drafts, setDraft, busy, notes, write: (key, value) => void write(key, value) };
}
