/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 05.12 (user quiz 05.12, rounds 1-3): rational restock of the consumables. Nothing is free and nobody has a discount any more -
 * the GM shop sells the consumables at the reference price (bots and players alike), a merchant at his own price, the Market lot when
 * cheaper. How much: the stock is hours of the bot's OWN measured use (the meter) - 2 to 12 hours, the cheaper the consumables against
 * its own income the longer; never more than the need, whatever the bank holds. When: topped up on any trip below a third of the
 * stock; a trip of its own only for the weapon shots / arrows, HP potions, the pet's supplies and the reagents of its attack skills
 * below an eighth (at least 10 minutes of use) - and never during a raid, an event, the festival or while it helps a player (callers).
 * In a party it asks the party and the clan first (sold at the reference price or given), then goes by Scroll of Escape and comes back.
 * Every such choice is a {@link Decision} with the code's answer; {@link #director} is the seat of a model later (null - the code).
 * Logic file: no core calls - the bag counts of AiBrain.Snapshot, prices of AiKb / AiData; the party, the clan and the Market -
 * AiSupplyShare (Core 06.12: split out, the file limit).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;


final class AiSupply
{
	private static final Logger LOGGER = Logger.getLogger(AiSupply.class.getName());

	/** What a consumable is for - the budget pays the groups in this order. */
	enum Group
	{
		/** HP potions - survival: may start a trip, the bank pays their first hour. */
		HP("банки HP", true, true),
		/** The weapon's shots and the bow's arrows - the damage: may start a trip, the bank pays their first hour. */
		MAIN("заряды и стрелы", true, true),
		/** The pet's shots and the summon / cubic crystals - a summoner's weapon: may start a trip, the bank pays their first hour. */
		PET("припасы пета", true, true),
		/** Reagents of the attack and heal skills (Cursed Bone, Energy Stone, the ore of Aura Flash / Major Heal) - may start a trip. */
		FIGHT("реагенты атаки", true, false),
		/** CP potions - PvP only: topped up along the way. */
		CP("банки CP", false, false),
		/** Reagents of the buffs (the ore of Greater Might, chants, prophecies) - topped up along the way. */
		BUFF("руда бафов", false, false);

		final String words;
		final boolean trip;
		final boolean bank;

		Group(String words, boolean trip, boolean bank)
		{
			this.words = words;
			this.trip = trip;
			this.bank = bank;
		}
	}

	/** A consumable of the bot: its group and the use per hour before the meter knows the bot. */
	record Use(Group group, double perHour)
	{
	}

	/** One consumable in the plan: the use per hour, the price, the stock, the thresholds, what the bag has, what to buy. */
	record Line(int itemId, Group group, double perHour, int price, int target, int topUpBelow, int tripBelow, int urgentBelow, int have, int buy)
	{
		Line withBuy(int n)
		{
			return new Line(itemId, group, perHour, price, target, topUpBelow, tripBelow, urgentBelow, have, n);
		}

		/** Minutes of use the bag holds. */
		int minutesLeft()
		{
			return perHour <= 0 ? Integer.MAX_VALUE : (int) Math.min(Integer.MAX_VALUE, (have * 60.0) / perHour);
		}
	}

	/** The consumables of a trip: what to buy, its cost and the part of it the warehouse pays, the hours of stock, the lines. */
	record Plan(Map<Integer, Integer> buy, long cost, long fromBank, double hours, double costPerHour, String why, List<Line> lines)
	{
		static final Plan NONE = new Plan(Map.of(), 0, 0, 0, 0, "", List.of());
	}

	/** What the meter knows of the bot: use per hour by item, income per hour (below 0 - not known yet). */
	record Rates(Map<Integer, Double> perHour, double income)
	{
		static final Rates NONE = new Rates(Map.of(), -1);

		double of(int itemId, double fallback)
		{
			final Double r = perHour.get(itemId);
			return r == null ? fallback : r;
		}
	}

	/** A choice the code made and a model may make later: the options in words, the code's answer, the facts it rests on. */
	record Decision(String bot, String topic, List<String> options, int byCode, String facts)
	{
	}

	/**
	 * The seat of a model (STATUS "Директор ИИ: точки решений"): given a decision it returns the option, or -1 to keep the code's
	 * answer. Null - the code decides (05.12). It is called on the bot's own thread - a model must answer from a cache, never wait.
	 */
	static volatile ToIntFunction<Decision> director;

