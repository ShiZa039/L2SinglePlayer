/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 26.11 (user quiz 26.11 "осады"): the plan of a castle for the bots - the way from the attackers' camp to the artifact and the
 * gates on it in order (outer -> inner -> the hall), a second way through a wall, the camp, the headquarters spot inside an HQ zone,
 * the gathering point outside the battlefield, the defenders' posts inside every gate, the Mass Gatekeeper of the defenders' room.
 * Body file (CLAUDE.md 2.3): castles, doors, zones, geodata, NPCs.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Artefact;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.zone.type.HqZone;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.mechanics.siege.Castle;

/**
 * The castle plans (ARCHITECTURE 18zj). Built once per castle on the background path worker ({@link AiPath#requestPlan}: the doors on
 * the way count as broken), kept for the server's life (doors and walls do not move).
 * <ul>
 * <li><b>Front</b>: the outer gate (every castle has its two {@code *_outter_*} halves); the line artifact -> outer gate points out.</li>
 * <li><b>Camp</b> 450 before the outer gate; <b>HQ</b> - the first point of that line inside an HQ zone of the castle (the core lets
 * Build Headquarters only there); <b>rally</b> - the first point outside the battlefield (the core sends everyone but the owner out of
 * the zone at the start, so a marching army waits there).</li>
 * <li><b>Route</b>: the way camp -> artifact with every gate open; the gates it crosses, in order, each with a point 320 before it
 * (attackers) and 320 behind it (defenders). <b>Wall route</b>: the same with the outer gate closed and one wall broken - the way the
 * user's "a strong side breaks a wall" takes (user quiz 26.11 #4).</li>
 * <li><b>Seal spot</b>: 100 before the artifact on the side the route comes from (Seal of Ruler reads within 200, not below it).</li>
 * <li><b>Defenders' room</b>: the castle's restart room (ResidenceTeleportZone) with its Mass Gatekeeper and where it sends them.</li>
 * </ul>
 */
final class AiSiegePlan
{
	private static final Logger LOGGER = Logger.getLogger(AiSiegePlan.class.getName());
	/** The castles' Mass Gatekeepers (ai/others/CastleTeleporter), by residence id - 1. */
	static final int[] MASS_GATEKEEPERS =
	{
		35095,
		35137,
		35179,
		35221,
		35266,
		35311,
		35355,
		35502,
		35547
	};
	private static final int CAMP_OUT = 450;
	private static final int POST = 320;
	private static final int SEAL_BACK = 100;
	private static final long PLAN_WAIT_MS = 60_000;

	/** A point with height. */
	record Pt(int x, int y, int z)
	{
		Location loc()
		{
			return new Location(x, y, z);
		}

		double dist(WorldObject o)
		{
			return Math.hypot(o.getX() - x, o.getY() - y);
		}

		double dist(Pt o)
		{
			return Math.hypot(o.x - x, o.y - y);
		}

		@Override
		public String toString()
		{
			return x + "," + y + "," + z;
		}
	}

	/** What the plan needs of a door (from the live Door or, in a test, from Doors.xml). */
	record DoorInfo(int id, String name, boolean wall, int[] nx, int[] ny, int bottom, int top, int x, int y)
	{
		static DoorInfo of(Door d)
		{
			final int[] nx = new int[4];
			final int[] ny = new int[4];
			for (int i = 0; i < 4; i++)
			{
				nx[i] = d.getX(i);
				ny[i] = d.getY(i);
			}
			return new DoorInfo(d.getId(), d.getTemplate().getName(), d.getTemplate().isWall(), nx, ny, d.getZMin(), d.getZMax(), d.getX(), d.getY());
		}

		/** The gate a half belongs to: the name without its last _00N. */
		String gateName()
		{
			final int i = name.lastIndexOf('_');
			return (i > 0) && name.substring(i + 1).chars().allMatch(Character::isDigit) ? name.substring(0, i) : name;
		}

		double distance(double px, double py)
		{
			double best = Double.MAX_VALUE;
			for (int i = 0; i < 4; i++)
			{
				final int j = (i + 1) % 4;
				best = Math.min(best, segDist(px, py, nx[i], ny[i], nx[j], ny[j]));
			}
			return best;
		}
	}

