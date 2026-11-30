/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (user quiz 18.11: "English names in the spirit of the lore"): clan names, mottos (Russian) and titles. Data only.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Random;
import java.util.Set;

/**
 * Names of the bots' clans: an English word of the clan's nature and a word of the founder's people (Paagrio, Shilen, Eva, Maphr,
 * Einhasad...) or a band noun, CamelCase up to 16 letters (the client has no Cyrillic). The motto is Russian, by the nature.
 */
final class AiClanNames
{
	/** Titles the clan code sets over the bots' heads (latin, up to 16 characters). */
	static final Set<String> TITLES = Set.of("Leader", "Officer", "Recruit", "Treasurer", "War Veteran", "Avenger", "Raider", "Lord", "Siege Hero", "Member");

	private static final String[] CRUEL =
	{
		"Blood",
		"Grim",
		"Black",
		"Dread",
		"Bone",
		"Ashen",
		"Venom",
		"Cruel"
	};
	private static final String[] WAR =
	{
		"Iron",
		"Storm",
		"War",
		"Steel",
		"Red",
		"Thunder",
		"Wild",
		"Fury"
	};
	private static final String[] GREED =
	{
		"Gold",
		"Coin",
		"Amber",
		"Gilded",
		"Silk",
		"Jade",
		"Rich",
		"Crown"
	};
	private static final String[] HONOR =
	{
		"Oath",
		"Silver",
		"True",
		"Valor",
		"Sworn",
		"Noble",
		"White",
		"Proud"
	};
	private static final String[] KIND =
	{
		"Dawn",
		"Hearth",
		"Kin",
		"Bright",
		"Green",
		"Warm",
		"Free",
		"Merry"
	};
	private static final String[] NOUNS =
	{
		"Fang",
		"Guard",
		"Legion",
		"Pact",
		"Order",
		"Band",
		"Wolves",
		"Ravens",
		"Hounds",
		"Banner",
		"Brood",
		"Watch",
		"Host",
		"Blades",
		"Shields",
		"Hand",
		"Circle",
		"Tide",
		"Flame",
		"Thorns"
	};

	private AiClanNames()
	{
	}

	private static String[] race(String race)
	{
		return switch (race)
		{
			case "ORC" -> new String[]
			{
				"Paagrio",
				"Totem",
				"Ember",
				"Tusk",
				"Ash",
				"Drum"
			};
			case "DARK_ELF" -> new String[]
			{
				"Shilen",
				"Veil",
				"Shadow",
				"Night",
				"Spider",
				"Moon"
			};
			case "ELF" -> new String[]
			{
				"Eva",
				"Willow",
				"Leaf",
				"Spring",
				"Pearl",
				"Mist"
			};
			case "DWARF" -> new String[]
			{
				"Maphr",
				"Anvil",
				"Forge",
				"Hammer",
				"Vein",
				"Gear"
			};
			default -> new String[]
			{
				"Einhasad",
				"Lion",
				"Sword",
				"Aden",
				"Gludio",
				"Eagle"
			};
		};
	}

	private static String[] style(AiClan.Style s)
	{
		return switch (s)
		{
			case CRUEL -> CRUEL;
			case WAR -> WAR;
			case GREED -> GREED;
			case HONOR -> HONOR;
			case KIND -> KIND;
		};
	}

	/** A name: "BloodPaagrio", "OathOfEinhasad", "IronWolves", "ShilenVeil"... up to 16 letters. */
	static String name(AiClan.Style s, String raceKey, Random r)
	{
		final String[] adj = style(s);
		final String[] people = race(raceKey);
		for (int i = 0; i < 12; i++)
		{
			final String a = adj[r.nextInt(adj.length)];
			final String p = people[r.nextInt(people.length)];
			final String n = NOUNS[r.nextInt(NOUNS.length)];
			final String name = switch (r.nextInt(4))
			{
				case 0 -> a + p;
				case 1 -> a + n;
				case 2 -> p + n;
				default -> n + "Of" + p;
			};
			if ((name.length() >= 4) && (name.length() <= 16))
			{
				return name;
			}
		}
		return adj[0] + NOUNS[r.nextInt(NOUNS.length)];
	}

	/** A motto of the clan's nature (Russian - the chat translit shows it to the client). */
	static String motto(AiClan.Style s, Random r)
	{
		final String[] list = switch (s)
		{
			case CRUEL -> new String[]
			{
				"Слабые платят сильным.",
				"Кровь — лучшая печать договора.",
				"Кто не с нами — тот добыча.",
				"Страх держит крепче клятвы.",
				"Мы не прощаем. Мы помним.",
				"Пусть враги считают свои раны."
			};
			case WAR -> new String[]
			{
				"Пока звенит сталь — мы живы.",
				"Вперёд, и только вперёд.",
				"Битва — наш дом, победа — наша песня.",
				"Щит к щиту, клинок к клинку.",
				"Мы приходим первыми и уходим последними.",
				"Где бой — там и мы."
			};
			case GREED -> new String[]
			{
				"Каждая монета знает свою казну.",
				"Сначала выгода, потом слава.",
				"Золото не предаёт.",
				"Купим то, чего нельзя взять силой.",
				"Счёт любит точность.",
				"Богатый клан — живой клан."
			};
			case HONOR -> new String[]
			{
				"Слово дано — слово сдержано.",
				"Честь дороже жизни.",
				"Мы стоим за своих до конца.",
				"Не бьём в спину, не бежим с поля.",
				"Верность — наш щит.",
				"Правда сильнее меча."
			};
			case KIND -> new String[]
			{
				"Своих не бросаем.",
				"Вместе теплее у костра.",
				"Каждый нужен, каждый важен.",
				"Делим хлеб и добычу поровну.",
				"Рука помощи — тоже оружие.",
				"Дом там, где ждут свои."
			};
		};
		return list[r.nextInt(list.length)];
	}
}