	// ---------------------------------------------------------------- numbers (java1.log 03.12 22:24 - 04.12 12:12, ~150 bots)

	/** Measured: median use of the bots that refilled at least twice in 14 h - soulshots D 1 351 / C 1 383 an hour. */
	static final double SOULSHOTS_PER_HOUR = 1_350;
	/** Measured: blessed spiritshots D 821 / C 744 an hour. */
	static final double SPIRITSHOTS_PER_HOUR = 800;
	/** Measured: Bone Arrow 5 761 / Fine Steel Arrow 6 285 an hour. */
	static final double ARROWS_PER_HOUR = 6_000;
	/** Measured: Greater Healing Potion 10 an hour (Healing Potion 8, Lesser 13). */
	static final double HP_POTIONS_PER_HOUR = 10;
	/** Measured: Greater CP Potion 26 an hour (PvP). */
	static final double CP_POTIONS_PER_HOUR = 26;
	/** Estimate (no measure - the bots did not buy reagents): an attack skill with a reagent is cast this often an hour at most... */
	static final double FIGHT_CASTS_PER_HOUR = 60;
	/** ...or a quarter of the times its reuse allows, whichever is less. */
	static final double FIGHT_REUSE_SHARE = 0.25;
	/** Estimate: a buff with a reagent is cast this often an hour (2-hour buffs on a party) - Core 06.12: never more often than its reuse allows. */
	static final double BUFF_CASTS_PER_HOUR = 6;
	/** Core 06.12: a summon with a reagent (a necromancer's corpse servant, a mass cubic) is cast this often an hour - again when it dies. */
	static final double SUMMONS_PER_HOUR = 2;
	/**
	 * Core 06.12 (user quiz 06.12: "Spirit Ore, Soul Ore and Energy Stones - at least 500, more when there is money, without overdoing it";
	 * 05.12 for Cursed Bone: 500-1 500 at x1): a stock of at least {@value #REAGENT_FLOOR}, up to three times that (12 h of stock), when
	 * the bag's share pays for it.
	 */
	static final int ENERGY_STONE = 5589;
	static final int CURSED_BONE = 2508;
	static final Set<Integer> FLOOR_REAGENTS = Set.of(AiBrain.SPIRIT_ORE, AiBrain.SOUL_ORE, ENERGY_STONE, CURSED_BONE);
	static final int REAGENT_FLOOR = 500;
	/**
	 * Core 06.12 (user quiz 06.12 on the holy water: "from a few to a couple of dozen by the rates and the money - see for yourself"): an
	 * item of {@value #EXPENSIVE_PRICE} adena or more (holy water, Phoenix Blood, Summoning Crystal, crystals B / A / S) is kept at
	 * {@value #EXPENSIVE_MIN}-{@value #EXPENSIVE_MAX} by the same hours, topped up along the way only - never a trip of its own.
	 */
	static final int EXPENSIVE_PRICE = 5_000;
	static final int EXPENSIVE_MIN = 3;
	static final int EXPENSIVE_MAX = 20;
	/**
	 * Core 06.12 (user quiz 06.12): the meter counts the hours of fighting only - a pause without a fight longer than
	 * {@value #FIGHT_GAP_MS} ms (a quest, the town, the road, AFK, stuck) is dropped whole; a longer gap between two ticks counts as
	 * {@value #TICK_GAP_MS} ms at most.
	 */
	static final long FIGHT_GAP_MS = 120_000;
	static final long TICK_GAP_MS = 15_000;

	/** Below a third of the stock - topped up on any trip; at least a third - not bought at all (the user: "not while there are a couple of thousand"). */
	static final int TOP_UP_DIVISOR = 3;
	/** Below an eighth of the stock (and at least {@value #TRIP_MIN_MINUTES} minutes of use) - a trip of its own (groups that may start one). */
	static final int TRIP_DIVISOR = 8;
	static final int TRIP_MIN_MINUTES = 10;
	/** Below this many minutes of use - urgent: the hourly limit of own trips does not hold. */
	static final int URGENT_MINUTES = 10;
	/** The warehouse pays only the first hour of HP potions, shots / arrows and the pet's supplies. */
	static final double BANK_HOURS = 1;
	/** Before a raid / siege / festival: topped up when below this share (%) of the stock. */
	static final int PREP_TOP_UP_PCT = 75;
	/** Meter: a window of use is measured after this many hours of fighting; older windows weigh {@code 1 - ALPHA}. */
	static final double WINDOW_HOURS = 0.5;
	static final double ALPHA = 0.5;

