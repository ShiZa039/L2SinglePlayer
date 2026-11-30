/*
 * This file is part of the L2J Mobius project (AI bots module).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * N1c: the memory of past generations. When the bots are wiped ({@code //aibot wipe confirm}) each one becomes an
 * {@link Ancestor} in {@code data/aibots/legacy.json}: who it was, a short life (biography, legend, last chapters, memories) and
 * its ties to players and bots. A new bot gets 1-2 of them as {@link AiPersona.Heritage} - a mother, a grandfather, an older
 * sister if they share a race, otherwise a friend, a neighbour, a comrade-in-arms, a mentor. It did not live that life: it heard
 * the stories. The chat prompt names them in one line, and tells the stories only when they come up - the name, the kin word
 * ("мама", "дед"...), the past, or a speaker the ancestor knew (AiPersona.heritageStories). Each ancestor goes to the
 * least-told first, so the whole generation is remembered by someone.
 */
final class AiLegacy
{
	private static final Logger LOGGER = Logger.getLogger(AiLegacy.class.getName());
	static final Path FILE = Path.of("data", "aibots", "legacy.json");
	private static final int MAX_MEMORIES = 6;
	private static final int MAX_CHAPTERS = 3;
	private static final int MAX_TIES = 4;

	/** What an ancestor thought of one person: name, a bot or a player, the feeling in words with the remembered notes. */
	record Tie(String name, boolean bot, String text)
	{
	}

	/**
	 * A bot of a past generation.
	 * @param fate how it left the world, e.g. "ушла из мира на 34 уровне, Artisan (06.11.2026)"
	 * @param given how many bots of later generations carry its memory
	 */
	record Ancestor(String name, String race, boolean female, String cls, int level, String origin, String bio, String legend, List<String> chapters, List<String> memories, List<Tie> ties, String fate, int given)
	{
		Ancestor withGiven(int n)
		{
			return new Ancestor(name, race, female, cls, level, origin, bio, legend, chapters, memories, ties, fate, n);
		}

		String raceWord()
		{
			return switch (race)
			{
				case "ELF" -> female ? "эльфийка" : "эльф";
				case "DARK_ELF" -> female ? "тёмная эльфийка" : "тёмный эльф";
				case "ORC" -> female ? "орчиха" : "орк";
				case "DWARF" -> female ? "гномка" : "гном";
				default -> female ? "женщина из рода людей" : "человек";
			};
		}
	}

	private static final List<Ancestor> POOL = new CopyOnWriteArrayList<>();
	private static volatile boolean _loaded;

	private AiLegacy()
	{
	}

	// ---------------------------------------------------------------- the pool

