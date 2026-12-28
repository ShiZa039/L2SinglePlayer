/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1003 (owner 28.12: "let them try make-ups, remember which ones live and sometimes go as a remembered stack - no hard table").
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * What the Seven Signs crews have learned about their make-ups. A crew that goes into a dungeon is written down by its make-up (how many
 * tanks, healers, nukers, fighters, chargers, buffers); every member's end of the outing is one sample of it: lived long enough or left
 * by its own will - good, died or fled early - bad. {@link AiSignsCrew} asks before the order: a make-up that mostly died does not go
 * again (it waits for one more member - another make-up), but one crew in {@value #RETRY_ONE_IN} tries it anew; a make-up that mostly
 * lived goes without the wait for a healer and a tank.
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only; the file {@code data\aibots\crew_mix.txt} - a line "make-up good bad".
 */
final class AiCrewMemory
{
	private static final Logger LOGGER = Logger.getLogger(AiCrewMemory.class.getName());

	/** The file (the harness points it into its own folder). */
	static volatile Path _file = Path.of("data", "aibots", "crew_mix.txt");
	/** Fewer samples (members' ends) say nothing: the make-up is still tried. */
	static final int MIN_SAMPLES = 6;
	/** Percent of good samples: below it the make-up is bad. */
	static final int GOOD_PERCENT = 40;
	/** Percent of good samples: from it the make-up is a remembered stack. */
	static final int STACK_PERCENT = 70;
	/** One crew in this many tries a bad make-up again (the bots grow, the memory may be old). */
	static final int RETRY_ONE_IN = 8;
	/** Minutes inside: a member that held this long is a good sample whatever ended it. */
	static final int GOOD_MINUTES = 10;
	/** The samples of one make-up are halved above this many: new runs outweigh the old ones. */
	static final int MAX_SAMPLES = 60;

	enum Verdict
	{
		/** Too few samples: an experiment. */
		NEW,
		/** Mostly lived: a remembered stack. */
		STACK,
		/** Neither. */
		FAIR,
		/** Mostly died. */
		BAD
	}

	/** One member on its outing: the make-up it went with and when. */
	record Run(String key, long since)
	{
	}

	private static final Map<String, int[]> MIXES = new ConcurrentHashMap<>();
	private static final Map<String, Run> RUNS = new ConcurrentHashMap<>();
	private static volatile boolean _loaded;

	private AiCrewMemory()
	{
	}

	/** Pure: "T1 H0 N2 F3 C0 B1" - the make-up of a crew (unlike AiPartyMix.key a knight is not a fighter here). */
	static String key(List<AiPartyMix.Unit> units)
	{
		return "T" + AiPartyMix.count(units, AiPartyMix.Kind.TANK) + " H" + AiPartyMix.count(units, AiPartyMix.Kind.HEALER) + " N" + AiPartyMix.count(units, AiPartyMix.Kind.NUKER) + " F" + AiPartyMix.count(units, AiPartyMix.Kind.FIGHTER) + " C" + AiPartyMix.count(units, AiPartyMix.Kind.CHARGER) + " B" + AiPartyMix.count(units, AiPartyMix.Kind.BUFFER);
	}

	/** Pure (owner 28.12: "not two poor rogues"): the crew has somebody but plain fighters - a tank, a healer, a mage, a buffer. */
	static boolean mixed(List<AiPartyMix.Unit> units)
	{
		return units.stream().anyMatch(u -> u.kind() != AiPartyMix.Kind.FIGHTER);
	}

	/** Pure: what {@code good} and {@code bad} samples say. */
	static Verdict verdict(int good, int bad)
	{
		final int all = good + bad;
		if (all < MIN_SAMPLES)
		{
			return Verdict.NEW;
		}
		final int percent = (good * 100) / all;
		return percent < GOOD_PERCENT ? Verdict.BAD : percent >= STACK_PERCENT ? Verdict.STACK : Verdict.FAIR;
	}

	/** Pure: is this crew the one in {@value #RETRY_ONE_IN} that tries a bad make-up again ({@code since} - its leader's sign time). */
	static boolean retries(String leader, long since)
	{
		return Math.floorMod((leader.toLowerCase(Locale.ROOT).hashCode() * 31) + Long.hashCode(since), RETRY_ONE_IN) == 0;
	}

	/**
	 * Pure: one member's end as a sample. {@code true} - good (held {@value #GOOD_MINUTES} minutes, or left by its own will);
	 * {@code false} - bad (died or fled before that); {@code null} - says nothing (thrown out, switched off, the party parted early).
	 * @param end the key of AiSignsDungeon.OutingEnd
	 */
	static Boolean sample(String end, long minutes)
	{
		if (minutes >= GOOD_MINUTES)
		{
			return Boolean.TRUE;
		}
		return switch (end)
		{
			case "death", "panic" -> Boolean.FALSE;
			case "time is over", "outgrew", "empty everywhere", "trip for supplies" -> Boolean.TRUE;
			default -> null;
		};
	}

	static Verdict verdict(String key)
	{
		load();
		final int[] m = MIXES.get(key);
		return m == null ? Verdict.NEW : verdict(m[0], m[1]);
	}

	/** "4 good, 9 bad" - for the debug line. */
	static String told(String key)
	{
		load();
		final int[] m = MIXES.get(key);
		return m == null ? "never tried" : m[0] + " good, " + m[1] + " bad";
	}

	/** The crew goes: every member is on a run of this make-up. */
	static void started(List<String> names, String key, long now)
	{
		for (String n : names)
		{
			RUNS.put(n.toLowerCase(Locale.ROOT), new Run(key, now));
		}
	}

	/** A bot's outing is over: a member of a crew gives its sample. */
	static void ended(String name, String end, long now)
	{
		final Run run = RUNS.remove(name.toLowerCase(Locale.ROOT));
		if (run == null)
		{
			return;
		}
		final Boolean good = sample(end, (now - run.since()) / 60_000);
		if (good != null)
		{
			add(run.key(), good);
		}
	}

	static void add(String key, boolean good)
	{
		load();
		synchronized (MIXES)
		{
			final int[] m = MIXES.computeIfAbsent(key, k -> new int[2]);
			m[good ? 0 : 1]++;
			if ((m[0] + m[1]) > MAX_SAMPLES)
			{
				m[0] /= 2;
				m[1] /= 2;
			}
			save();
		}
	}

	static void load()
	{
		if (_loaded)
		{
			return;
		}
		synchronized (MIXES)
		{
			if (_loaded)
			{
				return;
			}
			MIXES.clear();
			try
			{
				if (Files.exists(_file))
				{
					for (String raw : Files.readAllLines(_file, StandardCharsets.UTF_8))
					{
						final String[] p = raw.trim().split("\\|");
						if ((p.length == 3) && !raw.startsWith("#"))
						{
							MIXES.put(p[0].trim(), new int[]
							{
								Math.max(0, Integer.parseInt(p[1].trim())),
								Math.max(0, Integer.parseInt(p[2].trim()))
							});
						}
					}
				}
			}
			catch (IOException | NumberFormatException e)
			{
				LOGGER.log(Level.WARNING, "AiCrewMemory: cannot read " + _file + " - the crews start with no memory: " + e.getMessage());
			}
			_loaded = true;
		}
	}

	/** The harness: forget everything and read the file again. */
	static void reset()
	{
		synchronized (MIXES)
		{
			_loaded = false;
			MIXES.clear();
			RUNS.clear();
		}
	}

	private static void save()
	{
		final List<String> lines = new ArrayList<>();
		lines.add("# The make-ups of the Seven Signs crews: make-up | good | bad (T tank, H healer, N nuker, F fighter, C charger, B buffer).");
		for (Map.Entry<String, int[]> e : new TreeMap<>(MIXES).entrySet())
		{
			lines.add(e.getKey() + " | " + e.getValue()[0] + " | " + e.getValue()[1]);
		}
		try
		{
			if (_file.getParent() != null)
			{
				Files.createDirectories(_file.getParent());
			}
			final Path tmp = _file.resolveSibling(_file.getFileName() + ".tmp");
			Files.write(tmp, lines, StandardCharsets.UTF_8);
			Files.move(tmp, _file, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiCrewMemory: cannot write " + _file + ": " + e.getMessage());
		}
	}
}
