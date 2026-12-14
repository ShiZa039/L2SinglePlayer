/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 14.11 (user 14.11: "What did I add the crafters in Giran for? Let them craft the sets their profession needs and the
 * weapons. Add every level and colour of SA to the GM shop - let them buy it and insert it themselves. Resources: let them spoil,
 * run quests (molds at the farm, the stakato quest on high levels), and buy and sell resources among themselves").
 * No core calls here: the plan works on AiBrain.Snapshot and the KB; the hands are AiTrip / AiSocial.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The bot's own craft goal and its blacksmith jobs (ARCHITECTURE 18r):
 * <ol>
 * <li><b>Goal = the set and the weapon of the profession</b> (kb\class_gear.json plan of the role): slot by slot, one grade above what
 * is worn, from B (52+); G1b (owner 14.12) - from D for the bots of 20-51, a D / C piece only when AiGearDeal says craft (the GM shop, a
 * merchant or the Market is dearer or out of reach). The grade of the goal is AiCraftGrade. Gloves and boots of B+ are crafted Sealed
 * and unsealed by a blacksmith into the piece of the bot's armor type (kb\special_abilities.json unseal).</li>
 * <li><b>Which piece first</b>: the one whose missing items all have a source the bot can use now (spoil / drop in a zone of its
 * level, a resource quest of its level, a merchant or the GM shop, the Resource Crafter, another bot's surplus), then the least
 * missing value + fee. The goal sticks until it is made or another piece needs fewer unobtainable items. Core 06.12c (owner quiz 06.12):
 * the missing items are the leaves of the Resource Crafter chain ({@link AiCraftChain#expand}); the jewels are goals too, of the grade
 * the bot can afford ({@link #jewelTarget}), never an epic.</li>
 * <li><b>Blacksmith</b>: a crafted Sealed piece is unsealed; a C / B weapon gets the special ability of the role (the soul crystal from
 * the GM shop, the gemstones from a merchant, the fee) when the bot can afford it after its gear.</li>
 * <li>Core 26.11b (user quiz 26.11, ARCHITECTURE 18zk): <b>the set first</b> - every slot of the set reaches a grade before any slot goes
 * higher ({@link #craftGrade}: the lowest worn grade + 1, never above the level's grade - B 52, A 61, S 76); <b>one set</b> of the plan per
 * grade ({@link #chosenSet}: the guide's set 1 unless more of set 2 is held); A / S armor is crafted Sealed and unsealed by the
 * Blacksmith of Mammon for Ancient Adena ({@link #sealedOf}); <b>the S stock</b> from {@value #STOCK_LEVEL} ({@link #stock}: the S recipes
 * and parts kept, wished by the quests and bought on the Market); <b>the priority journal</b> of every bot (debug log CRAFT, the lab).</li>
 * </ol>
 */
final class AiCraft
{
	/**
	 * G1b (owner 14.12: "the D and C grade must craft too"): craft goals start at this grade (D) - for a bot of the D / C levels, a piece
	 * AiGearDeal does not buy (the GM shop, a merchant, the Market); a bot of 52+ starts at {@link #GRADE_B} (AiCraftGrade.floorFor).
	 */
	static final int CRAFT_FROM = 1;
	/**
	 * B grade (AiData.GRADES: NONE 0, D 1, C 2, B 3, A 4, S 5): the B path and the skip over B (AiCraftGrade), the clan's gifts and loans
	 * below it (AiClanLife), the clan's first offer from it (AiBazaarBot), the rule of AiGearDeal below it (the GM shop sells up to C).
	 */
	static final int GRADE_B = 3;
	/** Candidates looked at per slot (plan order: the role's best items first). */
	private static final int PER_SLOT = 4;
	/** SA: adena the bot keeps after paying for it (life goes on: shots, potions, teleports). */
	private static final int SA_RESERVE = 300_000;
	/** The slots of the set (AiCraftGrade.setGrade too). */
	static final String[] SLOTS =
	{
		"weapon",
		"chest",
		"legs",
		"head",
		"gloves",
		"feet",
		"shield"
	};

	/**
	 * Core 06.12c (owner quiz 06.12): the jewel slots of a goal, after the armor - with their places on the paperdoll (neck 1, ear 2, finger 2,
	 * AiBrain.SLOTS).
	 */
	private static final String[] JEWELS =
	{
		"neck",
		"ear",
		"finger"
	};
	/**
	 * Core 06.12c (owner quiz 06.12: "the jewels by the means"): a jewel set of a grade is within the bot's means when it costs no more than
	 * the adena + the bank + this many hours of its income.
	 */
	static final int MEANS_HOURS = 10;

	/**
	 * One craft candidate: the item worn ({@code item}), the item crafted ({@code crafted}: itself or its Sealed piece). Core 06.12c:
	 * {@code missing} - the leaves of the chain (AiCraftChain.expand), {@code make} - the intermediates the Resource Crafter makes for it,
	 * {@code blockers} - the leaves without a source at the bot's level, {@code missingValue} - the leaves and the Resource Crafter fees.
	 */
	record Target(int item, int crafted, AiData.Recipe recipe, String slot, Map<Integer, Integer> missing, Map<Integer, Integer> make, List<Integer> blockers, long missingValue, int fee, String name)
	{
		boolean unseal()
		{
			return crafted != item;
		}
	}

	/** Bot name -> item id of its craft goal (kept until made or a clearly easier piece appears). */
	private static final Map<String, Integer> STICKY = new ConcurrentHashMap<>();
	/** Core 26.11b: bot name -> its last goal for the priority journal: {craft grade, item id, set name, goal words}. */
	private static final Map<String, String[]> LAST = new ConcurrentHashMap<>();
	/** Core 26.11b (user 26.11: "from 70 they save for S - S recipe quests, S resources and parts into the warehouse"): the stock level. */
	static final int STOCK_LEVEL = 70;
	/** S grade (AiData.GRADES: NONE 0, D 1, C 2, B 3, A 4, S 5). */
	static final int GRADE_S = 5;
	private static final String[] GRADE_NAMES =
	{
		"NG",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	private AiCraft()
	{
	}

	static String gradeName(int grade)
	{
		return (grade >= 0) && (grade < GRADE_NAMES.length) ? GRADE_NAMES[grade] : String.valueOf(grade);
	}

	// ---------------------------------------------------------------- the phase (AiCraftGrade)

	/** Core 26.11b: the grade of the bot's set - the lowest grade worn over the set slots (AiCraftGrade.setGrade). */
	static int setGrade(AiBrain.Snapshot s)
	{
		return AiCraftGrade.setGrade(s);
	}

	/** Core 26.11b: the grade the bot crafts now - one above its set grade, from D (B from Lv 52), 0 below D (AiCraftGrade.craftGrade). */
	static int craftGrade(AiBrain.Snapshot s)
	{
		return AiCraftGrade.craftGrade(s);
	}

	/** Core 26.11c: one of the bots that craft strictly grade by grade (AiCraftGrade.throughB). */
	static boolean throughB(String bot)
	{
		return AiCraftGrade.throughB(bot);
	}

	/** Core 26.11c: the B set was begun - a B piece worn or held (AiCraftGrade.holdsB). */
	static boolean holdsB(AiBrain.Snapshot s)
	{
		return AiCraftGrade.holdsB(s);
	}

	/** Core 26.11c: the grade of the armor the bot crafts now, 0 below D (AiCraftGrade.armorTarget). */
	static int armorTarget(AiBrain.Snapshot s, String bot)
	{
		return AiCraftGrade.armorTarget(s, bot);
	}

	/** Core 26.11c: the grade of the weapon the bot crafts now, 0 below D (AiCraftGrade.weaponTarget). */
	static int weaponTarget(AiBrain.Snapshot s, String bot)
	{
		return AiCraftGrade.weaponTarget(s, bot);
	}

	/** Core 26.11c: the grades in words - "B" or "B, weapon A" (AiCraftGrade.gradeWords). */
	static String gradeWords(int armor, int weapon)
	{
		return AiCraftGrade.gradeWords(armor, weapon);
	}

	/** Core 26.11b: the plan set the bot builds in this grade - 1 or 2 (AiCraftGrade.chosenSet). */
	static int chosenSet(AiData.GearPlan plan, AiBrain.Snapshot s, int grade)
	{
		return AiCraftGrade.chosenSet(plan, s, grade);
	}

	/** Core 26.11b: the Sealed piece a blacksmith unseals into this item, or {@code null} (AiCraftGrade.sealedOf). */
	static AiData.Gear sealedOf(int id)
	{
		return AiCraftGrade.sealedOf(id);
	}

	// ---------------------------------------------------------------- the goal

	/**
	 * The craft goal of the bot and what it still lacks. {@code bot} keeps the goal between calls ({@code null}: no memory).
	 * Core 26.11b: plus the stock of the next grade ({@link #stock} - from {@value #STOCK_LEVEL}) and the priority journal.
	 */
	static AiBrain.Wish wish(AiBrain.Snapshot s, String bot)
	{
		return wish(s, bot, -1);
	}

	/**
	 * Core 06.12c (owner quiz 06.12): the goal and the plan - the best target of every place of the plan (armor, shield, weapon, neck, the
	 * ears and the fingers below the jewel grade), expanded through the Resource Crafter on one copy of the stocks, the goal first:
	 * {@code make} - the plan's intermediates (the goal's first), {@code plan} - what the plan takes from the stocks (kept by count),
	 * {@code missing} - the goal's leaves.
	 * @param income the bot's income per hour (below 0 - not known: 0), for the jewel grade ({@link #jewelTarget})
	 */
	static AiBrain.Wish wish(AiBrain.Snapshot s, String bot, double income)
	{
		final Set<Integer> keep = new LinkedHashSet<>();
		final Map<Integer, Integer> stock = stock(s, bot, keep);
		final int jewels = jewelTarget(s, bot, income);
		final List<Target> all = candidatesAt(s, bot, jewels);
		if (all.isEmpty())
		{
			if (bot != null)
			{
				STICKY.remove(bot);
				journal(bot, s, null, false, jewels);
			}
			return new AiBrain.Wish(Map.of(), List.of(), 0, 0, Set.copyOf(keep), stock);
		}
		Target best = all.get(0);
		for (Target t : all)
		{
			if (better(t, best))
			{
				best = t;
			}
		}
		final Integer stuck = bot == null ? null : STICKY.get(bot);
		boolean replaced = stuck != null;
		if (stuck != null)
		{
			for (Target t : all)
			{
				if ((t.item() == stuck) && (t.blockers().size() <= best.blockers().size()))
				{
					best = t;
					replaced = false;
					break;
				}
			}
		}
		if (bot != null)
		{
			STICKY.put(bot, best.item());
			journal(bot, s, best, replaced, jewels);
		}
		for (int[] ing : best.recipe().ingredients())
		{
			keep.add(ing[0]);
		}
		keep.add(best.crafted());
		final List<String> targets = new ArrayList<>();
		final boolean mammon = best.unseal() && (AiData.unsealTo(best.item()) == null);
		targets.add(best.name() + " (" + best.recipe().rate() + "%" + (best.unseal() ? (mammon ? ", Sealed -> Blacksmith of Mammon, Ancient Adena" : ", Sealed -> blacksmith") : "") + (best.blockers().isEmpty() ? "" : ", no source yet: " + AiCraftChain.names(best.blockers())) + ")");
		// Core 06.12c: the goal first, then the rest of the plan - on one copy of the stocks.
		final Map<Integer, Integer> held = AiCraftChain.holdings(s);
		final AiCraftChain.Bom goal = AiCraftChain.expand(AiCraftChain.needOf(best.recipe(), 1), held, s.level());
		final Map<Integer, Integer> make = new LinkedHashMap<>(goal.make());
		final Map<Integer, Integer> plan = new LinkedHashMap<>(goal.used());
		for (Map.Entry<Target, Integer> e : planTargets(all, best, s, jewels).entrySet())
		{
			final AiCraftChain.Bom more = AiCraftChain.expand(AiCraftChain.needOf(e.getKey().recipe(), e.getValue()), held, s.level());
			more.make().forEach((k, v) -> make.merge(k, v, Integer::sum));
			more.used().forEach((k, v) -> plan.merge(k, v, Integer::sum));
		}
		// 14.12: the plan kept by count carries the spare kit of a recipe below 100 % (AiFarm.keepPlan) - the surplus is what lies above it.
		return new AiBrain.Wish(goal.leaves(), targets, best.recipe().id(), best.item(), Set.copyOf(keep), stock, make, AiFarm.keepPlan(plan, best.recipe().id()));
	}

	/**
	 * Core 06.12c: the rest of the plan besides the goal - the best target ({@link #better}) of every other slot, and of the goal's slot for its
	 * other places (the second ear / finger below the jewel grade) the goal again -> the crafts it takes.
	 */
	private static Map<Target, Integer> planTargets(List<Target> all, Target goal, AiBrain.Snapshot s, int jewels)
	{
		final Map<String, Target> bySlot = new LinkedHashMap<>();
		for (Target t : all)
		{
			final Target known = bySlot.get(t.slot());
			if ((known == null) || better(t, known))
			{
				bySlot.put(t.slot(), t);
			}
		}
		bySlot.put(goal.slot(), goal);
		final Map<Target, Integer> out = new LinkedHashMap<>();
		for (Target t : bySlot.values())
		{
			final int places = places(s, t.slot(), jewels) - (t == goal ? 1 : 0);
			if (places > 0)
			{
				out.put(t, places);
			}
		}
		return out;
	}

	/** Core 06.12c: the places of a slot the plan fills - 1, and for the ears / fingers those worn below the jewel grade. */
	private static int places(AiBrain.Snapshot s, String slot, int jewels)
	{
		if (!slot.equals("ear") && !slot.equals("finger"))
		{
			return 1;
		}
		int n = 0;
		for (int i = 0; i < AiBrain.SLOTS.length; i++)
		{
			if (AiBrain.SLOTS[i].equals(slot) && ((s.worn()[i] / 1_000_000_000L) < jewels))
			{
				n++;
			}
		}
		return n;
	}

	private static boolean better(Target a, Target b)
	{
		if (a.blockers().size() != b.blockers().size())
		{
			return a.blockers().size() < b.blockers().size();
		}
		final long ca = a.missingValue() + a.fee();
		final long cb = b.missingValue() + b.fee();
		if (ca != cb)
		{
			return ca < cb;
		}
		return a.recipe().rate() > b.recipe().rate();
	}

	/**
	 * Every piece of the role's plan the bot could craft now. Core 26.11b: all of one grade ({@link #craftGrade} - the set is finished
	 * before the next grade), the armor of one set ({@link #chosenSet}; the other set only for a slot the chosen one cannot craft).
	 * Core 26.11c: the armor by {@link #armorTarget}, the weapon by {@link #weaponTarget} ({@code bot} - the B path; {@code null} = not).
	 * Core 06.12c: the jewels by {@link #jewelTarget} (the income not known).
	 */
	static List<Target> candidates(AiBrain.Snapshot s, String bot)
	{
		return candidates(s, bot, -1);
	}

	/** Core 06.12c: the candidates with the jewels of the bot's means ({@code income} per hour, below 0 - not known). */
	static List<Target> candidates(AiBrain.Snapshot s, String bot, double income)
	{
		return candidatesAt(s, bot, jewelTarget(s, bot, income));
	}

	private static List<Target> candidatesAt(AiBrain.Snapshot s, String bot, int jewels)
	{
		final List<Target> out = new ArrayList<>();
		final AiBrain.Profile p = s.profile();
		final int armor = armorTarget(s, bot);
		final int weapon = weaponTarget(s, bot);
		if ((armor < CRAFT_FROM) || (p == null) || p.role().isEmpty())
		{
			return out;
		}
		final AiData.GearPlan plan = p.plan(armor);
		final AiData.GearPlan weaponPlan = weapon == armor ? plan : p.plan(weapon);
		final int set = chosenSet(plan, s, armor);
		// G1b (owner 14.12): a D / C piece is a goal only where AiGearDeal says craft (one way a slot); B and up pass as they are.
		for (String slot : SLOTS)
		{
			if (slot.equals("shield") && !p.shield())
			{
				continue;
			}
			final int si = AiBrain.worstSlot(slot, s.worn());
			if (si < 0)
			{
				continue;
			}
			final long worn = s.worn()[si];
			final int grade = slot.equals("weapon") ? weapon : armor;
			if ((worn > 0) && ((worn / 1_000_000_000L) >= grade))
			{
				continue; // This slot has the grade already.
			}
			if (slot.equals("weapon"))
			{
				if (weaponPlan != null)
				{
					addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, weaponPlan.weapons()));
				}
			}
			else if (plan == null)
			{
				continue;
			}
			else if (slot.equals("shield"))
			{
				addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, plan.shields()));
			}
			else
			{
				if (slot.equals("legs") && AiCraftGrade.fullChest(plan, set))
				{
					continue; // A full armor / robe of the set covers the legs (Avadon Robe, Dark Crystal Robe...).
				}
				final List<Integer> mine = AiCraftGrade.setPieces(plan, set, slot);
				final List<Integer> pieces = mine.stream().anyMatch(AiCraftGrade::craftable) ? mine : AiCraftGrade.setPieces(plan, set == 1 ? 2 : 1, slot);
				addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, pieces));
			}
		}
		// Core 06.12c (owner quiz 06.12: "the jewels by the means"): neck, ears, fingers - like the armor, never an epic (a dream: the Market).
		final AiData.GearPlan jewelPlan = jewels < CRAFT_FROM ? null : p.plan(jewels);
		if (jewelPlan != null)
		{
			for (String slot : JEWELS)
			{
				final int si = AiBrain.worstSlot(slot, s.worn());
				if (si < 0)
				{
					continue;
				}
				final long worn = s.worn()[si];
				if ((worn > 0) && ((worn / 1_000_000_000L) >= jewels))
				{
					continue; // The worst of this slot has the grade already.
				}
				addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, jewelsOf(jewelPlan, slot)));
			}
		}
		// A3 (owner quiz 14.12 evening: "the spare is a goal - craft or buy the same piece"): with no goal of the plan, the enchant spare of a
		// worn piece (Snapshot.spares) - B and up by its recipe, D / C only where AiGearDeal says craft (one way a piece; else the trip buys it).
		for (int id : out.isEmpty() ? s.spares() : List.<Integer> of())
		{
			final AiData.Gear gear = AiData.getGear(id);
			final long score = AiBrain.score(gear, p, s.level());
			if ((gear != null) && (score > 0) && ((gear.grade() >= GRADE_B) || (AiGearDeal.deal(gear, s, bot).way() == AiGearDeal.Way.CRAFT)))
			{
				addSlot(out, s, p, gear.slot(), score - 1, List.of(id));
			}
		}
		return out;
	}

	/** Core 06.12c: the plan's jewels of a gear.json slot, no epic (AiGearGift.EPIC). */
	private static List<Integer> jewelsOf(AiData.GearPlan plan, String slot)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int id : plan.jewels())
		{
			final AiData.Gear gear = AiData.getGear(id);
			if ((gear != null) && gear.slot().equals(slot) && !AiGearGift.EPIC.contains(id))
			{
				ids.add(id);
			}
		}
		return ids;
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "the jewels by the means"): the grade of the jewels the bot crafts - from the grade of its level down to
	 * the floor of its level (G1b, AiCraftGrade.floorFor: D for 20-51, B from 52), the first whose set costs no more than its means: adena +
	 * bank + {@value #MEANS_HOURS} h of its income (below 0 - not known: 0). The set of a grade - for every place (neck 1, ear 2, finger 2)
	 * worn below it, the cheapest craftable non-epic jewel of the plan (the leaves at the reference value, the Resource Crafter fees, the
	 * bot's fee). Nothing affordable - the floor; 0 below D (a D / C jewel is a goal only where AiGearDeal says craft).
	 */
	static int jewelTarget(AiBrain.Snapshot s, String bot, double income)
	{
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final AiBrain.Profile p = s.profile();
		if ((levelGrade < CRAFT_FROM) || (p == null) || p.role().isEmpty())
		{
			return 0;
		}
		final int floor = AiCraftGrade.floorFor(levelGrade);
		final double means = (double) s.adena() + s.bank() + (Math.max(0, income) * MEANS_HOURS);
		for (int g = levelGrade; g > floor; g--)
		{
			final long cost = jewelSetCost(s, g);
			if ((cost >= 0) && (cost <= means))
			{
				return g;
			}
		}
		return floor;
	}

	/**
	 * Core 06.12c: what the jewels of grade {@code g} still cost the bot (one copy of its stocks for the grade): every place worn below
	 * {@code g} - a held jewel of the plan of that grade, else the cheapest craft. -1 = no plan of the grade.
	 */
	static long jewelSetCost(AiBrain.Snapshot s, int g)
	{
		final AiData.GearPlan plan = (s.profile() == null) || s.profile().role().isEmpty() ? null : s.profile().plan(g);
		if (plan == null)
		{
			return -1;
		}
		Map<Integer, Integer> held = AiCraftChain.holdings(s);
		long total = 0;
		for (int i = 0; i < AiBrain.SLOTS.length; i++)
		{
			final String slot = AiBrain.SLOTS[i];
			if ((!slot.equals("neck") && !slot.equals("ear") && !slot.equals("finger")) || ((s.worn()[i] / 1_000_000_000L) >= g))
			{
				continue;
			}
			final List<Integer> ids = jewelsOf(plan, slot);
			int spare = 0;
			for (int id : ids)
			{
				if (held.getOrDefault(id, 0) > 0)
				{
					spare = id;
					break;
				}
			}
			if (spare > 0)
			{
				held.merge(spare, -1, Integer::sum); // A jewel of the grade lies in the bag / the warehouse.
				continue;
			}
			long cheapest = Long.MAX_VALUE;
			Map<Integer, Integer> after = null;
			for (int id : ids)
			{
				final AiData.Gear gear = AiData.getGear(id);
				final AiData.Gear sealed = gear == null || !gear.recipes().isEmpty() ? null : sealedOf(id);
				final List<Integer> recipes = gear == null ? List.of() : sealed != null ? sealed.recipes() : gear.recipes();
				for (int rid : recipes)
				{
					final AiData.Recipe r = AiData.getRecipe(rid);
					if (r == null)
					{
						continue;
					}
					final Map<Integer, Integer> trial = new HashMap<>(held);
					final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, 1), trial, -1);
					final long cost = bom.value() + bom.fees() + AiSocial.botCraftFee(r.fee());
					if (cost < cheapest)
					{
						cheapest = cost;
						after = trial;
					}
				}
			}
			if (after != null)
			{
				total += cheapest;
				held = after;
			}
		}
		return total;
	}

	/** The best recipe variant of up to {@value #PER_SLOT} pieces of the list (plan order) the bot does not hold and would wear. */
	private static void addSlot(List<Target> out, AiBrain.Snapshot s, AiBrain.Profile p, String slot, long worn, List<Integer> ids)
	{
		int looked = 0;
		for (int id : ids)
		{
			if (looked >= PER_SLOT)
			{
				break;
			}
			final AiData.Gear gear = AiData.getGear(id);
			if ((gear == null) || (s.have(id) > 0) || (AiBrain.score(gear, p, s.level()) <= worn))
			{
				continue;
			}
			int crafted = id;
			List<Integer> recipes = gear.recipes();
			if (recipes.isEmpty())
			{
				final AiData.Gear sealed = sealedOf(id);
				if ((sealed == null) || (s.have(sealed.id()) > 0))
				{
					continue; // Not craftable, or the Sealed piece is there already (the blacksmith job).
				}
				crafted = sealed.id();
				recipes = sealed.recipes();
			}
			Target best = null;
			for (int rid : recipes)
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				if (r == null)
				{
					continue;
				}
				final Target t = target(s, id, crafted, r, slot, gear.name());
				if ((best == null) || better(t, best))
				{
					best = t;
				}
			}
			if (best != null)
			{
				out.add(best);
				looked++;
			}
		}
	}

	/**
	 * Core 26.11b (user 26.11: "from 70 they save for S"): the stock of S - from {@value #STOCK_LEVEL} while the bot does not craft S yet
	 * (the A set first, also at 76+): the recipes and the key parts of the S set and the S weapon of its plan that it does not hold
	 * (item -> count still lacking; the quests #623 / #617 / #619 and the Market look at it). Every ingredient of those pieces goes into
	 * {@code keepOut}: stored in the warehouse, never sold nor offered to other bots.
	 */
	static Map<Integer, Integer> stock(AiBrain.Snapshot s, String bot, Set<Integer> keepOut)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		final AiBrain.Profile p = s.profile();
		final boolean armorS = armorTarget(s, bot) >= GRADE_S;
		final boolean weaponS = weaponTarget(s, bot) >= GRADE_S;
		if ((s.level() < STOCK_LEVEL) || (p == null) || p.role().isEmpty() || (armorS && weaponS))
		{
			return out;
		}
		final AiData.GearPlan plan = p.plan(GRADE_S);
		if (plan == null)
		{
			return out;
		}
		final int set = chosenSet(plan, s, GRADE_S);
		final List<Integer> pieces = new ArrayList<>();
		for (int id : weaponS ? List.<Integer> of() : plan.weapons())
		{
			if (AiCraftGrade.craftable(id))
			{
				pieces.add(id); // One weapon: the plan's best craftable.
				break;
			}
		}
		for (String slot : SLOTS)
		{
			if (!armorS && !slot.equals("weapon") && !slot.equals("shield"))
			{
				pieces.addAll(AiCraftGrade.setPieces(plan, set, slot)); // Core 26.11c: only what is not crafted in S already.
			}
		}
		if (!armorS && p.shield() && !plan.shields().isEmpty())
		{
			pieces.add(plan.shields().get(0));
		}
		for (int id : pieces)
		{
			final AiData.Gear gear = AiData.getGear(id);
			if ((gear == null) || (s.have(id) > 0))
			{
				continue;
			}
			int crafted = id;
			List<Integer> recipes = gear.recipes();
			if (recipes.isEmpty())
			{
				final AiData.Gear sealed = sealedOf(id);
				if ((sealed == null) || (s.have(sealed.id()) > 0))
				{
					continue;
				}
				crafted = sealed.id();
				recipes = sealed.recipes();
			}
			AiData.Recipe cheapest = null;
			long cost = Long.MAX_VALUE;
			for (int rid : recipes)
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				if (r == null)
				{
					continue;
				}
				long v = 0;
				for (int[] ing : r.ingredients())
				{
					v += (long) Math.max(0, ing[1] - s.have(ing[0])) * AiCraftChain.unitValue(ing[0]);
				}
				if (v < cost)
				{
					cost = v;
					cheapest = r;
				}
			}
			if (cheapest == null)
			{
				continue;
			}
			keepOut.add(crafted);
			for (AiData.Recipe r : recipes.stream().map(AiData::getRecipe).filter(java.util.Objects::nonNull).toList())
			{
				keepOut.add(r.recipeItem()); // Any variant's recipe is worth keeping.
			}
			for (int[] ing : cheapest.ingredients())
			{
				keepOut.add(ing[0]);
				final AiData.Good good = AiData.getGood(ing[0]);
				final int lack = ing[1] - s.have(ing[0]);
				if ((lack > 0) && (good != null) && ("part".equals(good.cls()) || "recipe".equals(good.cls())))
				{
					out.merge(ing[0], lack, Integer::sum);
				}
			}
		}
		return out;
	}

	/**
	 * Core 26.11b (user 26.11: "watch for every bot whether its craft priorities changed"): one journal line per change of the goal -
	 * the grade, the set, the piece, and why (first goal, the piece is made, the grade changed, an easier piece, no goal).
	 */
	private static void journal(String bot, AiBrain.Snapshot s, Target best, boolean replaced, int jewels)
	{
		final int grade = armorTarget(s, bot);
		final int weapon = weaponTarget(s, bot);
		final AiData.Gear made = best == null ? null : AiData.getGear(best.item());
		final AiData.GearPlan plan = s.profile() == null || s.profile().role().isEmpty() || grade < CRAFT_FROM ? null : s.profile().plan(grade);
		final String set = AiCraftGrade.setName(plan, chosenSet(plan, s, grade));
		final String[] now =
		{
			grade + "/" + weapon,
			best == null ? "0" : String.valueOf(best.item()),
			set,
			best == null ? "-" : best.name() + " (" + gradeName(made != null ? made.grade() : grade) + ", " + best.recipe().rate() + "%" + (best.blockers().isEmpty() ? "" : ", no source: " + AiCraftChain.names(best.blockers())) + ")",
			String.valueOf(jewels) // Core 06.12c: the jewel grade - its change is a change of the grade too.
		};
		final String[] was = LAST.put(bot, now);
		if ((was != null) && was[1].equals(now[1]) && was[0].equals(now[0]) && was[4].equals(now[4]))
		{
			return;
		}
		final String why;
		if (was == null)
		{
			final String reason = AiCraftGrade.gradeReason(s, bot);
			why = "first goal (" + AiCraftGrade.gradeWords(grade, weapon, jewels) + (reason.isEmpty() ? "" : "; " + reason) + ")";
		}
		else if (best == null)
		{
			why = AiBrain.gradeForLevel(s.level()) < CRAFT_FROM ? "below D" : "the set of " + gradeName(setGrade(s)) + " is complete for Lv " + s.level() + " (or its D / C pieces are bought - AiGearDeal)";
		}
		else if (!was[0].equals(now[0]) || !was[4].equals(now[4]))
		{
			final String[] g = was[0].split("/");
			final String reason = AiCraftGrade.gradeReason(s, bot);
			why = "grade " + (g.length == 2 ? AiCraftGrade.gradeWords(Integer.parseInt(g[0]), Integer.parseInt(g[1]), Integer.parseInt(was[4])) : was[0]) + " -> " + AiCraftGrade.gradeWords(grade, weapon, jewels) + " (Lv " + s.level() + ", set grade " + gradeName(setGrade(s)) + (reason.isEmpty() ? "" : "; " + reason) + ")";
		}
		else if (!was[2].equals(now[2]))
		{
			why = "set " + was[2] + " -> " + set;
		}
		else if (replaced)
		{
			why = "an easier piece (fewer items without a source)";
		}
		else
		{
			why = "the last piece is made or held";
		}
		final String line = "PRIORITY Lv " + s.level() + ": " + (was == null ? "-" : was[3]) + " -> " + now[3] + (set.isEmpty() ? "" : " [set " + set + "]") + " - " + why;
		AiDebugLog.log(bot, "CRAFT", line);
		AiCraftLab.onPriority(bot, s.level(), line);
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "the resources down to the base"): one candidate through the chain of the Resource Crafter on a copy of
	 * the bag + the warehouse - the missing leaves, the intermediates to make, the leaves without a source at the bot's level (blockers),
	 * their value with the Resource Crafter fees.
	 */
	private static Target target(AiBrain.Snapshot s, int item, int crafted, AiData.Recipe r, String slot, String name)
	{
		final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, 1), AiCraftChain.holdings(s), s.level());
		final List<Integer> blockers = new ArrayList<>();
		for (int leaf : bom.leaves().keySet())
		{
			if (AiCraftChain.source(leaf, s.level()) == null)
			{
				blockers.add(leaf);
			}
		}
		return new Target(item, crafted, r, slot, bom.leaves(), bom.make(), blockers, bom.value() + bom.fees(), AiSocial.botCraftFee(r.fee()), name);
	}

	// ---------------------------------------------------------------- the blacksmith

	/**
	 * One blacksmith exchange: {@code from} + {@code extra} + {@code adena} -> {@code product} at one of {@code npcs}. Core 28.11b: {@code product}
	 * {@link AiEnchant#AUGMENT} - an augmentation of the worn weapon ({@code from} - the life stone, {@code extra} - the gemstones,
	 * {@code adena} - the removal fee of a re-roll; AiEnchant.augmentJob / augment).
	 */
	record SmithJob(boolean sa, int from, Map<Integer, Integer> extra, int adena, int product, Set<Integer> npcs, String what)
	{
		/** Adena for the job's purchases (crystal, gems) not in the bag, plus the fee. */
		int cost(Map<Integer, Integer> bag)
		{
			long c = adena;
			for (Map.Entry<Integer, Integer> e : extra.entrySet())
			{
				final int lack = e.getValue() - bag.getOrDefault(e.getKey(), 0);
				final AiData.Supply sup = AiData.getSupply(e.getKey());
				if ((lack > 0) && (sup != null))
				{
					c += (long) AiBrain.botPrice(e.getKey(), sup.price()) * lack;
				}
			}
			return (int) Math.min(Integer.MAX_VALUE, c);
		}
	}

	/**
	 * Blacksmith jobs the bot can do now: Sealed pieces of its plan to unseal (free), and the special ability of its worn C / B
	 * weapon (town blacksmiths) when the bank and the bag pay for it with {@value #SA_RESERVE} adena left.
	 * @param weaponId the worn weapon (0 = none)
	 */
	static List<SmithJob> smithJobs(AiBrain.Snapshot s, int weaponId)
	{
		final List<SmithJob> jobs = new ArrayList<>();
		final AiBrain.Profile p = s.profile();
		for (Map.Entry<Integer, Integer> e : s.bag().entrySet())
		{
			final List<AiData.Unseal> ways = AiData.unsealFrom(e.getKey());
			if (ways.isEmpty())
			{
				continue;
			}
			AiData.Unseal best = null;
			final AiData.Gear sealedGear = AiData.getGear(e.getKey());
			final String type = sealedGear == null ? p.armor() : p.armorFor(sealedGear.grade()); // Core 08.12: the type of the bot's variant.
			for (AiData.Unseal u : ways)
			{
				if (u.atype().equals(type))
				{
					best = u;
				}
			}
			if (best == null)
			{
				best = ways.get(0);
			}
			final AiData.Gear to = AiData.getGear(best.to());
			final int si = to == null ? -1 : AiBrain.worstSlot(to.slot(), s.worn());
			if ((to == null) || (si < 0) || (AiBrain.score(to, p, s.level()) <= s.worn()[si]))
			{
				continue; // Not better than what the bot wears (a Sealed piece to sell, or the grade is too high yet).
			}
			jobs.add(new SmithJob(false, e.getKey(), Map.of(), 0, best.to(), best.npcs(), "unseal " + to.name()));
		}
		final AiData.Bestow sa = chooseSa(p, weaponId);
		if (sa != null)
		{
			final Map<Integer, Integer> extra = new LinkedHashMap<>();
			extra.put(sa.crystal(), 1);
			if (sa.gem() > 0)
			{
				extra.put(sa.gem(), sa.gems());
			}
			final SmithJob job = new SmithJob(true, weaponId, extra, sa.adena(), sa.product(), sa.npcs(), "special ability " + sa.sa());
			final long money = s.adena() + s.wh().getOrDefault(57, 0);
			if ((job.cost(s.bag()) + SA_RESERVE + s.travelReserve()) <= money)
			{
				jobs.add(job);
			}
		}
		return jobs;
	}

	/** The special ability of the role for this weapon at a town blacksmith (not the Blacksmith of Mammon), or {@code null}. */
	static AiData.Bestow chooseSa(AiBrain.Profile p, int weaponId)
	{
		if ((weaponId <= 0) || (p == null) || (AiData.bestowOf(weaponId) != null))
		{
			return null; // No weapon, or it has an SA already.
		}
		final AiData.Gear g = AiData.getGear(weaponId);
		if ((g == null) || (g.temp() > 0))
		{
			return null; // Shadow weapons: no SA.
		}
		final AiData.Bestow table = p.outfit() == null ? null : p.outfit().saBestow(g.grade(), weaponId);
		if (table != null)
		{
			return table; // Core 08.12 (owner quiz 08.12): the special ability of the class table - the bot's pick first.
		}
		AiData.Bestow best = null;
		int bestScore = 0;
		for (AiData.Bestow b : AiData.bestowFor(weaponId))
		{
			if (b.mammon())
			{
				continue;
			}
			final int sc = saScore(b.sa(), p.mage(), "BOW".equals(g.kind()), "DAGGER".equals(g.kind()));
			if (sc > bestScore)
			{
				bestScore = sc;
				best = b;
			}
		}
		return best;
	}

	/** How much the role wants a special ability (0 = not at all). */
	static int saScore(String sa, boolean mage, boolean bow, boolean dagger)
	{
		final String n = sa.toLowerCase(Locale.ROOT);
		if (mage)
		{
			if (n.equals("acumen"))
			{
				return 10;
			}
			if (n.equals("empower") || n.equals("m. atk.") || n.equals("magic power"))
			{
				return 9;
			}
			if (n.equals("mana up") || n.equals("conversion"))
			{
				return 8;
			}
			if (n.equals("magic focus") || n.equals("mp regeneration") || n.equals("magic regeneration"))
			{
				return 6;
			}
			return n.startsWith("magic ") || n.equals("mental shield") ? 4 : 1;
		}
		if (bow)
		{
			return switch (n)
			{
				case "cheap shot" -> 10;
				case "focus" -> 9;
				case "guidance" -> 8;
				case "quick recovery" -> 6;
				case "critical bleed", "critical poison", "evasion" -> 5;
				default -> 2;
			};
		}
		return switch (n)
		{
			case "haste", "rsk. haste" -> 10;
			case "focus", "rsk. focus" -> dagger ? 10 : 9;
			case "critical damage", "back blow" -> dagger ? 9 : 8;
			case "health" -> 7;
			case "guidance", "anger", "critical anger" -> 6;
			case "towering blow", "wide blow", "hp drain", "critical drain" -> 5;
			case "evasion", "rsk. evasion", "light", "critical stun", "critical bleed", "critical poison" -> 4;
			default -> 2;
		};
	}

	/** Panel / log: the goal of every bot that has one. */
	static Map<String, Integer> stickyGoals()
	{
		return new HashMap<>(STICKY);
	}
}