	private AiSupply()
	{
	}

	// ---------------------------------------------------------------- prices

	/** The reference price of an item (the Mana Potion - {@link AiBrain#MANA_PRICE}); at least 1. */
	static int price(int itemId)
	{
		if (itemId == AiBrain.MANA_POTION)
		{
			return AiBrain.MANA_PRICE;
		}
		final AiKb.Item it = AiKb.getItem(itemId);
		if ((it != null) && (it.price() > 0))
		{
			return it.price();
		}
		final AiData.Supply s = AiData.getSupply(itemId);
		return (s != null) && (s.price() > 0) ? s.price() : 1;
	}

	/** The item's name from the KB ("item N" if unknown). */
	static String name(int itemId)
	{
		final AiKb.Item it = AiKb.getItem(itemId);
		return it == null ? AiBrain.itemName(itemId) : it.name();
	}

	// ---------------------------------------------------------------- what the bot burns

	/**
	 * The consumables of the bot: the HP potion of its level, the CP potion from {@link AiBrain#GHP_LEVEL}, the weapon's shots, the bow's
	 * arrows, and what its skills and pet burn ({@link AiBrain.Snapshot#reagents}, read by AiSocial.reagents).
	 */
	static Map<Integer, Use> catalogue(AiBrain.Snapshot s)
	{
		final Map<Integer, Use> out = new LinkedHashMap<>();
		out.put(AiBrain.potionFor(s.level()), new Use(Group.HP, HP_POTIONS_PER_HOUR));
		if (s.level() >= AiBrain.GHP_LEVEL)
		{
			out.put(AiBrain.CP_POTION, new Use(Group.CP, CP_POTIONS_PER_HOUR));
		}
		if (s.profile() != null)
		{
			out.put(AiBrain.shotFor(s.profile(), s.weaponGrade()), new Use(Group.MAIN, s.profile().mage() ? SPIRITSHOTS_PER_HOUR : SOULSHOTS_PER_HOUR));
		}
		if (s.bow())
		{
			out.put(AiBrain.arrowFor(s.weaponGrade()), new Use(Group.MAIN, ARROWS_PER_HOUR));
		}
		for (Map.Entry<Integer, Use> e : s.reagents().entrySet())
		{
			out.merge(e.getKey(), e.getValue(), AiSupply::stronger);
		}
		return out;
	}

	/** Two uses of one item (a skill and the pet): the more important group, the sum of the uses. */
	static Use stronger(Use a, Use b)
	{
		return new Use(a.group().ordinal() <= b.group().ordinal() ? a.group() : b.group(), a.perHour() + b.perHour());
	}

	/** Use per hour of a skill's reagent before the meter knows it: {@code count} a cast, casts an hour by its kind and reuse. */
	static double skillUse(int count, boolean buff, int reuseMs)
	{
		if (buff)
		{
			return count * (reuseMs > 0 ? Math.min(BUFF_CASTS_PER_HOUR, 3_600_000.0 / reuseMs) : BUFF_CASTS_PER_HOUR); // Core 06.12: Salvation - once an hour.
		}
		final double byReuse = reuseMs > 0 ? (FIGHT_REUSE_SHARE * 3_600_000.0) / reuseMs : FIGHT_CASTS_PER_HOUR;
		return count * Math.min(FIGHT_CASTS_PER_HOUR, byReuse);
	}

	/** Core 06.12: the use of a summon with a reagent - {@value #SUMMONS_PER_HOUR} summons an hour, not an attack of every minute. */
	static double summonUse(int count)
	{
		return count * SUMMONS_PER_HOUR;
	}

	/** What the bag holds of a consumable: the weapon's shots count the beginner ones (No grade) and a mage's plain spiritshots of the grade. */
	static int have(AiBrain.Snapshot s, int itemId)
	{
		int n = s.bag().getOrDefault(itemId, 0);
		if ((s.profile() != null) && (itemId == AiBrain.shotFor(s.profile(), s.weaponGrade())))
		{
			n = AiBrain.shotsHeld(s.bag(), s.profile(), s.weaponGrade());
			if (s.profile().mage())
			{
				n += s.bag().getOrDefault(AiBrain.plainSpiritshotFor(s.weaponGrade()), 0);
			}
		}
		return n;
	}