	/** One gate (one or two halves) or a wall. */
	static final class Gate
	{
		final String name;
		final boolean wall;
		final List<Integer> doors = new ArrayList<>();
		int x;
		int y;
		int z;
		/** Where the attackers stand to break it / where the defenders wait behind it. */
		Pt out;
		Pt in;
		/** Index of the crossing on the route line. */
		int at;
		/** Core 27.11: the defenders' archers and mages on the wall above it (null - none found, {@link #wallTried}). */
		volatile Pt wallTop;
		volatile boolean wallTried;
		/** Core 27.11: the wall post proved unreachable - the courtyard instead. */
		volatile boolean wallBad;

		Gate(String name, boolean wall)
		{
			this.name = name;
			this.wall = wall;
		}

		/** Passable: a half is broken or open (a hole of one half is enough to pass). */
		boolean down()
		{
			for (int id : doors)
			{
				final Door d = door(id);
				if ((d == null) || d.isDead() || d.isOpen())
				{
					return true;
				}
			}
			return false;
		}

		/**
		 * Core 27.11j (the test of 27.11 19:32:22: the defenders' keeper opened the inner gate for its men and the three attacking leaders
		 * ran at it - "прорыв" - and died there): broken - a half destroyed; an open gate the keeper can shut again is not a breach.
		 */
		boolean broken()
		{
			for (int id : doors)
			{
				final Door d = door(id);
				if ((d == null) || d.isDead())
				{
					return true;
				}
			}
			return false;
		}

		/** The half to hit: the alive closed one with the least HP. */
		Door target()
		{
			Door best = null;
			for (int id : doors)
			{
				final Door d = door(id);
				if ((d != null) && !d.isDead() && !d.isOpen() && ((best == null) || (d.getCurrentHp() < best.getCurrentHp())))
				{
					best = d;
				}
			}
			return best;
		}

		int hpPct()
		{
			double hp = 0;
			double max = 0;
			for (int id : doors)
			{
				final Door d = door(id);
				if (d != null)
				{
					hp += d.isDead() ? 0 : d.getCurrentHp();
					max += d.getMaxHp();
				}
			}
			return max <= 0 ? 0 : (int) Math.round((hp * 100) / max);
		}

		String label()
		{
			return (wall ? "стена " : "ворота ") + name.replaceAll("^[a-z]+_castle_", "");
		}
	}

	/** The plan of one castle. */
	static final class Plan
	{
		final int castleId;
		final String castleName;
		Pt art;
		Pt seal;
		Pt camp;
		Pt hq;
		Pt rally;
		Pt courtyard;
		Pt respawn;
		int gkNpcId;
		final List<Gate> route = new ArrayList<>();
		final List<Gate> wallRoute = new ArrayList<>();
		/**
		 * Core 27.11h (user quiz 27.11, round 8: "one dwarf on the gate, the others on the walls"): every wall a bypass way goes through, its
		 * gate (the out post from that way), the shortest way first - the machines' targets ({@code wallRoute} keeps the best way).
		 */
		final List<Gate> walls = new CopyOnWriteArrayList<>();
		List<int[]> line = List.of();
		List<int[]> wallLine = List.of();
		/** Core 27.11e: the seal spots the geodata search reached (AiSiegeSeal), best first; empty - the ring guess {@link #seal}. */
		volatile List<Pt> sealSpots = List.of();
		/** Core 27.11e: the foot of the stairs to the seal spots (null - one floor / not searched). */
		volatile Pt sealFoot;
		volatile boolean ready;
		String state = "planning";

		Plan(int castleId, String castleName)
		{
			this.castleId = castleId;
			this.castleName = castleName;
		}

		/** The first gate of the main route that still stands. */
		Gate nextGate()
		{
			for (Gate g : route)
			{
				if (!g.down())
				{
					return g;
				}
			}
			return null;
		}

		/** The first gate of the wall route that still stands (the wall itself first). */
		Gate nextWallGate()
		{
			for (Gate g : wallRoute)
			{
				if (!g.down())
				{
					return g;
				}
			}
			return null;
		}

		Gate wall()
		{
			return wallRoute.isEmpty() ? null : wallRoute.get(0);
		}

		/** Core 27.11j: the first gate of the main route not broken (an open one counts as standing). */
		Gate nextUnbroken()
		{
			for (Gate g : route)
			{
				if (!g.broken())
				{
					return g;
				}
			}
			return null;
		}

		/** Core 27.11j: the first gate of the wall route not broken. */
		Gate nextWallUnbroken()
		{
			for (Gate g : wallRoute)
			{
				if (!g.broken())
				{
					return g;
				}
			}
			return null;
		}

