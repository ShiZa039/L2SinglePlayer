/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 28.11b (user quiz 28.11, after the craft lab of 28.11: "spellbooks to the NPC; life stones into the own weapon, try to catch a
 * useful skill, the extra ones to the Market; what the bot does not know - to the warehouse; old arrows and other consumables not of the
 * level - to the NPC; unload the bag, sell the obvious junk, keep only the useful; clan eggs and things like Lunargent, Moonstone Shard -
 * to the Market when not needed; enchant the weapon to +6 when a scroll comes, the armor and jewels to +6 too").
 * Logic file: only getters of Player / Item / ItemTemplate; the hands are AiSocial / AiTrip / AiEnchant.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;

/**
 * What the bag keeps (ARCHITECTURE 18zv). Before 28.11b everything the KB does not know (AiBrain.use: no trade good, no gear) stayed in the
 * bag forever: the life stones, enchant scrolls and spellbooks are not stackable (one slot each), the free shots and arrows of the old
 * grades stayed too. The 28.11 run (13:51-18:22): bags of 200-640 slots at the limit of 250 (Player.ini MaximumSlotsForNoDwarf,
 * AutoLootSlotLimit = True), 3 376 Market deals "Your bag is full" (the goals' recipes: Blue Wolf Gloves 268, Doom Gloves 136, Sealed
 * Majestic Boots 132), 753 merchant purchases "no inventory slot" (the goals' crystals / gems), 911 warehouse withdrawals of 0 - no gear
 * was crafted at all. {@link #refine} decides those items now: KEEP only what the bot uses.
 */
final class AiBag
{
	/** Free slots a craft visit makes in the bag before it takes the materials out and buys the crystals / gems (AiTrip CRAFT_BUY). */
	static final int ROOM_CRAFT = 10;
	/** Free slots a Market deal needs: below them the bot does not try to buy (AiBazaarBot.buy) until its next trip unloads the bag. */
	static final int ROOM_BUY = 3;
	/** Outgrown gear waits for its Market lot in the bag (AiBazaarBot.holdForMarket) only while this many slots are free. */
	static final int ROOM_HOLD = 40;
	/** Life stones of the bot's own level kept for its weapon (a re-roll when the skill is not a useful one). */
	static final int KEEP_STONES = 2;
	/** Life stones / enchant scrolls kept for the Market at most (bag + warehouse, the dearest first); the rest goes to the merchant. */
	static final int MARKET_STONES = 20;
	static final int MARKET_SCROLLS = 20;
	/** Lunargent: 5 of them are the Noblesse quest (#241, Q00241_PossessorOfAPreciousSoul1: takeItems LUNARGENT 5) - kept. */
	static final int LUNARGENT = 6029;
	static final int LUNARGENT_KEEP = 5;
	/** Moonstone Shard: the alchemy of quest #373 only (Q00373_SupplierOfReagents) - the Market. */
	static final int MOONSTONE_SHARD = 6013;
	/** Life stones (core AbstractRefinePacket: 8723-8762, grade = (id - 8723) / 10, level = (id - 8723) % 10). */
	static final int STONE_FIRST = 8723;
	static final int STONE_LAST = 8762;
	/** The player level of a life stone level (core AbstractRefinePacket.LifeStone.LEVELS). */
	private static final int[] STONE_PLAYER_LEVEL =
	{
		46,
		49,
		52,
		55,
		58,
		61,
		64,
		67,
		70,
		76,
		80
	};
	/** Shots by grade (NONE, D, C, B, A, S; kb\items.json roles). */
	private static final int[] SOULSHOTS =
	{
		1835,
		1463,
		1464,
		1465,
		1466,
		1467
	};
	private static final int[] SPIRITSHOTS =
	{
		2509,
		2510,
		2511,
		2512,
		2513,
		2514
	};
	private static final int[] BLESSED_SPIRITSHOTS =
	{
		3947,
		3948,
		3949,
		3950,
		3951,
		3952
	};
	private static final int[] ARROWS =
	{
		17,
		1341,
		1342,
		1343,
		1344,
		1345
	};
	/** Beginner shots (newbie quests, No grade, not sellable). */
	private static final int BEGINNER_SOULSHOT = AiBrain.BEGINNER_SOULSHOT;
	private static final int BEGINNER_SPIRITSHOT = AiBrain.BEGINNER_SPIRITSHOT;
	/** The skill books (kb\items.json role skill_book, minus the clan eggs): bots learn skills without them (AutoLearnSkillsWithoutItems). */
	private static final String[] BOOK_PREFIXES =
	{
		"Spellbook:",
		"Spellbook -",
		"Amulet:",
		"Amulet -",
		"Blueprint:",
		"Ancient Spellbook:",
		"Ancient Tactical Manual:",
		"Ancient Book -"
	};

	private AiBag()
	{
	}

	/** One sortBag pass: what the bot wears and uses now, and which copies of the life stones / scrolls stay, go to the Market or out. */
	record Context(Player player, int weaponGrade, boolean weapon, boolean bow, boolean mage, boolean leader, boolean whFull, Set<Integer> keepStones, Set<Integer> marketStones, Set<Integer> usableScrolls, Set<Integer> marketScrolls)
	{
	}

	/** Free slots of the bag (the core's limit counts the stacks that are not quest items). */
	static int freeSlots(Player p)
	{
		return p.getInventoryLimit() - p.getInventory().getNonQuestSize();
	}

	static boolean isLifeStone(int itemId)
	{
		return (itemId >= STONE_FIRST) && (itemId <= STONE_LAST);
	}

	/** Life stone grade: 0 normal, 1 mid, 2 high, 3 top. */
	static int stoneGrade(int itemId)
	{
		return (itemId - STONE_FIRST) / 10;
	}

	/** Life stone level 0-9 (the generator's level). */
	static int stoneLevel(int itemId)
	{
		return (itemId - STONE_FIRST) % 10;
	}

	/** The player level a life stone needs. */
	static int stonePlayerLevel(int itemId)
	{
		return STONE_PLAYER_LEVEL[stoneLevel(itemId)];
	}

	/** Grade first, then level: the better stone for the bot's own weapon. */
	static int stoneRank(int itemId)
	{
		return (stoneGrade(itemId) * 100) + stoneLevel(itemId);
	}

	static boolean isSkillBook(ItemTemplate t)
	{
		if ((t == null) || isClanEgg(t.getId()))
		{
			return false;
		}
		final String name = t.getName();
		for (String p : BOOK_PREFIXES)
		{
			if (name.startsWith(p))
			{
				return true;
			}
		}
		return false;
	}

	/** The clan skill items (pledgeSkillTree.xml, AiClanCore.EGGS). */
	static boolean isClanEgg(int itemId)
	{
		for (int e : AiClanCore.EGGS)
		{
			if (e == itemId)
			{
				return true;
			}
		}
		return false;
	}

	/** Grade of a shot / arrow of the tables above (-1 = not one of them). */
	private static int gradeIn(int[] table, int itemId)
	{
		for (int i = 0; i < table.length; i++)
		{
			if (table[i] == itemId)
			{
				return i;
			}
		}
		return -1;
	}

	/**
	 * A consumable of a grade the bot no longer uses: shots and spiritshots below the grade of its worn weapon, arrows below the grade of
	 * its bow (all arrows without a bow), the beginner shots once the weapon is graded. Nothing while no weapon is worn (a broken one - the
	 * old grade may be needed again).
	 */
	static boolean obsolete(Context c, int itemId)
	{
		if (!c.weapon())
		{
			return false;
		}
		if ((itemId == BEGINNER_SOULSHOT) || (itemId == BEGINNER_SPIRITSHOT))
		{
			return c.weaponGrade() > 0;
		}
		final int arrow = gradeIn(ARROWS, itemId);
		if (arrow >= 0)
		{
			return !c.bow() || (arrow < c.weaponGrade());
		}
		for (int[] table : new int[][]
		{
			SOULSHOTS,
			SPIRITSHOTS,
			BLESSED_SPIRITSHOTS
		})
		{
			final int g = gradeIn(table, itemId);
			if (g >= 0)
			{
				return g < c.weaponGrade();
			}
		}
		return false;
	}

	/**
	 * The pass over the bag (and the warehouse for the Market caps): the life stones the bot keeps for its own weapon
	 * ({@link #KEEP_STONES} of the best it may use, while its weapon can take a useful skill), the ones for the Market (the dearest
	 * {@link #MARKET_STONES} of the rest, counting those in the warehouse already), the enchant scrolls it reads now (a worn piece takes
	 * them) and the ones for the Market ({@link #MARKET_SCROLLS}).
	 */
	static Context context(Player p, AiBrain.Profile profile, boolean whFull)
	{
		final Item w = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		final int weaponGrade = AiSocial.weaponGrade(p);
		final boolean bow = (w != null) && AiSocial.hasBow(p);
		final boolean leader = (p.getClan() != null) && (p.getClan().getLeaderId() == p.getObjectId());
		final Set<Integer> keepStones = new HashSet<>();
		final Set<Integer> marketStones = new HashSet<>();
		final Set<Integer> usable = new HashSet<>();
		final Set<Integer> marketScrolls = new HashSet<>();
		final List<Item> stones = new ArrayList<>();
		final List<Item> scrolls = new ArrayList<>();
		for (Item it : p.getInventory().getItems())
		{
			if (it.isEquipped())
			{
				continue;
			}
			if (isLifeStone(it.getId()))
			{
				stones.add(it);
			}
			else if (AiBazaarBot.isEnchantScroll(it.getTemplate()))
			{
				if (AiEnchant.usableScroll(p, it))
				{
					usable.add(it.getObjectId());
				}
				else
				{
					scrolls.add(it);
				}
			}
		}
		// Life stones: the best usable ones for the weapon first.
		if (AiEnchant.wantsStone(p))
		{
			stones.sort(Comparator.comparingInt((Item it) -> stoneRank(it.getId())).reversed());
			for (Item it : stones)
			{
				if ((keepStones.size() < KEEP_STONES) && (stonePlayerLevel(it.getId()) <= p.getLevel()))
				{
					keepStones.add(it.getObjectId());
				}
			}
		}
		int stonesInWh = 0;
		int scrollsInWh = 0;
		for (Item it : p.getWarehouse().getItems())
		{
			stonesInWh += isLifeStone(it.getId()) ? it.getCount() : 0;
			scrollsInWh += AiBazaarBot.isEnchantScroll(it.getTemplate()) ? it.getCount() : 0;
		}
		final Comparator<Item> dearest = Comparator.comparingLong((Item it) -> it.getTemplate().getReferencePrice()).reversed();
		stones.sort(dearest);
		int room = MARKET_STONES - stonesInWh;
		for (Item it : stones)
		{
			if (!keepStones.contains(it.getObjectId()) && (room > 0))
			{
				marketStones.add(it.getObjectId());
				room--;
			}
		}
		scrolls.sort(dearest);
		room = MARKET_SCROLLS - scrollsInWh;
		for (Item it : scrolls)
		{
			if (room > 0)
			{
				marketScrolls.add(it.getObjectId());
				room--;
			}
		}
		return new Context(p, weaponGrade, w != null, bow, (profile != null) && profile.mage(), leader, whFull, keepStones, marketStones, usable, marketScrolls);
	}

	/**
	 * Core 28.11b: the use of an item AiBrain.use keeps (an item the KB does not know, a bag supply) and that is not gear nor a goal item:
	 * <ul>
	 * <li>quest items - KEEP (the core does not count them in the bag's limit);</li>
	 * <li>life stones - KEEP for the own weapon ({@link Context#keepStones}), TRADE for the Market ({@link Context#marketStones}), the
	 * rest SELL;</li>
	 * <li>enchant scrolls - KEEP when a worn piece takes them (AiEnchant reads them), STORE for the Market (it lists the warehouse's
	 * scrolls), the rest SELL;</li>
	 * <li>spellbooks - SELL; clan eggs - KEEP for a clan leader (his clan's skills), TRADE for the others; Lunargent - 5 KEEP, the rest
	 * TRADE; Moonstone Shard - TRADE;</li>
	 * <li>shots / arrows of an old grade - SELL;</li>
	 * <li>the bag supplies of the bot's grade - KEEP;</li>
	 * <li>anything else unknown - STORE (the warehouse), SELL when the warehouse is full or takes nothing, KEEP when nobody takes it.</li>
	 * </ul>
	 */
	static AiBrain.Use refine(Context c, Item item, boolean supply)
	{
		final int id = item.getId();
		if (item.isQuestItem())
		{
			return AiBrain.Use.KEEP;
		}
		if (isLifeStone(id))
		{
			return c.keepStones().contains(item.getObjectId()) ? AiBrain.Use.KEEP : c.marketStones().contains(item.getObjectId()) ? AiBrain.Use.TRADE : AiBrain.Use.SELL;
		}
		if (AiBazaarBot.isEnchantScroll(item.getTemplate()))
		{
			return c.usableScrolls().contains(item.getObjectId()) ? AiBrain.Use.KEEP : c.marketScrolls().contains(item.getObjectId()) && !c.whFull() ? AiBrain.Use.STORE : AiBrain.Use.SELL;
		}
		if (isClanEgg(id))
		{
			return c.leader() ? AiBrain.Use.KEEP : AiBrain.Use.TRADE;
		}
		if (id == LUNARGENT)
		{
			return item.getCount() <= LUNARGENT_KEEP ? AiBrain.Use.KEEP : AiBrain.Use.TRADE;
		}
		if (id == MOONSTONE_SHARD)
		{
			return AiBrain.Use.TRADE;
		}
		if (isSkillBook(item.getTemplate()))
		{
			return AiBrain.Use.SELL;
		}
		if (obsolete(c, id))
		{
			return AiBrain.Use.SELL;
		}
		if (supply)
		{
			return AiBrain.Use.KEEP; // A bag supply of the bot's grade (AiBrain.BAG_SUPPLIES): potions, shots, scrolls of escape, ore...
		}
		if (item.isDepositable(true) && !c.whFull())
		{
			return AiBrain.Use.STORE;
		}
		return item.isSellable() ? AiBrain.Use.SELL : AiBrain.Use.KEEP;
	}

	/** An obsolete consumable nobody takes (the beginner shots: not sellable, not depositable) - destroyed on a trip (AiSocial.trash). */
	static boolean trash(Context c, Item item)
	{
		return !item.isEquipped() && !item.isQuestItem() && obsolete(c, item.getId()) && !item.isSellable() && !item.isDepositable(true);
	}

	/**
	 * The goods of this bot for the Market that the KB does not price (AiBazaarBot.list): life stones not kept for the weapon, clan eggs
	 * (not of a clan leader), Lunargent above {@link #LUNARGENT_KEEP}, Moonstone Shards - item id -> count of the bag and the warehouse.
	 */
	static Map<Integer, Integer> marketGoods(Player p, AiBrain.Profile profile)
	{
		final Context c = context(p, profile, false);
		final Map<Integer, Integer> out = new HashMap<>();
		for (Item it : p.getInventory().getItems())
		{
			if (it.isEquipped() || !it.isTradeable())
			{
				continue;
			}
			final int id = it.getId();
			if ((isLifeStone(id) && c.marketStones().contains(it.getObjectId())) || (isClanEgg(id) && !c.leader()) || (id == MOONSTONE_SHARD))
			{
				out.merge(id, (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
			else if ((id == LUNARGENT) && (it.getCount() > LUNARGENT_KEEP))
			{
				out.merge(id, it.getCount() - LUNARGENT_KEEP, Integer::sum);
			}
		}
		for (Item it : p.getWarehouse().getItems())
		{
			final int id = it.getId();
			if (it.isTradeable() && (isLifeStone(id) || (isClanEgg(id) && !c.leader()) || (id == MOONSTONE_SHARD) || (id == LUNARGENT)))
			{
				out.merge(id, (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
		}
		return out;
	}

	/** One of the goods {@link #marketGoods} lists (the Market prices it by the item's reference price, AiBazaarBot.value). */
	static boolean marketGood(int itemId)
	{
		return isLifeStone(itemId) || isClanEgg(itemId) || (itemId == LUNARGENT) || (itemId == MOONSTONE_SHARD);
	}
}
