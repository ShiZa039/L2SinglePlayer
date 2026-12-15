// The answer of the core (src-tauri\src\project.rs), the hook that asks for it, and the two buttons that start something.
import { invoke, isTauri } from "@tauri-apps/api/core";
import { useCallback, useEffect, useRef, useState } from "react";
import { Answers, mayLook, pauseAfter, Rechecker } from "./schedule";

export type Condition = "ok" | "attention" | "missing";
export type ComponentId = "core" | "database" | "geodata" | "bots" | "llm" | "voice" | "client";
export type WizardStep = "build" | "db" | "geo" | "bots" | "llm" | "voice" | "client";
export type Activity = "running" | "starting" | "stopping" | "stopped" | "occupied" | "silent" | "unknown";

export interface Message {
	key: string;
	args: Record<string, unknown>;
}

export type Fix = { kind: "wizard"; step: WizardStep } | { kind: "file"; file: string };

export interface Component {
	id: ComponentId;
	state: Condition;
	launchPart: boolean;
	blocksLaunch: boolean;
	optional: boolean;
	remark: string | null;
	messages: Message[];
	fix: Fix;
}

export interface PortService {
	activity: Activity;
	port: number;
	occupiedBy: string | null;
}

export interface ModelService extends PortService {
	installed: boolean;
}

export interface DatabaseService {
	activity: Activity;
	processes: string[];
	ports: number[] | null;
}

export type World =
	| "noRoot"
	| "running"
	| "loginStopped"
	| "starting"
	| "stopping"
	| "occupied"
	| "unknown"
	| "gameStopped"
	| "updating"
	| "blocked"
	| "noStartFile"
	| "databaseStopped"
	| "databaseUnknown"
	| "playable"
	| "ready";

export type Action = "wake" | "play";

/** Decided by the core (src-tauri\src\verdict.rs); the page only finds the words. */
export interface Verdict {
	world: World;
	tone: "ok" | "quiet" | "attention" | "error";
	/** What the button does; null - it is locked. */
	action: Action | null;
	/** The launcher started the world, and it did not come up. */
	wakeFailed: boolean;
	ready: boolean;
	blocking: ComponentId[];
	remarks: string[];
	partsReady: number;
	partsTotal: number;
	occupied: PortService | null;
	missingFiles: string[];
}

export interface ProjectState {
	version: string;
	projectVersion: string | null;
	checkedAt: number;
	root: { state: "found"; path: string } | { state: "notFound"; given: string | null };
	verdict: Verdict;
	components: Component[];
	running: {
		gameServer: PortService;
		loginServer: PortService;
		chatModel: ModelService;
		memoryModel: ModelService;
		database: DatabaseService;
	};
}

/** noCore - the page is open outside the launcher. */
export type Failure = { kind: "noCore" } | { kind: "failed"; details: string };

export interface Check {
	/** The last good answer; null before the first one and after a failure. */
	data: ProjectState | null;
	failure: Failure | null;
	/** Not set by the quiet checks. */
	checking: boolean;
	again: () => void;
	/** What was pressed last and is not over yet. */
	busy: Action | null;
	/** The words of Windows when the last press started nothing. */
	startError: string | null;
	start: (action: Action) => void;
}

/** The commands of the core that answer with the state. */
export type Command = "project_state" | "wake_world" | "play";
export type Loader = (command: Command) => Promise<ProjectState>;

class NoCoreError extends Error {}

const askCore: Loader = (command) =>
	isTauri() ? invoke<ProjectState>(command) : Promise.reject(new NoCoreError());

const COMMANDS: Record<Action, Command> = { wake: "wake_world", play: "play" };
/** The game shows its window only after a while: a second click in the meantime would open a second game. */
const GAME_OPENS_MS = 5_000;

function failureOf(error: unknown): Failure {
	return error instanceof NoCoreError ? { kind: "noCore" } : { kind: "failed", details: String(error) };
}

type Answer = Pick<Check, "data" | "failure">;

/** The words of Windows belong to the state in which the button was pressed. */
interface StartError {
	details: string;
	world: World | undefined;
}

export function useProject(load: Loader = askCore): Check {
	const [answer, setAnswer] = useState<Answer>({ data: null, failure: null });
	const [checking, setChecking] = useState(true);
	const [busy, setBusy] = useState<Action | null>(null);
	const [startError, setStartError] = useState<StartError | null>(null);
	const rechecker = useRef<Rechecker | null>(null);
	const answers = useRef(new Answers<Answer>());
	/** The last known state: a check that failed does not change what loads. */
	const last = useRef<ProjectState | null>(null);
	/** Two quick clicks come before the page is drawn again. */
	const pressed = useRef(false);

	const show = useCallback((next: Answer) => {
		last.current = next.data ?? last.current;
		setAnswer(next);
		setStartError((error) => (error && error.world === next.data?.verdict.world ? error : null));
	}, []);

	useEffect(() => {
		let gone = false;
		const ask = () =>
			load("project_state").then(
				(data): Answer => ({ data, failure: null }),
				(error: unknown): Answer => ({ data: null, failure: failureOf(error) }),
			);
		const check = async (quiet: boolean) => {
			if (!quiet) {
				setChecking(true);
			}
			const next = await answers.current.ofCheck(ask);
			if (gone) {
				return;
			}
			if (next) {
				show(next);
			}
			if (!quiet) {
				setChecking(false);
			}
		};
		const visible = () => document.visibilityState === "visible";
		const current = new Rechecker({
			check,
			wanted: () => mayLook(visible(), last.current),
			pause: () => pauseAfter(last.current),
		});
		rechecker.current = current;
		const onFocus = () => current.focus();
		const onVisibility = () => visible() && current.shown();
		window.addEventListener("focus", onFocus);
		document.addEventListener("visibilitychange", onVisibility);
		current.press();
		return () => {
			gone = true;
			current.stop();
			window.removeEventListener("focus", onFocus);
			document.removeEventListener("visibilitychange", onVisibility);
		};
	}, [load, show]);

	const again = useCallback(() => {
		setChecking(true);
		rechecker.current?.press();
	}, []);

	const start = useCallback(
		async (action: Action) => {
			if (pressed.current) {
				return;
			}
			pressed.current = true;
			setBusy(action);
			setStartError(null);
			const gameOpens = new Promise((done) => setTimeout(done, action === "play" ? GAME_OPENS_MS : 0));
			try {
				show({ data: await answers.current.ofCommand(() => load(COMMANDS[action])), failure: null });
				// Before the wait: the world wakes, and the next check comes soon.
				rechecker.current?.answered();
				await gameOpens;
			} catch (error) {
				setStartError({ details: String(error), world: last.current?.verdict.world });
				rechecker.current?.answered();
			}
			pressed.current = false;
			setBusy(null);
		},
		[load, show],
	);

	return { ...answer, checking, again, busy, startError: startError?.details ?? null, start };
}
