package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * Offline coverage of the walkable world by the road graph and check of the graph edges (ADR-0059 decision 5), on the real geodata and KB.
 * <p>
 * Coverage: a probe every 128 world units (one per geodata block), every layer of the probed cell; the places are linked to their 4
 * neighbours (CoverageGrid), the walk is asked of GeoEngine#canMoveToTarget per direction, lazily. Seeds - the nodes of the biggest
 * component of the road graph (AiRoutes.allEdges without direction) and of every other component a teleport leads into (it has a
 * "town" or an "arrival" node - Talking Island). A place is "linked" when the seeds walk to it and it walks back,
 * "near" when it is also within {@code --near} of walk (links of 128 along the grid, 4 neighbours - a walk, not a straight line) from a
 * seed. Counted are the places of the pieces of at least {@value #MIN_PIECE} places (roofs and decor are not). Every counted place that is
 * not near gets the first reason that fits: WATER, DROPPED, ENTRANCE, ONEWAY, FLOOR, ISLAND (not linked); NOPATH, NO_GRID (linked).
 * Report {@code <out>\coverage.json}; the tile bytes (CoverageEngine.tileIndex / tileBytes): 64 x 64 tiles of 512 per map square,
 * byte index = row * 64 + column, column from the square's smaller world X (west) to the bigger, row from its smaller world Y (north on
 * the game map) to the bigger; reason byte 0 no counted place, 1 covered, 2 WATER, 3 DROPPED, 4 ENTRANCE, 5 ONEWAY, 6 FLOOR, 7 ISLAND,
 * 8 NOPATH, 9 NO_GRID (the code with the most places); percent byte 0..100 covered, 255 no counted place.
 * <p>
 * Edges: CoverageEdges, report {@code <out>\edges.json}. Areas and water: CoverageAreas.
 * <p>
 * Run from server\game (AiData.loadKb reads data/aibots/kb, the road edits and learned_routes.json from there; nothing there is written
 * except the reports folder with {@code --publish}). Refused while the game server listens on 127.0.0.1:{@value #GAME_PORT}.
 * Arguments: --geodata DIR --out DIR --datapack ZIP --areas JSON [--mode coverage|edges|all] [--regions 22_22,20_18] [--near 3000]
 * [--publish DIR] | --selftest. The last lines: "COVERAGE DONE ..." and / or "EDGES DONE ..."; on an error "COVERAGE TEST FAILED: why".
 */
public class CoverageTest
{
	static final int DEFAULT_NEAR = 3000;
	/** A piece of fewer places is not counted (roofs, decor). */
	static final int MIN_PIECE = 16;
	/** A road node stands at a place within this height (ADR-0059 decision 5, the seeds). */
	static final int SEED_DZ = 150;
	/** An entrance / teleport landing point stands at a place within this height (the data's z may lie above the ground). */
	static final int ENTRANCE_DZ = 300;
	/** NOPATH: a node of the main component within this straight distance (3D). */
	static final int NODE_CLOSE = 1500;
	static final int MAX_HOLES = 500;
	/** Cell of the node lookup of NOPATH (bigger than {@value #NODE_CLOSE}: 3 x 3 cells around a place are enough). */
	private static final int CLOSE_CELL_SHIFT = 11;
	/** The game port: server\game\config\Server.ini "GameserverPort = 7777" (as ReachTest.GAME_PORT). */
	private static final int GAME_PORT = 7777;
	private static final int PORT_TIMEOUT = 1000;
	private static final Pattern GEO_FILE = Pattern.compile("(\\d+)_(\\d+)\\.l2j");
	private static final Pattern SQUARE_KEY = Pattern.compile("(\\d+)_(\\d+)");

	/** The road graph's fingerprint and components. */
	static final class GraphInfo
	{
		int nodes;
		int edges;
		int main;
		int components;
		/** Nodes of the other components a teleport leads into (a component with a town gatekeeper or a teleport arrival node). */
		int teleport;
		int mainLabel = -1;
		int[] label = new int[0];
		/** By label: not the main component, but a teleport leads into it (Talking Island) - its nodes are seeds too. */
		boolean[] byTeleport = new boolean[0];

		/** The node is a seed: of the main component or of a component a teleport leads into. */
		boolean seeded(int id)
		{
			if ((mainLabel < 0) || (id < 0) || (id >= label.length) || (label[id] < 0))
			{
				return false;
			}
			return (label[id] == mainLabel) || byTeleport[label[id]];
		}

		String json()
		{
			return "{\"nodes\":" + nodes + ",\"edges\":" + edges + ",\"main\":" + main + ",\"teleport\":" + teleport + ",\"components\":" + components + "}";
		}
	}

	private static final class Options
	{
		Path geo;
		Path out;
		Path datapack;
		Path areas;
		String mode = "all";
		Set<String> squares;
		int near = DEFAULT_NEAR;
		Path publish;
		boolean selfTest;
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			code = run(args);
		}
		catch (IllegalArgumentException | IllegalStateException e)
		{
			System.out.println("COVERAGE TEST FAILED: " + e.getMessage());
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("COVERAGE TEST FAILED: " + e);
		}
		finally
		{
			System.out.flush();
			System.exit(code);
		}
	}

	private static int run(String[] args) throws Exception
	{
		final Options o = parse(args);
		if (o.selfTest)
		{
			return CoverageSelfTest.run() ? 0 : 1;
		}
		if ((o.geo == null) || (o.out == null) || (o.datapack == null) || (o.areas == null))
		{
			throw new IllegalArgumentException("usage: CoverageTest --geodata DIR --out DIR --datapack ZIP --areas JSON [--mode coverage|edges|all] [--regions 22_22,20_18] [--near 3000] [--publish DIR] | --selftest");
		}
		if (serverRunning())
		{
			throw new IllegalStateException("the game server is running (127.0.0.1:" + GAME_PORT + " listens) - stop it, then run again; nothing written");
		}
		final long begin = System.currentTimeMillis();
		GeoEngineConfig.GEODATA_PATH = o.geo;
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = Files.createTempDirectory("dp").toFile();
		ServerConfig.DATAPACK_ROOT.deleteOnExit(); // empty: no doors, nothing is written into it (as ReachTest)
		GeoEngine.getInstance();
		System.out.println("geodata loaded in " + seconds(begin) + " s");
		final long kbAt = System.currentTimeMillis();
		AiData.loadKb();
		final GraphInfo graph = graphInfo();
		System.out.println("kb loaded in " + seconds(kbAt) + " s; road graph: nodes " + graph.nodes + ", directed edges " + graph.edges + ", components " + graph.components + ", main " + graph.main + ", reached by a teleport " + graph.teleport);
		final String made = OffsetDateTime.now().withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
		Files.createDirectories(o.out);
		final List<Path> written = new ArrayList<>();
		String coverageLine = null;
		String edgesLine = null;
		if (!"edges".equals(o.mode))
		{
			final long t = System.currentTimeMillis();
			final Path file = o.out.resolve("coverage.json");
			coverageLine = runCoverage(o, graph, made, file);
			written.add(file);
			System.out.println("coverage phase: " + seconds(t) + " s");
		}
		if (!"coverage".equals(o.mode))
		{
			final long t = System.currentTimeMillis();
			final Path file = o.out.resolve("edges.json");
			edgesLine = CoverageEdges.run(graph, o.squares, file, made);
			written.add(file);
			System.out.println("edges phase: " + seconds(t) + " s");
		}
		if (o.publish != null)
		{
			publish(written, o.publish);
		}
		System.out.println("total: " + seconds(begin) + " s");
		if (coverageLine != null)
		{
			System.out.println(coverageLine);
		}
		if (edgesLine != null)
		{
			System.out.println(edgesLine);
		}
		return 0;
	}

	private static Options parse(String[] args)
	{
		final Options o = new Options();
		for (int i = 0; i < args.length; i++)
		{
			final String a = args[i];
			if ("--selftest".equals(a))
			{
				o.selfTest = true;
				continue;
			}
			if ((i + 1) >= args.length)
			{
				throw new IllegalArgumentException("no value after " + a);
			}
			final String v = args[++i];
			switch (a)
			{
				case "--geodata":
				{
					o.geo = Path.of(v);
					break;
				}
				case "--out":
				{
					o.out = Path.of(v);
					break;
				}
				case "--datapack":
				{
					o.datapack = Path.of(v);
					break;
				}
				case "--areas":
				{
					o.areas = Path.of(v);
					break;
				}
				case "--mode":
				{
					if (!"coverage".equals(v) && !"edges".equals(v) && !"all".equals(v))
					{
						throw new IllegalArgumentException("--mode must be coverage, edges or all: " + v);
					}
					o.mode = v;
					break;
				}
				case "--regions":
				{
					final Set<String> set = new LinkedHashSet<>();
					for (String s : v.split(","))
					{
						final String key = s.trim();
						if (key.isEmpty())
						{
							continue;
						}
						if (!SQUARE_KEY.matcher(key).matches())
						{
							throw new IllegalArgumentException("--regions: not a map square \"tx_ty\": " + key);
						}
						set.add(key);
					}
					o.squares = set.isEmpty() ? null : set;
					break;
				}
				case "--near":
				{
					o.near = Integer.parseInt(v);
					if (o.near < CoverageGrid.STEP)
					{
						throw new IllegalArgumentException("--near below " + CoverageGrid.STEP + ": " + v);
					}
					break;
				}
				case "--publish":
				{
					o.publish = Path.of(v);
					break;
				}
				default:
				{
					throw new IllegalArgumentException("unknown argument: " + a);
				}
			}
		}
		return o;
	}

	static GraphInfo graphInfo()
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final List<AiRoutes.Edge> edges = AiRoutes.allEdges();
		final GraphInfo g = new GraphInfo();
		final boolean[] present = new boolean[nodes.length];
		for (int i = 0; i < nodes.length; i++)
		{
			present[i] = nodes[i] != null;
			if (present[i])
			{
				g.nodes++;
			}
		}
		final int[] from = new int[edges.size()];
		final int[] to = new int[edges.size()];
		for (int i = 0; i < edges.size(); i++)
		{
			from[i] = edges.get(i).from();
			to[i] = edges.get(i).to();
		}
		g.edges = edges.size();
		g.label = CoverageEngine.components(present, from, to);
		final int[] m = CoverageEngine.mainComponent(g.label);
		g.mainLabel = m[0];
		g.main = m[1];
		g.components = m[2];
		g.byTeleport = new boolean[nodes.length];
		for (int i = 0; i < nodes.length; i++)
		{
			if ((nodes[i] != null) && (g.label[i] != g.mainLabel) && (nodes[i].kind().equals("town") || nodes[i].kind().equals("arrival")))
			{
				g.byTeleport[g.label[i]] = true; // A gatekeeper or a teleport landing stands in this component: bots get into it.
			}
		}
		for (int i = 0; i < nodes.length; i++)
		{
			g.teleport += (g.label[i] >= 0) && g.byTeleport[g.label[i]] ? 1 : 0;
		}
		return g;
	}

	// ---------------------------------------------------------------- coverage

	private static String runCoverage(Options o, GraphInfo graph, String made, Path file) throws IOException
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final List<int[]> squares = listSquares(geo, o.geo, o.squares);
		if (squares.isEmpty())
		{
			throw new IllegalStateException("no geodata squares in " + o.geo);
		}
		System.out.println("coverage: " + squares.size() + " map squares" + (o.squares == null ? "" : " (only " + o.squares + ")"));
		final CoverageGrid grid = new CoverageGrid(geo, squares);
		grid.scan();
		final CoverageEngine engine = new CoverageEngine(grid, true);

		// Seeds (main component) and dropped marks (other components); the node lookup of NOPATH.
		final long seedAt = System.currentTimeMillis();
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final Map<Long, List<int[]>> close = new HashMap<>();
		int[] seeds = new int[256];
		int seedCount = 0;
		int seedMissed = 0;
		int dropped = 0;
		int droppedMissed = 0;
		for (int i = 0; i < nodes.length; i++)
		{
			final AiRoutes.Node n = nodes[i];
			if (n == null)
			{
				continue;
			}
			final boolean main = graph.seeded(i);
			if (main)
			{
				close.computeIfAbsent(cellKey(n.x() >> CLOSE_CELL_SHIFT, n.y() >> CLOSE_CELL_SHIFT), k -> new ArrayList<>()).add(new int[] { n.x(), n.y(), n.z() });
			}
			if (grid.columnAt(n.x(), n.y()) < 0)
			{
				continue;
			}
			final int p = grid.attach(n.x(), n.y(), n.z(), SEED_DZ);
			if (main)
			{
				if (p < 0)
				{
					seedMissed++;
					continue;
				}
				if (seedCount == seeds.length)
				{
					seeds = Arrays.copyOf(seeds, seeds.length * 2);
				}
				seeds[seedCount++] = p;
			}
			else if (p >= 0)
			{
				engine.markDropped(p);
				dropped++;
			}
			else
			{
				droppedMissed++;
			}
		}
		seeds = Arrays.copyOf(seeds, seedCount);
		int entrances = 0;
		int entrancesMissed = 0;
		final List<int[]> landings = new ArrayList<>();
		for (AiJourney.Link l : AiJourney.links())
		{
			if (l.on())
			{
				landings.add(new int[] { l.tx(), l.ty(), l.tz() });
			}
		}
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			landings.add(new int[] { d.x(), d.y(), d.z() });
		}
		for (AiJourney.Teleporter tp : AiJourney.teleporters())
		{
			for (AiJourney.Dest d : tp.dests())
			{
				landings.add(new int[] { d.x(), d.y(), d.z() });
			}
		}
		for (int[] l : landings)
		{
			if (grid.columnAt(l[0], l[1]) < 0)
			{
				continue;
			}
			final int p = grid.attach(l[0], l[1], l[2], ENTRANCE_DZ);
			if (p >= 0)
			{
				engine.markEntrance(p);
				entrances++;
			}
			else
			{
				entrancesMissed++;
			}
		}
		System.out.println("seeds " + seedCount + " (main nodes without a place " + seedMissed + "), dropped nodes " + dropped + " (without a place " + droppedMissed + "), entrance / teleport landings " + entrances + " (without a place " + entrancesMissed + "), " + seconds(seedAt) + " s");
		if (seedCount == 0)
		{
			throw new IllegalStateException("no node of the main road component stands on the loaded geodata");
		}

		// Water zones of the datapack, per loaded square.
		final List<int[]> water = CoverageAreas.readWater(o.datapack);
		final List<List<int[]>> waterOf = new ArrayList<>();
		for (int s = 0; s < grid.slots(); s++)
		{
			final List<int[]> list = new ArrayList<>();
			final int x1 = (grid.slotTx[s] - 20) * CoverageEngine.SQUARE;
			final int y1 = (grid.slotTy[s] - 18) * CoverageEngine.SQUARE;
			for (int[] c : water)
			{
				if ((Math.max(c[0], c[2]) >= x1) && (Math.min(c[0], c[2]) < (x1 + CoverageEngine.SQUARE)) && (Math.max(c[1], c[3]) >= y1) && (Math.min(c[1], c[3]) < (y1 + CoverageEngine.SQUARE)))
				{
					list.add(c);
				}
			}
			waterOf.add(list);
		}
		System.out.println("water zones (WaterZone, Cuboid): " + water.size());
		final IntPredicate underWater = p -> CoverageAreas.deepWater(waterOf.get(grid.slotOfPlace(p)), grid.x(p), grid.y(p), grid.z(p));
		final IntPredicate nodeClose = p -> nodeWithin(close, grid.x(p), grid.y(p), grid.z(p));

		final long runAt = System.currentTimeMillis();
		engine.run(seeds, o.near / CoverageGrid.STEP, MIN_PIECE, underWater, nodeClose);
		System.out.println("walk: " + seconds(runAt) + " s, geodata walk asks " + grid.walkAsks);

		// Areas.
		final List<CoverageAreas.Area> areas = new ArrayList<>();
		final List<String> unresolved = new ArrayList<>();
		CoverageAreas.build(o.areas, areas, unresolved);
		final int[][] slotAreas = new int[grid.slots()][];
		for (int s = 0; s < grid.slots(); s++)
		{
			final List<Integer> list = new ArrayList<>();
			for (int a = 0; a < areas.size(); a++)
			{
				if (areas.get(a).touches(grid.slotTx[s], grid.slotTy[s]))
				{
					list.add(a);
				}
			}
			slotAreas[s] = list.stream().mapToInt(Integer::intValue).toArray();
		}

		// Sums.
		final long sumAt = System.currentTimeMillis();
		final int[][] tileCounts = new int[grid.slots()][CoverageEngine.TILES * CoverageEngine.TILES * CoverageEngine.CODES];
		long sites = 0;
		long linked = 0;
		long near = 0;
		final long[] holes = new long[CoverageEngine.CODES];
		for (int p = 0; p < grid.places(); p++)
		{
			final int code = engine.code(p);
			if (code == CoverageEngine.NO_LAND)
			{
				continue;
			}
			final boolean isLinked = engine.linked(p);
			sites++;
			if (isLinked)
			{
				linked++;
			}
			if (code == CoverageEngine.COVERED)
			{
				near++;
			}
			else
			{
				holes[code]++;
			}
			final int s = grid.slotOfPlace(p);
			final int x = grid.x(p);
			final int y = grid.y(p);
			final int z = grid.z(p);
			tileCounts[s][(CoverageEngine.tileIndex(x, y, grid.slotTx[s], grid.slotTy[s]) * CoverageEngine.CODES) + code]++;
			for (int a : slotAreas[s])
			{
				final CoverageAreas.Area area = areas.get(a);
				if (area.contains(x, y, z))
				{
					area.add(code, isLinked);
				}
			}
		}
		final List<CoverageEngine.Hole> holeList = engine.holes(MAX_HOLES);
		System.out.println("sums: " + seconds(sumAt) + " s");

		// Report.
		final double pct = sites == 0 ? 0 : Math.round((near * 1000.0) / sites) / 10.0;
		long holeTotal = 0;
		for (long h : holes)
		{
			holeTotal += h;
		}
		final StringBuilder sb = new StringBuilder(1 << 20);
		sb.append("{\"format\":1,\"made\":").append(CoverageEngine.q(made));
		sb.append(",\"graph\":").append(graph.json());
		sb.append(",\"params\":{\"step\":").append(CoverageGrid.STEP).append(",\"near\":").append(o.near).append(",\"tile\":").append(CoverageEngine.TILE);
		sb.append(",\"minPiece\":").append(MIN_PIECE).append(",\"seedDz\":").append(SEED_DZ).append(",\"nodeClose\":").append(NODE_CLOSE).append(",\"wadeDepth\":").append(CoverageAreas.WADE_DEPTH);
		sb.append(",\"regionsOnly\":");
		if (o.squares == null)
		{
			sb.append("null");
		}
		else
		{
			sb.append('[');
			int i = 0;
			for (String key : o.squares)
			{
				sb.append(i++ > 0 ? "," : "").append(CoverageEngine.q(key));
			}
			sb.append(']');
		}
		sb.append('}');
		sb.append(",\"codes\":[");
		for (int c = 0; c < CoverageEngine.CODES; c++)
		{
			sb.append(c > 0 ? "," : "").append(CoverageEngine.q(c == 0 ? "NO_LAND" : CoverageEngine.CODE_NAMES[c]));
		}
		sb.append("],\"tileOrder\":").append(CoverageEngine.q("64x64 bytes per map square, index = row * 64 + column; column from the smaller world X (west) to the bigger, row from the smaller world Y (north) to the bigger; tile = 512 world units; base64"));
		sb.append(",\"summary\":{\"sites\":").append(sites).append(",\"linked\":").append(linked).append(",\"near\":").append(near);
		sb.append(",\"pct\":").append(String.format(Locale.ROOT, "%.1f", pct)).append(",\"holes\":").append(CoverageEngine.holesJson(holes)).append('}');
		sb.append(",\"areas\":[");
		for (int a = 0; a < areas.size(); a++)
		{
			final CoverageAreas.Area area = areas.get(a);
			sb.append(a > 0 ? ",\n" : "\n");
			sb.append("{\"name\":").append(CoverageEngine.q(area.name)).append(",\"kind\":").append(CoverageEngine.q(area.kind));
			sb.append(",\"sites\":").append(area.sites).append(",\"linked\":").append(area.linked).append(",\"near\":").append(area.near);
			sb.append(",\"pct\":").append(String.format(Locale.ROOT, "%.1f", area.pct())).append(",\"holes\":").append(CoverageEngine.holesJson(area.holes)).append('}');
		}
		sb.append("\n],\"areasUnresolved\":[");
		for (int i = 0; i < unresolved.size(); i++)
		{
			sb.append(i > 0 ? "," : "").append(CoverageEngine.q(unresolved.get(i)));
		}
		sb.append("],\"regions\":{");
		for (int s = 0; s < grid.slots(); s++)
		{
			final byte[][] bytes = CoverageEngine.tileBytes(tileCounts[s]);
			sb.append(s > 0 ? ",\n" : "\n");
			sb.append(CoverageEngine.q(grid.slotTx[s] + "_" + grid.slotTy[s])).append(":{\"cls\":").append(CoverageEngine.q(CoverageEngine.base64(bytes[0])));
			sb.append(",\"pct\":").append(CoverageEngine.q(CoverageEngine.base64(bytes[1]))).append('}');
		}
		sb.append("\n},\"holes\":[");
		for (int i = 0; i < holeList.size(); i++)
		{
			final CoverageEngine.Hole h = holeList.get(i);
			final int x = grid.x(h.place());
			final int y = grid.y(h.place());
			final int z = grid.z(h.place());
			sb.append(i > 0 ? ",\n" : "\n");
			sb.append("{\"x\":").append(x).append(",\"y\":").append(y).append(",\"z\":").append(z).append(",\"sites\":").append(h.size());
			sb.append(",\"why\":").append(CoverageEngine.q(CoverageEngine.CODE_NAMES[h.code()])).append(",\"area\":").append(CoverageEngine.q(CoverageAreas.areaOf(areas, x, y, z))).append('}');
		}
		sb.append("\n]}\n");
		writeAtomic(file, sb.toString());
		System.out.println("coverage report: " + file.toAbsolutePath() + " (pieces " + engine.pieces + ", counted " + engine.countedPieces + ", areas " + areas.size() + ", unresolved " + unresolved.size() + ")");
		return "COVERAGE DONE regions=" + grid.slots() + " sites=" + sites + " linked=" + linked + " near=" + near + " pct=" + String.format(Locale.ROOT, "%.1f", pct) + " holes=" + holeTotal;
	}

	/** The map squares to scan: the geodata files the core loaded, only those of {@code filter} when given (a missing one - an error). */
	private static List<int[]> listSquares(GeoEngine geo, Path dir, Set<String> filter) throws IOException
	{
		final List<int[]> out = new ArrayList<>();
		final Set<String> found = new LinkedHashSet<>();
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.l2j"))
		{
			for (Path f : ds)
			{
				final Matcher m = GEO_FILE.matcher(f.getFileName().toString());
				if (!m.matches())
				{
					continue;
				}
				final int tx = Integer.parseInt(m.group(1));
				final int ty = Integer.parseInt(m.group(2));
				final String key = tx + "_" + ty;
				if ((filter != null) && !filter.contains(key))
				{
					continue;
				}
				if ((tx < 0) || (ty < 0) || (tx >= 32) || (ty >= 32) || !geo.hasGeoPos(tx * 2048, ty * 2048))
				{
					System.out.println("  " + f.getFileName() + ": not loaded by GeoEngine - skipped");
					continue;
				}
				found.add(key);
				out.add(new int[] { tx, ty });
			}
		}
		if (filter != null)
		{
			for (String key : filter)
			{
				if (!found.contains(key))
				{
					throw new IllegalStateException("no loaded geodata for map square " + key + " in " + dir);
				}
			}
		}
		out.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
		return out;
	}

	private static long cellKey(int cx, int cy)
	{
		return (((long) cx) << 32) ^ (cy & 0xFFFFFFFFL);
	}

	private static boolean nodeWithin(Map<Long, List<int[]>> close, int x, int y, int z)
	{
		final int cx = x >> CLOSE_CELL_SHIFT;
		final int cy = y >> CLOSE_CELL_SHIFT;
		for (int dx = -1; dx <= 1; dx++)
		{
			for (int dy = -1; dy <= 1; dy++)
			{
				final List<int[]> list = close.get(cellKey(cx + dx, cy + dy));
				if (list == null)
				{
					continue;
				}
				for (int[] n : list)
				{
					final double ddx = n[0] - x;
					final double ddy = n[1] - y;
					final double ddz = n[2] - z;
					if (((ddx * ddx) + (ddy * ddy) + (ddz * ddz)) <= ((double) NODE_CLOSE * NODE_CLOSE))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- files

	/** Writes through a temporary file and a move (the reader never sees half a report). */
	static void writeAtomic(Path file, String text) throws IOException
	{
		final Path parent = file.toAbsolutePath().getParent();
		if (parent != null)
		{
			Files.createDirectories(parent);
		}
		final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(tmp, text, StandardCharsets.UTF_8);
		move(tmp, file);
	}

	private static void move(Path from, Path to) throws IOException
	{
		try
		{
			Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (AtomicMoveNotSupportedException e)
		{
			Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/** --publish: a copy of every report into {@code dir} (server\game\data\aibots\reports), each through a temporary file and a move. */
	private static void publish(List<Path> files, Path dir) throws IOException
	{
		Files.createDirectories(dir);
		for (Path f : files)
		{
			final Path target = dir.resolve(f.getFileName().toString());
			final Path tmp = dir.resolve(f.getFileName() + ".tmp");
			Files.copy(f, tmp, StandardCopyOption.REPLACE_EXISTING);
			move(tmp, target);
			System.out.println("published: " + target.toAbsolutePath());
		}
	}

	/** @return {@code true} if something listens on 127.0.0.1:{@value #GAME_PORT} (the game server is running) */
	private static boolean serverRunning()
	{
		try (Socket s = new Socket())
		{
			s.connect(new InetSocketAddress("127.0.0.1", GAME_PORT), PORT_TIMEOUT);
			return true;
		}
		catch (IOException e)
		{
			return false;
		}
	}

	private static String seconds(long since)
	{
		return String.format(Locale.ROOT, "%.1f", (System.currentTimeMillis() - since) / 1000.0);
	}
}