	// ---------------------------------------------------------------- how much

	/**
	 * Hours of stock: {@code base x income / cost} between {@code min} and {@code max} of life.ini (2 / 4 / 12) - a bot whose consumables
	 * cost a quarter of what it earns keeps 12 h (x100), half - 8 h, all of it - 4 h, more - 2 h (x1). Income not known yet - the base.
	 */
	static double hours(double costPerHour, double income)
	{
		final double min = AiLife.supplyHoursMin();
		final double max = Math.max(min, AiLife.supplyHoursMax());
		final double base = baseHours();
		if (costPerHour <= 0)
		{
			return max;
		}
		if (income < 0)
		{
			return base;
		}
		return Math.max(min, Math.min(max, (base * income) / costPerHour));
	}

	/** The base of the hours of stock (life.ini SupplyHoursBase within Min..Max). */
	static double baseHours()
	{
		final double min = AiLife.supplyHoursMin();
		return Math.max(min, Math.min(Math.max(min, AiLife.supplyHoursMax()), AiLife.supplyHoursBase()));
	}

	/**
	 * The stock of one item: its use for the hours. Core 06.12 (user quiz 06.12): the cheap reagents at least {@value #REAGENT_FLOOR}
	 * (x hours / base: 500 for a poor bot, up to 1 500 for a rich one) - before the first measure only that (the estimate of a skill used
	 * now and then, Banish Undead, would buy 1 800 Soul Ore blind); the expensive ones {@value #EXPENSIVE_MIN}-{@value #EXPENSIVE_MAX} by
	 * the measured use, {@value #EXPENSIVE_MIN} before it. {@code measured} - the use comes from the meter, not the estimate.
	 */
	static int stock(int itemId, double perHour, double hours, boolean measured)
	{
		if (price(itemId) >= EXPENSIVE_PRICE)
		{
			return measured ? (int) Math.max(EXPENSIVE_MIN, Math.min(EXPENSIVE_MAX, Math.ceil(perHour * hours))) : EXPENSIVE_MIN;
		}
		if (FLOOR_REAGENTS.contains(itemId))
		{
			final int floor = nice(REAGENT_FLOOR * Math.max(1, hours / baseHours()));
			return measured ? Math.max(floor, nice(perHour * hours)) : floor;
		}
		return nice(perHour * hours);
	}

	/** A round stock: up to 100 by 10, to 1 000 by 50, to 10 000 by 100, more by 500; at least 1. */
	static int nice(double n)
	{
		if (n <= 1)
		{
			return 1;
		}
		final int step = n < 100 ? 10 : n < 1_000 ? 50 : n < 10_000 ? 100 : 500;
		return (int) Math.min(Integer.MAX_VALUE, ((long) Math.ceil(n / step)) * step);
	}

	/** The lines of the bot: stock, thresholds and what the bag has, nothing bought yet. */
	static List<Line> lines(AiBrain.Snapshot s, Rates r)
	{
		final Map<Integer, Use> uses = catalogue(s);
		double cost = 0;
		final Map<Integer, Double> rate = new LinkedHashMap<>();
		for (Map.Entry<Integer, Use> e : uses.entrySet())
		{
			final double perHour = Math.max(0, r.of(e.getKey(), e.getValue().perHour()));
			rate.put(e.getKey(), perHour);
			cost += perHour * price(e.getKey());
		}
		final double h = hours(cost, r.income());
		final List<Line> out = new ArrayList<>();
		for (Map.Entry<Integer, Use> e : uses.entrySet())
		{
			final int id = e.getKey();
			final double perHour = rate.get(id);
			if (perHour <= 0)
			{
				continue; // The meter saw no use - nothing to keep.
			}
			final int target = stock(id, perHour, h, r.perHour().containsKey(id));
			final int topUp = Math.max(1, (int) Math.ceil(target / (double) TOP_UP_DIVISOR));
			// Core 06.12: an expensive item never starts a trip of its own (holy water for a Cleanse) - along the way only.
			final int trip = price(id) >= EXPENSIVE_PRICE ? 0 : Math.min(topUp, Math.max((int) Math.ceil(target / (double) TRIP_DIVISOR), (int) Math.ceil((perHour * TRIP_MIN_MINUTES) / 60.0)));
			final int urgent = Math.min(trip, (int) Math.ceil((perHour * URGENT_MINUTES) / 60.0));
			out.add(new Line(id, e.getValue().group(), perHour, price(id), target, topUp, trip, urgent, have(s, id), 0));
		}
		out.sort((a, b) -> a.group().ordinal() - b.group().ordinal());
		return out;
	}

