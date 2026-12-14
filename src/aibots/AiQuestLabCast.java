/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12): the cast of a quest lab's test character - its race, class and level by the quest
 * plan. Logic of the family AiQuestLabRun (outside the family only AiQuestLabRun.* is called): pure functions, no state; the class data come
 * through AiQuestLab's helpers.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The cast of a test character ({@link AiQuestLabRun#casting}): the class of the plan's {@code classes} whose profession tier fits the level,
 * else the base class of the first race of {@code races}, else the race of the starting village of the start NPC, else a human fighter; the
 * level - the plan's min + {@value #LEVEL_MARGIN}, never above the plan's max.
 */
final class AiQuestLabCast
{
	/** The level of a test character: the plan's min + this (ADR-0059: a margin for the first monsters), never above the plan's max. */
	static final int LEVEL_MARGIN = 2;
	/** The first level of a profession tier (0 base, 1st, 2nd, 3rd profession). */
	static final int[] TIER_LEVEL =
	{
		1,
		20,
		40,
		76
	};
	/**
	 * The starting village of a race: the start NPC of the race's level 6 shot quest (the ids of AiQuest.firstShotsPending, AiQuest.java:1892-1896).
	 * A quest of no class and no race whose start NPC stands within {@value #VILLAGE_RADIUS} of one is cast with that race.
	 */
	private static final Map<String, Integer> VILLAGE_QUESTS = new LinkedHashMap<>();
	static
	{
		VILLAGE_QUESTS.put("HUMAN", 257);
		VILLAGE_QUESTS.put("ELF", 260);
		VILLAGE_QUESTS.put("DARK_ELF", 265);
		VILLAGE_QUESTS.put("ORC", 273);
		VILLAGE_QUESTS.put("DWARF", 293);
	}
	/** The same radius as AiRoutes.nearestTown. */
	static final int VILLAGE_RADIUS = 6000;
	static final String DEFAULT_RACE = "HUMAN";

	private AiQuestLabCast()
	{
	}

	/** The test character of the plan's quest, or {@code null} (FAIL CAST; {@link #castWhy} says why). */
	static AiQuestLabRun.Cast casting(AiQuestPlan.Plan p)
	{
		final Object c = cast(p);
		return c instanceof AiQuestLabRun.Cast cast ? cast : null;
	}

	/** Why the plan has no cast ("" - it has one). */
	static String castWhy(AiQuestPlan.Plan p)
	{
		final Object c = cast(p);
		return c instanceof String why ? why : "";
	}

	/** The tier a level is played at: below 20 base, 20-39 1st, 40-75 2nd, 76+ 3rd profession. */
	static int tierFor(int level)
	{
		return level < TIER_LEVEL[1] ? 0 : level < TIER_LEVEL[2] ? 1 : level < TIER_LEVEL[3] ? 2 : 3;
	}

	/** The level of the test character: min + {@value #LEVEL_MARGIN}, at most the plan's max (when it has one) and {@value AiQuestLabRun#MAX_LEVEL}. */
	static int levelFor(AiQuestPlan.Plan p)
	{
		int level = Math.max(1, p.min()) + LEVEL_MARGIN;
		if (p.max() > 0)
		{
			level = Math.min(level, p.max());
		}
		return Math.max(1, Math.min(AiQuestLabRun.MAX_LEVEL, level));
	}

	/** @return a {@link AiQuestLabRun.Cast} or the reason (String) why none fits */
	private static Object cast(AiQuestPlan.Plan p)
	{
		if (p == null)
		{
			return "no plan";
		}
		int level = levelFor(p);
		final int cap = p.max() > 0 ? Math.min(AiQuestLabRun.MAX_LEVEL, p.max()) : AiQuestLabRun.MAX_LEVEL;
		final int want = tierFor(level);
		if (!p.classes().isEmpty())
		{
			// 1. A class of the plan of the level's tier; 2. else the highest tier below it (a profession quest is taken by the class before);
			// 3. else the lowest tier above it, the level raised to that tier's first level when the plan's max allows.
			int exact = -1;
			int below = -1;
			int belowTier = -1;
			int above = -1;
			int aboveTier = Integer.MAX_VALUE;
			for (int cls : new java.util.TreeSet<>(p.classes()))
			{
				final int tier = AiQuestLab.classTier(cls);
				if (tier < 0)
				{
					continue; // Not a class of this chronicle.
				}
				if ((tier == want) && (exact < 0))
				{
					exact = cls;
				}
				else if ((tier < want) && (tier > belowTier))
				{
					below = cls;
					belowTier = tier;
				}
				else if ((tier > want) && (tier < aboveTier))
				{
					above = cls;
					aboveTier = tier;
				}
			}
			int cls = exact >= 0 ? exact : below;
			if ((cls < 0) && (above >= 0))
			{
				if (TIER_LEVEL[aboveTier] > cap)
				{
					return "the plan's classes need Lv " + TIER_LEVEL[aboveTier] + "+, the plan's max is " + cap;
				}
				level = TIER_LEVEL[aboveTier];
				cls = above;
			}
			if (cls < 0)
			{
				return "no class of the plan is known: " + p.classes();
			}
			return new AiQuestLabRun.Cast(AiQuestLab.classRace(cls), AiCareer.baseOf(cls), cls, level);
		}
		String race = null;
		for (String r : AiQuestPlan.races(p.id()))
		{
			if (AiQuestLab.baseFighter(r) >= 0)
			{
				race = r; // The first race of races[] the core knows.
				break;
			}
		}
		if (race == null)
		{
			race = villageRace(p);
		}
		if (race == null)
		{
			race = DEFAULT_RACE;
		}
		final int base = AiQuestLab.baseFighter(race);
		if (base < 0)
		{
			return "no base fighter of the race " + race;
		}
		final int cls = AiQuestLab.grow(base, want);
		if (cls < 0)
		{
			return "no class of tier " + want + " grows from " + base;
		}
		return new AiQuestLabRun.Cast(race, base, cls, level);
	}

	/** The race of the starting village the start NPC stands in, or {@code null}. */
	static String villageRace(AiQuestPlan.Plan p)
	{
		final int[] at = p.startXyz();
		if ((at == null) || (at.length < 2))
		{
			return null;
		}
		String best = null;
		double bestD = VILLAGE_RADIUS;
		for (Map.Entry<String, Integer> e : VILLAGE_QUESTS.entrySet())
		{
			final AiQuestPlan.Plan v = AiQuestPlan.get(e.getValue());
			if ((v == null) || (v.startXyz() == null) || (v.startXyz().length < 2))
			{
				continue;
			}
			final double d = Math.hypot(v.startXyz()[0] - at[0], v.startXyz()[1] - at[1]);
			if (d <= bestD)
			{
				bestD = d;
				best = e.getKey();
			}
		}
		return best;
	}

	/** The test bot's name: "Ql" + quest id + the class word (16 letters and digits at most). */
	static String nameFor(int quest, int classId)
	{
		final String n = AiQuestLab.PREFIX + quest + AiQuestLab.classWord(classId);
		return n.length() > 16 ? n.substring(0, 16) : n;
	}
}
