/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11 «живые разговоры» (квиз 18.11: «я пишу основу», «вспоминают по кускам», «часть ботов — родня», «тайна — только близким»,
 * «цель — перевес, а не приказ», «каждому новому боту — красивая и не одинаковая биография»).
 * No core calls: everything comes from the persona, the library (kb\bio_library.json) and other bots' personas.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The past of a bot: a 2-3 page biography assembled once, when the bot first enters the world, from the pieces of
 * {@code kb\bio_library.json} written by Claude - homeland, father, mother, the elders, brothers and sisters, kin among the living
 * bots, habits, tastes, views of the other races, the goal of its life, its dream; and, returning bit by bit (the bots are the
 * Awakened, who woke remembering only their name), childhood, teacher, faith, the friend of its youth, its loss, its fear and its
 * secret.
 * <ul>
 * <li><b>Unique</b>: every piece is picked among the least used by all the saved bots (counted from {@code data\aibots\memory\*.json}
 * at start), so two bots do not get the same story while the library has unused pieces.</li>
 * <li><b>Coherent</b>: the ancestors of the past generation (AiLegacy, "мать", "отец", "дед"...) take their slot in the family; the
 * friend of the youth, the lost comrade and the teacher have one name each through all the sections; the Russian forms follow
 * the bot's sex ([м|ж]) and the other person's ((м|ж)).</li>
 * <li><b>Memory returns</b>: the sections of the present (homeland, family, habits, goal, dream...) are known from the start; the
 * others come back at levels {@link #RECALL_LEVELS} or, earlier, with a chance at strong events (a death, a profession, meeting
 * kin) - "вчера вспомнил...". A bot that already has the level remembers them silently (the first start of Core 18.11).</li>
 * <li><b>Kin</b>: about {@value #KIN_CHANCE} of the new dossiers link the bot with a living bot of its race (brother, sister,
 * cousin) - a close friend in the relations ({@link AiPersona#adjust}), both families mention it.</li>
 * <li><b>Goal</b>: shifts the character a little ({@link #shift}, at most 0.1 per trait - a lean, not an order) and goes into the
 * strategy prompt.</li>
 * </ul>
 * Saved inside the persona ({@code data\aibots\memory\<bot>.json}, key "dossier").
 */
final class AiDossier
{
	private static final Logger LOGGER = Logger.getLogger(AiDossier.class.getName());

	/** Level at which a section comes back to the bot (0 = known from the start). */
	static final Map<String, Integer> RECALL_LEVELS = new LinkedHashMap<>();
	/** Section key -> title in Russian. */
	static final Map<String, String> TITLES = new LinkedHashMap<>();
	static
	{
		section("origin", "Родина", 0);
		section("father", "Отец", 0);
		section("mother", "Мать", 0);
		section("grand", "Старшие в роду", 0);
		section("siblings", "Братья и сёстры", 0);
		section("kin", "Родня среди Пробуждённых", 0);
		section("habits", "Привычки", 0);
		section("tastes", "Что любит и чего не выносит", 0);
		section("views", "О других народах", 0);
		section("goal", "Цель в жизни", 0);
		section("dream", "Мечта", 0);
		section("childhood", "Детство", 10);
		section("teacher", "Наставник", 20);
		section("faith", "Вера", 25);
		section("friendship", "Друг юности", 35);
		section("loss", "Потеря", 45);
		section("fear", "Страх", 55);
		section("secret", "Тайна", 70);
	}

	private static void section(String key, String title, int level)
	{
		TITLES.put(key, title);
		RECALL_LEVELS.put(key, level);
	}

	/** Share of new dossiers that link the bot with a living bot of its race (each link makes two bots kin: ~20 % in pairs). */
	static final double KIN_CHANCE = 0.12;
	/** Trust from which a bot tells its secret (quiz 18.11: «только близким»). */
	static final int SECRET_TRUST = 60;
	/** A recalled section counts as "just remembered" this long (the bot may bring it up). */
	static final long FRESH_MS = 48 * 60 * 60_000L;

	private static volatile Object _lib;
	/** Piece reference ("origins.HUMAN.3") -> how many saved bots use it. */
	private static final Map<String, Integer> USAGE = new ConcurrentHashMap<>();

	/** One part of the past. */
	static final class Section
	{
		final String key;
		final String text;
		volatile boolean recalled;
		volatile long recalledAt;

		Section(String key, String text, boolean recalled, long recalledAt)
		{
			this.key = key;
			this.text = text;
			this.recalled = recalled;
			this.recalledAt = recalledAt;
		}

		String title()
		{
			return TITLES.getOrDefault(key, key);
		}

		boolean fresh()
		{
			return recalled && (recalledAt > 0) && ((System.currentTimeMillis() - recalledAt) < FRESH_MS);
		}
	}

	/** A living bot of the same blood. */
	record Kin(String name, String link)
	{
	}

	private final Map<String, Section> _sections = new LinkedHashMap<>();
	private final List<String> _picks = new ArrayList<>();
	private final List<Kin> _kin = new java.util.concurrent.CopyOnWriteArrayList<>();
	private final Map<String, Double> _shift = new LinkedHashMap<>();
	private String _home = "";
	private String _homeIn = "";
	private String _goalId = "";
	private String _goalLean = "";
	private long _created;

	private AiDossier()
	{
	}

	// ---------------------------------------------------------------- library

	/** Reads kb\bio_library.json and counts the pieces used by every saved bot (AiLife.init, //aibot reload). */
	static synchronized void load()
	{
		_lib = AiData.readKb("bio_library.json");
		USAGE.clear();
		int dossiers = 0;
		if (Files.isDirectory(AiPersona.DIR))
		{
			try (DirectoryStream<Path> files = Files.newDirectoryStream(AiPersona.DIR, "*.json"))
			{
				for (Path f : files)
				{
					try
					{
						final Object d = AiData.get(AiData.parseJson(Files.readString(f, StandardCharsets.UTF_8)), "dossier");
						if (d != null)
						{
							dossiers++;
							for (Object ref : AiData.getList(d, "picks"))
							{
								USAGE.merge(String.valueOf(ref), 1, Integer::sum);
							}
						}
					}
					catch (Exception e)
					{
						// A broken persona file is reported by AiPersona.load.
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("AiDossier: cannot list " + AiPersona.DIR.toAbsolutePath() + ": " + e.getMessage());
			}
		}
		LOGGER.info("AiDossier: library " + (_lib == null ? "MISSING (kb\\bio_library.json - run setup\\09)" : "loaded") + ", " + dossiers + " saved dossier(s), " + USAGE.size() + " piece(s) in use.");
	}

	static boolean ready()
	{
		return _lib != null;
	}

	// ---------------------------------------------------------------- creation

	/**
	 * Assembles the dossier of a bot entering the world for the first time (or the first time since Core 18.11).
	 * @param p the persona (race, sex, heritage)
	 * @param role the calling (AiCareer.Role name)
	 * @param level the level now - sections of lower recall levels are remembered silently
	 * @return the dossier, or {@code null} without the library
	 */
	static AiDossier create(AiPersona p, String role, int level)
	{
		final Object lib = _lib;
		if (lib == null)
		{
			return null;
		}
		final String race = AiData.get(AiData.get(lib, "origins"), p.race()) == null ? "HUMAN" : p.race();
		final boolean female = p.isFemale();
		final Random r = new Random((p.getName().toLowerCase(Locale.ROOT).hashCode() * 104729L) ^ System.nanoTime());
		final AiDossier d = new AiDossier();
		d._created = System.currentTimeMillis();
		final Set<String> usedNames = new HashSet<>();
		usedNames.add(p.getName().toLowerCase(Locale.ROOT));
		final Map<String, String> vars = new LinkedHashMap<>();
		vars.put("name", p.getName());
		vars.put("god", AiData.getString(AiData.get(lib, "gods"), race, "Эйнхазад"));
		vars.put("god_dat", AiData.getString(AiData.get(lib, "gods_dat"), race, "Эйнхазад"));

		// Homeland.
		final Object origin = d.pick(lib, "origins", race, r);
		d._home = AiData.getString(origin, "place", "");
		d._homeIn = AiData.getString(origin, "in", "");
		vars.put("home_in", d._homeIn);
		vars.put("town_in", AiData.getString(AiData.get(lib, "towns_in"), AiData.getString(origin, "town", ""), "в " + AiData.getString(origin, "town", "Глудине")));

		// People of the story: one name each through all the sections.
		final boolean friendFemale = r.nextBoolean();
		final boolean lostFemale = r.nextInt(3) == 0;
		final Object friendship = d.pickWhere(lib, "friendship", null, r, o -> AiData.getBoolean(o, "ff", false) == friendFemale);
		final Object role0 = AiData.get(AiData.get(lib, "teachers"), role);
		final Object teacher = d.pick(lib, "teachers", role0 == null ? "MELEE" : role, r);
		vars.put("friend", name(lib, race, friendFemale, r, usedNames));
		vars.put("teacher", name(lib, race, AiData.getBoolean(teacher, "tf", false), r, usedNames));
		vars.put("lost", name(lib, race, lostFemale, r, usedNames));

		// Family: the ancestors of the past generation take their slots.
		final Map<String, AiPersona.Heritage> heritage = new LinkedHashMap<>();
		for (AiPersona.Heritage h : p.heritage())
		{
			heritage.put(h.link(), h);
		}
		final AiPersona.Heritage hf = heritage.get("отец");
		final AiPersona.Heritage hm = heritage.get("мать");
		final String father = hf != null ? hf.who().name() : name(lib, race, false, r, usedNames);
		final String mother = hm != null ? hm.who().name() : name(lib, race, true, r, usedNames);
		vars.put("father", father);
		vars.put("mother", mother);
		d.put("origin", fill(AiData.getString(origin, "text", ""), female, null, vars));
		d.put("father", hf != null ? ancestorLine("Отец", hf, female) : "Отец — " + father + ", " + fill(d.pickText(lib, "father", race, r), female, null, vars) + "; " + fill(d.pickText(lib, "father_fate", null, r), female, null, vars) + ".");
		d.put("mother", hm != null ? ancestorLine("Мать", hm, female) : "Мать — " + mother + ", " + fill(d.pickText(lib, "mother", race, r), female, null, vars) + "; " + fill(d.pickText(lib, "mother_fate", null, r), female, null, vars) + ".");
		final AiPersona.Heritage hg = heritage.containsKey("дед") ? heritage.get("дед") : heritage.get("бабушка");
		if (hg != null)
		{
			d.put("grand", ancestorLine(hg.link().equals("дед") ? "Дед" : "Бабушка", hg, female));
		}
		else
		{
			final String grand = d.pickText(lib, "grand", race, r);
			final boolean grandFemale = grand.startsWith("Бабк") || grand.startsWith("Прабабк");
			vars.put("grand", name(lib, race, grandFemale, r, usedNames));
			d.put("grand", fill(grand, female, null, vars));
		}
		final List<String> siblings = new ArrayList<>();
		for (String link : List.of("старшая сестра", "старший брат"))
		{
			final AiPersona.Heritage hs = heritage.get(link);
			if (hs != null)
			{
				siblings.add(ancestorLine(link.equals("старшая сестра") ? "Старшая сестра" : "Старший брат", hs, female));
			}
		}
		final int count = siblings.isEmpty() ? (r.nextInt(10) < 4 ? 0 : r.nextInt(10) < 7 ? 1 : 2) : 0;
		for (int i = 0; i < count; i++)
		{
			final boolean sf = r.nextBoolean();
			siblings.add((sf ? "Сестра " : "Брат ") + name(lib, race, sf, r, usedNames) + " " + fill(d.pickText(lib, "sibling_fate", null, r), female, sf, vars) + ".");
		}
		d.put("siblings", siblings.isEmpty() ? (female ? "Единственная дочь в семье." : "Единственный сын в семье.") : String.join(" ", siblings));

		// The present self.
		final List<String> habits = new ArrayList<>();
		for (int i = 0; i < 3; i++)
		{
			habits.add(fill(d.pickText(lib, "habits", null, r), female, null, vars));
		}
		d.put("habits", "Привычки: " + String.join("; ", habits) + ".");
		d.put("tastes", cap(fill(d.pickText(lib, "likes", null, r), female, null, vars)) + "; " + fill(d.pickText(lib, "likes", null, r), female, null, vars) + ". Зато " + fill(d.pickText(lib, "dislikes", null, r), female, null, vars) + ", а ещё " + fill(d.pickText(lib, "dislikes", null, r), female, null, vars) + ".");
		d.put("views", fill(d.pickText(lib, "views", race, r), female, null, vars));
		final Object goal = d.pick(lib, "goals", null, r);
		d._goalId = AiData.getString(goal, "id", "");
		d._goalLean = AiData.getString(goal, "lean", "");
		if (AiData.get(goal, "shift") instanceof Map<?, ?> shift)
		{
			for (Map.Entry<?, ?> e : shift.entrySet())
			{
				d._shift.put(String.valueOf(e.getKey()), Math.max(-0.1, Math.min(0.1, ((Number) e.getValue()).doubleValue())));
			}
		}
		d.put("goal", fill(AiData.getString(goal, "text", ""), female, lostFemale, vars));
		d.put("dream", fill(d.pickText(lib, "dreams", null, r), female, null, vars));

		// The past that returns.
		d.put("childhood", fill(d.pickText(lib, "childhood", race, r), female, null, vars));
		d.put("teacher", fill(AiData.getString(teacher, "text", ""), female, null, vars));
		d.put("faith", fill(d.pickText(lib, "faith", race, r), female, null, vars));
		d.put("friendship", fill(AiData.getString(friendship, "text", ""), female, friendFemale, vars));
		d.put("loss", fill(d.pickText(lib, "losses", null, r), female, lostFemale, vars));
		d.put("fear", fill(d.pickText(lib, "fears", null, r), female, null, vars));
		d.put("secret", fill(d.pickText(lib, "secrets", null, r), female, null, vars));
		for (Section s : d._sections.values())
		{
			s.recalled = RECALL_LEVELS.getOrDefault(s.key, 0) <= level; // Silently: the bot already lived that long.
		}
		for (String ref : d._picks)
		{
			USAGE.merge(ref, 1, Integer::sum);
		}
		return d;
	}

	private void put(String key, String text)
	{
		_sections.put(key, new Section(key, text, RECALL_LEVELS.getOrDefault(key, 0) == 0, 0));
	}

	/** "Мать — Torra, ушла с прошлым поколением Пробуждённых: ..." for an ancestor in a family slot. */
	private static String ancestorLine(String word, AiPersona.Heritage h, boolean female)
	{
		final AiLegacy.Ancestor a = h.who();
		return word + " — " + a.name() + ", " + a.raceWord() + (a.female() ? ", Пробуждённая" : ", Пробуждённый") + " прошлого поколения: " + a.fate() + ". О " + (a.female() ? "её" : "его") + " жизни " + (female ? "она знает" : "он знает") + " по рассказам старших.";
	}

	private Object pick(Object lib, String list, String sub, Random r)
	{
		return pickWhere(lib, list, sub, r, null);
	}

	/** The least used piece of {@code list} (or {@code list.sub}) that passes {@code filter}; ties broken at random. */
	private Object pickWhere(Object lib, String list, String sub, Random r, java.util.function.Predicate<Object> filter)
	{
		final Object node = sub == null ? AiData.get(lib, list) : AiData.get(AiData.get(lib, list), sub);
		final List<?> options = node instanceof List<?> l ? l : List.of();
		final String base = sub == null ? list : list + "." + sub;
		int best = Integer.MAX_VALUE;
		final List<Integer> ties = new ArrayList<>();
		for (int i = 0; i < options.size(); i++)
		{
			final String ref = base + "." + i;
			if (((filter != null) && !filter.test(options.get(i))) || _picks.contains(ref))
			{
				continue;
			}
			final int used = USAGE.getOrDefault(ref, 0);
			if (used < best)
			{
				best = used;
				ties.clear();
			}
			if (used == best)
			{
				ties.add(i);
			}
		}
		if (ties.isEmpty())
		{
			return options.isEmpty() ? null : options.get(r.nextInt(options.size()));
		}
		final int i = ties.get(r.nextInt(ties.size()));
		_picks.add(base + "." + i);
		return options.get(i);
	}

	private String pickText(Object lib, String list, String sub, Random r)
	{
		final Object o = pick(lib, list, sub, r);
		return o == null ? "" : o instanceof String s ? s : AiData.getString(o, "text", "");
	}

	/** A name of the race and sex not used yet in this story. */
	private static String name(Object lib, String race, boolean female, Random r, Set<String> used)
	{
		final List<?> names = AiData.getList(AiData.get(AiData.get(lib, "names"), race), female ? "f" : "m");
		if ((names == null) || names.isEmpty())
		{
			return female ? "Анна" : "Иван";
		}
		for (int tries = 0; tries < 20; tries++)
		{
			final String n = String.valueOf(names.get(r.nextInt(names.size())));
			if (used.add(n.toLowerCase(Locale.ROOT)))
			{
				return n;
			}
		}
		return String.valueOf(names.get(r.nextInt(names.size())));
	}

	private static final Pattern BOT_SEX = Pattern.compile("\\[([^\\[\\]|]*)\\|([^\\[\\]]*)\\]");
	private static final Pattern OTHER_SEX = Pattern.compile("\\(([^()|]*)\\|([^()]*)\\)");
	private static final Pattern VAR = Pattern.compile("\\{([a-z_]+)\\}");

	/**
	 * Fills a library text: [male|female] by the bot's sex, (male|female) by the other person's, {var} from {@code vars}.
	 * @param otherFemale the sex of the other person of the text, {@code null} = male
	 */
	static String fill(String text, boolean female, Boolean otherFemale, Map<String, String> vars)
	{
		String s = replace(BOT_SEX, text, m -> female ? m.group(2) : m.group(1));
		s = replace(OTHER_SEX, s, m -> Boolean.TRUE.equals(otherFemale) ? m.group(2) : m.group(1));
		return replace(VAR, s, m -> vars.getOrDefault(m.group(1), ""));
	}

	private static String replace(Pattern p, String text, java.util.function.Function<Matcher, String> by)
	{
		final Matcher m = p.matcher(text);
		final StringBuilder sb = new StringBuilder();
		while (m.find())
		{
			m.appendReplacement(sb, Matcher.quoteReplacement(by.apply(m)));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	private static String cap(String s)
	{
		return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	// ---------------------------------------------------------------- kin

	/**
	 * With {@value #KIN_CHANCE} links the new bot {@code p} with a living bot of its race that has no living kin yet: brother /
	 * sister or cousin, both dossiers and relations (a close friend: affinity 70, trust 70).
	 * @param living the personas of the bots in the world now (without {@code p})
	 * @return the kin persona, or {@code null}
	 */
	static AiPersona linkKin(AiPersona p, List<AiPersona> living, Random r)
	{
		final AiDossier mine = p.dossier();
		if ((mine == null) || !mine._kin.isEmpty() || (r.nextDouble() >= KIN_CHANCE))
		{
			return null;
		}
		final List<AiPersona> pool = new ArrayList<>();
		for (AiPersona o : living)
		{
			if ((o != p) && o.race().equals(p.race()) && (o.dossier() != null) && o.dossier()._kin.isEmpty())
			{
				pool.add(o);
			}
		}
		if (pool.isEmpty())
		{
			return null;
		}
		final AiPersona other = pool.get(r.nextInt(pool.size()));
		final boolean cousin = r.nextInt(3) == 0;
		mine.addKin(other.getName(), kinWord(other.isFemale(), cousin), p.isFemale());
		other.dossier().addKin(p.getName(), kinWord(p.isFemale(), cousin), other.isFemale());
		p.adjust(other.getName(), 70, 70, "родная кровь: " + kinWord(other.isFemale(), cousin));
		other.adjust(p.getName(), 70, 70, "родная кровь: " + kinWord(p.isFemale(), cousin));
		LOGGER.info("AiDossier: " + p.getName() + " and " + other.getName() + " are kin (" + (cousin ? "cousins" : "siblings") + ").");
		return other;
	}

	private static String kinWord(boolean female, boolean cousin)
	{
		return cousin ? (female ? "двоюродная сестра" : "двоюродный брат") : (female ? "сестра" : "брат");
	}

	private void addKin(String name, String link, boolean meFemale)
	{
		_kin.add(new Kin(name, link));
		final List<String> parts = new ArrayList<>();
		for (Kin k : _kin)
		{
			parts.add(k.link() + " " + k.name());
		}
		_sections.put("kin", new Section("kin", "Среди Пробуждённых у " + (meFemale ? "неё" : "него") + " есть родная кровь: " + String.join(", ", parts) + ". Они узнали друг друга с первого взгляда — по глазам, по голосу, по старой семейной присказке.", true, System.currentTimeMillis()));
	}

	List<Kin> kin()
	{
		return Collections.unmodifiableList(_kin);
	}

	/** The kin word for {@code name} ("брат"), or {@code null}. */
	String kinOf(String name)
	{
		for (Kin k : _kin)
		{
			if (k.name().equalsIgnoreCase(name))
			{
				return k.link();
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- memory returns

	/**
	 * The next forgotten section comes back (in {@link #TITLES} order).
	 * @return it, or {@code null} when everything is remembered
	 */
	Section recallNext()
	{
		for (Section s : _sections.values())
		{
			if (!s.recalled)
			{
				s.recalled = true;
				s.recalledAt = System.currentTimeMillis();
				return s;
			}
		}
		return null;
	}

	/** Sections due at {@code level} that are still forgotten come back now (with a fresh mark). */
	List<Section> recallByLevel(int level)
	{
		final List<Section> out = new ArrayList<>();
		for (Section s : _sections.values())
		{
			if (!s.recalled && (RECALL_LEVELS.getOrDefault(s.key, 0) <= level))
			{
				s.recalled = true;
				s.recalledAt = System.currentTimeMillis();
				out.add(s);
			}
		}
		return out;
	}

	Section section(String key)
	{
		return _sections.get(key);
	}

	List<Section> sections()
	{
		return new ArrayList<>(_sections.values());
	}

	/** Titles of what the bot does not remember yet. */
	List<String> forgotten()
	{
		final List<String> out = new ArrayList<>();
		for (Section s : _sections.values())
		{
			if (!s.recalled)
			{
				out.add(s.title().toLowerCase(Locale.ROOT));
			}
		}
		return out;
	}

	/** Recalled within {@link #FRESH_MS}, newest first. */
	List<Section> fresh()
	{
		final List<Section> out = new ArrayList<>();
		for (Section s : _sections.values())
		{
			if (s.fresh())
			{
				out.add(s);
			}
		}
		out.sort((a, b) -> Long.compare(b.recalledAt, a.recalledAt));
		return out;
	}

	/**
	 * A remembered section not told to this person yet: a fresh one first, then the order of {@link #TITLES}; the secret only to
	 * a close one ({@link #SECRET_TRUST}).
	 */
	Section nextToShare(Set<String> told, int trust)
	{
		for (Section s : fresh())
		{
			if (!told.contains(s.key) && (!"secret".equals(s.key) || (trust >= SECRET_TRUST)))
			{
				return s;
			}
		}
		final List<Section> list = new ArrayList<>();
		for (Section s : _sections.values())
		{
			if (s.recalled && !told.contains(s.key) && (!"secret".equals(s.key) || (trust >= SECRET_TRUST)))
			{
				list.add(s);
			}
		}
		return list.isEmpty() ? null : list.get(new Random().nextInt(Math.min(4, list.size())));
	}

	// ---------------------------------------------------------------- what the line asks about

	private static final Map<String, List<String>> TOPICS = new LinkedHashMap<>();
	static
	{
		TOPICS.put("secret", List.of("тайн", "секрет", "скрываешь", "скрыва"));
		TOPICS.put("fear", List.of("боишься", "боиш", "страх", "страшн", "пугает"));
		TOPICS.put("dream", List.of("мечта", "мечтаешь", "мечтал", "мечты"));
		TOPICS.put("goal", List.of("цель", "зачем ты", "ради чего", "чего хочешь", "чего ты хочешь", "смысл жизни"));
		TOPICS.put("teacher", List.of("учител", "наставн", "кто тебя учил", "кто учил", "научил"));
		TOPICS.put("childhood", List.of("детств", "ребёнком", "ребенком", "маленьк", "в детстве"));
		TOPICS.put("faith", List.of("бог", "богин", "молишь", "молитв", "веришь", "эйнхазад", "шилен", "паагрио", "мафр", "храм"));
		TOPICS.put("loss", List.of("потерял", "потеря", "утрат", "горе", "больно"));
		TOPICS.put("friendship", List.of("друг детства", "первая любовь", "любил", "любила", "влюблял", "лучший друг", "подруга детства"));
		TOPICS.put("father", List.of("отец", "отца", "отцу", "папа", "папк", "батя", "батюшк"));
		TOPICS.put("mother", List.of("мать", "мама", "маму", "мамк", "матер", "матушк"));
		TOPICS.put("grand", List.of("дед", "бабк", "бабуш", "предк", "прадед"));
		TOPICS.put("siblings", List.of("брат", "сестр"));
		TOPICS.put("family", List.of("семья", "семье", "семьи", "родные", "родня", "родител", "родных"));
		TOPICS.put("origin", List.of("откуда", "родом", "родился", "родилась", "родина", "вырос", "выросла", "земляк"));
		TOPICS.put("tastes", List.of("любишь", "нравится", "любим", "не любишь", "терпеть не можешь"));
		TOPICS.put("habits", List.of("привычк", "почему ты всегда", "зачем ты всегда"));
		TOPICS.put("views", List.of("эльф", "орк", "гном", "тёмн", "темн", "люди", "людей", "народ", "раса", "расы"));
		TOPICS.put("self", List.of("о себе", "кто ты", "твоя история", "расскажи про себя", "про тебя", "о тебе"));
	}

	/**
	 * What part of the past the line asks about ("father", "family", "self"...), or {@code null}. Matches Cyrillic and the same
	 * words typed in Latin letters (the client of the user types "otkuda ty").
	 */
	static String topic(String line)
	{
		if ((line == null) || line.isBlank())
		{
			return null;
		}
		final String low = " " + line.toLowerCase(Locale.ROOT) + " ";
		for (Map.Entry<String, List<String>> e : TOPICS.entrySet())
		{
			for (String w : e.getValue())
			{
				if (low.contains(w) || low.contains(AiSocial.transliterate(w).toLowerCase(Locale.ROOT)))
				{
					return e.getKey();
				}
			}
		}
		return null;
	}

	/** Sections answering a topic of {@link #topic} ("family" - father, mother, siblings, kin). */
	List<Section> forTopic(String topic)
	{
		final List<Section> out = new ArrayList<>();
		if (topic == null)
		{
			return out;
		}
		final List<String> keys = switch (topic)
		{
			case "family" -> List.of("father", "mother", "siblings", "kin");
			case "siblings" -> List.of("siblings", "kin");
			default -> List.of(topic);
		};
		for (String k : keys)
		{
			final Section s = _sections.get(k);
			if (s != null)
			{
				out.add(s);
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- prompt texts

	/** The short past for every conversation prompt (~500 characters): homeland, parents, kin, goal, dream, habits. */
	String coreText()
	{
		final StringBuilder sb = new StringBuilder();
		for (String k : List.of("origin", "father", "mother", "kin", "goal", "dream", "habits"))
		{
			final Section s = _sections.get(k);
			if ((s != null) && s.recalled)
			{
				sb.append(s.text).append(' ');
			}
		}
		return sb.toString().trim();
	}

	String home()
	{
		return _home;
	}

	String goalText()
	{
		final Section s = _sections.get("goal");
		return s == null ? "" : s.text;
	}

	String goalLean()
	{
		return _goalLean;
	}

	/** The goal's lean on a trait (+-0.1 at most), see {@link AiPersona#traits()}. */
	double shift(String trait)
	{
		return _shift.getOrDefault(trait, 0.0);
	}

	/** The whole biography for {@code //aibot bio} and the GM panel (recalled sections; the rest as "не помнит"). */
	String fullText()
	{
		final StringBuilder sb = new StringBuilder();
		for (Section s : _sections.values())
		{
			sb.append(s.text.startsWith(s.title() + ":") ? "" : s.title() + ": ").append(s.recalled ? s.text : "(ещё не вспомнилось)").append('\n');
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- JSON

	Map<String, Object> toJson()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("created", (double) _created);
		root.put("home", _home);
		root.put("homeIn", _homeIn);
		root.put("goal", _goalId);
		root.put("lean", _goalLean);
		root.put("shift", new LinkedHashMap<String, Object>(_shift));
		final List<Object> sections = new ArrayList<>();
		for (Section s : _sections.values())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("key", s.key);
			m.put("text", s.text);
			m.put("recalled", s.recalled);
			m.put("at", (double) s.recalledAt);
			sections.add(m);
		}
		root.put("sections", sections);
		final List<Object> kin = new ArrayList<>();
		for (Kin k : _kin)
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("name", k.name());
			m.put("link", k.link());
			kin.add(m);
		}
		root.put("kin", kin);
		root.put("picks", new ArrayList<Object>(_picks));
		return root;
	}

	static AiDossier fromJson(Object json)
	{
		if (json == null)
		{
			return null;
		}
		final AiDossier d = new AiDossier();
		d._created = (long) AiData.getDouble(json, "created");
		d._home = AiData.getString(json, "home", "");
		d._homeIn = AiData.getString(json, "homeIn", "");
		d._goalId = AiData.getString(json, "goal", "");
		d._goalLean = AiData.getString(json, "lean", "");
		if (AiData.get(json, "shift") instanceof Map<?, ?> shift)
		{
			for (Map.Entry<?, ?> e : shift.entrySet())
			{
				d._shift.put(String.valueOf(e.getKey()), ((Number) e.getValue()).doubleValue());
			}
		}
		for (Object s : AiData.getList(json, "sections"))
		{
			final String key = AiData.getString(s, "key", "");
			if (!key.isEmpty())
			{
				d._sections.put(key, new Section(key, AiData.getString(s, "text", ""), AiData.getBoolean(s, "recalled", false), (long) AiData.getDouble(s, "at")));
			}
		}
		for (Object k : AiData.getList(json, "kin"))
		{
			d._kin.add(new Kin(AiData.getString(k, "name", "?"), AiData.getString(k, "link", "родня")));
		}
		for (Object ref : AiData.getList(json, "picks"))
		{
			d._picks.add(String.valueOf(ref));
		}
		return d._sections.isEmpty() ? null : d;
	}
}
