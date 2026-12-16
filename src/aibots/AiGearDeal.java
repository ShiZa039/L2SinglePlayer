/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1b (owner 14.12: "depending on the GM shop on or off they craft the gear or buy it in the GM shop; some D / C sets are sold by the
 * NPCs; when the GM shop has no such gear or it is dear - spoil, drop the recipe and the parts and craft it"; "dear" = "the prices compared
 * (+ the resources, recipes and parts on the Market)"): buy or craft a piece of the bot's plan below B - and where to buy it.
 * Logic (CLAUDE.md 2.3): no Mobius core API - the KB (AiData, AiKb), the GM shop switch (AiGmShop), the Market's lots (AiBazaar.lotsFor,
 * read only), the chain prices (AiCraftChain). The purchase itself is AiTripGear (AiSocial.buyFromNpc) and AiBazaarBot.buyGear (the Market).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToLongFunction;

/**
 * Buy or craft (G1b): for a piece of grade NG - C the price of every open way - the GM shop, a merchant with a spawn in the world, a lot of
 * the Market, a craft (the missing leaves of its chain at their value, the Resource Crafter fees, the bot's craft fee; held items cost 0) -
 * and one way for it ({@link #decide}); one way a slot: a slot with a craft goal below B buys nothing ({@link #pickBuys}), a slot whose
 * first piece of the plan is bought gets no craft goal ({@link #craftPieces}). B and up stay as before G1b: the craft goals of AiCraft.
 */
final class AiGearDeal
{
	/** The way a piece comes to the bot. */
	enum Way
	{
		/** The GM shop (open, it sells the piece). */
		BUY_GM,
		/** A merchant of a town (kb buylists, an NPC with a spawn in the world). */
		BUY_MERCHANT,
		/** A lot of the Market (AiBazaarBot.buyGear takes it). */
		BUY_MARKET,
		/** A craft goal (AiCraft: the parts, the recipe, the crafters of Giran). */
		CRAFT,
		/** No way now. */
		NONE
	}

	/** "No price": the way is closed (0 is a price - a free line). */
	static final long NO_PRICE = -1;

	/**
	 * The prices of one piece by way, {@link #NO_PRICE} - not this way.
	 * @param gm the GM shop (the live price of its multisells, else the KB gmPrice)
	 * @param merchant the cheapest merchant with a spawn in the world
	 * @param market the cheapest adena lot of the Market the bot may take
	 * @param craft the missing leaves at their value + the Resource Crafter fees + the bot's craft fee (a piece of the plan with a recipe)
	 */
	record Prices(long gm, long merchant, long market, long craft)
	{
	}

	/** The way chosen and its price ({@link #NO_PRICE} with {@link Way#NONE}). */
	record Deal(Way way, long price)
	{
		static final Deal NONE = new Deal(Way.NONE, NO_PRICE);

		/** Bought in a town on a trip (AiTripGear): the GM shop or a merchant. */
		boolean inTown()
		{
			return (way == Way.BUY_GM) || (way == Way.BUY_MERCHANT);
		}

		/** Bought at all (the GM shop, a merchant, the Market). */
		boolean buys()
		{
			return inTown() || (way == Way.BUY_MARKET);
		}
	}

	/** The gear a trip buys (item ids, the slot order) and what it costs. */
	record Buys(List<Integer> ids, int cost)
	{
	}

	/** The live GM shop price of an item (-1 - not sold for adena / closed); a harness puts its own instead of the core's multisells. */
	static volatile IntToLongFunction gmLive = AiMultisell::gmPrice;

	private AiGearDeal()
	{
	}

	// ---------------------------------------------------------------- the rule