		/** Core 27.11j: the attack's breach - every gate of the main route, or of the wall route, is broken (not just open). */
		boolean breached()
		{
			return (nextUnbroken() == null) || (!wallRoute.isEmpty() && (nextWallUnbroken() == null));
		}

		/** The way to the artifact is open: every gate of the main route, or of the wall route, is down. */
		boolean open()
		{
			return (nextGate() == null) || (!wallRoute.isEmpty() && (nextWallGate() == null));
		}

		String describe()
		{
			final StringBuilder sb = new StringBuilder(castleName).append(": ").append(state);
			if (ready)
			{
				sb.append("; путь: ");
				for (Gate g : route)
				{
					sb.append(g.label()).append(" (").append(g.down() ? "пали" : g.hpPct() + "%").append(") → ");
				}
				sb.append("артефакт");
				if (!wallRoute.isEmpty())
				{
					sb.append("; в обход: ");
					for (Gate g : wallRoute)
					{
						sb.append(g.label()).append(" (").append(g.down() ? "пали" : g.hpPct() + "%").append(") → ");
					}
					sb.append("артефакт");
				}
				if (walls.size() > 1)
				{
					sb.append("; стены для машин: ");
					for (int i = 0; i < walls.size(); i++)
					{
						sb.append(i == 0 ? "" : ", ").append(walls.get(i).label()).append(" #").append(walls.get(i).doors.get(0));
					}
				}
			}
			return sb.toString();
		}
	}

	/** A plan in the making: the searches it waits for. */
	private static final class Build
	{
		final Plan plan;
		final List<DoorInfo> doors;
		AiPath.Ticket main;
		final Map<Integer, AiPath.Ticket> walls = new LinkedHashMap<>();
		final long started = System.currentTimeMillis();

		Build(Plan plan, List<DoorInfo> doors)
		{
			this.plan = plan;
			this.doors = doors;
		}
	}

	private static final Map<Integer, Plan> PLANS = new ConcurrentHashMap<>();
	private static final Map<Integer, Build> BUILDS = new ConcurrentHashMap<>();
	private static final Map<Integer, Door> DOOR_CACHE = new ConcurrentHashMap<>();

	private AiSiegePlan()
	{
	}

	static Door door(int id)
	{
		Door d = DOOR_CACHE.get(id);
		if (d == null)
		{
			d = org.l2jmobius.gameserver.data.xml.DoorData.getInstance().getDoor(id);
			if (d != null)
			{
				DOOR_CACHE.put(id, d);
			}
		}
		return d;
	}

	/** The castle's plan (maybe still being made: {@link Plan#ready}); the first call starts it. */
	static Plan of(Castle c)
	{
		if (c == null)
		{
			return null;
		}
		final Plan p = PLANS.get(c.getResidenceId());
		if (p != null)
		{
			return p;
		}
		final Plan np = new Plan(c.getResidenceId(), c.getName());
		PLANS.put(c.getResidenceId(), np);
		try
		{
			start(c, np);
		}
		catch (Exception e)
		{
			np.state = "ошибка плана: " + e;
			np.ready = true;
			LOGGER.warning("AiSiegePlan: " + c.getName() + " - " + e);
		}
		return np;
	}

	static Plan peek(int castleId)
	{
		return PLANS.get(castleId);
	}

	static Collection<Plan> all()
	{
		return PLANS.values();
	}

	/** Polls the searches of the plans in the making (AiSiege's fast tick). */
	static void tick()
	{
		for (Build b : BUILDS.values())
		{
			try
			{
				advance(b);
			}
			catch (Exception e)
			{
				b.plan.state = "ошибка плана: " + e;
				b.plan.ready = true;
				BUILDS.remove(b.plan.castleId);
				LOGGER.warning("AiSiegePlan: " + b.plan.castleName + " - " + e);
			}
		}
	}

	// ---------------------------------------------------------------- building

