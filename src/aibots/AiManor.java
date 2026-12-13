/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz "manor"): the castles' manor lives - a castle of a bot lord gets its seeds and its crop purchase from the
 * lord (by character: a greedy one sells the seeds dearer and buys the crops cheaper), a castle without an owner gets the server's standard
 * manor (every seed at its limit and reference price, every crop bought) - the core skips such castles; every bot with seeds of the land it
 * hunts in sows its monsters (the seed on a fresh monster) and harvests them (the Harvester on the corpse); the crops are sold to the
 * castle's manor for its reward, what the manor does not take goes to the Market, the reward materials to a crafter of the bot's clan
 * standing next to it.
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

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.manor.CropProcure;
import org.l2jmobius.gameserver.mechanics.siege.manor.Seed;
import org.l2jmobius.gameserver.mechanics.siege.manor.SeedProduction;

/**
 * Castles every {@value #CASTLE_TICK_MS} ms ({@link #castleTick}); a bot's sowing in its reflexes ({@link #sowReflex}, the seed before
 * the first hit), the harvest at its kill ({@link #onKill}); the town job at the Manor Manager ({@link #pick}: crops sold, seeds and a
 * Harvester bought) through AiSigns' jobs. ADR-0058 (owner quiz 13.12, run 12.12: 221 Harvesters and ~20 000 seeds bought again - the bag
 * stored them as unknown, the manager counted only the bag): the needed seeds ({@link #seedNeeded}), one Harvester and the crops stay in the
 * bag ({@link #bagUse}); the bag and the warehouse are counted before buying, the own ones come out of the warehouse first (AiManorTown);
 * the spare seeds go to the Market ({@link #marketSeeds}, {@link #seedAsk}), the Market's seeds are bought before the castle's.
 */
final class AiManor
{
	private static final Logger LOGGER = Logger.getLogger(AiManor.class.getName());

	static final int HARVESTER = 5125;
	private static final long CASTLE_TICK_MS = 5 * 60_000L;
	/** Seeds of one kind bought at once (pieces). */
	static final int SEEDS_BUY = 20;
	/** Below this many seeds of a needed kind (pieces) the bot takes them out of the warehouse, then buys. */
	static final int SEEDS_KEEP = 5;
	/** ADR-0058 (owner quiz 13.12): the seeds of a needed kind the bot holds at most (bag + warehouse, pieces) - the rest is spare. */
	static final int SEEDS_NORM = SEEDS_KEEP + SEEDS_BUY;
	/** ADR-0058: a spare seed on the Market at this share of the seed item's reference price (percent). */
	static final int SEED_ASK_PERCENT = 70;
	/** The level gap of a seed and its monster (levels; Sow.java +-5). */
	private static final int SOW_LEVEL_GAP = 5;
	/** Monsters the bot fought lately: npc id -> the castle of the land it fought in (ADR-0058: the seeds it needs are for them). */
	private static final Map<String, Map<Integer, Integer>> FOUGHT = new ConcurrentHashMap<>();
	/** The crop ids of all the castles' seeds (filled once - the manor's seeds do not change while the server runs). */
	private static volatile Set<Integer> _cropIds = Set.of();
	private static final Map<String, Long> SOWN_AT = new ConcurrentHashMap<>();
	/** Castle id -> the day of the year its standard manor was filled (the castles without an owner). */
	private static final Map<Integer, Integer> FILLED = new ConcurrentHashMap<>();
	/** Castle id -> the day of the year a bot lord set the next period. */
	private static final Map<Integer, Integer> LORD_SET = new ConcurrentHashMap<>();

	private AiManor()
	{
	}

	static void init()
	{
		ThreadPool.scheduleAtFixedRate(AiManor::castleTick, 90_000, CASTLE_TICK_MS);
	}

	static boolean dbg(Player p)
	{
		return AiDebugLog.on(p.getName());
	}

	static void dbg(Player p, String text)
	{
		AiDebugLog.log(p.getName(), "MANOR", text);
	}

	// ---------------------------------------------------------------- the castles

