/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1003 (owner 28.12): the last heal - on a hunt a mage with a heal and some mana saves a dying party member (or itself) when the
 * party has no healer, or the healer is out of mana.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;

/**
 * Owner 28.12 ("the mages can heal a little too... on a hunt they may save an ally from dying: no healer in the party, or it has no mana,
 * and the mage has a little - it heals when about 10 % is left; in PvP it is not needed"). The heal reflex of the bots (AiCombat.healAlly)
 * waits for the end of a cast, and a mage on a hunt casts all the time; this rule stops the mage's own cast for the heal.
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only. The cast - AiCombat.lastHeal.
 */
final class AiLastHeal
{
	/** A member this low is dying (the owner: "about 10 %"; a heal takes a second or two to cast - the agent's margin on top). */
	static final int HP_PCT = 15;
	/** A healer with less mana than this has none to heal with. */
	static final int HEALER_MP_PCT = 10;
	/** A healer farther than this does not reach the dying one in time: as good as none. */
	static final int HEALER_RANGE = 1200;

	/** A party member as the rule sees it: {@code dist} - from the mage. */
	record Mate(int hpPct, boolean dead, boolean healer, int mpPct, int dist)
	{
	}

	private AiLastHeal()
	{
	}

	/** Cheap first look of every tick: somebody alive is this low. */
	static boolean low(int hpPct, boolean dead)
	{
		return !dead && (hpPct <= HP_PCT);
	}

	/**
	 * Whom the mage saves now.
	 * @param healerClass the mage itself is a healer: its own reflex heals
	 * @param hasHeal it has a heal ready and the mana for it
	 * @param pvp it fights players (or runs from them)
	 * @param party the party with the mage itself (dist 0), or the mage alone
	 * @param reach how far its heal goes
	 * @return the index in {@code party} of the lowest dying member within the reach, or -1
	 */
	static int pick(boolean healerClass, boolean hasHeal, boolean pvp, List<Mate> party, int reach)
	{
		if (healerClass || !hasHeal || pvp)
		{
			return -1;
		}
		int best = -1;
		for (int i = 0; i < party.size(); i++)
		{
			final Mate m = party.get(i);
			if (!m.dead() && m.healer() && (m.mpPct() >= HEALER_MP_PCT) && (m.dist() <= HEALER_RANGE))
			{
				return -1; // The healer is here and has mana: its work.
			}
			if (low(m.hpPct(), m.dead()) && (m.dist() <= reach) && ((best < 0) || (m.hpPct() < party.get(best).hpPct())))
			{
				best = i;
			}
		}
		return best;
	}
}