	/**
	 * The consumables of a trip. {@code cash} - the bag's adena free to spend (after the road and the debts), {@code bank} - the warehouse's.
	 * First the first hour of HP potions, shots / arrows and the pet's supplies (from the bag, what it lacks from the bank); then the
	 * rest of every line up to its stock, by the order of the groups, from at most {@code SupplySharePercent} (50) % of the bag. A line
	 * at a third of its stock or more is not bought ({@code prep}: below {@value #PREP_TOP_UP_PCT} % - before a raid / siege / festival).
	 */
	static Plan plan(AiBrain.Snapshot s, Rates r, long cash, long bank, boolean prep)
	{
		final List<Line> lines = lines(s, r);
		if (lines.isEmpty())
		{
			return Plan.NONE;
		}
		double costPerHour = 0;
		for (Line l : lines)
		{
			costPerHour += l.perHour() * l.price();
		}
		final double h = hours(costPerHour, r.income());
		final Map<Integer, Integer> want = new LinkedHashMap<>();
		for (Line l : lines)
		{
			final boolean low = prep ? ((l.have() * 100L) < ((long) l.target() * PREP_TOP_UP_PCT)) : (l.have() < l.topUpBelow());
			if (low && (l.target() > l.have()))
			{
				want.put(l.itemId(), l.target() - l.have());
			}
		}
		final Map<Integer, Integer> buy = new LinkedHashMap<>();
		long cashLeft = Math.max(0, cash);
		long bankLeft = Math.max(0, bank);
		long fromBank = 0;
		long cost = 0;
		// 1. The first hour of the groups the bank pays.
		for (Line l : lines)
		{
			final int w = want.getOrDefault(l.itemId(), 0);
			if ((w <= 0) || !l.group().bank)
			{
				continue;
			}
			final int hour = Math.min(w, Math.max(0, (int) Math.ceil(l.perHour() * BANK_HOURS) - l.have()));
			int n = (int) Math.min(hour, (cashLeft + bankLeft) / l.price());
			if (n <= 0)
			{
				continue;
			}
			final long pay = (long) n * l.price();
			final long fromCash = Math.min(cashLeft, pay);
			cashLeft -= fromCash;
			bankLeft -= pay - fromCash;
			fromBank += pay - fromCash;
			cost += pay;
			buy.merge(l.itemId(), n, Integer::sum);
			want.put(l.itemId(), w - n);
		}
		// 2. The rest up to the stock from the share of the bag (the first hour counts against it).
		long share = Math.max(0, ((Math.max(0, cash) * AiLife.supplySharePercent()) / 100) - (Math.max(0, cash) - cashLeft));
		for (Line l : lines)
		{
			final int w = want.getOrDefault(l.itemId(), 0);
			if (w <= 0)
			{
				continue;
			}
			final int n = (int) Math.min(w, Math.min(share, cashLeft) / l.price());
			if (n <= 0)
			{
				continue;
			}
			final long pay = (long) n * l.price();
			share -= pay;
			cashLeft -= pay;
			cost += pay;
			buy.merge(l.itemId(), n, Integer::sum);
		}
		final StringBuilder why = new StringBuilder();
		final List<Line> out = new ArrayList<>();
		for (Line l : lines)
		{
			final int n = buy.getOrDefault(l.itemId(), 0);
			out.add(l.withBuy(n));
			if (n > 0)
			{
				why.append(why.length() == 0 ? "" : " ").append(name(l.itemId())).append(" x").append(n).append(" (").append(l.price()).append(" each, stock ").append(l.target()).append(')');
			}
		}
		if (why.length() > 0)
		{
			why.append(String.format(Locale.ROOT, " [supplies %.1f h, %d adena/h%s]", h, Math.round(costPerHour), r.income() < 0 ? "" : ", income " + Math.round(r.income()) + "/h"));
		}
		return new Plan(buy, cost, fromBank, h, costPerHour, why.toString(), out);
	}