	private static synchronized void ensureLoaded()
	{
		if (_loaded)
		{
			return;
		}
		POOL.clear();
		try
		{
			if (Files.exists(FILE))
			{
				for (Object o : AiData.getList(AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8)), "ancestors"))
				{
					final Ancestor a = fromJson(o);
					if (a != null)
					{
						POOL.add(a);
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiLegacy: cannot read " + FILE.toAbsolutePath() + ": " + e.getMessage());
		}
		_loaded = true;
		LOGGER.info("AiLegacy: " + POOL.size() + " ancestor(s) of past generations.");
	}

	private static synchronized void save()
	{
		final List<Object> list = new ArrayList<>();
		for (Ancestor a : POOL)
		{
			list.add(toJson(a));
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("comment", "AI bots of past generations (N1c, //aibot wipe). Every new bot hears the stories of 1-2 of them (memory/<bot>.json -> heritage). given = how many bots carry the memory.");
		root.put("ancestors", list);
		AiChronicle.writeAtomic(FILE, AiLlm.toJsonText(root));
	}

	static int size()
	{
		ensureLoaded();
		return POOL.size();
	}

	/**
	 * A wiped bot becomes an ancestor (called by the wipe before its memory file goes to the archive).
	 * @param persona the bot's memory file content (AiPersona JSON)
	 * @param cls class at the wipe (e.g. "ARTISAN")
	 * @param level level at the wipe
	 */
	static Ancestor fromPersona(Object persona, String cls, int level)
	{
		final String name = AiData.getString(persona, "name", "?");
		final boolean female = AiData.getBoolean(persona, "female", false);
		final List<String> chapters = new ArrayList<>();
		final List<?> ch = AiData.getList(persona, "chapters");
		for (int i = Math.max(0, ch.size() - MAX_CHAPTERS); i < ch.size(); i++)
		{
			chapters.add(AiChronicle.cut(String.valueOf(ch.get(i)), 200));
		}
		final List<String> memories = new ArrayList<>();
		final List<?> mem = AiData.getList(persona, "memories");
		for (int i = Math.max(0, mem.size() - MAX_MEMORIES); i < mem.size(); i++)
		{
			final String text = AiData.getString(mem.get(i), "text", "");
			if (!text.isBlank())
			{
				memories.add(AiChronicle.cut(text, 200));
			}
		}
		final List<Object[]> rel = new ArrayList<>();
		for (Object o : AiData.getList(persona, "relations"))
		{
			final int affinity = AiData.getInt(o, "affinity");
			final int meetings = AiData.getInt(o, "meetings");
			final int theyKilled = AiData.getInt(o, "theyKilledMe");
			final int iKilled = AiData.getInt(o, "iKilledThem");
			final boolean grudge = AiData.getBoolean(o, "grudge", false);
			final StringBuilder text = new StringBuilder(feeling(affinity, grudge, female));
			if (theyKilled > 0)
			{
				text.append(female ? ", убил её " : ", убил его ").append(theyKilled).append(theyKilled == 1 ? " раз" : " раз(а)");
			}
			if (iKilled > 0)
			{
				text.append(female ? ", она убила его " : ", он убил его ").append(iKilled).append(" раз(а)");
			}
			final List<?> notes = AiData.getList(o, "notes");
			for (int i = Math.max(0, notes.size() - 2); i < notes.size(); i++)
			{
				text.append("; «").append(AiChronicle.cut(String.valueOf(notes.get(i)), 140)).append('»');
			}
			final double weight = Math.abs(affinity) + (meetings * 5) + ((theyKilled + iKilled) * 30) + (grudge ? 50 : 0);
			rel.add(new Object[]
			{
				weight,
				new Tie(AiData.getString(o, "name", "?"), AiData.getBoolean(o, "bot", false), text.toString())
			});
		}
		rel.sort(Comparator.comparingDouble(r -> -((Double) r[0])));
		final List<Tie> ties = new ArrayList<>();
		for (int i = 0; (i < rel.size()) && (i < MAX_TIES); i++)
		{
			ties.add((Tie) rel.get(i)[1]);
		}
		final String date = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"));
		final String fate = (female ? "ушла" : "ушёл") + " из мира на " + level + " уровне, " + niceClass(cls) + " (" + date + ")";
		return new Ancestor(name, AiData.getString(persona, "race", "HUMAN"), female, niceClass(cls), level, AiData.getString(persona, "origin", ""), AiChronicle.cut(AiData.getString(persona, "bio", ""), 600), AiChronicle.cut(AiData.getString(persona, "legend", ""), 400), chapters, memories, ties, fate, 0);
	}

	private static String feeling(int affinity, boolean grudge, boolean female)
	{
		if (grudge && (affinity < 0))
		{
			return "кровный враг, " + (female ? "она" : "он") + " поклял" + (female ? "ась" : "ся") + " отомстить";
		}
		if (affinity <= -40)
		{
			return "враг";
		}
		if (affinity < -10)
		{
			return "не доверял" + (female ? "а" : "");
		}
		if (affinity >= 60)
		{
			return "близкий друг";
		}
		if (affinity >= 20)
		{
			return "добрый знакомый";
		}
		return "знакомый";
	}

	/** "ARTISAN" -> "Artisan", "ELVEN_FIGHTER" -> "Elven Fighter". */
	static String niceClass(String cls)
	{
		final StringBuilder sb = new StringBuilder();
		for (String w : cls.toLowerCase(Locale.ROOT).split("_"))
		{
			if (!w.isEmpty())
			{
				sb.append(sb.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
			}
		}
		return sb.toString();
	}

	/** The wiped generation joins the pool (names already in it are replaced: a later life of the same name). */
	static synchronized void addGeneration(List<Ancestor> generation)
	{
		ensureLoaded();
		for (Ancestor a : generation)
		{
			POOL.removeIf(o -> o.name().equalsIgnoreCase(a.name()));
			POOL.add(a);
		}
		save();
		LOGGER.info("AiLegacy: " + generation.size() + " ancestor(s) added, " + POOL.size() + " in the pool.");
	}

	// ---------------------------------------------------------------- a new bot hears the stories

	private static final String[] KIN_F =
	{
		"мать",
		"старшая сестра",
		"бабушка",
		"тётя",
		"двоюродная сестра"
	};
	private static final String[] KIN_M =
	{
		"отец",
		"старший брат",
		"дед",
		"дядя",
		"двоюродный брат"
	};
	private static final String[] OTHER_F =
	{
		"подруга",
		"соседка",
		"сослуживица",
		"наставница",
		"знакомая по таверне",
		"спутница в походах"
	};
	private static final String[] OTHER_M =
	{
		"друг",
		"сосед",
		"сослуживец",
		"наставник",
		"знакомый по таверне",
		"побратим"
	};

	/**
	 * 1-2 ancestors for a new bot: the first of its race if there is one (kin, 3 in 4), the second of any race; always the ones
	 * the fewest bots remember. Saved {@code given} counts.
	 * @param race the new bot's race (Mobius Race name)
	 * @param name the new bot's name (seeds the choice)
	 * @return the heritage, empty if the pool is empty
	 */
	static synchronized List<AiPersona.Heritage> assign(String race, String name)
	{
		ensureLoaded();
		final List<AiPersona.Heritage> out = new ArrayList<>();
		if (POOL.isEmpty())
		{
			return out;
		}
		final Random r = new Random(name.toLowerCase(Locale.ROOT).hashCode() * 131L + System.nanoTime());
		final int count = Math.min(POOL.size(), r.nextDouble() < 0.5 ? 1 : 2);
		final Set<String> takenNames = new java.util.HashSet<>();
		final Set<String> takenLinks = new java.util.HashSet<>();
		for (int i = 0; i < count; i++)
		{
			final boolean wantKin = i == 0;
			Ancestor pick = null;
			int bestGiven = Integer.MAX_VALUE;
			double bestTie = 2;
			for (Ancestor a : POOL)
			{
				if (takenNames.contains(a.name().toLowerCase(Locale.ROOT)))
				{
					continue;
				}
				final boolean sameRace = a.race().equals(race);
				// Kin first: among the same race only; if the race has nobody, anyone.
				if (wantKin && !sameRace && POOL.stream().anyMatch(o -> o.race().equals(race) && !takenNames.contains(o.name().toLowerCase(Locale.ROOT))))
				{
					continue;
				}
				final double tie = r.nextDouble();
				if ((a.given() < bestGiven) || ((a.given() == bestGiven) && (tie < bestTie)))
				{
					pick = a;
					bestGiven = a.given();
					bestTie = tie;
				}
			}
			if (pick == null)
			{
				break;
			}
			final boolean kin = pick.race().equals(race) && (r.nextDouble() < 0.75);
			final String[] words = kin ? (pick.female() ? KIN_F : KIN_M) : (pick.female() ? OTHER_F : OTHER_M);
			String link = words[r.nextInt(words.length)];
			for (int tries = 0; (tries < 10) && (takenLinks.contains(link) || (parent(link) && takenLinks.stream().anyMatch(AiLegacy::parent))); tries++)
			{
				link = words[r.nextInt(words.length)]; // One mother, one father, no two "дед" stories.
			}
			takenNames.add(pick.name().toLowerCase(Locale.ROOT));
			takenLinks.add(link);
			final Ancestor given = pick.withGiven(pick.given() + 1);
			POOL.set(POOL.indexOf(pick), given);
			out.add(new AiPersona.Heritage(link, given));
		}
		save();
		LOGGER.info("AiLegacy: " + name + " hears the stories of " + out.stream().map(h -> h.who().name() + " (" + h.link() + ")").toList());
		return out;
	}

	private static boolean parent(String link)
	{
		return link.equals("мать") || link.equals("отец");
	}

	/** Word stems in a chat line that bring up an ancestor of this link (Russian, any case). */
	static List<String> stems(String link)
	{
		final List<String> s = new ArrayList<>();
		if (link.contains("мать"))
		{
			s.addAll(List.of("мать", "мам", "матер", "матушк", "матуш"));
		}
		if (link.contains("отец"))
		{
			s.addAll(List.of("отец", "отц", "пап", "батюшк", "батя", "бати"));
		}
		if (link.contains("сестр"))
		{
			s.add("сестр");
		}
		if (link.contains("брат"))
		{
			s.add("брат");
		}
		if (link.contains("бабушк"))
		{
			s.addAll(List.of("бабушк", "бабул", "бабк"));
		}
		if (link.contains("дед"))
		{
			s.add("дед");
		}
		if (link.contains("тёт"))
		{
			s.addAll(List.of("тёт", "тетя", "тети", "тетю", "тетей"));
		}
		if (link.contains("дяд"))
		{
			s.add("дяд");
		}
		if (link.contains("друг") || link.contains("подруг"))
		{
			s.addAll(List.of("друг", "подруг", "друз"));
		}
		if (link.contains("сосед"))
		{
			s.add("сосед");
		}
		if (link.contains("сослужив"))
		{
			s.add("сослужив");
		}
		if (link.contains("наставни"))
		{
			s.addAll(List.of("наставни", "учител"));
		}
		if (link.contains("знаком"))
		{
			s.add("знаком");
		}
		if (link.contains("побратим"))
		{
			s.add("побратим");
		}
		if (link.contains("спутниц"))
		{
			s.add("спутниц");
		}
		return s;
	}

	/** Words that bring up all the stories at once: the past, the kin, the old heroes. */
	static final List<String> PAST_WORDS = List.of("предк", "родня", "родные", "родных", "родни", "родственн", "родител", "семья", "семье", "семьи", "семью", "семей", "поколени", "старые герои", "старых героев", "легенд", "предани", "кто тебя растил", "о прошлом", "твоё прошлое", "твое прошлое");

	// ---------------------------------------------------------------- JSON

	static Map<String, Object> toJson(Ancestor a)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", a.name());
		m.put("race", a.race());
		m.put("female", a.female());
		m.put("class", a.cls());
		m.put("level", (double) a.level());
		m.put("origin", a.origin());
		m.put("bio", a.bio());
		m.put("legend", a.legend());
		m.put("chapters", new ArrayList<Object>(a.chapters()));
		m.put("memories", new ArrayList<Object>(a.memories()));
		final List<Object> ties = new ArrayList<>();
		for (Tie t : a.ties())
		{
			final Map<String, Object> tm = new LinkedHashMap<>();
			tm.put("name", t.name());
			tm.put("bot", t.bot());
			tm.put("text", t.text());
			ties.add(tm);
		}
		m.put("ties", ties);
		m.put("fate", a.fate());
		m.put("given", (double) a.given());
		return m;
	}

	static Ancestor fromJson(Object o)
	{
		if (o == null)
		{
			return null;
		}
		final List<String> chapters = new ArrayList<>();
		for (Object c : AiData.getList(o, "chapters"))
		{
			chapters.add(String.valueOf(c));
		}
		final List<String> memories = new ArrayList<>();
		for (Object c : AiData.getList(o, "memories"))
		{
			memories.add(String.valueOf(c));
		}
		final List<Tie> ties = new ArrayList<>();
		for (Object t : AiData.getList(o, "ties"))
		{
			ties.add(new Tie(AiData.getString(t, "name", "?"), AiData.getBoolean(t, "bot", false), AiData.getString(t, "text", "")));
		}
		return new Ancestor(AiData.getString(o, "name", "?"), AiData.getString(o, "race", "HUMAN"), AiData.getBoolean(o, "female", false), AiData.getString(o, "class", ""), AiData.getInt(o, "level"), AiData.getString(o, "origin", ""), AiData.getString(o, "bio", ""), AiData.getString(o, "legend", ""), chapters, memories, ties, AiData.getString(o, "fate", ""), AiData.getInt(o, "given"));
	}
}
