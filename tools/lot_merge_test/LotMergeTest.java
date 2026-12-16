package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ADR-0058 (owner quiz 13.12: "only merge the lots" - one lot an item, a new batch goes into the same lot): the pure core of the merge
 * {@link AiBazaar#planMerge} on the cases of the run 12.12 (Stem in five lots of 2-7 pieces, a lot with an offer, a mixed lot, two items
 * crosswise, a lot that empties and one that does not), and the wiring by the text of src\aibots (list merges first, tops up, the seeds
 * block; line endings do not matter). No game, no database, no KB. The last line: "LOT MERGE TEST ALL OK (N)" or "LOT MERGE TEST FAILED (...)".
 */
public final class LotMergeTest
{
	// Arbitrary ids standing for Stem / Thread / Coal / a piece of gear - the pure plan never looks items up (not the datapack's ids).
	private static final int STEM = 900001;
	private static final int THREAD = 900002;
	private static final int COAL = 900003;
	private static final int GEAR = 900004;

	private static int _ok;
	private static int _bad;

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAILED: " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			stemInFiveLots();
			offerLot();
			mixedLot();
			crosswise();
			partial();
			sameLot();
			overflow();
			ties();
			nothing();
			wiring();
			System.out.println(_bad == 0 ? "LOT MERGE TEST ALL OK (" + _ok + ")" : "LOT MERGE TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("LOT MERGE TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	private static AiBazaar.MergeRow row(int lot, long created, int line, int item, long count, boolean free)
	{
		return new AiBazaar.MergeRow(lot, created, line, item, count, free);
	}

	/** Applies a plan to the rows: lot -> line -> {item, count}; moved lines leave. */
	private static Map<Integer, Map<Integer, long[]>> apply(List<AiBazaar.MergeRow> rows, AiBazaar.MergePlan plan)
	{
		final Map<Integer, Map<Integer, long[]>> lots = new HashMap<>();
		for (AiBazaar.MergeRow r : rows)
		{
			lots.computeIfAbsent(r.lotId(), k -> new HashMap<>()).put(r.line(), new long[]
			{
				r.itemId(),
				r.count()
			});
		}
		for (AiBazaar.MergeMove m : plan.moves())
		{
			final long[] to = lots.get(m.toLot()).get(m.toLine());
			to[1] += m.count();
		}
		for (AiBazaar.MergeMove m : plan.moves())
		{
			lots.get(m.fromLot()).remove(m.fromLine());
		}
		lots.values().removeIf(Map::isEmpty);
		return lots;
	}

	private static long total(Map<Integer, Map<Integer, long[]>> lots, int item)
	{
		long n = 0;
		for (Map<Integer, long[]> lot : lots.values())
		{
			for (long[] l : lot.values())
			{
				if (l[0] == item)
				{
					n += l[1];
				}
			}
		}
		return n;
	}

	private static int lotsWith(Map<Integer, Map<Integer, long[]>> lots, int item)
	{
		int n = 0;
		for (Map<Integer, long[]> lot : lots.values())
		{
			for (long[] l : lot.values())
			{
				if (l[0] == item)
				{
					n++;
					break;
				}
			}
		}
		return n;
	}

	private static void stemInFiveLots()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		final int[] counts =
		{
			4,
			2,
			7,
			5,
			3
		};
		for (int i = 0; i < counts.length; i++)
		{
			rows.add(row(10 + i, 1000L + (i * 600_000L), 0, STEM, counts[i], true));
		}
		Collections.reverse(rows); // The order of the input does not matter.
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check(plan.moves().size() == 4, "Stem in 5 lots: 4 moves (" + plan.moves().size() + ")");
		check(plan.emptied().size() == 4, "Stem in 5 lots: 4 lots emptied");
		check(!plan.emptied().contains(10), "Stem in 5 lots: the earliest lot stays");
		boolean intoEarliest = true;
		for (AiBazaar.MergeMove m : plan.moves())
		{
			intoEarliest &= (m.toLot() == 10) && (m.toLine() == 0) && (m.itemId() == STEM);
		}
		check(intoEarliest, "Stem in 5 lots: everything goes into the earliest lot's line");
		final Map<Integer, Map<Integer, long[]>> after = apply(rows, plan);
		check(after.size() == 1, "Stem in 5 lots: one lot left");
		check(total(after, STEM) == 21, "Stem in 5 lots: the sum 21 (" + total(after, STEM) + ")");
		check(after.containsKey(10) && (after.get(10).get(0)[1] == 21), "Stem in 5 lots: lot 10 holds 21");
	}

