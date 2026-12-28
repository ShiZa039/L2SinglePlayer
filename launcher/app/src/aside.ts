// The works that do not touch the server: the bot AI model (step 08) and the game itself (step 37). The world lives on beside them, and
// neither waits for the good end of the other. What is true is decided by the core (src-tauri\src\setup_phases.rs is_aside). No DOM and
// no React here: tests\client.test.ts runs it.
import type { Job, JobEnd, Setup, StageId } from "./project";

export type Aside = "llm" | "client";
/** In the order of the work. */
export const ASIDES: readonly Aside[] = ["llm", "client"];

/** Which of the two; both false - neither. */
export type Both = Record<Aside, boolean>;

export function isAside(stage: StageId): stage is Aside {
	return stage === "llm" || stage === "client";
}

/** The work has not come to the end of this stage yet. */
export function comes(job: Pick<Job, "stages"> | null | undefined, stage: Aside): boolean {
	return job?.stages.some(({ id, state }) => id === stage && (state === "waiting" || state === "running")) ?? false;
}

/** What comes beside the world now, and how much of it is here; null - nothing does. */
export function asideNow(setup: Pick<Setup, "job"> | null | undefined): { stage: Aside; percent: number } | null {
	const job = setup?.job;
	if (!job?.background || job.asidePercent === null) {
		return null;
	}
	const ids = job.stages.map(({ id }) => id).filter(isAside);
	// Between two stages none of them runs: the next one is named, and after the last one that one.
	const stage = job.stages.find(({ id, state }) => isAside(id) && state === "running")?.id ?? ids.find((id) => comes(job, id)) ?? ids.at(-1);
	return stage && isAside(stage) ? { stage, percent: job.asidePercent } : null;
}

/** The step works past the launcher: the wizard does it, or a launcher that left no word of it. One left by this launcher is its own again. */
export function elsewhere(setup: Pick<Setup, "closed"> | null | undefined): Aside | null {
	return setup?.closed === "llmElsewhere" ? "llm" : setup?.closed === "clientElsewhere" ? "client" : null;
}

type Ended = Pick<JobEnd, "kind" | "result" | "stages">;

/** Which of the two this work was to bring and has not brought. */
export function notCome({ result, stages }: Ended): Both {
	const at = result.kind === "failed" || result.kind === "broken" ? result.stage : null;
	const lacks = (one: Aside) => one === at || stages.some(({ id, state }) => id === one && state !== "done" && state !== "skipped");
	return { llm: lacks("llm"), client: lacks("client") };
}

/** The same, but for what has come since: only these can be asked for once more. */
export function asideLeft(last: Ended, setup: Pick<Setup, "install"> | null): Both {
	const { llm, client } = notCome(last);
	return { llm: llm && setup?.install.llm != null, client: client && setup?.install.client != null };
}

/** Whatever the server needed is done, only the model or the game did not come: a step of theirs failed, or it broke off. */
export function endedAside(last: Ended, setup: Pick<Setup, "install"> | null): "failed" | "broken" | null {
	const { result, kind } = last;
	if (result.kind !== "failed" && result.kind !== "broken") {
		return null;
	}
	if (isAside(result.stage)) {
		return result.kind;
	}
	// The server came to its end by somebody else after the launcher was closed.
	const { llm, client } = asideLeft(last, setup);
	return result.kind === "broken" && kind === "install" && setup?.install.stages.length === 0 && (llm || client) ? "broken" : null;
}
