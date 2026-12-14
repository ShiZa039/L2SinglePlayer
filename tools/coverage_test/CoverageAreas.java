package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Areas of the coverage summary (shapes, sums, the owner's list tools\coverage_test\areas.json resolved against the data) and the water
 * zones of the datapack - for CoverageTest. Data only: no geodata, no core call.
 */
final class CoverageAreas
{
	/** RouteGen.WADE_DEPTH (kb\tools\routegen\RouteGen.java): deeper water is swum, not walked. */
	static final int WADE_DEPTH = 60;
	/** Water zones as kb\tools\kb_routes.py water_cuboids reads them. */
	private static final Pattern ZONE = Pattern.compile("<zone\\b([^>]*)>(.*?)</zone>", Pattern.DOTALL);
	private static final Pattern ATTR = Pattern.compile("(\\w+)=\"([^\"]*)\"");
	private static final Pattern NODE = Pattern.compile("<node\\s+X=\"(-?\\d+)\"\\s+Y=\"(-?\\d+)\"");
	private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

	private CoverageAreas()
	{
	}

	/** A part of an area. */
	record Shape(int type, int a, int b, int c, int d, int zMin, int zMax)
	{
		/** A map square (a = tx, b = ty) within [zMin, zMax]. */
		static final int SQUARE_BAND = 0;
		/** A circle (a = x, b = y, c = radius), any height. */
		static final int CIRCLE = 1;
		/** A rectangle (a = x1, b = y1, c = x2, d = y2) within [zMin, zMax]. */
		static final int RECT = 2;
		/** A circle (a = x, b = y, c = radius) within [zMin, zMax] - a Seven Signs dungeon (AiSignsRules.inDungeon for one dungeon). */
		static final int CIRCLE_BAND = 3;

		boolean contains(int x, int y, int z)
		{
			switch (type)
			{
				case SQUARE_BAND:
				{
					return (((x >> 15) + 20) == a) && (((y >> 15) + 18) == b) && (z >= zMin) && (z <= zMax);
				}
				case CIRCLE:
				{
					return Math.hypot(x - a, y - b) <= c;
				}
				case RECT:
				{
					return (x >= Math.min(a, c)) && (x <= Math.max(a, c)) && (y >= Math.min(b, d)) && (y <= Math.max(b, d)) && (z >= zMin) && (z <= zMax);
				}
				default:
				{
					return (z >= zMin) && (z <= zMax) && (Math.hypot(x - a, y - b) <= c);
				}
			}
		}

		/** The shape may hold a point of map square (tx, ty). */
		boolean touches(int tx, int ty)
		{
			final int x1 = (tx - 20) * CoverageEngine.SQUARE;
			final int y1 = (ty - 18) * CoverageEngine.SQUARE;
			final int x2 = x1 + CoverageEngine.SQUARE;
			final int y2 = y1 + CoverageEngine.SQUARE;
			switch (type)
			{
				case SQUARE_BAND:
				{
					return (a == tx) && (b == ty);
				}
				case RECT:
				{
					return (Math.max(a, c) >= x1) && (Math.min(a, c) < x2) && (Math.max(b, d) >= y1) && (Math.min(b, d) < y2);
				}
				default:
				{
					return ((a + c) >= x1) && ((a - c) < x2) && ((b + c) >= y1) && ((b - c) < y2);
				}
			}
		}
	}

	/** A named area of the summary and its sums. */
	static final class Area
	{
		final String name;
		final String kind;
		final List<Shape> shapes = new ArrayList<>();
		long sites;
		long linked;
		long near;
		final long[] holes = new long[CoverageEngine.CODES];

		Area(String name, String kind)
		{
			this.name = name;
			this.kind = kind;
		}

		boolean contains(int x, int y, int z)
		{
			for (Shape s : shapes)
			{
				if (s.contains(x, y, z))
				{
					return true;
				}
			}
			return false;
		}

		boolean touches(int tx, int ty)
		{
			for (Shape s : shapes)
			{
				if (s.touches(tx, ty))
				{
					return true;
				}
			}
			return false;
		}

		/** One counted place of this area. */
		void add(int code, boolean isLinked)
		{
			sites++;
			if (isLinked)
			{
				linked++;
			}
			if (code == CoverageEngine.COVERED)
			{
				near++;
			}
			else if (code >= CoverageEngine.HOLE_FIRST)
			{
				holes[code]++;
			}
		}

		double pct()
		{
			return sites == 0 ? 0 : Math.round((near * 1000.0) / sites) / 10.0;
		}
	}

	// ---------------------------------------------------------------- the areas of the summary

	/**
	 * The areas of the summary, in this order: the owner's list (tools\coverage_test\areas.json - references to the data only), the Seven
	 * Signs dungeons (AiSignsRules.DUNGEONS, the band of AiSignsRules.inDungeon), the towns (kb travel.json names, AiData.getTowns points,
	 * AiKarma.TOWN_RADIUS), every region record of kb\zone_names.json (records of one name together; a record is its whole map square
	 * within zBottom..zTop). A reference that does not resolve goes into {@code unresolved}.
	 */
	static void build(Path ownerFile, List<Area> out, List<String> unresolved) throws IOException
	{
		final Map<String, Area> regions = new LinkedHashMap<>();
		final Object zoneRoot = AiData.parseJson(Files.readString(AiData.KB_DIR.resolve("zone_names.json"), StandardCharsets.UTF_8));
		for (Object r : AiData.getList(zoneRoot, "regions"))
		{
			final String name = AiData.getString(r, "name", "");
			final List<?> tile = AiData.getList(r, "tile");
			if (name.isEmpty() || (tile.size() < 2) || !(tile.get(0) instanceof Number) || !(tile.get(1) instanceof Number))
			{
				continue;
			}
			final int top = AiData.get(r, "zTop") instanceof Number n ? n.intValue() : Integer.MAX_VALUE;
			final int bottom = AiData.get(r, "zBottom") instanceof Number n ? n.intValue() : Integer.MIN_VALUE;
			regions.computeIfAbsent(name, k -> new Area(k, "region")).shapes.add(new Shape(Shape.SQUARE_BAND, ((Number) tile.get(0)).intValue(), ((Number) tile.get(1)).intValue(), 0, 0, bottom, top));
		}

		// Town names as AiKb reads them: the first name of a travel edge leading to the town index.
		final Map<Integer, String> townNames = new HashMap<>();
		final Object travel = AiData.parseJson(Files.readString(AiData.KB_DIR.resolve("travel.json"), StandardCharsets.UTF_8));
		for (Object t : AiData.getList(travel, "towns"))
		{
			for (Object e : AiData.getList(t, "edges"))
			{
				if ((AiData.get(e, "to") instanceof Number n) && (n.intValue() >= 0))
				{
					townNames.putIfAbsent(n.intValue(), AiData.getString(e, "name", "?"));
				}
			}
		}
		final Map<String, Area> towns = new LinkedHashMap<>();
		final List<AiData.Town> townList = AiData.getTowns();
		for (int i = 0; i < townList.size(); i++)
		{
			final AiData.Town t = townList.get(i);
			final String name = townNames.containsKey(i) ? townNames.get(i) : "town #" + i;
			towns.computeIfAbsent(name, k -> new Area(k, "town")).shapes.add(new Shape(Shape.CIRCLE, t.x(), t.y(), AiKarma.TOWN_RADIUS, 0, 0, 0));
		}

		final Map<String, Area> dungeons = new LinkedHashMap<>();
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			dungeons.computeIfAbsent(d.name(), k -> new Area(k, "dungeon")).shapes.add(new Shape(Shape.CIRCLE_BAND, d.x(), d.y(), AiSignsRules.DUNGEON_RADIUS, 0, d.z() - AiSignsRules.DUNGEON_BELOW, d.z() + AiSignsRules.DUNGEON_ABOVE));
		}

		final Object owner = AiData.parseJson(Files.readString(ownerFile, StandardCharsets.UTF_8));
		if (AiData.getInt(owner, "format") != 1)
		{
			throw new IllegalStateException(ownerFile + ": \"format\": 1 expected");
		}
		for (Object u : AiData.getList(owner, "unresolved"))
		{
			unresolved.add("areas.json: " + u);
		}
		final List<Area> ownerAreas = new ArrayList<>();
		for (Object a : AiData.getList(owner, "areas"))
		{
			final String name = AiData.getString(a, "name", "");
			if (name.isEmpty())
			{
				unresolved.add("areas.json: an area without a name");
				continue;
			}
			final Area area = new Area(name, "owner");
			for (Object ref : AiData.getList(a, "refs"))
			{
				final String bad = resolve(ref, area, regions, towns, dungeons);
				if (bad != null)
				{
					unresolved.add(name + ": " + bad);
				}
			}
			if (area.shapes.isEmpty())
			{
				unresolved.add(name + ": nothing resolved - left out of the summary");
				continue;
			}
			ownerAreas.add(area);
		}
		out.addAll(ownerAreas);
		out.addAll(dungeons.values());
		out.addAll(towns.values());
		out.addAll(regions.values());
	}

	/** @return {@code null} when the reference added its shapes to {@code area}, else why not */
	private static String resolve(Object ref, Area area, Map<String, Area> regions, Map<String, Area> towns, Map<String, Area> dungeons)
	{
		if (AiData.get(ref, "zone_names") instanceof String s)
		{
			final Area r = regions.get(s);
			if (r == null)
			{
				return "zone_names \"" + s + "\" not in kb\\zone_names.json regions";
			}
			area.shapes.addAll(r.shapes);
			return null;
		}
		if (AiData.get(ref, "town") instanceof String s)
		{
			final Area t = towns.get(s);
			if (t == null)
			{
				return "town \"" + s + "\" not among the kb travel.json town names";
			}
			area.shapes.addAll(t.shapes);
			return null;
		}
		if (AiData.get(ref, "dungeon") instanceof String s)
		{
			final Area d = dungeons.get(s);
			if (d == null)
			{
				return "dungeon \"" + s + "\" not in AiSignsRules.DUNGEONS";
			}
			area.shapes.addAll(d.shapes);
			return null;
		}
		if (AiData.get(ref, "hunting_zone") instanceof Number n)
		{
			for (AiData.Zone z : AiData.getZones())
			{
				if (z.id() == n.intValue())
				{
					area.shapes.add(new Shape(Shape.CIRCLE, z.x(), z.y(), z.radius(), 0, 0, 0));
					return null;
				}
			}
			return "hunting_zone " + n.intValue() + " not in kb hunting zones";
		}
		if (AiData.get(ref, "rect") instanceof Map<?, ?> rect)
		{
			final String src = AiData.getString(rect, "src", "");
			if (src.isEmpty())
			{
				return "rect without \"src\" (coordinates must come from a project file)";
			}
			final int zMin = AiData.get(rect, "zMin") instanceof Number zn ? zn.intValue() : Integer.MIN_VALUE;
			final int zMax = AiData.get(rect, "zMax") instanceof Number zx ? zx.intValue() : Integer.MAX_VALUE;
			area.shapes.add(new Shape(Shape.RECT, AiData.getInt(rect, "x1"), AiData.getInt(rect, "y1"), AiData.getInt(rect, "x2"), AiData.getInt(rect, "y2"), zMin, zMax));
			return null;
		}
		return "unknown reference " + ref;
	}

	/** The first area holding a point (owner, dungeon, town, region - the summary order); "" - none. */
	static String areaOf(List<Area> areas, int x, int y, int z)
	{
		for (Area a : areas)
		{
			if (a.contains(x, y, z))
			{
				return a.name;
			}
		}
		return "";
	}

	// ---------------------------------------------------------------- water

	/** RouteGen.underWater: inside a water cuboid and deeper than {@value #WADE_DEPTH} under its top. */
	static boolean deepWater(List<int[]> cuboids, int x, int y, int z)
	{
		for (int[] c : cuboids)
		{
			if ((x >= Math.min(c[0], c[2])) && (x <= Math.max(c[0], c[2])) && (y >= Math.min(c[1], c[3])) && (y <= Math.max(c[1], c[3])) && (z >= c[4]) && (z < (c[5] - WADE_DEPTH)))
			{
				return true;
			}
		}
		return false;
	}

	/** WaterZone cuboids of zones/*.xml in the datapack zip: {x1, y1, x2, y2, minZ, maxZ} (kb\tools\kb_routes.py water_cuboids). */
	static List<int[]> readWater(Path datapack) throws IOException
	{
		final List<int[]> out = new ArrayList<>();
		try (ZipFile zip = new ZipFile(datapack.toFile()))
		{
			final Enumeration<? extends ZipEntry> entries = zip.entries();
			while (entries.hasMoreElements())
			{
				final ZipEntry e = entries.nextElement();
				final String name = e.getName();
				if (!name.startsWith("zones/") || !name.endsWith(".xml"))
				{
					continue;
				}
				final String text;
				try (InputStream in = zip.getInputStream(e))
				{
					text = COMMENT.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8)).replaceAll("");
				}
				final Matcher zm = ZONE.matcher(text);
				while (zm.find())
				{
					final Map<String, String> attrs = new HashMap<>();
					final Matcher am = ATTR.matcher(zm.group(1));
					while (am.find())
					{
						attrs.put(am.group(1), am.group(2));
					}
					if (!"WaterZone".equals(attrs.get("type")) || !"Cuboid".equals(attrs.get("shape")))
					{
						continue;
					}
					final Matcher nm = NODE.matcher(zm.group(2));
					final List<int[]> pts = new ArrayList<>();
					while (nm.find())
					{
						pts.add(new int[] { Integer.parseInt(nm.group(1)), Integer.parseInt(nm.group(2)) });
					}
					if (pts.size() >= 2)
					{
						out.add(new int[] { pts.get(0)[0], pts.get(0)[1], pts.get(1)[0], pts.get(1)[1], Integer.parseInt(attrs.getOrDefault("minZ", "-99999")), Integer.parseInt(attrs.getOrDefault("maxZ", "99999")) });
					}
				}
			}
		}
		return out;
	}
}
