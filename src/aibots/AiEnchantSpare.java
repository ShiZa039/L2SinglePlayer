/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * A3 (owner quiz 14.12 evening): the enchant spare - "he has one more goal: craft or buy the same item and enchant it to the needed
 * level". Moved out of AiEnchant (file limit): which worn piece wants a spare, where it lies, which copy is kept, the higher copy worn.
 * Body file: the bag, the warehouse and the paperdoll through the core's own classes (as AiEnchant).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.data.xml.EnchantItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * The spare of the enchant ladder (AiEnchantLadder): one unworn copy of every worn piece - the highest enchanted, the bag before the
 * warehouse - is kept ({@link #spareObjects}); a worn piece at +3 and up with a scroll that fits it and no copy is a goal of the trips
 * ({@link #sparesToGet}: the GM shop / a merchant, the Market, the craft goal; {@link #sparesInWarehouse}: the trip takes it out); a copy
 * enchanted higher than the worn one goes on ({@link #wearHigher}).
 */
final class AiEnchantSpare
{
	private AiEnchantSpare()
	{
	}

	/** A3: an enchant scroll of the bag fits this piece (EnchantScroll#isValid). */
	private static boolean scrollFor(Player p, Item piece)
	{
		for (Item s : p.getInventory().getItems())
		{
			if (s.isEquipped() || !AiBazaarBot.isEnchantScroll(s.getTemplate()))
			{
				continue;
			}
			final EnchantScroll t = EnchantItemData.getInstance().getEnchantScroll(s);
			if ((t != null) && t.isValid(piece))
			{
				return true;
			}
		}
		return false;
	}

	/** A3: the highest enchanted copy of an item in the warehouse, or {@code null}. */
	private static Item bestInWarehouse(Player p, int itemId)
	{
		Item best = null;
		for (Item it : p.getWarehouse().getItems())
		{
			if ((it.getId() == itemId) && AiEnchant.ladderPiece(it) && ((best == null) || (it.getEnchantLevel() > best.getEnchantLevel())))
			{
				best = it;
			}
		}
		return best;
	}

	/**
	 * A3 (owner quiz 14.12 evening: "the spare is a goal"): the worn pieces that want a spare (AiEnchantLadder.wantsSpare: +3 and up below the
	 * limit, a scroll of the bag fits, no other copy worn or in the bag) -> the warehouse's best copy, {@code null} - the warehouse has none.
	 */
	private static Map<Item, Item> spareNeeds(Player p)
	{
		final List<Item> items = AiEnchant.copies(p);
		final List<AiEnchantLadder.Copy> all = AiEnchant.records(items);
		final Map<Item, Item> out = new LinkedHashMap<>();
		for (int i = 0; i < items.size(); i++)
		{
			final Item it = items.get(i);
			if (it.isEquipped() && AiEnchantLadder.wantsSpare(all, i, scrollFor(p, it), false))
			{
				out.put(it, bestInWarehouse(p, it.getId()));
			}
		}
		return out;
	}

	/** A3: the item ids of the worn pieces whose spare is nowhere - the trip buys it or the craft goal makes it (AiBrain.Snapshot.spares). */
	static List<Integer> sparesToGet(Player p)
	{
		final List<Integer> out = new ArrayList<>();
		spareNeeds(p).forEach((worn, wh) ->
		{
			if ((wh == null) && !out.contains(worn.getId()))
			{
				out.add(worn.getId());
			}
		});
		return out;
	}

	/** A3: the spares lying in the warehouse - the trip takes them out (AiSocial.takeUseful). */
	static List<Item> sparesInWarehouse(Player p)
	{
		final List<Item> out = new ArrayList<>();
		for (Item wh : spareNeeds(p).values())
		{
			if ((wh != null) && !out.contains(wh))
			{
				out.add(wh);
			}
		}
		return out;
	}

	/**
	 * A3: the object ids of the spares kept - for every worn item id the highest enchanted unworn copy (the bag before the warehouse). Never sold,
	 * listed or stored as surplus (AiSocial.sortBag, AiBazaarBot.list).
	 */
	static Set<Integer> spareObjects(Player p)
	{
		final Set<Integer> out = new HashSet<>();
		final List<Item> worn = AiEnchant.worn(p);
		if (worn.isEmpty())
		{
			return out;
		}
		final Set<Integer> ids = new HashSet<>();
		for (Item it : worn)
		{
			ids.add(it.getId());
		}
		final List<Item> unworn = new ArrayList<>();
		for (Item it : p.getInventory().getItems())
		{
			if (!it.isEquipped() && ids.contains(it.getId()) && AiEnchant.ladderPiece(it))
			{
				unworn.add(it);
			}
		}
		for (Item it : p.getWarehouse().getItems())
		{
			if (ids.contains(it.getId()) && AiEnchant.ladderPiece(it))
			{
				unworn.add(it);
			}
		}
		final List<AiEnchantLadder.Copy> copies = AiEnchant.records(unworn);
		for (int id : ids)
		{
			final int at = AiEnchantLadder.spare(copies, id, true);
			if (at >= 0)
			{
				out.add(unworn.get(at).getObjectId());
			}
		}
		return out;
	}

	/**
	 * A3 (owner quiz 14.12 evening: "the higher one is always worn"): a bag copy enchanted higher than its worn copy goes on instead of it
	 * (both asked AiSocial.mayChange - ADR-0055). @return a piece was put on
	 */
	static boolean wearHigher(Player p, AiEnchant enchant)
	{
		boolean changed = false;
		for (Item w : AiEnchant.worn(p))
		{
			Item best = null;
			for (Item it : p.getInventory().getItems())
			{
				if (!it.isEquipped() && (it.getId() == w.getId()) && AiEnchant.ladderPiece(it) && ((best == null) || (it.getEnchantLevel() > best.getEnchantLevel())))
				{
					best = it;
				}
			}
			if ((best == null) || !AiEnchantLadder.wearInstead(new AiEnchantLadder.Copy(best.getId(), best.getEnchantLevel(), false, AiEnchant.kind(best)), new AiEnchantLadder.Copy(w.getId(), w.getEnchantLevel(), true, AiEnchant.kind(w))) || !AiSocial.mayChange(p, w) || !AiSocial.mayChange(p, best))
			{
				continue;
			}
			final int was = w.getEnchantLevel();
			p.getInventory().unEquipItemInSlotAndRecord(w.getLocationSlot());
			p.getInventory().equipItem(best);
			if (!best.isEquipped())
			{
				p.getInventory().equipItem(w); // The core refused the copy: the old one goes back on.
				continue;
			}
			changed = true;
			enchant.log("puts on " + best.getTemplate().getName() + " +" + best.getEnchantLevel() + " instead of +" + was + " (the higher copy is worn, the other one is the spare)");
		}
		if (changed)
		{
			p.broadcastUserInfo();
		}
		return changed;
	}
}
