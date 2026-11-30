/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Skills as files (R5-S): kb\actions.json (index + cards for the model) and learned skills data\aibots\learned_skills.json.
 * No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * R5-S (ARCHITECTURE 18e): the bot's skills as files - what the model may do and how, without one huge prompt.
 * <ul>
 * <li>{@code kb\actions.json} (written by Claude): categories, a card per action (rules, examples, keywords) and per tool. The
 * system prompt carries only the <b>index</b> (category: action - a few words), always the same text (llama.cpp caches it).</li>
 * <li>For each line of a player the server picks the <b>cards</b> that fit it (keywords / example words in the line) and puts them
 * into that request; any other card the model gets with the tool {@code skill}.</li>
 * <li><b>Learned skills</b> ({@code data\aibots\learned_skills.json}): a player teaches by commands (go_to, talk_npc, choose...) and
 * says "remember it as X" ({@code remember_skill}) - the bot's last steps done for him become the named skill; every bot can do it
 * with {@code do_skill}. No code is written by the model - a learned skill is a chain of the same actions.</li>
 * </ul>
 * Data only, no core calls.
 */
final class AiSkills
{
	private static final Logger LOGGER = Logger.getLogger(AiSkills.class.getName());
	private static final Path LEARNED = Path.of("data", "aibots", "learned_skills.json");
	/** Cards put into one request at most (besides learned skills). */
	static final int MAX_CARDS = 5;
	private static final int MAX_LEARNED = 200;

	record Card(String name, String category, String shortText, String card, List<String> examples, List<String> keys)
	{
	}

	/** A learned skill: steps [action, target, itemId, count]. */
	record Learned(String name, String norm, List<String[]> steps, String by, long time, AiBehavior.Program program, String explain, List<String> keys)
	{
	}

	private static volatile Map<String, String> _categories = Map.of();
	private static volatile Map<String, Card> _cards = Map.of();
	private static volatile Map<String, String> _tools = Map.of();
	/** Situational rules (lesson, quest, help): put into a request only when the line touches them. */
	private static volatile List<Card> _rules = List.of();
	private static final Map<String, Learned> LEARNED_SKILLS = Collections.synchronizedMap(new LinkedHashMap<>());

	private AiSkills()
	{
	}

	/** Loads kb\actions.json and data\aibots\learned_skills.json (AiData.loadKb). */
	static synchronized void load()
	{
		final Map<String, String> categories = new LinkedHashMap<>();
		final Map<String, Card> cards = new LinkedHashMap<>();
		final Map<String, String> tools = new LinkedHashMap<>();
		final Object root = AiData.readKb("actions.json");
		if (root != null)
		{
			for (Object c : AiData.getList(root, "categories"))
			{
				categories.put(AiData.getString(c, "id", ""), AiData.getString(c, "title", ""));
			}
			for (Object a : AiData.getList(root, "actions"))
			{
				final String name = AiData.getString(a, "name", "");
				if (AiGoals.Action.parse(name) == AiGoals.Action.NONE)
				{
					LOGGER.warning("AiSkills: card '" + name + "' has no action in AiGoals.Action - skipped.");
					continue;
				}
				cards.put(name, new Card(name, AiData.getString(a, "category", ""), AiData.getString(a, "short", ""), AiData.getString(a, "card", ""), strings(AiData.getList(a, "examples")), strings(AiData.getList(a, "keys"))));
			}
			for (Object t : AiData.getList(root, "tools"))
			{
				tools.put(AiData.getString(t, "name", ""), AiData.getString(t, "card", ""));
			}
			final List<Card> rules = new ArrayList<>();
			for (Object r : AiData.getList(root, "rules"))
			{
				rules.add(new Card(AiData.getString(r, "name", ""), "rule", "", AiData.getString(r, "card", ""), List.of(), strings(AiData.getList(r, "keys"))));
			}
			_rules = List.copyOf(rules);
		}
		_categories = Collections.unmodifiableMap(categories);
		_cards = Collections.unmodifiableMap(cards);
		_tools = Collections.unmodifiableMap(tools);
		loadLearned();
		LOGGER.info("AiSkills: " + cards.size() + " action cards in " + categories.size() + " categories, " + tools.size() + " tools, " + LEARNED_SKILLS.size() + " learned skills.");
	}

	private static List<String> strings(List<?> list)
	{
		final List<String> out = new ArrayList<>();
		for (Object o : list)
		{
			out.add(String.valueOf(o));
		}
		return out;
	}

