import { useEffect, useId, useRef, type ReactNode } from "react";
import { Icon, type IconName } from "./icons";

interface Props {
	icon: IconName;
	title: string;
	/** The safe answer: it has the focus, and Esc is the same. */
	stay: string;
	/** The other answer; without it there is only the safe one. */
	go?: string;
	/** `close` - takes the question away; the focus returns to the button that brought it. */
	onGo?: (close: () => void) => void;
	/** More answers, each on a line of its own above the two. */
	more?: { word: string; onPress: (close: () => void) => void }[];
	/** The other answer is the main one: the window is a choice the player has asked for, not a warning. */
	form?: boolean;
	/** The answers but the safe one are closed for a moment. */
	waits?: boolean;
	onClosed: () => void;
	children: ReactNode;
}

/** A question over the whole window: nothing else can be pressed until it is answered. */
export function Question({ icon, title, stay, go, onGo, more = [], form = false, waits = false, onClosed, children }: Props) {
	const id = useId();
	const dialog = useRef<HTMLDialogElement>(null);
	const safe = useRef<HTMLButtonElement>(null);

	useEffect(() => {
		// React runs an effect twice in development.
		if (!dialog.current?.open) {
			dialog.current?.showModal();
		}
		safe.current?.focus();
	}, []);

	const close = () => dialog.current?.close();

	return (
		<dialog ref={dialog} className="question" aria-labelledby={`${id}-title`} aria-describedby={`${id}-text`} onClose={onClosed}>
			<h2 id={`${id}-title`}>
				<Icon name={icon} size={28} />
				<span>{title}</span>
			</h2>
			<div id={`${id}-text`} className="question-text">
				{children}
			</div>
			<div className="question-buttons">
				{more.map(({ word, onPress }) => (
					<button key={word} type="button" className="secondary question-more" aria-disabled={waits} onClick={() => waits || onPress(close)}>
						{word}
					</button>
				))}
				<button ref={safe} type="button" className={!go ? "primary question-more" : form ? "secondary" : "primary"} onClick={close}>
					{stay}
				</button>
				{go && (
					<button type="button" className={form ? "primary" : "secondary"} aria-disabled={waits} onClick={() => waits || onGo?.(close)}>
						{go}
					</button>
				)}
			</div>
		</dialog>
	);
}
