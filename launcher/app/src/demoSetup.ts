// Invented states of the page "Setup" for demo.ts (development only): ?demo=installing&screen=setup. The buttons work too: the work goes
// by a clock of its own. &update=latest | newer | noGit | noAnswer | noBranch | closed - what GitHub answers.
import type { InstallPlan, Job, JobKind, PhaseId, ProjectState, Setup, StageId, StageView, UpdateAnswer, Verdict } from "./project";

const SHA = "4f1c0a9e2b7d4f1c0a9e2b7d4f1c0a9e2b7d4f1c";
const TIP = "b81d5c3e6f0ab81d5c3e6f0ab81d5c3e6f0ab81d";
const MB = 2 ** 20;

const IN_PLACE: InstallPlan = { stages: [], seconds: 0, geodata: null, closed: null };
const ON_MAIN: Setup["folder"] = { kind: "git", branch: "main", sha: SHA, channel: true };

/** Everything is in place, nothing goes on. */
export const SETUP_READY: Setup = {
	job: null,
	last: null,
	install: IN_PLACE,
	folder: ON_MAIN,
	unfinished: false,
	needsSleep: false,
	closed: null,
};

function stages(...rows: [StageId, StageView["state"], number | null][]): StageView[] {
	return rows.map(([id, state, seconds]) => ({ id, state, seconds }));
}

function job(kind: JobKind, percent: number, seconds: number, now: Partial<Job["now"]> & { phase: PhaseId }, views: StageView[]): Job {
	return { kind, percent, seconds, now: { bytes: null, total: null, slow: false, ...now }, stages: views };
}

const FRESH: InstallPlan = { stages: ["core", "database", "schema", "bots", "geodata"], seconds: 549, geodata: "zip", closed: null };
const REBUILD: InstallPlan = { stages: ["bots"], seconds: 122, geodata: null, closed: null };
/** The database is made to the end, the step with the tables fell. */
const HALF: InstallPlan = { stages: ["schema", "bots", "geodata"], seconds: 292, geodata: "zip", closed: null };

const BARE: Partial<Verdict> = {
	world: "blocked",
	ready: false,
	action: "install",
	blocking: ["core", "database", "bots", "client"],
	remarks: ["geodataNone", "llm"],
	partsReady: 0,
};
const ASLEEP: Partial<Verdict> = { tone: "quiet", action: "wake" };
const AWAKE: Partial<Verdict> = { world: "running", tone: "ok", action: "play" };
const INSTALLING: Partial<Verdict> = { ...BARE, world: "installing", tone: "quiet", action: null };
const UPDATING: Partial<Verdict> = { world: "updating", tone: "quiet" };

const INSTALLED = stages(["core", "done", 171], ["database", "done", 74], ["schema", "done", 149], ["bots", "done", 118], ["geodata", "done", 13]);
/** The update that ended before anything was done: only the look at the new version. */
const LOOKED = stages(["look", "failed", 6], ["asleep", "waiting", null], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null]);
const UPDATED = stages(["asleep", "done", 38], ["download", "done", 21], ["replace", "done", 14], ["bots", "done", 126]);

export interface SetupDemo {
	setup: Setup;
	verdict: Partial<Verdict>;
	/** Nothing is installed; the world works. */
	parts?: "none" | "works";
}

