/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11c (user 27.11: "the bots inside run about the hall in chaos, no snipers on the roofs; mages, archers and the long-range supports
 * always keep the distance and keep off the doors; the passages are held by tanks, swordsingers (with polearms even) and the melee warriors
 * who mow down the enemy's healers, mages and archers - and the destroyers are kited"; quiz 27.11: "the ranged kite (root / slow / sleep,
 * a step back, the damage again); the melee do not trade with destroyers - the tank holds the passage, the rest hit healers, mages,
 * archers"; "snipers: any fitting height near or the depth of the hall + posts set by hand").
 * Logic file: the post of a defender, its leash, its target.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.Siege;

/**
 * The defence in layers (ARCHITECTURE 18zn).
 * <ul>
 * <li><b>Lines</b>: the tank - in the passage itself (behind the gate it holds); the melee (warriors, daggers, Swordsinger / Bladedancer) -
 * round the passage, a leash of 450; the ranged (archers, mages, summoners) - a <b>height</b> near the gate (a walkable cell 150-900 above
 * the gate's ground, 40-700 inward, ±700 aside, that sees the gate's outside or its breach, checked by a path search from the courtyard)
 * else the <b>depth</b> of the hall (350-650 in from the gate, no door between); the supports (healers, buffers) - the depth, a little
 * further. The ranged and the supports never come to the doors: a leash of ~220 round the post.</li>
 * <li><b>Hand-set posts</b> (AiSiegePosts) come first, while the gate nearest to the post stands.</li>
 * <li><b>Targets</b>: the ranged - only foes within their reach of the post, a heavy one (Destroyer, Titan, Tyrant, Grand Khavatari, anyone in
 * Frenzy / Zealot) running at them first (the combat roots / slows / sleeps him, steps back towards the depth, hits again), else by the
 * guides' focus (healer, mage, archer...); the melee - within the leash by the focus, a heavy one only when no tank of ours holds the
 * passage or he is on our ranged / healers; the tank - the one on our ranged / healers, else the heavy one, else the nearest.</li>
 * <li><b>Leash</b> (AiCombat): a fight that would take the bot off its post ends; an engage of a foe beyond the post's reach is refused.</li>
 * </ul>
 */
final class AiSiegeDefence
{
	enum Line
	{
		TANK("танк"),
		MELEE("ближний бой"),
		RANGED("стрелок"),
		SUPPORT("поддержка");

		final String ru;

		Line(String ru)
		{
			this.ru = ru;
		}
	}

	/** Destroyer line (Orc Raider, Destroyer, Titan) and Tyrant line (Orc Monk, Tyrant, Grand Khavatari). */
	private static final Set<Integer> HEAVY = Set.of(45, 46, 113, 47, 48, 114);
	private static final int FRENZY = 176;
	private static final int ZEALOT = 420;
	/** A post lives a minute without a refresh (a long fight: act() is not called while the bot fights). */
	private static final long POST_TTL_MS = 60_000;
	private static final long HIGH_WAIT_MS = 90_000;
	private static final long SEARCH_MS = 60_000;

	/** A bot's post now: where, where to step back to (kiting), its line, how far it may leave it, how far it hits. */
	record Post(int castleId, boolean defence, AiSiegePlan.Pt at, AiSiegePlan.Pt back, Line line, int leash, int reach, String what, long time)
	{
	}

	/** The places of one gate: the heights found (checked by path searches) and the depth of the hall behind it. */
	static final class Spots
	{
		final List<AiSiegePlan.Pt> cands = new ArrayList<>();
		final List<AiPath.Ticket> tickets = new ArrayList<>();
		volatile AiSiegePlan.Pt high;
		volatile AiSiegePlan.Pt depth;
		volatile boolean searched;
		volatile boolean done;
		volatile boolean bad;
		volatile long at;
	}

	private static final Map<String, Post> POSTS = new ConcurrentHashMap<>();
	/** "castle:gate" -> its places. */
	private static final Map<String, Spots> SPOTS = new ConcurrentHashMap<>();
	/** A ranged bot -> when it started for its height (unreachable in 90 s: the depth for all). */
	private static final Map<String, Long> HIGH_SINCE = new ConcurrentHashMap<>();

	private AiSiegeDefence()
	{
	}

	// ---------------------------------------------------------------- who is who

	static Line line(Player p)
	{
		return switch (AiTactics.role(p))
		{
			case TANK -> Line.TANK;
			case WARRIOR, DAGGER -> Line.MELEE;
			case ARCHER, NUKER, SUMMONER -> Line.RANGED;
			case BUFFER -> p.isMageClass() ? Line.SUPPORT : Line.MELEE; // Swordsinger, Bladedancer: in the passage (user 27.11).
			default -> Line.SUPPORT;
		};
	}

	/** "Destroyers": the orc fighters, anyone in Frenzy or Zealot. */
	static boolean heavy(Player o)
	{
		return HEAVY.contains(o.getPlayerClass().getId()) || o.isAffectedBySkill(FRENZY) || o.isAffectedBySkill(ZEALOT);
	}