	/**
	 * G1b, the rule (pure): the purchase - the cheapest open way (a tie: the GM shop, then a merchant, then the Market) - when the money pays
	 * for it and it is not dearer than the craft; else the craft when there is one; else the purchase all the same (the bot saves for it);
	 * nothing - {@link Deal#NONE}.
	 * @param money adena the bot may spend on gear (bag + bank - the road)
	 */
	static Deal decide(Prices p, long money)
	{
		Way buy = Way.NONE;
		long best = NO_PRICE;
		if (p.gm() >= 0)
		{
			buy = Way.BUY_GM;
			best = p.gm();
		}
		if ((p.merchant() >= 0) && ((best < 0) || (p.merchant() < best)))
		{
			buy = Way.BUY_MERCHANT;
			best = p.merchant();
		}
		if ((p.market() >= 0) && ((best < 0) || (p.market() < best)))
		{
			buy = Way.BUY_MARKET;
			best = p.market();
		}
		if ((best >= 0) && (best <= money) && ((p.craft() < 0) || (best <= p.craft())))
		{
			return new Deal(buy, best);
		}
		if (p.craft() >= 0)
		{
			return new Deal(Way.CRAFT, p.craft());
		}
		return best >= 0 ? new Deal(buy, best) : Deal.NONE;
	}

	/** Adena the bot may spend on gear: the bag + the bank - the road reserve (not below 0). */
	static long means(AiBrain.Snapshot s)
	{
		return Math.max(0, ((long) s.adena() + s.bank()) - s.travelReserve());
	}

	/** The deal of a piece for the bot ({@code bot} - its name for the Market, {@code null} - none); B and up: {@link Deal#NONE} (not this rule). */
	static Deal deal(AiData.Gear g, AiBrain.Snapshot s, String bot)
	{
		if ((g == null) || (g.grade() >= AiCraft.GRADE_B))
		{
			return Deal.NONE;
		}
		return decide(prices(g, s, bot), means(s));
	}

	/** The prices of every way of a piece for the bot. */
	static Prices prices(AiData.Gear g, AiBrain.Snapshot s, String bot)
	{
		return new Prices(gmPrice(g), merchantPrice(g.id()), marketPrice(g, bot), craftPrice(g, s));
	}

	// ---------------------------------------------------------------- the ways

	/** The GM shop's price of the piece: closed / not sold - {@link #NO_PRICE}; the live price of its multisells, else the KB gmPrice. */
	static long gmPrice(AiData.Gear g)
	{
		if (!AiGmShop.sellsGear(g))
		{
			return NO_PRICE;
		}
		final long live = gmLive.applyAsLong(g.id());
		return live >= 0 ? live : g.gmPrice();
	}

	/**
	 * The cheapest merchant's price of the item (kb buylists, AiBrain.botPrice) among the merchants with a spawn in the world
	 * (AiKb.spawnTotal; a merchant spawned only by a script is not counted); the GM shop is not a merchant. {@link #NO_PRICE} - none.
	 */
	static long merchantPrice(int itemId)
	{
		long best = NO_PRICE;
		for (int npcId : AiKb.sellersOf(itemId))
		{
			if ((npcId == AiGmShop.NPC_ID) || (AiKb.spawnTotal(npcId) <= 0))
			{
				continue;
			}
			final int price = AiKb.shopPrice(npcId, itemId);
			if (price < 0)
			{
				continue;
			}
			final long pay = AiBrain.botPrice(itemId, price);
			if ((best < 0) || (pay < best))
			{
				best = pay;
			}
		}
		return best;
	}