export const SETUP_DEMOS: Record<string, SetupDemo> = {
	installFresh: { setup: { ...SETUP_READY, install: FRESH }, verdict: BARE, parts: "none" },
	installRebuild: {
		setup: { ...SETUP_READY, install: REBUILD },
		verdict: { ...ASLEEP, world: "playable", remarks: ["botsStale"] },
	},
	installNoGeodata: { setup: { ...SETUP_READY, install: { ...IN_PLACE, geodata: "none" } }, verdict: { ...ASLEEP, world: "playable", remarks: ["geodataNone"] } },
	installing: {
		setup: {
			...SETUP_READY,
			install: FRESH,
			closed: "busy",
			job: job(
				"install",
				41.6,
				203,
				{ phase: "dbDownload", bytes: 34 * MB, total: 106_623_921 },
				stages(["core", "done", 171], ["database", "running", 32], ["schema", "waiting", null], ["bots", "waiting", null], ["geodata", "waiting", null]),
			),
		},
		verdict: INSTALLING,
		parts: "none",
	},
	installSlow: {
		setup: {
			...SETUP_READY,
			install: FRESH,
			closed: "busy",
			job: job(
				"install",
				12.4,
				382,
				{ phase: "java", bytes: 57 * MB, slow: true },
				stages(["core", "running", 382], ["database", "waiting", null], ["schema", "waiting", null], ["bots", "waiting", null], ["geodata", "waiting", null]),
			),
		},
		verdict: INSTALLING,
		parts: "none",
	},
	installFailed: {
		setup: {
			...SETUP_READY,
			install: HALF,
			last: {
				kind: "install",
				result: {
					kind: "failed",
					stage: "schema",
					failure: {
						kind: "failed",
						details: "SETUP 02 FAILED: the server archive C:\\L2SinglePlayer\\L2J_Mobius\\build\\L2J_Mobius_CT_0_Interlude.zip was not found - run setup\\01_setup.bat first.",
					},
				},
				stages: stages(["core", "done", 171], ["database", "done", 74], ["schema", "failed", 3], ["bots", "waiting", null], ["geodata", "waiting", null]),
				seconds: 248,
			},
		},
		verdict: { ...BARE, blocking: ["database", "bots", "client"], partsReady: 1 },
	},
	/** The project is older than the launcher: it has no step of the database in the folder. */
	installNoStep: { setup: { ...SETUP_READY, install: { ...FRESH, closed: "noStep" } }, verdict: { ...BARE, action: null }, parts: "none" },
	/** A path the server cannot be built in: the update is open all the same. */
	installBadPath: { setup: { ...SETUP_READY, install: { ...FRESH, closed: "path" } }, verdict: { ...BARE, action: null }, parts: "none" },
	installWizardDatabase: {
		setup: {
			...SETUP_READY,
			install: HALF,
			last: {
				kind: "install",
				result: { kind: "failed", stage: "schema", failure: { kind: "wizardDatabase", details: null } },
				stages: stages(["schema", "failed", 1], ["bots", "waiting", null], ["geodata", "waiting", null]),
				seconds: 1,
			},
		},
		verdict: { ...BARE, blocking: ["database", "bots", "client"], partsReady: 1 },
	},
	installDone: {
		setup: { ...SETUP_READY, last: { kind: "install", result: { kind: "done", changed: true }, stages: INSTALLED, seconds: 525 } },
		verdict: { world: "blocked", ready: false, blocking: ["client"], remarks: ["llm"], partsReady: 3 },
	},
	updateNewer: { setup: SETUP_READY, verdict: ASLEEP },
	updateLatest: { setup: SETUP_READY, verdict: ASLEEP },
	updateZip: { setup: { ...SETUP_READY, folder: { kind: "zip" } }, verdict: ASLEEP },
	updateOwn: { setup: { ...SETUP_READY, folder: { kind: "own" } }, verdict: ASLEEP },
	/** The world works: "Update" asks first. */
	updateAsk: { setup: { ...SETUP_READY, needsSleep: true }, verdict: AWAKE, parts: "works" },
	updating: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("update", 63.2, 131, { phase: "compile" }, stages(["asleep", "done", 38], ["download", "done", 21], ["replace", "done", 14], ["bots", "running", 58])),
		},
		verdict: UPDATING,
	},
	/** The world works still: it falls asleep only for a version that fits. */
	updateLook: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("update", 1.4, 4, { phase: "look" }, stages(["look", "running", 4], ["asleep", "waiting", null], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null])),
		},
		verdict: UPDATING,
		parts: "works",
	},
	/** The new version has no database in the folder; the world slept before the update. */
	updateNotFit: {
		setup: { ...SETUP_READY, last: { kind: "update", result: { kind: "notFit", why: "noLocalDb" }, stages: LOOKED.filter(({ id }) => id !== "asleep"), seconds: 6 } },
		verdict: ASLEEP,
	},
	/** GitHub did not answer, and the world works on. */
	updateNotKnown: {
		setup: { ...SETUP_READY, needsSleep: true, last: { kind: "update", result: { kind: "notFit", why: "unknown" }, stages: LOOKED, seconds: 6 } },
		verdict: AWAKE,
		parts: "works",
	},
	updateAsleep: {
		setup: {
			...SETUP_READY,
			closed: "busy",
			job: job("update", 9.1, 22, { phase: "asleep" }, stages(["asleep", "running", 22], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null])),
		},
		verdict: UPDATING,
		parts: "works",
	},
	updateDone: {
		setup: { ...SETUP_READY, folder: { ...ON_MAIN, sha: TIP }, last: { kind: "update", result: { kind: "done", changed: true }, stages: UPDATED, seconds: 199 } },
		verdict: ASLEEP,
	},
	updateSame: {
		setup: {
			...SETUP_READY,
			last: { kind: "update", result: { kind: "done", changed: false }, stages: stages(["download", "done", 9], ["replace", "skipped", null], ["bots", "skipped", null]), seconds: 9 },
		},
		verdict: ASLEEP,
	},
	updateFailed: {
		setup: {
			...SETUP_READY,
			last: {
				kind: "update",
				result: {
					kind: "failed",
					stage: "download",
					failure: { kind: "failed", details: "SETUP 23 FAILED: GitHub did not answer (fatal: unable to access the repository: Could not resolve host: github.com). Nothing was changed." },
				},
				stages: stages(["download", "failed", 27], ["replace", "waiting", null], ["bots", "waiting", null]),
				seconds: 27,
			},
		},
		verdict: ASLEEP,
	},
	/** The files are new already, and the bots are of the last version. */
	updateBotsFailed: {
		setup: {
			...SETUP_READY,
			folder: { ...ON_MAIN, sha: TIP },
			install: REBUILD,
			last: {
				kind: "update",
				result: { kind: "failed", stage: "bots", failure: { kind: "failed", details: "SETUP 09 FAILED: the bots were not compiled, see setup\\logs\\09_build_bots.log." } },
				stages: stages(["download", "done", 21], ["replace", "done", 14], ["bots", "failed", 47]),
				seconds: 82,
			},
		},
		verdict: { ...ASLEEP, world: "playable", remarks: ["botsStale"] },
	},
	updateNotAsleep: {
		setup: {
			...SETUP_READY,
			needsSleep: true,
			last: {
				kind: "update",
				result: { kind: "notAsleep", why: "cancelled" },
				stages: stages(["asleep", "failed", 11], ["download", "waiting", null], ["replace", "waiting", null], ["bots", "waiting", null]),
				seconds: 11,
			},
		},
		verdict: AWAKE,
		parts: "works",
	},
	updateUnfinished: { setup: { ...SETUP_READY, unfinished: true }, verdict: ASLEEP },
	setupClosed: { setup: { ...SETUP_READY, install: REBUILD, closed: "world" }, verdict: { ...AWAKE, remarks: ["botsStale"] }, parts: "works" },
};

