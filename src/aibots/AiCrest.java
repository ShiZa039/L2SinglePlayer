/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (user 18.11 "crests and mottos"): a clan crest drawn from the clan's name and nature.
 * Core 18.11d (user quiz 18.11 #2: "draw the crests exactly in the format and size the client accepts"; "by the nature and the race",
 * "the alliance crest too", "a new crest at events"): the client sends a crest as a DDS DXT1 texture of 16 x 16 (an ally crest 8 x 16)
 * made of the 16 x 12 (8 x 12) BMP - RequestSetPledgeCrest takes at most 256 bytes, RequestSetAllyCrest 192. Which of the 16 rows carry
 * the 12 rows of the picture and the exact header are learned from the client itself: the GM sets the test BMP (tools\crest_test) as
 * his clan's crest, the server reads it back (learn) and draws every bot crest the same way (data\aibots\crest_format.json).
 * Data only, no core calls.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.logging.Logger;

/**
 * A crest: the field in the colors of the leader's race (one color, split in two, quartered or with a border), a charge of the clan's
 * nature (war - sword, crossed swords, axe; cruel - skull, fangs, claws; greed - coin, key, gem; honor - tower, star, cross; kind - tree,
 * leaf, heart), a crown above it for a castle's lord. The name and the generation (a new leader, a new crest) choose the variant - the
 * same clan keeps its crest, two clans get different ones (AiClan checks the signature).
 */
final class AiCrest
{
	private static final Logger LOGGER = Logger.getLogger(AiCrest.class.getName());
	/** The picture as the player draws it (the client's BMP). */
	static final int LW = 16;
	static final int LH = 12;
	static final int ALLY_LW = 8;
	private static final File FORMAT_FILE = new File("data/aibots/crest_format.json");
	/** The colors of the client's test BMP: row r is (40 + 16 r, 40 + 16 r, 0) - tools\crest_test. */
	private static final int TEST_BASE = 40;
	private static final int TEST_STEP = 16;

	/** How the client packs a crest: the header, the texture size and the picture row of every texture row (-1 none). */
	static final class Format
	{
		byte[] header;
		int w;
		int h;
		int[] rows;
		boolean learned;

		Format(int w, int h)
		{
			this.w = w;
			this.h = h;
			this.header = standardHeader(w, h);
			this.rows = new int[h];
			for (int p = 0; p < h; p++)
			{
				this.rows[p] = Math.max(0, Math.min(LH - 1, p - ((h - LH) / 2))); // Until learned: the picture in the middle, edges repeated.
			}
		}
	}

	private static Format _pledge = new Format(16, 16);
	private static Format _ally = new Format(8, 16);
	private static boolean _loaded;