	private static void start(Castle c, Plan p)
	{
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		final List<DoorInfo> doors = new ArrayList<>();
		for (Door d : c.getDoors())
		{
			doors.add(DoorInfo.of(d));
			DOOR_CACHE.put(d.getId(), d);
		}
		if (art == null)
		{
			p.state = "нет артефакта";
			p.ready = true;
			return;
		}
		p.art = new Pt(art.getX(), art.getY(), art.getZ());
		final List<HqZone> hqs = new ArrayList<>();
		for (HqZone z : ZoneManager.getInstance().getAllZones(HqZone.class))
		{
			for (int i = 0; i < 6; i++)
			{
				final Location l = z.getZone().getRandomPoint();
				if ((l != null) && c.getZone().isInsideZone(l.getX(), l.getY()))
				{
					hqs.add(z);
					break;
				}
			}
		}
		final GeoEngine geo = GeoEngine.getInstance();
		final Geometry g = geometry(p.art, doors, (x, y) -> c.getZone().isInsideZone(x, y), (x, y) ->
		{
			for (HqZone z : hqs)
			{
				if (z.isInsideZone(x, y))
				{
					return true;
				}
			}
			return false;
		}, (x, y, z) -> geo.hasGeo(x, y) ? geo.getHeight(x, y, z) : z);
		if (g == null)
		{
			p.state = "нет внешних ворот";
			p.ready = true;
			return;
		}
		p.camp = g.camp;
		p.hq = g.hq;
		p.rally = g.rally;
		p.seal = g.seal;
		if ((p.hq == null) && !hqs.isEmpty())
		{
			Location best = null;
			for (HqZone z : hqs)
			{
				for (int i = 0; i < 40; i++)
				{
					final Location l = z.getZone().getRandomPoint();
					if ((l != null) && ((best == null) || (Math.hypot(l.getX() - p.camp.x(), l.getY() - p.camp.y()) < Math.hypot(best.getX() - p.camp.x(), best.getY() - p.camp.y()))))
					{
						best = l;
					}
				}
			}
			if (best != null)
			{
				p.hq = new Pt(best.getX(), best.getY(), geo.hasGeo(best.getX(), best.getY()) ? geo.getHeight(best.getX(), best.getY(), p.camp.z()) : p.camp.z());
			}
		}
		if (p.hq == null)
		{
			p.hq = p.camp;
		}
		// The defenders' room and its Mass Gatekeeper.
		try
		{
			final Location rs = c.getResidenceZone().getSpawnLoc();
			p.respawn = new Pt(rs.getX(), rs.getY(), rs.getZ());
			final Location cy = c.getTeleZone().getSpawnLoc();
			p.courtyard = new Pt(cy.getX(), cy.getY(), cy.getZ());
		}
		catch (Exception e)
		{
			// Some castles may lack a zone spawn - the defenders walk.
		}
		p.gkNpcId = MASS_GATEKEEPERS[Math.max(0, Math.min(MASS_GATEKEEPERS.length - 1, c.getResidenceId() - 1))];
		final Build b = new Build(p, doors);
		final Set<Integer> gates = new HashSet<>();
		for (DoorInfo d : doors)
		{
			if (!d.wall())
			{
				gates.add(d.id());
			}
		}
		b.main = AiPath.requestPlan(p.camp.x(), p.camp.y(), p.camp.z(), p.seal.x(), p.seal.y(), p.seal.z(), 120, gates, "siege plan " + c.getName());
		final Set<Integer> outer = outerIds(doors);
		for (DoorInfo w : doors)
		{
			if (w.wall())
			{
				final Set<Integer> pass = new HashSet<>(gates);
				pass.removeAll(outer);
				pass.add(w.id());
				// Core 27.11i (the test of 27.11 18:33: "стены для машин: wall #19210004, wall #19210004", the west wall missing - the way
				// "through the west wall" went through the east one): every other wall is shut for this wall's way too.
				final Set<Integer> closed = new HashSet<>(outer);
				for (DoorInfo o : doors)
				{
					if (o.wall() && (o.id() != w.id()))
					{
						closed.add(o.id());
					}
				}
				b.walls.put(w.id(), AiPath.requestPlan(p.camp.x(), p.camp.y(), p.camp.z(), p.seal.x(), p.seal.y(), p.seal.z(), 120, pass, outline(doors, closed), "siege wall plan " + c.getName()));
			}
		}
		p.state = "строится путь";
		BUILDS.put(c.getResidenceId(), b);
	}