	private static void offerLot()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(20, 1000, 0, STEM, 5, false)); // The earliest lot has an open offer.
		rows.add(row(21, 2000, 0, STEM, 3, true));
		rows.add(row(22, 3000, 0, STEM, 4, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		boolean untouched = true;
		for (AiBazaar.MergeMove m : plan.moves())
		{
			untouched &= (m.fromLot() != 20) && (m.toLot() != 20);
		}
		check(untouched, "a lot with an offer is neither source nor target");
		check((plan.moves().size() == 1) && (plan.moves().get(0).fromLot() == 22) && (plan.moves().get(0).toLot() == 21), "with an offer lot: the earliest free lot is the target");
		check(!plan.emptied().contains(20), "a lot with an offer is never emptied");
		final Map<Integer, Map<Integer, long[]>> after = apply(rows, plan);
		check(after.get(20).get(0)[1] == 5, "the offer lot keeps its count");
		check(total(after, STEM) == 12, "with an offer lot: no piece lost");
	}

	private static void mixedLot()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(30, 1000, 0, STEM, 6, true));
		rows.add(row(31, 2000, 0, GEAR, 1, false)); // An exact item: the whole lot is not free.
		rows.add(row(31, 2000, 1, STEM, 2, false));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check(plan.moves().isEmpty(), "a mixed lot with an exact item is not touched");
		check(plan.emptied().isEmpty(), "a mixed lot is not emptied");
	}

	private static void crosswise()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(40, 1000, 0, STEM, 5, true));
		rows.add(row(40, 1000, 1, THREAD, 3, true));
		rows.add(row(41, 2000, 0, THREAD, 4, true));
		rows.add(row(41, 2000, 1, STEM, 2, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check(plan.moves().size() == 2, "crosswise: 2 moves");
		check(plan.emptied().equals(java.util.Set.of(41)), "crosswise: the later lot is emptied");
		final Map<Integer, Map<Integer, long[]>> after = apply(rows, plan);
		check((after.size() == 1) && (after.get(40).get(0)[1] == 7) && (after.get(40).get(1)[1] == 7), "crosswise: Stem 7 and Thread 7 in the earlier lot");
	}

	private static void partial()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(50, 1000, 0, STEM, 3, true));
		rows.add(row(51, 2000, 0, STEM, 4, true));
		rows.add(row(51, 2000, 1, COAL, 6, true));
		rows.add(row(52, 3000, 0, COAL, 2, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check(plan.emptied().equals(java.util.Set.of(52)), "partial: only the lot of nothing but moved lines empties (" + plan.emptied() + ")");
		final Map<Integer, Map<Integer, long[]>> after = apply(rows, plan);
		check(after.containsKey(51) && (after.get(51).size() == 1), "partial: the lot with Coal stays with one line");
		check((lotsWith(after, STEM) == 1) && (total(after, STEM) == 7), "partial: Stem 7 in one lot");
		check((lotsWith(after, COAL) == 1) && (total(after, COAL) == 8), "partial: Coal 8 in one lot (its earliest lot)");
		check(after.get(51).get(1)[1] == 8, "partial: Coal goes to the earliest lot that holds Coal");
	}

	private static void sameLot()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(60, 1000, 0, STEM, 2, true));
		rows.add(row(60, 1000, 1, STEM, 3, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check((plan.moves().size() == 1) && (plan.moves().get(0).fromLine() == 1) && (plan.moves().get(0).toLine() == 0), "two lines of one item in one lot: the second goes into the first");
		check(plan.emptied().isEmpty(), "two lines in one lot: the lot stays");
	}

	private static void overflow()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(70, 1000, 0, STEM, Integer.MAX_VALUE - 1L, true));
		rows.add(row(71, 2000, 0, STEM, 5, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check(plan.moves().isEmpty() && plan.emptied().isEmpty(), "a move past Integer.MAX_VALUE is not made");
	}

	private static void ties()
	{
		final List<AiBazaar.MergeRow> rows = new ArrayList<>();
		rows.add(row(81, 1000, 0, STEM, 2, true));
		rows.add(row(80, 1000, 0, STEM, 2, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check((plan.moves().size() == 1) && (plan.moves().get(0).toLot() == 80), "the same time: the lower lot id is the target");
	}

	private static void nothing()
	{
		check(AiBazaar.planMerge(List.of()).moves().isEmpty(), "no rows - no moves");
		final List<AiBazaar.MergeRow> rows = List.of(row(90, 1000, 0, STEM, 5, true), row(91, 2000, 0, THREAD, 5, true));
		final AiBazaar.MergePlan plan = AiBazaar.planMerge(rows);
		check(plan.moves().isEmpty() && plan.emptied().isEmpty(), "different items in different lots - nothing to merge");
	}

	// ---------------------------------------------------------------- wiring by the text

	private static void wiring() throws IOException
	{
		final Path root = projectRoot();
		check(root != null, "the project root (src\\aibots\\AiBazaar.java) is found");
		if (root == null)
		{
			return;
		}
		final String bot = read(root.resolve("src").resolve("aibots").resolve("AiBazaarBot.java"));
		final String bazaar = read(root.resolve("src").resolve("aibots").resolve("AiBazaar.java"));
		final String list = method(bot, "private void list(Player p, AiBrain.Wish wish)");
		check(!list.isEmpty(), "AiBazaarBot.list is found");
		final int merge = list.indexOf("AiBazaar.mergeStacks(p)");
		final int lots = list.indexOf("AiBazaar.lotsOf(");
		check((merge >= 0) && (lots > merge), "list merges the old lots before it reads its lots");
		check(list.contains("LIST merged "), "list logs the merge");
		check(count(list, "placeStack(") >= 4, "list places the surplus, the scrolls, the market goods and the seeds through placeStack (" + count(list, "placeStack(") + ")");
		check(count(list, "new AiBazaar.Line(") == 1, "list makes no stack line itself - only the gear line");
		final int seeds = list.indexOf("AiManor.marketSeeds(p)");
		final int post = list.indexOf("if (!stacks.isEmpty()");
		check((seeds >= 0) && (post > seeds), "the seeds block comes before the new stack lot is posted");
		final String seedBlock = (seeds >= 0) && (post > seeds) ? list.substring(seeds, post) : "";
		check(seedBlock.contains("AiManor.seedAsk(id)") && !seedBlock.contains("value(id)"), "the seeds are priced by AiManor.seedAsk, not by value()");
		check(!list.contains("break;"), "no break at 8 lines - the items in a lot still get their top-up");
		final String place = method(bot, "private void placeStack(");
		check(place.contains("AiBazaar.topUp(") && place.contains("LIST top-up "), "placeStack tops up the lot that holds the item");
		check(place.contains("placed.add(id)"), "placeStack places an item once a tick");
		check(place.indexOf("home.get(id)") < place.indexOf("stacks.size() >= AiBazaar.MAX_LINES"), "an item in a lot is topped up even when the new lot is full");
		final String topUp = method(bazaar, "static Result topUp(Player owner, int lotId, int itemId, int add)");
		check(topUp.contains("synchronized (LOCK)") && topUp.contains("listedBy(") && topUp.contains("countFree(") && topUp.contains("save();"), "topUp: under the lock, free = countFree - listed, saved");
		check(topUp.contains("Kind.SELL") && topUp.contains("perUnit") && topUp.contains("l.objectId == 0"), "topUp: a per-unit SELL lot, a stack line");
		final String mergeStacks = method(bazaar, "static int mergeStacks(Player owner)");
		check(mergeStacks.contains("synchronized (LOCK)") && mergeStacks.contains("planMerge(") && mergeStacks.contains("offersFor(") && mergeStacks.contains("save();"), "mergeStacks: under the lock, the pure plan, lots with offers kept, saved");
		check(mergeStacks.contains("x.objectId == 0") && mergeStacks.contains("!l.barter()") && mergeStacks.contains("l.reservedFor == null"), "mergeStacks: stack lines only, no barter, not private");
		// ADR-0058: the buyer's delivery word - the patterns are taken from the source and run here: Cyrillic and Latin both
		// (without flag U "\b" after a Russian word is never found on JDK 19+).
		final java.util.regex.Matcher lotRx = java.util.regex.Pattern.compile("final boolean lot = low\\.matches\\(\"(.+?)\"\\);").matcher(bot);
		final java.util.regex.Matcher tradeRx = java.util.regex.Pattern.compile("final boolean trade = low\\.matches\\(\"(.+?)\"\\);").matcher(bot);
		final boolean found = lotRx.find() && tradeRx.find();
		check(found, "the delivery patterns of AiBazaarBot are found");
		if (found)
		{
			final String lot = lotRx.group(1).replace("\\\\", "\\");
			final String trade = tradeRx.group(1).replace("\\\\", "\\");
			for (String s : new String[]
			{
				"1",
				"лот",
				"лот пожалуйста",
				"рынок",
				"личный лот",
				"lot",
				"rynok, davai"
			})
			{
				check(s.matches(lot), "'" + s + "' asks for the lot");
				check(!s.matches(trade), "'" + s + "' is no trade word");
			}
			for (String s : new String[]
			{
				"2",
				"трейд",
				"трейд давай",
				"встреча",
				"trade",
				"treyd"
			})
			{
				check(s.matches(trade), "'" + s + "' asks for the trade");
				check(!s.matches(lot), "'" + s + "' is no lot word");
			}
			for (String s : new String[]
			{
				"лотерея",
				"трейдер",
				"3",
				"давай лот"
			})
			{
				check(!s.matches(lot) && !s.matches(trade), "'" + s + "' is neither");
			}
		}
	}

	private static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
		{
			n++;
		}
		return n;
	}

	private static Path projectRoot()
	{
		final List<Path> starts = new ArrayList<>();
		try
		{
			starts.add(Paths.get(LotMergeTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
		}
		catch (Exception e)
		{
			System.out.println("note: the harness classes have no file location (" + e + "), the working folder is tried");
		}
		starts.add(Paths.get(System.getProperty("user.dir")));
		for (Path start : starts)
		{
			for (Path p = start.toAbsolutePath(); p != null; p = p.getParent())
			{
				if (Files.isRegularFile(p.resolve("src").resolve("aibots").resolve("AiBazaar.java")))
				{
					return p;
				}
			}
		}
		return null;
	}

	/** A source as text with "\n" line ends whatever the file has. */
	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** The text of a method: from its signature to the first closing brace at one tab; "" when the signature is not found. */
	private static String method(String text, String signature)
	{
		final int start = text.indexOf(signature);
		if (start < 0)
		{
			return "";
		}
		final int end = text.indexOf("\n\t}\n", start);
		return end < 0 ? text.substring(start) : text.substring(start, end);
	}
}