	private static final String[][] CHARGES_WAR =
	{
		{
			"...##...",
			"...##...",
			"...##...",
			"...##...",
			".######.",
			"...##...",
			"...##...",
			"...##..."
		},
		{
			"#......#",
			".#....#.",
			"..#..#..",
			"...##...",
			"...##...",
			"..#..#..",
			".#....#.",
			"##....##"
		},
		{
			".###....",
			"######..",
			"######..",
			".###.#..",
			".....#..",
			".....#..",
			".....#..",
			".....#.."
		}
	};
	private static final String[][] CHARGES_CRUEL =
	{
		{
			".######.",
			"########",
			"##.##.##",
			"##.##.##",
			"########",
			".######.",
			".#.##.#.",
			"..####.."
		},
		{
			"########",
			".######.",
			".##..##.",
			".##..##.",
			"..#..#..",
			"..#..#..",
			"........",
			"........"
		},
		{
			"#..#..#.",
			"#..#..#.",
			".#..#..#",
			".#..#..#",
			"..#..#..",
			"..#..#..",
			"...#..#.",
			"........"
		}
	};
	private static final String[][] CHARGES_GREED =
	{
		{
			"..####..",
			".######.",
			"###..###",
			"##.##.##",
			"##.##.##",
			"###..###",
			".######.",
			"..####.."
		},
		{
			"..###...",
			".#...#..",
			".#...#..",
			"..###...",
			"...#....",
			"...##...",
			"...#....",
			"...##..."
		},
		{
			"...##...",
			"..####..",
			".######.",
			"########",
			".######.",
			"..####..",
			"...##...",
			"........"
		}
	};
	private static final String[][] CHARGES_HONOR =
	{
		{
			"#.#..#.#",
			"########",
			".######.",
			".##..##.",
			".######.",
			".######.",
			".######.",
			"########"
		},
		{
			"...##...",
			"...##...",
			"########",
			".######.",
			"..####..",
			".##..##.",
			"##....##",
			"........"
		},
		{
			"...##...",
			"...##...",
			"########",
			"########",
			"...##...",
			"...##...",
			"...##...",
			"...##..."
		}
	};
	private static final String[][] CHARGES_KIND =
	{
		{
			"...##...",
			"..####..",
			".######.",
			"########",
			".######.",
			"...##...",
			"...##...",
			"..####.."
		},
		{
			"....###.",
			"...####.",
			"..#####.",
			".#####..",
			".####...",
			".###....",
			"#.......",
			"........"
		},
		{
			".##..##.",
			"########",
			"########",
			"########",
			".######.",
			"..####..",
			"...##...",
			"........"
		}
	};
	private static final String[] CROWN =
	{
		"#.#..#.#",
		"########"
	};
	private static final String[][] ALLY_CHARGES =
	{
		{
			"..##..",
			"######",
			".####.",
			".#..#.",
			"#....#",
			"......",
			"......"
		},
		{
			"######",
			"######",
			"######",
			"###.##",
			"##..##",
			"#....#",
			"......"
		},
		{
			"..##..",
			".####.",
			"##..##",
			"#....#",
			"..##..",
			".####.",
			"##..##"
		},
		{
			"..##..",
			".####.",
			"######",
			"######",
			".####.",
			"..##..",
			"......"
		},
		{
			"..##..",
			"..##..",
			"..##..",
			"######",
			"..##..",
			"..##..",
			"..##.."
		}
	};

	private AiCrest()
	{
	}

	/** The field colors of a race: {field A, field B}. */
	private static int[] racePalette(String race)
	{
		return switch (race == null ? "" : race.toUpperCase())
		{
			case "ELF" -> new int[]
			{
				0x2E8B57,
				0xC0C8C0
			};
			case "DARK_ELF" -> new int[]
			{
				0x5A2A82,
				0x141420
			};
			case "ORC" -> new int[]
			{
				0x8B1A1A,
				0x6B4423
			};
			case "DWARF" -> new int[]
			{
				0xC9A227,
				0x5A3A1A
			};
			default -> new int[]
			{
				0x2050B0,
				0xD8D8E0
			};
		};
	}

	/** The charge color and the border color of a nature, two variants each. */
	private static int[] naturePalette(AiClan.Style style, int v)
	{
		final int[][] o = switch (style)
		{
			case CRUEL -> new int[][]
			{
				{
					0xE8E4D8,
					0x101010
				},
				{
					0xB01010,
					0x101010
				}
			};
			case WAR -> new int[][]
			{
				{
					0xC8CCD0,
					0x601010
				},
				{
					0xE04020,
					0x202020
				}
			};
			case GREED -> new int[][]
			{
				{
					0xF0C030,
					0x403010
				},
				{
					0xF0E070,
					0x204020
				}
			};
			case KIND -> new int[][]
			{
				{
					0x40C060,
					0xF0F0F0
				},
				{
					0xF0F0F0,
					0x2A6030
				}
			};
			default -> new int[][]
			{
				{
					0xF0F0F0,
					0xC0A040
				},
				{
					0xF0D060,
					0x203060
				}
			};
		};
		return o[Math.floorMod(v, o.length)];
	}

	private static String[][] charges(AiClan.Style style)
	{
		return switch (style)
		{
			case WAR -> CHARGES_WAR;
			case CRUEL -> CHARGES_CRUEL;
			case GREED -> CHARGES_GREED;
			case KIND -> CHARGES_KIND;
			default -> CHARGES_HONOR;
		};
	}