	/**
	 * The cheapest adena lot of the Market for the piece that AiBazaarBot.buyGear would take: a SELL lot of another owner the bot sees, no
	 * barter, one line (or per unit), at most the buyer's limit of a piece below B (the GM shop cap of its reference price, AiBazaar.gmCapped).
	 * {@link #NO_PRICE} - none.
	 */
	static long marketPrice(AiData.Gear g, String bot)
	{
		long best = NO_PRICE;
		for (AiBazaar.Lot lot : AiBazaar.lotsFor(bot))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || ((bot != null) && lot.owner.equalsIgnoreCase(bot)) || !lot.visibleTo(bot) || !lot.items.isEmpty() || (!lot.perUnit && (lot.lines.size() != 1)))
			{
				continue;
			}
			for (AiBazaar.Line l : lot.lines)
			{
				final long price = lot.perUnit ? l.unitAdena : lot.adena;
				if ((l.itemId != g.id()) || !l.unitItems.isEmpty() || (price <= 0) || (price > AiBazaar.gmCapped(g.id(), 0, g.gmPrice(), 1.0)))
				{
					continue;
				}
				if ((best < 0) || (price < best))
				{
					best = price;
				}
			}
		}
		return best;
	}

	/**
	 * The craft of a piece of the bot's plan from D to C with a recipe: the cheapest recipe - the leaves of its chain still missing at their
	 * value (AiCraftChain.expand on a copy of the bag + the warehouse: a held item costs 0; the recipe item, when the recipe takes it, is such
	 * a leaf), the Resource Crafter fees, the bot's fee. {@link #NO_PRICE} - no craft (below D, B and up, out of the plan, no recipe).
	 */
	static long craftPrice(AiData.Gear g, AiBrain.Snapshot s)
	{
		if ((g.grade() < AiCraft.CRAFT_FROM) || (g.grade() >= AiCraft.GRADE_B) || g.recipes().isEmpty() || !inPlan(s.profile(), g))
		{
			return NO_PRICE;
		}
		long best = NO_PRICE;
		for (int rid : g.recipes())
		{
			final AiData.Recipe r = AiData.getRecipe(rid);
			if (r == null)
			{
				continue;
			}
			final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, 1), AiCraftChain.holdings(s), -1);
			final long cost = bom.value() + bom.fees() + AiSocial.botCraftFee(r.fee());
			if ((best < 0) || (cost < best))
			{
				best = cost;
			}
		}
		return best;
	}

	/** The piece is in the bot's plan of its grade (kb\class_gear.json or the bot's choice: the weapons, the sets, the shields, the jewels). */
	static boolean inPlan(AiBrain.Profile p, AiData.Gear g)
	{
		final AiData.GearPlan plan = (p == null) || (g == null) ? null : p.plan(g.grade());
		if (plan == null)
		{
			return false;
		}
		final int id = g.id();
		return plan.weapons().contains(id) || plan.set1().contains(id) || plan.set2().contains(id) || plan.shields().contains(id) || plan.jewels().contains(id);
	}

	// ---------------------------------------------------------------- one way a slot

	/**
	 * G1b: of the plan's pieces for one slot (the plan order) those the bot crafts now. The way of the slot is the deal of its first piece
	 * the bot would wear over {@code worn}, does not hold and has a way for: a craft - the pieces whose deal is a craft; a purchase - none
	 * (the slot is bought). Pieces of B and up - all of them (the craft goals of AiCraft as before).
	 */
	static List<Integer> craftPieces(AiBrain.Snapshot s, String bot, long worn, List<Integer> ids)
	{
		final List<Integer> out = new ArrayList<>();
		Way slot = null;
		for (int id : ids)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && (g.grade() >= AiCraft.GRADE_B))
			{
				return ids;
			}
			if ((g == null) || (s.have(id) > 0) || (AiBrain.score(g, s.profile(), s.level()) <= worn))
			{
				continue;
			}
			final Deal d = deal(g, s, bot);
			if (d.way() == Way.NONE)
			{
				continue;
			}
			if (slot == null)
			{
				slot = d.way();
			}
			if (slot != Way.CRAFT)
			{
				return List.of();
			}
			if (d.way() == Way.CRAFT)
			{
				out.add(id);
			}
		}
		return out;
	}

	/**
	 * G1b: the gear.json slots where the bot crafts a piece below B now (AiCraft.candidates) - no purchase there. A3: the craft goal of an
	 * enchant spare (an item of {@code s.spares()}) does not close its slot - the spare is the same piece the bot wears.
	 */
	static Set<String> craftSlots(AiBrain.Snapshot s)
	{
		final Set<String> out = new HashSet<>();
		for (AiCraft.Target t : AiCraft.candidates(s, null))
		{
			final AiData.Gear g = AiData.getGear(t.item());
			if ((g != null) && (g.grade() < AiCraft.GRADE_B) && !s.spares().contains(t.item()))
			{
				out.add(t.slot());
			}
		}
		return out;
	}

	/**
	 * A2 (owner quiz 14.12 evening, "both causes"): the weapon of the level's grade (AiBrain.gradeForLevel) is bought before the saving for the
	 * profession when the bot earns the profession by the class quests (AiQuest.prefersQuest - Snapshot.profByQuest) and its worn weapon is
	 * below that grade; the armor waits for the saving as before.
	 */
	static boolean weaponFirst(AiBrain.Snapshot s)
	{
		return s.profByQuest() && (s.professionFund() > 0) && (s.weaponGrade() < AiBrain.gradeForLevel(s.level()));
	}

	// ---------------------------------------------------------------- the trip's purchases (moved from AiBrain.planTrip)

	/**
	 * The gear of a trip (AiBrain.planTrip, step 2): for every paperdoll slot the best piece over the planned one whose deal is a purchase in
	 * town (the GM shop or a merchant: {@link #deal}), within the slot's share of the gear fund; a mage's set part may take the rest of the
	 * fund, a weapon out of reach is saved for (R4-fix2b, Core 06.11, 07.11, 08.11 - the rules as they were with the GM shop alone). A slot
	 * with a craft goal below B ({@link #craftSlots}) and a piece the Market sells cheapest buy nothing here.
	 * @param counts the bag + the warehouse
	 * @param planned the worn scores with the crafts of the trip and the set parts of the bag - changed: the bought pieces are put in
	 * @param gearFund adena for the gear
	 * @param weaponFund A2: adena for a weapon of the level's grade - above {@code gearFund} when {@link #weaponFirst} (the saving for the
	 *            profession does not stop it); the armor after it gets {@code gearFund} less the weapon, as before
	 */
	static Buys pickBuys(AiBrain.Snapshot s, Map<Integer, Integer> counts, long[] planned, int gearFund, int weaponFund, StringBuilder why)
	{
		final AiBrain.Profile p = s.profile();
		final Set<String> crafted = craftSlots(s);
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final boolean firstWeapon = weaponFund > gearFund;
		final Set<String> boughtSlots = new HashSet<>();
		final Map<String, List<AiData.Gear>> bySlot = new HashMap<>();
		final Map<Integer, Deal> deals = new HashMap<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			if ((g.grade() >= AiCraft.GRADE_B) || crafted.contains(g.slot()) || (AiBrain.score(g, p, s.level()) <= 0) || (counts.getOrDefault(g.id(), 0) != 0) || !AiBrain.slotOpen(p, g))
			{
				continue;
			}
			final Deal d = deal(g, s, null);
			if (d.inTown() && (d.price() <= Integer.MAX_VALUE))
			{
				deals.put(g.id(), d);
				bySlot.computeIfAbsent(g.slot(), k -> new ArrayList<>()).add(g);
			}
		}
		final List<Integer> gm = new ArrayList<>();
		int gearCost = 0;
		// Core 06.11 (user: "for a mage the weapon always comes before armor"): the weapon may take the whole fund; a mage whose next
		// weapon is not affordable yet saves for it - no armor for slots already covered, only cheap things (< 1/20 of the weapon).
		int savingFor = 0;
		// Core 08.11 (08.11: at 55-66 every bot wore D armor and a Shadow C weapon from the class-change coupons, while it saved
		// 300 000+ "for" a lasting C weapon of ~2 000 000; 458 of 679 deaths at 45+ came from monsters 5+ levels below): while Shadow
		// weapons of the grade the GM shop could sell cover the weapon slot for hours, the armor comes first - no saving for a
		// weapon, and a lasting weapon may take a third of the fund at most.
		final int shopGrade = Math.min(AiBrain.gradeForLevel(s.level()), 2);
		final int shadowHours = AiBrain.shadowHours(s.bag(), shopGrade);
		final boolean shadowCovered = shadowHours >= AiBrain.SHADOW_COVER_HOURS;
		if (shadowCovered)
		{
			why.append(" (weapon: Shadow ~").append(shadowHours).append(" h - armor first)");
		}
		if (firstWeapon)
		{
			why.append(" (the profession by the class quests - a ").append(AiData.GRADES.get(levelGrade)).append(" weapon before the saving for it)");
		}
		for (int slotIndex = 0; slotIndex < AiBrain.SLOTS.length; slotIndex++)
		{
			final String slot = AiBrain.SLOTS[slotIndex];
			final List<AiData.Gear> candidates = bySlot.getOrDefault(slot, new ArrayList<>());
			candidates.sort((x, y) -> Long.compare(AiBrain.score(y, p, s.level()), AiBrain.score(x, p, s.level())));
			final int share = slot.equals("weapon") ? (shadowCovered ? 3 : 1) : (slot.equals("chest") || slot.equals("legs")) ? 4 : 10;
			final int slotBudget = Math.max(0, Math.min(gearFund - gearCost, gearFund / share));
			// A2: a weapon of the level's grade on the weapon fund (the saving for the profession earned by quests does not stop it).
			final boolean weaponSlot = slot.equals("weapon") && firstWeapon;
			final int levelBudget = weaponSlot ? Math.max(0, Math.min(weaponFund - gearCost, weaponFund / share)) : slotBudget;
			AiData.Gear wanted = null;
			boolean bought = false;
			for (AiData.Gear g : candidates)
			{
				final long sc = AiBrain.score(g, p, s.level());
				if (sc <= planned[slotIndex])
				{
					break;
				}
				if ((g.full() && !slot.equals("chest")) || gm.contains(g.id()))
				{
					continue;
				}
				final int price = (int) deals.get(g.id()).price();
				// A mage's casting-speed set part may take the rest of the fund (06.11: Leather Helmet of the Devotion set was over the
				// 1/10 head share, a Wooden Helmet was bought instead).
				final boolean castPart = AiBrain.planSet(p, g) == 1; // Core 07.11: the class plan's set (was: a mage's casting-speed set).
				if (price > (castPart ? Math.max(0, gearFund - gearCost) : (g.grade() == levelGrade) ? levelBudget : slotBudget))
				{
					if (wanted == null)
					{
						wanted = g; // The best upgrade (sorted best first) that the money does not reach yet.
					}
					continue;
				}
				if ((savingFor > 0) && (planned[slotIndex] > 0) && (price > (savingFor / 20)))
				{
					continue; // Saving for the weapon: this slot is covered already.
				}
				if ((wanted != null) && (AiBrain.planSet(p, wanted) == 1) && (planned[slotIndex] > 0) && (deals.get(wanted.id()).price() <= (gearFund * 3L)))
				{
					if (!why.toString().contains("saving for " + wanted.name()))
					{
						why.append(" (saving for ").append(wanted.name()).append(')');
					}
					break; // Saving for the set part: the slot is covered, no lesser piece in between.
				}
				bought = true;
				boughtSlots.add(slot);
				gm.add(g.id());
				gearCost += price;
				planned[slotIndex] = sc;
				if (g.full())
				{
					planned[2] = sc;
				}
				why.append(" buy ").append(g.name()).append(deals.get(g.id()).way() == Way.BUY_MERCHANT ? " at a merchant" : "");
				break;
			}
			if (slot.equals("weapon") && !bought && (wanted != null) && (deals.get(wanted.id()).price() <= ((weaponSlot && (wanted.grade() == levelGrade) ? weaponFund : gearFund) * 4L)) && !shadowCovered)
			{
				savingFor = (int) deals.get(wanted.id()).price();
				why.append(" (saving for ").append(wanted.name()).append(' ').append(savingFor).append(')');
			}
		}
		// A3 (owner quiz 14.12 evening: "the spare is a goal"): a copy of a worn piece to enchant above +3 - after the gear, on the money left,
		// the way of any piece (a deal in town); a slot that changes on this trip or has a craft goal below B gets none.
		for (int id : s.spares())
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (counts.getOrDefault(id, 0) != 0) || gm.contains(id) || crafted.contains(g.slot()) || boughtSlots.contains(g.slot()))
			{
				continue;
			}
			final Deal d = deal(g, s, null);
			if (!d.inTown() || (d.price() > Math.max(0, gearFund - gearCost)))
			{
				continue;
			}
			gm.add(id);
			gearCost += (int) d.price();
			why.append(" buy ").append(g.name()).append(d.way() == Way.BUY_MERCHANT ? " at a merchant" : "").append(" (запасная для заточки)");
		}
		return new Buys(gm, gearCost);
	}
}
