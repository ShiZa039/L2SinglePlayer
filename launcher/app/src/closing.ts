// The question before the window closes, in words: what becomes of the world and of a work without the launcher. Whether it is asked is
// decided by the core (src-tauri\src\closing.rs). No DOM and no React here: tests\closing.test.ts runs it.
import { asideNow, comes, type Aside } from "./aside";
import type { WordKey } from "./i18n";
import type { ProjectState, World } from "./project";
import { closingJob, serverJob } from "./setup";
import { closingStuck } from "./sleep";

export interface ClosingWords {
	title: WordKey;
	text: WordKey[];
}

const WORKS: ClosingWords = { title: "close.title", text: ["close.lives", "close.howToStop"] };
/** The world can be put to sleep from here: how to do it in the window of the server is of no use then. */
const SLEEPS: ClosingWords = { title: "close.title", text: ["close.lives", "close.sleep"] };
/** The launcher follows a world that falls asleep: without it the neighbours of the server stay open. */
const FALLS: ClosingWords = { title: "close.stopping.title", text: ["close.stopping.followed"] };
const WORDS: Partial<Record<World, ClosingWords>> = {
	databaseLost: { title: "close.title", text: ["close.databaseLost.lives"] },
	starting: { title: "close.starting.title", text: ["close.starting.lives", "close.starting.howToStop"] },
	stopping: { title: "close.stopping.title", text: ["close.stopping.lives"] },
	restarting: { title: "close.restarting.title", text: ["close.restarting.lives"] },
	gameStopped: { title: "close.login.title", text: ["close.login.lives"] },
};
/** What the question was asked for has ended while it stood open. */
const OVER: ClosingWords = { title: "close.over.title", text: ["close.over"] };

/** A server works, or it is not known whether it does. */
function lives({ verdict: { world }, running: { gameServer, loginServer } }: ProjectState): boolean {
	const works = [gameServer, loginServer].some(({ activity }) => activity === "running" || activity === "starting");
	return works || world === "running" || world === "loginStopped" || world === "unknown" || WORDS[world] !== undefined;
}

function ofWorld({ sleep, verdict }: ProjectState): ClosingWords {
	return WORDS[verdict.world] ?? (sleep?.canSleep ? SLEEPS : WORKS);
}

const ASIDE: Record<Aside, { title: WordKey; line: WordKey }> = {
	llm: { title: "close.llm.title", line: "close.llm" },
	client: { title: "close.client.title", line: "close.client" },
};

/** A step at work comes to its end without the launcher, and the next one is not begun. */
function ofAside(setup: ProjectState["setup"]): { title: WordKey; line: WordKey } | null {
	const now = asideNow(setup);
	const both = now?.stage === "llm" && comes(setup?.job, "client");
	return now && (both ? { title: "close.both.title", line: "close.both" } : ASIDE[now.stage]);
}

/** Step 37 in the folder of the player: the launcher does not stop it, and only the launcher asks Windows for the way in after it. */
function ofFolder(client: ProjectState["client"] | undefined): ClosingWords | null {
	const work = client?.work;
	if (!client || !work) {
		return null;
	}
	const later = work === "taking" && client.entry.kind !== "open";
	return { title: "close.folder.title", text: [`close.folder.${work}`, ...(later ? (["close.folder.entry"] as const) : [])] };
}

export function closingWords(state: ProjectState | null): ClosingWords {
	if (!state) {
		return WORKS;
	}
	const { sleep, setup, client } = state;
	const job = serverJob(setup);
	// The world that falls asleep before the work may be stuck: what that means is more important than the work that has not begun.
	if (job && !sleep?.question) {
		return closingJob(job);
	}
	const falls = sleep?.busy && sleep.kind === "stop";
	const world = sleep?.question ? closingStuck(sleep.question, sleep.kind) : falls ? FALLS : lives(state) ? ofWorld(state) : null;
	const aside = ofAside(setup);
	const beside = ofFolder(client) ?? (aside && { title: aside.title, text: [aside.line] });
	if (!beside) {
		return world ?? OVER;
	}
	return world ? { ...world, text: [...world.text, ...beside.text] } : beside;
}
