/*
 * L2_Bot_Build - roads to the goals (E10, step 1): the offline generator and checker of kb\goal_roads.json. NOT part of the game
 * server: it is compiled together with the module (src\aibots) by tools\goal_roads_test\run.ps1 and walks the server geodata with the
 * module's own search (AiPath.searchNow) and the live hop rule (AiMove.reach "direct"). The server is not needed (no database, no
 * DoorData: the closed doors of Doors.xml come as data from kb\tools\kb_goal_roads.py).
 *
 * Usage (from any folder; java -Xmx..g -cp <module classes>;<server libs>):
 *   GoalRoadGen build <geodata dir> <work dir> <threads> <cells>
 *       reads work\goals.txt, cands.txt, ongraph.txt, cases.txt, doors.txt, water.txt (kb_goal_roads.py prepare);
 *       writes work\results.txt (deterministic) and work\timing.txt. Deep water (water.txt below the surface minus the wading depth) and
 *       the closed doors are no-go for the search; no walk from any anchor - the nearest one again with the doors open (BEHIND_DOOR),
 *       then through the water (WATER); a goal on a graph node (ongraph.txt) gets no search, only its "O" line
 *   GoalRoadGen check <geodata dir> <goal_roads.json> <work dir with doors.txt and water.txt> [--done]
 *       checks the file: format, keys, every hop by the live rule; "PART check OK N" and the last line
 *       "GOAL ROADS CHECK ALL OK (N)" or, with --done, "GOAL ROADS DONE goals=... badHops=N time=Ns"
 *   GoalRoadGen selftest <small geodata dir> <work dir of a small prepare> <threads> <cells>
 *       the seam of AiPath (searchNow against request, the cache of "no path within the budget", door shapes), the hop rule of
 *       generated roads, a repeated build gives the same results; writes work\results.txt for the assemble / check of the self-test
 */
package org.l2jmobius.gameserver.aibots;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

public class GoalRoadGen
{
	/** The goal counts as reached this close (2D) - kb_goal_roads.py ARRIVE. */
	static final int ARRIVE = 150;
	/** ...and at most this far in height from the goal's z. */
	static final int ARRIVE_DZ = 200;
	/** RouteGen.WADE_DEPTH: a point deeper than this under the surface of a water cuboid swims. */
	static final int WADE_DEPTH = 60;
	/** The search box of the closed doors (AiPath DOOR_MARGIN). */
	static final int DOOR_BOX = 6000;
	/** A door shape this close to a point of a path found with the doors open is "the door" when no hop crosses one. */
	static final int DOOR_NEAR = 300;
	static final Pattern WHY = Pattern.compile("^(NO_GEODATA|BEHIND_DOOR:\\d+|WATER|BUDGET|ISLAND|NO_ANCHOR|HOP)$");
	static final Map<String, Pattern> KEY = Map.of("npc", Pattern.compile("^npc:\\d+@-?\\d+,-?\\d+,-?\\d+$"), "spot", Pattern.compile("^spot:q\\d+/\\d+#\\d+$"), "rb", Pattern.compile("^rb:\\d+$"), "gb", Pattern.compile("^gb:\\d+$"));
	static final Set<String> FROM_KINDS = Set.of("arrival", "town", "node", "enter");

	record Goal(int index, String key, String kind, int ref, int x, int y, int z)
	{
	}

	record Cand(String group, String kind, int id, int x, int y, int z)
	{
	}

	record Case(String name, int goal, String kind, int x, int y, int z)
	{
	}

	/** One search from an anchor to a goal: OK / NOGEO / BUDGET / ISLAND / WATER / HOP / END. */
	static final class Attempt
	{
		String verdict;
		/** The walk (anchor first) when the search found one, even when a hop failed. */
		List<int[]> pts;
		int len;
		int lanes;
		int cells;
		long ms;
		String detail = "";

		boolean ok()
		{
			return "OK".equals(verdict);
		}
	}

	static final List<Goal> GOALS = new ArrayList<>();
	static final Map<Integer, List<Cand>> CANDS = new HashMap<>();
	static final List<Case> CASES = new ArrayList<>();
	static final List<AiPath.DoorShape> SHAPES = new ArrayList<>();
	static final Set<Integer> ALL_DOORS = new HashSet<>();
	/** Deep water as no-go volumes of the search: each water cuboid from its bottom up to its surface minus {@value #WADE_DEPTH}. */
	static AiPath.NoGo _water = new AiPath.NoGo(List.of());
	/** Goals standing on a graph node (ongraph.txt): goal index -> {node id, distance}. */
	static final Map<Integer, int[]> ONGRAPH = new HashMap<>();

