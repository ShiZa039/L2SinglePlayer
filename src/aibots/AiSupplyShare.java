/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 06.12 - the consumables between the bots (Core 05.12, split out of AiSupply on Core 06.12 - the file limit, CLAUDE.md 3.3):
 * a bot short of a consumable asks its party and its clan (sold at the reference price or given), the spare of a donor, the danger of
 * a party (a supply run waits for it), the lots of the Market cheaper than the town.
 * Logic file: no core calls - getters of Player; the deals go through AiSocial (giveItem, giveAdena, say) and AiBazaar (take).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/** Core 05.12 (user quiz 05.12): the consumables of the party, the clan and the Market - see {@link AiSupply}. */
final class AiSupplyShare
{
	private static final Logger LOGGER = Logger.getLogger(AiSupplyShare.class.getName());

	private AiSupplyShare()
	{
	}

	// ---------------------------------------------------------------- party and clan

	/** How much of a consumable a bot of the party / clan can give: what it does not use itself, or what is above 3 h of its own use. */
	static int spareOf(AiBot donor, Player p, int itemId)
	{
		final long have = p.getInventory().getInventoryItemCount(itemId, -1);
		if (have <= 0)
		{
			return 0;
		}
		final double rate = donor.getSupply().rateOf(itemId);
		final boolean own = (itemId == AiBrain.shotFor(AiSocial.profile(p), AiSocial.weaponGrade(p))) || (AiSocial.hasBow(p) && (itemId == AiBrain.arrowFor(AiSocial.weaponGrade(p)))) || (itemId == AiBrain.potionFor(p.getLevel()));
		final double use = rate >= 0 ? rate : own ? (itemId == AiBrain.potionFor(p.getLevel()) ? AiSupply.HP_POTIONS_PER_HOUR : AiSocial.profile(p).mage() ? AiSupply.SPIRITSHOTS_PER_HOUR : itemId == AiBrain.arrowFor(AiSocial.weaponGrade(p)) ? AiSupply.ARROWS_PER_HOUR : AiSupply.SOULSHOTS_PER_HOUR) : 0;
		return (int) Math.max(0, Math.min(Integer.MAX_VALUE, have - (long) Math.ceil(use * 3)));
	}

	/**
	 * Core 06.12b: the farthest a donor may stand from the asker (3D distance, game units) - {@code AiSocial.giveItem} and
	 * {@code AiSocial.giveAdena} refuse a hand-over farther than 150, so a donor beyond it is never chosen.
	 */
	static final int HAND_OVER_RANGE = 150;

	/** Core 06.12b: a candidate donor as numbers only - its spare of the item and its 3D distance to the asker. */
	record Offer(int spare, double distance)
	{
	}

	/**
	 * Core 06.12b (user quiz 06.12, "only the ones near"): the order to ask the donors in - only those within {@link #HAND_OVER_RANGE} with
	 * at least {@code minSpare}, the most spare first; an equal spare - the nearer first, then the earlier in the list. @return indices into
	 * {@code offers}, empty when nobody near has enough
	 */
	static int[] donorOrder(List<Offer> offers, int minSpare)
	{
		final List<Integer> idx = new ArrayList<>();
		for (int i = 0; i < offers.size(); i++)
		{
			final Offer o = offers.get(i);
			if ((o.distance() <= HAND_OVER_RANGE) && (o.spare() >= minSpare))
			{
				idx.add(i);
			}
		}
		idx.sort((a, b) ->
		{
			final Offer x = offers.get(a);
			final Offer y = offers.get(b);
			if (x.spare() != y.spare())
			{
				return Integer.compare(y.spare(), x.spare());
			}
			if (Double.compare(x.distance(), y.distance()) != 0)
			{
				return Double.compare(x.distance(), y.distance());
			}
			return Integer.compare(a, b);
		});
		final int[] out = new int[idx.size()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = idx.get(i);
		}
		return out;
	}

