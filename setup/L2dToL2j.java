import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Converts aCis L2D geodata (X_Y.l2d) to L2J geodata (X_Y.l2j) for L2J Mobius CT_0 Interlude.
 * <p>
 * L2D block types (verified on real files: every file is consumed byte-exactly, 65536 blocks):
 * 0xD0 flat: short height | 0xD1 complex: 64 x (byte nswe8, short height) | 0xD2 multilayer: 64 x (byte layers, layers x (byte nswe8, short height)).
 * <p>
 * L2J block types: 0 flat: short height | 1 complex: 64 x short cell | 2 multilayer: 64 x (byte layers, layers x short cell).
 * L2J cell = ((height << 1) & 0xFFF0) | nswe4, nswe4 = E(1) W(2) S(4) N(8) - the low 4 bits of L2D nswe8 (diagonal bits are dropped,
 * L2J has no diagonals). Heights in L2D are multiples of 8, so the conversion is lossless (checked per cell).
 * Block and cell order are identical in both formats (x-major), so blocks are copied in sequence.
 * <p>
 * Usage: java L2dToL2j.java &lt;sourceDir&gt; &lt;targetDir&gt;
 */
public class L2dToL2j
{
	private static final int REGION_BLOCKS = 256 * 256;
	private static final int BLOCK_CELLS = 64;
	private static final Pattern NAME = Pattern.compile("^(\\d{2})_(\\d{2})\\.l2d$");

	private static long _flat;
	private static long _complex;
	private static long _multilayer;
	private static long _lossyHeights;

	public static void main(String[] args) throws IOException
	{
		if (args.length != 2)
		{
			System.out.println("Usage: java L2dToL2j.java <sourceDir> <targetDir>");
			System.exit(2);
		}
		final Path source = Path.of(args[0]);
		final Path target = Path.of(args[1]);
		Files.createDirectories(target);

		final List<Path> files;
		try (Stream<Path> walk = Files.walk(source))
		{
			files = walk.filter(p -> NAME.matcher(p.getFileName().toString()).matches()).sorted().toList();
		}
		System.out.println("L2D files found: " + files.size());

		int ok = 0;
		int failed = 0;
		for (Path file : files)
		{
			final Matcher m = NAME.matcher(file.getFileName().toString());
			m.matches();
			final Path out = target.resolve(m.group(1) + "_" + m.group(2) + ".l2j");
			try
			{
				final byte[] converted = convert(Files.readAllBytes(file));
				verifyL2j(converted);
				Files.write(out, converted);
				ok++;
			}
			catch (Exception e)
			{
				failed++;
				System.out.println("FAILED " + file.getFileName() + ": " + e.getMessage());
			}
		}
		System.out.println("Converted OK: " + ok + ", failed: " + failed);
		System.out.println("Blocks: flat=" + _flat + ", complex=" + _complex + ", multilayer=" + _multilayer);
		System.out.println("Heights not representable exactly in L2J (rounded): " + _lossyHeights);
		System.out.println("Output: " + target.toAbsolutePath());
		System.exit(failed == 0 ? 0 : 1);
	}

	private static byte[] convert(byte[] data)
	{
		final ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		final ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
		for (int block = 0; block < REGION_BLOCKS; block++)
		{
			final int type = in.get() & 0xFF;
			switch (type)
			{
				case 0xD0:
				{
					out.write(0);
					writeShort(out, in.getShort());
					_flat++;
					break;
				}
				case 0xD1:
				{
					out.write(1);
					for (int cell = 0; cell < BLOCK_CELLS; cell++)
					{
						final byte nswe = in.get();
						writeShort(out, encodeCell(in.getShort(), nswe));
					}
					_complex++;
					break;
				}
				case 0xD2:
				{
					out.write(2);
					for (int cell = 0; cell < BLOCK_CELLS; cell++)
					{
						final int layers = in.get() & 0xFF;
						if ((layers < 1) || (layers > 125))
						{
							throw new IllegalStateException("bad layer count " + layers + " in block " + block);
						}
						out.write(layers);
						for (int layer = 0; layer < layers; layer++)
						{
							final byte nswe = in.get();
							writeShort(out, encodeCell(in.getShort(), nswe));
						}
					}
					_multilayer++;
					break;
				}
				default:
				{
					throw new IllegalStateException(String.format("unknown block type 0x%02X in block %d at offset %d", type, block, in.position() - 1));
				}
			}
		}
		if (in.hasRemaining())
		{
			throw new IllegalStateException(in.remaining() + " trailing bytes after 65536 blocks");
		}
		return out.toByteArray();
	}

	private static short encodeCell(short height, byte nswe)
	{
		final short cell = (short) (((height << 1) & 0xFFF0) | (nswe & 0x0F));
		if ((short) ((short) (cell & 0xFFF0) >> 1) != height)
		{
			_lossyHeights++;
		}
		return cell;
	}

	/** Re-reads the produced L2J region: it must contain exactly 65536 valid blocks and nothing more. */
	private static void verifyL2j(byte[] data)
	{
		final ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		for (int block = 0; block < REGION_BLOCKS; block++)
		{
			switch (bb.get())
			{
				case 0 -> bb.getShort();
				case 1 -> bb.position(bb.position() + (BLOCK_CELLS * 2));
				case 2 ->
				{
					for (int cell = 0; cell < BLOCK_CELLS; cell++)
					{
						final int layers = bb.get() & 0xFF;
						bb.position(bb.position() + (layers * 2));
					}
				}
				default -> throw new IllegalStateException("verify: bad L2J block type in block " + block);
			}
		}
		if (bb.hasRemaining())
		{
			throw new IllegalStateException("verify: trailing bytes in L2J output");
		}
	}

	private static void writeShort(ByteArrayOutputStream out, short value)
	{
		out.write(value & 0xFF);
		out.write((value >> 8) & 0xFF);
	}
}
