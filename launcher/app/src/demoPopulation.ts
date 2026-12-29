// Invented states of the bots that settle the world, for demo.ts (development only): ?demo=botsEmpty | botsUnknown | botsOldBuild |
// botsOrdered | botsWaits | botsWaitsAsleep | botsGoes | botsGoesAsleep | botsGoesGm | botsStopping | botsSettled | botsOrdering |
// botsRefused | botsLate | botsChanged | botsOdd | botsLocked | botsLittle | botsMany | botsFresh | botsFreshLittle | botsBroken | botsNotPlaced. The buttons
// work too: the server "takes" an order in two seconds.
import { AWAKE, ASLEEP, FRESH, INSTALLED, SETUP_READY, stages, type SetupDemo } from "./demoSetup";
import type { PopulationView, Waves } from "./population";
import type { Command, ProjectState, StepFailure } from "./project";

const EMPTY: PopulationView = { state: { kind: "empty" }, refused: null, most: 390, work: null, failure: null, locked: null };
const USUAL: Waves = { bots: 60, first: 15, wave: 4, pause: 7 };
const OWN: Waves = { bots: 100, first: 0, wave: 10, pause: 20 };
const HOUR = 3_600_000;
const goes = (ours: boolean): PopulationView["state"] => ({ kind: "goes", created: 17, all: 60, end: Date.now() + 1.7 * HOUR, ours });
const step39 = (why: string): StepFailure => ({ kind: "failed", details: `SETUP 39 FAILED: ${why}` });

const awake = (population: Partial<PopulationView>): SetupDemo => ({ setup: SETUP_READY, verdict: AWAKE, parts: "works", population });
const asleep = (population: Partial<PopulationView>): SetupDemo => ({ setup: SETUP_READY, verdict: ASLEEP, population });
const fresh = (population: Partial<PopulationView>): SetupDemo => ({
	setup: { ...SETUP_READY, install: FRESH },
	verdict: { ...ASLEEP, world: "blocked", ready: false, clientReady: false, action: "install", blocking: ["core", "database", "bots"], partsReady: 0 },
	parts: "none",
	population: { locked: "notInstalled", ...population },
});

export const POPULATION_DEMOS: Record<string, SetupDemo> = {
	botsEmpty: awake({}),
	botsUnknown: asleep({ state: { kind: "unknown" } }),
	botsOldBuild: awake({ state: { kind: "oldBuild" } }),
	botsOrdered: awake({ state: { kind: "ordered", order: USUAL } }),
	botsWaits: awake({ state: { kind: "waiting", order: USUAL } }),
	/** Numbers of the player. */
	botsWaitsAsleep: asleep({ state: { kind: "waiting", order: OWN } }),
	botsGoes: awake({ state: goes(true) }),
	botsGoesAsleep: asleep({ state: goes(true) }),
	botsGoesGm: awake({ state: goes(false) }),
	botsStopping: awake({ state: { kind: "stopping" } }),
	botsSettled: awake({ state: { kind: "settled", bots: 60 } }),
	botsOrdering: awake({ work: "order" }),
	botsRefused: awake({ refused: "numbers" }),
	botsLate: awake({ state: goes(true), refused: "late" }),
	botsChanged: asleep({ failure: step39("the world is being changed") }),
	/** The launcher has no words of its own for this. */
	botsOdd: asleep({ failure: step39("something nobody has thought of") }),
	botsLocked: asleep({ locked: "updating" }),
	botsLittle: awake({ most: 30 }),
	/** 10 GB: all the numbers are offered. */
	botsMany: awake({ most: 510 }),
	botsFresh: fresh({ most: null }),
	botsFreshLittle: fresh({ most: 90 }),
	/** The launcher was closed before the installation came to the bots: "Continue" orders the same ones. */
	botsBroken: {
		...fresh({ most: null }),
		setup: {
			...SETUP_READY,
			install: FRESH,
			last: {
				kind: "install",
				result: { kind: "broken", stage: "core" },
				also: [],
				population: OWN,
				stages: stages(["core", "waiting", null], ["database", "waiting", null], ["schema", "waiting", null], ["bots", "waiting", null], ["population", "waiting", null]),
				seconds: 61,
			},
		},
	},
	/** All the rest of the server is in place. The core tells of it twice: for Home, and with the end of the installation. */
	botsNotPlaced: {
		...asleep({ failure: step39("the bots are of an older build") }),
		setup: {
			...SETUP_READY,
			last: {
				kind: "install",
				result: { kind: "done", changed: true },
				also: [{ stage: "population", failure: step39("the bots are of an older build") }],
				population: null,
				stages: [...INSTALLED, ...stages(["population", "failed", 2])],
				seconds: 553,
			},
		},
	},
};

/** The bots of a demo of the setup: a world of the old demos is settled already, and nothing is said of it. */
export function populationOf({ setup, parts, population }: Pick<SetupDemo, "setup" | "parts" | "population">): PopulationView {
	const state: PopulationView["state"] = parts === "none" ? { kind: "empty" } : { kind: "settled", bots: 60 };
	const locked = setup.job && !setup.job.background ? "updating" : parts === "none" ? "notInstalled" : null;
	return { ...EMPTY, state: population ? EMPTY.state : state, locked, ...population };
}

type Loader = (command: Command) => Promise<ProjectState>;

/** What a button about these bots brings; null - the command is not about them. */
export function demoPopulation(command: Command, args: Record<string, unknown> | undefined, now: ProjectState): { next: Loader; failure: null } | null {
	const { population, verdict } = now;
	if (!population || (command !== "order_population" && command !== "cancel_population")) {
		return null;
	}
	const orders = command === "order_population";
	const from = Date.now();
	const awakeNow = verdict.world === "running";
	const { state } = population;
	const order = args as unknown as Waves;
	const placed: PopulationView["state"] = orders ? { kind: "ordered", order } : { kind: "stopping" };
	const taken: PopulationView["state"] = orders ? { kind: "waiting", order } : state.kind === "goes" ? { kind: "settled", bots: state.created } : { kind: "empty" };
	const plain = { ...population, refused: null, failure: null, work: null };
	const next: Loader = async () => {
		const passed = Date.now() - from;
		const view: PopulationView = passed < 1200 ? { ...plain, state, work: orders ? "order" : "cancel" } : passed < 3200 || !awakeNow ? { ...plain, state: placed } : { ...plain, state: taken };
		return { ...now, population: view };
	};
	return { next, failure: null };
}