	private static void advance(Build b)
	{
		final Plan p = b.plan;
		final boolean late = (System.currentTimeMillis() - b.started) > PLAN_WAIT_MS;
		if ((b.main != null) && !b.main.done && !late)
		{
			return;
		}
		for (AiPath.Ticket t : b.walls.values())
		{
			if ((t != null) && !t.done && !late)
			{
				return;
			}
		}
		BUILDS.remove(p.castleId);
		final List<int[]> line = (b.main == null) || (b.main.pts == null) ? null : b.main.pts;
		if (line != null)
		{
			p.line = line;
			p.route.addAll(gatesOn(line, b.doors, false));
			final int[] before = line.get(Math.max(0, line.size() - 6));
			p.seal = sealSpot(p.art, before, AiSiegePlan::ground);
		}
		else
		{
			p.route.addAll(fallbackRoute(p.art, b.doors));
		}
		// Core 27.11e (user 27.11 12:11: "they cannot go up the small stairs to the place of the cast"): the seal spots the geodata really
		// reaches from the floor before the artifact (Gludio: the round top of the stair, not the strip behind the rail).
		searchSeal(p, AiSiegeSeal.startOn(line, p.art));
		List<int[]> bestWall = null;
		List<Gate> bestGates = null;
		final Set<Integer> outer = outerIds(b.doors);
		final List<Object[]> allWalls = new ArrayList<>(); // {way length, the wall's gate}
		for (Map.Entry<Integer, AiPath.Ticket> e : b.walls.entrySet())
		{
			final AiPath.Ticket t = e.getValue();
			if ((t == null) || (t.pts == null))
			{
				continue;
			}
			final List<Gate> gs = gatesOn(t.pts, b.doors, true);
			if (gs.isEmpty() || !gs.get(0).wall || gs.stream().anyMatch(g -> g.doors.stream().anyMatch(outer::contains)))
			{
				continue;
			}
			// Core 27.11i: the wall this way was asked for (its gate object - the "wall" twins may hold the other wall's half too).
			final Gate own = gs.stream().filter(g -> g.wall && g.doors.contains(e.getKey())).findFirst().orElse(null);
			if (own == null)
			{
				continue;
			}
			allWalls.add(new Object[]
			{
				t.pts.size(),
				own,
				e.getKey()
			});
			if ((bestWall == null) || (t.pts.size() < bestWall.size()))
			{
				bestWall = t.pts;
				bestGates = gs;
			}
		}
		if (bestGates != null)
		{
			p.wallLine = bestWall;
			p.wallRoute.addAll(bestGates);
		}
		// Core 27.11h: every wall for the machines, the shortest way first (the best one is the very gate object of wallRoute).
		allWalls.sort((x, y) -> Integer.compare((int) x[0], (int) y[0]));
		final Set<Integer> listed = new HashSet<>();
		for (Object[] w : allWalls)
		{
			final Gate g = (Gate) w[1];
			if (!listed.contains((Integer) w[2]) && g.doors.stream().noneMatch(listed::contains)) // Core 27.11i: one entry per wall.
			{
				listed.add((Integer) w[2]);
				listed.addAll(g.doors);
				p.walls.add((bestGates != null) && !bestGates.isEmpty() && bestGates.get(0).doors.equals(g.doors) ? bestGates.get(0) : g);
			}
		}
		p.state = line == null ? "путь по геодате не найден - ворота по расстоянию до артефакта" : "готов";
		p.ready = true;
		LOGGER.info("AiSiegePlan: " + p.describe() + " | camp " + p.camp + ", HQ " + p.hq + ", rally " + p.rally + ", seal " + p.seal);
	}

	/**
	 * Core 27.11e: the seal spots from {@code from} (null - 400 before the artifact on the way's side, the ground below it); kept on the
	 * plan when found, {@link Plan#seal} becomes the best of them.
	 * @return the search's note for the log
	 */
	static String searchSeal(Plan p, Pt from)
	{
		if (p.art == null)
		{
			return "нет артефакта";
		}
		Pt start = from;
		if (start == null)
		{
			final Pt toward = p.camp != null ? p.camp : p.seal;
			final double a = toward == null ? 0 : Math.atan2(toward.y() - p.art.y(), toward.x() - p.art.x());
			final int x = p.art.x() + (int) (Math.cos(a) * 400);
			final int y = p.art.y() + (int) (Math.sin(a) * 400);
			start = new Pt(x, y, ground(x, y, p.art.z() - 60));
		}
		try
		{
			final int box = (int) Math.min(2400, Math.max(900, Math.hypot(start.x() - p.art.x(), start.y() - p.art.y()) + 400));
			final AiSiegeSeal.Result r = AiSiegeSeal.find(AiSiegeSeal.SERVER, p.art, start, box);
			if (!r.spots().isEmpty())
			{
				p.sealSpots = List.copyOf(r.spots());
				p.sealFoot = r.foot();
				p.seal = r.spots().get(0);
			}
			LOGGER.info("AiSiegePlan: " + p.castleName + " - печать по геодате от " + start + ": " + r.note());
			return r.note();
		}
		catch (Exception e)
		{
			LOGGER.warning("AiSiegePlan: " + p.castleName + " - seal search failed: " + e);
			return "ошибка поиска: " + e;
		}
	}