	/**
	 * A consumable that needs a trip of its own: the line below its trip threshold that runs out first, in a group that may start a
	 * trip, and the bag (with the bank for the groups it pays) can buy at least {@value #TRIP_MIN_MINUTES} minutes of it; null - none.
	 */
	static Line needed(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		Line worst = null;
		for (Line l : lines(s, r))
		{
			if (!l.group().trip || (l.have() >= l.tripBelow()))
			{
				continue;
			}
			final long minimum = (long) Math.ceil((l.perHour() * TRIP_MIN_MINUTES) / 60.0) * l.price();
			if ((Math.max(0, cash) + (l.group().bank ? Math.max(0, bank) : 0)) < minimum)
			{
				continue; // No money for it - the trip would buy nothing.
			}
			if ((worst == null) || (l.minutesLeft() < worst.minutesLeft()))
			{
				worst = l;
			}
		}
		return worst;
	}

	/** The reason of a trip of its own in words (AiBrain.tripNeed), or null. */
	static String need(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		final Line l = needed(s, r, cash, bank);
		return l == null ? null : words(l);
	}

	/** "Cursed Bone осталось 120 (~25 мин)". */
	static String words(Line l)
	{
		return name(l.itemId()) + " осталось " + l.have() + " (~" + l.minutesLeft() + " мин)";
	}

	/** Less than {@value #URGENT_MINUTES} minutes of a line that may start a trip (and money for it) - the hourly limit does not hold. */
	static boolean urgent(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		final Line l = needed(s, r, cash, bank);
		return (l != null) && (l.have() < l.urgentBelow());
	}

	/** Core 05.12: the stock the bot keeps of one item for itself (AiShots sells only above it) - before the meter, the base hours. */
	static int reserve(int itemId, double perHour)
	{
		return nice(perHour * AiLife.supplyHoursBase());
	}

	// ---------------------------------------------------------------- the decision point

	/** The option chosen: the director's when it answers with a valid one, else the code's; logged as SUPPLY DECISION. */
	static int decide(AiBot bot, Decision d)
	{
		int pick = d.byCode();
		final ToIntFunction<Decision> f = director;
		if (f != null)
		{
			try
			{
				final int x = f.applyAsInt(d);
				if ((x >= 0) && (x < d.options().size()))
				{
					pick = x;
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "AiSupply: the director failed on " + d.topic() + " of " + d.bot() + ": " + e.getMessage());
			}
		}
		if ((bot != null) && AiDebugLog.on(bot.getName()))
		{
			final List<String> opts = new ArrayList<>();
			for (int i = 0; i < d.options().size(); i++)
			{
				opts.add((i == pick ? "*" : "") + (i + 1) + ") " + d.options().get(i));
			}
			AiDebugLog.log(bot.getName(), "SUPPLY", "SUPPLY DECISION " + d.topic() + ": " + String.join(" ", opts) + (pick == d.byCode() ? " (code)" : " (director)") + " - " + d.facts());
		}
		return pick;
	}

	// ---------------------------------------------------------------- the meter

	/**
	 * Use per hour of every consumable of one bot and its income per hour, measured in the field: the bag is marked at the end of a
	 * trip; a check after {@value #WINDOW_HOURS} h of fighting or more (Core 06.12, user quiz 06.12: {@link #tick} counts only the
	 * fights and the pauses between them up to {@value #FIGHT_GAP_MS} ms) counts what each tracked item lost (a rise - loot, a gift - only
	 * moves the mark; none at the mark - it could not be used, the window says nothing; run out - the use was at least that) and the
	 * adena it gained, folds them in ({@value #ALPHA} new, the rest old) and marks again. Kept in memory: a restart starts from the defaults.
	 */
	static final class Meter
	{
		private final Map<Integer, Double> _rate = new HashMap<>();
		private final Map<Integer, Integer> _mark = new HashMap<>();
		private long _markAt;
		private long _markAdena = -1;
		private double _income = -1;
		/** Core 06.12: the time of fighting since the mark, the pause going on now, the last tick, a fight seen since the mark. */
		private long _fightMs;
		private long _pauseMs;
		private long _tickAt;
		private boolean _fought;