	static boolean loaded()
	{
		return !_cards.isEmpty();
	}

	// ---------------------------------------------------------------- prompt parts

	/** The index for the system prompt: every category with its actions and a few words each. Same text for every bot. */
	static String index()
	{
		final StringBuilder sb = new StringBuilder();
		for (Map.Entry<String, String> cat : _categories.entrySet())
		{
			final List<String> items = new ArrayList<>();
			for (Card c : _cards.values())
			{
				if (c.category().equals(cat.getKey()))
				{
					items.add(c.name() + " (" + c.shortText() + ")");
				}
			}
			if (!items.isEmpty())
			{
				sb.append("- ").append(cat.getValue()).append(": ").append(String.join(", ", items)).append('\n');
			}
		}
		return sb.toString();
	}

	/** Tool lines for the system prompt (kb, route, guide, shop, status, skill, web if enabled). */
	static String toolLines(boolean webEnabled)
	{
		final StringBuilder sb = new StringBuilder();
		for (Map.Entry<String, String> t : _tools.entrySet())
		{
			if (!t.getKey().equals("web") || webEnabled)
			{
				sb.append("- ").append(t.getValue()).append('\n');
			}
		}
		return sb.toString();
	}

	/** Learned skills for the request («Выученные навыки: ...»), or "". */
	static String learnedLine()
	{
		final List<String> names = new ArrayList<>();
		synchronized (LEARNED_SKILLS)
		{
			for (Learned l : LEARNED_SKILLS.values())
			{
				if (names.size() < 16)
				{
					names.add("«" + l.name() + "»" + (l.keys().isEmpty() ? "" : " (просят: " + String.join(" / ", l.keys()) + ")"));
				}
			}
		}
		return names.isEmpty() ? "" : "Выученные навыки (do_skill, target = название): " + String.join(", ", names) + ".";
	}

