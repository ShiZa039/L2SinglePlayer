/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * E10, step 2, part 1: the loader of the goal roads (AiGoalRoads + AiGoalRoadsFile), checked without the game on a synthetic road graph
 * and synthetic files - the format and an unknown one, broken JSON, no file, two goals one above the other (150 in plan / 200 in
 * height), the exits (anchor -> road node, the length without a factor), a KB road hides a found one, "failed" is not used, a road
 * through a wall is switched off and comes back with the next wall stamp, the gathering point of a raid, life.ini GoalRoads = false,
 * the anchors found again after the graph was loaded again; the wiring by the text of src\aibots, with corruptions of copies of the
 * sources that the checks must catch. Run from an empty folder (writes data\aibots\life.ini and the test files there); the project
 * root is the only argument.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public final class GoalRoadsLoadTest
{
	private static int _checks;
	private static final List<String> FAILED = new ArrayList<>();
	/** Log records of the two loader classes since the last {@link #logs()} reset. */
	private static final List<LogRecord> LOGS = new ArrayList<>();
	/** Strong references: the log manager keeps loggers weakly, a logger lost to the collector would come back without the handler. */
	private static final List<Logger> HELD = new ArrayList<>();

	private GoalRoadsLoadTest()
	{
	}

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			FAILED.add(what);
			System.out.println("  FAIL: " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			final Path root = Paths.get(args[0]);
			listen();
			Files.createDirectories(Path.of("data", "aibots", "kb"));
			AiGoalRoadsPierce._threads = false; // No piercing thread, no writer: the harness owns the clock.
			AiGoalRoadsFile._writer = false;
			AiGoalRoadsFile._foundFile = Path.of("found_written.json");
			AiRoutes.load(AiData.parseJson(graph(0)));
			noFiles();
			full();
			floors();
			exitsAndRally();
			walls();
			reloadGraph();
			unknownFormats();
			switchOff();
			wiring(root);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "no exception: " + t);
		}
		if (FAILED.isEmpty() && (_checks > 0))
		{
			System.out.println("GOAL ROADS LOAD TEST ALL OK (" + _checks + ")");
			System.exit(0);
		}
		System.out.println("GOAL ROADS LOAD TEST FAILED (" + FAILED.size() + " of " + _checks + ")");
		System.exit(1);
	}

	// ---------------------------------------------------------------- the log

	private static void listen()
	{
		final Handler h = new Handler()
		{
			@Override
			public void publish(LogRecord r)
			{
				synchronized (LOGS)
				{
					LOGS.add(r);
				}
			}

			@Override
			public void flush()
			{
			}

			@Override
			public void close()
			{
			}
		};
		for (Class<?> c : new Class<?>[] { AiGoalRoads.class, AiGoalRoadsFile.class })
		{
			final Logger logger = Logger.getLogger(c.getName());
			logger.addHandler(h);
			HELD.add(logger);
		}
	}

	/** @return [info lines, warnings] since the last call */
	private static int[] logs()
	{
		synchronized (LOGS)
		{
			int info = 0;
			int warn = 0;
			for (LogRecord r : LOGS)
			{
				if (r.getLevel().intValue() >= Level.WARNING.intValue())
				{
					warn++;
				}
				else
				{
					info++;
				}
			}
			LOGS.clear();
			return new int[] { info, warn };
		}
	}

	// ---------------------------------------------------------------- synthetic data

	/** The road graph: TownA (0, 0, 0), ArrA (10000, 0, 0), SpotZ (20000, 0, -500); {@code shift} 1 - a town TownB first (ids + 1). */
	private static String graph(int shift)
	{
		final StringBuilder sb = new StringBuilder("{\"nodes\":[");
		if (shift > 0)
		{
			sb.append("[0,\"town\",-50000,-50000,0,1,\"TownB\"],");
		}
		sb.append("[").append(shift).append(",\"town\",0,0,0,0,\"TownA\"],");
		sb.append("[").append(shift + 1).append(",\"arrival\",10000,0,0,0,\"ArrA\"],");
		sb.append("[").append(shift + 2).append(",\"spot\",20000,0,-500,7,\"SpotZ\"]],\"edges\":[");
		sb.append("{\"a\":").append(shift).append(",\"b\":").append(shift + 1).append(",\"len\":10000,\"pts\":[[0,0,0],[5000,0,0],[10000,0,0]],\"back\":[[10000,0,0],[5000,0,0],[0,0,0]]},");
		sb.append("{\"a\":").append(shift + 1).append(",\"b\":").append(shift + 2).append(",\"len\":10012,\"pts\":[[10000,0,0],[20000,0,-500]],\"back\":[[20000,0,-500],[10000,0,0]]}");
		sb.append("]}");
		return sb.toString();
	}

	private static String road(int id, String key, int[] to, String fromKind, String fromName, int[] from, Integer len, int[]... pts)
	{
		final StringBuilder sb = new StringBuilder("{\"id\":").append(id).append(",\"key\":\"").append(key).append("\",\"kind\":\"").append(key.substring(0, key.indexOf(':'))).append("\",\"ref\":0,\"name\":\"n").append(id).append("\",\"to\":").append(xyz(to));
		sb.append(",\"from\":{\"kind\":\"").append(fromKind).append("\",\"name\":\"").append(fromName).append("\",\"xyz\":").append(xyz(from)).append('}');
		if (len != null)
		{
			sb.append(",\"len\":").append(len);
		}
		sb.append(",\"pts\":[");
		for (int i = 0; i < pts.length; i++)
		{
			sb.append(i > 0 ? "," : "").append(xyz(pts[i]));
		}
		return sb.append("],\"lanes\":31,\"alts\":[]}").toString();
	}

	private static String xyz(int[] p)
	{
		final StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < p.length; i++)
		{
			sb.append(i > 0 ? "," : "").append(p[i]);
		}
		return sb.append(']').toString();
	}

	private static int[] p(int... v)
	{
		return v;
	}

	static final String KEY_A = "spot:q211/1#0";
	static final String KEY_LOW = "npc:30001@15000,5000,-1000";
	static final String KEY_UP = "npc:30002@15000,5000,-600";
	static final String KEY_LOST = "npc:30003@50000,0,0";
	static final String KEY_ENTER = "npc:30004@60000,0,0";
	static final String KEY_OFF = "npc:30005@70000,0,0";
	static final String KEY_BORDER = "npc:30007@1020,-1020,0";

	private static String kbFile(String format)
	{
		final List<String> roads = new ArrayList<>();
		roads.add(road(1, KEY_A, p(12000, 3000, -100), "arrival", "ArrA", p(10000, 0, 0), 4321, p(10000, 0, 0), p(11000, 1500, -50), p(12000, 2900, -100)));
		roads.add(road(2, KEY_LOW, p(15000, 5000, -1000), "town", "TownA", p(0, 0, 0), 16000, p(0, 0, 0), p(7500, 2500, -500), p(15000, 4950, -1000)));
		roads.add(road(3, KEY_UP, p(15000, 5000, -600), "town", "TownA", p(0, 0, 0), 17000, p(0, 0, 0), p(7500, 2500, -300), p(15000, 4950, -600)));
		roads.add(road(4, "rb:25001", p(30000, 0, -500), "spot", "SpotZ", p(20000, 0, -500), 9900, p(20000, 0, -500), p(22500, 0, -500), p(25000, 0, -500), p(27500, 0, -500), p(29900, 0, -500)));
		roads.add(road(5, "rb:25001", p(30000, 0, -500), "arrival", "ArrA", p(10000, 0, 0), 19900, p(10000, 0, 0), p(20000, 100, -500), p(29900, 0, -500)));
		roads.add(road(6, "rb:25002", p(21000, 0, -500), "spot", "SpotZ", p(20000, 0, -500), null, p(20000, 0, -500), p(20600, 0, -500), p(20900, 0, -500)));
		roads.add(road(7, "gb:29001", p(40000, 20000, 0), "town", "TownA", p(0, 0, 0), 42000, p(0, 0, 0), p(20000, 10000, 0), p(38000, 19000, 0)));
		roads.add(road(8, KEY_LOST, p(50000, 0, 0), "node", "?", p(10000, 0, 600), 40000, p(10000, 0, 600), p(30000, 0, 300), p(49900, 0, 0)));
		roads.add(road(9, KEY_ENTER, p(60000, 0, 0), "enter", "Necropolis", p(59000, 0, 0), 900, p(59000, 0, 0), p(59900, 0, 0)));
		roads.add(road(10, KEY_OFF, p(70000, 0, 0), "arrival", "ArrA", p(10000, 0, 0), 59900, p(10000, 0, 0), p(69900, 0, 0)));
		roads.add(road(11, KEY_BORDER, p(1020, -1020, 0), "town", "TownA", p(0, 0, 0), 0, p(0, 0, 0), p(1000, -1000, 0)));
		roads.add("{\"id\":12,\"to\":[1,2,3],\"pts\":[[1,2,3],[4,5,6]]}"); // No key.
		roads.add(road(13, "npc:30006@80000,0,0", p(80000, 0, 0), "town", "TownA", p(0, 0, 0), 5, p(0, 0, 0), p(79900, 0))); // A point of two numbers.
		return "{\"format\":" + format + ",\"_meta\":{\"generator\":\"test\"},\"roads\":[\n" + String.join(",\n", roads) + "\n],\"none\":[{\"key\":\"rb:1\",\"to\":[0,0,0],\"why\":\"WATER\"}]}";
	}

	private static String foundFile(String format)
	{
		final List<String> roads = new ArrayList<>();
		roads.add(state(road(21, KEY_LOW, p(15000, 5000, -1000), "town", "TownA", p(0, 0, 0), 777, p(0, 0, 0), p(15000, 4950, -1000)), "found"));
		roads.add(state(road(22, "zone:7#0", p(40000, 0, 0), "spot", "SpotZ", p(20000, 0, -500), 19906, p(20000, 0, -500), p(39900, 0, 0)), "found"));
		roads.add(state(road(23, "zone:8#0", p(41000, 5000, 0), "spot", "SpotZ", p(20000, 0, -500), 21600, p(20000, 0, -500), p(40900, 5000, 0)), "proved"));
		roads.add(state(road(24, "zone:9#0", p(42000, 9000, 0), "spot", "SpotZ", p(20000, 0, -500), 23800, p(20000, 0, -500), p(41900, 9000, 0)), "failed"));
		roads.add(state(road(25, "zone:10#0", p(43000, 9000, 0), "spot", "SpotZ", p(20000, 0, -500), 24800, p(20000, 0, -500), p(42900, 9000, 0)), "weird"));
		roads.add(road(26, "zone:11#0", p(44000, 9000, 0), "spot", "SpotZ", p(20000, 0, -500), 25800, p(20000, 0, -500), p(43900, 9000, 0))); // No state.
		return "{\"format\":" + format + ",\"comment\":\"test\",\"roads\":[\n" + String.join(",\n", roads) + "\n],\"stats\":{\"" + KEY_OFF + "\":{\"walked\":0,\"failed\":3,\"off\":true},\"" + KEY_A + "\":{\"walked\":2,\"failed\":0,\"off\":false}}}";
	}

	private static String state(String road, String state)
	{
		return road.substring(0, road.length() - 1) + ",\"state\":\"" + state + "\",\"by\":\"Melril\",\"time\":1,\"walked\":0,\"failed\":0}";
	}

	private static Path write(String name, String text) throws Exception
	{
		final Path f = Path.of(name);
		Files.writeString(f, text, StandardCharsets.UTF_8);
		return f;
	}

	private static Exit1 one(int x, int y, int z)
	{
		final List<AiGoalRoads.Exit> e = AiGoalRoads.exits(x, y, z);
		return new Exit1(e.size(), e.isEmpty() ? null : e.get(0));
	}

	private record Exit1(int count, AiGoalRoads.Exit exit)
	{
	}

	private static String nodeName(int id)
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		return ((id >= 0) && (id < nodes.length) && (nodes[id] != null)) ? nodes[id].name() : "-";
	}

	// ---------------------------------------------------------------- behaviour

	static void noFiles() throws Exception
	{
		logs();
		AiGoalRoads.load(Path.of("none_kb.json"), Path.of("none_found.json"));
		final int[] l = logs();
		check((l[0] == 1) && (l[1] == 0), "no files: one log line at the load, no warning (" + l[0] + " / " + l[1] + ")");
		check(AiGoalRoads.exits(12000, 3000, -100).isEmpty() && AiGoalRoads.roads(12000, 3000, -100).isEmpty() && !AiGoalRoads.has(12000, 3000, -100), "no files: no exits, no roads");
		check((AiGoalRoads.rally(25001) == null) && AiGoalRoads.byKey("rb:25001").isEmpty(), "no files: no gathering point, nothing by key");
		for (int i = 0; i < 50; i++)
		{
			AiGoalRoads.exits(i * 100, 0, 0);
			AiGoalRoads.has(i * 100, 0, 0);
		}
		final int[] q = logs();
		check((q[0] + q[1]) == 0, "no files: the queries write nothing to the log");
	}

	static void loadFull() throws Exception
	{
		AiGoalRoads.load(write("kb_full.json", kbFile("1")), write("found_full.json", foundFile("1")));
	}

	static void full() throws Exception
	{
		logs();
		loadFull();
		final int[] l = logs();
		check((l[0] == 1) && (l[1] == 0), "full files: one log line, no warning (" + l[0] + " / " + l[1] + ")");
		final Exit1 a = one(12000, 3000, -100);
		check((a.count() == 1) && (a.exit().node() == 1) && nodeName(a.exit().node()).equals("ArrA"), "exits: the anchor (10000, 0, 0) is road node 1 ArrA");
		check((a.exit() != null) && (a.exit().len() == 4321) && a.exit().road().key().equals(KEY_A) && a.exit().road().state().equals("kb"), "exits: the length is the file's 4321 (no factor, not the geometry), the KB road");
		final Exit1 low = one(15000, 5000, -1000);
		check((low.count() == 1) && (low.exit().len() == 16000) && (low.exit().node() == 0), "KB hides found: npc:30001 has the KB road (16000), not the found one (777)");
		final Exit1 z7 = one(40000, 0, 0);
		check((z7.count() == 1) && (z7.exit().node() == 2) && z7.exit().road().state().equals("found"), "found road (state found) used: zone:7 leaves the graph at node 2 SpotZ");
		check((one(41000, 5000, 0).count() == 1) && one(41000, 5000, 0).exit().road().state().equals("proved"), "found road (state proved) used");
		check(AiGoalRoads.exits(42000, 9000, 0).isEmpty() && AiGoalRoads.roads(42000, 9000, 0).isEmpty() && AiGoalRoads.byKey("zone:9#0").isEmpty(), "found road in the state failed is not used");
		check(AiGoalRoads.roads(43000, 9000, 0).isEmpty() && AiGoalRoads.roads(44000, 9000, 0).isEmpty(), "found road of an unknown state / without a state is not used");
		check(AiGoalRoads.exits(70000, 0, 0).isEmpty() && AiGoalRoads.byKey(KEY_OFF).isEmpty(), "a KB key with \"off\": true in the stats is not used");
		check(AiGoalRoads.exits(50000, 0, 0).isEmpty() && (AiGoalRoads.roads(50000, 0, 0).size() == 1), "no node at the start (anchor 600 above the node): not an exit, still a road to walk");
		check(AiGoalRoads.exits(60000, 0, 0).isEmpty() && (AiGoalRoads.roads(60000, 0, 0).size() == 1) && AiGoalRoads.roads(60000, 0, 0).get(0).fromKind().equals("enter"), "a road behind an NPC entrance: not an exit, a road to walk inside");
		check(AiGoalRoads.roads(80000, 0, 0).isEmpty() && AiGoalRoads.byKey("npc:30006@80000,0,0").isEmpty(), "a record with a point of two numbers is skipped");
		check(AiGoalRoads.byKey("rb:25001").size() == 2, "by key: two roads of rb:25001");
		final List<AiGoalRoads.Road> six = AiGoalRoads.byKey("rb:25002");
		check((six.size() == 1) && (six.get(0).len() == 900), "no len in the record: the length from the points (900)");
		final List<AiGoalRoads.Road> border = AiGoalRoads.roads(1100, -1100, 0);
		check((border.size() == 1) && (border.get(0).len() == 0), "a goal across a cell border, negative coordinates; len 0 is a value");
		final Exit1 b = one(1100, -1100, 0);
		check((b.count() == 1) && (b.exit().len() == 0), "exits: len 0 stays 0");
		final List<int[]> walk = AiGoalRoads.walkPoints(a.exit().road());
		walk.get(0)[0] = -1;
		check((walk.size() == 3) && (AiGoalRoads.walkPoints(a.exit().road()).get(0)[0] == 10000), "walkPoints gives copies: the road is not changed by the caller");
		check(AiGoalRoads.has(12000, 3000, -100) && !AiGoalRoads.has(12500, 3000, -100), "has: the goal yes, 500 beside it no");
	}

	static void floors() throws Exception
	{
		loadFull();
		check(keys(15050, 5050, -1100).equals(List.of(KEY_LOW)), "floors: (15050, 5050, -1100) is the lower goal only");
		check(keys(15000, 5000, -700).equals(List.of(KEY_UP)), "floors: (15000, 5000, -700) is the upper goal only");
		check(keys(15000, 5150, -1000).equals(List.of(KEY_LOW)), "floors: exactly 150 in plan matches");
		check(keys(15000, 5151, -1000).isEmpty(), "floors: 151 in plan does not");
		check(keys(15000, 5000, -800).size() == 2, "floors: exactly 200 below / above matches both");
		check(keys(15000, 5000, -799).equals(List.of(KEY_UP)), "floors: 201 above the lower goal - only the upper one");
		check((one(15000, 5000, -700).count() == 1) && (one(15000, 5000, -700).exit().len() == 17000), "floors: the exit of the upper goal is its own road");
	}

	private static List<String> keys(int x, int y, int z)
	{
		final List<String> out = new ArrayList<>();
		for (AiGoalRoads.Road r : AiGoalRoads.roads(x, y, z))
		{
			out.add(r.key());
		}
		return out;
	}

	static void exitsAndRally() throws Exception
	{
		loadFull();
		final int[] r1 = AiGoalRoads.rally(25001);
		check((r1 != null) && (r1[0] == 28700) && (r1[1] == 0) && (r1[2] == -500), "rally: the shorter road of rb:25001, 1200 before its end (28700, 0, -500): " + str(r1));
		final int[] again = AiGoalRoads.rally(25001);
		check((again != null) && (again != r1) && java.util.Arrays.equals(r1, again), "rally: the same point for every raid (a new array)");
		final int[] r2 = AiGoalRoads.rally(25002);
		check((r2 != null) && java.util.Arrays.equals(r2, new int[] { 20000, 0, -500 }), "rally: a road of 900 (shorter than 1200) gives its start: " + str(r2));
		final int[] r3 = AiGoalRoads.rally(29001);
		check((r3 != null) && (Math.abs(r3[0] - 36927) <= 1) && (Math.abs(r3[1] - 18463) <= 1) && (r3[2] == 0), "rally: no rb road - the gb road, 1200 back along a slanted hop: " + str(r3));
		if (r3 != null)
		{
			check(Math.abs(Math.hypot(38000 - r3[0], 19000 - r3[1]) - AiGoalRoads.RALLY_BACK) <= 1.5, "rally: the point is 1200 of road length before the end");
		}
		check(AiGoalRoads.rally(99999) == null, "rally: no road of the boss - no answer");
		final int[] multi = AiGoalRoads.pointBack(new int[][] { { 0, 0, 0 }, { 1000, 0, 100 }, { 1500, 0, 200 } }, 1200);
		check(java.util.Arrays.equals(multi, new int[] { 300, 0, 30 }), "pointBack across two hops (500 + 700 into the first): " + str(multi));
		check(java.util.Arrays.equals(AiGoalRoads.pointBack(new int[][] { { 0, 0, 0 }, { 1200, 0, 0 } }, 1200), new int[] { 0, 0, 0 }), "pointBack: a road of exactly 1200 - its start");
		check(AiGoalRoads.length(new int[][] { { 0, 0, 0 }, { 300, 400, 900 }, { 300, 1400, 0 } }) == 1500, "length in plan: 500 + 1000, the height not counted");
	}

	private static String str(int[] p)
	{
		return p == null ? "null" : java.util.Arrays.toString(p);
	}

	static void walls() throws Exception
	{
		loadFull();
		final int before = AiWalls.stamp();
		// The hop (11000, 1500, -50) -> (12000, 2900, -100) of road A crosses x = 11500 at a height of about -75 (wall at -200: in its window).
		AiWalls.set(List.of(new AiRoutes.RouteEdit("w1", "wall", new int[][] { { 11500, 1000, -200 }, { 11500, 3000, -200 } }, false, "", "")));
		check(AiWalls.stamp() != before, "walls: a new wall stamp");
		check(AiGoalRoads.exits(12000, 3000, -100).isEmpty() && AiGoalRoads.roads(12000, 3000, -100).isEmpty() && AiGoalRoads.byKey(KEY_A).isEmpty(), "walls: the road through the wall is not used");
		check(!AiGoalRoads.has(12000, 3000, -100), "walls: the goal has no usable road");
		check(one(15000, 5000, -1000).count() == 1, "walls: a road beside the wall is still used");
		AiWalls.set(List.of(new AiRoutes.RouteEdit("w2", "wall", new int[][] { { 11500, 1000, 1000 }, { 11500, 3000, 1000 } }, false, "", "")));
		check(one(12000, 3000, -100).count() == 1, "walls: a wall 1000 above the hop (a bridge) does not close the road");
		AiWalls.set(List.of(new AiRoutes.RouteEdit("w1", "wall", new int[][] { { 11500, 1000, -200 }, { 11500, 3000, -200 } }, false, "", "")));
		check(AiGoalRoads.exits(12000, 3000, -100).isEmpty(), "walls: closed again");
		AiWalls.set(List.of());
		check((one(12000, 3000, -100).count() == 1) && (AiGoalRoads.byKey(KEY_A).size() == 1), "walls: the wall gone (next stamp) - the road is back");
		// The flag is found at the load too: a wall already there when the files are read.
		AiWalls.set(List.of(new AiRoutes.RouteEdit("w1", "wall", new int[][] { { 11500, 1000, -200 }, { 11500, 3000, -200 } }, false, "", "")));
		loadFull();
		check(AiGoalRoads.roads(12000, 3000, -100).isEmpty(), "walls: a wall at the load - the road is not used from the start");
		AiWalls.set(List.of());
		check(AiGoalRoads.roads(12000, 3000, -100).size() == 1, "walls: and comes back after it");
	}

	static void reloadGraph() throws Exception
	{
		loadFull();
		AiRoutes.load(AiData.parseJson(graph(1)));
		check(AiGoalRoads.exits(12000, 3000, -100).isEmpty(), "graph loaded again: no exit before the anchors are found again");
		check(AiGoalRoads.roads(12000, 3000, -100).size() == 1, "graph loaded again: the road to walk is still there");
		logs();
		AiGoalRoads.reanchor();
		final int[] l = logs();
		final Exit1 a = one(12000, 3000, -100);
		check((a.count() == 1) && (a.exit().node() == 2) && nodeName(a.exit().node()).equals("ArrA"), "reanchor: ArrA is node 2 of the new graph");
		check((one(40000, 0, 0).count() == 1) && (one(40000, 0, 0).exit().node() == 3), "reanchor: the found road leaves at SpotZ = node 3");
		check((l[0] == 1) && (l[1] == 0), "reanchor: one log line");
		AiRoutes.load(AiData.parseJson(graph(0)));
		AiGoalRoads.reanchor();
		check(one(12000, 3000, -100).exit().node() == 1, "reanchor: the first graph again - node 1");
	}

	static void unknownFormats() throws Exception
	{
		final Path found = write("found_ok.json", foundFile("1"));
		for (String bad : new String[] { "2", "\"1\"", "0" })
		{
			logs();
			AiGoalRoads.load(write("kb_bad.json", kbFile(bad)), found);
			final int[] l = logs();
			check((l[1] == 1) && (l[0] == 1), "KB format " + bad + ": one warning and the load line (" + l[0] + " / " + l[1] + ")");
			check(AiGoalRoads.roads(12000, 3000, -100).isEmpty() && (AiGoalRoads.rally(25001) == null), "KB format " + bad + ": no KB road read");
			check((one(15000, 5000, -1000).count() == 1) && (one(15000, 5000, -1000).exit().len() == 777), "KB format " + bad + ": the found file still read (npc:30001 now by the found road)");
		}
		logs();
		AiGoalRoads.load(write("kb_broken.json", kbFile("1").substring(0, 300)), found);
		int[] l = logs();
		check((l[1] == 1) && AiGoalRoads.roads(12000, 3000, -100).isEmpty() && (one(40000, 0, 0).count() == 1), "KB broken JSON: one warning, no KB road, the found ones read");
		logs();
		AiGoalRoads.load(write("kb_ok.json", kbFile("1")), write("found_bad.json", foundFile("7")));
		l = logs();
		check((l[1] == 1) && AiGoalRoads.roads(40000, 0, 0).isEmpty() && (one(12000, 3000, -100).count() == 1), "found file of format 7: one warning, no found road, the KB read");
		check(one(70000, 0, 0).count() == 1, "found file not read: no stats - the KB road switched off there is used");
		AiGoalRoads.load(write("kb_ok.json", kbFile("1")), write("found_broken.json", "{\"format\":1,\"roads\":["));
		check(AiGoalRoads.roads(40000, 0, 0).isEmpty() && (one(12000, 3000, -100).count() == 1), "found file broken JSON: the KB read");
		AiGoalRoads.load(write("kb_ok.json", kbFile("1")), Path.of("none_found.json"));
		check((one(12000, 3000, -100).count() == 1) && AiGoalRoads.roads(40000, 0, 0).isEmpty(), "no found file: the KB alone");
		AiGoalRoads.load(write("kb_nofmt.json", kbFile("1").replace("\"format\":1,", "")), Path.of("none_found.json"));
		check(AiGoalRoads.roads(12000, 3000, -100).isEmpty(), "KB without \"format\": not read");
	}

	static void switchOff() throws Exception
	{
		loadFull();
		check(AiGoalRoads.on(), "GoalRoads: on before life.ini is read (default true)");
		check(AiLife.setValue("GoalRoads", "false"), "GoalRoads = false written");
		check(!AiGoalRoads.on() && !AiLife.goalRoads(), "GoalRoads = false: off");
		check(AiGoalRoads.exits(12000, 3000, -100).isEmpty() && AiGoalRoads.roads(12000, 3000, -100).isEmpty() && !AiGoalRoads.has(12000, 3000, -100), "off: no exits, no roads");
		check((AiGoalRoads.rally(25001) == null) && AiGoalRoads.byKey("rb:25001").isEmpty(), "off: no gathering point, nothing by key");
		check(AiLife.setValue("GoalRoads", "FALSE") && !AiGoalRoads.on(), "GoalRoads = FALSE (any case): off");
		check(AiLife.setValue("GoalRoads", "true") && AiGoalRoads.on() && (one(12000, 3000, -100).count() == 1), "GoalRoads = true: on again, the roads back without a load");
		check(AiLife.setValue("goalroads", "false") && !AiGoalRoads.on(), "the key in any case");
		check(AiLife.setValue("GoalRoads", "true") && AiGoalRoads.on(), "on again for the rest");
		final String ini = Files.readString(Path.of("data", "aibots", "life.ini"), StandardCharsets.UTF_8);
		check(Pattern.compile("(?m)^GoalRoads = true\\r?$").matcher(ini).find(), "life.ini carries GoalRoads = true");
		check(AiConsole.SETTINGS.get("GoalRoads") == AiConsole.Kind.BOOL, "settings page: GoalRoads is a BOOL key");
	}

	// ---------------------------------------------------------------- wiring by the text, and corruptions

	private static String src(Path root, String file) throws Exception
	{
		return Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The text of a method: from its header to the next "\n\t}\n". */
	private static String method(String text, String header)
	{
		final int at = text.indexOf(header);
		if (at < 0)
		{
			return "";
		}
		final int end = text.indexOf("\n\t}\n", at);
		return end < 0 ? text.substring(at) : text.substring(at, end);
	}

	/** AiData: loadKb loads the goal roads after the road graph, reloadRoutes finds the anchors again after it. */
	static boolean dataWired(String data)
	{
		final String reload = method(data, "public static synchronized void reloadRoutes()");
		final String load = method(data, "public static synchronized void loadKb()");
		final int r1 = reload.indexOf("AiRoutes.load(");
		final int r2 = reload.indexOf("AiGoalRoads.reanchor();");
		final int l1 = load.indexOf("AiRoutes.load(readKb(\"routes.json\"));");
		final int l2 = load.indexOf("AiGoalRoads.load();");
		return (r1 >= 0) && (r2 > r1) && (l1 >= 0) && (l2 > l1) && data.contains("AiGoalRoads.load();") && (count(data, "AiGoalRoads.") == 2);
	}

	/** AiLife: the key in the template with its unit, reset to the default before the read, "false" only switches it off. */
	static boolean lifeWired(String life)
	{
		final String read = method(life, "private static void readConfig()");
		final int reset = read.indexOf("boolean goalRoads = GOAL_ROADS_DEFAULT;"); // 14.12 (review): a local - the field is written once, after the file.
		final int loop = read.indexOf("for (String raw : Files.readAllLines(CONFIG");
		final int key = life.indexOf("\"GoalRoads = true\"");
		final int unit = life.lastIndexOf("(true / false, default true)", key);
		return (key > 0) && (unit > 0) && ((key - unit) < 200) && (reset > 0) && (loop > reset) && read.contains("case \"goalroads\" -> goalRoads = !value.equalsIgnoreCase(\"false\");") && (count(read, "_goalRoads = ") == 1) && (read.indexOf("_goalRoads = goalRoads;") > loop) && life.contains("static final boolean GOAL_ROADS_DEFAULT = true;");
	}

	static boolean consoleWired(String console)
	{
		final int at = console.indexOf("m.put(\"GoalRoads\", Kind.BOOL);");
		return (at > 0) && (at < console.indexOf("SETTINGS = Collections.unmodifiableMap(m);"));
	}

	/** A logic file: no import or name of the Mobius core besides the module's own package. */
	static boolean logicOnly(String text)
	{
		return !Pattern.compile("org\\.l2jmobius\\.(?!gameserver\\.aibots\\b)").matcher(text).find();
	}

	/** The family: outside AiGoalRoads.java, AiGoalRoadsFile.java and AiGoalRoadsPierce.java nobody names AiGoalRoadsFile or AiGoalRoadsPierce. */
	static boolean facade(Map<String, String> files)
	{
		final java.util.Set<String> family = java.util.Set.of("AiGoalRoads.java", "AiGoalRoadsFile.java", "AiGoalRoadsPierce.java");
		for (Map.Entry<String, String> e : files.entrySet())
		{
			if (!family.contains(e.getKey()) && (e.getValue().contains("AiGoalRoadsFile") || e.getValue().contains("AiGoalRoadsPierce")))
			{
				return false;
			}
		}
		return true;
	}

	static boolean onWired(String goal)
	{
		return method(goal, "static boolean on()").contains("return AiLife.goalRoads();");
	}

	private static int count(String text, String what)
	{
		int n = 0;
		for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
		{
			n++;
		}
		return n;
	}

	static void wiring(Path root) throws Exception
	{
		final String data = src(root, "AiData.java");
		final String life = src(root, "AiLife.java");
		final String console = src(root, "AiConsole.java");
		final String goal = src(root, "AiGoalRoads.java");
		final String file = src(root, "AiGoalRoadsFile.java");
		final Map<String, String> all = new LinkedHashMap<>();
		try (var list = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path f : (Iterable<Path>) list.filter(f -> f.toString().endsWith(".java")).sorted()::iterator)
			{
				all.put(f.getFileName().toString(), Files.readString(f, StandardCharsets.UTF_8));
			}
		}
		check(dataWired(data), "wiring: AiData.loadKb loads the goal roads after AiRoutes.load, reloadRoutes calls reanchor after it");
		check(lifeWired(life), "wiring: AiLife - GoalRoads = true in DEFAULT_CONFIG with \"(true / false, default true)\", reset before the read, only \"false\" switches off");
		check(consoleWired(console), "wiring: AiConsole.SETTINGS lists GoalRoads as BOOL");
		check(onWired(goal), "wiring: AiGoalRoads.on() reads AiLife.goalRoads()");
		check(logicOnly(goal) && logicOnly(file) && logicOnly(all.getOrDefault("AiGoalRoadsPierce.java", "org.l2jmobius.missing")), "wiring: AiGoalRoads / AiGoalRoadsFile / AiGoalRoadsPierce name no Mobius core class");
		check(facade(all), "wiring: AiGoalRoadsFile is named only inside the family (" + all.size() + " files read)");
		check(file.contains("AiData.KB_DIR.resolve(\"goal_roads.json\")") && file.contains("AiData.parseJson("), "wiring: kb\\goal_roads.json is read from AiData.KB_DIR with AiData's JSON reader");
		check(goal.split("\n").length < 800 && file.split("\n").length < 800, "AiGoalRoads / AiGoalRoadsFile below 800 lines");
		// Corruptions of copies: every one must be caught.
		check(!dataWired(data.replace("AiGoalRoads.reanchor();", "")), "corruption caught: reloadRoutes without reanchor");
		final String moved = data.replaceFirst("\n\t\tAiGoalRoads\\.load\\(\\);[^\n]*", "").replace("\t\t_loaded = true;\n", "\t\tAiGoalRoads.load();\n\t\t_loaded = true;\n");
		check(!moved.equals(data) && !dataWired(moved), "corruption caught: the goal roads loaded before the road graph");
		check(!logicOnly(goal.replace("import java.nio.file.Path;", "import java.nio.file.Path;\nimport org.l2jmobius.gameserver.model.World;")), "corruption caught: a core import in AiGoalRoads");
		final Map<String, String> leaked = new LinkedHashMap<>(all);
		leaked.put("AiMove.java", all.getOrDefault("AiMove.java", "") + "\n// AiGoalRoadsFile.read(null, null);\n");
		check(!facade(leaked), "corruption caught: AiGoalRoadsFile named outside the family");
		final Map<String, String> leaked2 = new LinkedHashMap<>(all);
		leaked2.put("AiQuest.java", all.getOrDefault("AiQuest.java", "") + "\n// AiGoalRoadsPierce.step(0);\n");
		check(!facade(leaked2), "corruption caught: AiGoalRoadsPierce named outside the family");
		check(!lifeWired(life.replace("case \"goalroads\" -> goalRoads = !value.equalsIgnoreCase(\"false\");", "case \"goalroads\" -> goalRoads = value.equalsIgnoreCase(\"true\");")), "corruption caught: GoalRoads read so that a broken value switches it off");
		check(!lifeWired(life.replace("boolean goalRoads = GOAL_ROADS_DEFAULT;", "_goalRoads = GOAL_ROADS_DEFAULT;\n\t\t\tboolean goalRoads = GOAL_ROADS_DEFAULT;")), "corruption caught: the GoalRoads field set to the default before the file is read (a moment of 'on' for the readers)");
		check(!onWired(goal.replace("return AiLife.goalRoads();", "return true;")), "corruption caught: on() ignores life.ini");
	}
}