/** The works of the demo: a second and a half for a phase. */
const PHASE_SECONDS = 1.5;
const PHASES: Record<StageId, PhaseId[]> = {
	look: ["look"],
	asleep: ["asleep"],
	download: ["fetch"],
	replace: ["snapshot", "check"],
	core: ["checks", "java", "ant", "mobius", "build"],
	database: ["dbDownload", "dbUnpack", "dbMake"],
	schema: ["unpackServer", "dbRoot", "dbImport"],
	bots: ["sources", "hooks", "compile", "deploy", "rules"],
	geodata: ["geodata"],
};

/** What the core says after "Install" or "Update" was pressed in the state `before`, by the clock. */
export function demoWork(kind: JobKind, sleeps: boolean, before: ProjectState): () => ProjectState {
	const from = Date.now();
	const setup = before.setup ?? SETUP_READY;
	const works: StageId[] = [...(kind === "update" ? (["look"] as const) : []), ...(sleeps ? (["asleep"] as const) : []), ...(kind === "update" ? (["download", "replace", "bots"] as const) : setup.install.stages)];
	const course = works.flatMap((stage) => PHASES[stage].map((phase) => ({ stage, phase })));
	const secondsOf = (stage: StageId) => PHASES[stage].length * PHASE_SECONDS;
	const base = { ...before, sleep: before.sleep && { ...before.sleep, canSleep: false, canRestart: false } };
	return () => {
		const seconds = (Date.now() - from) / 1000;
		const at = Math.floor(seconds / PHASE_SECONDS);
		const step = course[at];
		if (!step) {
			const last: Setup["last"] = {
				kind,
				result: { kind: "done", changed: true },
				stages: stages(...works.map((id): [StageId, "done", number] => [id, "done", secondsOf(id)])),
				seconds: course.length * PHASE_SECONDS,
			};
			const client = before.verdict.blocking.includes("client");
			const verdict: Partial<Verdict> = client
				? { world: "blocked", ready: false, action: null, blocking: ["client"], remarks: ["llm"], partsReady: 3 }
				: { world: "ready", tone: "quiet", action: "wake", blocking: [], remarks: [] };
			return {
				...base,
				projectVersion: kind === "update" ? "2026.12.26.2" : before.projectVersion,
				verdict: { ...before.verdict, ...verdict },
				running: { ...before.running, gameServer: { activity: "stopped", port: 7777, occupiedBy: null }, loginServer: { activity: "stopped", port: 2106, occupiedBy: null } },
				setup: {
					...setup,
					last,
					install: { ...IN_PLACE, geodata: setup.install.geodata === "zip" ? null : setup.install.geodata },
					folder: kind === "update" ? { ...ON_MAIN, sha: TIP } : setup.folder,
					needsSleep: false,
					unfinished: false,
				},
			};
		}
		const current = works.indexOf(step.stage);
		const passed = (index: number) => works.slice(0, index).reduce((sum, stage) => sum + secondsOf(stage), 0);
		const downloads = step.phase === "dbDownload";
		const part = (seconds % PHASE_SECONDS) / PHASE_SECONDS;
		return {
			...base,
			verdict: { ...before.verdict, world: kind === "install" ? "installing" : "updating", tone: "quiet", action: null },
			setup: {
				...setup,
				last: null,
				closed: "busy",
				job: {
					kind,
					percent: (seconds / (course.length * PHASE_SECONDS)) * 100,
					seconds,
					now: { phase: step.phase, bytes: downloads ? 102 * MB * part : null, total: downloads ? 102 * MB : null, slow: false },
					stages: works.map((id, index) => ({
						id,
						state: index < current ? "done" : index === current ? "running" : "waiting",
						seconds: index < current ? secondsOf(id) : index === current ? seconds - passed(index) : null,
					})),
				},
			},
		};
	};
}

