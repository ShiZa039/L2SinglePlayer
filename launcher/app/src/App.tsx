import { useEffect, useState } from "react";
import { initialLang, LangContext, saveLang, type Lang } from "./i18n";
import { useProject, type Loader } from "./project";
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

interface Props {
	/** Another source of the answer and its mark on the screen (development only). */
	load?: Loader;
	badge?: string;
}

export function App({ load, badge }: Props) {
	const [lang, setLang] = useState<Lang>(initialLang);
	const [screen, setScreen] = useState<Screen>(initialScreen);
	const check = useProject(load);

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
				<main className="content" key={screen}>
					{screen === "home" ? <Home check={check} /> : <Diagnostics check={check} />}
				</main>
				<Footer check={check} />
			</div>
		</LangContext>
	);
}
