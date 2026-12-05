package org.l2jmobius.gameserver.aibots;

import java.util.List;

/**
 * Core 04.12b harness (user 04.12, quiz 04.12b): the pure rules of "the monsters on us first" - which pressing monster a bot fights
 * (AiHunt.choosePress: the leader's target for a member, the kept one, the tiers of a member, the lowest HP share of the leader / a solo bot,
 * the nearest on a tie) and when a target out of reach is let go (AiHunt.pressStuck: 30 s with no HP lost - 2 min not counted). No game, no
 * database, no KB.
 * <p>
 * Run: {@code javac -d <out> -cp <module classes>;<core classes> PressTest.java}, {@code java -cp <out>;<module classes>;<core classes>
 * org.l2jmobius.gameserver.aibots.PressTest}.
 */
public class PressTest
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	static AiHunt.Press p(int id, double hp, int tier, double dist)
	{
		return new AiHunt.Press(id, hp, tier, dist);
	}

	public static void main(String[] args)
	{
		// ---- the numbers of the quiz.
		check(AiHunt.PRESS_STUCK_MS == 30_000, "no HP lost for 30 s - out of reach");
		check(AiHunt.PRESS_IGNORE_MS == 120_000, "out of reach - not counted for 2 min");
		check((AiHunt.PRESS_RANGE == 1500) && (AiHunt.PRESS_MATE_RANGE == 1500), "the monsters and the mates within 1 500");
		check((AiHunt.TIER_ME < AiHunt.TIER_MY_PET) && (AiHunt.TIER_MY_PET < AiHunt.TIER_SUPPORT) && (AiHunt.TIER_SUPPORT < AiHunt.TIER_MATE) && (AiHunt.TIER_MATE < AiHunt.TIER_MATE_PET), "a member's own order: me, my pet, a healer / mage, the others, their pets");

		// ---- nothing presses.
		check(AiHunt.choosePress(List.of(), 5, 6, true) == -1, "nobody presses - no choice (the core's target stays)");

		// ---- the leader and a solo bot: the kept one, else the lowest HP share, a tie - the nearest.
		final List<AiHunt.Press> three = List.of(p(1, 0.9, AiHunt.TIER_ME, 100), p(2, 0.3, AiHunt.TIER_MATE, 900), p(3, 0.6, AiHunt.TIER_SUPPORT, 400));
		check(AiHunt.choosePress(three, -1, -1, false) == 2, "the leader takes the lowest HP share (30 % on a mate) - not the one on itself (90 %)");
		check(AiHunt.choosePress(three, 3, -1, false) == 3, "the leader keeps the pressing one it fights (no flip-flop)");
		check(AiHunt.choosePress(three, 99, -1, false) == 2, "the leader fights a new monster (not pressing) - takes a pressing one");
		check(AiHunt.choosePress(three, -1, 1, false) == 2, "the leader's own target is not a 'leader target' for itself - the lowest HP");
		check(AiHunt.choosePress(List.of(p(1, 0.5, AiHunt.TIER_ME, 300), p(2, 0.5, AiHunt.TIER_MY_PET, 100)), -1, -1, false) == 2, "a tie of HP - the nearest");

		// ---- a member: the leader's target if it presses, else the kept one, else by tier, then the lowest HP.
		check(AiHunt.choosePress(three, -1, 3, true) == 3, "a member hits the leader's target - it presses the party (focus)");
		check(AiHunt.choosePress(three, 1, 3, true) == 3, "a member drops its own pressing target for the leader's pressing one");
		check(AiHunt.choosePress(three, -1, 77, true) == 1, "the leader took a new monster - the member fights the one on itself first");
		check(AiHunt.choosePress(three, 2, 77, true) == 2, "the leader took a new monster - the member keeps the pressing one it fights");
		check(AiHunt.choosePress(List.of(p(4, 0.2, AiHunt.TIER_MATE, 200), p(5, 0.8, AiHunt.TIER_SUPPORT, 600)), -1, -1, true) == 5, "a member: the one on a healer / mage before a weaker one on another mate");
		check(AiHunt.choosePress(List.of(p(4, 0.2, AiHunt.TIER_MATE_PET, 200), p(5, 0.8, AiHunt.TIER_MATE, 600)), -1, -1, true) == 5, "a member: the one on a mate before the one on a mate's pet");
		check(AiHunt.choosePress(List.of(p(6, 0.7, AiHunt.TIER_MATE, 200), p(7, 0.4, AiHunt.TIER_MATE, 600)), -1, -1, true) == 7, "a member, the same tier - the lowest HP share");

		// ---- out of reach: 30 s with no HP lost.
		final long t0 = 1_000_000L;
		check(!AiHunt.pressStuck(t0, t0 + 29_000, 1000, 1000), "29 s with no HP lost - still tries");
		check(AiHunt.pressStuck(t0, t0 + 30_000, 1000, 1000), "30 s with no HP lost - out of reach");
		check(AiHunt.pressStuck(t0, t0 + 40_000, 1000, 1010), "30 s and the HP grew (regeneration) - out of reach");
		check(!AiHunt.pressStuck(t0, t0 + 60_000, 1000, 990), "the HP went down - it is being killed, kept");
		check(!AiHunt.pressStuck(0, t0, 1000, 1000), "not kept yet - nothing to judge");

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
