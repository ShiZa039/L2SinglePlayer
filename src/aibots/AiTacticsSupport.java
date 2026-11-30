/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11c (user 19.11 quiz): healers and buffers in a fight by the guides - to their own and behind a fighter, the one who stood up
 * for them healed, own heal the fast one, 1-2 tries of control that lands, run and SoE when alone and losing; in a group always behind
 * it, most of the group inside the mass heal; the Overlord dives into the enemy crowd with mass seals and the healers keep him alive.
 * Body file (CLAUDE.md 2.3): skills, movement (geodata).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import org.l2jmobius.gameserver.aibots.AiTactics.Kind;
import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.aibots.AiTactics.Step;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * Support play (ARCHITECTURE 18zh): {@link #support} - the fight step of a healer / buffer; {@link #priorityAlly} - whom the heal reflex
 * heals first; {@link #dive} - the Overlord's seals in the crowd.
 */
final class AiTacticsSupport
{
	/** Mass heal radius when the class has none (Greater Group Heal reaches ~1 000 in the datapack; a margin). */
	private static final int GROUP_RADIUS = 800;
	private static final long SPOT_GAP_MS = 1500;
	/** Core 27.11i: a healer with a melee one in its face steps away this often (the heals between). */
	private static final long HEALER_KITE_MS = 2500;
	private static final long DIVE_MS = 9000;

	private AiTacticsSupport()
	{
	}

	/** Party / clan / alliance members alive within the range (not the bot). */
	static List<Player> side(Player me, int range)
	{
		final List<Player> out = new ArrayList<>();
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if (!p.isDead() && AiTacticsOdds.ally(me, p))
			{
				out.add(p);
			}
		}
		return out;
	}

	/** Enemies of the bot's side near: players hitting it or its side, and the one it fights. */
	static List<Creature> foes(Player me, Creature enemy, int range)
	{
		final List<Creature> out = new ArrayList<>();
		if ((enemy != null) && !enemy.isDead())
		{
			out.add(enemy);
		}
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if (!p.isDead() && (p != enemy) && !AiTacticsOdds.ally(me, p) && !AiLimits.isDrainer(p) && (AiBot.victimOf(p) instanceof Player v) && ((v == me) || AiTacticsOdds.ally(me, v)))
			{
				out.add(p);
			}
		}
		return out;
	}

	/** How many enemies hit this player now. */
	static int pressure(Player p, int range)
	{
		int n = 0;
		for (Creature c : World.getVisibleObjectsInRange(p, Creature.class, range))
		{
			if (!c.isDead() && AiBot.onMe(c, p))
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * Whom the heal reflex heals first (user 19.11): one who stands up for the bot / is hit by two and more (the Overlord in the crowd, the
	 * leader on the seal) below 85 %, else the lowest below 55 %.
	 */
	static Player priorityAlly(Player me, List<Player> allies)
	{
		Player best = null;
		double bestHp = 101;
		for (Player p : allies)
		{
			if (p.isDead() || AiLimits.holdHeal(p))
			{
				continue; // Core 26.11c: a Destroyer being drained under the limits - the heals wait.
			}
			final double hp = p.getCurrentHpPercent();
			final boolean pressed = (pressure(p, 600) >= 2) || ((AiBot.victimOf(p) != null) && (AiBot.victimOf(p) == attackerOf(me))) || (p.isClanLeader() && p.isCastingNow() && AiSiege.isLeaderSealing(p));
			if ((pressed && (hp < 85)) || (hp < 55))
			{
				final double score = pressed ? hp - 30 : hp;
				if (score < bestHp)
				{
					best = p;
					bestHp = score;
				}
			}
		}
		return best;
	}

	/** The player who hits the bot (its attacker), or {@code null}. */
	static Creature attackerOf(Player me)
	{
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if (!p.isDead() && AiBot.onMe(p, me))
			{
				return p;
			}
		}
		return null;
	}

	/** A point just behind an own fighter, away from the enemy (user: "за бойца / танка"). */
	static Location behind(Player me, Player guard, Creature enemy)
	{
		final double dx = guard.getX() - enemy.getX();
		final double dy = guard.getY() - enemy.getY();
		final double len = Math.max(1, Math.hypot(dx, dy));
		for (int d : new int[]
		{
			220,
			320,
			160
		})
		{
			final int x = (int) (guard.getX() + ((dx / len) * d));
			final int y = (int) (guard.getY() + ((dy / len) * d));
			final int z = GeoEngine.getInstance().getHeight(x, y, guard.getZ());
			if ((Math.abs(z - guard.getZ()) < 150) && GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), x, y, z, me.getInstanceId()))
			{
				return new Location(x, y, z);
			}
		}
		return null;
	}

	/** The healer's place in a group fight: behind the middle of its side, away from the enemies, most of the side within the mass heal. */
	static Location spot(Player me, List<Player> mates, List<Creature> foes)
	{
		if (mates.isEmpty())
		{
			return null;
		}
		double cx = 0;
		double cy = 0;
		for (Player p : mates)
		{
			cx += p.getX();
			cy += p.getY();
		}
		cx /= mates.size();
		cy /= mates.size();
		double ex = 0;
		double ey = 0;
		for (Creature c : foes)
		{
			ex += c.getX();
			ey += c.getY();
		}
		if (!foes.isEmpty())
		{
			ex /= foes.size();
			ey /= foes.size();
		}
		else
		{
			ex = cx;
			ey = cy;
		}
		double ax = cx - ex;
		double ay = cy - ey;
		final double al = Math.hypot(ax, ay);
		if (al < 1)
		{
			ax = me.getX() - cx;
			ay = me.getY() - cy;
		}
		final double l = Math.max(1, Math.hypot(ax, ay));
		final int back = Math.min(350, groupRadius(me) / 3);
		final int x = (int) (cx + ((ax / l) * back));
		final int y = (int) (cy + ((ay / l) * back));
		final int z = GeoEngine.getInstance().getHeight(x, y, me.getZ());
		if ((Math.abs(z - me.getZ()) < 250) && GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), x, y, z, me.getInstanceId()))
		{
			return new Location(x, y, z);
		}
		return null;
	}

	/** The affect radius of the class's party heal (Greater / Major Group Heal...), else {@value #GROUP_RADIUS}. */
	static int groupRadius(Player me)
	{
		int best = 0;
		for (Skill s : me.getAllSkills())
		{
			if ((s.getTargetType() == TargetType.PARTY) && s.hasEffectType(EffectType.HEAL) && (s.getAffectRange() > best))
			{
				best = s.getAffectRange();
			}
		}
		return best > 0 ? Math.min(1000, best) : GROUP_RADIUS;
	}

	/**
	 * A healer / buffer (not the diving Overlord) in a fight with {@code enemy}:
	 * <ol>
	 * <li>own HP low - the fast heal of the class on itself (Celestial Shield first under a player's blows at 30 %);</li>
	 * <li>its own near: the ally pressed / below 55 % - heal him (the defender first); a melee enemy on it - behind the nearest fighter;
	 * in a group fight - its place behind the group;</li>
	 * <li>control that lands: the plan's openers / control list, 1-3 tries;</li>
	 * <li>alone and losing (or a much stronger player on it) - run and read a SoE.</li>
	 * </ol>
	 * @return the step, or {@code null} for the usual role logic (nukes of a Prophet / Warcryer)
	 */
	static Step support(AiBot bot, Player me, Creature enemy, Predicate<Skill> ok, boolean group)
	{
		final Role role = AiTactics.role(me);
		if ((role != Role.HEALER) && (role != Role.BUFFER))
		{
			return null;
		}
		final AiTactics.State st = AiTactics.state(bot);
		final long now = System.currentTimeMillis();
		final boolean pvp = enemy instanceof Player;
		final double d = me.calculateDistance2D(enemy);
		final boolean onMe = AiBot.onMe(enemy, me) || (enemy.getTarget() == me);
		// 1. Self.
		if (me.getCurrentHpPercent() < (pvp ? 60 : 50))
		{
			final Step save = AiTacticsPlan.emergency(bot, me, enemy, ok);
			if (save != null)
			{
				return save;
			}
			final Skill heal = AiTacticsPlan.heal(me, me, true);
			if ((heal != null) && ((ok == null) || ok.test(heal)))
			{
				return Step.cast(heal, me, "лечит себя - " + heal.getName() + " (HP " + me.getCurrentHpPercent() + "%)");
			}
		}
		final List<Player> mates = side(me, 1500);
		// Core 27.11i (user quiz 27.11, round 9: "a healer that is attacked runs from the attacker and still heals the party"): a melee one in
		// its face (not held) - a step away (behind a guardian of ours if one is near, else straight away from him), then the heals; again
		// every {@value #HEALER_KITE_MS} ms while he stays on it. The party meanwhile focuses him (AiTacticsFight.focus).
		if ((role == Role.HEALER) && pvp && onMe && AiTactics.melee(enemy) && !AiTactics.held(enemy) && (d < 350) && ((now - st.lastKite) > HEALER_KITE_MS) && !me.isMovementDisabled())
		{
			final Player guard = mates.isEmpty() ? null : AiTactics.guardian(me, 900);
			Location loc = guard == null ? null : behind(me, guard, enemy);
			if ((loc == null) || (me.calculateDistance2D(loc) < 120))
			{
				loc = AiTactics.away(me, enemy, 350);
			}
			if ((loc != null) && AiTactics.moveTo(me, loc))
			{
				st.lastKite = now;
				return new Step(Kind.MOVED, null, null, "отбегает от " + enemy.getName() + (guard == null ? "" : " за " + guard.getName()) + " и лечит дальше");
			}
		}
		// 2. Own side near.
		if (!mates.isEmpty())
		{
			final Player hurt = priorityAlly(me, mates);
			if (hurt != null)
			{
				final Skill heal = AiTacticsPlan.heal(me, hurt, hurt.getCurrentHpPercent() < 50);
				if ((heal != null) && ((ok == null) || ok.test(heal)) && (me.calculateDistance2D(hurt) <= (heal.getCastRange() + 200)))
				{
					return Step.cast(heal, hurt, "лечит " + hurt.getName() + " (HP " + hurt.getCurrentHpPercent() + "%)");
				}
			}
			final Player guard = AiTactics.guardian(me, 1200);
			if (onMe && AiTactics.melee(enemy) && !AiTactics.held(enemy) && (d < 500) && (guard != null) && ((now - st.lastKite) > SPOT_GAP_MS))
			{
				final Location loc = behind(me, guard, enemy);
				if ((loc != null) && (me.calculateDistance2D(loc) > 120) && AiTactics.moveTo(me, loc))
				{
					st.lastKite = now;
					return new Step(Kind.MOVED, null, null, "прячется за " + guard.getName());
				}
			}
			if (group && !onMe && ((now - st.lastKite) > SPOT_GAP_MS))
			{
				final Location loc = spot(me, mates, foes(me, enemy, 1500));
				if ((loc != null) && (me.calculateDistance2D(loc) > 250) && AiTactics.moveTo(me, loc))
				{
					st.lastKite = now;
					return new Step(Kind.MOVED, null, null, "встаёт за группу (масс-хил на всех)");
				}
			}
		}
		// 3. Alone (nobody of its side near) and losing: run and read a scroll; the scroll waits until no melee is in its face.
		if (mates.isEmpty() && pvp && (AiTacticsOdds.ratio(me, enemy) >= 1.2) && !AiSiege.busy(bot) && !AiRaid.busy(bot))
		{
			if (!AiTactics.melee(enemy) || AiTactics.held(enemy) || (d > 450))
			{
				if (bot.useEscapeScroll("уходит от " + enemy.getName() + " (один, враг сильнее)"))
				{
					return new Step(Kind.GIVE_UP, null, null, "читает SoE - один против сильного");
				}
			}
			if ((now - st.lastKite) > 900)
			{
				final Location away = AiTactics.away(me, enemy, 600);
				if (AiTactics.moveTo(me, away))
				{
					st.lastKite = now;
					return new Step(Kind.MOVED, null, null, "убегает от " + enemy.getName());
				}
			}
		}
		// 4. Control that lands (1-3 tries a fight).
		final Step open = AiTacticsPlan.opener(bot, me, enemy, ok, d);
		if (open != null)
		{
			return open;
		}
		final Skill c = AiTacticsPlan.pick(bot, me, AiTacticsPlan.plan(me).control, enemy, x -> ((ok == null) || ok.test(x)) && !AiTactics.has(enemy, x) && !(AiTacticsOdds.control(x) && AiTactics.held(enemy)) && ((x.getCastRange() <= 0) || (d <= (x.getCastRange() + 150))));
		if (c != null)
		{
			return Step.cast(c, enemy, "контроль - " + c.getName());
		}
		return (role == Role.HEALER) && pvp ? new Step(Kind.MOVED, null, null, "хил не лезет в бой") : null;
	}

	// ---------------------------------------------------------------- the Overlord's dive

	/**
	 * User 19.11: the Overlord runs into the thick of the enemies casting mass seals (Binding, Silence, Winter, Suspension...) - when two
	 * and more of them stand within 300 of one another and the dive is not older than {@value #DIVE_MS} ms; then back to its side.
	 */
	static Step dive(AiBot bot, Player me, Creature enemy, Predicate<Skill> ok, boolean group)
	{
		final int[] seals = AiTacticsPlan.plan(me).seals;
		if (!group || (seals.length == 0) || (me.getCurrentHpPercent() < 45))
		{
			return null;
		}
		final AiTactics.State st = AiTactics.state(bot);
		final long now = System.currentTimeMillis();
		final List<Creature> foes = foes(me, enemy, 1100);
		if (foes.size() < 2)
		{
			return null;
		}
		// The crowd: the foe with most other foes within 300.
		Creature centre = null;
		int most = 1;
		for (Creature a : foes)
		{
			int n = 0;
			for (Creature b : foes)
			{
				if ((a != b) && (a.calculateDistance2D(b) < 300))
				{
					n++;
				}
			}
			if (n >= most)
			{
				most = n;
				centre = a;
			}
		}
		if ((centre == null) || (most < 1))
		{
			return null;
		}
		if ((st.diveSince > 0) && ((now - st.diveSince) > DIVE_MS))
		{
			st.diveSince = 0;
			st.diveRest = now + 15_000;
			final Player guard = AiTactics.guardian(me, 1500);
			if ((guard != null) && AiTactics.moveTo(me, behind(me, guard, centre)))
			{
				return new Step(Kind.MOVED, null, null, "выходит из толпы к своим");
			}
			return null;
		}
		if (now < st.diveRest)
		{
			return null;
		}
		final Creature crowd = centre;
		final Skill seal = AiTacticsPlan.pick(bot, me, seals, crowd, x -> ((ok == null) || ok.test(x)) && !AiTactics.has(crowd, x));
		if (seal == null)
		{
			return null;
		}
		final int radius = Math.max(150, seal.getAffectRange() - 40);
		if (me.calculateDistance2D(centre) > radius)
		{
			if (st.diveSince == 0)
			{
				st.diveSince = now;
			}
			if (AiTactics.moveTo(me, new Location(centre.getX(), centre.getY(), centre.getZ())))
			{
				return new Step(Kind.MOVED, null, null, "врывается в толпу (" + (most + 1) + " врагов) с печатями");
			}
			return null;
		}
		if (st.diveSince == 0)
		{
			st.diveSince = now;
		}
		return Step.cast(seal, me, "печать в толпе - " + seal.getName());
	}
}