		/**
		 * Every bot tick (AiBot, 3 s): a tick in a fight counts; the ticks without one are held as a pause and count only when the next
		 * fight comes within {@value #FIGHT_GAP_MS} ms (from one monster to the next - hunting; longer - a quest, the town, AFK, stuck).
		 */
		synchronized void tick(long now, boolean fighting)
		{
			final long dt = _tickAt <= 0 ? 0 : Math.max(0, Math.min(now - _tickAt, TICK_GAP_MS));
			_tickAt = now;
			if (fighting)
			{
				if (_fought && (_pauseMs <= FIGHT_GAP_MS))
				{
					_fightMs += _pauseMs;
				}
				_pauseMs = 0;
				_fightMs += dt;
				_fought = true;
			}
			else if (_fought)
			{
				_pauseMs += dt;
			}
		}

		/** Hours of fighting since the mark. */
		synchronized double fightHours()
		{
			return _fightMs / 3_600_000.0;
		}

		/** Not marked yet, or a window of fighting is full - time for {@link #observe}. */
		synchronized boolean due()
		{
			return (_markAt <= 0) || (fightHours() >= WINDOW_HOURS);
		}

		synchronized Rates rates()
		{
			return new Rates(Map.copyOf(_rate), _income);
		}

		/** The bag after a trip (purchases done) - the start of a window. */
		synchronized void mark(long now, Map<Integer, Integer> bag, Set<Integer> items, long adena)
		{
			_mark.clear();
			for (int id : items)
			{
				_mark.put(id, bag.getOrDefault(id, 0));
			}
			_markAt = now;
			_markAdena = adena;
			_fightMs = 0;
			_pauseMs = 0;
			_fought = false;
		}

		/** A check: the window is measured once it holds {@value #WINDOW_HOURS} h of fighting. @return a window was measured */
		synchronized boolean observe(long now, Map<Integer, Integer> bag, Set<Integer> items, long adena)
		{
			if (_markAt <= 0)
			{
				mark(now, bag, items, adena);
				return false;
			}
			final double h = fightHours();
			if (h < WINDOW_HOURS)
			{
				return false;
			}
			for (int id : items)
			{
				final Integer was = _mark.get(id);
				if ((was == null) || (was <= 0))
				{
					continue; // Tracked since this window only (a new grade), or none at the mark: it could not be used - says nothing (Core 06.12).
				}
				final int left = bag.getOrDefault(id, 0);
				final int used = was - left;
				if (used < 0)
				{
					continue; // More than at the mark: loot or a gift - this window says nothing of the use.
				}
				if (left <= 0)
				{
					final Double old = _rate.get(id); // Core 06.12: run out within the window - the use was at least this much.
					_rate.put(id, old == null ? used / h : Math.max(old, used / h));
					continue;
				}
				fold(_rate, id, used / h);
			}
			if (_markAdena >= 0)
			{
				final double earned = Math.max(0, adena - _markAdena) / h;
				_income = _income < 0 ? earned : ((_income * (1 - ALPHA)) + (earned * ALPHA));
			}
			mark(now, bag, items, adena);
			return true;
		}

		private static void fold(Map<Integer, Double> map, int id, double value)
		{
			final Double old = map.get(id);
			map.put(id, old == null ? value : ((old * (1 - ALPHA)) + (value * ALPHA)));
		}

		/** The measured use per hour of an item, or -1. */
		synchronized double rateOf(int itemId)
		{
			final Double r = _rate.get(itemId);
			return r == null ? -1 : r;
		}

		/** For the debug lines and the GM panel. */
		synchronized String describe()
		{
			final StringBuilder sb = new StringBuilder("income ").append(_income < 0 ? "?" : Math.round(_income) + "/h").append(String.format(Locale.ROOT, ", fighting %.2f h", fightHours()));
			for (Map.Entry<Integer, Double> e : _rate.entrySet())
			{
				sb.append(", ").append(name(e.getKey())).append(' ').append(Math.round(e.getValue())).append("/h");
			}
			return sb.toString();
		}
	}

	/** The item ids the meter of a bot follows: its catalogue. */
	static Set<Integer> tracked(AiBrain.Snapshot s)
	{
		return new HashSet<>(catalogue(s).keySet());
	}
}