	static void castleTick()
	{
		try
		{
			final CastleManorManager manor = CastleManorManager.getInstance();
			if (manor.isUnderMaintenance())
			{
				return;
			}
			final int today = java.time.LocalDate.now().getDayOfYear();
			for (Castle c : CastleManager.getInstance().getCastles())
			{
				final int id = c.getResidenceId();
				if (manor.getSeedsForCastle(id).isEmpty())
				{
					continue;
				}
				final Clan owner = c.getOwner();
				if (owner == null)
				{
					if (FILLED.getOrDefault(id, -1) != today)
					{
						standard(manor, id);
						FILLED.put(id, today);
					}
					continue;
				}
				final AiBot lord = AiBotManager.getInstance().getBot(owner.getLeaderName());
				if ((lord != null) && manor.isModifiablePeriod() && (LORD_SET.getOrDefault(id, -1) != today))
				{
					lordSets(manor, c, lord);
					LORD_SET.put(id, today);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("AiManor: castle tick failed: " + e);
		}
	}

	/**
	 * User 19.11 ("a castle of the NPC - the server's standard manor"): every seed of the castle at its limit and reference price, every
	 * crop bought at its limit and reference price (reward 1). The core's day change skips a castle without an owner, so the current lists
	 * are written here once a day (the manager's private maps - there is no setter for the current period).
	 */
	@SuppressWarnings("unchecked")
	private static void standard(CastleManorManager manor, int castleId)
	{
		final List<SeedProduction> seeds = new ArrayList<>();
		final List<CropProcure> crops = new ArrayList<>();
		for (Seed s : manor.getSeedsForCastle(castleId))
		{
			seeds.add(new SeedProduction(s.getSeedId(), s.getSeedLimit(), s.getSeedReferencePrice(), s.getSeedLimit()));
			crops.add(new CropProcure(s.getCropId(), s.getCropLimit(), 1, s.getCropLimit(), s.getCropReferencePrice()));
		}
		try
		{
			for (String field : new String[]
			{
				"_production",
				"_productionNext"
			})
			{
				final java.lang.reflect.Field f = CastleManorManager.class.getDeclaredField(field);
				f.setAccessible(true);
				((Map<Integer, List<SeedProduction>>) f.get(manor)).put(castleId, new ArrayList<>(seeds));
			}
			for (String field : new String[]
			{
				"_procure",
				"_procureNext"
			})
			{
				final java.lang.reflect.Field f = CastleManorManager.class.getDeclaredField(field);
				f.setAccessible(true);
				((Map<Integer, List<CropProcure>>) f.get(manor)).put(castleId, new ArrayList<>(crops));
			}
			LOGGER.info("AiManor: castle #" + castleId + " has no owner - the standard manor (" + seeds.size() + " seeds, " + crops.size() + " crops) for today.");
		}
		catch (Exception e)
		{
			LOGGER.warning("AiManor: cannot set the standard manor of castle #" + castleId + ": " + e);
		}
	}

	/**
	 * User 19.11 ("the bot lords set the seeds and the purchase themselves"): the next period by the lord's character - the seeds at
	 * (0.8 + 0.6 x greed) of the reference price, the crops bought at (1.2 - 0.5 x greed) of theirs, more of everything for a sociable
	 * lord; the whole cost within 70% of the treasury.
	 */
	private static void lordSets(CastleManorManager manor, Castle c, AiBot lord)
	{
		final AiPersona.Traits t = lord.getPersona().traits();
		final int id = c.getResidenceId();
		final double share = 0.4 + (0.5 * t.sociability());
		final List<SeedProduction> seeds = new ArrayList<>();
		final List<CropProcure> crops = new ArrayList<>();
		long cost = 0;
		for (Seed s : manor.getSeedsForCastle(id))
		{
			final int sPrice = clamp((int) Math.round(s.getSeedReferencePrice() * (0.8 + (0.6 * t.greed()))), s.getSeedMinPrice(), s.getSeedMaxPrice());
			final int sAmount = (int) (s.getSeedLimit() * share);
			final int cPrice = clamp((int) Math.round(s.getCropReferencePrice() * (1.2 - (0.5 * t.greed()))), s.getCropMinPrice(), s.getCropMaxPrice());
			final int cAmount = (int) (s.getCropLimit() * share * (1.1 - t.greed()));
			seeds.add(new SeedProduction(s.getSeedId(), sAmount, sPrice, sAmount));
			crops.add(new CropProcure(s.getCropId(), cAmount, t.honor() > 0.5 ? 1 : 2, cAmount, cPrice));
			cost += ((long) s.getSeedReferencePrice() * sAmount) + ((long) cPrice * cAmount);
		}
		final long budget = (long) (c.getTreasury() * 0.7);
		if ((cost > budget) && (cost > 0))
		{
			final double k = budget / (double) cost;
			final List<SeedProduction> s2 = new ArrayList<>();
			final List<CropProcure> c2 = new ArrayList<>();
			for (SeedProduction sp : seeds)
			{
				final int a = (int) (sp.getStartAmount() * k);
				s2.add(new SeedProduction(sp.getId(), a, sp.getPrice(), a));
			}
			for (CropProcure cp : crops)
			{
				final int a = (int) (cp.getStartAmount() * k);
				c2.add(new CropProcure(cp.getId(), a, cp.getReward(), a, cp.getPrice()));
			}
			seeds.clear();
			seeds.addAll(s2);
			crops.clear();
			crops.addAll(c2);
		}
		manor.setNextSeedProduction(seeds, id);
		manor.setNextCropProcure(crops, id);
		LOGGER.info("AiManor: lord " + lord.getName() + " of " + c.getName() + " set the manor of the next period: " + seeds.size() + " seeds, " + crops.size() + " crops, treasury " + c.getTreasury() + ".");
		lord.event("manor", "как владелец " + c.getName() + " назначил" + lord.getPersona().g("", "а") + " семена и закупку урожая на завтра (" + (t.greed() > 0.6 ? "подороже" : t.greed() < 0.35 ? "подешевле" : "по обычным ценам") + ")");
	}

	private static int clamp(int v, int min, int max)
	{
		return Math.max(min, max > 0 ? Math.min(max, v) : v);
	}

	// ---------------------------------------------------------------- sowing, harvesting (AiReflex / AiBot.onKill)

	/** The seed in the bag for this monster: a seed of the castle of the place whose level suits the monster (Sow.java +-5). */
	private static Item seedFor(Player me, Monster mob)
	{
		final int castle = MapRegionData.getInstance().getAreaCastle(me);
		if (castle <= 0)
		{
			return null;
		}
		for (Seed s : CastleManorManager.getInstance().getSeedsForCastle(castle))
		{
			if (!seedFits(s.getCastleId(), s.getLevel(), castle, mob.getLevel())) // ADR-0058 (owner quiz 13.12): the one rule of a needed seed.
			{
				continue;
			}
			final Item it = me.getInventory().getItemByItemId(s.getSeedId());
			if (it != null)
			{
				return it;
			}
		}
		return null;
	}

	/**
	 * User 19.11 ("all who have the seeds of their lands sow and harvest"): a fresh monster the bot attacks itself gets a seed first (the
	 * seed item - its Sowing skill, like a player). @return {@code true} if the bot sowed this tick
	 */
	static boolean sowReflex(AiBot bot, Player me)
	{
		if (!(me.getTarget() instanceof Monster mob) || mob.isAlikeDead() || mob.isRaid() || mob.isSeeded() || (mob.getCurrentHp() < (mob.getMaxHp() * 0.95)) || me.isCastingNow() || (me.getInventory().getItemByItemId(HARVESTER) == null))
		{
			return false;
		}
		final Player victim = AiBot.victimOf(mob) instanceof Player v ? v : null;
		if ((victim != null) && (victim != me))
		{
			return false; // Somebody else's fight.
		}
		final String key = me.getName() + "#" + mob.getObjectId();
		if (SOWN_AT.containsKey(key))
		{
			return false; // One try a monster.
		}
		final Item seed = seedFor(me, mob);
		if (seed == null)
		{
			return false;
		}
		SOWN_AT.put(key, System.currentTimeMillis());
		if (SOWN_AT.size() > 2000)
		{
			final long old = System.currentTimeMillis() - 600_000;
			SOWN_AT.values().removeIf(t -> t < old);
		}
		final boolean ok = use(me, seed);
		if (dbg(me))
		{
			dbg(me, "SOW " + seed.getName() + " on " + mob.getName() + " Lv" + mob.getLevel() + ": " + (ok ? "used" : "the game refused"));
		}
		return ok;
	}

	/** The bot's kill: the Harvester on a monster it sowed (a moment after, like the Sweeper); its id remembered for the seeds to buy. */
	static void onKill(AiBot bot, Player me, Attackable mob)
	{
		if ((me == null) || (mob == null))
		{
			return;
		}
		final Map<Integer, Integer> fought = FOUGHT.computeIfAbsent(me.getName(), k -> new ConcurrentHashMap<>());
		fought.put(mob.getId(), MapRegionData.getInstance().getAreaCastle(mob)); // ADR-0058: the land of the fight - its castle's seeds.
		if (fought.size() > 40)
		{
			fought.remove(fought.keySet().iterator().next());
		}
		if (!(mob instanceof Monster m) || !m.isSeeded() || (m.getSeederId() != me.getObjectId()))
		{
			return;
		}
		final Item harvester = me.getInventory().getItemByItemId(HARVESTER);
		if (harvester == null)
		{
			return;
		}
		ThreadPool.schedule(() ->
		{
			if (!me.isDead() && m.isDead() && m.isSeeded())
			{
				me.setTarget(m);
				final boolean ok = use(me, harvester);
				if (dbg(me))
				{
					dbg(me, "HARVEST " + m.getName() + ": " + (ok ? "Harvester used" : "the game refused"));
				}
			}
		}, 900);
	}

	private static boolean use(Player me, Item it)
	{
		if ((it == null) || (it.getEtcItem() == null) || !AiAct.canUseItems(me))
		{
			return false;
		}
		final IItemHandler h = ItemHandler.getInstance().getHandler(it.getEtcItem());
		return (h != null) && h.onItemUse(me, it, false);
	}

	// ---------------------------------------------------------------- the Manor Manager (a town job of AiSigns)

	/** The crops, the seeds and a Harvester at the Manor Manager of this town's castle, as a job; the town job lives in AiManorTown. */
	static AiSigns.Job pick(AiBot bot, Player me)
	{
		return AiManorTown.pick(bot, me);
	}

	// ---------------------------------------------------------------- ADR-0058 (owner quiz 13.12): the manor's tools, the warehouse, the Market

	/** A seed suits a fight: a seed of the castle of the land the monster was fought in, its level within {@value #SOW_LEVEL_GAP} of the monster's (Sow.java). */
	static boolean seedFits(int seedCastle, int seedLevel, int fightCastle, int mobLevel)
	{
		return (seedCastle > 0) && (seedCastle == fightCastle) && (Math.abs(seedLevel - mobLevel) <= SOW_LEVEL_GAP);
	}

	/**
	 * The bot needs a seed it holds: it suits one of the fights the bot remembers; a bot with no fight remembered (a restart of the server)
	 * throws nothing away - its seeds are kept, none of them spare. Taking out of the warehouse and buying need a fight ({@link #fitsFight}).
	 */
	static boolean seedNeeded(boolean fightsKnown, boolean fitsAFight)
	{
		return !fightsKnown || fitsAFight;
	}

	/** The spare seeds of a kind (bag + warehouse): all of a kind not needed, those above {@code norm} of a needed one. */
	static int seedSurplus(boolean needed, int inBag, int inWh, int norm)
	{
		final long have = (long) Math.max(0, inBag) + Math.max(0, inWh);
		return (int) Math.min(Integer.MAX_VALUE, needed ? Math.max(0, have - Math.max(0, norm)) : have);
	}

	/** Needed seeds taken out of the warehouse: when the bag holds fewer than {@code keep}, up to {@code norm} in the bag. */
	static int seedsTakeCount(int inBag, int inWh, int keep, int norm)
	{
		if ((inWh <= 0) || (inBag >= keep))
		{
			return 0;
		}
		return Math.min(inWh, Math.max(0, norm - Math.max(0, inBag)));
	}

	/**
	 * Needed seeds bought: only when the bag and the warehouse together hold fewer than {@code keep} - {@code buy} at once, never above
	 * {@code keep + buy} held, at most what the castle has on sale.
	 */
	static int seedsBuyCount(int inBag, int inWh, int keep, int buy, int onSale)
	{
		final long have = (long) Math.max(0, inBag) + Math.max(0, inWh);
		if ((have >= keep) || (onSale <= 0) || (buy <= 0))
		{
			return 0;
		}
		return (int) Math.max(0, Math.min(Math.min(buy, onSale), (keep + buy) - have));
	}

	/** A Harvester is bought only when the bot has seeds to sow and none is in the bag nor in the warehouse. */
	static boolean harvesterToBuy(boolean sows, int inBag, int inWh)
	{
		return sows && (inBag <= 0) && (inWh <= 0);
	}

	/** The Harvesters above the one the bot keeps (bag + warehouse) - the merchant's. */
	static int harvestersExtra(int inBag, int inWh)
	{
		return Math.max(0, (Math.max(0, inBag) + Math.max(0, inWh)) - 1);
	}

	/** The price of a spare seed on the Market: {@value #SEED_ASK_PERCENT} % of its reference price, at least 1 adena. */
	static long seedAskFor(long referencePrice)
	{
		return Math.max(1L, (Math.max(0L, referencePrice) * SEED_ASK_PERCENT) / 100);
	}

	/** The Market's seeds before the castle's: an adena lot whose piece costs no more than the castle's (0 - a lot priced in items, not taken). */
	static boolean marketFirst(long marketUnit, long castleUnit)
	{
		return (marketUnit > 0) && (marketUnit <= castleUnit);
	}

	/** A seed in the bag: KEEP when needed (the manor's tool), TRADE (the Market, like a Moonstone Shard) when spare - never a merchant's. */
	static AiBrain.Use seedUse(boolean needed)
	{
		return needed ? AiBrain.Use.KEEP : AiBrain.Use.TRADE;
	}

	/** A Harvester in the bag: the kept one stays, an extra one goes to the merchant. */
	static AiBrain.Use harvesterUse(boolean kept)
	{
		return kept ? AiBrain.Use.KEEP : AiBrain.Use.SELL;
	}

	/** A manor item: a seed or a crop of the castles' seeds, the Harvester. */
	static boolean isManorItem(int itemId)
	{
		return (itemId == HARVESTER) || CastleManorManager.getInstance().getSeedIds().contains(itemId) || cropIds().contains(itemId);
	}

	static Set<Integer> cropIds()
	{
		Set<Integer> ids = _cropIds;
		if (ids.isEmpty())
		{
			ids = Set.copyOf(CastleManorManager.getInstance().getCropIds());
			_cropIds = ids;
		}
		return ids;
	}

	/** The bot remembers at least one fight (none after a restart of the server). */
	static boolean fightsKnown(Player p)
	{
		return !FOUGHT.getOrDefault(p.getName(), Map.of()).isEmpty();
	}

	/** The seed suits one of the fights the bot remembers (none remembered - {@code false}). */
	static boolean fitsFight(Player p, Seed s)
	{
		for (Map.Entry<Integer, Integer> e : FOUGHT.getOrDefault(p.getName(), Map.of()).entrySet())
		{
			final AiKb.Npc n = AiKb.getNpc(e.getKey());
			if ((n != null) && seedFits(s.getCastleId(), s.getLevel(), e.getValue(), n.level()))
			{
				return true;
			}
		}
		return false;
	}

	static boolean fitsFight(Player p, int seedId)
	{
		final Seed s = CastleManorManager.getInstance().getSeed(seedId);
		return (s != null) && fitsFight(p, s);
	}

	/** The one rule of the needed seed (sowing, buying, the bag, the Market): {@link #seedNeeded(boolean, boolean)} on the bot's fights. */
	static boolean seedNeeded(Player p, int seedId)
	{
		return seedNeeded(!FOUGHT.getOrDefault(p.getName(), Map.of()).isEmpty(), fitsFight(p, seedId));
	}

	/** The bag holds a seed the bot would sow (it suits a fight). */
	static boolean sows(Player me)
	{
		final Set<Integer> seedIds = CastleManorManager.getInstance().getSeedIds();
		for (Item it : me.getInventory().getItems())
		{
			if (seedIds.contains(it.getId()) && fitsFight(me, it.getId()))
			{
				return true;
			}
		}
		return false;
	}

	/** Harvesters in the bag (not stackable - one item each). */
	static int harvesters(Player me)
	{
		int n = 0;
		for (Item it : me.getInventory().getItems())
		{
			if (it.getId() == HARVESTER)
			{
				n++;
			}
		}
		return n;
	}

	/** The object id of the Harvester the bag keeps - the lowest one (0 = none in the bag). */
	static int keptHarvester(Player me)
	{
		int kept = 0;
		for (Item it : me.getInventory().getItems())
		{
			if ((it.getId() == HARVESTER) && ((kept == 0) || (it.getObjectId() < kept)))
			{
				kept = it.getObjectId();
			}
		}
		return kept;
	}

	/**
	 * Where a manor item of the bag goes when the bag is sorted (AiBag.refine): the crops stay (sold to a castle here, the rest to the
	 * Market), a needed seed stays and a spare one waits for the Market, one Harvester stays and the extra ones go to the merchant.
	 */
	static AiBrain.Use bagUse(Player p, Item item)
	{
		final int id = item.getId();
		if (id == HARVESTER)
		{
			return harvesterUse(keptHarvester(p) == item.getObjectId());
		}
		if (cropIds().contains(id))
		{
			return AiBrain.Use.KEEP;
		}
		return seedUse(seedNeeded(p, id));
	}

	/**
	 * The spare seeds of the bot for the Market (AiBazaarBot.list): seed id -> pieces of the bag and the warehouse above the norm of a
	 * needed kind ({@value #SEEDS_NORM}), all of a kind not needed; only tradeable ones with an item template.
	 */
	static Map<Integer, Integer> marketSeeds(Player p)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		if (p == null)
		{
			return out;
		}
		final Set<Integer> seedIds = CastleManorManager.getInstance().getSeedIds();
		final Map<Integer, Integer> bag = new HashMap<>();
		final Map<Integer, Integer> wh = new HashMap<>();
		for (Item it : p.getInventory().getItems())
		{
			if (seedIds.contains(it.getId()) && !it.isEquipped() && it.isTradeable())
			{
				bag.merge(it.getId(), it.getCount(), Integer::sum);
			}
		}
		for (Item it : p.getWarehouse().getItems())
		{
			if (seedIds.contains(it.getId()) && it.isTradeable())
			{
				wh.merge(it.getId(), it.getCount(), Integer::sum);
			}
		}
		final Set<Integer> ids = new HashSet<>(bag.keySet());
		ids.addAll(wh.keySet());
		for (int id : ids)
		{
			if (ItemData.getInstance().getTemplate(id) == null)
			{
				continue;
			}
			final int spare = seedSurplus(seedNeeded(p, id), bag.getOrDefault(id, 0), wh.getOrDefault(id, 0), SEEDS_NORM);
			if (spare > 0)
			{
				out.put(id, spare);
			}
		}
		return out;
	}

	/** The Market's price of a spare seed, a piece: {@link #seedAskFor} of the seed item's reference price (no template - 1). */
	static long seedAsk(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return seedAskFor(t == null ? 0 : t.getReferencePrice());
	}

	/** For the debug: what the bot knows of the manor here. */
	static String describe(Player me)
	{
		final int castle = MapRegionData.getInstance().getAreaCastle(me);
		final StringBuilder sb = new StringBuilder("castle area #" + castle + ", Harvester " + (me.getInventory().getItemByItemId(HARVESTER) != null ? "yes" : "no"));
		if (castle > 0)
		{
			int seeds = 0;
			for (Seed s : CastleManorManager.getInstance().getSeedsForCastle(castle))
			{
				seeds += me.getInventory().getInventoryItemCount(s.getSeedId(), -1);
			}
			sb.append(", seeds of the land ").append(seeds).append(", mode ").append(CastleManorManager.getInstance().getCurrentModeName());
		}
		return sb.toString();
	}
}
