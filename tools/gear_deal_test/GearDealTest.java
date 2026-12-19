package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * G1b harness (owner 14.12: the D and C grade craft too; buy or craft by the prices; the GM shop on / off; the D sets of the merchants).
 * <ol>
 * <li>The rule on numbers: AiGearDeal.decide - every way, the GM shop open / closed, affordable or not, "no price" (-1) is not 0, ties.</li>
 * <li>On the real kb\*.json (copies in data\aibots\kb of the run folder): a fighter of Lv 25 in No grade and a mage of Lv 45 in D - with the
 * GM shop open the shop where it is not dearer than the craft, with it closed a merchant with a spawn for the D pieces it sells and a
 * craft for the rest and for every C piece; AiCraft.candidates gives D / C goals only where the deal is a craft; one way a slot in
 * AiBrain.planTrip; the B+ rules unchanged.</li>
 * <li>By the text of the sources: no MIN_GRADE, GRADE_B in holdsB / AiClanLife / AiBazaarBot, AiCraftGrade and AiGearDeal import no core,
 * the GM shop literal and gmShop() not in the new files, the purchase only through AiSocial.buyFromNpc; spoiled copies are caught.</li>
 * </ol>
 */
public class GearDealTest
{
	static int ok;
	static int bad;
	static final int D = 1;
	static final int C = 2;
	static final int B = 3;

	static void check(boolean cond, String what)
	{
		if (cond)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	// ---------------------------------------------------------------- 1. the rule on numbers

	static AiGearDeal.Deal d(long gm, long merchant, long market, long craft, long money)
	{
		return AiGearDeal.decide(new AiGearDeal.Prices(gm, merchant, market, craft), money);
	}

	static boolean is(AiGearDeal.Deal deal, AiGearDeal.Way way, long price)
	{
		return (deal.way() == way) && (deal.price() == price);
	}

	static void numbers()
	{
		System.out.println("N the rule on numbers (AiGearDeal.decide)");
		check(is(d(100, 90, 80, 200, 1000), AiGearDeal.Way.BUY_MARKET, 80), "all ways open: the cheapest (the Market 80)");
		check(is(d(100, 90, -1, 200, 1000), AiGearDeal.Way.BUY_MERCHANT, 90), "a merchant cheaper than the GM shop: the merchant");
		check(is(d(100, 100, 100, 200, 1000), AiGearDeal.Way.BUY_GM, 100), "a tie: the GM shop first");
		check(is(d(-1, 100, 100, 200, 1000), AiGearDeal.Way.BUY_MERCHANT, 100), "a tie without the GM shop: the merchant before the Market");
		check(is(d(-1, 100, -1, 200, 1000), AiGearDeal.Way.BUY_MERCHANT, 100), "the GM shop closed: the merchant");
		check(is(d(-1, -1, -1, 50, 1000), AiGearDeal.Way.CRAFT, 50), "nobody sells it: the craft");
		check(is(d(300, -1, -1, 200, 1000), AiGearDeal.Way.CRAFT, 200), "the GM shop dearer than the craft: the craft");
		check(is(d(200, -1, -1, 200, 1000), AiGearDeal.Way.BUY_GM, 200), "the GM shop as dear as the craft: the GM shop");
		check(is(d(100, -1, -1, 200, 50), AiGearDeal.Way.CRAFT, 200), "the money does not reach the purchase: the craft");
		check(is(d(100, -1, -1, 200, 100), AiGearDeal.Way.BUY_GM, 100), "the money exactly the price: the purchase");
		check(is(d(100, -1, -1, -1, 50), AiGearDeal.Way.BUY_GM, 100), "not affordable and no craft: the purchase all the same (saving for it)");
		check(is(d(-1, -1, -1, -1, 1000), AiGearDeal.Way.NONE, AiGearDeal.NO_PRICE), "no way at all: NONE, price -1");
		check(is(d(0, -1, -1, 100, 0), AiGearDeal.Way.BUY_GM, 0), "0 is a price: a free GM shop line is bought with 0 adena");
		check(is(d(-1, 0, -1, 100, 0), AiGearDeal.Way.BUY_MERCHANT, 0), "0 is a price: a free merchant line");
		check(is(d(100, -1, -1, 0, 1000), AiGearDeal.Way.CRAFT, 0), "a craft of 0 (all held, no fee) beats a purchase of 100");
		check(is(d(-1, -1, -1, 0, 0), AiGearDeal.Way.CRAFT, 0), "a craft of 0 is a way (not \"no price\")");
		check(d(-1, -1, -1, -1, 0) != null && !d(-1, -1, -1, -1, 0).buys(), "NONE buys nothing");
		check(d(100, -1, -1, -1, 1000).inTown() && d(-1, 100, -1, -1, 1000).inTown() && !d(-1, -1, 100, -1, 1000).inTown(), "in town: the GM shop and a merchant, not the Market");
		check(d(-1, -1, 100, -1, 1000).buys() && !d(-1, -1, -1, 100, 1000).buys(), "buys: the Market yes, the craft no");
		check(is(d(-1, -1, 70, 60, 1000), AiGearDeal.Way.CRAFT, 60), "the Market dearer than the craft: the craft");
		check(AiGearDeal.means(new AiBrain.Snapshot(30, null, 1000, Map.of(), Map.of(57, 500), new long[AiBrain.SLOTS.length], 0, false, 0, 0, 0, false, 0, 300, 0, 0)) == 1200, "means: bag 1000 + bank 500 - road 300 = 1200");
		check(AiGearDeal.means(new AiBrain.Snapshot(30, null, 100, Map.of(), Map.of(), new long[AiBrain.SLOTS.length], 0, false, 0, 0, 0, false, 0, 300, 0, 0)) == 0, "means never below 0");
		// One way a piece: the deal is one value - never a purchase and a craft at once.
		int both = 0;
		for (long gm : new long[] { -1, 0, 100, 300 })
		{
			for (long craft : new long[] { -1, 0, 200 })
			{
				for (long money : new long[] { 0, 150, 1000 })
				{
					final AiGearDeal.Deal x = d(gm, -1, -1, craft, money);
					both += (x.buys() && (x.way() == AiGearDeal.Way.CRAFT)) ? 1 : 0;
				}
			}
		}
		check(both == 0, "one way a piece over 36 combinations");
	}

	// ---------------------------------------------------------------- 2. the real KB

	static AiBrain.Profile fighter()
	{
		return new AiBrain.Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false, "WARRIOR");
	}