	/** The variant numbers of a crest: {charge, palette, pattern} - two clans with the same signature get another generation. */
	static int signature(String clanName, AiClan.Style style, String race, int gen)
	{
		final int seed = (clanName.hashCode() * 31) + (gen * 7919);
		final int charge = Math.floorMod(seed >>> 3, charges(style).length);
		final int pal = Math.floorMod(seed >>> 7, 2);
		final int pattern = Math.floorMod(seed >>> 11, 5);
		return (style.ordinal() * 1000) + (race == null ? 0 : Math.floorMod(race.hashCode(), 7) * 100) + (charge * 20) + (pal * 5) + pattern;
	}

	/** The 16 x 12 picture of a clan crest (RGB per pixel, row by row). */
	static int[] picture(String clanName, AiClan.Style style, String race, int gen, boolean lord)
	{
		final int seed = (clanName.hashCode() * 31) + (gen * 7919);
		final String[][] set = charges(style);
		final String[] charge = set[Math.floorMod(seed >>> 3, set.length)];
		final int[] nat = naturePalette(style, Math.floorMod(seed >>> 7, 2));
		final int[] field = racePalette(race);
		final int pattern = Math.floorMod(seed >>> 11, 5); // 0 plain, 1 per pale, 2 per fess, 3 quartered, 4 bordure
		final int[] px = new int[LW * LH];
		for (int y = 0; y < LH; y++)
		{
			for (int x = 0; x < LW; x++)
			{
				int c;
				if ((x == 0) || (x == (LW - 1)) || (y == 0) || (y == (LH - 1)))
				{
					c = nat[1];
				}
				else
				{
					c = switch (pattern)
					{
						case 1 -> x < (LW / 2) ? field[0] : field[1];
						case 2 -> y < (LH / 2) ? field[0] : field[1];
						case 3 -> ((x < (LW / 2)) == (y < (LH / 2))) ? field[0] : field[1];
						case 4 -> ((x == 1) || (x == (LW - 2)) || (y == 1) || (y == (LH - 2))) ? field[1] : field[0];
						default -> field[0];
					};
				}
				px[(y * LW) + x] = c;
			}
		}
		final int top = lord ? 3 : 2;
		draw(px, LW, charge, 4, top, contrast(nat, field), LH - 1);
		if (lord)
		{
			draw(px, LW, CROWN, 4, 1, 0xF0C830, LH - 1);
		}
		return px;
	}

	/** The 8 x 12 picture of an alliance crest. */
	static int[] allyPicture(String allyName, AiClan.Style style, String race)
	{
		final int seed = allyName.hashCode() * 17;
		final String[] charge = ALLY_CHARGES[Math.floorMod(seed >>> 3, ALLY_CHARGES.length)];
		final int[] nat = naturePalette(style, Math.floorMod(seed >>> 7, 2));
		final int[] field = racePalette(race);
		final int[] px = new int[ALLY_LW * LH];
		for (int y = 0; y < LH; y++)
		{
			for (int x = 0; x < ALLY_LW; x++)
			{
				px[(y * ALLY_LW) + x] = (x == 0) || (x == (ALLY_LW - 1)) || (y == 0) || (y == (LH - 1)) ? nat[1] : y < (LH / 2) ? field[0] : field[1];
			}
		}
		draw(px, ALLY_LW, charge, 1, 3, contrast(nat, field), LH - 1);
		return px;
	}

	/** The charge color that stands out on both field colors: the nature's own if it does, else white or black. */
	private static int contrast(int[] nat, int[] field)
	{
		int best = nat[0];
		int bestD = Math.min(dist(nat[0], field[0]), dist(nat[0], field[1]));
		if (bestD >= 9000)
		{
			return best;
		}
		for (int c : new int[]
		{
			nat[1],
			0xF4F0E0,
			0x101010,
			0xF0C830
		})
		{
			final int d = Math.min(dist(c, field[0]), dist(c, field[1]));
			if (d > bestD)
			{
				bestD = d;
				best = c;
			}
		}
		return best;
	}