	/** Without a geodata way: the gates by their distance to the artifact, the farthest first (the old heuristic). */
	private static List<Gate> fallbackRoute(Pt art, List<DoorInfo> doors)
	{
		final Map<String, Gate> byName = new LinkedHashMap<>();
		for (DoorInfo d : doors)
		{
			if (d.wall() || !(d.name().contains("outter") || d.name().contains("inner")))
			{
				continue;
			}
			final Gate g = byName.computeIfAbsent(d.gateName(), n -> new Gate(n, false));
			g.doors.add(d.id());
			g.x = d.x();
			g.y = d.y();
			g.z = d.bottom();
		}
		final List<Gate> out = new ArrayList<>(byName.values());
		out.sort((a, b) -> Double.compare(Math.hypot(b.x - art.x(), b.y - art.y()), Math.hypot(a.x - art.x(), a.y - art.y())));
		for (Gate g : out)
		{
			final double a = Math.atan2(g.y - art.y(), g.x - art.x());
			g.out = new Pt(g.x + (int) (Math.cos(a) * POST), g.y + (int) (Math.sin(a) * POST), g.z);
			g.in = new Pt(g.x - (int) (Math.cos(a) * POST), g.y - (int) (Math.sin(a) * POST), g.z);
		}
		return out;
	}

	// ---------------------------------------------------------------- geometry (no live objects: a test feeds Doors.xml and zones)

	/** The points of the front. */
	record Geometry(Pt camp, Pt hq, Pt rally, Pt seal, Pt outer)
	{
	}

	interface Height
	{
		int at(int x, int y, int z);
	}

	static Set<Integer> outerIds(List<DoorInfo> doors)
	{
		final Set<Integer> ids = new HashSet<>();
		for (DoorInfo d : doors)
		{
			if (!d.wall() && d.name().contains("outter"))
			{
				ids.add(d.id());
			}
		}
		return ids;
	}

	/**
	 * Camp, HQ, rally and the first seal spot from the artifact and the outer gate.
	 * @param battlefield inside the castle's siege zone
	 * @param hqZone inside one of its HQ zones
	 */
	static Geometry geometry(Pt art, List<DoorInfo> doors, BiPredicate<Integer, Integer> battlefield, BiPredicate<Integer, Integer> hqZone, Height height)
	{
		double ox = 0;
		double oy = 0;
		int oz = 0;
		int n = 0;
		for (DoorInfo d : doors)
		{
			if (!d.wall() && d.name().contains("outter"))
			{
				ox += d.x();
				oy += d.y();
				oz = d.bottom();
				n++;
			}
		}
		if (n == 0)
		{
			return null;
		}
		ox /= n;
		oy /= n;
		final double len = Math.max(1, Math.hypot(ox - art.x(), oy - art.y()));
		final double dx = (ox - art.x()) / len;
		final double dy = (oy - art.y()) / len;
		final int cx = (int) (ox + (dx * CAMP_OUT));
		final int cy = (int) (oy + (dy * CAMP_OUT));
		final Pt camp = new Pt(cx, cy, height.at(cx, cy, oz + 32));
		Pt hq = null;
		for (int d = 200; d <= 7000; d += 100)
		{
			final int x = (int) (ox + (dx * d));
			final int y = (int) (oy + (dy * d));
			if (hqZone.test(x, y))
			{
				final int x2 = (int) (ox + (dx * (d + 250)));
				final int y2 = (int) (oy + (dy * (d + 250)));
				final boolean deeper = hqZone.test(x2, y2);
				hq = deeper ? new Pt(x2, y2, height.at(x2, y2, camp.z())) : new Pt(x, y, height.at(x, y, camp.z()));
				break;
			}
		}
		Pt rally = null;
		int outside = 0;
		for (int d = 300; d <= 14_000; d += 200)
		{
			final int x = (int) (ox + (dx * d));
			final int y = (int) (oy + (dy * d));
			outside = battlefield.test(x, y) ? 0 : outside + 1;
			if (outside >= 2)
			{
				final int x2 = (int) (ox + (dx * (d + 400)));
				final int y2 = (int) (oy + (dy * (d + 400)));
				rally = new Pt(x2, y2, height.at(x2, y2, camp.z()));
				break;
			}
		}
		if (rally == null)
		{
			final int x = (int) (ox + (dx * 3000));
			final int y = (int) (oy + (dy * 3000));
			rally = new Pt(x, y, height.at(x, y, camp.z()));
		}
		final int[] front =
		{
			(int) ox,
			(int) oy,
			oz
		};
		return new Geometry(camp, hq, rally, sealSpot(art, front, height), new Pt((int) ox, (int) oy, oz));
	}

