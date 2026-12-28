import { invoke, isTauri } from "@tauri-apps/api/core";
import { closingWords } from "../closing";
import { useWords } from "../i18n";
import type { ProjectState } from "../project";
import { serverJob } from "../setup";
import { offersSleep } from "../sleep";
import { Question } from "./Question";

interface Props {
	state: ProjectState | null;
	/** Another press is on its way: the world cannot be put to sleep at this moment. */
	waits: boolean;
	onStay: () => void;
	/** Put the world to sleep, then close. */
	onSleep: () => void;
}

/** Asked before the window closes while the world works or something is being set up. Esc is "stay". */
export function CloseQuestion({ state, waits, onStay, onSleep }: Props) {
	const { t } = useWords();
	const { title, text } = closingWords(state);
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
			more={!serverJob(state?.setup) && offersSleep(state?.sleep ?? null) ? sleep : undefined}
			waits={waits}
			onClosed={onStay}
		>
			{text.map((word) => (
				<p key={word}>{t(word)}</p>
			))}
		</Question>
	);
}
