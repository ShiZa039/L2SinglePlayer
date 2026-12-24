import { useId, useState, type KeyboardEvent } from "react";
import { authorTabs, useAuthorSettings, type AuthorTab, type SettingsCore } from "../authorSettings";
import { useWords } from "../i18n";
import type { Check } from "../project";
import { AuthorSettings } from "./AuthorSettings";
import { Icon } from "./icons";
import { PageHead } from "./PageHead";
import { ServerMemoryCard } from "./ServerMemoryCard";
import { Unready } from "./Unready";

interface Props {
	check: Check;
	/** Whether the launcher asks about the memory before the world wakes. */
	asks: boolean;
	onAsks: (asks: boolean) => void;
	/** The commands of the core for the settings of the bots. */
	core: SettingsCore;
	/** The screen "Settings" is the one on view. */
	shown: boolean;
}

const LAUNCHER = "launcher";

function QuestionCard({ asks, onAsks }: Pick<Props, "asks" | "onAsks">) {
	const { t } = useWords();
	return (
		<section className="panel card">
			<h2>
				<Icon name="world" size={28} />
				<span>{t("ask.title")}</span>
			</h2>
			<div className="actions">
				{/* It stays when there is nothing to bring back: a button that goes away takes the focus with it. */}
				<button type="button" className="secondary action" aria-disabled={asks} onClick={() => asks || onAsks(true)}>
					<span>{t("ask.again")}</span>
				</button>
				<p className="action-note" role="status">
					{t(asks ? "ask.on" : "ask.off")}
				</p>
			</div>
		</section>
	);
}

function LauncherTab({ check, asks, onAsks }: Pick<Props, "check" | "asks" | "onAsks">) {
	const memory = check.data?.serverMemory;
	return memory ? (
		<>
			<ServerMemoryCard check={check} memory={memory} />
			<QuestionCard asks={asks} onAsks={onAsks} />
		</>
	) : (
		<Unready check={check} />
	);
}

/**
 * "Launcher" first, then the tabs of the author's settings (ADR-0100, package 2). All panels lie one over another: the section is as
 * high as the highest of them, and the window grows for it once (App.tsx) instead of jumping from tab to tab.
 */
export function Settings({ check, asks, onAsks, core, shown }: Props) {
	const { t } = useWords();
	const id = useId();
	const [picked, setPicked] = useState<string>(LAUNCHER);
	const screen = useAuthorSettings(core, {
		shown: shown && picked !== LAUNCHER,
		checkedAt: check.data?.checkedAt ?? null,
		pagesOpen: check.data?.pages?.state === "open",
	});
	const author = authorTabs(screen.view?.settings.rows ?? []);
	const tabs = [LAUNCHER, ...author.map((one) => one.id)];
	// "Other" (or its part) goes away with the last key the launcher does not know.
	const tab = tabs.includes(picked) ? picked : LAUNCHER;
	const authorTab = (id: string): AuthorTab | undefined => author.find((one) => one.id === id);
	const label = (id: string) => {
		const one = authorTab(id);
		if (!one) {
			return t(`authorTab.${LAUNCHER}`);
		}
		const name = t(`authorTab.${one.group}`);
		return one.pages > 1 ? t("authorTab.page", { name, n: one.page + 1 }) : name;
	};
	const move = (event: KeyboardEvent<HTMLButtonElement>) => {
		const step = event.key === "ArrowRight" ? 1 : event.key === "ArrowLeft" ? -1 : 0;
		if (step === 0) {
			return;
		}
		event.preventDefault();
		const next = tabs[(tabs.indexOf(tab) + step + tabs.length) % tabs.length]!;
		setPicked(next);
		document.getElementById(`${id}-tab-${next}`)?.focus();
	};
	return (
		<section className="section">
			<PageHead title={t("nav.settings")} subtitle={t("settings.subtitle")} />
			<div className="tabs" role="tablist" aria-label={t("authorTab.tabs")}>
				{tabs.map((one) => (
					<button
						key={one}
						type="button"
						role="tab"
						id={`${id}-tab-${one}`}
						className="tab"
						aria-selected={one === tab}
						aria-controls={`${id}-panel-${one}`}
						tabIndex={one === tab ? 0 : -1}
						onClick={() => setPicked(one)}
						onKeyDown={move}
					>
						{label(one)}
					</button>
				))}
			</div>
			<div className="tab-panels">
				{tabs.map((one) => {
					const part = authorTab(one);
					return (
						<div
							key={one}
							role="tabpanel"
							id={`${id}-panel-${one}`}
							className="tab-panel"
							aria-labelledby={`${id}-tab-${one}`}
							inert={one !== tab}
						>
							{part ? <AuthorSettings screen={screen} tab={part} /> : <LauncherTab check={check} asks={asks} onAsks={onAsks} />}
						</div>
					);
				})}
			</div>
		</section>
	);
}