	private static void draw(int[] px, int w, String[] bitmap, int ox, int oy, int color, int maxY)
	{
		for (int y = 0; y < bitmap.length; y++)
		{
			for (int x = 0; x < bitmap[y].length(); x++)
			{
				final int tx = ox + x;
				final int ty = oy + y;
				if ((bitmap[y].charAt(x) == '#') && (tx > 0) && (tx < (w - 1)) && (ty > 0) && (ty < maxY))
				{
					px[(ty * w) + tx] = color;
				}
			}
		}
	}

	/** The crest of a clan in the client's format (same name and generation, same crest). */
	static byte[] make(String clanName, AiClan.Style style, String race, int gen, boolean lord)
	{
		ensureLoaded();
		return pack(picture(clanName, style, race, gen, lord), LW, _pledge);
	}

	/** Core 18.11c call: the first crest. */
	static byte[] make(String clanName, AiClan.Style style, String race)
	{
		return make(clanName, style, race, 0, false);
	}

	/** The crest of an alliance in the client's format. */
	static byte[] makeAlly(String allyName, AiClan.Style style, String race)
	{
		ensureLoaded();
		return pack(allyPicture(allyName, style, race), ALLY_LW, _ally);
	}

	/** The picture into the texture: every texture row takes its picture row (learned from the client), then DXT1 under the header. */
	static byte[] pack(int[] picture, int lw, Format f)
	{
		final int[] px = new int[f.w * f.h];
		for (int p = 0; p < f.h; p++)
		{
			int r = f.rows[p];
			if (r < 0)
			{
				r = nearestRow(f.rows, p);
			}
			for (int x = 0; x < f.w; x++)
			{
				px[(p * f.w) + x] = picture[(r * lw) + Math.min(lw - 1, x)];
			}
		}
		final ByteBuffer b = ByteBuffer.allocate(128 + ((f.w / 4) * (f.h / 4) * 8)).order(ByteOrder.LITTLE_ENDIAN);
		b.put(f.header, 0, 128);
		for (int by = 0; by < (f.h / 4); by++)
		{
			for (int bx = 0; bx < (f.w / 4); bx++)
			{
				block(b, px, f.w, bx * 4, by * 4);
			}
		}
		return b.array();
	}

	private static int nearestRow(int[] rows, int p)
	{
		for (int d = 1; d < rows.length; d++)
		{
			if (((p - d) >= 0) && (rows[p - d] >= 0))
			{
				return rows[p - d];
			}
			if (((p + d) < rows.length) && (rows[p + d] >= 0))
			{
				return rows[p + d];
			}
		}
		return 0;
	}

	/** The usual DDS header of a DXT1 texture (until the client's own is learned). */
	static byte[] standardHeader(int w, int h)
	{
		final ByteBuffer b = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
		b.put("DDS ".getBytes(StandardCharsets.US_ASCII));
		b.putInt(124); // header size
		b.putInt(0x1 | 0x2 | 0x4 | 0x1000 | 0x80000); // caps, height, width, pixel format, linear size
		b.putInt(h);
		b.putInt(w);
		b.putInt((w / 4) * (h / 4) * 8); // linear size
		b.putInt(0); // depth
		b.putInt(0); // mipmaps
		for (int i = 0; i < 11; i++)
		{
			b.putInt(0);
		}
		b.putInt(32); // pixel format size
		b.putInt(0x4); // DDPF_FOURCC
		b.put("DXT1".getBytes(StandardCharsets.US_ASCII));
		for (int i = 0; i < 5; i++)
		{
			b.putInt(0);
		}
		b.putInt(0x1000); // DDSCAPS_TEXTURE
		for (int i = 0; i < 4; i++)
		{
			b.putInt(0);
		}
		return b.array();
	}

	// ---------------------------------------------------------------- DXT1

