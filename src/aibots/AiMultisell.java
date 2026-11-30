/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11: "the bots use the Merchant / Blacksmith of Mammon fully - unseal the gear, use everything they offer"): a
 * multisell exchange of a bot the way a player's client does it - the NPC opens the list (MultisellData.separateAndSend, like the
 * "multisell" / "exc_multisell" bypass), the bot picks a line, the server takes the ingredients and gives the products like the core's
 * MultiSellChoose (a bot has no client to send that packet).
 * Body file (CLAUDE.md 2.3): core calls allowed - multisell data, inventory.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.multisell.Entry;
import org.l2jmobius.gameserver.mechanics.multisell.Ingredient;
import org.l2jmobius.gameserver.mechanics.multisell.PreparedListContainer;

/**
 * {@link #open} shows the list to the bot (the NPC must allow it, the bot stands next to it), {@link #choose} exchanges one line once:
 * the same checks as MultiSellChoose - the NPC of the list, the distance, the ingredients (special ones like clan reputation through
 * MultisellData), a free slot; the main weapon / armor ingredient of an "exc" list keeps its enchant on the product (maintainEnchantment),
 * equipped items are never taken.
 */
final class AiMultisell
{
	private AiMultisell()
	{
	}

	/** The list as the NPC shows it to this bot ({@code inventoryOnly} = an "exc_multisell": only what the bot can exchange). */
	static List<Entry> open(Player me, Npc npc, int listId, boolean inventoryOnly)
	{
		if ((me == null) || (npc == null) || !npc.isInsideRadius3D(me, Npc.INTERACTION_DISTANCE))
		{
			return List.of();
		}
		MultisellData.getInstance().separateAndSend(listId, me, npc, inventoryOnly);
		final PreparedListContainer list = me.getMultiSell();
		if ((list == null) || (list.getListId() != listId) || !list.isNpcAllowed(npc.getId()) || !list.checkNpcObjectId(npc.getObjectId()))
		{
			return List.of();
		}
		return new ArrayList<>(list.getEntries());
	}

	/** The first line of the open list matching {@code pick} that the bot can pay now, or {@code null}. */
	static Entry first(Player me, List<Entry> entries, Predicate<Entry> pick)
	{
		for (Entry e : entries)
		{
			if (pick.test(e) && (missing(me, e) == null))
			{
				return e;
			}
		}
		return null;
	}

	/** The count of an item an entry asks for (0 = it does not ask for it). */
	static int needs(Entry e, int itemId)
	{
		int n = 0;
		for (Ingredient i : e.getIngredients())
		{
			if (i.getItemId() == itemId)
			{
				n += i.getItemCount();
			}
		}
		return n;
	}

	/** The id of the first product of an entry (0 = none). */
	static int product(Entry e)
	{
		return e.getProducts().isEmpty() ? 0 : e.getProducts().get(0).getItemId();
	}

	/** {@code null} if the bot has all the ingredients of the entry, else the first missing one ("Blank Scroll x30"). */
	static String missing(Player me, Entry e)
	{
		for (Ingredient i : e.getIngredients())
		{
			if (i.getItemId() < 0)
			{
				if (!MultisellData.hasSpecialIngredient(i.getItemId(), i.getItemCount(), me))
				{
					return "special " + i.getItemId();
				}
				continue;
			}
			final long have = i.getItemInfo() != null ? free(me, i.getItemId(), i.getItemInfo().getEnchantLevel()).size() : i.isStackable() ? me.getInventory().getInventoryItemCount(i.getItemId(), -1, false) : free(me, i.getItemId(), -1).size();
			if (have < i.getItemCount())
			{
				return name(i.getItemId()) + " x" + i.getItemCount();
			}
		}
		return null;
	}

	/**
	 * Exchanges the entry once at the NPC whose list is open (the bot's own MultiSellChoose).
	 * @return the first product, or {@code null} if something was missing / the list is not open at this NPC (nothing is taken then)
	 */
	static synchronized Item choose(Player me, Npc npc, Entry e)
	{
		final PreparedListContainer list = me.getMultiSell();
		if ((list == null) || (npc == null) || !list.isNpcAllowed(npc.getId()) || !list.checkNpcObjectId(npc.getObjectId()) || !npc.isInsideRadius3D(me, Npc.INTERACTION_DISTANCE) || !list.getEntries().contains(e) || (missing(me, e) != null))
		{
			return null;
		}
		int slots = 0;
		for (Ingredient p : e.getProducts())
		{
			if ((p.getItemId() > 0) && (!p.isStackable() || (me.getInventory().getItemByItemId(p.getItemId()) == null)))
			{
				slots += p.isStackable() ? 1 : p.getItemCount();
			}
		}
		if (!me.getInventory().validateCapacity(slots))
		{
			return null;
		}
		// Take: specials, stacks, then the pieces (the enchant of a kept main ingredient goes over to the product).
		int enchant = 0;
		for (Ingredient i : e.getIngredients())
		{
			if (i.getItemId() < 0)
			{
				if (!MultisellData.takeSpecialIngredient(i.getItemId(), i.getItemCount(), me))
				{
					return null;
				}
				continue;
			}
			if (i.isStackable())
			{
				if (!me.destroyItemByItemId(ItemProcessType.FEE, i.getItemId(), i.getItemCount(), npc, false))
				{
					return null;
				}
				continue;
			}
			final List<Item> pieces = free(me, i.getItemId(), i.getItemInfo() != null ? i.getItemInfo().getEnchantLevel() : -1);
			pieces.sort((a, b) -> Integer.compare(a.getEnchantLevel(), b.getEnchantLevel())); // The plainest pieces go first.
			for (int n = 0; n < i.getItemCount(); n++)
			{
				final Item piece = pieces.get(n);
				if (list.getMaintainEnchantment() && i.isArmorOrWeapon())
				{
					enchant = Math.max(enchant, piece.getEnchantLevel());
				}
				if (!me.destroyItem(ItemProcessType.FEE, piece, npc, false))
				{
					return null;
				}
			}
		}
		Item first = null;
		for (Ingredient p : e.getProducts())
		{
			if (p.getItemId() < 0)
			{
				MultisellData.giveSpecialProduct(p.getItemId(), p.getItemCount(), me);
				continue;
			}
			if (p.isStackable())
			{
				final Item it = me.getInventory().addItem(ItemProcessType.BUY, p.getItemId(), p.getItemCount(), me, npc);
				first = first == null ? it : first;
				continue;
			}
			for (int n = 0; n < p.getItemCount(); n++)
			{
				final Item it = me.getInventory().addItem(ItemProcessType.BUY, p.getItemId(), 1, me, npc);
				if ((it != null) && (enchant > 0) && p.isArmorOrWeapon())
				{
					it.setEnchantLevel(enchant);
					it.updateDatabase();
				}
				first = first == null ? it : first;
			}
		}
		me.sendItemList(false);
		me.broadcastUserInfo();
		return first;
	}

	static String name(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return t == null ? "item " + itemId : t.getName();
	}

	/** Not equipped pieces of an item in the bag ({@code enchant} -1 = any). */
	private static List<Item> free(Player me, int itemId, int enchant)
	{
		final List<Item> out = new ArrayList<>();
		final Collection<Item> all = me.getInventory().getAllItemsByItemId(itemId, false);
		for (Item it : all)
		{
			if (!it.isEquipped() && ((enchant < 0) || (it.getEnchantLevel() == enchant)))
			{
				out.add(it);
			}
		}
		return out;
	}
}
