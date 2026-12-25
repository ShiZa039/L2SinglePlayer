import { useId } from "react";
import { useWords, type WordKey } from "../i18n";
import type { Check, Pages } from "../project";
import { Icon } from "./icons";
import { PageHead } from "./PageHead";
import { Unready } from "./Unready";

const POINTS: WordKey[] = ["page.map.bots", "page.map.find", "page.map.roads"];

/** First the world has to be woken: the button says so itself. */
const SLEEPS: Pages["state"][] = ["asleep", "neverStarted"];

function OpenButton({ check, pages }: { check: Check; pages: Pages }) {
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
				onClick={() => open && perform({ kind: "page", page: "map" })}
			>
				{!open && <Icon name={opening ? "checking" : "lock"} size={20} />}
				<span>{t(word)}</span>
			</button>
			<div id={id} className="action-note">
				<p>{t(`page.state.${state}`, { port, name: occupiedBy })}</p>
				{refused?.order.kind === "page" && refused.order.page === "map" && (
					<p className="tone-error">{t("page.refused", { details: refused.details })}</p>
				)}
			</div>
		</div>
	);
}

/** The map of the world: a page of the game server that opens in the browser. */
export function WebPage({ check }: { check: Check }) {
	const { t } = useWords();
	return (
		<section className="section">
			<PageHead title={t("nav.world")} subtitle={t("page.map.subtitle")} />
			{check.data?.pages ? (
				<section className="panel card">
					<h2>
						<Icon name="world" size={28} />
						<span>{t("page.map.name")}</span>
					</h2>
					<ul className="points">
						{POINTS.map((point) => (
							<li key={point}>{t(point)}</li>
						))}
					</ul>
					<OpenButton check={check} pages={check.data.pages} />
				</section>
			) : (
				<Unready check={check} />
			)}
		</section>
	);
}