	static AiBrain.Profile mage()
	{
		return new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, "NUKER");
	}

	static long[] wear(AiBrain.Profile p, int level, List<Integer> ids)
	{
		final long[] worn = new long[AiBrain.SLOTS.length];
		for (int id : ids)
		{
			final AiData.Gear g = AiData.getGear(id);
			if (g == null)
			{
				continue;
			}
			for (int i = 0; i < AiBrain.SLOTS.length; i++)
			{
				if (AiBrain.SLOTS[i].equals(g.slot()) && (worn[i] == 0))
				{
					worn[i] = Math.max(1, AiBrain.score(g, p, level));
					if (g.slot().equals("chest") && g.full())
					{
						worn[2] = worn[i];
					}
					break;
				}
			}
		}
		return worn;
	}

	/** The set 1 armor, the first weapon and the jewels of a role's plan of a grade (none - an empty list). */
	static List<Integer> kit(String role, int grade, boolean jewels)
	{
		final AiData.GearPlan plan = AiData.gearPlan(role, grade);
		final List<Integer> out = new ArrayList<>();
		if (plan == null)
		{
			return out;
		}
		out.addAll(plan.set1());
		if (!plan.weapons().isEmpty())
		{
			out.add(plan.weapons().get(0));
		}
		if (jewels)
		{
			out.addAll(plan.jewels());
		}
		return out;
	}

	static AiBrain.Snapshot snap(AiBrain.Profile p, int level, List<Integer> worn, int adena)
	{
		return new AiBrain.Snapshot(level, p, adena, new HashMap<>(), new HashMap<>(), wear(p, level, worn), 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	/** The same, and the armor places the plan's set 1 leaves empty (a mage's head / feet) worn at {@code grade} - a bot "in D" is in D all over. */
	static AiBrain.Snapshot snapIn(AiBrain.Profile p, int level, List<Integer> worn, int adena, int grade)
	{
		final long[] w = wear(p, level, worn);
		for (int i = 1; i <= 5; i++) // chest, legs, head, gloves, feet
		{
			if (w[i] == 0)
			{
				w[i] = (grade * 1_000_000_000L) + 1;
			}
		}
		return new AiBrain.Snapshot(level, p, adena, new HashMap<>(), new HashMap<>(), w, 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	/** The plan's pieces of a grade: the weapons, both sets, the shields, the jewels. */
	static List<Integer> planPieces(AiBrain.Profile p, int grade)
	{
		final AiData.GearPlan plan = p.plan(grade);
		final Set<Integer> out = new LinkedHashSet<>();
		if (plan != null)
		{
			out.addAll(plan.weapons());
			out.addAll(plan.set1());
			out.addAll(plan.set2());
			out.addAll(plan.shields());
			out.addAll(plan.jewels());
		}
		return new ArrayList<>(out);
	}

	static void setShop(boolean open) throws Exception
	{
		final Field f = AiLife.class.getDeclaredField("_gmShop");
		f.setAccessible(true);
		f.setBoolean(null, open);
	}

	static String name(int id)
	{
		final AiData.Gear g = AiData.getGear(id);
		return (g != null ? g.name() : "?") + " " + id;
	}

	static long min(long a, long b)
	{
		return a < 0 ? b : b < 0 ? a : Math.min(a, b);
	}

	/** The open-shop rule on one piece, by its own prices: the GM shop when it is the cheapest purchase, affordable and not dearer than the craft. */
	static Map<AiGearDeal.Way, Integer> openShop(String who, AiBrain.Profile p, AiBrain.Snapshot s, int grade)
	{
		final Map<AiGearDeal.Way, Integer> count = new LinkedHashMap<>();
		boolean rule = true;
		final StringBuilder wrong = new StringBuilder();
		for (int id : planPieces(p, grade))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (AiBrain.score(g, p, s.level()) <= 0))
			{
				continue;
			}
			final AiGearDeal.Prices pr = AiGearDeal.prices(g, s, null);
			final AiGearDeal.Deal deal = AiGearDeal.deal(g, s, null);
			count.merge(deal.way(), 1, Integer::sum);
			final long other = min(pr.merchant(), pr.market());
			final boolean gmBest = (pr.gm() >= 0) && ((other < 0) || (pr.gm() <= other));
			final boolean expectGm = gmBest && (pr.gm() <= AiGearDeal.means(s)) && ((pr.craft() < 0) || (pr.gm() <= pr.craft()));
			final boolean expectCraft = (pr.craft() >= 0) && gmBest && (pr.gm() > pr.craft());
			System.out.println("     " + who + " " + name(id) + ": gm " + pr.gm() + ", merchant " + pr.merchant() + ", market " + pr.market() + ", craft " + pr.craft() + " -> " + deal.way());
			if ((expectGm && (deal.way() != AiGearDeal.Way.BUY_GM)) || (expectCraft && (deal.way() != AiGearDeal.Way.CRAFT)))
			{
				rule = false;
				wrong.append(' ').append(name(id));
			}
		}
		check(rule, who + ", the GM shop open: BUY_GM where the shop is the cheapest and not dearer than the craft, CRAFT where the craft is cheaper" + wrong);
		return count;
	}

	/** The closed-shop rule on one piece: never the GM shop; D - a merchant with a spawn where he is not dearer than the craft; C - the craft. */
	static Map<AiGearDeal.Way, Integer> closedShop(String who, AiBrain.Profile p, AiBrain.Snapshot s, int grade)
	{
		final Map<AiGearDeal.Way, Integer> count = new LinkedHashMap<>();
		boolean rule = true;
		final StringBuilder wrong = new StringBuilder();
		for (int id : planPieces(p, grade))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (AiBrain.score(g, p, s.level()) <= 0))
			{
				continue;
			}
			final AiGearDeal.Prices pr = AiGearDeal.prices(g, s, null);
			final AiGearDeal.Deal deal = AiGearDeal.deal(g, s, null);
			count.merge(deal.way(), 1, Integer::sum);
			System.out.println("     " + who + " " + name(id) + ": gm " + pr.gm() + ", merchant " + pr.merchant() + ", craft " + pr.craft() + " -> " + deal.way());
			boolean fine = (pr.gm() < 0) && (deal.way() != AiGearDeal.Way.BUY_GM);
			if ((pr.merchant() >= 0) && (pr.merchant() <= AiGearDeal.means(s)) && ((pr.craft() < 0) || (pr.merchant() <= pr.craft())))
			{
				fine &= deal.way() == AiGearDeal.Way.BUY_MERCHANT;
			}
			else if ((pr.merchant() < 0) && (pr.craft() >= 0))
			{
				fine &= deal.way() == AiGearDeal.Way.CRAFT;
			}
			if (deal.way() == AiGearDeal.Way.BUY_MERCHANT)
			{
				boolean spawned = false;
				for (int npc : AiKb.sellersOf(id))
				{
					spawned |= (AiKb.spawnTotal(npc) > 0) && (AiKb.shopPrice(npc, id) >= 0) && (npc != AiGmShop.NPC_ID);
				}
				fine &= spawned;
			}
			if (!fine)
			{
				rule = false;
				wrong.append(' ').append(name(id));
			}
		}
		check(rule, who + ", the GM shop closed: no BUY_GM; a merchant with a spawn where he sells it not dearer than the craft; else the craft" + wrong);
		return count;
	}

	/** Every goal of AiCraft.candidates below B is a piece whose deal is a craft; returns the goals' slots. */
	static Set<String> goals(String who, AiBrain.Snapshot s, int expectGrade)
	{
		final List<AiCraft.Target> all = AiCraft.candidates(s, null);
		final Set<String> slots = new LinkedHashSet<>();
		boolean craftOnly = true;
		boolean grade = true;
		for (AiCraft.Target t : all)
		{
			final AiData.Gear g = AiData.getGear(t.item());
			slots.add(t.slot());
			System.out.println("     goal " + t.slot() + ": " + name(t.item()) + " (" + AiCraft.gradeName(g.grade()) + ", recipe " + t.recipe().id() + ")");
			craftOnly &= AiGearDeal.deal(g, s, null).way() == AiGearDeal.Way.CRAFT;
			grade &= (g.grade() == expectGrade) || AiBrain.isJewel(g.slot());
		}
		check(all.stream().allMatch(t -> AiData.getGear(t.item()).grade() < B), who + ": every goal is below B (D / C)");
		check(craftOnly, who + ": every goal is a piece AiGearDeal crafts (" + all.size() + " goals)");
		check(grade, who + ": the armor / weapon goals are " + AiCraft.gradeName(expectGrade));
		return slots;
	}

	/** One way a slot: the trip buys nothing in a slot with a craft goal below B, and buys only pieces whose deal is in town. */
	static void oneWay(String who, AiBrain.Snapshot s, boolean closed)
	{
		final AiBrain.TripPlan plan = AiBrain.planTrip(s);
		final Set<String> crafted = AiGearDeal.craftSlots(s);
		boolean apart = true;
		boolean inTown = true;
		boolean noGm = true;
		for (int id : plan.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			apart &= !crafted.contains(g.slot());
			inTown &= AiGearDeal.deal(g, s, null).inTown();
			noGm &= !closed || (AiGearDeal.gmPrice(g) < 0);
		}
		System.out.println("     " + who + ": trip gear " + plan.gmGear().stream().map(GearDealTest::name).toList() + ", craft slots " + crafted + " (" + plan.reason() + ")");
		check(apart, who + ": no trip purchase in a slot with a craft goal below B");
		check(inTown, who + ": every trip purchase has a deal in town (the GM shop / a merchant)");
		if (closed)
		{
			check(noGm, who + ": the GM shop closed - no trip purchase the GM shop alone sells");
		}
	}

	static void realKb() throws Exception
	{
		AiData.loadKb();
		AiKb.load();
		AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
		final AiBrain.Profile f = fighter();
		final AiBrain.Profile m = mage();
		check(f.plan(D) != null && m.plan(C) != null, "the KB has the D plan of WARRIOR and the C plan of NUKER");
		final AiBrain.Snapshot f25 = snap(f, 25, kit("WARRIOR", 0, true), 5_000_000);
		final AiBrain.Snapshot m45 = snapIn(m, 45, kit("NUKER", D, true), 20_000_000, D);

		System.out.println("K1 the grade of the goal: D from Lv 20, C from 40, B from 52 as before");
		check(AiCraft.armorTarget(f25, null) == D && AiCraft.weaponTarget(f25, null) == D, "Lv 25 in No grade: armor D, weapon D");
		check(AiCraft.armorTarget(m45, null) == C && AiCraft.weaponTarget(m45, null) == C, "Lv 45 in D: armor C, weapon C (" + AiCraft.armorTarget(m45, null) + " / " + AiCraft.weaponTarget(m45, null) + ", worn " + java.util.Arrays.toString(m45.worn()) + ", kit " + kit("NUKER", D, true) + ")");
		check(AiCraft.armorTarget(snap(f, 15, List.of(), 0), null) == 0 && AiCraft.craftGrade(snap(f, 15, List.of(), 0)) == 0, "Lv 15: no goal (0)");
		final AiBrain.Snapshot m56 = snapIn(m, 56, kit("NUKER", D, false), 0, D);
		check(AiCraft.armorTarget(m56, null) == B && AiCraft.craftGrade(m56) == B, "Lv 56 in D: armor B, craft grade B (the floor of 52+ stays B)");
		check(AiCraft.jewelTarget(snap(m, 45, List.of(), 0), null, -1) == D, "Lv 45, no money: jewels D (the floor of the D / C levels)");
		final AiBrain.Snapshot m78 = snapIn(m, 78, kit("NUKER", 4, false), 0, 4);
		check(AiCraft.jewelTarget(m78, null, -1) == B, "Lv 78, no money: jewels B (as before) (" + AiCraft.jewelTarget(m78, null, -1) + ", S " + AiCraft.jewelSetCost(m78, 5) + ", A " + AiCraft.jewelSetCost(m78, 4) + ")");
		check(AiCraft.gradeWords(B, 4).equals("B, weapon A"), "the facade: AiCraft.gradeWords");

		System.out.println("K2 the GM shop open (the KB gmPrice)");
		setShop(true);
		final Map<AiGearDeal.Way, Integer> fOpen = openShop("fighter 25", f, f25, D);
		final Map<AiGearDeal.Way, Integer> mOpen = openShop("mage 45", m, m45, C);
		System.out.println("     fighter 25 D: " + fOpen + ", mage 45 C: " + mOpen);
		check(fOpen.getOrDefault(AiGearDeal.Way.BUY_GM, 0) > 0, "fighter 25: some D piece is bought in the GM shop");
		check(mOpen.getOrDefault(AiGearDeal.Way.BUY_GM, 0) > 0, "mage 45: some C piece is bought in the GM shop");
		goals("fighter 25 (shop open)", f25, D);
		goals("mage 45 (shop open)", m45, C);
		oneWay("fighter 25 (shop open)", f25, false);
		oneWay("mage 45 (shop open)", m45, false);
		final AiBrain.Snapshot poor = snap(f, 25, kit("WARRIOR", 0, true), 0);
		int poorBuy = 0;
		for (int id : planPieces(f, D))
		{
			final AiData.Gear g = AiData.getGear(id);
			final AiGearDeal.Prices pr = g == null ? null : AiGearDeal.prices(g, poor, null);
			if ((pr != null) && (pr.craft() >= 0) && (min(pr.gm(), min(pr.merchant(), pr.market())) > 0))
			{
				poorBuy += AiGearDeal.deal(g, poor, null).buys() ? 1 : 0;
			}
		}
		check(poorBuy == 0, "fighter 25 with 0 adena: every piece with a recipe and a price above 0 is a craft");

		System.out.println("K3 the GM shop closed");
		setShop(false);
		final Map<AiGearDeal.Way, Integer> fClosed = closedShop("fighter 25", f, f25, D);
		final Map<AiGearDeal.Way, Integer> mClosed = closedShop("mage 45", m, m45, C);
		System.out.println("     fighter 25 D: " + fClosed + ", mage 45 C: " + mClosed);
		check(fClosed.getOrDefault(AiGearDeal.Way.BUY_MERCHANT, 0) > 0, "fighter 25: some D piece is bought at a merchant");
		check(fClosed.getOrDefault(AiGearDeal.Way.CRAFT, 0) > 0, "fighter 25: some D piece is crafted");
		int cMerchant = 0;
		int cCraft = 0;
		int cRecipe = 0;
		for (int id : planPieces(m, C))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (g.grade() != C) || (AiBrain.score(g, m, 45) <= 0))
			{
				continue;
			}
			cMerchant += AiGearDeal.merchantPrice(id) >= 0 ? 1 : 0;
			cRecipe += g.recipes().isEmpty() ? 0 : 1;
			cCraft += AiGearDeal.deal(g, m45, null).way() == AiGearDeal.Way.CRAFT ? 1 : 0;
		}
		System.out.println("     mage 45 C pieces: with a recipe " + cRecipe + ", crafted " + cCraft + ", sold by a merchant " + cMerchant);
		check((cMerchant > 0) || (cCraft == cRecipe), "mage 45: no merchant sells a C piece of the plan - every one with a recipe is crafted");
		check(cCraft > 0, "mage 45: some C piece is crafted");
		final Set<String> fSlots = goals("fighter 25 (shop closed)", f25, D);
		final Set<String> mSlots = goals("mage 45 (shop closed)", m45, C);
		check(!fSlots.isEmpty(), "fighter 25 (shop closed): AiCraft.candidates gives D goals");
		check(!mSlots.isEmpty(), "mage 45 (shop closed): AiCraft.candidates gives C goals");
		oneWay("fighter 25 (shop closed)", f25, true);
		oneWay("mage 45 (shop closed)", m45, true);
		// The merchants without a spawn are no way.
		int unspawned = 0;
		boolean unspawnedNone = true;
		for (AiData.Gear g : AiData.getAllGear())
		{
			final Set<Integer> sellers = AiKb.sellersOf(g.id());
			sellers.remove(AiGmShop.NPC_ID);
			boolean listed = false;
			boolean anySpawned = false;
			for (int npc : sellers)
			{
				if (AiKb.shopPrice(npc, g.id()) >= 0)
				{
					listed = true;
					anySpawned |= AiKb.spawnTotal(npc) > 0;
				}
			}
			if (listed && !anySpawned)
			{
				unspawned++;
				unspawnedNone &= AiGearDeal.merchantPrice(g.id()) == AiGearDeal.NO_PRICE;
			}
		}
		System.out.println("     gear listed only by merchants without a spawn: " + unspawned);
		check(unspawnedNone, "a piece listed only by merchants without a spawn has no merchant price (" + unspawned + " pieces)");
		setShop(true);
	}

	// ---------------------------------------------------------------- 3. the text of the sources

	static Map<String, String> sources(Path root) throws Exception
	{
		final Map<String, String> out = new LinkedHashMap<>();
		try (Stream<Path> files = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".java")).sorted().toList())
			{
				out.put(f.getFileName().toString(), Files.readString(f, StandardCharsets.UTF_8).replace("\r\n", "\n"));
			}
		}
		return out;
	}

	static String body(String text, String signature)
	{
		final int at = text == null ? -1 : text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; (open >= 0) && (i < text.length()); i++)
		{
			final char c = text.charAt(i);
			if (c == '{')
			{
				depth++;
			}
			else if ((c == '}') && (--depth == 0))
			{
				return text.substring(open, i + 1);
			}
		}
		return "";
	}

	static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1))
		{
			n++;
		}
		return n;
	}

	/** Rule -> "" (kept) or what is wrong. */
	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final Set<String> minIn = new java.util.TreeSet<>();
		for (Map.Entry<String, String> e : src.entrySet())
		{
			if (e.getValue().contains("MIN_GRADE"))
			{
				minIn.add(e.getKey());
			}
		}
		r.put("no MIN_GRADE in src\\aibots", minIn.isEmpty() ? "" : "in " + minIn);
		final String craft = src.getOrDefault("AiCraft.java", "");
		r.put("AiCraft: CRAFT_FROM = 1 and GRADE_B = 3", craft.contains("static final int CRAFT_FROM = 1;") && craft.contains("static final int GRADE_B = 3;") ? "" : "not so");
		final String grade = src.getOrDefault("AiCraftGrade.java", "");
		final String holds = body(grade, "static boolean holdsB(AiBrain.Snapshot s)");
		r.put("GRADE_B in holdsB (worn B, the B plan)", holds.contains("== AiCraft.GRADE_B)") && holds.contains("p.plan(AiCraft.GRADE_B)") ? "" : "not so");
		r.put("GRADE_B in AiClanLife (gifts and loans below B)", src.getOrDefault("AiClanLife.java", "").contains("(g.grade() >= AiCraft.GRADE_B)") ? "" : "not so");
		r.put("GRADE_B in AiBazaarBot (the clan's first offer from B)", body(src.getOrDefault("AiBazaarBot.java", ""), "private boolean clanFirst(").contains("(g.grade() < AiCraft.GRADE_B)") ? "" : "not so");
		r.put("the skip over B by GRADE_B (armorTarget, gradeReason)", body(grade, "static int armorTarget(").contains("(a < AiCraft.GRADE_B) && (levelGrade >= GRADE_A)") && body(grade, "static String gradeReason(").contains("(a < AiCraft.GRADE_B) && (levelGrade >= GRADE_A)") ? "" : "not so");
		r.put("the goal starts at CRAFT_FROM (craftGrade, armorTarget, weaponTarget, candidatesAt, jewelTarget)", body(grade, "static int craftGrade(").contains("levelGrade < AiCraft.CRAFT_FROM") && body(grade, "static int armorTarget(").contains("levelGrade < AiCraft.CRAFT_FROM") && body(grade, "static int weaponTarget(").contains("levelGrade < AiCraft.CRAFT_FROM") && body(craft, "private static List<Target> candidatesAt(").contains("armor < CRAFT_FROM") && body(craft, "static int jewelTarget(").contains("levelGrade < CRAFT_FROM") ? "" : "not so");
		final String cheap = body(src.getOrDefault("AiBrain.java", ""), "public static boolean cheapGood(int itemId)");
		r.put("AiBrain.cheapGood: a D / C part / recipe is not cheap (CRAFT_FROM)", cheap.contains("g.grade() >= AiCraft.CRAFT_FROM") ? "" : "not so");
		for (String file : List.of("AiCraftGrade.java", "AiGearDeal.java"))
		{
			final String text = src.getOrDefault(file, "");
			final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)\\S+").matcher(text);
			r.put(file + " imports no core (JDK only)", text.isEmpty() ? "no file" : imp.find() ? "imports " + imp.group() : "");
			r.put(file + " names no core class", Pattern.compile("\\b(World|ThreadPool|Npc|Player|Spawn|NpcData|ItemData|Creature)\\b").matcher(text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "")).find() ? "a core class is named" : "");
		}
		for (String file : List.of("AiCraftGrade.java", "AiGearDeal.java", "AiTripGear.java"))
		{
			final String text = src.getOrDefault(file, "");
			r.put(file + ": no GM shop literal, no gmShop() call", Pattern.compile("(?<![0-9])50100(?![0-9])|\\.gmShop\\(\\)").matcher(text).find() ? "found" : "");
		}
		final String gear = src.getOrDefault("AiTripGear.java", "");
		r.put("AiTripGear buys only through AiSocial.buyFromNpc (ADR-0076: the crystals of the Luxury Shop - also AiTraders.buy and the Market)", (count(gear, "AiSocial.buyFromNpc(") == 3) && (count(gear, "AiTraders.buy(") == 1) && (count(gear, "AiSupplyShare.buyOnMarket(") == 1) && !Pattern.compile("addItem\\(|reduceAdena\\(|transferItem\\(|destroyItem|giveItem|giveAdena").matcher(gear).find() ? "" : "another way to move items / adena");
		final String brain = src.getOrDefault("AiBrain.java", "");
		r.put("AiBrain.planTrip takes the gear of AiGearDeal.pickBuys", body(brain, "public static TripPlan planTrip(Snapshot s, int saveShare, AiSupply.Rates rates, boolean weaponUnsold)").contains("AiGearDeal.pickBuys(gearOf, counts, planned, gearFund, weaponFund, (long) budget + saveAdena + bank, why)") ? "" : "not so"); // A2 (14.12 evening): + the weapon fund
		r.put("AiCraft.candidatesAt filters every list through AiGearDeal.craftPieces", count(body(craft, "private static List<Target> candidatesAt("), "AiGearDeal.craftPieces(") == 4 ? "" : "not 4 calls");
		final String trip = src.getOrDefault("AiTrip.java", "");
		r.put("AiTrip: GM_SHOP and GEAR_SHOP by AiTripGear; the plan unpaused twice", trip.contains("_gear.step(me, _tripStep == TripStep.GM_SHOP, _trip.townGear())") && trip.contains("case GEAR_SHOP -> _gear.left(_trip.townGear());") && (count(trip, "_gear.unpaused(AiBrain.planTrip(") == 2) ? "" : "not so");
		boolean facade = true;
		for (String sig : List.of("static int craftGrade(AiBrain.Snapshot s)", "static int armorTarget(AiBrain.Snapshot s, String bot)", "static int weaponTarget(AiBrain.Snapshot s, String bot)", "static boolean holdsB(AiBrain.Snapshot s)", "static boolean throughB(String bot)", "static int setGrade(AiBrain.Snapshot s)", "static int chosenSet(AiData.GearPlan plan, AiBrain.Snapshot s, int grade)", "static AiData.Gear sealedOf(int id)"))
		{
			facade &= body(craft, sig).contains("return AiCraftGrade.");
		}
		r.put("AiCraft keeps the thin delegates of the phase", facade ? "" : "a delegate is missing");
		return r;
	}

	static void spoil(Map<String, String> src, String file, String from, String to, String rule)
	{
		final String text = src.getOrDefault(file, "");
		if (!text.contains(from))
		{
			check(false, "spoil " + file + ": the text to spoil is in the file (" + from + ")");
			return;
		}
		final Map<String, String> copy = new HashMap<>(src);
		copy.put(file, text.replace(from, to));
		final String caught = textRules(copy).entrySet().stream().filter(e -> e.getKey().startsWith(rule) && !e.getValue().isEmpty()).map(Map.Entry::getKey).findFirst().orElse(null);
		check(caught != null, "spoil " + file + " (" + to.trim() + ") is caught by: " + rule);
	}

	static void text(Path root) throws Exception
	{
		System.out.println("T the text of the sources");
		final Map<String, String> src = sources(root);
		check(src.size() > 100, "the sources read (" + src.size() + " files)");
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
		System.out.println("S spoiled copies");
		spoil(src, "AiClanLife.java", "(g.grade() >= AiCraft.GRADE_B)", "(g.grade() >= AiCraft.MIN_GRADE)", "no MIN_GRADE");
		spoil(src, "AiCraftGrade.java", "== AiCraft.GRADE_B)", "== AiCraft.CRAFT_FROM)", "GRADE_B in holdsB");
		spoil(src, "AiBazaarBot.java", "(g.grade() < AiCraft.GRADE_B)", "(g.grade() < AiCraft.CRAFT_FROM)", "GRADE_B in AiBazaarBot");
		spoil(src, "AiGearDeal.java", "import java.util.ArrayList;", "import java.util.ArrayList;\nimport org.l2jmobius.gameserver.entity.World;", "AiGearDeal.java imports no core");
		spoil(src, "AiCraftGrade.java", "final AiBrain.Profile p = s.profile();", "final AiBrain.Profile p = s.profile(); // World.getPlayer\n\t\tfinal Object w = Player.class;", "AiCraftGrade.java names no core class");
		spoil(src, "AiTripGear.java", "if (AiSocial.buyFromNpc(me, itemId, 1, price, target))", "if (me.addItem(null, itemId, 1, target, false) != null)", "AiTripGear buys only through AiSocial.buyFromNpc");
		spoil(src, "AiGearDeal.java", "(npcId == AiGmShop.NPC_ID)", "(npcId == 50100)", "AiGearDeal.java: no GM shop literal");
		spoil(src, "AiBrain.java", "g.grade() >= AiCraft.CRAFT_FROM", "g.grade() >= AiCraft.GRADE_B", "AiBrain.cheapGood");
		spoil(src, "AiCraft.java", "addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, plan.shields()));", "addSlot(out, s, p, slot, worn, plan.shields());", "AiCraft.candidatesAt filters");
	}

	public static void main(String[] args) throws Exception
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			numbers();
			realKb();
			text(root);
			System.out.println(bad == 0 ? "GEAR DEAL TEST ALL OK (" + ok + ")" : "GEAR DEAL TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("GEAR DEAL TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