	private static boolean soft(Player p)
	{
		final Line l = line(p);
		return (l == Line.RANGED) || (l == Line.SUPPORT);
	}

	/** {@code o} attacks one of our ranged / supports. */
	private static boolean onSoft(Player me, Siege s, Player o)
	{
		return (o.getTarget() instanceof Player t) && !t.isDead() && (t != o) && ours(me, s, t) && soft(t);
	}

	private static boolean ours(Player me, Siege s, Player o)
	{
		return (me.getClan() != null) && (o.getClan() != null) && (AiSiegeWar.side(s, me.getClan()) != 0) && (AiSiegeWar.side(s, o.getClan()) == AiSiegeWar.side(s, me.getClan()));
	}

	private static int leash(Line l, boolean artifact)
	{
		return switch (l)
		{
			case TANK -> artifact ? 300 : 260;
			case MELEE -> artifact ? 650 : 450;
			case RANGED -> artifact ? 260 : 230;
			case SUPPORT -> artifact ? 220 : 200;
		};
	}

	// ---------------------------------------------------------------- the group (Core 27.11d)

	/** The radius round the squad's centre its men fight in (user quiz 27.11: "they may leave the post but keep close to their group"). */
	static final int GROUP_ZONE = 900;
	private static final long FOCUS_MS = 2_000;
	/** Squad id -> {its focus's name, when counted}. */
	private static final Map<Integer, Object[]> FOCUS = new ConcurrentHashMap<>();

	/** The centre of the bot's squad (its alive men within 2500), null - alone. */
	static AiSiegePlan.Pt center(AiBot bot, Player me)
	{
		final AiSiegeWar.Squad q = AiSiegeWar.squadOf(bot);
		if (q == null)
		{
			return null;
		}
		long x = 0;
		long y = 0;
		long z = 0;
		int n = 0;
		for (String m : q.names)
		{
			final Player p = AiSiegeWar.player(m);
			if ((p != null) && !p.isDead() && (me.calculateDistance2D(p) < 2500))
			{
				x += p.getX();
				y += p.getY();
				z += p.getZ();
				n++;
			}
		}
		return n < 2 ? null : new AiSiegePlan.Pt((int) (x / n), (int) (y / n), (int) (z / n));
	}

	/**
	 * The squad's focus (user quiz 27.11: "warriors and mages assist"): the enemy most of its men fight now (the weaker one of equals);
	 * counted once in 2 s.
	 */
	static Player focus(AiSiegeWar.Squad q, Siege s, Player me)
	{
		final long now = System.currentTimeMillis();
		final Object[] f = FOCUS.get(q.id);
		if ((f != null) && ((now - (long) f[1]) < FOCUS_MS))
		{
			final Player p = f[0] == null ? null : AiSiegeWar.player((String) f[0]);
			return (p != null) && !p.isDead() && AiSiegeWar.foe(me, s, p) ? p : null;
		}
		final Map<Player, Integer> votes = new java.util.HashMap<>();
		for (String m : q.names)
		{
			final AiBot b = AiBotManager.getInstance().getBot(m);
			final Creature e = b == null ? null : b.getCombat().enemy();
			if ((e instanceof Player p) && !p.isDead() && AiSiegeWar.foe(me, s, p))
			{
				votes.merge(p, 1, Integer::sum);
			}
		}
		Player best = null;
		for (Map.Entry<Player, Integer> e : votes.entrySet())
		{
			if ((best == null) || (e.getValue() > votes.get(best)) || (e.getValue().equals(votes.get(best)) && (e.getKey().getCurrentHpPercent() < best.getCurrentHpPercent())))
			{
				best = e.getKey();
			}
		}
		FOCUS.put(q.id, new Object[]
		{
			best == null ? null : best.getName().toLowerCase(),
			now
		});
		return best;
	}

	// ---------------------------------------------------------------- posts

	/** The bot's post now - of its castle on duty, of its side there (the castle may have changed hands), fresh. */
	static Post post(AiBot bot)
	{
		final Post p = POSTS.get(bot.getName().toLowerCase());
		if ((p == null) || ((System.currentTimeMillis() - p.time()) > POST_TTL_MS))
		{
			return null;
		}
		final Integer castleId = AiSiege.dutyCastle(bot);
		final Player me = bot.getPlayer();
		final Castle c = (castleId == null) || (castleId != p.castleId()) ? null : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleById(castleId);
		if ((c == null) || (me == null) || (me.getClan() == null) || (c.getSiege().checkIsAttacker(me.getClan()) == p.defence()))
		{
			return null;
		}
		return p;
	}

	private static Post put(AiBot bot, Player me, Castle c, AiSiegePlan.Pt at, AiSiegePlan.Pt back, Line line, int leash, String what)
	{
		final boolean defence = (me.getClan() == null) || !c.getSiege().checkIsAttacker(me.getClan());
		final Post p = new Post(c.getResidenceId(), defence, at, back, line, leash, AiTacticsKite.reach(me, AiTactics.role(me)), what, System.currentTimeMillis());
		POSTS.put(bot.getName().toLowerCase(), p);
		return p;
	}

