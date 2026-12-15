import { useEffect, useId, useRef, type ReactNode } from "react";
import { Icon, type IconName } from "./icons";

interface Props {
	icon: IconName;
	title: string;
	/** The safe answer: it has the focus, and Esc is the same. */
	stay: string;
	go: string;
	/** `close` - takes the question away; the focus returns to the button that brought it. */
	onGo: (close: () => void) => void;
	onClosed: () => void;
	children: ReactNode;
}

/** A question over the whole window: nothing else can be pressed until it is answered. */
export function Question({ icon, title, stay, go, onGo, onClosed, children }: Props) {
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
				<button ref={safe} type="button" className="primary" onClick={close}>
					{stay}
				</button>
				<button type="button" className="secondary" onClick={() => onGo(close)}>
					{go}
				</button>
			</div>
		</dialog>
	);
}
