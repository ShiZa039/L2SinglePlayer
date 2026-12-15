// The answer of the core command project_state (src-tauri\src\project.rs) and the hook that asks for it.
import { invoke, isTauri } from "@tauri-apps/api/core";
import { useCallback, useEffect, useRef, useState } from "react";
import { Rechecker } from "./schedule";

export type Condition = "ok" | "attention" | "missing";
export type ComponentId = "core" | "database" | "geodata" | "bots" | "llm" | "voice" | "client";
export type WizardStep = "build" | "db" | "geo" | "bots" | "llm" | "voice" | "client";
export type Activity = "running" | "stopped" | "occupied" | "unknown";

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

export interface DatabaseService {
	activity: Activity;
	processes: string[];
	ports: number[] | null;
}

export type World =
	| "noRoot"
	| "running"
	| "starting"
	| "occupied"
	| "unknown"
	| "blocked"
	| "databaseStopped"
	| "databaseUnknown"
	| "playable"
	| "ready";

/** Decided by the core (src-tauri\src\verdict.rs); the page only finds the words. */
export interface Verdict {
	world: World;
	tone: "ok" | "attention" | "error";
	ready: boolean;
	/** The page may name the file that starts the server. */
	suggestStart: boolean;
	blocking: ComponentId[];
	remarks: string[];
	partsReady: number;
	partsTotal: number;
	occupied: PortService | null;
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
		chatModel: PortService;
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
}

export type Loader = () => Promise<ProjectState>;

class NoCoreError extends Error {}

const askCore: Loader = () => (isTauri() ? invoke<ProjectState>("project_state") : Promise.reject(new NoCoreError()));

function failureOf(error: unknown): Failure {
	return error instanceof NoCoreError ? { kind: "noCore" } : { kind: "failed", details: String(error) };
}

export function useProject(load: Loader = askCore): Check {
	const [answer, setAnswer] = useState<Pick<Check, "data" | "failure">>({ data: null, failure: null });
	const [checking, setChecking] = useState(true);
	const rechecker = useRef<Rechecker | null>(null);

	useEffect(() => {
		let gone = false;
		const check = async (quiet: boolean) => {
			if (!quiet) {
				setChecking(true);
			}
			const next = await load().then(
				(data) => ({ data, failure: null }),
				(error: unknown) => ({ data: null, failure: failureOf(error) }),
			);
			if (gone) {
				return;
			}
			setAnswer(next);
			if (!quiet) {
				setChecking(false);
			}
		};
		const visible = () => document.visibilityState === "visible";
		const current = new Rechecker({ check, visible });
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
	}, [load]);

	const again = useCallback(() => {
		setChecking(true);
		rechecker.current?.press();
	}, []);

	return { ...answer, checking, again };
}