	private static void block(ByteBuffer b, int[] px, int w, int x0, int y0)
	{
		// The two most different colors of the block are the ends; 4-color mode (color0 > color1).
		int c0 = px[(y0 * w) + x0];
		int c1 = c0;
		int far = -1;
		for (int i = 0; i < 16; i++)
		{
			final int a = px[((y0 + (i / 4)) * w) + x0 + (i % 4)];
			for (int j = i + 1; j < 16; j++)
			{
				final int c = px[((y0 + (j / 4)) * w) + x0 + (j % 4)];
				final int d = dist(a, c);
				if (d > far)
				{
					far = d;
					c0 = a;
					c1 = c;
				}
			}
		}
		int e0 = rgb565(c0);
		int e1 = rgb565(c1);
		if (e0 < e1)
		{
			final int t = e0;
			e0 = e1;
			e1 = t;
		}
		else if (e0 == e1)
		{
			if (e0 == 0)
			{
				e0 = 1;
			}
			else
			{
				e1 = e0 - 1;
			}
		}
		final int[] four =
		{
			rgb888(e0),
			rgb888(e1),
			mix(rgb888(e0), rgb888(e1), 2, 1),
			mix(rgb888(e0), rgb888(e1), 1, 2)
		};
		b.putShort((short) e0);
		b.putShort((short) e1);
		for (int y = 0; y < 4; y++)
		{
			int row = 0;
			for (int x = 0; x < 4; x++)
			{
				final int c = px[((y0 + y) * w) + x0 + x];
				int best = 0;
				int bestD = Integer.MAX_VALUE;
				for (int i = 0; i < 4; i++)
				{
					final int d = dist(c, four[i]);
					if (d < bestD)
					{
						bestD = d;
						best = i;
					}
				}
				row |= best << (x * 2);
			}
			b.put((byte) row);
		}
	}

	/** DXT1 pixels of a texture (for reading the client's crest). */
	static int[] decode(byte[] data, int w, int h)
	{
		final ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		b.position(128);
		final int[] px = new int[w * h];
		for (int by = 0; by < (h / 4); by++)
		{
			for (int bx = 0; bx < (w / 4); bx++)
			{
				if (b.remaining() < 8)
				{
					return px;
				}
				final int e0 = b.getShort() & 0xFFFF;
				final int e1 = b.getShort() & 0xFFFF;
				final int[] four = e0 > e1 ? new int[]
				{
					rgb888(e0),
					rgb888(e1),
					mix(rgb888(e0), rgb888(e1), 2, 1),
					mix(rgb888(e0), rgb888(e1), 1, 2)
				} : new int[]
				{
					rgb888(e0),
					rgb888(e1),
					mix(rgb888(e0), rgb888(e1), 1, 1),
					0
				};
				for (int y = 0; y < 4; y++)
				{
					final int row = b.get() & 0xFF;
					for (int x = 0; x < 4; x++)
					{
						px[(((by * 4) + y) * w) + (bx * 4) + x] = four[(row >> (x * 2)) & 3];
					}
				}
			}
		}
		return px;
	}

	private static int rgb565(int c)
	{
		return ((((c >> 16) & 0xFF) >> 3) << 11) | ((((c >> 8) & 0xFF) >> 2) << 5) | ((c & 0xFF) >> 3);
	}

	private static int rgb888(int e)
	{
		final int r = ((e >> 11) & 0x1F) << 3;
		final int g = ((e >> 5) & 0x3F) << 2;
		final int bl = (e & 0x1F) << 3;
		return (r << 16) | (g << 8) | bl;
	}

	private static int mix(int a, int c, int wa, int wc)
	{
		final int r = ((((a >> 16) & 0xFF) * wa) + (((c >> 16) & 0xFF) * wc)) / (wa + wc);
		final int g = ((((a >> 8) & 0xFF) * wa) + (((c >> 8) & 0xFF) * wc)) / (wa + wc);
		final int bl = (((a & 0xFF) * wa) + ((c & 0xFF) * wc)) / (wa + wc);
		return (r << 16) | (g << 8) | bl;
	}

	private static int dist(int a, int c)
	{
		final int dr = ((a >> 16) & 0xFF) - ((c >> 16) & 0xFF);
		final int dg = ((a >> 8) & 0xFF) - ((c >> 8) & 0xFF);
		final int db = (a & 0xFF) - (c & 0xFF);
		return (dr * dr) + (dg * dg) + (db * db);
	}

	// ---------------------------------------------------------------- learning the client's format

