/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0058: the town job of the manor, split out of AiManor by the module's line limit (CLAUDE.md 3.3).
 * Body file (CLAUDE.md 2.3): core calls allowed - manor, items, NPC dialogs.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.manor.CropProcure;
import org.l2jmobius.gameserver.mechanics.siege.manor.Seed;
import org.l2jmobius.gameserver.mechanics.siege.manor.SeedProduction;

/**
 * ADR-0058: the town job at the Manor Manager - the bot's own seeds out of the warehouse, the crops sold, the Harvester, the Market's
 * seeds before the castle's; a body file (core calls allowed); outside the family only AiManor.* is called.
 */
final class AiManorTown
{
	private static final Logger LOGGER = Logger.getLogger(AiManorTown.class.getName());

	/** Castle id -> its Manor Managers (kb npcs.json, "Manor Manager" by castle). */
	private static final Map<Integer, Set<Integer>> MANAGERS = Map.of(1, Set.of(35103), 2, Set.of(35145), 3, Set.of(35187), 4, Set.of(35229, 35230, 35231), 5, Set.of(35277), 6, Set.of(35319), 7, Set.of(35366), 8, Set.of(35512), 9, Set.of(35558, 35644, 35645));
	private static final long JOB_GAP_MS = 30 * 60_000L;
	private static final Map<String, Long> NEXT_JOB = new ConcurrentHashMap<>();
	/** Seed ids of the castles' production without an item template (logged once each, then skipped quietly). */
	private static final Set<Integer> NO_TEMPLATE_SEEDS = ConcurrentHashMap.newKeySet();

	private AiManorTown()
	{
	}

	// ---------------------------------------------------------------- the Manor Manager (a town job of AiSigns)