	/**
	 * Where the leader reads the seal: the core wants him within 200 of the artifact, not below it and at most 45 above (the cast is
	 * refused otherwise). Points round the artifact, from the side the way comes ({@code from}) turning by 15 degrees, at 90-160 from
	 * it - the first whose ground is on the artifact's height (26.11 harness: at Dion the ground 100 before the artifact is 56 higher).
	 */
	static Pt sealSpot(Pt art, int[] from, Height height)
	{
		final double a0 = Math.atan2(from[1] - art.y(), from[0] - art.x());
		// Core 27.11d (Gludio 27.11: the 90-160 ring missed the artifact's balcony - the fallback put the leader under it): 30-180 from it,
		// the nearer rings first, the floor probed from 40 above the artifact.
		for (int r : new int[]
		{
			80,
			60,
			100,
			40,
			120,
			140,
			160,
			30,
			180
		})
		{
			for (int step = 0; step <= 24; step++)
			{
				final double a = a0 + Math.toRadians(15 * ((step + 1) / 2) * ((step % 2) == 1 ? 1 : -1));
				final int x = art.x() + (int) (Math.cos(a) * r);
				final int y = art.y() + (int) (Math.sin(a) * r);
				final int h = height.at(x, y, art.z() + 40);
				if ((h >= art.z()) && ((h - art.z()) <= 40))
				{
					return new Pt(x, y, h);
				}
			}
		}
		final int x = art.x() + (int) (Math.cos(a0) * SEAL_BACK);
		final int y = art.y() + (int) (Math.sin(a0) * SEAL_BACK);
		return new Pt(x, y, art.z());
	}

