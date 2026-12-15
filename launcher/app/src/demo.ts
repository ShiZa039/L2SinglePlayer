// Invented answers of the core for the look of the pages: `npm run dev`, then http://localhost:1420/?demo=blocked.
// Development only: main.tsx loads this file under import.meta.env.DEV, the release build does not have it. The verdicts are
// written by hand: the real ones are made and tested in src-tauri\src\verdict.rs.
import type {
	Activity,
	Component,
	ComponentId,
	Fix,
	Loader,
	Message,
	ModelService,
	PortService,
	ProjectState,
	Verdict,
	WizardStep,
} from "./project";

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

const NO_CLIENT = withChanges({
	client: { state: "attention", blocksLaunch: true, messages: [message("client.noHosts")] },
});

const OCCUPIED: PortService = { activity: "occupied", port: 7777, occupiedBy: "AnotherProgram.exe" };

function service(activity: Activity, port: number): PortService {
	return { activity, port, occupiedBy: null };
}

function model(activity: Activity, port: number, installed = true): ModelService {
	return { ...service(activity, port), installed };
}

const MODELS = { chatModel: model("running", 8080), memoryModel: model("running", 8081) };
const ALL = { gameServer: service("running", 7777), loginServer: service("running", 2106), ...MODELS };
/** Minutes after the start: the world still loads, the language models are ready. */
const LOADING = { ...ALL, gameServer: service("starting", 7777) };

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
			action: null,
			wakeFailed: false,
			blocking: [],
			remarks: [],
			partsReady: 4,
			partsTotal: 4,
			occupied: null,
			missingFiles: [],
			...verdict,
		},
		components: GOOD,
		running: {
			gameServer: service("stopped", 7777),
			loginServer: service("stopped", 2106),
			chatModel: model("stopped", 8080),
			memoryModel: model("stopped", 8081),
			database: { activity: "running", processes: ["mariadbd.exe"], ports: [3306] },
			...running,
		},
		...rest,
	});
}

const READY: Partial<Verdict> = { tone: "quiet", action: "wake" };
const STARTING = answer({ verdict: { world: "starting", tone: "quiet" }, running: LOADING });

const DEMOS: Record<string, Loader | undefined> = {
	ready: answer({ verdict: READY }),
	playable: answer({
		components: STALE,
		verdict: { ...READY, world: "playable", remarks: ["botsStale", "llm"] },
		running: { chatModel: model("stopped", 8080, false), memoryModel: model("stopped", 8081, false) },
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
		running: {
			chatModel: model("stopped", 8080, false),
			memoryModel: model("stopped", 8081, false),
			database: { activity: "stopped", processes: [], ports: null },
		},
	}),
	databaseStopped: answer({
		verdict: { world: "databaseStopped" },
		running: { database: { activity: "stopped", processes: [], ports: null } },
	}),
	databaseUnknown: answer({
		verdict: { world: "databaseUnknown" },
		running: { database: { activity: "unknown", processes: [], ports: null } },
	}),
	starting: STARTING,
	/** The first minute: nothing is ready, the 4B model answers first. */
	startingModels: answer({
		verdict: { world: "starting", tone: "quiet" },
		running: { ...LOADING, memoryModel: model("starting", 8081) },
	}),
	running: answer({
		components: STALE,
		verdict: { world: "running", tone: "ok", action: "play", remarks: ["botsStale", "llm"] },
		running: {
			...ALL,
			database: { activity: "running", processes: ["mariadbd.exe"], ports: [3306, 33060] },
		},
	}),
	runningClean: answer({ verdict: { world: "running", tone: "ok", action: "play" }, running: ALL }),
	runningNoClient: answer({
		components: NO_CLIENT,
		verdict: { world: "running", tone: "ok", ready: false, blocking: ["client"], partsReady: 3 },
		running: ALL,
	}),
	stopping: answer({
		verdict: { world: "stopping", tone: "quiet" },
		running: { ...ALL, gameServer: service("stopping", 7777) },
	}),
	updating: answer({ verdict: { world: "updating" } }),
	wakeFailed: answer({ verdict: { ...READY, wakeFailed: true }, running: MODELS }),
	gameStopped: answer({
		verdict: { world: "gameStopped", wakeFailed: true },
		running: { ...ALL, gameServer: service("stopped", 7777) },
	}),
	loginStopped: answer({
		verdict: { world: "loginStopped" },
		running: { ...ALL, loginServer: service("stopped", 2106) },
	}),
	noStartFile: answer({
		verdict: { world: "noStartFile", missingFiles: ["start_server.bat", "run\\login.bat", "run\\game.bat"] },
	}),
	no8b: answer({
		verdict: { world: "running", tone: "ok", action: "play" },
		running: { ...ALL, memoryModel: model("stopped", 8081, false) },
	}),
	silent: answer({
		verdict: { world: "running", tone: "ok", action: "play" },
		running: {
			...ALL,
			chatModel: model("silent", 8080),
			memoryModel: { ...model("occupied", 8081), occupiedBy: "AnotherProgram.exe" },
		},
	}),
	/** The button answers with the words of Windows. */
	startError: async (command) => {
		if (command !== "project_state") {
			throw "Не удается найти указанный файл. (os error 2)";
		}
		return answer({ verdict: READY })(command);
	},
	occupied: answer({ verdict: { world: "occupied", occupied: OCCUPIED }, running: { gameServer: OCCUPIED } }),
	unknown: answer({
		verdict: { world: "unknown" },
		running: {
			gameServer: service("unknown", 7777),
			loginServer: service("unknown", 2106),
			chatModel: model("unknown", 8080),
			memoryModel: model("unknown", 8081),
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

export interface Demo {
	load: Loader;
	badge: string;
	closeQuestion: boolean;
}

/** "Wake" works here too: the world wakes and stays so. */
export function demoFromAddress(): Demo | undefined {
	const asked = new URLSearchParams(location.search);
	let current = DEMOS[asked.get("demo") ?? ""];
	if (!current) {
		return undefined;
	}
	const load: Loader = async (command) => {
		const state = await current!(command);
		if (command !== "wake_world") {
			return state;
		}
		current = STARTING;
		return current(command);
	};
	return { load, badge: BADGE, closeQuestion: asked.has("question") };
}