	static void forget(AiBot bot)
	{
		POSTS.remove(bot.getName().toLowerCase());
	}

	static void reset(int castleId)
	{
		POSTS.values().removeIf(p -> p.castleId() == castleId);
		SPOTS.keySet().removeIf(k -> k.startsWith(castleId + ":"));
		HIGH_SINCE.clear();
		AiSiegePosts.reset(castleId);
		AiSiegeDoors.reset(castleId);
	}

	/** A hand-set post counts while the gate nearest to it stands (or the artifact is nearer than any gate). */
	static boolean standsBy(AiSiegePlan.Plan p, AiSiegePlan.Pt post)
	{
		AiSiegePlan.Gate best = null;
		double bd = (p.art == null) ? Double.MAX_VALUE : p.art.dist(post);
		for (AiSiegePlan.Gate g : p.route)
		{
			final double d = Math.hypot(post.x() - g.x, post.y() - g.y);
			if (d < bd)
			{
				bd = d;
				best = g;
			}
		}
		return (best == null) || !best.down();
	}

	/** {@code from} moved {@code by} towards {@code to} (no door crossed: else {@code from}). */
	private static AiSiegePlan.Pt deeper(AiSiegePlan.Pt from, AiSiegePlan.Pt to, int by)
	{
		if ((from == null) || (to == null))
		{
			return from;
		}
		final AiSiegePlan.Pt p = AiSiegeWar.behind(from, to, by);
		final int z = GeoEngine.getInstance().getHeight(p.x(), p.y(), from.z() + 80);
		if ((Math.abs(z - from.z()) > 200) || AiPath.doorBetween(from.x(), from.y(), from.z(), p.x(), p.y(), z, 0) || !GeoEngine.getInstance().canMoveToTarget(from.x(), from.y(), from.z(), p.x(), p.y(), z, 0))
		{
			return from;
		}
		return new AiSiegePlan.Pt(p.x(), p.y(), z);
	}

	/** The post of a defender of the gate {@code g} (registered for the leash). */
	static Post gatePost(AiBot bot, Player me, Castle c, AiSiegePlan.Plan p, AiSiegeWar.Squad q, AiSiegePlan.Gate g)
	{
		final Line line = line(me);
		final AiSiegePlan.Pt manual = AiSiegePosts.postFor(bot, me, c.getResidenceId(), true);
		if ((manual != null) && standsBy(p, manual))
		{
			return put(bot, me, c, manual, deeper(manual, p.art, 250), line, leash(line, false), "ручной пост (" + line.ru + ")");
		}
		final Spots sp = spots(p, g);
		final AiSiegePlan.Pt depth = depth(g, sp);
		switch (line)
		{
			case TANK:
			{
				return put(bot, me, c, AiSiegeWar.ring(g.in, q, me, 60), depth, line, leash(line, false), "держит проход " + g.label());
			}
			case MELEE:
			{
				return put(bot, me, c, AiSiegeWar.ring(g.in, q, me, 170), depth, line, leash(line, false), "в проходе за " + g.label());
			}
			case RANGED:
			{
				final AiSiegePlan.Pt high = high(c, p, g, sp);
				if (high != null)
				{
					final String key = bot.getName().toLowerCase();
					final AiSiegePlan.Pt at = spread(high, g, q, me);
					if ((at.dist(me) > 250) && !c.getSiege().isInProgress())
					{
						return put(bot, me, c, at, at, line, leash(line, false), "идёт на высоту над " + g.label());
					}
					if (at.dist(me) > 250)
					{
						final long since = HIGH_SINCE.computeIfAbsent(key, k -> System.currentTimeMillis());
						if ((System.currentTimeMillis() - since) > HIGH_WAIT_MS)
						{
							sp.bad = true;
							g.wallBad = true;
							HIGH_SINCE.remove(key);
							AiSiegeDebug.log(c, "высота над " + g.label() + " (" + high + ") недоступна: " + me.getName() + " не дошёл за 90 с - стрелки в глубину зала");
						}
						else
						{
							return put(bot, me, c, at, at, line, leash(line, false), "идёт на высоту над " + g.label());
						}
					}
					else
					{
						HIGH_SINCE.remove(key);
						return put(bot, me, c, at, at, line, leash(line, false), "снайпер над " + g.label());
					}
				}
				return put(bot, me, c, AiSiegeWar.ring(depth, q, me, 130), deeper(depth, p.art, 250), line, leash(line, false), "стреляет из глубины за " + g.label());
			}
			default:
			{
				final AiSiegePlan.Pt back = deeper(depth, p.art, 120);
				return put(bot, me, c, AiSiegeWar.ring(back, q, me, 110), deeper(back, p.art, 250), line, leash(line, false), "поддержка в глубине за " + g.label());
			}
		}
	}

