/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * A3 (owner quiz 14.12 evening): "the weapon up to +16, the armor and the jewels up to +10; up to +3 at once, for everything. Above +3 -
 * only with the same item (the same item id) at the same or a higher enchant, in the bag or worn; one by one: +3/+3 -> one +4 -> the
 * other +4 -> one +5 ...; the higher one is always worn. The spare is a goal: first everything to +3, then for +4 and up the bot looks
 * for (crafts or buys) a spare, enchants it to the level of its own and goes on."
 * Logic (CLAUDE.md 2.3): no Mobius core API - the copies come as records from AiEnchant (the body), the answers are indices and flags.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;

/**
 * The enchant ladder of the bot's gear (pure, tools\gear_fix_test): which copy the next scroll goes on, whether a worn piece wants a spare,
 * which unworn copy is the spare kept. A "copy" is one piece of gear of one item id - worn or in the bag (AiEnchant collects them).
 */
final class AiEnchantLadder
{
	/** Up to this enchant a piece is enchanted at once, with no spare ("fearless", owner quiz 14.12 evening). */
	static final int SAFE = 3;
	/** The weapon's limit. */
	static final int MAX_WEAPON = 16;
	/** The limit of the armor and the jewels. */
	static final int MAX_ARMOR = 10;

	/** What a piece is: the limits differ (a jewel is enchanted like armor). */
	enum Kind
	{
		WEAPON,
		ARMOR,
		JEWEL
	}

	/**
	 * One piece of gear.
	 * @param itemId the item id (the copies of one piece share it)
	 * @param enchant its enchant level
	 * @param worn worn now (the bag otherwise)
	 * @param kind weapon / armor / jewel
	 */
	record Copy(int itemId, int enchant, boolean worn, Kind kind)
	{
	}

	private AiEnchantLadder()
	{
	}

	/** The limit of a kind: the weapon {@value #MAX_WEAPON}, the armor and the jewels {@value #MAX_ARMOR}. */
	static int max(Kind kind)
	{
		return kind == Kind.WEAPON ? MAX_WEAPON : MAX_ARMOR;
	}

	/**
	 * The copy {@code i} of {@code all} may take the next scroll: below its limit, and below {@value #SAFE} at once; from {@value #SAFE} up only
	 * while another copy of the same item id has the same or a higher enchant.
	 */
	static boolean may(List<Copy> all, int i)
	{
		final Copy c = all.get(i);
		if (c.enchant() >= max(c.kind()))
		{
			return false;
		}
		if (c.enchant() < SAFE)
		{
			return true;
		}
		for (int j = 0; j < all.size(); j++)
		{
			final Copy o = all.get(j);
			if ((j != i) && (o.itemId() == c.itemId()) && (o.enchant() >= c.enchant()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The copy the next scroll goes on, among {@code fits} (indices of {@code all} the scroll is valid for): of those that {@link #may} - the
	 * weapon first (as before), then the lowest enchant, then the worn one. -1 - none.
	 */
	static int pick(List<Copy> all, List<Integer> fits)
	{
		int best = -1;
		for (int i : fits)
		{
			if (!may(all, i))
			{
				continue;
			}
			if ((best < 0) || before(all.get(i), all.get(best)))
			{
				best = i;
			}
		}
		return best;
	}

	private static boolean before(Copy a, Copy b)
	{
		final boolean wa = a.kind() == Kind.WEAPON;
		final boolean wb = b.kind() == Kind.WEAPON;
		if (wa != wb)
		{
			return wa;
		}
		if (a.enchant() != b.enchant())
		{
			return a.enchant() < b.enchant();
		}
		return a.worn() && !b.worn();
	}

	/**
	 * The worn copy {@code i} of {@code all} wants a spare: it is at {@value #SAFE} or higher and below its limit, a scroll of the bag fits it
	 * ({@code scrollFits}), and no other copy of its item id is worn or in the bag ({@code all}) nor in the warehouse ({@code inWarehouse}).
	 */
	static boolean wantsSpare(List<Copy> all, int i, boolean scrollFits, boolean inWarehouse)
	{
		final Copy c = all.get(i);
		if (!c.worn() || !scrollFits || inWarehouse || (c.enchant() < SAFE) || (c.enchant() >= max(c.kind())))
		{
			return false;
		}
		for (int j = 0; j < all.size(); j++)
		{
			if ((j != i) && (all.get(j).itemId() == c.itemId()))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * The spare kept for a worn item: of the unworn copies {@code unworn} of the item id {@code itemId} the highest enchanted (a tie - the
	 * first: the bag before the warehouse when the caller lists them so). -1 - none (no copy, or the id is not worn: {@code worn} false).
	 */
	static int spare(List<Copy> unworn, int itemId, boolean worn)
	{
		int best = -1;
		if (!worn)
		{
			return best;
		}
		for (int i = 0; i < unworn.size(); i++)
		{
			final Copy c = unworn.get(i);
			if ((c.itemId() == itemId) && !c.worn() && ((best < 0) || (c.enchant() > unworn.get(best).enchant())))
			{
				best = i;
			}
		}
		return best;
	}

	/** After a success: the bag copy {@code bag} is worth wearing instead of the worn copy {@code worn} of its item id (higher enchant). */
	static boolean wearInstead(Copy bag, Copy worn)
	{
		return (bag != null) && (worn != null) && !bag.worn() && worn.worn() && (bag.itemId() == worn.itemId()) && (bag.enchant() > worn.enchant());
	}
}