	static int _ok;
	static int _bad;

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			code = run(args);
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("GOAL ROADS FAILED: " + e);
		}
		finally
		{
			System.out.flush();
			System.exit(code);
		}
	}

	static int run(String[] args) throws Exception
	{
		if (args.length < 3)
		{
			System.out.println("usage: GoalRoadGen build|check|selftest <geodata> ...");
			return 1;
		}
		GeoEngineConfig.GEODATA_PATH = Path.of(args[1]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = Files.createTempDirectory("goalroads_dp").toFile();
		ServerConfig.DATAPACK_ROOT.deleteOnExit(); // empty: no doors of the server, nothing is written into it
		final long t0 = System.currentTimeMillis();
		GeoEngine.getInstance();
		System.out.println("geodata loaded in " + ((System.currentTimeMillis() - t0) / 1000) + " s");
		switch (args[0])
		{
			case "build":
			{
				final Path work = Path.of(args[2]);
				loadWork(work);
				build(work, Integer.parseInt(args[3]), Integer.parseInt(args[4]), true);
				return 0;
			}
			case "check":
			{
				loadDoorsWater(Path.of(args[3]));
				return check(Path.of(args[2]), (args.length > 4) && "--done".equals(args[4]));
			}
			case "selftest":
			{
				return selftest(Path.of(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]));
			}
			default:
			{
				System.out.println("unknown mode: " + args[0]);
				return 1;
			}
		}
	}

	// ---------------------------------------------------------------------------------------------- input

	static List<String[]> rows(Path file) throws Exception
	{
		final List<String[]> out = new ArrayList<>();
		if (!Files.exists(file))
		{
			return out;
		}
		for (String line : Files.readString(file, StandardCharsets.UTF_8).split("\\r?\\n"))
		{
			final String s = line.trim();
			if (!s.isEmpty())
			{
				out.add(s.split("\\s+"));
			}
		}
		return out;
	}

	static void loadWork(Path work) throws Exception
	{
		GOALS.clear();
		CANDS.clear();
		CASES.clear();
		for (String[] p : rows(work.resolve("goals.txt")))
		{
			GOALS.add(new Goal(Integer.parseInt(p[0]), p[1], p[2], Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]), Integer.parseInt(p[6])));
		}
		for (String[] p : rows(work.resolve("cands.txt")))
		{
			CANDS.computeIfAbsent(Integer.parseInt(p[0]), k -> new ArrayList<>()).add(new Cand(p[1], p[2], Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]), Integer.parseInt(p[6])));
		}
		for (String[] p : rows(work.resolve("cases.txt")))
		{
			CASES.add(new Case(p[0], Integer.parseInt(p[1]), p[2], Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5])));
		}
		ONGRAPH.clear();
		for (String[] p : rows(work.resolve("ongraph.txt")))
		{
			ONGRAPH.put(Integer.parseInt(p[0]), new int[]
			{
				Integer.parseInt(p[1]),
				Integer.parseInt(p[2])
			});
		}
		loadDoorsWater(work);
		System.out.println("work: goals " + GOALS.size() + " (on the graph " + ONGRAPH.size() + "), candidates " + CANDS.values().stream().mapToInt(List::size).sum() + ", cases " + CASES.size() + ", closed doors " + SHAPES.size() + ", deep water volumes " + _water.count());
	}

	static void loadDoorsWater(Path work) throws Exception
	{
		SHAPES.clear();
		ALL_DOORS.clear();
		for (String[] p : rows(work.resolve("doors.txt")))
		{
			final int[] nx = new int[4];
			final int[] ny = new int[4];
			for (int i = 0; i < 4; i++)
			{
				nx[i] = Integer.parseInt(p[3 + (2 * i)]);
				ny[i] = Integer.parseInt(p[4 + (2 * i)]);
			}
			SHAPES.add(new AiPath.DoorShape(Integer.parseInt(p[0]), nx, ny, Integer.parseInt(p[1]), Integer.parseInt(p[2])));
			ALL_DOORS.add(Integer.parseInt(p[0]));
		}
		final List<int[]> boxes = new ArrayList<>();
		for (String[] p : rows(work.resolve("water.txt")))
		{
			// RouteGen.underWater: x, y in the cuboid and minZ <= z < maxZ - WADE_DEPTH swims.
			boxes.add(new int[]
			{
				Integer.parseInt(p[0]),
				Integer.parseInt(p[1]),
				Integer.parseInt(p[2]),
				Integer.parseInt(p[3]),
				Integer.parseInt(p[4]),
				Integer.parseInt(p[5]) - WADE_DEPTH
			});
		}
		_water = new AiPath.NoGo(boxes);
	}

	// ---------------------------------------------------------------------------------------------- rules

	/**
	 * The live hop rule: at most {@link AiMove#HOP} long, {@code "direct".equals(AiMove.reach(...))} (the geodata move check and the walls
	 * of the map editor), no closed door shape crossed (but {@code pass}), no deep water.
	 * @return {verdict, detail} - verdict HOP or WATER - or {@code null} when the hop is fine
	 */
	static String[] hopFault(int[] a, int[] b, Set<Integer> pass)
	{
		final double d = Math.hypot(b[0] - a[0], b[1] - a[1]);
		if (d > AiMove.HOP)
		{
			return new String[]
			{
				"HOP",
				"hop " + xyz(a) + " -> " + xyz(b) + " is " + (int) d + " long"
			};
		}
		final String way = AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], 0);
		if (!"direct".equals(way))
		{
			return new String[]
			{
				"HOP",
				"hop " + xyz(a) + " -> " + xyz(b) + " not straight (" + way + ")"
			};
		}
		if (AiPath.crossesShape(SHAPES, pass, a[0], a[1], a[2], b[0], b[1], b[2]))
		{
			return new String[]
			{
				"HOP",
				"hop " + xyz(a) + " -> " + xyz(b) + " crosses a closed door"
			};
		}
		final int[] w = _water.on(a[0], a[1], a[2], b[0], b[1], b[2]);
		if (w != null)
		{
			return new String[]
			{
				"WATER",
				"hop " + xyz(a) + " -> " + xyz(b) + " swims at " + xyz(w)
			};
		}
		return null;
	}

	/** Every hop of a walk and its end at the goal: {verdict, detail} of the first fault, or {@code null}. */
	static String[] roadFault(List<int[]> pts, int gx, int gy, int gz, Set<Integer> pass)
	{
		if (pts.size() < 2)
		{
			return new String[]
			{
				"END",
				"no hop"
			};
		}
		for (int i = 1; i < pts.size(); i++)
		{
			final String[] f = hopFault(pts.get(i - 1), pts.get(i), pass);
			if (f != null)
			{
				return new String[]
				{
					f[0],
					"#" + i + " " + f[1]
				};
			}
		}
		final int[] last = pts.get(pts.size() - 1);
		if ((Math.hypot(last[0] - gx, last[1] - gy) > ARRIVE) || (Math.abs(last[2] - gz) > ARRIVE_DZ))
		{
			return new String[]
			{
				"END",
				"ends at " + xyz(last) + ", " + (int) Math.hypot(last[0] - gx, last[1] - gy) + " from the goal, dz " + (last[2] - gz)
			};
		}
		return null;
	}

	/** Bit (slot + 2) for each lane slot -2..2 whose walk ({@link AiMove#lanes} from the anchor) passes the hop rule at every hop. */
	static int lanes(List<int[]> pts)
	{
		int mask = 0;
		final List<int[]> rest = pts.subList(1, pts.size());
		for (int slot = -(AiMove.LANE_SLOTS / 2); slot <= (AiMove.LANE_SLOTS / 2); slot++)
		{
			final List<int[]> lane = AiMove.lanes(rest, pts.get(0), slot, 0);
			int[] prev = pts.get(0);
			boolean ok = true;
			for (int[] p : lane)
			{
				if (hopFault(prev, p, Set.of()) != null)
				{
					ok = false;
					break;
				}
				prev = p;
			}
			if (ok)
			{
				mask |= 1 << (slot + (AiMove.LANE_SLOTS / 2));
			}
		}
		return mask;
	}

	static int length(List<int[]> pts)
	{
		double len = 0;
		for (int i = 1; i < pts.size(); i++)
		{
			len += Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
		}
		return (int) len;
	}

	/**
	 * One search from an anchor to a goal with the module's batch search, then the hop rule.
	 * @param water deep water is a no-go volume of the search (the normal attempt); {@code false} - only to tell WATER from other reasons
	 */
	static Attempt attempt(int fx, int fy, int fz, int gx, int gy, int gz, int cells, Set<Integer> pass, boolean water)
	{
		final Attempt a = new Attempt();
		final GeoEngine geo = GeoEngine.getInstance();
		final int sz = geo.hasGeo(fx, fy) ? geo.getHeight(fx, fy, fz) : fz;
		final AiPath.Ticket t = AiPath.searchNow(fx, fy, sz, gx, gy, gz, ARRIVE, cells, pass, SHAPES, water ? _water : null);
		if (t == null)
		{
			a.verdict = "NOGEO";
			a.detail = "no geodata at " + (geo.hasGeo(fx, fy) ? "the goal" : "the anchor");
			return a;
		}
		a.cells = t.expanded;
		a.ms = t.ms;
		if (t.pts == null)
		{
			a.verdict = t.budget ? "BUDGET" : "ISLAND";
			a.detail = t.budget ? "no path within " + cells + " cells" : "every reachable cell expanded";
			return a;
		}
		final List<int[]> pts = new ArrayList<>();
		pts.add(new int[]
		{
			fx,
			fy,
			sz
		});
		for (int[] p : t.pts)
		{
			final int[] last = pts.get(pts.size() - 1);
			if ((p[0] != last[0]) || (p[1] != last[1]) || (p[2] != last[2]))
			{
				pts.add(p.clone());
			}
		}
		a.pts = pts;
		a.len = length(pts);
		final String[] fault = roadFault(pts, gx, gy, gz, pass);
		if (fault != null)
		{
			a.verdict = fault[0];
			a.detail = fault[1];
			return a;
		}
		a.verdict = "OK";
		a.lanes = lanes(pts);
		a.detail = (pts.size() - 1) + " hops";
		return a;
	}

	/** The closed door of a walk found with every door open: the first one a hop crosses, else the nearest within {@value #DOOR_NEAR}. */
	static int doorOf(List<int[]> pts)
	{
		for (int i = 1; i < pts.size(); i++)
		{
			final int[] a = pts.get(i - 1);
			final int[] b = pts.get(i);
			for (AiPath.DoorShape d : SHAPES)
			{
				if (AiPath.crossesShape(List.of(d), Set.of(), a[0], a[1], a[2], b[0], b[1], b[2]))
				{
					return d.id();
				}
			}
		}
		int best = -1;
		double bestD = DOOR_NEAR;
		for (int[] p : pts)
		{
			for (AiPath.DoorShape d : SHAPES)
			{
				if ((p[2] < (d.zMin() - 200)) || (p[2] > (d.zMax() + 200)))
				{
					continue;
				}
				for (int i = 0; i < 4; i++)
				{
					final double dd = Math.hypot(d.nx()[i] - p[0], d.ny()[i] - p[1]);
					if (dd < bestD)
					{
						bestD = dd;
						best = d.id();
					}
				}
			}
		}
		return best;
	}

	static boolean doorsInBox(int x, int y, int tx, int ty)
	{
		for (AiPath.DoorShape d : SHAPES)
		{
			if ((d.nx()[0] >= (Math.min(x, tx) - DOOR_BOX)) && (d.nx()[0] <= (Math.max(x, tx) + DOOR_BOX)) && (d.ny()[0] >= (Math.min(y, ty) - DOOR_BOX)) && (d.ny()[0] <= (Math.max(y, ty) + DOOR_BOX)))
			{
				return true;
			}
		}
		return false;
	}

	/** No way with the doors closed: the same search with every door open; a walk found then is behind a door ({id, line} or null). */
	static String[] doorRetry(int fx, int fy, int fz, int gx, int gy, int gz, int cells)
	{
		if (!doorsInBox(fx, fy, gx, gy))
		{
			return null;
		}
		final Attempt a = attempt(fx, fy, fz, gx, gy, gz, cells, ALL_DOORS, true);
		final String line = "DOOR_RETRY:" + a.verdict + " " + a.cells + " " + a.detail;
		if (a.pts == null)
		{
			return new String[]
			{
				null,
				line
			};
		}
		final int door = doorOf(a.pts);
		return new String[]
		{
			door < 0 ? null : String.valueOf(door),
			line
		};
	}

	/**
	 * No way with deep water as a no-go volume: the same search through the water; a walk found then is WATER ({where, line}: where -
	 * the first point under deep water, {@code null} when the search finds no walk through the water either).
	 */
	static String[] waterRetry(int fx, int fy, int fz, int gx, int gy, int gz, int cells)
	{
		if (_water.isEmpty())
		{
			return null;
		}
		final Attempt a = attempt(fx, fy, fz, gx, gy, gz, cells, Set.of(), false);
		final String line = "WATER_RETRY:" + a.verdict + " " + a.cells + " " + a.detail;
		String where = null;
		if (a.pts != null)
		{
			for (int i = 1; (i < a.pts.size()) && (where == null); i++)
			{
				final int[] w = _water.on(a.pts.get(i - 1)[0], a.pts.get(i - 1)[1], a.pts.get(i - 1)[2], a.pts.get(i)[0], a.pts.get(i)[1], a.pts.get(i)[2]);
				if (w != null)
				{
					where = "found only through deep water (" + a.len + " long), it swims at " + xyz(w);
				}
			}
			if (where == null)
			{
				where = "found only without the water rule (" + a.len + " long): " + a.verdict + " " + a.detail;
			}
		}
		return new String[]
		{
			where,
			line
		};
	}

	// ---------------------------------------------------------------------------------------------- build

	/** The result lines of one goal (A attempts, R roads or N none) and its time. */
	static List<String> runGoal(Goal g, int cells, long[] ms)
	{
		final long start = System.currentTimeMillis();
		final List<String> lines = new ArrayList<>();
		final GeoEngine geo = GeoEngine.getInstance();
		final List<Cand> cs = CANDS.getOrDefault(g.index(), List.of());
		try
		{
			final int[] node = ONGRAPH.get(g.index());
			if (node != null)
			{
				lines.add("O " + g.index() + " " + node[0] + " " + node[1]); // Stands on a graph node: no road needed.
				return lines;
			}
			if (!geo.hasGeo(g.x(), g.y()))
			{
				lines.add("N " + g.index() + " NO_GEODATA no geodata at the goal");
				return lines;
			}
			if (cs.isEmpty())
			{
				lines.add("N " + g.index() + " NO_ANCHOR no arrival / town node and no main graph node within 40000");
				return lines;
			}
			final List<Object[]> roads = new ArrayList<>();
			Object[] bestNode = null;
			final List<Object[]> failed = new ArrayList<>();
			for (Cand c : cs)
			{
				final Attempt a = attempt(c.x(), c.y(), c.z(), g.x(), g.y(), g.z(), cells, Set.of(), true);
				lines.add("A " + g.index() + " " + c.id() + " " + a.verdict + " " + a.cells + " " + a.detail);
				if (!a.ok())
				{
					failed.add(new Object[]
					{
						c,
						a
					});
				}
				else if (c.group().startsWith("hub"))
				{
					roads.add(new Object[]
					{
						c,
						a
					});
				}
				else if ((bestNode == null) || (a.len < ((Attempt) bestNode[1]).len))
				{
					bestNode = new Object[]
					{
						c,
						a
					};
				}
			}
			if (bestNode != null)
			{
				roads.add(bestNode);
			}
			if (!roads.isEmpty())
			{
				for (Object[] r : roads)
				{
					final Cand c = (Cand) r[0];
					final Attempt a = (Attempt) r[1];
					final StringBuilder sb = new StringBuilder("R ").append(g.index()).append(' ').append(c.group()).append(' ').append(c.id()).append(' ').append(a.len).append(' ').append(a.lanes).append(' ').append(a.pts.size());
					for (int[] p : a.pts)
					{
						sb.append(' ').append(p[0]).append(',').append(p[1]).append(',').append(p[2]);
					}
					lines.add(sb.toString());
				}
				return lines;
			}
			lines.add(none(g, failed, cells, lines));
			return lines;
		}
		finally
		{
			ms[0] = System.currentTimeMillis() - start;
		}
	}

	/**
	 * Why a goal has no road (the attempts all failed): the "N" line. From the nearest anchor whose search found no walk: the doors
	 * open (BEHIND_DOOR), then through deep water (WATER); each retry adds its "A" line.
	 */
	static String none(Goal g, List<Object[]> failed, int cells, List<String> lines)
	{
		final Set<String> verdicts = new HashSet<>();
		Object[] nearest = null;
		double nearestD = Double.MAX_VALUE;
		String hopDetail = "";
		String waterDetail = "";
		for (Object[] f : failed)
		{
			final Cand c = (Cand) f[0];
			final Attempt a = (Attempt) f[1];
			verdicts.add(a.verdict);
			if ("WATER".equals(a.verdict) && waterDetail.isEmpty())
			{
				waterDetail = a.detail;
			}
			if (("HOP".equals(a.verdict) || "END".equals(a.verdict)) && hopDetail.isEmpty())
			{
				hopDetail = a.verdict + " " + a.detail;
			}
			final double d = Math.hypot(c.x() - g.x(), c.y() - g.y());
			if (("BUDGET".equals(a.verdict) || "ISLAND".equals(a.verdict)) && (d < nearestD))
			{
				nearestD = d;
				nearest = f;
			}
		}
		if (nearest != null)
		{
			final Cand c = (Cand) nearest[0];
			final String[] door = doorRetry(c.x(), c.y(), c.z(), g.x(), g.y(), g.z(), cells);
			if (door != null)
			{
				lines.add("A " + g.index() + " " + c.id() + " " + door[1]);
				if (door[0] != null)
				{
					return "N " + g.index() + " BEHIND_DOOR:" + door[0] + " found only with the doors open, from anchor " + c.id();
				}
			}
			final String[] water = waterRetry(c.x(), c.y(), c.z(), g.x(), g.y(), g.z(), cells);
			if (water != null)
			{
				lines.add("A " + g.index() + " " + c.id() + " " + water[1]);
				if (water[0] != null)
				{
					return "N " + g.index() + " WATER " + water[0] + ", from anchor " + c.id();
				}
			}
		}
		if (verdicts.contains("WATER"))
		{
			return "N " + g.index() + " WATER " + waterDetail;
		}
		if (verdicts.contains("HOP") || verdicts.contains("END"))
		{
			return "N " + g.index() + " HOP " + hopDetail;
		}
		if (verdicts.contains("BUDGET"))
		{
			return "N " + g.index() + " BUDGET no path within " + cells + " cells from " + failed.size() + " anchor(s)";
		}
		if (verdicts.contains("ISLAND"))
		{
			return "N " + g.index() + " ISLAND every reachable cell expanded from " + failed.size() + " anchor(s)";
		}
		return "N " + g.index() + " NO_GEODATA no geodata at the anchors";
	}

	static String runCase(Case k, int cells)
	{
		final Goal g = GOALS.get(k.goal());
		final Attempt a = attempt(k.x(), k.y(), k.z(), g.x(), g.y(), g.z(), cells, Set.of(), true);
		if (a.ok())
		{
			return "C " + k.name() + " ROAD " + a.len + " " + a.cells + " " + a.detail + ", lanes " + a.lanes + ", " + a.ms + " ms";
		}
		String verdict = a.verdict;
		String detail = a.detail + ", " + a.ms + " ms";
		if ("BUDGET".equals(a.verdict) || "ISLAND".equals(a.verdict))
		{
			final String[] door = doorRetry(k.x(), k.y(), k.z(), g.x(), g.y(), g.z(), cells);
			if ((door != null) && (door[0] != null))
			{
				verdict = "BEHIND_DOOR:" + door[0];
			}
			if (door != null)
			{
				detail += "; " + door[1];
			}
			if (!verdict.startsWith("BEHIND_DOOR"))
			{
				final String[] water = waterRetry(k.x(), k.y(), k.z(), g.x(), g.y(), g.z(), cells);
				if ((water != null) && (water[0] != null))
				{
					verdict = "WATER";
					detail += "; " + water[0];
				}
				else if (water != null)
				{
					detail += "; " + water[1];
				}
			}
		}
		return "C " + k.name() + " " + verdict + " " + a.len + " " + a.cells + " " + detail;
	}

	/** Every goal and case on {@code threads} threads; the result lines in goal order (no times in them). */
	static List<String> build(Path work, int threads, int cells, boolean write) throws Exception
	{
		final long t0 = System.currentTimeMillis();
		final int n = GOALS.size();
		@SuppressWarnings("unchecked")
		final List<String>[] results = new List[n];
		final long[] goalMs = new long[n];
		final String[] cases = new String[CASES.size()];
		final AtomicInteger done = new AtomicInteger();
		final AtomicInteger withRoad = new AtomicInteger();
		final AtomicLong peak = new AtomicLong();
		final ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads));
		for (int i = 0; i < n; i++)
		{
			final int index = i;
			pool.execute(() ->
			{
				final long[] ms = new long[1];
				List<String> lines;
				try
				{
					lines = runGoal(GOALS.get(index), cells, ms);
				}
				catch (Throwable e)
				{
					lines = List.of("N " + index + " HOP error " + e.toString().replace('\n', ' '));
				}
				results[index] = lines;
				goalMs[index] = ms[0];
				if (lines.stream().anyMatch(l -> l.startsWith("R ")))
				{
					withRoad.incrementAndGet();
				}
				final Runtime rt = Runtime.getRuntime();
				peak.accumulateAndGet(rt.totalMemory() - rt.freeMemory(), Math::max);
				final int d = done.incrementAndGet();
				if (write && (((d % 25) == 0) || (d == n)))
				{
					final long s = (System.currentTimeMillis() - t0) / 1000;
					System.out.println("progress " + d + "/" + n + " goals, with a road " + withRoad.get() + ", " + s + " s, eta " + ((s * (n - d)) / Math.max(1, d)) + " s, heap peak " + (peak.get() >> 20) + " MB");
				}
			});
		}
		for (int i = 0; i < cases.length; i++)
		{
			final int index = i;
			pool.execute(() ->
			{
				try
				{
					cases[index] = runCase(CASES.get(index), cells);
				}
				catch (Throwable e)
				{
					cases[index] = "C " + CASES.get(index).name() + " ERROR 0 0 " + e.toString().replace('\n', ' ');
				}
			});
		}
		pool.shutdown();
		pool.awaitTermination(48, TimeUnit.HOURS);
		final List<String> all = new ArrayList<>();
		for (List<String> r : results)
		{
			all.addAll(r);
		}
		for (String c : cases)
		{
			all.add(c);
		}
		final long seconds = (System.currentTimeMillis() - t0) / 1000;
		if (write)
		{
			try (BufferedWriter w = Files.newBufferedWriter(work.resolve("results.txt"), StandardCharsets.UTF_8))
			{
				for (String line : all)
				{
					w.write(line);
					w.write('\n');
				}
			}
			try (BufferedWriter w = Files.newBufferedWriter(work.resolve("timing.txt"), StandardCharsets.UTF_8))
			{
				for (int i = 0; i < n; i++)
				{
					w.write("G " + i + " " + goalMs[i] + "\n");
				}
				w.write("T " + seconds + " " + threads + " " + cells + "\n");
			}
			System.out.println("build: " + n + " goals, " + withRoad.get() + " with a road, " + cases.length + " cases, " + seconds + " s on " + threads + " threads (" + (n == 0 ? 0 : (seconds * 1000 * threads) / n) + " ms per goal on one thread), heap peak " + (peak.get() >> 20) + " MB");
		}
		return all;
	}

	// ---------------------------------------------------------------------------------------------- check

	static int num(Object o)
	{
		return o instanceof Double d ? d.intValue() : Integer.MIN_VALUE;
	}

	static int[] point(Object o)
	{
		if (!(o instanceof List<?> l) || (l.size() != 3))
		{
			return null;
		}
		final int[] p = new int[3];
		for (int i = 0; i < 3; i++)
		{
			if (!(l.get(i) instanceof Double d) || (d != Math.rint(d)))
			{
				return null;
			}
			p[i] = d.intValue();
		}
		return p;
	}

	static void expect(boolean c, String what)
	{
		if (c)
		{
			_ok++;
		}
		else
		{
			_bad++;
			if (_bad <= 60)
			{
				System.out.println("FAIL " + what);
			}
		}
	}

	static int check(Path file, boolean done) throws Exception
	{
		_ok = 0;
		_bad = 0;
		final Object root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		expect(num(AiData.get(root, "format")) == 1, "format is 1");
		final Object meta = AiData.get(root, "_meta");
		expect(meta instanceof Map<?, ?>, "_meta is an object");
		final Object params = AiData.get(meta, "params");
		expect(num(AiData.get(params, "hop")) == AiMove.HOP, "_meta.params.hop = AiMove.HOP");
		expect(num(AiData.get(params, "arrive")) == ARRIVE, "_meta.params.arrive = " + ARRIVE);
		expect(num(AiData.get(params, "limit")) > 0, "_meta.params.limit (cells) given");
		expect((AiData.get(root, "roads") instanceof List<?>) && (AiData.get(root, "none") instanceof List<?>), "roads and none are lists");
		final Map<String, Integer> counts = new LinkedHashMap<>();
		for (String k : List.of("goals", "road", "none", "door", "water", "budget", "nogeo", "island", "other", "ongraph", "roads", "hops"))
		{
			counts.put(k, 0);
		}
		final Set<String> roadKeys = new HashSet<>();
		int badHops = 0;
		int id = 0;
		for (Object r : AiData.getList(root, "roads"))
		{
			id++;
			final String key = AiData.getString(r, "key", "");
			final String kind = AiData.getString(r, "kind", "");
			final String where = "road " + id + " " + key;
			expect(num(AiData.get(r, "id")) == id, where + ": id " + id);
			expect(KEY.containsKey(kind) && KEY.get(kind).matcher(key).matches(), where + ": key matches kind " + kind);
			expect(num(AiData.get(r, "ref")) != Integer.MIN_VALUE, where + ": ref");
			expect(AiData.get(r, "name") instanceof String, where + ": name");
			final int[] to = point(AiData.get(r, "to"));
			expect(to != null, where + ": to");
			final Object from = AiData.get(r, "from");
			expect(FROM_KINDS.contains(AiData.getString(from, "kind", "")), where + ": from.kind");
			final int[] fromXyz = point(AiData.get(from, "xyz"));
			final List<int[]> pts = new ArrayList<>();
			boolean ptsOk = true;
			for (Object p : AiData.getList(r, "pts"))
			{
				final int[] q = point(p);
				ptsOk &= q != null;
				if (q != null)
				{
					pts.add(q);
				}
			}
			expect(ptsOk && (pts.size() >= 2), where + ": pts (at least 2 points of 3 integers)");
			if (!ptsOk || (pts.size() < 2) || (to == null))
			{
				continue;
			}
			expect((fromXyz != null) && (fromXyz[0] == pts.get(0)[0]) && (fromXyz[1] == pts.get(0)[1]) && (fromXyz[2] == pts.get(0)[2]), where + ": pts[0] = from.xyz");
			for (int i = 1; i < pts.size(); i++)
			{
				final String[] f = hopFault(pts.get(i - 1), pts.get(i), Set.of());
				if (f != null)
				{
					badHops++;
				}
				expect(f == null, where + ": hop #" + i + (f == null ? "" : " " + f[1]));
			}
			final int[] last = pts.get(pts.size() - 1);
			expect((Math.hypot(last[0] - to[0], last[1] - to[1]) <= ARRIVE) && (Math.abs(last[2] - to[2]) <= ARRIVE_DZ), where + ": ends within " + ARRIVE + " of the goal");
			expect(Math.abs(num(AiData.get(r, "len")) - length(pts)) <= 2, where + ": len = the walk's length");
			final int lanes = num(AiData.get(r, "lanes"));
			expect((lanes >= 0) && (lanes < 32) && ((lanes & 4) != 0), where + ": lanes mask (the road's own lane set)");
			if (roadKeys.add(key))
			{
				counts.merge("road", 1, Integer::sum);
			}
			counts.merge("roads", 1, Integer::sum);
			counts.merge("hops", pts.size() - 1, Integer::sum);
		}
		final Set<String> noneKeys = new HashSet<>();
		for (Object o : AiData.getList(root, "none"))
		{
			final String key = AiData.getString(o, "key", "");
			final String why = AiData.getString(o, "why", "");
			expect(KEY.values().stream().anyMatch(p -> p.matcher(key).matches()), "none " + key + ": key");
			expect(point(AiData.get(o, "to")) != null, "none " + key + ": to");
			expect(WHY.matcher(why).matches(), "none " + key + ": why " + why);
			expect(AiData.get(o, "detail") instanceof String, "none " + key + ": detail");
			expect(noneKeys.add(key) && !roadKeys.contains(key), "none " + key + ": once, and no road for it");
			counts.merge("none", 1, Integer::sum);
			final String head = why.contains(":") ? why.substring(0, why.indexOf(':')) : why;
			counts.merge(switch (head)
			{
				case "BEHIND_DOOR" -> "door";
				case "WATER" -> "water";
				case "BUDGET" -> "budget";
				case "NO_GEODATA" -> "nogeo";
				case "ISLAND" -> "island";
				default -> "other";
			}, 1, Integer::sum);
		}
		final Object written = AiData.get(meta, "counts");
		// Goals standing on a graph node are in neither list: their number is only in _meta.counts.
		final int ongraph = num(AiData.get(written, "ongraph"));
		expect(ongraph >= 0, "_meta.counts.ongraph given");
		counts.put("ongraph", Math.max(0, ongraph));
		counts.put("goals", counts.get("road") + counts.get("none") + counts.get("ongraph"));
		for (Map.Entry<String, Integer> e : counts.entrySet())
		{
			expect(num(AiData.get(written, e.getKey())) == e.getValue(), "_meta.counts." + e.getKey() + " = " + e.getValue());
		}
		System.out.println((_bad == 0 ? "PART check OK " + _ok : "PART check FAILED " + _bad + "/" + (_ok + _bad)));
		if (done)
		{
			System.out.println("GOAL ROADS DONE goals=" + counts.get("goals") + " road=" + counts.get("road") + " none=" + counts.get("none") + " (door=" + counts.get("door") + " water=" + counts.get("water") + " budget=" + counts.get("budget") + " nogeo=" + counts.get("nogeo") + " island=" + counts.get("island") + " other=" + counts.get("other") + ") ongraph=" + counts.get("ongraph") + " roads=" + counts.get("roads") + " hops=" + counts.get("hops") + " badHops=" + badHops + " time=" + num(AiData.get(meta, "time_s")) + "s");
		}
		else
		{
			System.out.println(_bad == 0 ? "GOAL ROADS CHECK ALL OK (" + _ok + ")" : "GOAL ROADS CHECK FAILED (" + _bad + "/" + (_ok + _bad) + ")");
		}
		return _bad == 0 ? 0 : 1;
	}

	// ---------------------------------------------------------------------------------------------- self-test

	static String xyz(int[] p)
	{
		return p[0] + "," + p[1] + "," + p[2];
	}

	static boolean samePath(List<int[]> a, List<int[]> b)
	{
		if ((a == null) || (b == null))
		{
			return a == b;
		}
		if (a.size() != b.size())
		{
			return false;
		}
		for (int i = 0; i < a.size(); i++)
		{
			if ((a.get(i)[0] != b.get(i)[0]) || (a.get(i)[1] != b.get(i)[1]) || (a.get(i)[2] != b.get(i)[2]))
			{
				return false;
			}
		}
		return true;
	}

	static long searches()
	{
		final String s = AiPath.stats();
		final int i = s.indexOf(": ");
		return Long.parseLong(s.substring(i + 2, s.indexOf(' ', i + 2)));
	}

	static AiPath.Ticket waitFor(AiPath.Ticket t) throws InterruptedException
	{
		final long end = System.currentTimeMillis() + 120_000;
		while ((t != null) && !t.done && (System.currentTimeMillis() < end))
		{
			Thread.sleep(5);
		}
		return t;
	}

	/** Region bounds of the small geodata: the first region file found. */
	static int[] regionBox(Path geo) throws Exception
	{
		try (var files = Files.list(geo))
		{
			for (Path f : (Iterable<Path>) files.sorted()::iterator)
			{
				final String name = f.getFileName().toString();
				if (name.matches("\\d+_\\d+\\.l2j"))
				{
					final String[] xy = name.substring(0, name.length() - 4).split("_");
					final int minX = (Integer.parseInt(xy[0]) - 20) << 15;
					final int minY = (Integer.parseInt(xy[1]) - 18) << 15;
					return new int[]
					{
						minX,
						minY,
						minX + 32768,
						minY + 32768
					};
				}
			}
		}
		return null;
	}

	/** A random point with geodata inside the box (margin from its sides), on the ground. */
	static int[] randomPoint(Random rnd, int[] box, int margin)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		for (int k = 0; k < 1000; k++)
		{
			final int x = box[0] + margin + rnd.nextInt((box[2] - box[0]) - (2 * margin));
			final int y = box[1] + margin + rnd.nextInt((box[3] - box[1]) - (2 * margin));
			if (geo.hasGeo(x, y))
			{
				return new int[]
				{
					x,
					y,
					geo.getHeight(x, y, 0)
				};
			}
		}
		return null;
	}

	/** Open flat ground: straight walks from the point 600 out in 8 directions all accepted. */
	static boolean open(int[] p)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		for (int k = 0; k < 8; k++)
		{
			final double ang = (Math.PI * k) / 4;
			final int x = p[0] + (int) (Math.cos(ang) * 600);
			final int y = p[1] + (int) (Math.sin(ang) * 600);
			if (!geo.hasGeo(x, y) || !"direct".equals(AiMove.reach(p[0], p[1], p[2], x, y, geo.getHeight(x, y, p[2]), 0)))
			{
				return false;
			}
		}
		return true;
	}

	static int selftest(Path work, int threads, int cells) throws Exception
	{
		_ok = 0;
		_bad = 0;
		final GeoEngine geo = GeoEngine.getInstance();
		final int[] box = regionBox(GeoEngineConfig.GEODATA_PATH);
		expect(box != null, "small geodata has a region file");
		if (box == null)
		{
			System.out.println("PART java FAILED " + _bad + "/" + (_ok + _bad));
			return 1;
		}

		// 1. Pure rules of the seam.
		expect(AiPath.doorStamp(new int[]
		{
			5,
			9,
			13
		}) == AiPath.doorStamp(new int[]
		{
			13,
			5,
			9
		}), "doorStamp: the same set in another order - the same stamp");
		expect(AiPath.doorStamp(new int[]
		{
			5,
			9
		}) != AiPath.doorStamp(new int[]
		{
			5,
			9,
			13
		}), "doorStamp: one door more closed - another stamp");
		expect(AiPath.doorStamp(new int[0]) != AiPath.doorStamp(new int[]
		{
			0
		}), "doorStamp: no door and door 0 differ");
		final AiPath.DoorShape bar = new AiPath.DoorShape(77, new int[]
		{
			-150,
			150,
			150,
			-150
		}, new int[]
		{
			-1,
			-1,
			1,
			1
		}, -100, 300);
		expect(AiPath.crossesShape(List.of(bar), Set.of(), 0, -500, 0, 0, 500, 0), "crossesShape: a walk through the door");
		expect(!AiPath.crossesShape(List.of(bar), Set.of(), 300, -500, 0, 300, 500, 0), "crossesShape: a walk beside it");
		expect(!AiPath.crossesShape(List.of(bar), Set.of(), 0, -500, 1000, 0, 500, 1000), "crossesShape: a walk far above it");
		expect(!AiPath.crossesShape(List.of(bar), Set.of(77), 0, -500, 0, 0, 500, 0), "crossesShape: a door in pass is open");

		// 2. searchNow against request on short pairs (the same search, the same budget: the same path; a bigger budget - the same path).
		final Random rnd = new Random(1213);
		int compared = 0;
		int found = 0;
		for (int k = 0; (k < 400) && (compared < 8); k++)
		{
			final int[] a = randomPoint(rnd, box, 3000);
			if ((a == null) || !open(a))
			{
				continue;
			}
			final double ang = rnd.nextDouble() * Math.PI * 2;
			final int dist = 1500 + rnd.nextInt(4500);
			final int bx = a[0] + (int) (Math.cos(ang) * dist);
			final int by = a[1] + (int) (Math.sin(ang) * dist);
			if (!geo.hasGeo(bx, by))
			{
				continue;
			}
			final int[] b =
			{
				bx,
				by,
				geo.getHeight(bx, by, a[2])
			};
			final AiPath.Ticket live = waitFor(AiPath.request(a[0], a[1], a[2], b[0], b[1], b[2], 100, 0, List.of(), "selftest"));
			final AiPath.Ticket now = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, AiPath.MAX_EXPAND, Set.of());
			final AiPath.Ticket big = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of());
			if ((live == null) || !live.done || (now == null) || (big == null))
			{
				expect(false, "searchNow vs request " + xyz(a) + " -> " + xyz(b) + ": all answered");
				continue;
			}
			compared++;
			if (live.pts != null)
			{
				found++;
			}
			expect(samePath(live.pts, now.pts), "searchNow (live budget) = request " + xyz(a) + " -> " + xyz(b) + ": " + live.describe() + " / " + now.describe());
			expect((live.pts == null) || samePath(live.pts, big.pts), "searchNow (" + cells + " cells) finds the same path where request found one " + xyz(a) + " -> " + xyz(b));
		}
		expect(compared >= 6, "searchNow vs request: at least 6 pairs compared (" + compared + ")");
		expect(found >= 3, "searchNow vs request: at least 3 pairs with a path (" + found + ")");

		// 3. The cache of "no path within the budget": a pair whose search runs out of the live budget.
		int[] start = null;
		int[] goal = null;
		for (int k = 0; (k < 400) && (goal == null); k++)
		{
			final int[] a = start != null ? start : randomPoint(rnd, box, 2000);
			if ((a == null) || !open(a))
			{
				continue;
			}
			start = a;
			final int[] b = randomPoint(rnd, box, 500);
			if ((b == null) || (Math.hypot(b[0] - a[0], b[1] - a[1]) < 4000) || (Math.hypot(b[0] - a[0], b[1] - a[1]) > AiPath.MAX_SPAN))
			{
				continue;
			}
			final AiPath.Ticket probe = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, AiPath.MAX_EXPAND, Set.of());
			if ((probe != null) && probe.budget)
			{
				goal = b;
			}
			else if ((k % 40) == 39)
			{
				start = null; // Another start now and then (a closed-in start never runs out of the budget).
			}
		}
		expect(goal != null, "a pair that runs out of the live budget found in the small world");
		if (goal != null)
		{
			final long s0 = searches();
			final AiPath.Ticket t1 = waitFor(AiPath.request(start[0], start[1], start[2], goal[0], goal[1], goal[2], 100, 0, List.of(), "selftest"));
			expect((t1 != null) && t1.done && (t1.pts == null) && t1.budget && (searches() == (s0 + 1)), "first request: a search, no path, out of budget (" + (t1 == null ? "null" : t1.describe()) + ")");
			final AiPath.Ticket t2 = AiPath.request(start[0], start[1], start[2], goal[0], goal[1], goal[2], 100, 0, List.of(), "selftest");
			expect((t2 != null) && t2.done && t2.budget && (t2.pts == null) && t2.why.startsWith("cached") && (searches() == (s0 + 1)), "second request of the same pair: answered from the cache, no search (" + (t2 == null ? "null" : t2.describe()) + ")");
			final int ox = goal[0] + (start[0] > goal[0] ? 1024 : -1024); // Towards the start: still inside the small world.
			final AiPath.Ticket other = waitFor(AiPath.request(start[0], start[1], start[2], ox, goal[1], geo.hasGeo(ox, goal[1]) ? geo.getHeight(ox, goal[1], goal[2]) : goal[2], 100, 0, List.of(), "selftest"));
			expect((other != null) && !other.why.startsWith("cached"), "another goal is not served by that answer");
			final long s1 = searches();
			AiWalls.set(null); // A new snapshot of the walls: another stamp.
			final AiPath.Ticket t3 = AiPath.request(start[0], start[1], start[2], goal[0], goal[1], goal[2], 100, 0, List.of(), "selftest");
			expect((t3 != null) && !t3.why.startsWith("cached"), "after a change of the walls: not from the cache");
			waitFor(t3);
			expect((t3 != null) && t3.done && t3.budget && (searches() == (s1 + 1)), "after a change of the walls: searched again (" + (t3 == null ? "null" : t3.describe()) + ")");
			final AiPath.Ticket t4 = AiPath.request(start[0], start[1], start[2], goal[0], goal[1], goal[2], 100, 0, List.of(), "selftest");
			expect((t4 != null) && t4.done && t4.why.startsWith("cached") && (searches() == (s1 + 1)), "then the new answer is served from the cache");
			final AiPath.Ticket withAvoid = AiPath.request(start[0], start[1], start[2], goal[0], goal[1], goal[2], 100, 0, List.of(new int[]
			{
				start[0] + 500,
				start[1],
				start[2]
			}), "selftest");
			expect((withAvoid != null) && !withAvoid.why.startsWith("cached"), "a request with avoid points is not served from the cache (as the paths)");
			waitFor(withAvoid);
		}

		// 4. Door shapes: a door across a straight walk on open ground - the batch search goes round it, a door in pass is open.
		boolean doorDone = false;
		for (int k = 0; (k < 600) && !doorDone; k++)
		{
			final int[] a = randomPoint(rnd, box, 3000);
			if ((a == null) || !open(a))
			{
				continue;
			}
			final int[] b =
			{
				a[0] + 1000,
				a[1],
				geo.getHeight(a[0] + 1000, a[1], a[2])
			};
			final int[] m =
			{
				a[0] + 500,
				a[1],
				geo.getHeight(a[0] + 500, a[1], a[2])
			};
			if (!open(b) || !open(m) || !"direct".equals(AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], 0)))
			{
				continue;
			}
			doorDone = true;
			final AiPath.DoorShape door = new AiPath.DoorShape(424242, new int[]
			{
				m[0] - 1,
				m[0] + 1,
				m[0] + 1,
				m[0] - 1
			}, new int[]
			{
				m[1] - 200,
				m[1] - 200,
				m[1] + 200,
				m[1] + 200
			}, m[2] - 100, m[2] + 300);
			final AiPath.Ticket bare = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of());
			final AiPath.Ticket shut = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of(), List.of(door));
			final AiPath.Ticket passed = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of(424242), List.of(door));
			expect((bare != null) && (bare.pts != null), "door shape: the bare walk is found");
			expect((shut != null) && (shut.pts != null), "door shape: a walk round the closed door is found");
			if ((bare != null) && (bare.pts != null) && (shut != null) && (shut.pts != null))
			{
				boolean crosses = AiPath.crossesShape(List.of(door), Set.of(), a[0], a[1], a[2], shut.pts.get(0)[0], shut.pts.get(0)[1], shut.pts.get(0)[2]);
				for (int i = 1; i < shut.pts.size(); i++)
				{
					crosses |= AiPath.crossesShape(List.of(door), Set.of(), shut.pts.get(i - 1)[0], shut.pts.get(i - 1)[1], shut.pts.get(i - 1)[2], shut.pts.get(i)[0], shut.pts.get(i)[1], shut.pts.get(i)[2]);
				}
				expect(!crosses, "door shape: no hop of the walk crosses the closed door");
				expect(shut.length() > (bare.length() + 50), "door shape: the walk round it is longer (" + (int) shut.length() + " > " + (int) bare.length() + ")");
				expect((passed != null) && samePath(bare.pts, passed.pts), "door shape in pass: the same walk as without it");
			}
		}
		expect(doorDone, "door shape: open ground for the door found");

		// 4b. No-go volumes (deep water): a volume across a straight walk is walked round, a goal inside it is not reached.
		boolean waterDone = false;
		for (int k = 0; (k < 600) && !waterDone; k++)
		{
			final int[] a = randomPoint(rnd, box, 3000);
			if ((a == null) || !open(a))
			{
				continue;
			}
			final int[] b =
			{
				a[0] + 1000,
				a[1],
				geo.getHeight(a[0] + 1000, a[1], a[2])
			};
			final int[] m =
			{
				a[0] + 500,
				a[1],
				geo.getHeight(a[0] + 500, a[1], a[2])
			};
			final int[] side =
			{
				a[0],
				a[1] + 300,
				geo.getHeight(a[0], a[1] + 300, a[2])
			};
			if (!open(b) || !open(m) || !"direct".equals(AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], 0)))
			{
				continue;
			}
			waterDone = true;
			final AiPath.NoGo pool = new AiPath.NoGo(List.of(new int[]
			{
				m[0] + 120,
				m[1] + 250,
				m[0] - 120,
				m[1] - 250,
				m[2] - 300,
				m[2] + 100
			}));
			expect((pool.count() == 1) && pool.inside(m[0], m[1], m[2]) && !pool.inside(m[0], m[1], m[2] + 200) && !pool.inside(m[0] + 200, m[1], m[2]), "NoGo.inside: inside the box (corners in any order) and its height range only");
			expect(new AiPath.NoGo(List.of(new int[]
			{
				0,
				0,
				10,
				10,
				5,
				5
			})).isEmpty(), "NoGo: a box without a height range is dropped");
			expect((pool.on(a[0], a[1], a[2], b[0], b[1], b[2]) != null) && (pool.on(a[0], a[1], a[2], side[0], side[1], side[2]) == null), "NoGo.on: a walk through the volume / beside it");
			final AiPath.Ticket bare = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of());
			final AiPath.Ticket wet = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of(), List.of(), pool);
			final AiPath.Ticket none = AiPath.searchNow(a[0], a[1], a[2], b[0], b[1], b[2], 100, cells, Set.of(), List.of(), null);
			expect((bare != null) && (bare.pts != null) && (none != null) && samePath(bare.pts, none.pts), "no-go volumes: none given - the same walk as before");
			expect((wet != null) && (wet.pts != null), "no-go volume: a walk round it is found");
			if ((bare != null) && (bare.pts != null) && (wet != null) && (wet.pts != null))
			{
				boolean swims = pool.on(a[0], a[1], a[2], wet.pts.get(0)[0], wet.pts.get(0)[1], wet.pts.get(0)[2]) != null;
				for (int i = 1; i < wet.pts.size(); i++)
				{
					swims |= pool.on(wet.pts.get(i - 1)[0], wet.pts.get(i - 1)[1], wet.pts.get(i - 1)[2], wet.pts.get(i)[0], wet.pts.get(i)[1], wet.pts.get(i)[2]) != null;
				}
				expect(!swims, "no-go volume: no hop of the walk goes through it");
				expect(wet.length() > (bare.length() + 50), "no-go volume: the walk round it is longer (" + (int) wet.length() + " > " + (int) bare.length() + ")");
			}
			final AiPath.Ticket deep = AiPath.searchNow(a[0], a[1], a[2], m[0], m[1], m[2], 100, cells, Set.of(), List.of(), pool);
			final AiPath.Ticket dry = AiPath.searchNow(a[0], a[1], a[2], m[0], m[1], m[2], 100, cells, Set.of());
			expect((deep != null) && (deep.pts == null) && (dry != null) && (dry.pts != null), "no-go volume: a goal inside it is not reached, without it - reached");
		}
		expect(waterDone, "no-go volume: open ground found");

		// 4c. A goal standing on a graph node: no search, one "O" line.
		ONGRAPH.put(999_999, new int[]
		{
			4242,
			17
		});
		final List<String> og = runGoal(new Goal(999_999, "npc:1@0,0,0", "npc", 1, box[0] + 16384, box[1] + 16384, 0), cells, new long[1]);
		ONGRAPH.remove(999_999);
		expect(og.equals(List.of("O 999999 4242 17")), "ON_GRAPH goal: only the line \"O <goal> <node> <distance>\", no attempts (" + og + ")");

		// 5. The generator on the small prepare: every road passes the hop rule, a repeated build gives the same lines.
		loadWork(work);
		expect(!GOALS.isEmpty(), "small prepare has goals (" + GOALS.size() + ")");
		final List<String> first = build(work, threads, cells, true);
		final List<String> second = build(work, threads, cells, false);
		expect(first.equals(second), "a repeated build gives the same result lines (" + first.size() + " lines)");
		int roads = 0;
		for (String line : first)
		{
			if (!line.startsWith("R "))
			{
				continue;
			}
			roads++;
			final String[] p = line.split(" ");
			final int n = Integer.parseInt(p[6]);
			final List<int[]> pts = new ArrayList<>();
			for (int i = 0; i < n; i++)
			{
				final String[] c = p[7 + i].split(",");
				pts.add(new int[]
				{
					Integer.parseInt(c[0]),
					Integer.parseInt(c[1]),
					Integer.parseInt(c[2])
				});
			}
			final Goal g = GOALS.get(Integer.parseInt(p[1]));
			boolean hopsOk = true;
			for (int i = 1; i < pts.size(); i++)
			{
				final int[] a = pts.get(i - 1);
				final int[] b = pts.get(i);
				hopsOk &= (Math.hypot(b[0] - a[0], b[1] - a[1]) <= AiMove.HOP) && "direct".equals(AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], 0));
			}
			expect(hopsOk, "road " + g.key() + " from anchor " + p[3] + ": every hop <= AiMove.HOP and \"direct\" by AiMove.reach");
		}
		expect(roads >= 1, "the small build found at least one road (" + roads + ")");
		for (Map.Entry<Integer, int[]> e : ONGRAPH.entrySet())
		{
			final String head = "O " + e.getKey() + " ";
			final String attempts = "A " + e.getKey() + " ";
			expect(first.stream().anyMatch(l -> l.startsWith(head)) && first.stream().noneMatch(l -> l.startsWith(attempts) || l.startsWith("R " + e.getKey() + " ")), "small build: goal " + e.getKey() + " on the graph has its O line and no search");
		}
		System.out.println(_bad == 0 ? "PART java OK " + _ok : "PART java FAILED " + _bad + "/" + (_ok + _bad));
		return _bad == 0 ? 0 : 1;
	}
}