	/**
	 * A crest uploaded by the client (a GM's clan or alliance): its header becomes the bots' header; the test BMP (rows of yellow from
	 * dark to light) also tells which texture rows carry which picture rows.
	 * @return what was learned, for the log and the GM
	 */
	static synchronized String learn(byte[] data, boolean ally)
	{
		ensureLoaded();
		if ((data == null) || (data.length < 136) || (data[0] != 'D') || (data[1] != 'D') || (data[2] != 'S') || (data[3] != ' '))
		{
			return "не DDS (" + (data == null ? 0 : data.length) + " байт, начало " + hex(data, 16) + ") - формат не изменён";
		}
		final ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		final int h = b.getInt(12);
		final int w = b.getInt(16);
		final String four = new String(data, 84, 4, StandardCharsets.US_ASCII);
		if (!"DXT1".equals(four) || ((w % 4) != 0) || ((h % 4) != 0) || (w <= 0) || (h <= 0) || (data.length < (128 + ((w / 4) * (h / 4) * 8))))
		{
			return "DDS " + w + "x" + h + " " + four + " - не DXT1 нужного размера, формат не изменён";
		}
		final int lw = ally ? ALLY_LW : LW;
		if (w != lw)
		{
			return "ширина " + w + " вместо " + lw + " - формат не изменён";
		}
		final Format f = new Format(w, h);
		f.header = java.util.Arrays.copyOf(data, 128);
		final int[] px = decode(data, w, h);
		// Every texture row's yellow level; then the placement of the 12 picture rows (an offset, upright or upside down) that fits the
		// test BMP best - robust to the blocks DXT1 shares between the picture and the padding.
		final double[] level = new double[h];
		final boolean[] yellow = new boolean[h];
		for (int p = 0; p < h; p++)
		{
			long r = 0;
			long g = 0;
			long bl = 0;
			for (int x = 0; x < w; x++)
			{
				final int c = px[(p * w) + x];
				r += (c >> 16) & 0xFF;
				g += (c >> 8) & 0xFF;
				bl += c & 0xFF;
			}
			level[p] = (r + g) / (2.0 * w);
			yellow[p] = ((bl / w) < 40) && (Math.abs((r - g) / w) < 40);
		}
		int[] rows = null;
		double bestErr = Double.MAX_VALUE;
		for (int o = 0; o <= (h - LH); o++)
		{
			for (int dir = 0; dir < 2; dir++)
			{
				final int[] map = new int[h];
				double err = 0;
				for (int p = 0; p < h; p++)
				{
					final int i = p - o;
					if ((i < 0) || (i >= LH))
					{
						map[p] = -1;
						continue;
					}
					map[p] = dir == 0 ? i : (LH - 1) - i;
					err += yellow[p] ? Math.abs(level[p] - (TEST_BASE + (TEST_STEP * map[p]))) : 120;
				}
				if (err < bestErr)
				{
					bestErr = err;
					rows = map;
				}
			}
		}
		final boolean test = (rows != null) && ((bestErr / LH) < 12);
		if (test)
		{
			f.rows = rows;
			f.learned = true;
		}
		else
		{
			f.rows = (ally ? _ally : _pledge).rows; // An ordinary crest: only its header.
			f.learned = (ally ? _ally : _pledge).learned;
		}
		if (ally)
		{
			_ally = f;
		}
		else
		{
			_pledge = f;
		}
		save();
		final StringBuilder sb = new StringBuilder();
		for (int r : f.rows)
		{
			sb.append(r).append(' ');
		}
		final String text = (ally ? "герб альянса" : "герб клана") + ": DDS " + w + "x" + h + " DXT1, заголовок клиента взят" + (test ? ", строки картинки по тест-BMP: " + sb.toString().trim() : " (это не тест-BMP - строки прежние: " + sb.toString().trim() + ")");
		LOGGER.info("AiCrest: learned " + text + "; header " + hex(f.header, 128));
		return text;
	}

	/** A number that changes when the format changes (the bots redraw their crests). */
	static long stamp(boolean ally)
	{
		ensureLoaded();
		final Format f = ally ? _ally : _pledge;
		return ((java.util.Arrays.hashCode(f.header) * 31L) + java.util.Arrays.hashCode(f.rows)) & 0x7FFFFFFFL;
	}

