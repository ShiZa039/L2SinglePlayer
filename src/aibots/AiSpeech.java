/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 17.11d (user quiz 17.11): the bots speak the language of the world, not the players' slang, in the manner of their people and
 * their craft. One place for every line a bot says (AiSocial.say / whisper): the templates of the code and the model's replies.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The speech of the world (user quiz 17.11, ARCHITECTURE 18z).
 * <ul>
 * <li><b>Glossary</b> ({@link #lore}): пати - отряд, лидер - глава отряда, баф - благословение (танцы / песни / напевы by name),
 * хил - исцеление / целитель, банки - зелья, соски - заряды души (духа for a mage), моб - тварь, спот - угодья, кач - охота, РБ -
 * владыка, ПК - убийца; трейд - обмен, шмот - снаряжение, лут - добыча, танк - страж; спс / сорян / щас / ливаю / го - by their
 * meaning. Phrases first (prepositions and cases: «в пати» after an invitation verb - «в отряд», else «в отряде»; «на споте» - «в
 * угодьях»), then the word forms. Adena, levels, item, skill and class names stay. The trade channel (WTS / WTB) stays as it is.</li>
 * <li><b>Manner</b> ({@link #flavor}): a line of the code's own templates (not the model's - it speaks in character by itself) now and
 * then gets a word of the bot's people (Paagrio, Shilen, Eva, Maphr, Einhasad) or of its craft (healer, knight, mage, archer).</li>
 * </ul>
 */
final class AiSpeech
{
	private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
	/** Word edges for Cyrillic (and Latin) letters. */
	private static final String L = "(?<![\\p{L}\\p{N}])";
	private static final String R = "(?![\\p{L}\\p{N}])";
	private static final double FLAVOR_CHANCE = 0.25;
	private static final int FLAVOR_MIN_LENGTH = 25;
	private static final Pattern HAS_FAITH = Pattern.compile("(паагрио|шилен|ева|евы|еве|мафр|эйнхазад|гран кайн|сайх|клянусь|во имя)", FLAGS);

	private record Rule(Pattern pattern, String replacement)
	{
	}

	private static final List<Rule> RULES = new ArrayList<>();

	private static void rule(String regex, String replacement)
	{
		RULES.add(new Rule(Pattern.compile(regex, FLAGS), replacement));
	}

	/** Whole word {@code from} (with its own forms listed) to {@code to}. */
	private static void word(String from, String to)
	{
		rule(L + from + R, to);
	}

	static
	{
		// ---- the party: phrases with cases first
		final String invite = "(кин[а-яё]*|кида[а-яё]*|зов[а-яё]*|позов[а-яё]*|позвал[а-яё]*|позвать|приглас[а-яё]*|вступ[а-яё]*|прим[иу][а-яё]*|прин[яи][а-яё]*|возьм[а-яё]*|взял[а-яё]*|взять|пойд[а-яё]*|иди|иду|идём|идем|пошли|верн[а-яё]*|добав[а-яё]*|зайд[а-яё]*|заход[а-яё]*|звать|пусти[а-яё]*|собер[а-яё]*)";
		rule(L + "лидер(ом|у|а)?\\s+(моей|твоей|своей|нашей|вашей|этой)?\\s*пати" + R, "глав$1 отряда");
		// The pronouns of «пати» (feminine in the slang) become masculine with «отряд»: {nom, acc, gen/prep/dat fem} -> {nom/acc, gen, prep}.
		for (String[] pr : new String[][]
		{
			{"своя", "свою", "своей", "свой", "своего", "своём"},
			{"твоя", "твою", "твоей", "твой", "твоего", "твоём"},
			{"моя", "мою", "моей", "мой", "моего", "моём"},
			{"наша", "нашу", "нашей", "наш", "нашего", "нашем"},
			{"ваша", "вашу", "вашей", "ваш", "вашего", "вашем"},
			{"эта", "эту", "этой", "этот", "этого", "этом"},
			{"одна", "одну", "одной", "один", "одного", "одном"},
		})
		{
			rule(L + "в\\s+" + pr[2] + "\\s+пати" + R, "в " + pr[5] + " отряде");
			rule(L + "в\\s+" + pr[1] + "\\s+пати" + R, "в " + pr[3] + " отряд");
			rule(L + "(из|без|для|у|до|от)\\s+" + pr[2] + "\\s+пати" + R, "$1 " + pr[4] + " отряда");
			rule(L + pr[1] + "\\s+пати" + R, pr[3] + " отряд");
			rule(L + pr[0] + "\\s+пати" + R, pr[3] + " отряд");
			rule(L + pr[2] + "\\s+пати" + R, pr[4] + " отряда");
		}
		rule(L + invite + "(\\s+[\\p{L}]+)?\\s+в\\s+пати" + R, "$1$2 в отряд");
		rule(L + "в\\s+пати" + R, "в отряде");
		rule(L + "(через|про|за|на)\\s+пати" + R, "$1 отряд");
		rule(L + "(из|без|для|у|до|от)\\s+пати" + R, "$1 отряда");
		rule(L + "с\\s+пати" + R, "из отряда");
		rule(L + "к\\s+пати" + R, "к отряду");
		rule(L + "по\\s+пати" + R, "по отряду");
		rule(L + "о\\s+пати" + R, "об отряде");
		rule(L + "пати\\s+так\\s+и\\s+не\\s+принял(а)?" + R, "приглашение в отряд так и не принял$1");
		rule(L + "пати\\s+полн(ая|ой)" + R, "отряд полон");
		rule(L + "пати\\s+распал(ась|ся)" + R, "отряд распался");
		rule(L + "пати" + R, "отряд");
		word("лидер", "глава отряда");
		word("лидера", "главы отряда");
		word("лидеру", "главе отряда");
		word("лидером", "главой отряда");
		word("пт", "отряд");
		// ---- buffs: dances, songs, chants first, then the word itself
		rule(L + "фулл?\\s+баф[фа]?" + R, "полное благословение");
		rule(L + "фулл?\\s+бафа" + R, "полного благословения");
		rule(L + "фулл?\\s+бафом" + R, "полным благословением");
		for (String[] f : new String[][]
		{
			// form -> lore form
			{"денс|данс", "танец"},
			{"денсы|дансы", "танцы"},
			{"денса|данса", "танца"},
			{"денсов|дансов", "танцев"},
			{"денсам|дансам", "танцам"},
			{"денсами|дансами", "танцами"},
			{"сонг", "песнь"},
			{"сонги", "песни"},
			{"сонга", "песни"},
			{"сонгов", "песен"},
			{"сонгам", "песням"},
			{"сонгами", "песнями"},
			{"чант", "напев"},
			{"чанты", "напевы"},
			{"чанта", "напева"},
			{"чантов", "напевов"},
			{"чантами", "напевами"},
			{"дебафф?", "проклятие"},
			{"дебафф?ы", "проклятия"},
			{"дебафф?ов", "проклятий"},
			{"дебафф?ами", "проклятиями"},
			{"бафф?", "благословение"},
			{"бафф?а", "благословения"},
			{"бафф?у", "благословению"},
			{"бафф?ом", "благословением"},
			{"бафф?е", "благословении"},
			{"бафф?ы", "благословения"},
			{"бафф?ов", "благословений"},
			{"бафф?ам", "благословениям"},
			{"бафф?ами", "благословениями"},
			{"бафф?ах", "благословениях"},
			{"бафф?ать", "благословлять"},
			{"(за|на)бафф?аю", "благословлю"},
			{"бафф?аю", "благословляю"},
			{"бафф?аешь", "благословляешь"},
			{"бафф?ает", "благословляет"},
			{"бафф?аем", "благословляем"},
			{"бафф?ают", "благословляют"},
			{"(на)?бафф?ай", "благословляй"},
			{"бафф?айте", "благословляйте"},
			{"бафф?ал", "благословлял"},
			{"бафф?ала", "благословляла"},
			{"бафф?али", "благословляли"},
			{"(за|на)?бафф?ну", "благословлю"},
			{"бафф?нешь", "благословишь"},
			{"бафф?нет", "благословит"},
			{"бафф?нем|бафф?нём", "благословим"},
			{"бафф?нуть", "благословить"},
			{"бафф?нул", "благословил"},
			{"бафф?нула", "благословила"},
			{"бафф?нули", "благословили"},
			{"бафф?ни", "благослови"},
			{"бафф?ер|бафф?ерша", "благословляющий"},
			{"бафф?ера|бафф?ерши", "благословляющего"},
			{"бафф?еру", "благословляющему"},
			{"бафф?ером", "благословляющим"},
			{"бафф?еры", "благословляющие"},
			{"бафф?еров", "благословляющих"},
			// ---- heals and healers
			{"хилер|хил", "целитель"},
			{"хилера|хила", "целителя"},
			{"хилеру|хилу", "целителю"},
			{"хилером|хилом", "целителем"},
			{"хилеры|хилы", "целители"},
			{"хилеров|хилов", "целителей"},
			{"хилить", "исцелять"},
			{"хилю", "исцеляю"},
			{"хилит", "исцеляет"},
			{"хилим", "исцеляем"},
			{"хилят", "исцеляют"},
			{"хиль|отхиль", "исцели"},
			{"хилил|отхилил", "исцелил"},
			{"хилила|отхилила", "исцелила"},
			{"отхилить", "исцелить"},
			{"хилка", "исцеление"},
			// ---- potions
			{"банки", "зелья"},
			{"банок", "зелий"},
			{"банка", "зелье"},
			{"банку", "зелье"},
			{"банкой", "зельем"},
			{"банкам", "зельям"},
			{"банками", "зельями"},
			// ---- monsters, places, hunting
			{"моб", "тварь"},
			{"моба", "тварь"},
			{"мобу", "твари"},
			{"мобом", "тварью"},
			{"мобе", "твари"},
			{"мобы", "твари"},
			{"мобов", "тварей"},
			{"мобам", "тварям"},
			{"мобами", "тварями"},
			{"мобах", "тварях"},
			{"кач", "охота"},
			{"кача", "охоты"},
			{"качу", "охоте"},
			{"качем", "охотой"},
			{"качаться", "охотиться"},
			{"покачаться", "поохотиться"},
			{"качаюсь", "охочусь"},
			{"качаешься", "охотишься"},
			{"качается", "охотится"},
			{"качаемся", "охотимся"},
			{"качаются", "охотятся"},
			{"покачаемся|качнёмся|качнемся", "поохотимся"},
			{"качался", "охотился"},
			{"качалась", "охотилась"},
			{"качались", "охотились"},
			{"рб", "владыка"},
			{"пк|пкшник|пкашер", "убийца"},
			{"пкшники|пкашеры", "убийцы"},
			// ---- trade, gear, loot, roles
			{"трейд", "обмен"},
			{"трейда", "обмена"},
			{"трейду", "обмену"},
			{"трейдом", "обменом"},
			{"шмот", "снаряжение"},
			{"шмота", "снаряжения"},
			{"шмотом", "снаряжением"},
			{"шмотки", "снаряжение"},
			{"лут", "добыча"},
			{"лута", "добычи"},
			{"лутом", "добычей"},
			{"танк", "страж"},
			{"танка", "стража"},
			{"танку", "стражу"},
			{"танком", "стражем"},
			{"танки", "стражи"},
			{"танков", "стражей"},
			{"лвл", "уровень"},
			{"нуб", "новичок"},
			{"нубы", "новички"},
			// ---- chat words
			{"спс|пасиб|пасибо|сенкс", "благодарю"},
			{"сорян|сори|сорри", "прости"},
			{"щас|ща", "сейчас"},
			{"ливаю", "ухожу"},
			{"ливнуть", "уйти"},
			{"ливнул", "ушёл"},
			{"го", "давай"},
		})
		{
			word("(?:" + f[0] + ")", f[1]);
		}
		// ---- agreement after the words above
		rule(L + "(у|без|для|от|до|из|с|около|возле|кроме|вокруг|мимо)\\s+тварь" + R, "$1 твари");
		rule(L + "ни\\s+один\\s+(мой|твой)\\s+благословение" + R, "ни одно $1 благословение");
		rule(L + "ни\\s+одно\\s+мой\\s+благословение" + R, "ни одно моё благословение");
		rule(L + "ни\\s+одно\\s+твой\\s+благословение" + R, "ни одно твоё благословение");
		rule(L + "ни\\s+один\\s+благословение" + R, "ни одно благословение");
		rule(L + "один\\s+благословение" + R, "одно благословение");
		rule(L + "мой\\s+благословение" + R, "моё благословение");
		rule(L + "твой\\s+благословение" + R, "твоё благословение");
		rule(L + "этот\\s+благословение" + R, "это благословение");
		rule(L + "какой\\s+благословение" + R, "какое благословение");
		rule(L + "благословение\\s+(не\\s+)?лёг" + R, "благословение $1легло");
		rule(L + "благословение\\s+(не\\s+)?вышел" + R, "благословение $1вышло");
		rule(L + "(на|за|про|в)\\s+владыка" + R, "$1 владыку");
		rule(L + "(у|с|без|для|от)\\s+владыка" + R, "$1 владыки");
		rule(L + "(на|за|про)\\s+убийца" + R, "$1 убийцу");
		rule(L + "(у|от|без|для)\\s+убийца" + R, "$1 убийцы");
		rule(L + "(?<!(?:жми|нажми)\\s)ок" + R, "хорошо");
		// ---- "кинуть" + invitation / party: to call into the band
		rule(L + "кину(\\s+тебе)?\\s+(приглашение|приглос)" + R, "пошлю$1 приглашение");
		rule(L + "кинул(а|и)?(\\s+тебе)?\\s+(приглашение|приглос)" + R, "послал$1$2 приглашение");
		rule(L + "кинуть(\\s+тебе)?\\s+(приглашение|приглос)" + R, "послать$1 приглашение");
		rule(L + "кинь(\\s+мне)?\\s+(приглашение|приглос)" + R, "пошли$1 приглашение");
		rule(L + "кину(\\s+тебе)?\\s+отряд" + R, "позову тебя в отряд");
		rule(L + "кинул(а|и)?(\\s+тебе)?\\s+отряд" + R, "позвал$1 тебя в отряд");
		rule(L + "кинуть(\\s+тебе)?\\s+отряд" + R, "позвать в отряд");
		rule(L + "кинь(\\s+мне)?\\s+отряд" + R, "позови меня в отряд");
		rule(L + "кидай(\\s+мне)?\\s+отряд" + R, "зови меня в отряд");
		// ---- "кинуть" left after the party / trade phrases: casting
		rule(L + "кинь(\\s+мне)?\\s+обмен" + R, "предложи$1 обмен");
		rule(L + "кидай(\\s+мне)?\\s+обмен" + R, "предлагай$1 обмен");
		rule(L + "кину(\\s+тебе)?\\s+обмен" + R, "предложу$1 обмен");
		rule(L + "кину\\s+сам" + R, "позову сам");
		word("кинуть", "наложить");
		word("кину", "наложу");
		word("кинул", "наложил");
		word("кинула", "наложила");
		word("кидай", "накладывай");
		word("кинь", "наложи");
		// ---- spots: «на споте» - «в угодьях»
		rule(L + "на\\s+спот" + R, "в угодья");
		rule(L + "на\\s+споте" + R, "в угодьях");
		rule(L + "(со|с)\\s+спота" + R, "из угодий");
		word("спот|споты", "угодья");
		word("спота|спотов", "угодий");
		word("споту|спотам", "угодьям");
		word("спотом|спотами", "угодьями");
		word("споте|спотах", "угодьях");
	}

	private AiSpeech()
	{
	}

	/** The line in the language of the world; {@code mage}: the shots are «заряды духа». */
	static String lore(String text, boolean mage)
	{
		if ((text == null) || text.isEmpty())
		{
			return text;
		}
		String out = text;
		out = replace(out, Pattern.compile(L + "(соски|сосок|соска|соску|сосками|сосках|сосочки)" + R, FLAGS), mage ? "заряды духа" : "заряды души", true);
		for (Rule r : RULES)
		{
			out = replace(out, r.pattern(), r.replacement(), false);
		}
		return out;
	}

	/** Replace keeping the capital letter of the matched text. */
	private static String replace(String text, Pattern p, String replacement, boolean literal)
	{
		final Matcher m = p.matcher(text);
		if (!m.find())
		{
			return text;
		}
		final StringBuilder sb = new StringBuilder();
		m.reset();
		while (m.find())
		{
			String rep = literal ? replacement : expand(m, replacement);
			if (!rep.isEmpty() && Character.isUpperCase(m.group().charAt(0)) && Character.isLowerCase(rep.charAt(0)))
			{
				rep = Character.toUpperCase(rep.charAt(0)) + rep.substring(1);
			}
			m.appendReplacement(sb, Matcher.quoteReplacement(rep));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	/** $1..$9 of the rule; a group that did not take part is empty; «глав$1» keeps the case of «лидер(ом|у|а)». */
	private static String expand(Matcher m, String replacement)
	{
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < replacement.length(); i++)
		{
			final char c = replacement.charAt(i);
			if ((c == '$') && ((i + 1) < replacement.length()) && Character.isDigit(replacement.charAt(i + 1)))
			{
				final int g = replacement.charAt(++i) - '0';
				String v = g <= m.groupCount() ? m.group(g) : null;
				if (replacement.startsWith("глав$1"))
				{
					v = v == null ? "а" : switch (v.toLowerCase())
					{
						case "ом" -> "ой";
						case "у" -> "е";
						case "а" -> "ы";
						default -> "а";
					};
				}
				sb.append(v == null ? "" : v);
			}
			else
			{
				sb.append(c);
			}
		}
		return sb.toString().replaceAll("\\s{2,}", " ");
	}

	// ---------------------------------------------------------------- the manner of the people and the craft

	/** A template line now and then gets a word of the bot's people or craft (never twice, never on a short or a faithful line). */
	static String flavor(Player bot, String text)
	{
		if ((bot == null) || (text == null) || (text.length() < FLAVOR_MIN_LENGTH) || HAS_FAITH.matcher(text).find() || (Rnd.nextDouble() >= FLAVOR_CHANCE))
		{
			return text;
		}
		final AiBot b = AiBotManager.getInstance().getBot(bot.getName());
		if (b == null)
		{
			return text;
		}
		final String[] words = Rnd.nextDouble() < 0.6 ? people(b.getPersona().race()) : craft(bot);
		if ((words == null) || (words.length == 0))
		{
			return text;
		}
		final String w = words[Rnd.get(words.length)];
		if (w.endsWith(", "))
		{
			return w + Character.toLowerCase(text.charAt(0)) + text.substring(1);
		}
		final String t = text.trim();
		final char last = t.charAt(t.length() - 1);
		return t + ((last == '.') || (last == '!') || (last == '?') ? " " : ". ") + w;
	}

	private static String[] people(String race)
	{
		return switch (race == null ? "" : race)
		{
			case "ORC" -> new String[]
			{
				"Слава Паагрио!",
				"Во имя Паагрио, ",
				"Честь и сила!"
			};
			case "DARK_ELF" -> new String[]
			{
				"Шилен видит.",
				"Во тьме Шилен, ",
				"Так шепчет Шилен."
			};
			case "ELF" -> new String[]
			{
				"Да хранит тебя Ева.",
				"Свет Евы с нами, ",
				"Пусть воды Евы будут спокойны."
			};
			case "DWARF" -> new String[]
			{
				"Мафр свидетель.",
				"Клянусь Мафр, ",
				"Выгода любит порядок."
			};
			default -> new String[]
			{
				"Да хранит нас Эйнхазад.",
				"Именем Эйнхазад, ",
				"Свет Эйнхазад с нами."
			};
		};
	}

	private static String[] craft(Player p)
	{
		final int id = p.getPlayerClass().getId();
		if (AiGroup.isHealer(p))
		{
			return new String[]
			{
				"Да исцелит нас свет.",
				"Раны заживут, ",
			};
		}
		if (AiGroup.isBuffer(p))
		{
			return new String[]
			{
				"Да пребудет с вами благословение.",
				"Сила слова со мной, "
			};
		}
		if (AiGroup.isTank(p))
		{
			return new String[]
			{
				"Клянусь честью.",
				"Мой щит с тобой, "
			};
		}
		if ((id == 9) || (id == 24) || (id == 37) || (id == 92) || (id == 102) || (id == 109))
		{
			return new String[]
			{
				"Стрела найдёт цель.",
				"Глаз верен, "
			};
		}
		if (p.getPlayerClass().isMage())
		{
			return new String[]
			{
				"Магия не лжёт.",
				"Стихии свидетели, "
			};
		}
		return new String[]
		{
			"Сталь решит.",
			"Клинок наготове, "
		};
	}
}
