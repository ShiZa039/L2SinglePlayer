/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): what a bot of the dungeon lab does - stands, obeys commands given by hand (Claude or the owner), hunts a
 * room, clears room after room, pulls a train to its group.
 * Body file: core calls are allowed here (the world around a bot, its fight).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * The driver (ARCHITECTURE 18zzzzg; family {@link AiDungeonLab}). The fight itself is the bot's usual one (AiHunt: the search, the
 * assist, the rest, the core's autoplay with the class rotation) - the lab only says where: a room and its leash
 * ({@link AiHunt#labRoom}), and walks the bot between the rooms itself (by the geodata, never by the roads of the world).
 * <ul>
 * <li>{@code HOLD}, {@code MANUAL}, a group that is not started: the bot stands; hit - it fights the ones that hit it, nothing else.</li>
 * <li>A command given by hand ({@link #order}) comes before the behaviour of the group while it runs.</li>
 * <li>{@code ROOM}: the first room of the group. {@code SWEEP}: the room is idle for {@code emptySec} - the next one.</li>
 * <li>{@code TRAIN}: the puller walks to the next room without fighting until {@code trainSize} monsters are on it (or its HP is
 * below {@code pullerHp}, or {@code trainSec} passed, or it reached the room), runs back to the first room, where the group waits
 * and takes only what comes inside its leash; after the fight - a rest to {@code waitHp} / {@code waitMp}, then again.</li>
 * </ul>
 * Every change of a group's phase is a line of the timeline with its numbers.
 */
final class AiDungeonLabDrive
{
	/** A room is "reached" this close to its point when walking to it. */
	static final int ARRIVE = 150;
	/** Farther than this from the room's point the usual hunt would travel by the roads - the lab fights back and walks itself. */
	static final int HUNT_REACH = 2_300;
	/** Farther than this from its room a bot is not in the dungeon any more (it read a scroll): it stands, no walk across the world. */
	static final int OUT_OF_PLACE = 15_000;
	/** A train: the puller stands in the pulled room this long before it turns back with whatever it has (ms). */
	static final long PULL_STAND_MS = 3_000;
	/** A train: the fight is over when nothing was on anybody for this long (ms). */
	static final long FIGHT_QUIET_MS = 3_000;
	/** The most commands of one order. */
	static final int ORDER_MAX = 20;
	/** A raid fight: a member farther than this from the boss walks up to it first; it stops this close. */
	static final int RAID_REACH = 900;
	static final int RAID_STOP = 700;
	/** A raid fight: farther than this from the boss the member is not in the fight (it stands). */
	static final int RAID_FAR = 6_000;

	private AiDungeonLabDrive()
	{
	}

	// ---------------------------------------------------------------- commands by hand

	/**
	 * Commands to one bot (AiAgentRun's language: go, attack, skill, use, say, look...), instead of what it was doing by hand.
	 * @param by who gives them ("Claude", the GM's name)
	 * @return {@code null}, or why not
	 */
	static String order(String name, List<String> cmds, String by)
	{
		if (!AiDungeonLab.is(name))
		{
			return name + " is not a bot of the dungeon lab";
		}
		final AiBot bot = AiDungeonLab.botOf(name);
		if (bot == null)
		{
			return name + " is not in the world";
		}
		if (cmds.size() > ORDER_MAX)
		{
			return "at most " + ORDER_MAX + " commands at once";
		}
		final AiDungeonLab.Live live = AiDungeonLab.live(name);
		AiAgentRun run = live.run;
		if ((run == null) || (run.bot != bot))
		{
			live.run = run = new AiAgentRun(bot, by, "", 0, AiAgentRun.Right.LAB);
		}
		synchronized (run)
		{
			run.order(new ArrayList<>(cmds));
		}
		AiDungeonLabLog.add("CMD", bot.getName(), by + " orders: " + (cmds.isEmpty() ? "(drop everything)" : String.join("; ", cmds)), bot.getPlayer().getX(), bot.getPlayer().getY(), bot.getPlayer().getZ());
		return null;
	}

	/** The lab's pulse: the commands given by hand go on, their outcomes go to the timeline. */
	static void pump(AiBot bot, Player p, AiDungeonLab.Live live)
	{
		final AiAgentRun run = live.run;
		if (run == null)
		{
			return;
		}
		final List<String> done;
		synchronized (run)
		{
			if (!run.idle())
			{
				run.pump();
			}
			done = run.take();
		}
		for (String line : done)
		{
			AiDungeonLabLog.add("CMD", bot.getName(), "done: " + line, p.getX(), p.getY(), p.getZ());
		}
	}

	private static boolean byHand(AiDungeonLab.Live live)
	{
		final AiAgentRun run = live.run;
		if (run == null)
		{
			return false;
		}
		synchronized (run)
		{
			return !run.idle() && run.holds();
		}
	}

	// ---------------------------------------------------------------- the bot's tick

	/** AiBot.tick of a lab bot (every 3 s): nothing but the lab leads it. */
	static void botTick(AiBot bot, Player me)
	{
		final AiDungeonLabState.Spec spec = AiDungeonLabState.bot(bot.getName());
		if ((spec == null) || me.isDead())
		{
			return;
		}
		final AiDungeonLab.Live live = AiDungeonLab.live(bot.getName());
		if (byHand(live))
		{
			return;
		}
		final AiDungeonLabState.Group g = AiDungeonLabState.group(spec.group());
		final Npc raid = (g != null) && AiDungeonLab.started(g.id) ? AiDungeonLab.raidFight(g.id) : null;
		if (raid != null)
		{
			raid(bot, me, live, g.id, raid); // ADR-0144: the owner's "В бой" comes before the behaviour of the group.
			return;
		}
		if ((g == null) || !AiDungeonLab.started(g.id) || (g.mode == AiDungeonLabState.Mode.HOLD) || (g.mode == AiDungeonLabState.Mode.MANUAL))
		{
			stand(bot, me, live);
			return;
		}
		bot.getHunt().labStay(g.param("flee") == 0);
		switch (g.mode)
		{
			case ROOM -> room(bot, me, live, g, roomOf(g, 0), false);
			case SWEEP -> room(bot, me, live, g, roomOf(g, g.roomAt), false);
			case TRAIN -> train(bot, me, live, g);
			default -> stand(bot, me, live);
		}
	}

	/** The n-th room of the group's list; without rooms - its start point as a room. */
	static AiDungeonLabState.Room roomOf(AiDungeonLabState.Group g, int n)
	{
		if (g.rooms.isEmpty())
		{
			return (g.start[0] == 0) && (g.start[1] == 0) ? null : new AiDungeonLabState.Room("start", g.dungeon, "start of group " + g.id, g.start[0], g.start[1], g.start[2], 700, "", "");
		}
		return AiDungeonLabState.room(g.rooms.get(Math.max(0, Math.min(g.rooms.size() - 1, n))));
	}

	static int leashOf(AiDungeonLabState.Group g, AiDungeonLabState.Room r)
	{
		return g.param("radius") > 0 ? g.param("radius") : r.radius();
	}

	private static void note(AiBot bot, AiDungeonLab.Live live, String note)
	{
		if (!note.equals(live.note))
		{
			live.note = note;
			final Player p = bot.getPlayer();
			AiDungeonLabLog.add("SYS", bot.getName(), note, p.getX(), p.getY(), p.getZ());
		}
	}

	/** Stands; hit - fights those that hit it and nothing else (the leash of one unit lets no other monster in); never runs away. */
	private static void stand(AiBot bot, Player me, AiDungeonLab.Live live)
	{
		final AiHunt hunt = bot.getHunt();
		hunt.labStay(true);
		if (bot.isUnderAttack())
		{
			hunt.labRoom("stands", me.getX(), me.getY(), me.getZ(), 1, false);
			bot.fightBack();
			note(bot, live, "stands; hit - fights back");
			return;
		}
		if (me.isAutoPlaying())
		{
			bot.stopHunting();
		}
		note(bot, live, "stands");
	}

	/**
	 * ADR-0144 (first raid run 27.12: by commands alone nobody healed, nobody resurrected, the damage spread): the group fights the
	 * boss itself. No fight of its own is written here - the target is the raid's (AiRaid.labTarget), the fight is AiCombat's: its
	 * decision heals, buffs, resurrects and uses the class's skills. The lab only walks a far member up and keeps the target.
	 */
	private static void raid(AiBot bot, Player me, AiDungeonLab.Live live, int group, Npc boss)
	{
		if (boss.isDead() || !boss.isSpawned())
		{
			AiDungeonLab.raidOver(group, boss);
			stand(bot, me, live);
			return;
		}
		final double d = me.calculateDistance3D(boss);
		if (d > RAID_FAR)
		{
			stand(bot, me, live);
			note(bot, live, "raid: " + (int) d + " away from " + boss.getName() + " - stands");
			return;
		}
		bot.getHunt().labStay(true);
		final AiCombat combat = bot.getCombat();
		if (combat.isFleeing())
		{
			return;
		}
		if (AiDungeonLab.raidBuffing(group))
		{
			// Owner 27.12: "everybody must have every buff; a buff on reuse is waited for, not skipped" - the fight starts after it.
			if (combat.isFighting() || bot.isUnderAttack())
			{
				AiDungeonLab.raidBuffed(group, "the squad was attacked before the buffs were complete");
			}
			else
			{
				final AiBuffs.Cast mine = AiBuffs.nextPartyBuff(me, false);
				if (mine != null)
				{
					combat.castBuff(me, mine.target(), mine.skill());
				}
				final String owed = owed(group);
				if ((owed != null) && !AiDungeonLab.raidBuffLate(group))
				{
					note(bot, live, "raid: buffs before the fight - " + owed);
					return;
				}
				AiDungeonLab.raidBuffed(group, owed);
			}
		}
		// Owner 27.12: "a mage's hit landed before the warriors took the boss - wait until the tank or the destroyer holds it".
		if (!AiDungeonLab.front(me) && !combat.isFighting() && !bot.isUnderAttack() && frontWaited(group, boss))
		{
			note(bot, live, "raid: waits for the front line to take " + boss.getName());
			return;
		}
		// The front line opens on the boss itself: it must be on them before anybody touches its guards.
		final Creature target = AiDungeonLab.front(me) && !(AiBot.victimOf(boss) instanceof Player) ? boss : AiRaid.labTarget(me, boss);
		if (!combat.isFighting() && (d > RAID_REACH))
		{
			bot.go(boss.getX(), boss.getY(), boss.getZ(), RAID_STOP, "лаборатория рейдов: подходит к " + boss.getName());
			note(bot, live, "raid: walks up to " + boss.getName());
			return;
		}
		// A healer or a buffer keeps its own targets (its allies) while it fights "at" the boss - only its fight is started.
		if (!combat.isFighting() || (!AiGroup.isSupport(me) && (me.getTarget() != target)))
		{
			combat.engage(target, "лаборатория рейдов: бьёт " + target.getName());
		}
		note(bot, live, "raid: on " + target.getName() + (target == boss ? "" : " (a guard of " + boss.getName() + ")"));
	}

	/** The others wait for the front line at most this long - then they fight anyway (the timeline says so). */
	static final long RAID_FRONT_MS = 20_000;
	/** Group -> since when its back line waits for the front line; set at the first wait of a fight, dropped by a new "В бой". */
	private static final java.util.Map<Integer, Long> RAID_OPEN = new java.util.concurrent.ConcurrentHashMap<>();

	/** A new ordered fight of the group: the wait for the front line starts anew. */
	static void raidOpens(int group)
	{
		RAID_OPEN.remove(group);
	}

	/**
	 * @return the back line still waits: a front fighter of the group is alive near, the boss is on none of them yet, the time is not
	 *         out; a boss that is already on somebody else is not waited for (the fight is on)
	 */
	private static boolean frontWaited(int group, Npc boss)
	{
		final Creature victim = AiBot.victimOf(boss);
		if (victim != null)
		{
			return false; // On the front line - go; on somebody else - too late to wait.
		}
		boolean front = false;
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(group))
		{
			final AiBot other = AiDungeonLab.botOf(s.name());
			final Player p = other == null ? null : other.getPlayer();
			front |= (p != null) && !p.isDead() && AiDungeonLab.front(p) && (p.calculateDistance3D(boss) <= RAID_FAR);
		}
		if (!front)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Long since = RAID_OPEN.putIfAbsent(group, now);
		if ((since != null) && ((now - since) > RAID_FRONT_MS))
		{
			if (RAID_OPEN.replace(group, since, Long.MIN_VALUE / 2))
			{
				AiDungeonLabLog.add("RAID", "group " + group, "the front line did not take " + boss.getName() + " in " + (RAID_FRONT_MS / 1000) + " s - everybody fights");
			}
			return false;
		}
		return true;
	}

	/** @return the first buff a bot of the group still owes a party member near it ("Shield on X (from Y)"), {@code null} - none */
	private static String owed(int group)
	{
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(group))
		{
			final AiBot other = AiDungeonLab.botOf(s.name());
			final Player p = other == null ? null : other.getPlayer();
			final AiBuffs.Cast c = AiBuffs.owedPartyBuff(p);
			if (c != null)
			{
				return c.skill().getName() + " on " + c.target().getName() + " (from " + p.getName() + ")";
			}
		}
		return null;
	}

	/** Hunts a room: walks to it when far and free, fights inside its leash. */
	private static void room(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g, AiDungeonLabState.Room r, boolean strict)
	{
		if (r == null)
		{
			stand(bot, me, live);
			note(bot, live, "no room and no start point of the group - stands");
			return;
		}
		final int leash = leashOf(g, r);
		final double d = Math.hypot(me.getX() - r.x(), me.getY() - r.y());
		final boolean pressed = bot.isUnderAttack();
		if (d > OUT_OF_PLACE)
		{
			stand(bot, me, live);
			note(bot, live, "is " + (int) d + " away from the room " + r.id() + " (escaped to a town?) - stands until the owner's reset");
			return;
		}
		Player front = null;
		if (me.isInParty() && AiGroup.isMystic(me) && (g.mode != AiDungeonLabState.Mode.TRAIN)) // A train: the back line holds the camp.
		{
			// Instruction 2 (owner 26.12, confirmed "да 2"): with a melee fighter in the party the mages and the healer take no new monster
			// themselves - a leash of 0 leaves them only the monsters that already fight the party (the fighter struck first).
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && !AiGroup.isMystic(mate) && AiDungeonLab.is(mate.getName()) && (me.calculateDistance2D(mate) <= 3000))
				{
					front = mate;
					break;
				}
			}
		}
		AiDungeonLabState.Room use = r;
		if ((front == null) && (g.mode == AiDungeonLabState.Mode.SWEEP) && (d > Math.max(leash, 300)) && !pressed)
		{
			// Owner 26.12 ("missed a room again"): a room of the group's list passed on the way is cleared before the walk goes on.
			for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 900))
			{
				if (m.isAlikeDead() || m.isRaid() || (Math.abs(m.getZ() - me.getZ()) > 300))
				{
					continue;
				}
				for (String id : g.rooms)
				{
					final AiDungeonLabState.Room o = AiDungeonLabState.room(id);
					if ((o != null) && !o.id().equals(r.id()) && (Math.hypot(m.getX() - o.x(), m.getY() - o.y()) <= o.radius()))
					{
						use = o;
						break;
					}
				}
				if (use != r)
				{
					break;
				}
			}
		}
		bot.getHunt().labRoom(use.name(), use.x(), use.y(), use.z(), use == r ? leash : use.radius(), strict);
		if (front != null)
		{
			bot.getHunt().labRoom(use.name(), use.x(), use.y(), use.z(), 0, strict);
		}
		if (!pressed && !strict && me.isInParty())
		{
			// Owner 26.12 ("the mages have just left the dwarf"): nobody walks on while a party member near has monsters on it.
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && (me.calculateDistance2D(mate) <= 3000) && (onIt(mate) > 0))
				{
					note(bot, live, "helps " + mate.getName() + " with monsters on it");
					bot.huntTick();
					return;
				}
			}
		}
		if (front != null)
		{
			// Instruction 2: the back line goes where the fighter goes - to the next room, to a room on the way - and fights what is on the party.
			if (!pressed && (me.calculateDistance2D(front) > 350))
			{
				walk(bot, me, live, front.getX(), front.getY(), front.getZ(), "behind " + front.getName());
				return;
			}
			note(bot, live, "behind " + front.getName() + ": only the monsters on the party");
			bot.huntTick();
			return;
		}
		if (use != r)
		{
			note(bot, live, "clears the room " + use.id() + " on the way to " + r.id());
			bot.huntTick();
			return;
		}
		if ((d > Math.max(leash, 300)) && !pressed)
		{
			// Owner 26.12 ("the dwarf left the loot and ran"): the drop lying near is picked up before the walk to the next room.
			if (!AiBag.lowRoom(me) && !me.isSitting())
			{
				for (org.l2jmobius.gameserver.entity.item.instance.Item i : World.getVisibleObjectsInRange(me, org.l2jmobius.gameserver.entity.item.instance.Item.class, 500))
				{
					if (i.isSpawned() && AiPkDrop.free(i, me) && AiCursed.mayLoot(me, i) && org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), i.getX(), i.getY(), i.getZ(), me.getInstanceId()))
					{
						if (me.calculateDistance2D(i) > 20)
						{
							me.getAI().setIntentionMoveTo(i);
						}
						else
						{
							me.doPickupItem(i);
						}
						note(bot, live, "picks the drop up before the walk to the room " + r.id());
						return;
					}
				}
			}
			walk(bot, me, live, r.x(), r.y(), r.z(), "to the room " + r.id());
			return;
		}
		if (d > HUNT_REACH)
		{
			bot.fightBack(); // Far from the room with monsters on it: these first, the walk after them.
			note(bot, live, "far from the room " + r.id() + " with monsters on it - fights them first");
			return;
		}
		note(bot, live, "hunts the room " + r.id() + " (leash " + leash + ")");
		bot.huntTick();
	}

	private static void walk(AiBot bot, Player me, AiDungeonLab.Live live, int x, int y, int z, String what)
	{
		if (me.isAutoPlaying())
		{
			bot.stopHunting();
		}
		final AiMove.Result res = bot.getMove().go(x, y, z, ARRIVE, "dungeon lab: " + what);
		note(bot, live, res == AiMove.Result.BLOCKED ? "NO WAY " + what + " from here" : "walks " + what);
	}

	/** A train: the puller walks out and back without fighting; everybody else (and the puller between the pulls) holds the first room. */
	private static void train(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g)
	{
		final AiDungeonLabState.Room camp = roomOf(g, 0);
		final boolean puller = bot.getName().equalsIgnoreCase(g.puller);
		if (puller && ("PULL".equals(g.phase) || "BACK".equals(g.phase)) && (camp != null))
		{
			final AiDungeonLabState.Room to = "PULL".equals(g.phase) ? roomOf(g, g.roomAt) : camp;
			if (to != null)
			{
				boolean near = false;
				Monster far = null;
				if ("PULL".equals(g.phase))
				{
					// Owner 26.12 ("it takes the centre and the left side only"): the puller goes to the nearest live monster of the room, not to
					// the room's centre - a monster in a far corner is not within a hit's reach of the centre.
					double best = Double.MAX_VALUE;
					for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 3000))
					{
						if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - me.getZ()) < 300) && (Math.hypot(m.getX() - to.x(), m.getY() - to.y()) <= (leashOf(g, to) + 200)) && (me.calculateDistance2D(m) < best))
						{
							best = me.calculateDistance2D(m);
							far = m;
						}
					}
					// A monster behind a wall is near by the ruler only: the hit is ordered when the straight way to it is free, until then the
					// puller walks by the path (the order to attack walks straight and stood at the wall).
					near = (far != null) && (best <= 600) && org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), far.getX(), far.getY(), far.getZ(), me.getInstanceId());
				}
				if (!near && (far != null))
				{
					bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), leashOf(g, camp), true);
					walk(bot, me, live, far.getX(), far.getY(), far.getZ(), "to the nearest monster of the room " + to.id());
					return;
				}
				if (near)
				{
					// Owner 26.12 ("it ran back with nothing on it"): a monster that does not attack by itself is taken by a hit - inside the
					// pulled room the puller picks one as a hunter does; the group's tick turns it back as soon as enough are on it.
					bot.getHunt().labRoom(to.name(), to.x(), to.y(), to.z(), leashOf(g, to), true);
					final int on = onIt(me);
					if (on > 0)
					{
						// Owner 26.12 ("two or three on it, no more"): with one on it and fewer than trainSize the puller hits one more monster that
						// stands near and is not on it yet; nobody near - it turns back with what it has, it does not fight in the room.
						Monster more = null;
						double best = 500;
						for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 500))
						{
							if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - me.getZ()) < 300) && !AiBot.onMe(m, me) && (me.calculateDistance2D(m) < best) && org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), m.getX(), m.getY(), m.getZ(), me.getInstanceId()))
							{
								best = me.calculateDistance2D(m);
								more = m;
							}
						}
						if ((more == null) || (on >= g.param("trainSize")))
						{
							phase(g, g.roomAt, "BACK", System.currentTimeMillis(), on + " on it, " + (more == null ? "no other monster near" : "enough"), me);
							walk(bot, me, live, camp.x(), camp.y(), camp.z(), "back to the group with the train");
							return;
						}
						if (me.isAutoPlaying())
						{
							bot.stopHunting();
						}
						bot.attack(more);
						note(bot, live, "takes one more monster of the room " + to.id() + " (" + on + " on it)");
						return;
					}
					// The first hit is the puller's own order, not the hunt's choice: the hunt has its reasons to pass a monster by (somebody's
					// claim, its level, its place) and the puller then stood before it for the whole trainSec.
					if (me.isAutoPlaying())
					{
						bot.stopHunting();
					}
					if (me.getTarget() != far)
					{
						bot.attack(far);
					}
					else
					{
						me.getAI().setIntentionAttack(far);
					}
					note(bot, live, "takes a monster of the room " + to.id() + " by a hit");
					return;
				}
				bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), leashOf(g, camp), true);
				walk(bot, me, live, to.x(), to.y(), to.z(), "PULL".equals(g.phase) ? "to pull the room " + to.id() : "back to the group with the train");
				return;
			}
		}
		if (!puller && "FIGHT".equals(g.phase) && (camp != null) && me.isInParty() && !bot.isUnderAttack())
		{
			// Owner 26.12 ("the cleric stood and did not help"): a corridor has corners - the back line took a target and dropped it, the
			// monster was out of its sight. It walks up to the party member that has monsters on it and fights from beside it.
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && (onIt(mate) > 0) && (me.calculateDistance2D(mate) > 250) && (me.calculateDistance2D(mate) <= 3000))
				{
					bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), leashOf(g, camp), false);
					// Owner 26.12 ("they stand inside each other, I cannot pick one"): it stops 150 short of the mate, on its own side.
					final double far = me.calculateDistance2D(mate);
					walk(bot, me, live, mate.getX() + (int) (((me.getX() - mate.getX()) * 150) / far), mate.getY() + (int) (((me.getY() - mate.getY()) * 150) / far), mate.getZ(), "up to " + mate.getName() + " who fights");
					return;
				}
			}
		}
		room(bot, me, live, g, camp, !"FIGHT".equals(g.phase)); // The fight at the camp: whatever came on the party, a caster that stopped short too.
	}

	// ---------------------------------------------------------------- the group's tick (the lab's pulse)

	private static List<AiBot> alive(AiDungeonLabState.Group g)
	{
		final List<AiBot> out = new ArrayList<>();
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(g.id))
		{
			final AiBot bot = AiDungeonLab.botOf(s.name());
			if ((bot != null) && !bot.getPlayer().isDead())
			{
				out.add(bot);
			}
		}
		return out;
	}

	private static int onIt(Player p)
	{
		return World.getVisibleObjectsInRange(p, Monster.class, AiDungeonLab.ON_ME_RANGE, m -> AiBot.onMe(m, p)).size();
	}

	/** Nobody of them has a monster on it and nobody holds a live monster in its target. */
	private static boolean idle(List<AiBot> bots)
	{
		for (AiBot b : bots)
		{
			final Player p = b.getPlayer();
			if ((onIt(p) > 0) || ((p.getTarget() instanceof Monster m) && !m.isAlikeDead() && p.isInCombat()))
			{
				return false;
			}
		}
		return true;
	}

	/** A started group, every {@value AiDungeonLab#TICK_MS} ms: when to go to the next room, the phases of a train. */
	static void groupTick(AiDungeonLabState.Group g, long now)
	{
		final List<AiBot> bots = alive(g);
		if (bots.isEmpty())
		{
			return;
		}
		if (g.mode == AiDungeonLabState.Mode.SWEEP)
		{
			sweep(g, bots, now);
		}
		else if (g.mode == AiDungeonLabState.Mode.TRAIN)
		{
			trainTick(g, bots, now);
		}
	}

	private static void sweep(AiDungeonLabState.Group g, List<AiBot> bots, long now)
	{
		final AiDungeonLabState.Room r = roomOf(g, g.roomAt);
		if ((r == null) || (g.rooms.size() < 2))
		{
			return;
		}
		final int leash = leashOf(g, r);
		boolean there = false;
		for (AiBot b : bots)
		{
			there |= Math.hypot(b.getPlayer().getX() - r.x(), b.getPlayer().getY() - r.y()) <= (leash + 300);
		}
		// Owner 26.12 ("ran past a whole room of monsters"): a room is done only when no live monster stands inside its leash.
		if (there)
		{
			for (Monster m : World.getVisibleObjectsInRange(bots.get(0).getPlayer(), Monster.class, 5000))
			{
				if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - r.z()) < 400) && (Math.hypot(m.getX() - r.x(), m.getY() - r.y()) <= leash))
				{
					there = false;
					break;
				}
			}
		}
		if (!there || !idle(bots))
		{
			if (g.emptySince != 0)
			{
				AiDungeonLabState.progress(g.id, g.roomAt, 0, g.phase, g.phaseSince);
			}
			return;
		}
		if (g.emptySince == 0)
		{
			AiDungeonLabState.progress(g.id, g.roomAt, now, g.phase, g.phaseSince);
			return;
		}
		if ((now - g.emptySince) >= (g.param("emptySec") * 1000L))
		{
			final int next = (g.roomAt + 1) % g.rooms.size();
			AiDungeonLabState.progress(g.id, next, 0, g.phase, g.phaseSince);
			AiDungeonLabLog.add("SYS", "group " + g.id, "SWEEP: the room " + r.id() + " is idle for " + g.param("emptySec") + " s - to the room " + g.rooms.get(next), r.x(), r.y(), r.z());
		}
	}

	private static void phase(AiDungeonLabState.Group g, int roomAt, String phase, long now, String why, Player at)
	{
		AiDungeonLabState.progress(g.id, roomAt, 0, phase, now);
		AiDungeonLabLog.add("SYS", "group " + g.id, "TRAIN: " + (g.phase.isEmpty() ? "-" : g.phase) + " -> " + phase + ": " + why, at == null ? 0 : at.getX(), at == null ? 0 : at.getY(), at == null ? 0 : at.getZ());
	}

	private static void trainTick(AiDungeonLabState.Group g, List<AiBot> bots, long now)
	{
		final AiDungeonLabState.Room camp = roomOf(g, 0);
		if ((camp == null) || (g.rooms.size() < 2))
		{
			return;
		}
		AiBot puller = null;
		for (AiBot b : bots)
		{
			if (b.getName().equalsIgnoreCase(g.puller))
			{
				puller = b;
			}
		}
		if (puller == null)
		{
			if (!"DOWN".equals(g.phase))
			{
				phase(g, g.roomAt, "DOWN", now, "the puller " + g.puller + " is dead or gone - the group holds its room", null);
			}
			return;
		}
		final Player pp = puller.getPlayer();
		AiSocial.setLeader(pp.getParty(), pp); // The puller leads the party: a member's hunt follows and assists the leader, a puller goes first.
		final int on = onIt(pp);
		final int hp = AiDungeonLab.percent(pp.getCurrentHp(), pp.getMaxHp());
		switch (g.phase)
		{
			case "", "DOWN" -> phase(g, g.roomAt, "REST", now, "the group gathers at the room " + camp.id(), pp);
			case "REST" ->
			{
				String waits = null;
				for (AiBot b : bots)
				{
					final Player p = b.getPlayer();
					final int h = AiDungeonLab.percent(p.getCurrentHp(), p.getMaxHp());
					final int m = AiDungeonLab.percent(p.getCurrentMp(), p.getMaxMp());
					if ((h < g.param("waitHp")) || (m < g.param("waitMp")))
					{
						waits = b.getName() + " HP " + h + "% MP " + m + "%";
						break;
					}
				}
				if ((waits != null) || !idle(bots) || (Math.hypot(pp.getX() - camp.x(), pp.getY() - camp.y()) > (leashOf(g, camp) + 300)))
				{
					return;
				}
				final int next = g.roomAt <= 0 ? 1 : (g.roomAt % (g.rooms.size() - 1)) + 1;
				final AiDungeonLabState.Room to = roomOf(g, next);
				phase(g, next, "PULL", now, "everybody is ready - " + g.puller + " goes for the room " + (to == null ? "?" : to.id()), pp);
				if (to != null)
				{
					puller.stopHunting();
					puller.getMove().go(to.x(), to.y(), to.z(), ARRIVE, "dungeon lab: to pull the room " + to.id());
				}
			}
			case "PULL" ->
			{
				final AiDungeonLabState.Room to = roomOf(g, g.roomAt);
				boolean arrived = (to != null) && (Math.hypot(pp.getX() - to.x(), pp.getY() - to.y()) <= (ARRIVE + 100));
				if (arrived)
				{
					// A live monster of the room is still there: the puller is on its way to it - "stood in the room" is not yet true.
					for (Monster m : World.getVisibleObjectsInRange(pp, Monster.class, 3000))
					{
						if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - pp.getZ()) < 300) && (Math.hypot(m.getX() - to.x(), m.getY() - to.y()) <= (leashOf(g, to) + 200)))
						{
							arrived = false;
							break;
						}
					}
				}
				if (arrived && (g.emptySince == 0))
				{
					AiDungeonLabState.progress(g.id, g.roomAt, now, g.phase, g.phaseSince); // The clock of standing in the pulled room.
				}
				final String why = on >= g.param("trainSize") ? on + " monsters on it (trainSize " + g.param("trainSize") + ")" : hp < g.param("pullerHp") ? "its HP " + hp + "% is below pullerHp " + g.param("pullerHp") + "%, " + on + " on it" : (now - g.phaseSince) > (g.param("trainSec") * 1000L) ? "trainSec " + g.param("trainSec") + " s passed, " + on + " on it" : arrived && (g.emptySince != 0) && ((now - g.emptySince) >= PULL_STAND_MS) ? "stood in the room, " + on + " on it" : null;
				if (why != null)
				{
					phase(g, g.roomAt, "BACK", now, why, pp);
					puller.stopHunting();
					puller.getMove().go(camp.x(), camp.y(), camp.z(), ARRIVE, "dungeon lab: back to the group with the train");
				}
			}
			case "BACK" ->
			{
				if (Math.hypot(pp.getX() - camp.x(), pp.getY() - camp.y()) <= 250)
				{
					phase(g, g.roomAt, "FIGHT", now, g.puller + " is back with " + on + " on it", pp);
				}
			}
			case "FIGHT" ->
			{
				if (!idle(bots))
				{
					if (g.emptySince != 0)
					{
						AiDungeonLabState.progress(g.id, g.roomAt, 0, g.phase, g.phaseSince);
					}
				}
				else if (g.emptySince == 0)
				{
					AiDungeonLabState.progress(g.id, g.roomAt, now, g.phase, g.phaseSince);
				}
				else if ((now - g.emptySince) >= FIGHT_QUIET_MS)
				{
					phase(g, g.roomAt, "REST", now, "the train is dead", pp);
				}
			}
			default -> phase(g, g.roomAt, "REST", now, "unknown phase " + g.phase, pp);
		}
	}
}