	/**
	 * User 05.12 round 2: a bot short of a consumable asks its party and its clan first - sold at the reference price when the asker can pay
	 * twice that, else as a gift. Core 06.12b (user quiz 06.12): only a bot standing near ({@link #HAND_OVER_RANGE}) gives, the one with the
	 * most to spare first; a hand-over that fails - the next one; nobody near with enough - the asker asks in the chat. @return how many it got
	 */
	static int askShare(AiBot asker, Player me, AiSupply.Line l)
	{
		final int need = Math.max(0, l.target() - l.have());
		if (need <= 0)
		{
			return 0;
		}
		final Set<Player> people = new HashSet<>();
		if (me.isInParty())
		{
			people.addAll(me.getParty().getMembers());
		}
		if (me.getClan() != null)
		{
			for (AiBot b : AiClan.bots(me.getClan()))
			{
				if (b.getPlayer() != null)
				{
					people.add(b.getPlayer());
				}
			}
		}
		final List<Player> players = new ArrayList<>();
		final List<Offer> offers = new ArrayList<>();
		for (Player p : people)
		{
			final AiBot b = p == me ? null : AiBotManager.getInstance().getBot(p.getName());
			if ((b == null) || p.isDead() || !b.isSpawned())
			{
				continue; // A live player is asked in words only.
			}
			final double distance = p.calculateDistance3D(me);
			if (distance > HAND_OVER_RANGE)
			{
				continue; // Too far to hand over (AiSocial.giveItem) - not counted at all.
			}
			players.add(p);
			offers.add(new Offer(spareOf(b, p, l.itemId()), distance));
		}
		final ChatType where = me.isInParty() ? ChatType.PARTY : ChatType.CLAN;
		for (int i : donorOrder(offers, Math.max(1, l.urgentBelow())))
		{
			final Player donor = players.get(i);
			final int n = Math.min(need, offers.get(i).spare());
			final long sum = (long) n * l.price();
			final boolean pays = me.getAdena() >= (sum * 2);
			final int got = AiSocial.giveItem(donor, me, l.itemId(), n);
			if (got <= 0)
			{
				continue; // Busy in a deal, moved away - the next one.
			}
			if (pays)
			{
				AiSocial.giveAdena(me, donor, (int) Math.min(Integer.MAX_VALUE, (long) got * l.price()));
			}
			AiSocial.say(donor, where, pays ? pick("держи " + got + " " + AiSupply.name(l.itemId()) + ", по " + l.price(), "скинул " + got + ", с тебя " + ((long) got * l.price())) : pick("держи " + got + " " + AiSupply.name(l.itemId()) + ", потом сочтёмся", "бери " + got + ", не надо денег"));
			asker.event("supply", "взял" + asker.getPersona().g("", "а") + " у " + donor.getName() + " " + AiSupply.name(l.itemId()) + " x" + got + (pays ? " за " + ((long) got * l.price()) + " адены" : " в подарок"));
			LOGGER.info("AiBot: " + asker.getName() + " got " + AiSupply.name(l.itemId()) + " x" + got + " from " + donor.getName() + (pays ? " for " + ((long) got * l.price()) + " adena" : " as a gift") + ".");
			return got;
		}
		if (me.isInParty() || (me.getClan() != null))
		{
			AiSocial.say(me, where, pick("у кого есть " + AiSupply.name(l.itemId()) + "? куплю по " + l.price(), "кончаются " + AiSupply.name(l.itemId()) + ", продайте кто может", "нужны " + AiSupply.name(l.itemId()) + " - есть у кого лишние?"));
		}
		return 0;
	}

	/** The party is in serious danger: a member (alive, near) below half HP or the bot itself under attack - nobody leaves now. */
	static boolean partyInDanger(AiBot bot, Player me)
	{
		if (bot.isUnderAttack())
		{
			return true;
		}
		if (!me.isInParty())
		{
			return false;
		}
		for (Player m : me.getParty().getMembers())
		{
			if ((m != me) && !m.isDead() && (m.calculateDistance3D(me) < 3000) && (m.getCurrentHp() < (m.getMaxHp() * 0.5)))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- the Market

	/**
	 * User 05.12 round 1 ("they buy on the Market"): per-unit adena lots of the item at most {@code maxUnit} each (the GM shop's or the
	 * merchant's price - the Market only when it is cheaper), the cheapest first, from the bag's {@code budget}. @return how many bought
	 */
	static int buyOnMarket(AiBot bot, Player me, int itemId, int count, int maxUnit, long budget)
	{
		if ((count <= 0) || (maxUnit <= 1) || (budget <= 0))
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
				if ((line.itemId == itemId) && (line.unitAdena > 0) && line.unitItems.isEmpty() && (line.unitAdena < maxUnit))
				{
					lots.add(lot);
					break;
				}
			}
		}
		lots.sort((a, b) -> Long.compare(unit(a, itemId), unit(b, itemId)));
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
				if ((line.itemId == itemId) && (line.unitAdena > 0) && line.unitItems.isEmpty() && (n == 0))
				{
					n = (int) Math.min(Math.min(count - bought, avail[i]), money / line.unitAdena);
					q[i] = Math.max(0, n);
				}
			}
			if (n <= 0)
			{
				continue;
			}
			final AiBazaar.Result res = AiBazaar.take(me, lot.id, q);
			if (res.ok())
			{
				bought += n;
				money -= (long) n * unit(lot, itemId);
				bot.event("market", "купил" + bot.getPersona().g("", "а") + " на рынке у " + lot.owner + ": " + AiSupply.name(itemId) + " x" + n + " по " + unit(lot, itemId));
			}
		}
		return bought;
	}

	private static long unit(AiBazaar.Lot lot, int itemId)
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

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
