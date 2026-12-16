/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1b (owner 14.12: "some D / C sets are sold by the NPCs"): the gear of a town trip (AiBrain.TripPlan.gmGear, chosen by AiGearDeal) is
 * bought in the GM shop (the step GM_SHOP, moved here from AiTrip) or at a merchant of the town (the step GEAR_SHOP); EQUIP of AiTrip puts
 * it on (AiSocial.equipBest).
 * Like AiTrip: no core calls - the NPC search and the walk of AiTrip, the purchase AiSocial.buyFromNpc, the NPC getters getId / getName.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The gear steps of one bot's town trips: the GM shop takes what it sells at its price unless a merchant in reach sells it cheaper; a
 * merchant of the town takes the rest, the nearest list first; a piece nobody in reach sells is not planned again for
 * {@value #UNSOLD_PAUSE_MS} ms ({@link #unpaused}: the merchant may stand in another town - the bot does not fly there for gear).
 */
final class AiTripGear
{
	private static final Logger LOGGER = Logger.getLogger(AiTripGear.class.getName());

	/** A piece no NPC in reach sold is left out of the trips for this long (ms; the pause of the consumables, AiSupply.UNSOLD_PAUSE_MS). */
	static final long UNSOLD_PAUSE_MS = AiSupply.UNSOLD_PAUSE_MS;
	/** ADR-0074 (review 16.12): a weapon whose purchase failed is left out of the trips for this long (ms) - as the pause between ordinary trips. */
	static final long FAILED_PAUSE_MS = 60 * 60_000L;

	private final AiBot _bot;
	private final AiTrip _trip;
	/** The pieces of this trip done with: bought, tried, or nobody in reach sells them. */
	private final Set<Integer> _done = new HashSet<>();
	/** Item id -> until when it is left out of the trips (ms). Memory only. */
	private final Map<Integer, Long> _unsold = new HashMap<>();

	AiTripGear(AiBot bot, AiTrip trip)
	{
		_bot = bot;
		_trip = trip;
	}

	/**
	 * ADR-0074 (review 16.12): a weapon nobody in reach sold, or whose purchase failed, is paused now - its price is not kept from the consumables
	 * (AiBrain.planTrip) and it starts no trip of its own.
	 */
	boolean weaponUnsold()
	{
		final long now = System.currentTimeMillis();
		for (Map.Entry<Integer, Long> e : _unsold.entrySet())
		{
			if ((e.getValue() > now) && isWeapon(e.getKey()))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isWeapon(int itemId)
	{
		final AiData.Gear g = AiData.getGear(itemId);
		return (g != null) && g.slot().equals("weapon");
	}

	/**
	 * ADR-0074 (review 16.12): the purchase failed (the bag, the weight, the money gone on the way) - a weapon is not planned again for
	 * {@value #FAILED_PAUSE_MS} ms, or its own trip would repeat every 10 minutes.
	 */
	private void failed(int itemId)
	{
		if (isWeapon(itemId))
		{
			_unsold.put(itemId, System.currentTimeMillis() + FAILED_PAUSE_MS);
			if (_trip.dbg())
			{
				_trip.dbg("NPC", "GEAR: the purchase of " + AiBrain.itemName(itemId) + " failed - not planned again for " + (FAILED_PAUSE_MS / 60_000) + " min");
			}
		}
	}

	/** A new trip: nothing is done yet. */
	void reset()
	{
		_done.clear();
	}

	/** @return some piece of the list is not done with yet (the step GEAR_SHOP has work) */
	boolean left(List<Integer> gear)
	{
		for (int id : gear)
		{
			if (!_done.contains(id))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The plan without the pieces nobody in reach sold within {@value #UNSOLD_PAUSE_MS} ms; the money planned out of the bank for them (at
	 * the KB price) stays there.
	 */
	AiBrain.TripPlan unpaused(AiBrain.TripPlan plan)
	{
		final long now = System.currentTimeMillis();
		_unsold.values().removeIf(until -> until <= now);
		if (_unsold.isEmpty() || plan.gmGear().isEmpty())
		{
			return plan;
		}
		final List<Integer> kept = new ArrayList<>();
		long removed = 0;
		for (int id : plan.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			if (_unsold.containsKey(id) && (g != null))
			{
				removed += g.price();
				continue;
			}
			kept.add(id);
		}
		return kept.size() == plan.gmGear().size() ? plan : plan.withGear(kept, (int) Math.max(0, plan.fromBank() - removed), plan.saveAdena());
	}

	/**
	 * One tick of the step GM_SHOP ({@code gmShop}) or GEAR_SHOP.
	 * @return the step is done
	 */
	boolean step(Player me, boolean gmShop, List<Integer> gear)
	{
		return gmShop ? gmShopStep(me, gear) : merchantStep(me, gear);
	}

	/** GM_SHOP: to the GM shop and every piece it sells - unless a merchant in reach sells it cheaper (then GEAR_SHOP buys it). */
	private boolean gmShopStep(Player me, List<Integer> gear)
	{
		final Npc shop = _trip.find(me, n -> n.getId() == AiGmShop.NPC_ID);
		if (shop == null)
		{
			if (_trip.dbg())
			{
				_trip.dbg("NPC", "GM_SHOP: GM shop " + AiGmShop.NPC_ID + " NOT FOUND in reach of " + AiBot.pos(me) + " - the gear " + gear + " at the merchants");
			}
			return true;
		}
		if (!_trip.walkTo(me, shop))
		{
			return false;
		}
		for (int itemId : gear)
		{
			final AiData.Gear g = AiData.getGear(itemId);
			if (_done.contains(itemId) || !AiGmShop.sellsGear(g))
			{
				continue;
			}
			final long price = AiGearDeal.gmPrice(g);
			final Npc merchant = cheapestMerchant(me, itemId);
			if ((price < 0) || (price > Integer.MAX_VALUE) || ((merchant != null) && (AiBrain.botPrice(itemId, AiKb.shopPrice(merchant.getId(), itemId)) < price)))
			{
				continue; // A merchant in reach sells it cheaper - GEAR_SHOP.
			}
			_done.add(itemId);
			if (AiSocial.buyFromNpc(me, itemId, 1, (int) price, shop))
			{
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + g.name() + " for " + price + " adena in the GM shop.");
				_bot.event("buy", "купил в ГМ-шопе " + g.name() + " за " + price);
			}
			else
			{
				failed(itemId);
			}
		}
		return true;
	}

	/**
	 * GEAR_SHOP: the cheapest merchant in reach of the next piece not done with; at him - every piece of the list he sells. A piece no
	 * merchant in reach sells is left out of the trips for {@value #UNSOLD_PAUSE_MS} ms.
	 */
	private boolean merchantStep(Player me, List<Integer> gear)
	{
		Npc target = null;
		for (int itemId : gear)
		{
			if (_done.contains(itemId))
			{
				continue;
			}
			final Npc merchant = cheapestMerchant(me, itemId);
			if (merchant != null)
			{
				target = merchant;
				break;
			}
			_done.add(itemId);
			_unsold.put(itemId, System.currentTimeMillis() + UNSOLD_PAUSE_MS);
			if (_trip.dbg())
			{
				_trip.dbg("NPC", "GEAR_SHOP: nobody in reach of " + AiBot.pos(me) + " sells " + AiBrain.itemName(itemId) + " - not planned again for " + (UNSOLD_PAUSE_MS / 60_000) + " min");
			}
		}
		if (target == null)
		{
			return true;
		}
		if (!_trip.walkTo(me, target))
		{
			return false; // Walking (an unreachable merchant is left out by AiTrip.find; the next tick takes another).
		}
		for (int itemId : gear)
		{
			final int listed = _done.contains(itemId) ? -1 : AiKb.shopPrice(target.getId(), itemId);
			if (listed < 0)
			{
				continue;
			}
			_done.add(itemId);
			final int price = AiBrain.botPrice(itemId, listed);
			if (AiSocial.buyFromNpc(me, itemId, 1, price, target))
			{
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + AiBrain.itemName(itemId) + " for " + price + " adena at " + target.getName() + ".");
				_bot.event("buy", "купил" + _bot.getPersona().g("", "а") + " " + AiBrain.itemName(itemId) + " у " + target.getName() + " за " + price);
			}
			else
			{
				failed(itemId);
			}
		}
		return false; // The next tick: the next merchant, or the step is done.
	}

	/** The merchant in reach (AiTrip.find) that sells the item cheapest by the KB buylists (0 is a price), the GM shop not counted; or null. */
	private Npc cheapestMerchant(Player me, int itemId)
	{
		Npc best = null;
		int bestPrice = Integer.MAX_VALUE;
		for (int npcId : AiKb.sellersOf(itemId))
		{
			final int price = npcId == AiGmShop.NPC_ID ? -1 : AiKb.shopPrice(npcId, itemId);
			final Npc n = (price >= 0) && (price < bestPrice) ? _trip.find(me, npc -> npc.getId() == npcId) : null;
			if (n != null)
			{
				best = n;
				bestPrice = price;
			}
		}
		return best;
	}
}
