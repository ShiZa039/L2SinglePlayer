/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * U4 (map editor): map tiles drawn from the server geodata - what the bots walk on. Part of the bot body: reads the GeoEngine.
 */
package org.l2jmobius.gameserver.aibots;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.imageio.ImageIO;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;

/**
 * Tiles of the map editor (Leaflet, CRS.Simple: longitude = world X, latitude = -world Y; zoom 0 = one pixel per geodata cell of
 * 16 units, zoom -1 = 32 units, ... {@value #MIN_ZOOM} = 1024 units). A pixel shows the top layer of its cell: height by colour,
 * light from the north-west (hillshade), cells not open to all four sides (walls, cliffs, fences) darker at zoom 0, no geodata dark
 * blue.
 * Tiles are cached in memory and on disk ({@code data/aibots/map_cache/v2}); the geodata does not change while the server runs.
 */
final class AiMapTiles
{
	private static final Logger LOGGER = Logger.getLogger(AiMapTiles.class.getName());

	static final int TILE = 256;
	static final int MIN_ZOOM = -6;
	static final int MAX_NATIVE_ZOOM = 0;
	private static final int CELL = 16;
	private static final Path CACHE = Path.of("data", "aibots", "map_cache", "v2");
	private static final int MEMORY_TILES = 400;
	private static final int NO_GEO = 0x1B2532;
	private static final int OUTSIDE = 0x10151C;
	private static final int WALL = 0x24201C;
	/** Height -> colour stops: below the sea, lowland, hills, mountains, peaks. */
	private static final int[] STOP_Z =
	{
		-6000,
		-3800,
		-2500,
		-1200,
		0,
		1800,
		4000
	};
	private static final int[] STOP_RGB =
	{
		0x2E3B2A,
		0x40603A,
		0x5E7E45,
		0x8C9255,
		0xA88C5C,
		0xB9A58E,
		0xE4E0D8
	};