	/** The post of a defender of the artifact hall. */
	static Post artifactPost(AiBot bot, Player me, Castle c, AiSiegePlan.Plan p, AiSiegeWar.Squad q)
	{
		final Line line = line(me);
		final AiSiegePlan.Pt manual = AiSiegePosts.postFor(bot, me, c.getResidenceId(), true);
		if ((manual != null) && standsBy(p, manual))
		{
			return put(bot, me, c, manual, manual, line, leash(line, true), "ручной пост у артефакта (" + line.ru + ")");
		}
		return switch (line)
		{
			case TANK -> put(bot, me, c, AiSiegeWar.ring(p.seal, q, me, 90), p.seal, line, leash(line, true), "у артефакта (танк)");
			case MELEE -> put(bot, me, c, AiSiegeWar.ring(p.seal, q, me, 190), p.seal, line, leash(line, true), "у артефакта");
			case RANGED -> put(bot, me, c, room(p, q, me, 420), room(p, q, me, 520), line, leash(line, true), "стреляет в зале артефакта");
			default -> put(bot, me, c, room(p, q, me, 330), room(p, q, me, 430), line, leash(line, true), "поддержка в зале артефакта");
		};
	}

	/** A spot round the seal reachable from it in a straight walk (the hall's walls): {@code r}, else nearer. */
	private static AiSiegePlan.Pt room(AiSiegePlan.Plan p, AiSiegeWar.Squad q, Player me, int r)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		for (int rr = r; rr >= 150; rr -= 90)
		{
			final AiSiegePlan.Pt pt = AiSiegeWar.ring(p.seal, q, me, rr);
			final int z = geo.getHeight(pt.x(), pt.y(), p.seal.z() + 80);
			if ((Math.abs(z - p.seal.z()) < 200) && geo.canMoveToTarget(p.seal.x(), p.seal.y(), p.seal.z(), pt.x(), pt.y(), z, 0))
			{
				return new AiSiegePlan.Pt(pt.x(), pt.y(), z);
			}
		}
		return AiSiegeWar.ring(p.seal, q, me, 150);
	}

	// ---------------------------------------------------------------- the defender's tick

	/** A defender of a gate (GATE squads) or of the artifact hall: the way to its post, its target, its distance. */
	static void hold(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, AiSiegeWar.Squad q, AiSiegePlan.Gate g)
	{
		final Post po = g == null ? artifactPost(bot, me, c, p, q) : gatePost(bot, me, c, p, q, g);
		final int b = AiSiegeDoors.blocked(bot, me, c, s, p, po.at(), q);
		if (b == 1)
		{
			return;
		}
		if (b == 2)
		{
			AiSiegeWar.sortie(bot, me, c, s, p, q);
			return;
		}
		final Player t = pick(bot, me, s, po);
		if (t != null)
		{
			bot.getCombat().engage(t, "осада " + c.getName() + ": " + po.what() + " - " + t.getName() + tag(me, s, t, po));
			return;
		}
		if ((po.line() == Line.MELEE) && tankHolds(me, s, po))
		{
			for (Player o : World.getVisibleObjectsInRange(me, Player.class, 400))
			{
				if (AiSiegeWar.foe(me, s, o) && heavy(o) && (o.getTarget() == me))
				{
					// The tank holds the destroyer: the melee steps behind it, to the depth (user quiz 27.11).
					AiSiegeWar.go(bot, me, po.back() != null ? po.back() : po.at(), 80, "отходит за танка от " + o.getName());
					return;
				}
			}
		}
		if ((po.line() == Line.RANGED) || (po.line() == Line.SUPPORT))
		{
			Player close = null;
			double cd = 360;
			for (Player o : World.getVisibleObjectsInRange(me, Player.class, 360))
			{
				if (AiSiegeWar.foe(me, s, o) && AiTactics.melee(o) && !AiTactics.held(o) && (me.calculateDistance2D(o) < cd))
				{
					cd = me.calculateDistance2D(o);
					close = o;
				}
			}
			if (close != null)
			{
				final org.l2jmobius.gameserver.entity.Location away = AiTactics.away(me, close, 300);
				if ((away != null) && AiTactics.moveTo(me, away))
				{
					return; // Keeps the distance (towards the depth, AiTactics.away).
				}
			}
		}
		// Core 27.11d (user quiz 27.11: "keep close to the group"): the group fights away from the post (no shut door between) - to it.
		final AiSiegePlan.Pt mid = center(bot, me);
		// Core 27.11i (user quiz 27.11, round 9: "the artifact's squad never leaves the hall"): the hall's defenders follow their group only
		// inside the hall.
		if ((mid != null) && (mid.dist(po.at()) > 500) && (mid.dist(po.at()) < 2000) && ((g != null) || (p.art.dist(mid) < 900)) && (AiSiegeDoors.between(p, po.at().x(), po.at().y(), mid.x(), mid.y()) == null))
		{
			final boolean front = (po.line() == Line.TANK) || (po.line() == Line.MELEE);
			final AiSiegePlan.Pt to = front ? AiSiegeWar.ring(mid, q, me, 150) : AiSiegeWar.behind(mid, po.at(), 300);
			AiSiegeWar.go(bot, me, to, 90, "к своей группе (" + po.what() + ")");
			return;
		}
		AiSiegeWar.go(bot, me, po.at(), po.line() == Line.TANK ? 50 : 80, po.what());
	}

	/** An attacker's ranged / support on a hand-set post of the attack (the melee and the machines break the gates). @return handled */
	static boolean attackPost(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, AiSiegeWar.Squad q, AiSiegePlan.Gate g)
	{
		final Line line = line(me);
		if ((line != Line.RANGED) && (line != Line.SUPPORT))
		{
			return false;
		}
		final AiSiegePlan.Pt manual = AiSiegePosts.postFor(bot, me, c.getResidenceId(), false);
		if ((manual == null) || !standsBy(p, manual))
		{
			forget(bot);
			return false;
		}
		final Post po = put(bot, me, c, manual, manual, line, leash(line, false), "ручной пост атаки (" + line.ru + ")");
		final Player t = pick(bot, me, s, po);
		if (t != null)
		{
			bot.getCombat().engage(t, "осада " + c.getName() + ": с поста атаки - " + t.getName());
			return true;
		}
		final org.l2jmobius.gameserver.entity.actor.instance.Door d = g == null ? null : g.target();
		if ((line == Line.RANGED) && (d != null) && (manual.dist(me) < 150) && (me.calculateDistance2D(d) < (po.reach() + 50)))
		{
			bot.getCombat().engage(d, "осада " + c.getName() + ": с поста бьёт " + g.label());
			return true;
		}
		AiSiegeWar.go(bot, me, manual, 70, po.what());
		q.doing = "часть на ручных постах";
		return true;
	}

	// ---------------------------------------------------------------- targets

	/** The target of a bot on its post (null - none worth leaving the post for). */
	static Player pick(Player me, Siege s, Post po)
	{
		return pick(null, me, s, po);
	}

	/**
	 * Core 27.11d (user quiz 27.11: "melee, ranged and healers may leave the post but keep close to their group and help it - the healers
	 * with buffs and heals, the warriors and mages with assists, the buffers with buffs and the most important debuffs"): the foes within
	 * {@value #GROUP_ZONE} of the squad's centre (the ranged: plus their reach), the squad's focus first.
	 */
	static Player pick(AiBot bot, Player me, Siege s, Post po)
	{
		final AiSiegeWar.Squad q = bot == null ? null : AiSiegeWar.squadOf(bot);
		final AiSiegePlan.Pt mid = bot == null ? null : center(bot, me);
		final Player focus = q == null ? null : focus(q, s, me);
		if (po.line() == Line.SUPPORT)
		{
			// Healers heal (the support reflex); a buffer-mage debuffs the group's focus.
			return (AiTactics.role(me) == AiTactics.Role.BUFFER) && (focus != null) && (me.calculateDistance2D(focus) < 900) ? focus : null;
		}
		final boolean tankHolds = (po.line() == Line.MELEE) && tankHolds(me, s, po);
		Player best = null;
		double bs = Double.MAX_VALUE;
		final GeoEngine geo = GeoEngine.getInstance();
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, po.leash() + po.reach() + 600))
		{
			if (!AiSiegeWar.foe(me, s, o) || AiSiegeWar.doorBetween(me, o)) // Core 27.11h: not through a closed gate.
			{
				continue;
			}
			// The group's zone: the distance from its centre less the zone over the line's leash (alone - from the post).
			final double dp = mid != null ? mid.dist(o) - Math.max(0, GROUP_ZONE - po.leash()) : po.at().dist(o);
			final double dm = me.calculateDistance2D(o);
			final boolean hv = heavy(o);
			final boolean onMe = o.getTarget() == me;
			final boolean soft = onSoft(me, s, o);
			double score;
			switch (po.line())
			{
				case RANGED:
				{
					if (hv && (dm < 450) && (onMe || soft))
					{
						score = -10_000 + dm; // Runs at us: control, a step back, the damage (the combat's kiting).
					}
					else if (dp > (po.reach() + 100))
					{
						continue;
					}
					else
					{
						// Core 27.11j (user 27.11 20:00, screenshot: "the archer stands behind the wall instead of looking out"): one not seen
						// from the post is a target too, after the seen ones - the fight's ranged position (AiTacticsPos) finds where to see it.
						score = (AiTactics.killOrder(me, o) * 1000) + dp + (geo.canSeeTarget(me, o) ? 0 : 1500);
					}
					break;
				}
				case TANK:
				{
					if (dp > po.leash())
					{
						continue;
					}
					score = (soft ? 0 : hv ? 1000 : 2000) + dp;
					break;
				}
				default:
				{
					if (dp > (po.leash() + (onMe ? 100 : 0)))
					{
						continue;
					}
					if (hv && tankHolds && !soft)
					{
						continue; // The tank holds him; the melee do not trade with destroyers.
					}
					score = (AiTactics.killOrder(me, o) * 1000) + dm + (hv ? 8000 : 0);
					break;
				}
			}
			if (o == focus)
			{
				score -= 3000; // Assist the group.
			}
			if (AiSiege.isLeaderSealing(o))
			{
				score = -100_000;
			}
			if (score < bs)
			{
				bs = score;
				best = o;
			}
		}
		return best;
	}

	private static String tag(Player me, Siege s, Player t, Post po)
	{
		if (heavy(t) && (po.line() == Line.RANGED))
		{
			return " (кайт: контроль и шаг назад)";
		}
		if (onSoft(me, s, t))
		{
			return " (бьёт наших стрелков / хилов)";
		}
		final AiTactics.Role r = AiTactics.role(t);
		return (r == AiTactics.Role.HEALER) ? " (хил)" : ((r == AiTactics.Role.NUKER) || (r == AiTactics.Role.SUMMONER)) ? " (маг)" : (r == AiTactics.Role.ARCHER) ? " (лучник)" : "";
	}

	/** A tank of ours alive within 700 of the post. */
	private static boolean tankHolds(Player me, Siege s, Post po)
	{
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, 1500))
		{
			if (!o.isDead() && (AiTactics.role(o) == AiTactics.Role.TANK) && ours(me, s, o) && (po.at().dist(o) < 700))
			{
				return true;
			}
		}
		return AiTactics.role(me) == AiTactics.Role.TANK;
	}

	/** While fighting (AiSiegeWar.inFight): a better target for the post's line. @return switched */
	static boolean inFight(AiBot bot, Player me, Siege s, Creature cur)
	{
		final Post po = post(bot);
		if ((po == null) || !(cur instanceof Player foe))
		{
			return false;
		}
		final Player best = pick(bot, me, s, po);
		if ((best == null) || (best == foe))
		{
			return false;
		}
		final boolean sw = switch (po.line())
		{
			case RANGED -> heavy(best) && (best.getTarget() == me) && !heavy(foe); // The destroyer on me first.
			case MELEE -> heavy(foe) && !heavy(best) && tankHolds(me, s, po); // Leaves the destroyer to the tank.
			case TANK -> onSoft(me, s, best) && !onSoft(me, s, foe); // Peels for our ranged / healers.
			default -> false;
		};
		if (sw)
		{
			bot.getCombat().engage(best, "осада: " + po.what() + " - " + best.getName() + tag(me, s, best, po));
		}
		return sw;
	}

	/** AiCombat.engage: a foe this bot's post does not let it go for (null - may). */
	static String refuse(AiBot bot, Player me, Player foe)
	{
		final Post po = post(bot);
		if ((po == null) || AiSiege.isLeaderSealing(foe) || (AiSiegeDoors.waitMs(bot.getName()) > 0) || (AiSiegeDoors.keeping(bot.getName()) != null))
		{
			return null; // Waiting at a door / keeping one: it fights there (AiSiegeDoors).
		}
		final Integer castleId = AiSiege.dutyCastle(bot);
		final Castle c = castleId == null ? null : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleById(castleId);
		if ((c == null) || !c.getSiege().isInProgress())
		{
			return null;
		}
		final Siege s = c.getSiege();
		if ((po.line() == Line.MELEE) && heavy(foe) && !onSoft(me, s, foe) && tankHolds(me, s, po))
		{
			return "дестра держит танк - ближний бой с ним не меняется";
		}
		// Core 27.11d (user quiz 27.11): the group's zone, not the post's leash.
		final AiSiegePlan.Pt mid = center(bot, me);
		final double dp = mid != null ? mid.dist(foe) : po.at().dist(foe);
		final double limit = (mid != null ? GROUP_ZONE : po.leash()) + po.reach() + ((foe.getTarget() == me) ? 300 : 100);
		return dp > limit ? "далеко от своей группы: " + foe.getName() + " в " + (int) dp + " от неё (" + po.what() + ")" : null;
	}

	/** AiCombat.fightTick: the fight takes the bot off its post (null - fight on). */
	static String drop(AiBot bot, Player me, Creature enemy)
	{
		final AiSiegePlan.Pt keep = AiSiegeDoors.keeping(bot.getName());
		if (keep != null)
		{
			return (enemy instanceof Player foe) && (keep.dist(me) > 450) && (keep.dist(foe) > 400) ? "ключник: назад к воротам" : null;
		}
		if (AiSiegeDoors.waitMs(bot.getName()) > 0)
		{
			return null; // Waits at a door: fights there.
		}
		final Post po = post(bot);
		if ((po == null) || !(enemy instanceof Player foe) || AiSiege.isLeaderSealing(foe))
		{
			return null;
		}
		final AiSiegePlan.Pt mid = center(bot, me);
		final AiSiegePlan.Pt anchor = mid != null ? mid : po.at();
		final int zone = mid != null ? GROUP_ZONE : po.leash();
		final double mine = anchor.dist(me);
		final double his = anchor.dist(foe);
		if ((mine > (zone + 200)) && (his > (zone + po.reach())))
		{
			return "отбился от группы: не гонится за " + foe.getName() + " (" + (int) his + " от группы)";
		}
		final Integer castleId = AiSiege.dutyCastle(bot);
		final Castle c = castleId == null ? null : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleById(castleId);
		if ((c != null) && (po.line() == Line.MELEE) && heavy(foe) && !onSoft(me, c.getSiege(), foe) && tankHolds(me, c.getSiege(), po))
		{
			return "не меняется с " + foe.getName() + " - его держит танк";
		}
		return null;
	}

	/** AiTactics.away: where a ranged / support defender steps back to (its post's depth), null - anywhere away. */
	static AiSiegePlan.Pt kiteBack(Player me)
	{
		final AiBot bot = AiBotManager.getInstance().getBot(me.getName());
		final Post po = bot == null ? null : post(bot);
		return (po == null) || ((po.line() != Line.RANGED) && (po.line() != Line.SUPPORT)) ? null : po.back();
	}

	// ---------------------------------------------------------------- heights and depth

	private static Spots spots(AiSiegePlan.Plan p, AiSiegePlan.Gate g)
	{
		return SPOTS.computeIfAbsent(p.castleId + ":" + g.name, k -> new Spots());
	}

	/** The depth of the hall behind the gate: 650-350 in from it (±40°), on its floor, no door between, a straight walk from the post. */
	private static AiSiegePlan.Pt depth(AiSiegePlan.Gate g, Spots sp)
	{
		if (sp.depth != null)
		{
			return sp.depth;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		double nx = g.in.x() - g.x;
		double ny = g.in.y() - g.y;
		if (Math.hypot(nx, ny) < 1)
		{
			nx = g.in.x() - g.out.x();
			ny = g.in.y() - g.out.y();
		}
		final double base = Math.atan2(ny, nx);
		for (int deg : new int[]
		{
			0,
			20,
			-20,
			40,
			-40
		})
		{
			for (int d = 650; d >= 350; d -= 50)
			{
				final double a = base + Math.toRadians(deg);
				final int x = g.x + (int) (Math.cos(a) * d);
				final int y = g.y + (int) (Math.sin(a) * d);
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int z = geo.getHeight(x, y, g.in.z() + 80);
				if ((Math.abs(z - g.in.z()) > 200) || AiPath.doorBetween(g.in.x(), g.in.y(), g.in.z(), x, y, z, 0) || !geo.canMoveToTarget(g.in.x(), g.in.y(), g.in.z(), x, y, z, 0))
				{
					continue;
				}
				sp.depth = new AiSiegePlan.Pt(x, y, z);
				return sp.depth;
			}
		}
		sp.depth = g.in;
		return sp.depth;
	}

	/**
	 * A height near the gate for the snipers: cells 150-900 above the gate's ground, 40-700 inward, ±700 aside, that see the gate's outside
	 * or its breach; the six best (near, not too far aside) are checked by path searches from the courtyard in their order, the first
	 * reachable is the post. Null - none (yet).
	 */
	static AiSiegePlan.Pt high(Castle c, AiSiegePlan.Plan p, AiSiegePlan.Gate g, Spots sp)
	{
		if (sp.bad)
		{
			return null;
		}
		if (sp.high != null)
		{
			return sp.high;
		}
		if (!sp.searched)
		{
			search(g, sp);
		}
		if (sp.done)
		{
			return null;
		}
		final boolean late = (System.currentTimeMillis() - sp.at) > SEARCH_MS;
		for (int i = 0; i < sp.cands.size(); i++)
		{
			final AiPath.Ticket t = sp.tickets.get(i);
			final AiSiegePlan.Pt cand = sp.cands.get(i);
			if ((t != null) && !t.done && !late)
			{
				return null; // The better one is still being checked.
			}
			if ((t != null) && t.done && (t.pts != null) && !t.pts.isEmpty())
			{
				final int[] last = t.pts.get(t.pts.size() - 1);
				if ((Math.hypot(last[0] - cand.x(), last[1] - cand.y()) < 120) && (Math.abs(last[2] - cand.z()) < 120))
				{
					sp.high = cand;
					sp.done = true;
					g.wallTop = cand;
					g.wallTried = true;
					AiSiegeDebug.log(c, "снайперская высота над " + g.label() + ": " + cand + " (+" + (cand.z() - g.z) + " над воротами, проверена путём со двора)");
					return cand;
				}
			}
		}
		sp.done = true;
		g.wallTried = true;
		AiSiegeDebug.log(c, "над " + g.label() + " нет доступной высоты (" + sp.cands.size() + " мест проверено) - стрелки в глубине зала");
		return null;
	}

	private static void search(AiSiegePlan.Gate g, Spots sp)
	{
		sp.searched = true;
		sp.at = System.currentTimeMillis();
		final GeoEngine geo = GeoEngine.getInstance();
		double nx = g.in.x() - g.x;
		double ny = g.in.y() - g.y;
		double len = Math.hypot(nx, ny);
		if (len < 1)
		{
			nx = g.in.x() - g.out.x();
			ny = g.in.y() - g.out.y();
			len = Math.max(1, Math.hypot(nx, ny));
		}
		nx /= len;
		ny /= len;
		final double sx = -ny;
		final double sy = nx;
		final List<double[]> found = new ArrayList<>();
		for (int d = 40; d <= 700; d += 60)
		{
			for (int o = -700; o <= 700; o += 70)
			{
				final int x = g.x + (int) ((nx * d) + (sx * o));
				final int y = g.y + (int) ((ny * d) + (sy * o));
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				int lastH = Integer.MIN_VALUE;
				for (int probe : new int[]
				{
					g.z + 500,
					g.z + 1000
				})
				{
					final int h = geo.getHeight(x, y, probe);
					final int up = h - g.z;
					if ((h == lastH) || (up < 150) || (up > 900))
					{
						continue;
					}
					lastH = h;
					final boolean sees = geo.canSeeTarget(x, y, h + 40, g.out.x(), g.out.y(), g.out.z() + 40) || geo.canSeeTarget(x, y, h + 40, g.in.x(), g.in.y(), g.in.z() + 40);
					if (!sees)
					{
						continue;
					}
					found.add(new double[]
					{
						d + (Math.abs(o) * 0.6) + (up < 250 ? 120 : 0),
						x,
						y,
						h
					});
				}
			}
		}
		found.sort((a, b) -> Double.compare(a[0], b[0]));
		for (double[] f : found)
		{
			if (sp.cands.size() >= 6)
			{
				break;
			}
			final AiSiegePlan.Pt pt = new AiSiegePlan.Pt((int) f[1], (int) f[2], (int) f[3]);
			if (sp.cands.stream().anyMatch(q -> q.dist(pt) < 200))
			{
				continue;
			}
			sp.cands.add(pt);
			sp.tickets.add(AiPath.request(g.in.x(), g.in.y(), g.in.z(), pt.x(), pt.y(), pt.z(), 60, 0, List.of(), "siege-high " + g.name));
		}
		if (sp.cands.isEmpty())
		{
			sp.done = true;
		}
	}

	/** The squad's snipers along the height (70 apart aside), each on the same floor, else on the spot itself. */
	private static AiSiegePlan.Pt spread(AiSiegePlan.Pt high, AiSiegePlan.Gate g, AiSiegeWar.Squad q, Player me)
	{
		final int i = Math.max(0, q.names.indexOf(me.getName().toLowerCase()));
		if (i == 0)
		{
			return high;
		}
		final double nx = g.in.x() - g.x;
		final double ny = g.in.y() - g.y;
		final double len = Math.max(1, Math.hypot(nx, ny));
		final int off = ((i + 1) / 2) * 70 * ((i % 2) == 0 ? -1 : 1);
		final int x = high.x() + (int) ((-ny / len) * off);
		final int y = high.y() + (int) ((nx / len) * off);
		final GeoEngine geo = GeoEngine.getInstance();
		final int h = geo.hasGeo(x, y) ? geo.getHeight(x, y, high.z() + 60) : Integer.MIN_VALUE;
		return Math.abs(h - high.z()) <= 40 ? new AiSiegePlan.Pt(x, y, h) : high;
	}

	// ---------------------------------------------------------------- the map

	/** {"posts":[bot posts],"spots":[gate heights / depths],"doors":[traffic]} of one castle. */
	static String json(int castleId)
	{
		final StringBuilder sb = new StringBuilder("{\"posts\":[");
		boolean first = true;
		final long now = System.currentTimeMillis();
		for (Map.Entry<String, Post> e : POSTS.entrySet())
		{
			final Post p = e.getValue();
			if ((p.castleId() != castleId) || ((now - p.time()) > POST_TTL_MS))
			{
				continue;
			}
			sb.append(first ? "" : ",").append("{\"bot\":").append(AiLlm.jsonString(e.getKey())).append(",\"x\":").append(p.at().x()).append(",\"y\":").append(p.at().y()).append(",\"line\":\"").append(p.line().name().toLowerCase()).append("\",\"what\":").append(AiLlm.jsonString(p.what())).append('}');
			first = false;
		}
		sb.append("],\"spots\":[");
		first = true;
		for (Map.Entry<String, Spots> e : SPOTS.entrySet())
		{
			if (!e.getKey().startsWith(castleId + ":"))
			{
				continue;
			}
			final Spots sp = e.getValue();
			final String gate = e.getKey().substring(e.getKey().indexOf(':') + 1);
			if (sp.high != null)
			{
				sb.append(first ? "" : ",").append("{\"gate\":").append(AiLlm.jsonString(gate)).append(",\"kind\":\"high\",\"bad\":").append(sp.bad).append(",\"x\":").append(sp.high.x()).append(",\"y\":").append(sp.high.y()).append(",\"z\":").append(sp.high.z()).append('}');
				first = false;
			}
			if (sp.depth != null)
			{
				sb.append(first ? "" : ",").append("{\"gate\":").append(AiLlm.jsonString(gate)).append(",\"kind\":\"depth\",\"bad\":false,\"x\":").append(sp.depth.x()).append(",\"y\":").append(sp.depth.y()).append(",\"z\":").append(sp.depth.z()).append('}');
				first = false;
			}
		}
		return sb.append("],\"doors\":").append(AiSiegeDoors.json(castleId)).append('}').toString();
	}
}
