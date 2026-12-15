import { invoke, isTauri } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { useCallback, useEffect, useState } from "react";
import { heightToAsk } from "./fit";
import { initialLang, LangContext, saveLang, type Lang } from "./i18n";
import { useProject, type Loader } from "./project";
import { CloseQuestion } from "./ui/CloseQuestion";
import { Diagnostics } from "./ui/Diagnostics";
import { Footer } from "./ui/Footer";
import { Home } from "./ui/Home";
import { SideMenu } from "./ui/SideMenu";
import { TitleBar } from "./ui/TitleBar";

export type Screen = "home" | "diagnostics";

function initialScreen(): Screen {
	if (import.meta.env.DEV && new URLSearchParams(location.search).get("screen") === "diagnostics") {
		return "diagnostics";
	}
	return "home";
}

/** Asks the core to keep the window high enough for both screens (src-tauri\src\fit.rs). Nothing to ask in a browser (development). */
function useWindowFit(): void {
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const frame = [...document.querySelectorAll(".title-bar, .footer")];
		// As high as their content whatever the window is. They stay in the page for good, so once is enough to find them.
		const pages = [...document.querySelectorAll(".home-block, .diagnostics")];
		const heightOf = (element: Element) => element.getBoundingClientRect().height;
		let asked: number | null = null;
		const observer = new ResizeObserver(() => {
			const height = heightToAsk(frame.map(heightOf), pages.map(heightOf), asked);
			if (height !== null) {
				asked = height;
				void invoke("fit_window", { height });
			}
		});
		for (const element of [...frame, ...pages]) {
			observer.observe(element);
		}
		return () => observer.disconnect();
	}, []);
}

/** The core asks before the window closes while the world works (src-tauri\src\closing.rs); here the question opens and closes. */
function useCloseQuestion(openAtStart: boolean): { open: boolean; stay: () => void } {
	const [open, setOpen] = useState(openAtStart);
	useEffect(() => {
		if (!isTauri()) {
			return;
		}
		const listening = listen("close-question", () => setOpen(true));
		// A page that was loaded anew has lost the question, and the core still takes it for shown: the next cross would close the
		// window without a word.
		void listening.then(() => invoke("stay"));
		return () => void listening.then((stop) => stop());
	}, []);
	const stay = useCallback(() => {
		setOpen(false);
		if (isTauri()) {
			void invoke("stay");
		}
	}, []);
	return { open, stay };
}

interface Props {
	/** Another source of the answer and its mark on the screen (development only). */
	load?: Loader;
	badge?: string;
	/** The question before the window closes is open from the start (development only). */
	closeQuestion?: boolean;
}

export function App({ load, badge, closeQuestion = false }: Props) {
	const [lang, setLang] = useState<Lang>(initialLang);
	const [screen, setScreen] = useState<Screen>(initialScreen);
	const check = useProject(load);
	const { open, stay } = useCloseQuestion(closeQuestion);
	useWindowFit();

	useEffect(() => {
		document.documentElement.lang = lang;
	}, [lang]);

	const chooseLang = (next: Lang) => {
		saveLang(next);
		setLang(next);
	};

	return (
		<LangContext value={lang}>
			<div className="app">
				<TitleBar onLang={chooseLang} badge={badge} />
				<SideMenu screen={screen} onScreen={setScreen} />
				<main className="content">
					{/* Both are always here, so that the window is high enough for either and the way from one to the other changes nothing. */}
					<div className="page" inert={screen !== "home"}>
						<Home check={check} />
					</div>
					<div className="page" inert={screen !== "diagnostics"}>
						<Diagnostics check={check} />
					</div>
				</main>
				<Footer check={check} />
				{open && <CloseQuestion world={check.data?.verdict.world} onStay={stay} />}
			</div>
		</LangContext>
	);
}
