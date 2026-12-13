package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0056 (run 12.12, owner quizzes 12.12): the pure rules of the "fresh world" patch - quest progress and timeouts, passes against
 * "closed for everybody", the crowd, the monsters of the items still missing, spots by spawns, the probe of the script's monsters,
 * the pause cap, the fetchers of a dropped cursed sword, arrival by floor, the round-trip teleport, the pet first.
 * No game, no database, no KB, no geodata. The last line: "QUEST WORK TEST ALL OK (N)" or "QUEST WORK TEST FAILED (...)".
 */
public final class QuestWorkTest
{
	private static int _ok;
	private static int _bad;
	
	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAILED: " + what);
		}
	}
	
	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			progress();
			passes();
			crowd();
			drops();
			spots();
			probe();
			pause();
			fetchers();
			floors();
			journey();
			pet();
			System.out.println(_bad == 0 ? "QUEST WORK TEST ALL OK (" + _ok + ")" : "QUEST WORK TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("QUEST WORK TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}
	
	private static void progress()
	{
		final Map<Integer, Integer> bag = new HashMap<>();
		final List<Integer> items = List.of(702, 1158, 1159);
		final long empty = AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0));
		bag.put(702, 1);
		final long one = AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0));
		check(empty != one, "a quest item that came changes the signature");
		check(one == AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0)), "the same bag - the same signature");
		bag.put(702, 0);
		bag.put(1158, 1);
		check(one != AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0)), "one item of another kind is another signature");
		bag.put(9999, 5);
		bag.put(1158, 0);
		check(empty == AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0)), "an item that is not the quest's does not count");
		final long step = 25 * 60_000L;
		final long quest = 90 * 60_000L;
		check(!AiQuestWork.timedOut(24 * 60_000L, 24 * 60_000L, step, quest), "24 min without an item - not yet");
		check(AiQuestWork.timedOut(26 * 60_000L, 26 * 60_000L, step, quest), "26 min without an item - the step is stuck");
		check(!AiQuestWork.timedOut(2 * 60_000L, 80 * 60_000L, step, quest), "run 12.12, quest 258: 80 min on the quest, an item 2 min ago - goes on");
		check(!AiQuestWork.timedOut(5 * 60_000L, 200 * 60_000L, step, quest), "a long quest with an item 5 min ago goes on");
		check(AiQuestWork.timedOut(13 * 60_000L, 91 * 60_000L, step, quest), "a quest over its time and nothing for half the step timeout - stuck");
		check(!AiQuestWork.timedOut(13 * 60_000L, 89 * 60_000L, step, quest), "the same idle time inside the quest's time - not stuck");
	}
	
	private static void passes()
	{
		final long now = 10_000_000_000L;
		check(!AiQuestWork.passedLately(990_258, 1, now), "nobody passed - not passed");
		AiQuestWork.notePassed(990_258, 1, now);
		check(AiQuestWork.passedLately(990_258, 1, now + 60_000), "run 12.12, quest 258: a bot passed cond 1 a minute ago - the step works");
		check(!AiQuestWork.passedLately(990_258, 2, now + 60_000), "another cond of the quest is not passed by it");
		check(!AiQuestWork.passedLately(990_257, 1, now + 60_000), "another quest is not passed by it");
		check(AiQuestWork.passedLately(990_258, 1, now + AiQuestWork.PASS_WINDOW_MS), "the pass counts for the whole window");
		check(!AiQuestWork.passedLately(990_258, 1, now + AiQuestWork.PASS_WINDOW_MS + 1), "an old pass does not keep the quest open");
		check(AiQuestWork.PASS_WINDOW_MS == (6 * 60 * 60_000L), "the window is 6 h");
	}
	
	private static void crowd()
	{
		check(AiQuestWork.CROWD_PER_MOB == 2, "owner quiz 12.12: monsters x 2");
		check(AiQuestWork.crowded(34, 6), "run 12.12, quest 291: 34 bots at 6 wolves - crowded");
		check(AiQuestWork.crowded(12, 6), "12 bots at 6 wolves - crowded (one more would be the 13th)");
		check(!AiQuestWork.crowded(11, 6), "11 bots at 6 wolves - room for one more");
		check(!AiQuestWork.crowded(79, 50), "run 12.12, quest 258: 79 bots at 50 wolves - not crowded yet");
		check(AiQuestWork.crowded(100, 50), "100 bots at 50 wolves - crowded");
		check(!AiQuestWork.crowded(3, 1), "a single quest monster: three bots are not a crowd");
		check(AiQuestWork.crowded(4, 1), "a single quest monster: the fifth bot looks for another quest");
		check(!AiQuestWork.crowded(500, 0), "monsters the script spawns itself (none in the world) - never crowded");
		final long now = 20_000_000_000L;
		AiQuestWork.noteHunting(990_291, "A", now);
		AiQuestWork.noteHunting(990_291, "B", now);
		AiQuestWork.noteHunting(990_291, "C", now - AiQuestWork.CROWD_SEEN_MS - 1);
		check(AiQuestWork.huntingNow(990_291, "Z", now) == 2, "two bots seen lately, the third long ago");
		check(AiQuestWork.huntingNow(990_291, "A", now) == 1, "the bot does not count itself");
		AiQuestWork.leftHunting(990_291, "B");
		check(AiQuestWork.huntingNow(990_291, "Z", now) == 1, "a bot that left the quest is not counted");
		check(AiQuestWork.huntingNow(990_292, "Z", now) == 0, "another quest - nobody");
	}
	
	private static void drops()
	{
		// Run 12.12, quest 162: bones from 20463 / 20464 / 20504, skulls from 20033 / 20345 / 20371; the plan names all six for both.
		final Set<Integer> mobs = Set.of(20033, 20345, 20371, 20463, 20464, 20504);
		final List<AiQuestPlan.Need> needs = List.of(new AiQuestPlan.Need(1158, 10, "Bone Fragment"), new AiQuestPlan.Need(1159, 3, "Elf Skull"));
		final Map<Integer, Set<Integer>> known = new HashMap<>();
		final Map<Integer, Integer> bag = new HashMap<>();
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known) == mobs, "nothing learned - every monster of the step");
		known.put(1158, Set.of(20463, 20464, 20504));
		bag.put(1158, 4);
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known) == mobs, "bones still missing - the skeletons stay");
		bag.put(1158, 10);
		final Set<Integer> left = AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known);
		check(left.equals(Set.of(20033, 20345, 20371)), "bones in full - only the monsters not known for bones: " + left);
		known.put(1159, Set.of(20033));
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known).equals(Set.of(20033, 20345, 20371)), "a skull monster known and wanted stays, the unknown ones too");
		bag.put(1159, 3);
		known.put(1159, Set.of(20033, 20345, 20371));
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known) == mobs, "everything in full - the step's own list (nothing left out would mean nothing to hunt)");
		known.put(1158, Set.of(20463, 20464, 20504, 20033));
		bag.put(1159, 0);
		bag.put(1158, 10);
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known).contains(20033), "a monster that gives both items stays while one is missing");
		AiQuestWork.learn(991_158, 20464);
		AiQuestWork.learn(991_158, 20463);
		check(AiQuestWork.droppers(991_158).equals(Set.of(20463, 20464)), "learned sources are kept by item");
		check(AiQuestWork.droppers(991_159).isEmpty(), "nothing learned for another item");
	}
	
	private static void spots()
	{
		final int[][] skeletons =
		{
			{24324, 76292, -4096, 3},
			{24099, 78901, -4096, 2},
			{25802, 81520, -4096, 2},
			{24177, 80545, -4096, 2},
			{22885, 79118, -4096, 2},
			{24400, 76300, -4096, 1},
			{23000, 77000, -4096, 1}
		};
		final int[][] horrors =
		{
			{18000, 76000, -4200, 2},
			{14000, 77000, -4200, 2}
		};
		final int[] anchor = {24324, 76292};
		final int[][] s = AiQuestWork.spots(List.of(skeletons, horrors), anchor);
		check(s.length == AiQuestWork.SPOTS_MAX, "six spots: " + s.length);
		boolean horror = false;
		for (int[] p : s)
		{
			horror |= p[0] <= 18000;
		}
		check(horror, "run 12.12, quest 162: a far monster kind gets a spot although six nearer points of another kind exist");
		check((s[0][0] == 24324) && (s[1][0] == 18000), "round robin: the nearest of each kind first");
		boolean apart = true;
		for (int i = 0; i < s.length; i++)
		{
			for (int j = i + 1; j < s.length; j++)
			{
				apart &= Math.hypot(s[i][0] - s[j][0], s[i][1] - s[j][1]) > AiQuestWork.SPOTS_GAP;
			}
		}
		check(apart, "spots are more than " + AiQuestWork.SPOTS_GAP + " apart");
		check(AiQuestWork.spots(List.of(), anchor).length == 0, "no spawns - no spots");
		final int[][] one = AiQuestWork.spots(List.<int[][]> of(new int[][] {{8837, 78441, -3727, 1}}), null);
		check((one.length == 1) && (one[0][2] == -3727), "a single spawn (Kirunak) is the only spot, with its height");
		final int[][] near = AiQuestWork.spots(List.<int[][]> of(new int[][] {{0, 0, 0, 1}, {100, 0, 0, 1}, {5000, 0, 0, 1}}), new int[] {0, 0});
		check(near.length == 2, "two points 100 apart are one spot: " + near.length);
	}
	
	private static void probe()
	{
		final AiQuestWork.Probe p = new AiQuestWork.Probe();
		final Map<Integer, Integer> kills = new HashMap<>();
		final List<Integer> mobs = List.of(20466, 20019, 20047);
		long now = 1_000_000L;
		long sig = 100;
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 20466, "the first monster kind of the script");
		check(p.mob() == 20466, "it is hunted now");
		kills.put(20466, 5);
		check(p.tick(sig, 5, false, now += 60_000) == AiQuestWork.ProbeStep.HUNT, "5 kills, nothing yet - goes on");
		kills.put(20466, AiQuestWork.PROBE_KILLS);
		check(p.tick(sig, AiQuestWork.PROBE_KILLS, false, now += 60_000) == AiQuestWork.ProbeStep.NEXT, "12 kills gave nothing - the next kind");
		check(p.mob() == 0, "nothing hunted between the kinds");
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 20019, "the second kind");
		check(p.tick(sig + 1, 2, false, now += 30_000) == AiQuestWork.ProbeStep.HUNT, "an item came after 2 kills - goes on with this kind");
		check(p.tick(sig + 2, 4, false, now += 30_000) == AiQuestWork.ProbeStep.HUNT, "another item - goes on");
		check(p.tick(sig + 2, 4 + AiQuestWork.PROBE_KILLS - 1, false, now += 30_000) == AiQuestWork.ProbeStep.HUNT, "11 kills since the last item - still on");
		check(p.tick(sig + 2, 4 + AiQuestWork.PROBE_KILLS, false, now += 30_000) == AiQuestWork.ProbeStep.ASK, "the kind stopped giving - the NPCs are asked again");
		sig += 2;
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 20047, "nothing changed at the NPCs - the third kind");
		check(p.tick(sig, 0, true, now += 1000) == AiQuestWork.ProbeStep.NEXT, "a kind that cannot be reached - the next");
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 0, "every kind tried, nothing changed - the probe ends (the quest is a dead end)");
		check(p.begin(mobs, sig + 5, id -> kills.getOrDefault(id, 0), now) == 20466, "an NPC changed the items - every kind may be tried again");
		check(p.tick(sig + 5, kills.get(20466), false, now + AiQuestWork.PROBE_IDLE_MS + 1) == AiQuestWork.ProbeStep.NEXT, "no kill of the kind for 12 min - the next");
		final AiQuestWork.Probe q = new AiQuestWork.Probe();
		q.begin(List.of(1), 0, id -> 0, 0);
		long s2 = 0;
		AiQuestWork.ProbeStep last = AiQuestWork.ProbeStep.HUNT;
		int k = 0;
		while ((last == AiQuestWork.ProbeStep.HUNT) && (k < 200))
		{
			k++;
			last = q.tick(++s2, k, false, k * 1000L); // An item with every kill, without an end.
		}
		check((last == AiQuestWork.ProbeStep.ASK) && (k == AiQuestWork.PROBE_KILLS_MAX), "a kind that gives an item with every kill: the NPCs are asked after " + AiQuestWork.PROBE_KILLS_MAX + " kills (" + k + ")");
		q.reset();
		check((q.mob() == 0) && !q.tried(1), "a new cond forgets the probe");
		check(new AiQuestWork.Probe().begin(List.of(), 0, id -> 0, 0) == 0, "a quest without monsters - no probe");
	}
	
	private static void pause()
	{
		final long began = 5_000_000L;
		check(AiQuestWork.PAUSE_MAX_MS == (30 * 60_000L), "owner quiz 12.12: 30 min");
		check(AiQuestWork.PAUSE_MAX_LEVELS == 2, "owner quiz 12.12: +2 levels");
		check(AiQuestWork.pauseUntil(began + (359 * 60_000L), began) == (began + (30 * 60_000L)), "run 12.12, Merdrin: a pause of 359 min becomes 30");
		check(AiQuestWork.pauseUntil(began + (25 * 60_000L), began) == (began + (25 * 60_000L)), "a pause of 25 min stays 25");
		check(AiQuestWork.pauseUntil(began + (50 * 60_000L), began) == AiQuestWork.pauseUntil(began + (180 * 60_000L), began), "one more death while it lasts does not make it longer");
		check(AiQuestWork.pauseLevel(16, 12) == 14, "run 12.12: 'until Lv 16' at Lv 12 becomes Lv 14");
		check(AiQuestWork.pauseLevel(13, 12) == 13, "'until the next level' stays");
	}
	
	private static void fetchers()
	{
		check(AiCursed.FETCHERS == 3, "owner quiz 12.12: three");
		final double[] d = {9000, -1, 1200, 40_000, 300, -1, 7000};
		check(AiCursed.pickFetchers(d, 0).equals(List.of(4, 2, 6)), "the three nearest that fit: " + AiCursed.pickFetchers(d, 0));
		check(AiCursed.pickFetchers(d, 2).equals(List.of(4)), "two are on the way - one more");
		check(AiCursed.pickFetchers(d, 3).isEmpty(), "three are on the way - nobody else");
		check(AiCursed.pickFetchers(new double[] {-1, -1}, 0).isEmpty(), "nobody fits - nobody goes");
		check(AiCursed.pickFetchers(new double[] {50_000}, 0).equals(List.of(0)), "the only one that fits goes from anywhere");
	}
	
	private static void floors()
	{
		// Owner report 12.12: Kirunak stands at 8837,78441,-3727, the bots were 1 000 above it "inside the zone".
		final AiData.Zone z = new AiData.Zone(-1164, "Blood Fiend", 8837, 78441, -3727, 2000, 1, 30, 20, 0, 0, "", new int[][] {{8837, 78441, -3727, 1}});
		check(!z.near(8900, 78500, -2700, 2000), "1 000 above the monster is not 'arrived'");
		check(z.near(8900, 78500, -3700, 2000), "the monster's floor is 'arrived'");
		check(z.near(8900, 78500, -3727 + AiData.Zone.FLOOR_GAP, 2000), "within the floor gap - arrived");
		check(!z.near(8900, 78500, -3727 + AiData.Zone.FLOOR_GAP + 1, 2000), "over the floor gap - not arrived");
		check(!z.near(8837 + 2500, 78441, -3727, 2000), "out of range on the same floor - not arrived");
	}
	
	private static void journey()
	{
		// Run 12.12, quest 260: the bot at 46942,50889 was sent "to Talking Island and back" to land at 46890,51531.
		check(AiJourney.roundTrip(46942, 50889, -2980, 46890, 51531, -2976), "a teleport that lands 644 from the bot is a round trip");
		check(!AiJourney.roundTrip(46942, 50889, -2980, -84141, 244623, -3729), "a teleport to another town is a way");
		check(!AiJourney.roundTrip(46942, 50889, -2980, 46942, 50889 + AiJourney.ROUND_TRIP + 1, -2980), "just over the range - a way");
		check(!AiJourney.roundTrip(46942, 50889, -2980, 46890, 51531, -5000), "the same x / y on another floor (a dungeon under the town) - a way");
	}
	
	private static void pet()
	{
		check(AiHunt.PET_FIRST_MS == 4000, "owner quiz 12.12: 4 s");
		check(AiHunt.petFirstWait(0, false), "a new monster: the owner waits for the pet");
		check(AiHunt.petFirstWait(3999, false), "3.9 s, the monster still idle - waits");
		check(!AiHunt.petFirstWait(4000, false), "4 s passed - the owner starts");
		check(!AiHunt.petFirstWait(500, true), "the monster fights already (hit the pet / lost HP / is on somebody) - the owner starts");
		// The monster at (0, 0), the pet at (100, 0): behind the pet is (300, 0).
		final double[] spot = AiTactics.behindPet(0, 50, 100, 0, 0, 0);
		check((spot != null) && (Math.abs(spot[0] - 300) < 0.001) && (Math.abs(spot[1]) < 0.001), "the point behind the pet, on the line from the monster");
		check(AiTactics.behindPet(290, 20, 100, 0, 0, 0) == null, "the owner is behind the pet already - no step");
		check(AiTactics.behindPet(0, 50, 100, 0, 100, 0) == null, "the monster stands on the pet - no step");
		final double[] diag = AiTactics.behindPet(0, 0, 100, 100, 0, 0);
		check((diag != null) && (Math.abs(Math.hypot(diag[0] - 100, diag[1] - 100) - AiTactics.BEHIND_PET) < 0.001), "the step is " + AiTactics.BEHIND_PET + " behind the pet on any line");
	}
}
