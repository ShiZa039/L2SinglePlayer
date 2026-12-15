import { invoke, isTauri } from "@tauri-apps/api/core";
import { useEffect, useId, useRef } from "react";
import { useWords, type WordKey } from "../i18n";
import type { World } from "../project";
import { Icon } from "./icons";

interface Words {
	title: WordKey;
	text: WordKey[];
}

const WORKS: Words = { title: "close.title", text: ["close.lives", "close.howToStop"] };
const WORDS: Partial<Record<World, Words>> = {
	starting: { title: "close.starting.title", text: ["close.starting.lives", "close.starting.howToStop"] },
	stopping: { title: "close.stopping.title", text: ["close.stopping.lives"] },
	gameStopped: { title: "close.login.title", text: ["close.login.lives"] },
};

/** Asked before the window closes while the world works. Esc is "stay", the safe answer, and so is the button with the focus. */
export function CloseQuestion({ world, onStay }: { world: World | undefined; onStay: () => void }) {
	const { t } = useWords();
	const { title, text } = (world && WORDS[world]) ?? WORKS;
	const id = useId();
	const dialog = useRef<HTMLDialogElement>(null);
	const stay = useRef<HTMLButtonElement>(null);

	useEffect(() => {
		// React runs an effect twice in development.
		if (!dialog.current?.open) {
			dialog.current?.showModal();
		}
		stay.current?.focus();
	}, []);

	const close = () => {
		if (isTauri()) {
			void invoke("close_launcher");
		}
	};

	return (
		<dialog ref={dialog} className="question" aria-labelledby={`${id}-title`} aria-describedby={`${id}-text`} onClose={onStay}>
			<h2 id={`${id}-title`}>
				<Icon name="world" size={28} />
				<span>{t(title)}</span>
			</h2>
			<div id={`${id}-text`} className="question-text">
				{text.map((word) => (
					<p key={word}>{t(word)}</p>
				))}
			</div>
			<div className="question-buttons">
				<button ref={stay} type="button" className="primary" onClick={() => dialog.current?.close()}>
					{t("close.stay")}
				</button>
				<button type="button" className="secondary" onClick={close}>
					{t("close.close")}
				</button>
			</div>
		</dialog>
	);
}
