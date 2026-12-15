// Invented answers of the core for the look of the pages: `npm run dev`, then http://localhost:1420/?demo=blocked.
// Development only: main.tsx loads this file under import.meta.env.DEV, the release build does not have it. The verdicts are
// written by hand: the real ones are made and tested in src-tauri\src\verdict.rs.
import type { Component, ComponentId, Fix, Loader, Message, PortService, ProjectState, Verdict, WizardStep } from "./project";

const BADGE = "ДЕМО / DEMO";

function message(key: string, args: Message["args"] = {}): Message {
	return { key, args };
}

function wizard(step: WizardStep): Fix {
	return { kind: "wizard", step };
}

function component(id: ComponentId, fix: Fix, messages: Message[], more: Partial<Component> = {}): Component {
	return { id, state: "ok", launchPart: false, blocksLaunch: false, optional: false, remark: null, messages, fix, ...more };
}

const GOOD: Component[] = [
	component("core", wizard("build"), [message("core.ok")], { launchPart: true }),
	component("database", wizard("db"), [message("database.ok")], { launchPart: true }),
	component("geodata", wizard("geo"), [message("geodata.ok", { count: 139 })]),
	component("bots", wizard("bots"), [message("bots.ok")], { launchPart: true }),
	component("llm", wizard("llm"), [message("llm.ok"), message("llm.bigNo")]),
	component("voice", { kind: "file", file: "setup\\25_voice.bat" }, [message("voice.none")], { state: "missing", optional: true }),
	component("client", wizard("client"), [message("client.ok")], { launchPart: true }),
];

function withChanges(changes: Partial<Record<ComponentId, Partial<Component>>>): Component[] {
	return GOOD.map((good) => ({ ...good, ...changes[good.id] }));
}

const STALE = withChanges({
	bots: {
		state: "attention",
		remark: "botsStale",
		messages: [
			message("bots.changed", {
				count: 14,
				files: ["kb\\class_gear.json", "src\\aibots\\AiCompanionService.java", "src\\datapack\\stats\\npcs\\custom\\EpicDoubles.xml"],
			}),
		],
	},
	llm: {
		state: "missing",
		remark: "llm",
		messages: [message("llm.parts", { parts: ["engine", "chatModel"] }), message("llm.bigNo")],
	},
	voice: { state: "attention", fix: wizard("voice"), messages: [message("voice.partial", { missing: 2, total: 7 })] },
});

const BLOCKED = withChanges({
	core: {
		state: "missing",
		blocksLaunch: true,
		remark: "coreParts",
		messages: [message("core.parts", { parts: ["jdk", "ant", "mobius"] })],
	},
	database: { state: "missing", blocksLaunch: true, messages: [message("database.noServer")] },
	geodata: { state: "missing", remark: "geodataNone", messages: [message("geodata.none")] },
	bots: {
		state: "missing",
		blocksLaunch: true,
		remark: "botsNoKb",
		messages: [message("bots.notBuilt"), message("bots.noKb")],
	},
	llm: {
		state: "missing",
		remark: "llm",
		messages: [message("llm.parts", { parts: ["engine", "chatModel"] }), message("llm.bigNo")],
	},
	client: { state: "missing", blocksLaunch: true, messages: [message("client.none")] },
});

const OCCUPIED: PortService = { activity: "occupied", port: 7777, occupiedBy: "AnotherProgram.exe" };

interface Changes {
	verdict?: Partial<Verdict>;
	running?: Partial<ProjectState["running"]>;
	components?: Component[];
	root?: ProjectState["root"];
	projectVersion?: string | null;
}

function answer({ verdict, running, ...rest }: Changes): Loader {
	return async () => ({
		version: "0.1.0",
		projectVersion: "2026.12.10.5",
		checkedAt: Date.now(),
		root: { state: "found", path: "C:\\L2SinglePlayer" },
		verdict: {
			world: "ready",
			tone: "attention",
			ready: true,
			suggestStart: false,
			blocking: [],
			remarks: [],
			partsReady: 4,
			partsTotal: 4,
			occupied: null,
			...verdict,
		},
		components: GOOD,
		running: {
			gameServer: { activity: "stopped", port: 7777, occupiedBy: null },
			loginServer: { activity: "stopped", port: 2106, occupiedBy: null },
			chatModel: { activity: "stopped", port: 8080, occupiedBy: null },
			database: { activity: "running", processes: ["mariadbd.exe"], ports: [3306] },
			...running,
		},
		...rest,
	});
}

const DEMOS: Record<string, Loader | undefined> = {
	ready: answer({ verdict: { tone: "ok", suggestStart: true } }),
	playable: answer({
		components: STALE,
		verdict: { world: "playable", suggestStart: true, remarks: ["botsStale", "llm"] },
	}),
	blocked: answer({
		components: BLOCKED,
		verdict: {
			world: "blocked",
			ready: false,
			blocking: ["core", "database", "bots", "client"],
			remarks: ["geodataNone", "llm"],
			partsReady: 0,
		},
		running: { database: { activity: "stopped", processes: [], ports: null } },
	}),
	databaseStopped: answer({
		verdict: { world: "databaseStopped" },
		running: { database: { activity: "stopped", processes: [], ports: null } },
	}),
	databaseUnknown: answer({
		verdict: { world: "databaseUnknown" },
		running: { database: { activity: "unknown", processes: [], ports: null } },
	}),
	starting: answer({
		verdict: { world: "starting" },
		running: {
			loginServer: { activity: "running", port: 2106, occupiedBy: null },
			chatModel: { activity: "running", port: 8080, occupiedBy: null },
		},
	}),
	running: answer({
		components: STALE,
		verdict: { world: "running", remarks: ["botsStale", "llm"] },
		running: {
			gameServer: { activity: "running", port: 7777, occupiedBy: null },
			loginServer: { activity: "running", port: 2106, occupiedBy: null },
			database: { activity: "running", processes: ["mariadbd.exe"], ports: [3306, 33060] },
		},
	}),
	occupied: answer({ verdict: { world: "occupied", occupied: OCCUPIED }, running: { gameServer: OCCUPIED } }),
	unknown: answer({
		verdict: { world: "unknown" },
		running: {
			gameServer: { activity: "unknown", port: 7777, occupiedBy: null },
			loginServer: { activity: "unknown", port: 2106, occupiedBy: null },
		},
	}),
	noroot: answer({
		root: { state: "notFound", given: "C:\\Games\\Empty" },
		components: [],
		projectVersion: null,
		verdict: { world: "noRoot", tone: "error", ready: false, partsReady: 0, partsTotal: 0 },
	}),
	error: () => Promise.reject(new Error("task 12 panicked with message \"demo\"")),
	checking: () => new Promise(() => {}),
};

export function demoFromAddress(): { load: Loader; badge: string } | undefined {
	const load = DEMOS[new URLSearchParams(location.search).get("demo") ?? ""];
	return load && { load, badge: BADGE };
}
