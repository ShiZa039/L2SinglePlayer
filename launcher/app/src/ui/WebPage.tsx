import { useId } from "react";
import { useWords, type WordKey } from "../i18n";
import type { Check, Pages } from "../project";
import { Icon, type IconName } from "./icons";
import { LlmSlotsCard } from "./LlmSlotsCard";
import { PageHead } from "./PageHead";
import { Unready } from "./Unready";

type Kind = "map" | "ai";

interface About {
	title: WordKey;
	subtitle: WordKey;
	name: WordKey;
	icon: IconName;
	points: WordKey[];
}

const ABOUT: Record<Kind, About> = {
	map: {
		title: "nav.world",
		subtitle: "page.map.subtitle",
		name: "page.map.name",
		icon: "world",
		points: ["page.map.bots", "page.map.find", "page.map.roads"],
	},
	ai: {
		title: "nav.mind",
		subtitle: "page.ai.subtitle",
		name: "page.ai.name",
		icon: "mind",
		points: ["page.ai.companions", "page.ai.cloud", "page.ai.bots"],
	},
};

/** First the world has to be woken: the button says so itself. */
const SLEEPS: Pages["state"][] = ["asleep", "neverStarted"];

function OpenButton({ check, pages, kind }: { check: Check; pages: Pages; kind: Kind }) {
	const { t } = useWords();
	const id = useId();
	const { state, port, occupiedBy } = pages;
	const { busy, refused, perform } = check;
	const opening = busy === "page";
	const open = state === "open" && busy === null;
	const word = opening ? "page.opening" : SLEEPS.includes(state) ? "page.wakeFirst" : "page.open";
	return (
		<div className="actions">
			<button
				type="button"
				className="primary action"
				aria-disabled={!open}
				aria-describedby={id}
				onClick={() => open && perform({ kind: "page", page: kind })}
			>
				{!open && <Icon name={opening ? "checking" : "lock"} size={20} />}
				<span>{t(word)}</span>
			</button>
			<div id={id} className="action-note">
				<p>{t(`page.state.${state}`, { port, name: occupiedBy })}</p>
				{refused?.order.kind === "page" && refused.order.page === kind && (
					<p className="tone-error">{t("page.refused", { details: refused.details })}</p>
				)}
			</div>
		</div>
	);
}

/** A page of the game server that opens in the browser; under "Intelligence" - the slots of the bot AI model too. */
export function WebPage({ check, kind }: { check: Check; kind: Kind }) {
	const { t } = useWords();
	const { title, subtitle, name, icon, points } = ABOUT[kind];
	const slots = kind === "ai" ? check.data?.llmSlots : null;
	return (
		<section className="section">
			<PageHead title={t(title)} subtitle={t(subtitle)} />
			{check.data?.pages ? (
				<section className="panel card">
					<h2>
						<Icon name={icon} size={28} />
						<span>{t(name)}</span>
					</h2>
					<ul className="points">
						{points.map((point) => (
							<li key={point}>{t(point)}</li>
						))}
					</ul>
					<OpenButton check={check} pages={check.data.pages} kind={kind} />
				</section>
			) : (
				<Unready check={check} />
			)}
			{slots && <LlmSlotsCard check={check} slots={slots} />}
		</section>
	);
}