	private static final Map<String, byte[]> MEMORY = new LinkedHashMap<>(MEMORY_TILES, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest)
		{
			return size() > MEMORY_TILES;
		}
	};
	private static byte[] _empty;

	private AiMapTiles()
	{
	}

	/** World bounds of the geodata tiles of the server ({@code World.TILE_*}): [minX, minY, maxX, maxY]. */
	static int[] bounds()
	{
		return new int[]
		{
			World.WORLD_X_MIN,
			World.WORLD_Y_MIN,
			World.WORLD_X_MAX,
			World.WORLD_Y_MAX
		};
	}

	/** World units per pixel at a zoom. */
	static int unitsPerPixel(int zoom)
	{
		return CELL << Math.max(0, -zoom);
	}

	/**
	 * @return the PNG of tile (tx, ty) at {@code zoom} ({@value #MIN_ZOOM}..{@value #MAX_NATIVE_ZOOM}); outside the world - an empty
	 *         dark tile
	 */
	static byte[] tile(int zoom, int tx, int ty)
	{
		if ((zoom < MIN_ZOOM) || (zoom > MAX_NATIVE_ZOOM))
		{
			return empty();
		}
		final String key = zoom + "/" + tx + "_" + ty;
		synchronized (MEMORY)
		{
			final byte[] hit = MEMORY.get(key);
			if (hit != null)
			{
				return hit;
			}
		}
		final Path file = CACHE.resolve(zoom + "").resolve(tx + "_" + ty + ".png");
		byte[] png = null;
		try
		{
			if (Files.exists(file))
			{
				png = Files.readAllBytes(file);
			}
		}
		catch (IOException e)
		{
			png = null;
		}
		if (png == null)
		{
			png = render(zoom, tx, ty);
			try
			{
				Files.createDirectories(file.getParent());
				Files.write(file, png);
			}
			catch (IOException e)
			{
				LOGGER.log(Level.FINE, "AiMapTiles: cannot cache " + file, e);
			}
		}
		synchronized (MEMORY)
		{
			MEMORY.put(key, png);
		}
		return png;
	}

	private static synchronized byte[] empty()
	{
		if (_empty == null)
		{
			final BufferedImage img = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_RGB);
			for (int y = 0; y < TILE; y++)
			{
				for (int x = 0; x < TILE; x++)
				{
					img.setRGB(x, y, OUTSIDE);
				}
			}
			_empty = encode(img);
		}
		return _empty;
	}

	/** Draws a tile from the geodata (one sample per pixel, the cell under the pixel's centre). */
	static byte[] render(int zoom, int tx, int ty)
	{
		final int u = unitsPerPixel(zoom);
		final long x0 = (long) tx * TILE * u;
		final long y0 = (long) ty * TILE * u;
		final int[] b = bounds();
		if (((x0 + ((long) TILE * u)) <= b[0]) || (x0 >= b[2]) || ((y0 + ((long) TILE * u)) <= b[1]) || (y0 >= b[3]))
		{
			return empty();
		}
		final GeoEngine geo = GeoEngine.getInstance();
		// Heights with a margin of M pixels for the shading; Integer.MIN_VALUE = outside, MIN_VALUE + 1 = no geodata.
		final int m = 2;
		final int n = TILE + (2 * m);
		final int[] h = new int[n * n];
		final boolean[] wall = new boolean[n * n];
		for (int j = 0; j < n; j++)
		{
			final long wy = (y0 + ((long) (j - m) * u) + (u / 2));
			for (int i = 0; i < n; i++)
			{
				final long wx = (x0 + ((long) (i - m) * u) + (u / 2));
				final int k = (j * n) + i;
				if ((wx < b[0]) || (wx >= b[2]) || (wy < b[1]) || (wy >= b[3]))
				{
					h[k] = Integer.MIN_VALUE;
					continue;
				}
				final int gx = GeoEngine.getGeoX((int) wx);
				final int gy = GeoEngine.getGeoY((int) wy);
				if (!geo.hasGeoPos(gx, gy))
				{
					h[k] = Integer.MIN_VALUE + 1;
					continue;
				}
				final int z = geo.getNextLowerZ(gx, gy, Short.MAX_VALUE);
				h[k] = z;
				wall[k] = !geo.checkNearestNswe(gx, gy, z, Cell.NSWE_ALL);
			}
		}
		// The shading reads 3x3 averaged heights: the geodata stores heights in steps, and the plain neighbour difference of steps
		// drew a grid of bright and dark lines over flat fields.
		final double[] hb = new double[n * n];
		for (int j = 1; j < (n - 1); j++)
		{
			for (int i = 1; i < (n - 1); i++)
			{
				double sum = 0;
				int cnt = 0;
				for (int dj = -1; dj <= 1; dj++)
				{
					for (int di = -1; di <= 1; di++)
					{
						final int v = h[((j + dj) * n) + i + di];
						if (v > (Integer.MIN_VALUE + 1))
						{
							sum += v;
							cnt++;
						}
					}
				}
				hb[(j * n) + i] = cnt == 0 ? Double.NaN : sum / cnt;
			}
		}
		final BufferedImage img = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_RGB);
		for (int j = m; j < (n - m); j++)
		{
			for (int i = m; i < (n - m); i++)
			{
				final int k = (j * n) + i;
				final int z = h[k];
				int rgb;
				if (z == Integer.MIN_VALUE)
				{
					rgb = OUTSIDE;
				}
				else if (z == (Integer.MIN_VALUE + 1))
				{
					rgb = NO_GEO;
				}
				else
				{
					rgb = heightColor(z);
					final double nw = hb[k - n - 1];
					final double se = hb[k + n + 1];
					final double slope = (Double.isNaN(nw) || Double.isNaN(se)) ? 0 : (nw - se) / (2 * u * 1.414);
					final double light = Math.max(0.55, Math.min(1.3, 0.94 + (slope * 1.3)));
					rgb = scale(rgb, light);
					if (wall[k] && (zoom >= 0))
					{
						rgb = mix(rgb, WALL, 0.45); // Only at full scale (a pixel = a cell): smaller, the marks of the cells make a noisy grid.
					}
				}
				img.setRGB(i - m, j - m, rgb);
			}
		}
		return encode(img);
	}

	private static int heightColor(int z)
	{
		if (z <= STOP_Z[0])
		{
			return STOP_RGB[0];
		}
		for (int s = 1; s < STOP_Z.length; s++)
		{
			if (z <= STOP_Z[s])
			{
				return mix(STOP_RGB[s - 1], STOP_RGB[s], (z - STOP_Z[s - 1]) / (double) (STOP_Z[s] - STOP_Z[s - 1]));
			}
		}
		return STOP_RGB[STOP_RGB.length - 1];
	}

	private static int mix(int a, int b, double t)
	{
		final double s = Math.max(0, Math.min(1, t));
		final int r = (int) ((((a >> 16) & 0xFF) * (1 - s)) + (((b >> 16) & 0xFF) * s));
		final int g = (int) ((((a >> 8) & 0xFF) * (1 - s)) + (((b >> 8) & 0xFF) * s));
		final int bl = (int) (((a & 0xFF) * (1 - s)) + ((b & 0xFF) * s));
		return (r << 16) | (g << 8) | bl;
	}

	private static int scale(int rgb, double f)
	{
		final int r = Math.min(255, (int) (((rgb >> 16) & 0xFF) * f));
		final int g = Math.min(255, (int) (((rgb >> 8) & 0xFF) * f));
		final int b = Math.min(255, (int) ((rgb & 0xFF) * f));
		return (r << 16) | (g << 8) | b;
	}

	private static byte[] encode(BufferedImage img)
	{
		try (ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024))
		{
			ImageIO.write(img, "png", out);
			return out.toByteArray();
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiMapTiles: PNG encoding failed", e);
			return new byte[0];
		}
	}

	/** The height of the walkable layer nearest to {@code zHint} at (x, y) (the top one with {@code zHint} = Short.MAX_VALUE). */
	static int heightAt(int x, int y, int zHint)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y))
		{
			return zHint == Short.MAX_VALUE ? 0 : zHint;
		}
		return zHint == Short.MAX_VALUE ? geo.getNextLowerZ(GeoEngine.getGeoX(x), GeoEngine.getGeoY(y), Short.MAX_VALUE) : geo.getHeight(x, y, zHint);
	}
}
