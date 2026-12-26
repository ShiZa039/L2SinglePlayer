import { invoke, isTauri } from "@tauri-apps/api/core";
import { useWords, type WordKey } from "../i18n";
import type { ProjectState, World } from "../project";
import { closingJob } from "../setup";
import { closingStuck, offersSleep } from "../sleep";
import { Question } from "./Question";

interface Words {
	title: WordKey;
	text: WordKey[];
}

const WORKS: Words = { title: "close.title", text: ["close.lives", "close.howToStop"] };
/** The world can be put to sleep from here: how to do it in the window of the server is of no use then. */
const SLEEPS: Words = { title: "close.title", text: ["close.lives", "close.sleep"] };
/** The launcher follows a world that falls asleep: without it the neighbours of the server stay open. */
const FALLS: Words = { title: "close.stopping.title", text: ["close.stopping.followed"] };
const WORDS: Partial<Record<World, Words>> = {
	databaseLost: { title: "close.title", text: ["close.databaseLost.lives"] },
	starting: { title: "close.starting.title", text: ["close.starting.lives", "close.starting.howToStop"] },
	stopping: { title: "close.stopping.title", text: ["close.stopping.lives"] },
	restarting: { title: "close.restarting.title", text: ["close.restarting.lives"] },
	gameStopped: { title: "close.login.title", text: ["close.login.lives"] },
};

function wordsOf(state: ProjectState | null): Words {
	const { sleep = null, verdict, setup } = state ?? {};
	// The world that falls asleep before the work may be stuck: what that means is more important than the work that has not begun.
	if (setup?.job && !sleep?.question) {
		return closingJob(setup.job);
	}
	if (sleep?.question) {
		return closingStuck(sleep.question, sleep.kind);
	}
	if (sleep?.busy && sleep.kind === "stop") {
		return FALLS;
	}
	return (verdict && WORDS[verdict.world]) ?? (sleep?.canSleep ? SLEEPS : WORKS);
}

interface Props {
	state: ProjectState | null;
	/** Another press is on its way: the world cannot be put to sleep at this moment. */
	waits: boolean;
	onStay: () => void;
	/** Put the world to sleep, then close. */
	onSleep: () => void;
}

/** Asked before the window closes while the world works. Esc is "stay". */
export function CloseQuestion({ state, waits, onStay, onSleep }: Props) {
	const { t } = useWords();
	const { title, text } = wordsOf(state);
	const close = () => {
		if (isTauri()) {
			void invoke("close_launcher");
		}
	};
	const sleep = {
		word: t("sleep.sleepAndClose"),
		onPress: (away: () => void) => {
			onSleep();
			away();
		},
	};
	return (
		<Question
			icon="world"
			title={t(title)}
			stay={t("close.stay")}
			go={t("close.close")}
			onGo={close}
			more={!state?.setup?.job && offersSleep(state?.sleep ?? null) ? sleep : undefined}
			waits={waits}
			onClosed={onStay}
		>
			{text.map((word) => (
				<p key={word}>{t(word)}</p>
			))}
		</Question>
	);
}