	static boolean learned(boolean ally)
	{
		ensureLoaded();
		return (ally ? _ally : _pledge).learned;
	}

	private static String hex(byte[] d, int n)
	{
		if (d == null)
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < Math.min(n, d.length); i++)
		{
			sb.append(String.format("%02X", d[i] & 0xFF));
		}
		return sb.toString();
	}

	private static synchronized void ensureLoaded()
	{
		if (_loaded)
		{
			return;
		}
		_loaded = true;
		if (!FORMAT_FILE.exists())
		{
			return;
		}
		try
		{
			final String json = Files.readString(FORMAT_FILE.toPath(), StandardCharsets.UTF_8);
			final Format p = parse(json, "pledge", 16);
			if (p != null)
			{
				_pledge = p;
			}
			final Format a = parse(json, "ally", 8);
			if (a != null)
			{
				_ally = a;
			}
			LOGGER.info("AiCrest: client crest format loaded (clan " + (_pledge.learned ? "learned" : "header only") + ", ally " + (_ally.learned ? "learned" : "header only") + ").");
		}
		catch (Exception e)
		{
			LOGGER.warning("AiCrest: " + FORMAT_FILE + " unreadable: " + e.getMessage());
		}
	}

	/** {"pledge":{"w":16,"h":16,"learned":true,"rows":[..],"header":"base64"},"ally":{...}} - a tiny reader for our own file. */
	private static Format parse(String json, String key, int w)
	{
		final int at = json.indexOf("\"" + key + "\"");
		if (at < 0)
		{
			return null;
		}
		final int end = json.indexOf('}', at);
		final String part = json.substring(at, end < 0 ? json.length() : end);
		final int h = num(part, "h", 16);
		final Format f = new Format(num(part, "w", w), h);
		f.learned = part.contains("\"learned\":true");
		final int rs = part.indexOf("\"rows\":[");
		if (rs >= 0)
		{
			final String[] vals = part.substring(rs + 8, part.indexOf(']', rs)).split(",");
			if (vals.length == h)
			{
				for (int i = 0; i < h; i++)
				{
					f.rows[i] = Integer.parseInt(vals[i].trim());
				}
			}
		}
		final int hs = part.indexOf("\"header\":\"");
		if (hs >= 0)
		{
			final byte[] hdr = Base64.getDecoder().decode(part.substring(hs + 10, part.indexOf('"', hs + 10)));
			if (hdr.length == 128)
			{
				f.header = hdr;
			}
		}
		return f;
	}

	private static int num(String part, String key, int def)
	{
		final int i = part.indexOf("\"" + key + "\":");
		if (i < 0)
		{
			return def;
		}
		int j = i + key.length() + 3;
		final StringBuilder sb = new StringBuilder();
		while ((j < part.length()) && Character.isDigit(part.charAt(j)))
		{
			sb.append(part.charAt(j++));
		}
		return sb.length() == 0 ? def : Integer.parseInt(sb.toString());
	}

	private static void save()
	{
		final List<String> parts = new ArrayList<>();
		for (Object[] o : new Object[][]
		{
			{
				"pledge",
				_pledge
			},
			{
				"ally",
				_ally
			}
		})
		{
			final Format f = (Format) o[1];
			final StringBuilder rows = new StringBuilder();
			for (int i = 0; i < f.rows.length; i++)
			{
				rows.append(i == 0 ? "" : ",").append(f.rows[i]);
			}
			parts.add("\"" + o[0] + "\":{\"w\":" + f.w + ",\"h\":" + f.h + ",\"learned\":" + f.learned + ",\"rows\":[" + rows + "],\"header\":\"" + Base64.getEncoder().encodeToString(f.header) + "\"}");
		}
		try
		{
			FORMAT_FILE.getParentFile().mkdirs();
			Files.writeString(FORMAT_FILE.toPath(), "{" + String.join(",", parts) + "}\n", StandardCharsets.UTF_8);
		}
		catch (Exception e)
		{
			LOGGER.warning("AiCrest: cannot write " + FORMAT_FILE + ": " + e.getMessage());
		}
	}
}