const KINDS = ["latest", "newer", "noGit", "noAnswer", "noBranch", "closed"] as const satisfies UpdateAnswer["kind"][];
const LATEST = ["updateLatest", "updateDone", "updateSame", "updateUnfinished", "updateBotsFailed"];

/** What GitHub answers in this demo. */
export function demoGitHub(asked: URLSearchParams): (state: ProjectState) => UpdateAnswer {
	// The answer of another demo must not be taken for one of this.
	localStorage.removeItem("l2sp.update");
	localStorage.removeItem("l2sp.updateTried");
	const kind = KINDS.find((one) => one === asked.get("update")) ?? (LATEST.includes(asked.get("demo") ?? "") ? "latest" : "newer");
	return ({ setup }) => {
		const folder = setup?.folder;
		if (folder?.kind !== "git") {
			return { kind: "closed", branch: null, sha: null, tip: null, count: null, details: null };
		}
		const { branch, sha } = folder;
		const silent = kind === "noGit" || kind === "noAnswer" || kind === "closed";
		const latest = kind === "latest" || sha === TIP;
		return {
			kind: silent || kind === "noBranch" ? kind : latest ? "latest" : "newer",
			branch,
			sha,
			tip: silent || kind === "noBranch" ? null : latest ? sha : TIP,
			count: kind === "newer" && !latest ? 14 : null,
			details: kind === "noAnswer" ? "fatal: unable to access the repository: Could not resolve host: github.com" : null,
		};
	};
}
