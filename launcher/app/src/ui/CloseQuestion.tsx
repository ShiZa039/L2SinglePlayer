import { invoke, isTauri } from "@tauri-apps/api/core";
import { useWords, type WordKey } from "../i18n";
import type { World } from "../project";
import { Question } from "./Question";

interface Words {
	title: WordKey;
	text: WordKey[];
}

const WORKS: Words = { title: "close.title", text: ["close.lives", "close.howToStop"] };
const WORDS: Partial<Record<World, Words>> = {
	databaseLost: { title: "close.title", text: ["close.databaseLost.lives"] },
	starting: { title: "close.starting.title", text: ["close.starting.lives", "close.starting.howToStop"] },
	stopping: { title: "close.stopping.title", text: ["close.stopping.lives"] },
	gameStopped: { title: "close.login.title", text: ["close.login.lives"] },
};

/** Asked before the window closes while the world works. Esc is "stay". */
export function CloseQuestion({ world, onStay }: { world: World | undefined; onStay: () => void }) {
	const { t } = useWords();
	const { title, text } = (world && WORDS[world]) ?? WORKS;
	const close = () => {
		if (isTauri()) {
			void invoke("close_launcher");
		}
	};
	return (
		<Question icon="world" title={t(title)} stay={t("close.stay")} go={t("close.close")} onGo={close} onClosed={onStay}>
			{text.map((word) => (
				<p key={word}>{t(word)}</p>
			))}
		</Question>
	);
}