	/** The crops, the seeds and a Harvester at the Manor Manager of this town's castle, as a job; {@code null} if nothing to do. */
	static AiSigns.Job pick(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		if ((now < NEXT_JOB.getOrDefault(me.getName(), 0L)) || !me.isInsideZone(ZoneId.PEACE))
		{
			return null;
		}
		final Npc manager = AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> MANAGERS.values().stream().anyMatch(s -> s.contains(n.getId())));
		if (manager == null)
		{
			return null;
		}
		final int castle = castleOf(manager.getId());
		// ADR-0058 (owner quiz 13.12): the bag and the warehouse together - the crops and the seeds lying in the warehouse are work too.
		final Map<Integer, Integer> wh = AiSocial.warehouseCounts(me);
		final boolean crops = !cropsToSell(me, castle, wh).isEmpty();
		final List<Seed> seeds = seedsToBuy(me, castle, wh);
		final Map<Integer, Integer> take = toTake(me, castle, wh);
		final int bagHarvesters = AiManor.harvesters(me);
		final boolean harvester = AiManor.harvesterToBuy(!seeds.isEmpty() || AiManor.sows(me), bagHarvesters, wh.getOrDefault(AiManor.HARVESTER, 0));
		final boolean extra = AiManor.harvestersExtra(bagHarvesters, 0) > 0;
		if (!crops && seeds.isEmpty() && take.isEmpty() && !harvester && !extra)
		{
			return null;
		}
		NEXT_JOB.put(me.getName(), now + JOB_GAP_MS);
		final AiSigns.Job j = new AiSigns.Job("манор: урожай и семена");
		if (!take.isEmpty())
		{
			// ADR-0058: the own ones out of the warehouse first (crops this castle buys, needed seeds, the Harvesters), then the manager.
			j.stops.add(new AiSigns.Stop("Warehouse Keeper", Npc::isWarehouse, (p, npc) -> takeOut(p, npc, castle)));
		}
		final int managerId = manager.getId();
		j.stops.add(new AiSigns.Stop("Manor Manager", n -> n.getId() == managerId, (p, npc) -> managerVisit(bot, p, npc, castle)));
		if (AiManor.dbg(me))
		{
			AiManor.dbg(me, "JOB castle #" + castle + ": crops " + crops + ", seeds to buy " + seeds.size() + ", from the warehouse " + take + ", Harvester to buy " + harvester + ", extra Harvesters " + AiManor.harvestersExtra(bagHarvesters, 0));
		}
		return j;
	}

	private static int castleOf(int managerId)
	{
		for (Map.Entry<Integer, Set<Integer>> e : MANAGERS.entrySet())
		{
			if (e.getValue().contains(managerId))
			{
				return e.getKey();
			}
		}
		return 0;
	}

	/** The crops this castle buys now (its current procure with amount left) the bot has in the bag or in {@code wh} (Map.of() - the bag only). */
	private static List<CropProcure> cropsToSell(Player me, int castle, Map<Integer, Integer> wh)
	{
		final List<CropProcure> out = new ArrayList<>();
		final CastleManorManager manor = CastleManorManager.getInstance();
		if (!manor.isManorApproved() && !manor.isModifiablePeriod())
		{
			return out;
		}
		for (CropProcure cp : manor.getCropProcure(castle, false))
		{
			if ((cp.getAmount() > 0) && ((me.getInventory().getInventoryItemCount(cp.getId(), -1) > 0) || (wh.getOrDefault(cp.getId(), 0) > 0)))
			{
				out.add(cp);
			}
		}
		return out;
	}

	/**
	 * Seeds of this castle for the monsters the bot fought lately (in this castle's land), on sale now; ADR-0058 (owner quiz 13.12): only
	 * when the bag and the warehouse together hold fewer than {@value AiManor#SEEDS_KEEP} of them ({@link AiManor#seedsBuyCount}).
	 */
	private static List<Seed> seedsToBuy(Player me, int castle, Map<Integer, Integer> wh)
	{
		final List<Seed> out = new ArrayList<>();
		if (!AiManor.fightsKnown(me))
		{
			return out;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		for (Seed s : manor.getSeedsForCastle(castle))
		{
			if (ItemData.getInstance().getTemplate(s.getSeedId()) == null)
			{
				if (NO_TEMPLATE_SEEDS.add(s.getSeedId()))
				{
					LOGGER.warning("AiManor: seed " + s.getSeedId() + " of castle #" + castle + " has no item template, skipped.");
					if (AiManor.dbg(me))
					{
						AiManor.dbg(me, "seed " + s.getSeedId() + " of castle #" + castle + " has no item template, skipped");
					}
				}
				continue;
			}
			final SeedProduction sp = manor.getSeedProduct(castle, s.getSeedId(), false);
			if ((sp == null) || s.isAlternative() || (AiManor.seedsBuyCount(me.getInventory().getInventoryItemCount(s.getSeedId(), -1), wh.getOrDefault(s.getSeedId(), 0), AiManor.SEEDS_KEEP, AiManor.SEEDS_BUY, sp.getAmount()) <= 0))
			{
				continue;
			}
			if (AiManor.fitsFight(me, s))
			{
				out.add(s);
			}
		}
		return out;
	}

	/**
	 * What the warehouse gives back first (item id -> count): the crops this castle buys now (up to its amount), the needed seeds while the
	 * bag holds fewer than {@value AiManor#SEEDS_KEEP} (up to {@value AiManor#SEEDS_NORM} in the bag), every Harvester (one kept, the extra
	 * ones sold at the manager right after).
	 */
	private static Map<Integer, Integer> toTake(Player me, int castle, Map<Integer, Integer> wh)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		if (wh.isEmpty())
		{
			return out;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		if (manor.isManorApproved() || manor.isModifiablePeriod())
		{
			for (CropProcure cp : manor.getCropProcure(castle, false))
			{
				final int n = Math.min(wh.getOrDefault(cp.getId(), 0), cp.getAmount());
				if (n > 0)
				{
					out.put(cp.getId(), n);
				}
			}
		}
		final Set<Integer> seedIds = manor.getSeedIds();
		for (Map.Entry<Integer, Integer> e : wh.entrySet())
		{
			final int id = e.getKey();
			if (!seedIds.contains(id) || (ItemData.getInstance().getTemplate(id) == null) || !AiManor.fitsFight(me, id))
			{
				continue;
			}
			final int n = AiManor.seedsTakeCount(me.getInventory().getInventoryItemCount(id, -1), e.getValue(), AiManor.SEEDS_KEEP, AiManor.SEEDS_NORM);
			if (n > 0)
			{
				out.put(id, n);
			}
		}
		final int whHarvesters = wh.getOrDefault(AiManor.HARVESTER, 0);
		if (whHarvesters > 0)
		{
			out.put(AiManor.HARVESTER, whHarvesters);
		}
		return out;
	}

	/** At the warehouse keeper: the manor's own things out of the warehouse ({@link #toTake}). */
	private static String takeOut(Player me, Npc keeper, int castle)
	{
		final List<String> done = new ArrayList<>();
		final Map<Integer, Integer> take = toTake(me, castle, AiSocial.warehouseCounts(me));
		final Set<Integer> crops = AiManor.cropIds();
		for (Map.Entry<Integer, Integer> e : take.entrySet())
		{
			// The crops and the extra Harvesters go to the manager on this visit (a free slot is enough); the seeds stay in the bag.
			final boolean spendNow = crops.contains(e.getKey()) || (e.getKey() == AiManor.HARVESTER);
			final int n = AiSocial.withdraw(me, e.getKey(), e.getValue(), keeper, spendNow);
			if (n > 0)
			{
				done.add("взял со склада " + AiMultisell.name(e.getKey()) + " x" + n);
			}
		}
		if (AiManor.dbg(me))
		{
			AiManor.dbg(me, "WAREHOUSE to take " + take + ": " + (done.isEmpty() ? "nothing taken" : String.join("; ", done)));
		}
		return done.isEmpty() ? null : String.join("; ", done);
	}

	/**
	 * Seeds from the Market before the castle (the AiSupplyShare.buyOnMarket way): per-unit adena lots of other sellers at most
	 * {@code castleUnit} a piece, the cheapest first, within {@code budget}. @return how many bought
	 */
	private static int seedsFromMarket(AiBot bot, Player me, int seedId, int count, long castleUnit, long budget, List<String> done)
	{
		if ((bot == null) || (count <= 0) || (budget <= 0))
		{
			return 0;
		}
		final List<AiBazaar.Lot> lots = new ArrayList<>();
		for (AiBazaar.Lot lot : AiBazaar.lotsFor(bot.getName()))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || !lot.perUnit || (lot.ownerId == me.getObjectId()) || !lot.visibleTo(me.getName()))
			{
				continue;
			}
			for (AiBazaar.Line line : lot.lines)
			{
				if ((line.itemId == seedId) && line.unitItems.isEmpty() && AiManor.marketFirst(line.unitAdena, castleUnit))
				{
					lots.add(lot);
					break;
				}
			}
		}
		lots.sort((a, b) -> Long.compare(unitOf(a, seedId), unitOf(b, seedId)));
		int bought = 0;
		long money = budget;
		for (AiBazaar.Lot lot : lots)
		{
			if (bought >= count)
			{
				break;
			}
			final int[] avail = AiBazaar.available(lot);
			final int[] q = new int[lot.lines.size()];
			int n = 0;
			for (int i = 0; i < q.length; i++)
			{
				final AiBazaar.Line line = lot.lines.get(i);
				if ((line.itemId == seedId) && (line.unitAdena > 0) && line.unitItems.isEmpty() && (n == 0))
				{
					n = (int) Math.min(Math.min(count - bought, avail[i]), money / line.unitAdena);
					q[i] = Math.max(0, n);
				}
			}
			if (n <= 0)
			{
				continue;
			}
			final long unit = unitOf(lot, seedId);
			final AiBazaar.Result res = AiBazaar.take(me, lot.id, q);
			if (AiManor.dbg(me))
			{
				AiManor.dbg(me, "MARKET seeds " + AiMultisell.name(seedId) + " x" + n + " at " + unit + " (castle " + castleUnit + ") from " + lot.owner + ": " + (res.ok() ? "bought" : res.text()));
			}
			if (res.ok())
			{
				bought += n;
				money -= (long) n * unit;
				done.add("купил семена " + AiMultisell.name(seedId) + " x" + n + " на Рынке у " + lot.owner + " по " + unit + " (у замка " + castleUnit + ")");
			}
		}
		return bought;
	}

	private static long unitOf(AiBazaar.Lot lot, int itemId)
	{
		for (AiBazaar.Line line : lot.lines)
		{
			if (line.itemId == itemId)
			{
				return line.unitAdena;
			}
		}
		return Long.MAX_VALUE;
	}

	/**
	 * At the Manor Manager: the crops sold to the castle's procure for its reward (the same as RequestProcureCropList: the crops taken, the
	 * reward items given, the procure's amount down), the rest of the crops to the Market, the reward materials to a crafter of the clan
	 * next to the bot; then a Harvester (the manager's shop) and the seeds (RequestBuySeed: the adena to the castle's treasury).
	 */
	private static String managerVisit(AiBot bot, Player me, Npc npc, int castleId)
	{
		final List<String> done = new ArrayList<>();
		final CastleManorManager manor = CastleManorManager.getInstance();
		final Castle castle = CastleManager.getInstance().getCastleById(castleId);
		final Map<Integer, Integer> rewards = new HashMap<>();
		for (CropProcure cp : cropsToSell(me, castleId, Map.of()))
		{
			final Seed seed = manor.getSeedByCrop(cp.getId(), castleId);
			final ItemTemplate reward = seed == null ? null : ItemData.getInstance().getTemplate(seed.getReward(cp.getReward()));
			final int have = me.getInventory().getInventoryItemCount(cp.getId(), -1);
			final int n = Math.min(have, cp.getAmount());
			if ((reward == null) || (n <= 0) || (reward.getReferencePrice() <= 0))
			{
				continue;
			}
			final int count = (int) Math.max(1, ((long) cp.getPrice() * n) / reward.getReferencePrice());
			if (!AiBag.roomFor(me, reward.getId(), count, have == n ? 1 : 0, "manor reward for " + AiMultisell.name(cp.getId())))
			{
				continue; // Core 01.12c: no bag slot for the reward - the crop stays, sold at the next visit.
			}
			if (!cp.decreaseAmount(n) || !me.destroyItemByItemId(ItemProcessType.SELL, cp.getId(), n, npc, false))
			{
				continue;
			}
			me.addItem(ItemProcessType.REWARD, reward.getId(), count, npc, false);
			rewards.merge(reward.getId(), count, Integer::sum);
			done.add("сдал урожай " + AiMultisell.name(cp.getId()) + " x" + n + " замку за " + reward.getName() + " x" + count);
		}
		if (!rewards.isEmpty())
		{
			manor.updateCurrentProcure(castleId, manor.getCropProcure(castleId, false));
			final Player crafter = clanCrafter(me);
			if (crafter != null)
			{
				for (Map.Entry<Integer, Integer> e : rewards.entrySet())
				{
					if (AiSocial.giveItem(me, crafter, e.getKey(), e.getValue()) > 0)
					{
						done.add("отдал " + crafter.getName() + " (крафтер клана) " + AiMultisell.name(e.getKey()) + " x" + e.getValue());
					}
				}
			}
		}
		// The crops the castle does not buy: the Market at x1.3 of the reference price.
		listLeftCrops(bot, me, done);
		// ADR-0058 (owner quiz 13.12): the Harvesters above the one kept (the bag's lowest) - to the merchant, this manager's shop.
		final int harvestersBefore = AiManor.harvesters(me);
		if (AiManor.harvestersExtra(harvestersBefore, 0) > 0)
		{
			final int kept = AiManor.keptHarvester(me);
			for (Item it : new ArrayList<>(me.getInventory().getItems()))
			{
				if ((it.getId() == AiManor.HARVESTER) && (it.getObjectId() != kept))
				{
					AiSocial.sellToNpc(me, it, npc);
				}
			}
			final int sold = harvestersBefore - AiManor.harvesters(me);
			if (sold > 0)
			{
				done.add("продал лишние Harvester x" + sold);
			}
		}
		// A Harvester, then the seeds - ADR-0058: the bag and the warehouse counted; the Market's seeds before the castle's.
		final Map<Integer, Integer> wh = AiSocial.warehouseCounts(me);
		final List<Seed> seeds = seedsToBuy(me, castleId, wh);
		if (AiManor.harvesterToBuy(!seeds.isEmpty() || AiManor.sows(me), AiManor.harvesters(me), wh.getOrDefault(AiManor.HARVESTER, 0)))
		{
			final ItemTemplate h = ItemData.getInstance().getTemplate(AiManor.HARVESTER);
			if ((h != null) && AiSocial.buyFromNpc(me, AiManor.HARVESTER, 1, Math.max(1, h.getReferencePrice()), npc))
			{
				done.add("купил Harvester");
			}
		}
		for (Seed s : seeds)
		{
			final SeedProduction sp = manor.getSeedProduct(castleId, s.getSeedId(), false);
			if ((sp == null) || (castle == null))
			{
				continue;
			}
			final int want = AiManor.seedsBuyCount(me.getInventory().getInventoryItemCount(s.getSeedId(), -1), wh.getOrDefault(s.getSeedId(), 0), AiManor.SEEDS_KEEP, AiManor.SEEDS_BUY, sp.getAmount());
			if ((want <= 0) || !AiBag.roomFor(me, s.getSeedId(), want, 0, "manor seeds")) // Core 01.12c
			{
				continue;
			}
			final int fromMarket = seedsFromMarket(bot, me, s.getSeedId(), want, sp.getPrice(), me.getAdena() / 4, done);
			final int n = want - fromMarket;
			final long price = (long) sp.getPrice() * n;
			if ((n <= 0) || (price > (me.getAdena() / 4)))
			{
				continue;
			}
			if (!sp.decreaseAmount(n) || !me.reduceAdena(ItemProcessType.BUY, (int) price, npc, false))
			{
				continue;
			}
			castle.addToTreasuryNoTax(price);
			me.addItem(ItemProcessType.BUY, s.getSeedId(), n, npc, false);
			manor.updateCurrentProduction(castleId, manor.getSeedProduction(castleId, false));
			done.add("купил семена " + AiMultisell.name(s.getSeedId()) + " x" + n + " (" + price + " адены в казну замка)");
		}
		return done.isEmpty() ? null : String.join("; ", done);
	}

	/** A bot of the clan who crafts (a dwarf with Create Item) within 2000 of the bot. */
	private static Player clanCrafter(Player me)
	{
		if (me.getClan() == null)
		{
			return null;
		}
		final Player[] found = new Player[1];
		World.forEachVisibleObjectInRange(me, Player.class, 2000, p ->
		{
			if ((found[0] == null) && (p.getClanId() == me.getClanId()) && (p != me) && (p.getKnownSkill(172) != null) && AiBotManager.getInstance().isBot(p))
			{
				found[0] = p; // 172 Create Item: the craftsmen.
			}
		});
		return found[0];
	}

	/** The crops left in the bag (no castle buys them now) - one lot on the Market at x1.3 of the reference price, a piece. */
	private static void listLeftCrops(AiBot bot, Player me, List<String> done)
	{
		final Set<Integer> cropIds = CastleManorManager.getInstance().getCropIds();
		final List<AiBazaar.Line> lines = new ArrayList<>();
		final Set<Integer> listed = new HashSet<>();
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(me.getObjectId()))
		{
			for (AiBazaar.Line l : lot.lines)
			{
				listed.add(l.itemId);
			}
		}
		for (Item it : me.getInventory().getItems())
		{
			if (!cropIds.contains(it.getId()) || listed.contains(it.getId()) || (lines.size() >= AiBazaar.MAX_LINES))
			{
				continue;
			}
			final AiBazaar.Line l = new AiBazaar.Line(it.getId(), it.getCount(), 0, 0, 0);
			l.unitAdena = Math.max(1, Math.round(it.getTemplate().getReferencePrice() * 1.3));
			lines.add(l);
		}
		if (!lines.isEmpty() && AiBazaar.post(me, AiBazaar.Kind.SELL, true, lines, 0, List.of(), null).ok())
		{
			done.add("выставил урожай на Рынок (" + lines.size() + " вид(ов))");
		}
	}
}
