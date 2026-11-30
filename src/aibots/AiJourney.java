/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * World journeys (R5-W): every teleporter of kb\teleports.json + the road graph -> chains of walks, teleports and SoE from any
 * point A to B within the bot's adena. No Mobius core API here except reading Player / Npc positions.
 * Core 07.11b: /unstuck is a leg too (a player without SoE does it to get to town), and the walking is costed for the bot's
 * level (AiRoutes danger: roads next to much stronger aggressive monsters cost more).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.aibots.AiData.Zone;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * R5-W (ARCHITECTURE 17c): the world map of journeys - how a player gets from any point A to any point B.
 * <ul>
 * <li><b>Data</b>: {@code kb\teleports.json} (kb_teleports.py) - every teleporter an ordinary player may use: 20 town gatekeepers,
 * the gatekeepers outside towns, the dungeon teleporters (Siff into the Elven Ruins and Tiramisa back out, the Cruma Tower floors,
 * the Ivory Tower lifts) with the place they stand and each destination with its fee.</li>
 * <li><b>Plan</b> ({@link #reach}, {@link #toZone}, {@link #toPoint}): Dijkstra over "standing at a teleporter" states. From the
 * start the bot walks (the road graph of AiRoutes, any distance) to any teleporter, or reads a Scroll of Escape (no scroll -
 * casts /unstuck, Core 07.11b) first; every
 * teleport lands at its destination, from where it walks to the next teleporter or to the goal. Cost = walking units +
 * {@value #HOP_COST} per teleport + the fee; the sum of fees never goes over the adena the bot may spend. Chains of any length:
 * "walk 33 000 to Roxxy -> Elven Ruins (830) -> walk to Siff -> inside the ruins -> walk to the monsters".</li>
 * <li><b>Run</b> ({@link #advance}): the first leg of the plan only - walk to the teleporter and pay, or read the SoE. The caller
 * plans again after every teleport (the plan from the new place is the rest of the same chain, or better).</li>
 * </ul>
 * No core calls here except reading the Player / Npc (positions, adena) - the teleports go through AiBot.
 */
public final class AiJourney
{
	/** A teleport counts as this much walking (talking to the teleporter, loading). */
	static final int HOP_COST = 2000;
	/** Reading a Scroll of Escape counts as this much walking (the cast, loading). */
	static final int SOE_COST = 1500;
	/**
	 * Core 07.11b: /unstuck without a scroll (20 s of casting, AiBot.UNSTUCK_CAST_MS) counts as this much walking: from the Giran
	 * outskirts a player casts it and takes the gatekeeper in town rather than walks 10 000 to him.
	 */
	static final int UNSTUCK_COST = 3000;
	/** Each adena of a fee counts as this much walking (a bot does not pay 18 000 to save a short walk). */
	static final double FEE_WEIGHT = 1.0;
	/** Adena kept after paying (a few potions / shots). */
	static final int RESERVE = 100;
	/** A teleporter is talked to from this close. */
	static final int INTERACT = 200;
	/** The teleporter NPC is looked for this far around the place he stands. */
	private static final int NPC_SEARCH = 3000;

	/**
	 * @param name the list name or the datapack comment ("TI Dungeon outside -> inside")
	 * @param label the name players know ("Elven Ruins inside"; kb_teleports.py)
	 */
	public record Dest(String name, String label, int x, int y, int z, int fee, String list, int index)
	{
	}

	public record Teleporter(int npc, String name, int x, int y, int z, int town, String region, List<Dest> dests)
	{
		public String where()
		{
			if ((town < 0) && !dests.isEmpty() && dests.get(0).name().contains("->"))
			{
				return dests.get(0).name().substring(0, dests.get(0).name().indexOf("->")).trim(); // "TI Dungeon inside", "Cruma Tower 2nd floor"
			}
			return !region.isEmpty() ? region : (town >= 0 ? AiKb.townName(town) : AiRoutes.areaName(x, y));
		}
	}

	public enum Kind
	{
		TELEPORT,
		SOE,
		/** Core 07.11b: /unstuck to the nearest town (no Scroll of Escape in the bag). */
		UNSTUCK
	}

	/** One transport leg; the walk before it is implied (to the teleporter / nothing for SoE). */
	public record Leg(Kind kind, Teleporter tp, Dest dest)
	{
		public int fee()
		{
			return dest == null ? 0 : dest.fee();
		}

		public String text()
		{
			if (kind == Kind.SOE)
			{
				return "Scroll of Escape в город";
			}
			if (kind == Kind.UNSTUCK)
			{
				return "/unstuck в ближайший город";
			}
			return "у " + tp.name() + " (" + tp.where() + ") телепорт «" + dest.label() + "»" + (dest.fee() > 0 ? " за " + dest.fee() + " адены" : " (бесплатно)");
		}
	}

	/**
	 * A journey: the legs in order, total cost (walking units), fees, walking at the start / at the end.
	 * No legs = just walk ({@code cost} = walking cost, MAX if there is no way at all).
	 */
	public record Plan(double cost, List<Leg> legs, int fee, double firstWalk, double lastWalk)
	{
		public boolean walkOnly()
		{
			return legs.isEmpty();
		}

		public boolean exists()
		{
			return cost < Double.MAX_VALUE;
		}

		public Leg first()
		{
			return legs.isEmpty() ? null : legs.get(0);
		}

		/** Honest words for the chat and the log: "пешком ~33000 -> у Roxxy ... -> пешком ~1400 -> ... -> пешком ~800". */
		public String describe()
		{
			if (!exists())
			{
				return "дороги туда нет ни пешком, ни телепортами";
			}
			if (legs.isEmpty())
			{
				return "пешком ~" + (int) cost + " шагов";
			}
			final StringBuilder sb = new StringBuilder();
			if (firstWalk > 300)
			{
				sb.append("пешком ~").append((int) firstWalk).append(" -> ");
			}
			for (int i = 0; i < legs.size(); i++)
			{
				if (i > 0)
				{
					sb.append(" -> ");
				}
				sb.append(legs.get(i).text());
			}
			if (lastWalk > 300)
			{
				sb.append(" -> пешком ~").append((int) lastWalk);
			}
			if (fee > 0)
			{
				sb.append(" (всего ").append(fee).append(" адены)");
			}
			return sb.toString();
		}
	}

	private static volatile List<Teleporter> _teleporters = List.of();
	/** Road entry nodes of each teleporter (and their off-road cost), computed once per routes load. */
	private static final Map<Teleporter, double[][]> ENTRIES = new ConcurrentHashMap<>();
	/**
	 * Walking field from each destination point per level band (Dijkstra over the road graph), cached. Keyed by the point: many
	 * gatekeepers fly to the same place (kb 07.11: 244 destinations, 134 points; ~32 KB a field).
	 */
	private static final Map<FieldKey, AiRoutes.Field> ARRIVAL_FIELDS = new ConcurrentHashMap<>();
	private static final int MAX_ARRIVAL_FIELDS = 3000;

	private record FieldKey(int x, int y, int z, int band)
	{
	}

	private AiJourney()
	{
	}

	/** Called by AiData.loadKb with the parsed kb\teleports.json ({@code null}: only town gatekeepers of travel.json). */
	static void load(Object root)
	{
		ENTRIES.clear();
		ARRIVAL_FIELDS.clear();
		final List<Teleporter> list = new ArrayList<>();
		if (root != null)
		{
			for (Object t : AiData.getList(root, "teleporters"))
			{
				final List<Dest> dests = new ArrayList<>();
				for (Object d : AiData.getList(t, "dests"))
				{
					dests.add(new Dest(AiData.getString(d, "name", ""), AiData.getString(d, "label", AiData.getString(d, "name", "")), AiData.getInt(d, "x"), AiData.getInt(d, "y"), AiData.getInt(d, "z"), AiData.getInt(d, "fee"), AiData.getString(d, "list", "NORMAL"), AiData.getInt(d, "index")));
				}
				list.add(new Teleporter(AiData.getInt(t, "npc"), AiData.getString(t, "name", "?"), AiData.getInt(t, "x"), AiData.getInt(t, "y"), AiData.getInt(t, "z"), AiData.getInt(t, "town"), AiData.getString(t, "region", ""), Collections.unmodifiableList(dests)));
			}
		}
		else
		{
			// Old KB without teleports.json: the town gatekeepers of travel.json.
			final List<AiData.Town> towns = AiData.getTowns();
			for (int i = 0; i < towns.size(); i++)
			{
				final AiData.Town town = towns.get(i);
				final List<Dest> dests = new ArrayList<>();
				for (AiData.Hop h : town.hops())
				{
					dests.add(new Dest(h.name(), h.name(), h.x(), h.y(), h.z(), h.fee(), "NORMAL", dests.size()));
				}
				list.add(new Teleporter(town.gk(), String.valueOf(town.gk()), town.x(), town.y(), town.z(), i, "", Collections.unmodifiableList(dests)));
			}
		}
		_teleporters = Collections.unmodifiableList(list);
	}

	/** Road graph reloaded: cached fields and entries are stale. */
	static void clearCaches()
	{
		ENTRIES.clear();
		ARRIVAL_FIELDS.clear();
	}

	public static List<Teleporter> teleporters()
	{
		return _teleporters;
	}

	static String describeData()
	{
		int dests = 0;
		for (Teleporter t : _teleporters)
		{
			dests += t.dests().size();
		}
		return _teleporters.size() + " teleporters, " + dests + " destinations";
	}

	// ---------------------------------------------------------------- walking costs to a teleporter

	private static double[][] entries(Teleporter t)
	{
		return ENTRIES.computeIfAbsent(t, k ->
		{
			final AiRoutes.Node[] nodes = AiRoutes.nodes();
			final List<double[]> out = new ArrayList<>();
			for (AiRoutes.Node n : nodes)
			{
				if ((n != null) && AiRoutes.offroad(n.x(), n.y(), n.z(), k.x(), k.y(), k.z(), AiRoutes.ENTRY_RADIUS))
				{
					out.add(new double[]
					{
						n.id(),
						Math.hypot(n.x() - k.x(), n.y() - k.y()) * AiRoutes.OFFROAD
					});
				}
			}
			if (out.isEmpty())
			{
				// Underground teleporters (Tiramisa at z -5952): the nodes near are entered without the slope check, like AiRoutes.
				for (AiRoutes.Node n : nodes)
				{
					final double d = (n == null) ? Double.MAX_VALUE : Math.hypot(n.x() - k.x(), n.y() - k.y());
					if (d <= AiRoutes.RELAXED_ENTRY_RADIUS)
					{
						out.add(new double[]
						{
							n.id(),
							d * AiRoutes.RELAXED_OFFROAD
						});
					}
				}
			}
			return out.toArray(new double[0][]);
		});
	}

	/** Walking cost from the field's point to a teleporter (MAX if no way). */
	static double walk(AiRoutes.Field f, Teleporter t)
	{
		if (AiRoutes.offroad(f.x, f.y, f.z, t.x(), t.y(), t.z(), AiRoutes.NEAR_WALK))
		{
			return Math.hypot(t.x() - f.x, t.y() - f.y);
		}
		double best = Double.MAX_VALUE;
		if (f.dist != null)
		{
			for (double[] e : entries(t))
			{
				final double d = f.dist[(int) e[0]];
				if (d < Double.MAX_VALUE)
				{
					best = Math.min(best, d + e[1]);
				}
			}
		}
		return best;
	}

	static AiRoutes.Field arrivalField(Dest d, int band)
	{
		if (ARRIVAL_FIELDS.size() > MAX_ARRIVAL_FIELDS)
		{
			ARRIVAL_FIELDS.clear(); // Memory guard; normally ~134 points x the level bands in play.
		}
		return ARRIVAL_FIELDS.computeIfAbsent(new FieldKey(d.x(), d.y(), d.z(), band), k -> AiRoutes.bandField(k.x(), k.y(), k.z(), k.band()));
	}

	// ---------------------------------------------------------------- planning

	/** A place the bot can stand at after some legs (the start, after SoE, after a teleport): its field and how it got there. */
	public record Arrival(AiRoutes.Field field, double cost, int fee, List<Leg> legs, double firstWalk)
	{
	}

	/** Everything reachable from one start with one budget: compute once, then ask for any number of goals. */
	public static final class Reach
	{
		final AiRoutes.Field start;
		final List<Arrival> arrivals;

		Reach(AiRoutes.Field start, List<Arrival> arrivals)
		{
			this.start = start;
			this.arrivals = arrivals;
		}

		public List<Arrival> arrivals()
		{
			return arrivals;
		}
	}

	/**
	 * @param start walking field of the bot's place (AiRoutes.field)
	 * @param budget adena the bot may spend on fees (its adena minus the reserve; 0 = walking only, Long.MAX_VALUE = "if rich")
	 * @param soe where a Scroll of Escape / an /unstuck would take the bot (AiBot.escapeArrival: [x, y, z, 1 = scroll / 0 =
	 *            /unstuck]), {@code null} if it may not (in town, dead); the walking is costed for the start field's level band
	 */
	public static Reach reach(AiRoutes.Field start, long budget, int[] soe)
	{
		final List<Arrival> arrivals = new ArrayList<>();
		arrivals.add(new Arrival(start, 0, 0, List.of(), 0));
		final List<Teleporter> tps = _teleporters;
		final int n = tps.size();
		if ((n == 0) && (soe == null))
		{
			return new Reach(start, arrivals);
		}
		final double[] best = new double[n];
		final int[] fee = new int[n];
		final double[] firstWalk = new double[n];
		@SuppressWarnings("unchecked")
		final List<Leg>[] legs = new List[n];
		Arrays.fill(best, Double.MAX_VALUE);
		for (int i = 0; i < n; i++)
		{
			best[i] = walk(start, tps.get(i));
			legs[i] = List.of();
			firstWalk[i] = best[i];
		}
		if (soe != null)
		{
			final AiRoutes.Field sf = AiRoutes.bandField(soe[0], soe[1], soe[2], start.band);
			final boolean scroll = (soe.length < 4) || (soe[3] != 0);
			final int escapeCost = scroll ? SOE_COST : UNSTUCK_COST;
			final List<Leg> soeLegs = List.of(new Leg(scroll ? Kind.SOE : Kind.UNSTUCK, null, null));
			arrivals.add(new Arrival(sf, escapeCost, 0, soeLegs, 0));
			for (int i = 0; i < n; i++)
			{
				final double c = escapeCost + walk(sf, tps.get(i));
				if (c < best[i])
				{
					best[i] = c;
					legs[i] = soeLegs;
					firstWalk[i] = 0;
				}
			}
		}
		final boolean[] done = new boolean[n];
		final Map<Dest, Arrival> byDest = new HashMap<>();
		while (true)
		{
			int u = -1;
			for (int i = 0; i < n; i++)
			{
				if (!done[i] && (best[i] < Double.MAX_VALUE) && ((u < 0) || (best[i] < best[u])))
				{
					u = i;
				}
			}
			if (u < 0)
			{
				break;
			}
			done[u] = true;
			final Teleporter tp = tps.get(u);
			for (Dest d : tp.dests())
			{
				if (((long) fee[u] + d.fee()) > budget)
				{
					continue;
				}
				final double c = best[u] + HOP_COST + (d.fee() * FEE_WEIGHT);
				final Arrival old = byDest.get(d);
				if ((old != null) && (old.cost() <= c))
				{
					continue;
				}
				final List<Leg> l = new ArrayList<>(legs[u]);
				l.add(new Leg(Kind.TELEPORT, tp, d));
				final Arrival arr = new Arrival(arrivalField(d, start.band), c, fee[u] + d.fee(), Collections.unmodifiableList(l), firstWalk[u]);
				byDest.put(d, arr);
				for (int k = 0; k < n; k++)
				{
					if (done[k])
					{
						continue;
					}
					final double w = walk(arr.field(), tps.get(k));
					if ((w < Double.MAX_VALUE) && ((c + w) < best[k]))
					{
						best[k] = c + w;
						fee[k] = arr.fee();
						legs[k] = arr.legs();
						firstWalk[k] = arr.firstWalk();
					}
				}
			}
		}
		arrivals.addAll(byDest.values());
		return new Reach(start, arrivals);
	}

	/** Cheapest journey to the nearest spot of the zone. */
	public static Plan toZone(Reach r, Zone zone)
	{
		Plan best = new Plan(Double.MAX_VALUE, List.of(), 0, 0, 0);
		for (Arrival a : r.arrivals)
		{
			if (a.cost() >= best.cost())
			{
				continue;
			}
			final double w = a.field().zoneCost(zone);
			if ((w < Double.MAX_VALUE) && ((a.cost() + w) < best.cost()))
			{
				best = new Plan(a.cost() + w, a.legs(), a.fee(), a.legs().isEmpty() ? w : a.firstWalk(), w);
			}
		}
		return best;
	}

	/**
	 * Cheapest journey to a point (an NPC, a player, a named place). The road exits of the point are found once (nodes within
	 * ENTRY_RADIUS without a cliff; none - the nodes within RELAXED_ENTRY_RADIUS, like AiRoutes for underground places), then each
	 * arrival costs only a look at those nodes.
	 */
	public static Plan toPoint(Reach r, int x, int y, int z)
	{
		final double[][] exits = exits(x, y, z);
		Plan best = new Plan(Double.MAX_VALUE, List.of(), 0, 0, 0);
		for (Arrival a : r.arrivals)
		{
			if (a.cost() >= best.cost())
			{
				continue;
			}
			final AiRoutes.Field f = a.field();
			double w = AiRoutes.offroad(f.x, f.y, f.z, x, y, z, AiRoutes.NEAR_WALK) ? Math.hypot(x - f.x, y - f.y) : Double.MAX_VALUE;
			if (f.dist != null)
			{
				for (double[] e : exits)
				{
					final double d = f.dist[(int) e[0]];
					if (d < Double.MAX_VALUE)
					{
						w = Math.min(w, d + e[1]);
					}
				}
			}
			if ((w < Double.MAX_VALUE) && ((a.cost() + w) < best.cost()))
			{
				best = new Plan(a.cost() + w, a.legs(), a.fee(), a.legs().isEmpty() ? w : a.firstWalk(), w);
			}
		}
		return best;
	}

	/** Road nodes a point is walked to from: [node id, off-road cost]. */
	static double[][] exits(int x, int y, int z)
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final List<double[]> out = new ArrayList<>();
		for (AiRoutes.Node n : nodes)
		{
			if ((n != null) && AiRoutes.offroad(n.x(), n.y(), n.z(), x, y, z, AiRoutes.ENTRY_RADIUS))
			{
				out.add(new double[]
				{
					n.id(),
					Math.hypot(n.x() - x, n.y() - y) * AiRoutes.OFFROAD
				});
			}
		}
		if (out.isEmpty())
		{
			for (AiRoutes.Node n : nodes)
			{
				final double d = (n == null) ? Double.MAX_VALUE : Math.hypot(n.x() - x, n.y() - y);
				if (d <= AiRoutes.RELAXED_ENTRY_RADIUS)
				{
					out.add(new double[]
					{
						n.id(),
						d * AiRoutes.RELAXED_OFFROAD
					});
				}
			}
		}
		return out.toArray(new double[0][]);
	}

	/** Budget for fees: the bot's adena minus the reserve (never negative). */
	public static long budget(long adena)
	{
		return Math.max(0, adena - RESERVE);
	}

	/** One-call plan for the chat / KB ("как добраться до X"): from (x, y, z) with this adena, SoE as given. */
	public static Plan plan(int x, int y, int z, long adena, int[] soe, int tx, int ty, int tz)
	{
		return plan(x, y, z, 0, adena, soe, tx, ty, tz);
	}

	/** @param level the bot's level (danger-aware walking, AiRoutes.band; 0 = no danger costs) */
	public static Plan plan(int x, int y, int z, int level, long adena, int[] soe, int tx, int ty, int tz)
	{
		return toPoint(reach(AiRoutes.field(x, y, z, level), budget(adena), soe), tx, ty, tz);
	}

	// ---------------------------------------------------------------- named places

	/** A place a player can name: a teleport destination, a hunting zone, a town. */
	public record Place(String name, int x, int y, int z, String kind)
	{
	}

	/** A place with its match score (AiKb.placeScore: 100+ = the whole name is in the text). */
	public record Scored(Place place, int score)
	{
	}

	/**
	 * The place a player named ("Elven Ruins", "эльфийские руины", "крума"): glossary slang of kind "place" adds the game name
	 * («крума» -> Cruma Tower); then teleport destinations (players name places by the gatekeeper lists), hunting zones, towns.
	 * @return the best place, or {@code null}
	 */
	public static Place findPlace(String text)
	{
		final List<Scored> list = findPlaces(text, 1);
		return list.isEmpty() ? null : list.get(0).place();
	}

	/** The best {@code limit} places for the text, one per name, best first. */
	/**
	 * Russian place names with endings ("в круму", "эльфийские руины", "до Хейна"): normalised stem pattern -> the game name.
	 * The glossary has the slang in one form only («крума»); these catch the declined forms of the common places.
	 */
	private static final String[][] PLACE_SLANG =
	{
		{"\\bkrum\\w*",	"cruma tower"},
		{"\\belf\\w* ruin\\w*|\\bruin\\w* elf\\w*",	"elven ruins"},
		{"\\bruin\\w* otchayan\\w*",	"ruins of despair"},
		{"\\bruin\\w* agoni\\w*",	"ruins of agony"},
		{"\\bmurav\\w*",	"ant nest"},
		{"\\bti\\b|\\bgovoryashch\\w* ostrov\\w*|\\btolking\\w*",	"talking island"},
		{"\\bheyn\\w*|\\bhein\\w*",	"heine"},
		{"\\bshut+gart\\w*",	"schuttgart"},
		{"\\brun\\w*\\b(?! ?ruin)",	"rune"},
		{"\\bgludin\\w*",	"gludin"},
		{"\\bgludio\\w*",	"gludio"},
		{"\\bgiran\\w*",	"giran"},
		{"\\bdion\\w*",	"dion"},
		{"\\boren\\w*",	"oren"},
		{"\\baden\\w*",	"aden"},
		{"\\bgoddard\\w*",	"goddard"},
		{"\\bdolin\\w* geroev",	"valley of heroes"},
		{"\\bbashn\\w* slonov\\w*|\\bivory\\w*|\\bbashn\\w* iz slonov\\w*",	"ivory tower"},
		{"\\bkladbishch\\w*",	"cemetery"},
		{"\\bpustyn\\w*",	"desert"},
		{"\\bdvarf\\w*|\\bgnom\\w*",	"dwarven village"},
		{"\\bork\\w* derevn\\w*|\\borkov\\w* derevn\\w*",	"orc village"},
		{"\\btemn\\w* elf\\w*|\\bdark elf\\w*",	"dark elf village"},
		{"\\belf\\w* derevn\\w*|\\bderevn\\w* elf\\w*",	"elven village"},
		{"\\bderevn\\w* ohotnik\\w*|\\bhunters\\w*",	"hunters village"}
	};

	private static final java.util.regex.Pattern[] SLANG_PATTERNS = new java.util.regex.Pattern[PLACE_SLANG.length];
	static
	{
		for (int i = 0; i < PLACE_SLANG.length; i++)
		{
			SLANG_PATTERNS[i] = java.util.regex.Pattern.compile(PLACE_SLANG[i][0]);
		}
	}

	/** The normalised text plus the game names of the place slang in it. */
	static String placeQuery(String text)
	{
		final String n = AiKb.norm(text);
		final StringBuilder qb = new StringBuilder(AiKb.norm(AiKb.expand(text)));
		for (int i = 0; i < PLACE_SLANG.length; i++)
		{
			if (SLANG_PATTERNS[i].matcher(n).find())
			{
				qb.append(' ').append(PLACE_SLANG[i][1]);
			}
		}
		return qb.toString();
	}

	public static List<Scored> findPlaces(String text, int limit)
	{
		final StringBuilder qb = new StringBuilder(placeQuery(text));
		for (Map.Entry<String, List<AiLore.Sense>> e : AiLore.findTerms(text).entrySet())
		{
			for (AiLore.Sense sense : e.getValue())
			{
				if ("place".equals(sense.kind()) && !sense.refs().isEmpty())
				{
					qb.append(' ').append(AiKb.norm(sense.refs().split(" #")[0])); // «крума» -> "cruma tower"
				}
			}
		}
		final String q = qb.toString().trim();
		final List<Scored> out = new ArrayList<>();
		if (q.isBlank())
		{
			return out;
		}
		final Map<String, Scored> best = new HashMap<>();
		for (Teleporter t : _teleporters)
		{
			for (Dest d : t.dests())
			{
				final int s = Math.max(AiKb.placeScore(AiKb.norm(d.name()), q), AiKb.placeScore(AiKb.norm(d.label()), q));
				keep(best, new Place(d.label().isEmpty() ? d.name() : d.label(), d.x(), d.y(), d.z(), "телепорт"), s);
			}
		}
		for (Zone z : AiData.getZones())
		{
			final int[] spot = z.spots()[0];
			keep(best, new Place(z.name(), spot[0], spot[1], spot[2], "место охоты, мобы " + z.lvlMin() + "-" + z.lvlMax() + " ур."), AiKb.placeScore(AiKb.norm(z.name()), q) - 1);
		}
		for (int t = 0; t < AiData.getTowns().size(); t++)
		{
			final AiData.Town town = AiData.getTowns().get(t);
			final String name = AiKb.townName(t);
			keep(best, new Place(name, town.x(), town.y(), town.z(), "город"), AiKb.placeScore(AiKb.norm(name), q) + 2); // A town over its gatekeeper's arrival point.
		}
		out.addAll(best.values());
		out.sort((a, b) -> Integer.compare(b.score(), a.score()));
		// Only real matches: a partial one far below the best is another place sharing a word ("Elven Village" for "Elven Ruins").
		final int top = out.isEmpty() ? 0 : out.get(0).score();
		out.removeIf(p -> (p.score() < 37) || (p.score() < (top - 30)));
		return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
	}

	private static void keep(Map<String, Scored> best, Place place, int score)
	{
		if (score <= 0)
		{
			return;
		}
		final String key = AiKb.norm(place.name());
		final Scored old = best.get(key);
		if ((old == null) || (old.score() < score))
		{
			best.put(key, new Scored(place, score));
		}
	}

	/** The teleporter that flies to a named place (players say "тп в Глудин"): the cheapest destination whose name matches. */
	public record Offer(Teleporter tp, Dest dest)
	{
	}

	/**
	 * Teleports to the place the player named: the destinations within {@value #OFFER_RADIUS} of that place (AiJourney.findPlace),
	 * cheapest first.
	 */
	public static List<Offer> offers(String target)
	{
		final List<Offer> out = new ArrayList<>();
		final Place place = (target == null) || target.isBlank() ? null : findPlace(target);
		if (place == null)
		{
			return out;
		}
		for (Teleporter t : _teleporters)
		{
			for (Dest d : t.dests())
			{
				if ((Math.hypot(d.x() - place.x(), d.y() - place.y()) <= OFFER_RADIUS) && (Math.abs(d.z() - place.z()) < 1500))
				{
					out.add(new Offer(t, d));
				}
			}
		}
		out.sort((a, b) -> Integer.compare(a.dest().fee(), b.dest().fee()));
		return out;
	}

	private static final int OFFER_RADIUS = 3000;

	// ---------------------------------------------------------------- running a plan (first leg)

	public enum Step
	{
		/** Walking to the teleporter (or nothing to do: the plan is walking only). */
		MOVING,
		/** The leg is done (teleported / read SoE): plan again from here. */
		TELEPORTED,
		/** The leg failed (no way to the teleporter, he is not there, the fee): see {@link #lastFailure}. */
		FAILED
	}

	private static final Map<String, String> FAILURES = new ConcurrentHashMap<>();

	/** Why the last {@link #advance} of this bot failed (honest words). */
	static String lastFailure(AiBot bot)
	{
		return FAILURES.getOrDefault(bot.getName(), "");
	}

	/**
	 * Does the first leg of the plan: reads the SoE / casts /unstuck, or walks to the teleporter and pays him (like a player at his
	 * dialog).
	 * @param why what for, in plain Russian ("на охоту: X", "к Biotin")
	 */
	static Step advance(AiBot bot, Player me, Plan plan, String why)
	{
		final Leg leg = plan.first();
		if (leg == null)
		{
			return Step.MOVING;
		}
		if (leg.kind() == Kind.SOE)
		{
			if (bot.useEscapeScroll("journey: " + why))
			{
				bot.noteJourneyEscape(); // Core 07.11c: no second journey escape for a while (no SoE <-> edge-of-town loop).
				bot.getMove().reset();
				log(bot, "read SoE (" + why + "), plan was: " + plan.describe());
				return Step.TELEPORTED;
			}
			return fail(bot, "не смог прочитать Scroll of Escape");
		}
		if (leg.kind() == Kind.UNSTUCK)
		{
			if (bot.castUnstuck("journey: " + why))
			{
				bot.noteJourneyEscape(); // Core 07.11c: see AiBot.escapeArrival.
				bot.getMove().reset();
				log(bot, "cast /unstuck (" + why + "), plan was: " + plan.describe());
				return Step.TELEPORTED;
			}
			return fail(bot, "не смог сделать /unstuck");
		}
		final Teleporter tp = leg.tp();
		final Dest dest = leg.dest();
		final Npc npc = AiSocial.findNpc(me, (int) Math.min(30_000, Math.hypot(tp.x() - me.getX(), tp.y() - me.getY()) + NPC_SEARCH), n -> (n.getId() == tp.npc()) && (Math.hypot(n.getX() - tp.x(), n.getY() - tp.y()) < NPC_SEARCH));
		final int gx = npc != null ? npc.getX() : tp.x();
		final int gy = npc != null ? npc.getY() : tp.y();
		final int gz = npc != null ? npc.getZ() : tp.z();
		if (Math.hypot(me.getX() - gx, me.getY() - gy) > INTERACT)
		{
			final AiMove.Result r = bot.getMove().go(gx, gy, gz, INTERACT - 30, "идёт к " + tp.name() + ", чтобы улететь: " + dest.label() + " (" + why + ")");
			if (r == AiMove.Result.BLOCKED)
			{
				return fail(bot, "не дошёл до телепортиста " + tp.name() + " (" + tp.where() + ")");
			}
			return Step.MOVING;
		}
		if (npc == null)
		{
			return fail(bot, "на месте нет телепортиста " + tp.name());
		}
		if (me.getAdena() < dest.fee())
		{
			return fail(bot, "на телепорт «" + dest.label() + "» у " + tp.name() + " нужно " + dest.fee() + " адены, а у меня " + me.getAdena());
		}
		if (!bot.payAndTeleport(dest.fee(), new Location(dest.x(), dest.y(), dest.z()), npc))
		{
			return fail(bot, tp.name() + " не принял плату за «" + dest.label() + "»");
		}
		bot.getMove().reset();
		bot.event("travel", (dest.fee() > 0 ? "заплатил " + tp.name() + " " + dest.fee() + " адены и улетел" : "попросил " + tp.name() + " перенести меня") + ": " + dest.label() + " (" + why + ")");
		log(bot, "teleport " + tp.name() + " -> " + dest.name() + " fee " + dest.fee() + " (" + why + "), " + (plan.legs().size() - 1) + " leg(s) left of: " + plan.describe());
		FAILURES.remove(bot.getName());
		return Step.TELEPORTED;
	}

	private static Step fail(AiBot bot, String reason)
	{
		FAILURES.put(bot.getName(), reason);
		log(bot, "leg FAILED: " + reason);
		return Step.FAILED;
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "TRAVEL", "JOURNEY " + text);
		}
	}

	/** Lowercase helper for callers matching names. */
	static String lower(String s)
	{
		return s == null ? "" : s.toLowerCase(Locale.ROOT);
	}
}