	/** The ground by the server's geodata (the guess where there is none). */
	static int ground(int x, int y, int z)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		return geo.hasGeo(x, y) ? geo.getHeight(x, y, z) : z;
	}

	/**
	 * The gates a cell line crosses, in order (two halves of a gate are one gate; a crossed half brings its twin), with the posts
	 * {@value #POST} before and behind each crossing taken from the line itself.
	 */
	static List<Gate> gatesOn(List<int[]> line, List<DoorInfo> doors, boolean withWalls)
	{
		final Map<String, Gate> found = new LinkedHashMap<>();
		for (int i = 1; i < line.size(); i++)
		{
			final int[] a = line.get(i - 1);
			final int[] b = line.get(i);
			for (DoorInfo d : doors)
			{
				if ((d.wall() && !withWalls) || (Math.max(a[2], b[2]) < (d.bottom() - 120)) || (Math.min(a[2], b[2]) > (d.top() + 120)))
				{
					continue;
				}
				if (!crosses(a, b, d))
				{
					continue;
				}
				final String key = d.gateName();
				Gate g = found.get(key);
				if (g == null)
				{
					g = new Gate(key, d.wall());
					g.at = i;
					g.x = d.x();
					g.y = d.y();
					g.z = (a[2] + b[2]) / 2;
					g.out = new Pt(line.get(Math.max(0, i - 6))[0], line.get(Math.max(0, i - 6))[1], line.get(Math.max(0, i - 6))[2]);
					g.in = new Pt(line.get(Math.min(line.size() - 1, i + 5))[0], line.get(Math.min(line.size() - 1, i + 5))[1], line.get(Math.min(line.size() - 1, i + 5))[2]);
					found.put(key, g);
				}
				if (!g.doors.contains(d.id()))
				{
					g.doors.add(d.id());
				}
			}
		}
		// Twins: the other half of every crossed gate.
		for (Gate g : found.values())
		{
			for (DoorInfo d : doors)
			{
				if (d.gateName().equals(g.name) && !g.doors.contains(d.id()) && (Math.hypot(d.x() - g.x, d.y() - g.y) < 500))
				{
					g.doors.add(d.id());
				}
			}
		}
		final List<Gate> out = new ArrayList<>(found.values());
		out.sort((x, y) -> Integer.compare(x.at, y.at));
		return out;
	}

	/** Points every 24 along the outlines of these doors - for a search that must take them as shut (AiPath's avoid points). */
	static List<int[]> outline(List<DoorInfo> doors, Set<Integer> ids)
	{
		final List<int[]> pts = new ArrayList<>();
		for (DoorInfo d : doors)
		{
			if (!ids.contains(d.id()))
			{
				continue;
			}
			for (int i = 0; i < 4; i++)
			{
				final int j = (i + 1) % 4;
				final double len = Math.hypot(d.nx()[j] - d.nx()[i], d.ny()[j] - d.ny()[i]);
				final int n = Math.max(1, (int) (len / 24));
				for (int k = 0; k <= n; k++)
				{
					pts.add(new int[]
					{
						d.nx()[i] + (int) (((d.nx()[j] - d.nx()[i]) * k) / (double) n),
						d.ny()[i] + (int) (((d.ny()[j] - d.ny()[i]) * k) / (double) n),
						d.bottom()
					});
				}
			}
		}
		return pts;
	}

	/** The segment a-b passes through the door's outline (or within 24 of it). */
	private static boolean crosses(int[] a, int[] b, DoorInfo d)
	{
		for (int i = 0; i < 4; i++)
		{
			final int j = (i + 1) % 4;
			if (segSegDist(a[0], a[1], b[0], b[1], d.nx()[i], d.ny()[i], d.nx()[j], d.ny()[j]) < 24)
			{
				return true;
			}
		}
		return false;
	}

	private static double segDist(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len2 = (dx * dx) + (dy * dy);
		double t = len2 == 0 ? 0 : (((px - ax) * dx) + ((py - ay) * dy)) / len2;
		t = Math.max(0, Math.min(1, t));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	private static double segSegDist(double ax, double ay, double bx, double by, double cx, double cy, double dx, double dy)
	{
		final double d1 = cross(cx, cy, dx, dy, ax, ay);
		final double d2 = cross(cx, cy, dx, dy, bx, by);
		final double d3 = cross(ax, ay, bx, by, cx, cy);
		final double d4 = cross(ax, ay, bx, by, dx, dy);
		if ((((d1 > 0) && (d2 < 0)) || ((d1 < 0) && (d2 > 0))) && (((d3 > 0) && (d4 < 0)) || ((d3 < 0) && (d4 > 0))))
		{
			return 0;
		}
		return Math.min(Math.min(segDist(ax, ay, cx, cy, dx, dy), segDist(bx, by, cx, cy, dx, dy)), Math.min(segDist(cx, cy, ax, ay, bx, by), segDist(dx, dy, ax, ay, bx, by)));
	}

	private static double cross(double ax, double ay, double bx, double by, double px, double py)
	{
		return ((bx - ax) * (py - ay)) - ((by - ay) * (px - ax));
	}

	// ---------------------------------------------------------------- the live castle

	/** The live Mass Gatekeeper of the castle (in the defenders' room), from the spawn table. */
	static Npc massGatekeeper(Plan p)
	{
		if (p == null)
		{
			return null;
		}
		for (org.l2jmobius.gameserver.entity.spawns.Spawn sp : org.l2jmobius.gameserver.data.SpawnTable.getInstance().getSpawns(p.gkNpcId))
		{
			final Npc n = sp.getLastSpawn();
			if ((n != null) && !n.isDead() && n.isSpawned())
			{
				return n;
			}
		}
		return null;
	}

	/** In the defenders' restart room of this castle (where the Mass Gatekeeper stands). */
	static boolean inRestartRoom(Castle c, Player p)
	{
		try
		{
			return (c.getTeleZone() != null) && c.getTeleZone().isInsideZone((org.l2jmobius.gameserver.interfaces.ILocational) p);
		}
		catch (Exception e)
		{
			return false;
		}
	}

	/** The castle by id. */
	static Castle castle(int id)
	{
		return CastleManager.getInstance().getCastleById(id);
	}
}