	/**
	 * The cards that fit a player's line: keywords (normalised stems) and example words found in it; at most {@value #MAX_CARDS}.
	 * Learned skills whose name words are in the line come with their steps.
	 */
	static String cardsFor(String text)
	{
		final String q = " " + AiKb.norm(text) + " ";
		final List<Object[]> scored = new ArrayList<>();
		for (Card c : _cards.values())
		{
			int s = 0;
			for (String k : c.keys())
			{
				final String nk = AiKb.norm(k);
				if (!nk.isEmpty() && q.contains(" " + nk))
				{
					s += 10 + nk.length();
				}
			}
			for (String e : c.examples())
			{
				for (String w : AiKb.norm(e).split(" "))
				{
					if ((w.length() >= 4) && q.contains(" " + w))
					{
						s += 3;
					}
				}
			}
			if (s > 0)
			{
				scored.add(new Object[]
				{
					s,
					c
				});
			}
		}
		scored.sort((a, b) -> Integer.compare((Integer) b[0], (Integer) a[0]));
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; (i < scored.size()) && (i < MAX_CARDS); i++)
		{
			sb.append("- ").append(((Card) scored.get(i)[1]).card()).append('\n');
		}
		synchronized (LEARNED_SKILLS)
		{
			for (Learned l : LEARNED_SKILLS.values())
			{
				if (stemHits(l.norm(), q) >= Math.min(2, significant(l.norm())))
				{
					sb.append("- выученный навык «").append(l.name()).append("» (do_skill): ").append(describe(l)).append('\n');
				}
			}
		}
		for (Card r : _rules)
		{
			for (String k : r.keys())
			{
				if (q.contains(" " + AiKb.norm(k)))
				{
					sb.append("- правило: ").append(r.card()).append('\n');
					break;
				}
			}
		}
		return sb.toString();
	}

	/** Words of 4+ letters of a learned skill's name whose first 4 letters start a word of the text (Russian endings differ). */
	private static int stemHits(String normName, String paddedText)
	{
		int hits = 0;
		for (String w : normName.split(" "))
		{
			if ((w.length() >= 4) && paddedText.contains(" " + w.substring(0, 4)))
			{
				hits++;
			}
		}
		return hits;
	}

	private static int significant(String normName)
	{
		int n = 0;
		for (String w : normName.split(" "))
		{
			if (w.length() >= 4)
			{
				n++;
			}
		}
		return Math.max(1, n);
	}

	/** The tool "skill": the card of an action, all cards of a category, or a learned skill. */
	static String card(String query)
	{
		final String q = AiKb.norm(query).replace(' ', '_');
		final Card c = _cards.get(q);
		if (c != null)
		{
			return c.card() + (c.examples().isEmpty() ? "" : " Примеры: " + String.join("; ", c.examples()));
		}
		final String qn = AiKb.norm(query);
		for (Map.Entry<String, String> cat : _categories.entrySet())
		{
			if (AiKb.norm(cat.getValue()).contains(qn) || cat.getKey().equals(qn))
			{
				final StringBuilder sb = new StringBuilder();
				for (Card x : _cards.values())
				{
					if (x.category().equals(cat.getKey()))
					{
						sb.append("- ").append(x.card()).append('\n');
					}
				}
				return sb.toString().trim();
			}
		}
		final Learned l = findLearned(query);
		if (l != null)
		{
			return "выученный навык «" + l.name() + "» (научил " + l.by() + "): " + describe(l) + ". Выполнить: plan do_skill, target = «" + l.name() + "».";
		}
		final String fit = cardsFor(query);
		return fit.isEmpty() ? "нет такого навыка: «" + query + "». Есть категории: " + String.join(", ", _categories.values()) : fit.trim();
	}

	// ---------------------------------------------------------------- learned skills

	static String describe(Learned l)
	{
		if (l.program() != null)
		{
			return l.explain() + " [" + l.program().describe() + "]";
		}
		final List<String> parts = new ArrayList<>();
		for (String[] s : l.steps())
		{
			parts.add(s[0] + (s[1].isEmpty() ? "" : " «" + s[1].replace(AiGoals.ARG_SEP, " на ") + "»") + ("0".equals(s[3]) ? "" : " x" + s[3]));
		}
		return String.join(" -> ", parts);
	}

	static Learned findLearned(String name)
	{
		final String q = AiKb.norm(name);
		if (q.isEmpty())
		{
			return null;
		}
		synchronized (LEARNED_SKILLS)
		{
			final Learned exact = LEARNED_SKILLS.get(q);
			if (exact != null)
			{
				return exact;
			}
			Learned best = null;
			int bestHits = 0;
			for (Learned l : LEARNED_SKILLS.values())
			{
				int hits = stemHits(l.norm(), " " + q + " ");
				for (String k : l.keys())
				{
					hits = Math.max(hits, stemHits(AiKb.norm(k), " " + q + " ")); // Core 06.11b: "собери пачку" finds «собрать пачку».
				}
				if (hits > bestHits)
				{
					bestHits = hits;
					best = l;
				}
			}
			return bestHits >= 1 ? best : null;
		}
	}

	/**
	 * Saves the steps as a named skill (replaces one with the same name).
	 * @param steps [action, target, itemId, count]
	 * @return honest outcome
	 */
	static String learn(String name, List<String[]> steps, String by)
	{
		final String n = name == null ? "" : name.trim();
		if (n.isEmpty())
		{
			return "не запомнил: не сказали, как назвать навык";
		}
		if (steps.isEmpty())
		{
			return "не запомнил «" + n + "»: я ещё ничего не сделал по твоим просьбам, нечего запоминать - сначала покажи командами";
		}
		final Learned l = new Learned(n, AiKb.norm(n), List.copyOf(steps), by, System.currentTimeMillis(), null, "", List.of());
		synchronized (LEARNED_SKILLS)
		{
			LEARNED_SKILLS.put(l.norm(), l);
			while (LEARNED_SKILLS.size() > MAX_LEARNED)
			{
				LEARNED_SKILLS.remove(LEARNED_SKILLS.keySet().iterator().next());
			}
		}
		saveLearned();
		return "запомнил навык «" + n + "»: " + describe(l) + " - теперь это умеют все";
	}

	/**
	 * Core 06.11b: saves a behaviour skill (the model wrote the program from the player's words, AiBehavior); every bot knows it.
	 * @return honest outcome
	 */
	static String learnProgram(String name, List<String> keys, AiBehavior.Program program, String explain, String by)
	{
		final String n = name == null ? "" : name.trim();
		if (n.isEmpty() || (program == null))
		{
			return "не записал навык: " + (n.isEmpty() ? "нет названия" : "в программе не осталось ни одного понятного шага");
		}
		final Learned l = new Learned(n, AiKb.norm(n), List.of(), by, System.currentTimeMillis(), program, explain == null ? "" : explain.trim(), keys == null ? List.of() : List.copyOf(keys));
		synchronized (LEARNED_SKILLS)
		{
			LEARNED_SKILLS.put(l.norm(), l);
			while (LEARNED_SKILLS.size() > MAX_LEARNED)
			{
				LEARNED_SKILLS.remove(LEARNED_SKILLS.keySet().iterator().next());
			}
		}
		saveLearned();
		return "записал навык «" + n + "»: " + l.explain() + " - теперь это умеют все боты";
	}

	/** All learned skills (panel), newest last. */
	static List<Learned> all()
	{
		synchronized (LEARNED_SKILLS)
		{
			return new ArrayList<>(LEARNED_SKILLS.values());
		}
	}

	/** Forgets a learned skill (panel). @return {@code true} if there was one */
	static boolean forget(String name)
	{
		final boolean removed;
		synchronized (LEARNED_SKILLS)
		{
			removed = LEARNED_SKILLS.remove(AiKb.norm(name)) != null;
		}
		if (removed)
		{
			saveLearned();
		}
		return removed;
	}

	private static void loadLearned()
	{
		LEARNED_SKILLS.clear();
		if (!Files.exists(LEARNED))
		{
			return;
		}
		try
		{
			final Object root = AiData.parseJson(Files.readString(LEARNED, StandardCharsets.UTF_8));
			for (Object o : AiData.getList(root, "skills"))
			{
				final List<String[]> steps = new ArrayList<>();
				for (Object s : AiData.getList(o, "steps"))
				{
					steps.add(new String[]
					{
						AiData.getString(s, "action", ""),
						AiData.getString(s, "target", ""),
						String.valueOf(AiData.getInt(s, "item")),
						String.valueOf(AiData.getInt(s, "count"))
					});
				}
				final String name = AiData.getString(o, "name", "");
				final AiBehavior.Program program = AiBehavior.parse(AiData.get(o, "program"));
				final List<String> keys = new ArrayList<>();
				for (Object k : AiData.getList(o, "keys"))
				{
					if (k instanceof String str)
					{
						keys.add(str);
					}
				}
				if (!name.isEmpty() && (!steps.isEmpty() || (program != null)))
				{
					LEARNED_SKILLS.put(AiKb.norm(name), new Learned(name, AiKb.norm(name), steps, AiData.getString(o, "by", "?"), (long) AiData.getDouble(o, "time"), program, AiData.getString(o, "explain", ""), keys));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiSkills: cannot read " + LEARNED.toAbsolutePath(), e);
		}
	}

	private static void saveLearned()
	{
		final StringBuilder sb = new StringBuilder("{\"skills\":[\n");
		synchronized (LEARNED_SKILLS)
		{
			boolean first = true;
			for (Learned l : LEARNED_SKILLS.values())
			{
				sb.append(first ? "" : ",\n").append("{\"name\":").append(AiLlm.jsonString(l.name())).append(",\"by\":").append(AiLlm.jsonString(l.by())).append(",\"time\":").append(l.time()).append(",\"steps\":[");
				for (int i = 0; i < l.steps().size(); i++)
				{
					final String[] s = l.steps().get(i);
					sb.append(i > 0 ? "," : "").append("{\"action\":").append(AiLlm.jsonString(s[0])).append(",\"target\":").append(AiLlm.jsonString(s[1])).append(",\"item\":").append(s[2]).append(",\"count\":").append(s[3]).append('}');
				}
				sb.append(']');
				if (l.program() != null)
				{
					sb.append(",\"explain\":").append(AiLlm.jsonString(l.explain())).append(",\"keys\":").append(AiBehavior.toJson(l.keys())).append(",\"program\":").append(AiBehavior.toJson(l.program().toJson()));
				}
				sb.append('}');
				first = false;
			}
		}
		sb.append("\n]}\n");
		try
		{
			Files.createDirectories(LEARNED.getParent());
			Files.writeString(LEARNED, sb.toString(), StandardCharsets.UTF_8);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiSkills: cannot write " + LEARNED.toAbsolutePath(), e);
		}
	}

	/** For the debug log. */
	static String describeData()
	{
		return _cards.size() + " cards, " + LEARNED_SKILLS.size() + " learned";
	}

	static String lower(String s)
	{
		return s.toLowerCase(Locale.ROOT);
	}
}
