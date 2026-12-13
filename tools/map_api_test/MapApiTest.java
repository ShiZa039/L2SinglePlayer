package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * ADR-0059 (section 8): harness of AiMapApi - the paths of the new parts of the map editor - and of its wiring in AiMap.
 * <ul>
 * <li>a path that is not the family's - null (AiMap goes on as before);</li>
 * <li>every writing path without POST - "POST only", and nothing is done (the empty working folder stays empty);</li>
 * <li>the reports: the three names read their files from the harness folder as they are, no file - missing, a foreign name, "..", slashes,
 * "coverage.json" - refused, not read; a file over 32 MB - refused;</li>
 * <li>the bulk delete of learned routes: no list, an empty list, not a list, not strings, more than the limit - refused before AiLearned;</li>
 * <li>the quest lab command: a sub outside the white list, a bad rest - refused before AiQuestLab;</li>
 * <li>by the text: AiMapApi imports nothing of the core and checks POST before the dispatch; in AiMap the AiMapApi line stands in the default of
 * the dispatch before AiConsole, addEdit knows wall and move, learned() gives key / junk / why.</li>
 * </ul>
 * Paths that need the live world or other files of the server (AiQuestLog, AiQuestLab, AiHotspots, AiLearned with data) are not called.
 * Run from an empty folder: args = src\aibots folder, the reports folder of the harness.
 */
public class MapApiTest
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final Path src = Path.of(args.length > 0 ? args[0] : "src/aibots");
		final Path reports = Path.of(args.length > 1 ? args[1] : "reports");
		Files.createDirectories(reports);
		AiMapApi.reportsDir = reports;

		foreignPaths();
		postOnly();
		reports(reports);
		deleteMany();
		labCommand();
		wiring(src);

		if (bad == 0)
		{
			System.out.println("MAP API TEST ALL OK (" + ok + ")");
			System.exit(0);
		}
		System.out.println("MAP API TEST FAILED (" + bad + " of " + (ok + bad) + ")");
		System.exit(1);
	}

	// ---------------------------------------------------------------- helpers

	static Object parse(String json)
	{
		try
		{
			return AiData.parseJson(json);
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	static boolean refused(String answer, String error)
	{
		final Object o = answer == null ? null : parse(answer);
		return (o instanceof Map<?, ?> m) && Boolean.FALSE.equals(m.get("ok")) && (m.get("error") instanceof String e) && !e.isEmpty() && ((error == null) || error.equals(e));
	}

	static Map<String, Object> obj(Object... kv)
	{
		final Map<String, Object> m = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2)
		{
			m.put((String) kv[i], kv[i + 1]);
		}
		return m;
	}

	static String post(String path, Object body)
	{
		return AiMapApi.handle(path, true, Map.of(), body);
	}

	static String get(String path)
	{
		return AiMapApi.handle(path, false, Map.of(), null);
	}

	static List<String> filesIn(Path dir) throws IOException
	{
		try (Stream<Path> s = Files.walk(dir))
		{
			return s.filter(p -> !p.equals(dir)).map(Path::toString).toList();
		}
	}

	// ---------------------------------------------------------------- foreign paths

	static void foreignPaths()
	{
		for (String p : List.of("/api/meta", "/api/learned", "/api/learned/delete", "/api/edits/add", "/api/ai/state", "/api/questsx", "/api/quest", "/api/reports", "/api/hotspots/", "/api/learned/junk/", "/tiles/1/2/3.png", "/"))
		{
			check(get(p) == null, "not ours (GET): " + p);
			check(post(p, obj()) == null, "not ours (POST): " + p);
		}
		check(AiMapApi.handle(null, false, Map.of(), null) == null, "null path - null");
	}

	// ---------------------------------------------------------------- POST only

	static void postOnly() throws IOException
	{
		final Path here = Path.of("").toAbsolutePath();
		final List<String> before = filesIn(here);
		final Map<String, Object> bodies = new HashMap<>();
		bodies.put(AiMapApi.QUESTLAB_COMMAND, obj("sub", "status", "rest", ""));
		bodies.put(AiMapApi.HOTSPOTS_DISMISS, obj("id", "1:2:3"));
		bodies.put(AiMapApi.LEARNED_DELETE_MANY, obj("keys", List.of("1:2:3")));
		check(bodies.keySet().equals(AiMapApi.WRITES), "every writing path is tested");
		for (String p : AiMapApi.WRITES)
		{
			check(refused(AiMapApi.handle(p, false, Map.of(), bodies.get(p)), AiMapApi.ERR_POST_ONLY), "GET refused with \"POST only\": " + p);
			check(refused(AiMapApi.handle(p, false, Map.of(), null), AiMapApi.ERR_POST_ONLY), "GET without body refused: " + p);
		}
		check(filesIn(here).equals(before), "nothing written by the refused GETs (the working folder is unchanged)");
		for (String p : List.of(AiMapApi.QUESTS, AiMapApi.QUESTLAB, AiMapApi.HOTSPOTS, AiMapApi.LEARNED_JUNK))
		{
			check(!AiMapApi.WRITES.contains(p), "a reading path is not POST-only: " + p);
		}
		check(refused(post(AiMapApi.HOTSPOTS_DISMISS, List.of("1:2:3")), AiMapApi.ERR_NOT_OBJECT), "dismiss: a body that is not an object - refused");
		check(refused(post(AiMapApi.HOTSPOTS_DISMISS, null), AiMapApi.ERR_NOT_OBJECT), "dismiss: no body - refused");
	}

	// ---------------------------------------------------------------- reports

	static void reports(Path dir) throws IOException
	{
		final Map<String, String> texts = Map.of("coverage", "{\"format\":1,\"made\":\"c\",\"tiles\":[1,2]}", "edges", "{\"format\":1,\"made\":\"e\",\"broken\":[]}", "quest_audit", "{\"format\":1,\"made\":\"q\",\"quests\":{\"1\":\"ok\"}}");
		check(AiMapApi.REPORTS.keySet().equals(texts.keySet()), "the white list is coverage, edges, quest_audit");
		for (Map.Entry<String, String> e : texts.entrySet())
		{
			Files.writeString(dir.resolve(e.getKey() + ".json"), e.getValue(), StandardCharsets.UTF_8);
		}
		// Bait files a bad name could reach.
		Files.writeString(dir.resolve("coverage.json.json"), "BAIT1", StandardCharsets.UTF_8);
		Files.writeString(dir.resolve("other.json"), "BAIT2", StandardCharsets.UTF_8);
		Files.createDirectories(dir.resolve("sub"));
		Files.writeString(dir.resolve("sub").resolve("coverage.json"), "BAIT3", StandardCharsets.UTF_8);
		Files.writeString(dir.toAbsolutePath().getParent().resolve("coverage.json"), "BAIT4", StandardCharsets.UTF_8);

		for (Map.Entry<String, String> e : texts.entrySet())
		{
			check(e.getValue().equals(get(AiMapApi.REPORTS_PREFIX + e.getKey())), "report read as it is (GET): " + e.getKey());
			check(e.getValue().equals(post(AiMapApi.REPORTS_PREFIX + e.getKey(), null)), "report read as it is (POST): " + e.getKey());
		}
		for (String name : List.of("../coverage", "..", "coverage.json", "sub/coverage", "sub\\coverage", "..\\coverage", "/coverage", "coverage/", "COVERAGE", "other", "", " coverage", "coverage%00", "%2e%2e/coverage", "edges/../coverage"))
		{
			final String answer = get(AiMapApi.REPORTS_PREFIX + name);
			check(refused(answer, null) && !answer.contains("BAIT") && !answer.contains("\"format\""), "bad report name refused, nothing read: \"" + name + "\"");
		}

		Files.delete(dir.resolve("edges.json"));
		final Object missing = parse(get(AiMapApi.REPORTS_PREFIX + "edges"));
		check((missing instanceof Map<?, ?> m) && Boolean.TRUE.equals(m.get("missing")) && "edges".equals(m.get("name")) && (m.size() == 2), "no file - {\"missing\":true,\"name\":\"edges\"}");

		final Path big = dir.resolve("quest_audit.json");
		try (RandomAccessFile f = new RandomAccessFile(big.toFile(), "rw"))
		{
			f.setLength(AiMapApi.REPORT_MAX_BYTES + 1);
		}
		check(refused(get(AiMapApi.REPORTS_PREFIX + "quest_audit"), null), "a report over 32 MB - refused in words");
		try (RandomAccessFile f = new RandomAccessFile(big.toFile(), "rw"))
		{
			f.setLength(AiMapApi.REPORT_MAX_BYTES);
		}
		final String atLimit = get(AiMapApi.REPORTS_PREFIX + "quest_audit");
		check((atLimit != null) && (atLimit.length() == AiMapApi.REPORT_MAX_BYTES), "a report of exactly 32 MB - sent");
		Files.delete(big);
		Files.delete(dir.toAbsolutePath().getParent().resolve("coverage.json"));
	}

	// ---------------------------------------------------------------- bulk delete

	static void deleteMany()
	{
		final String path = AiMapApi.LEARNED_DELETE_MANY;
		check(refused(post(path, null), null), "delete-many: no body - refused");
		check(refused(post(path, obj()), null), "delete-many: no keys - refused");
		check(refused(post(path, obj("keys", List.of())), null), "delete-many: an empty list - refused");
		check(refused(post(path, obj("keys", "1:2:3")), null), "delete-many: a string, not a list - refused");
		check(refused(post(path, obj("keys", obj("a", "1:2:3"))), null), "delete-many: an object, not a list - refused");
		check(refused(post(path, obj("keys", List.of(1.0))), null), "delete-many: a number in the list - refused");
		check(refused(post(path, obj("keys", List.of("1:2:3", " "))), null), "delete-many: a blank key - refused");
		final List<Object> many = new ArrayList<>();
		for (int i = 0; i <= AiMapApi.DELETE_MANY_MAX; i++)
		{
			many.add(i + ":1:2");
		}
		check(refused(post(path, obj("keys", many)), null), "delete-many: " + many.size() + " keys (over the limit) - refused");
		many.remove(many.size() - 1);
		check(AiMapApi.deleteKeys(obj("keys", many)).size() == AiMapApi.DELETE_MANY_MAX, "delete-many: exactly the limit is taken");
		check(AiMapApi.deleteKeys(obj("keys", List.of("1:2:3", "1:2:3", " 4:5:6 "))).equals(List.of("1:2:3", "4:5:6")), "delete-many: repeats dropped, keys trimmed");
		check(AiMapApi.DELETE_MANY_MAX == 5000, "delete-many limit is 5000");
	}

	// ---------------------------------------------------------------- quest lab command

	static void labCommand()
	{
		final String path = AiMapApi.QUESTLAB_COMMAND;
		for (String sub : List.of("1", "99999", "all", "status", "stop", "end", "clear"))
		{
			check(AiMapApi.labSubOk(sub), "lab sub accepted: " + sub);
		}
		for (String sub : List.of("", "0", "00", "-1", "123456", "12a", "1.5", "delete", "kill", "../1", "all;stop", " all", "ALL", "status status"))
		{
			check(!AiMapApi.labSubOk(sub), "lab sub refused by the white list: \"" + sub + "\"");
		}
		check(refused(post(path, null), AiMapApi.ERR_NOT_OBJECT), "lab command: no body - refused");
		check(refused(post(path, List.of("all")), AiMapApi.ERR_NOT_OBJECT), "lab command: a list body - refused");
		for (Object sub : List.of("delete", "", "../1", "12a", "0", "123456", 5.0, true))
		{
			check(refused(post(path, obj("sub", sub, "rest", "")), null), "lab command: sub " + sub + " refused before AiQuestLab");
		}
		check(refused(post(path, obj("rest", "")), null), "lab command: no sub - refused");
		check(refused(post(path, obj("sub", "status", "rest", 5.0)), null), "lab command: rest not a string - refused");
		check(refused(post(path, obj("sub", "status", "rest", "a\nb")), null), "lab command: rest of two lines - refused");
		check(refused(post(path, obj("sub", "status", "rest", "x".repeat(AiMapApi.LAB_REST_MAX + 1))), null), "lab command: rest too long - refused");
	}

	// ---------------------------------------------------------------- wiring by the text

	static String body(String text, String head)
	{
		final int from = text.indexOf(head);
		if (from < 0)
		{
			return "";
		}
		final int end = text.indexOf("\n\t}", from);
		return end < 0 ? text.substring(from) : text.substring(from, end);
	}

	static void wiring(Path src) throws IOException
	{
		final String map = Files.readString(src.resolve("AiMap.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final String api = Files.readString(src.resolve("AiMapApi.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");

		final String dispatch = body(map, "private static void handle(HttpExchange ex)");
		final int keep = dispatch.indexOf("case \"/api/keepitems\"");
		final int def = dispatch.indexOf("default ->");
		final int apiCall = dispatch.indexOf("AiMapApi.handle(path, post, q, body)");
		final int console = dispatch.indexOf("AiConsole.handle(path, post, q, body)");
		check((keep > 0) && (def > keep) && (apiCall > def) && (console > apiCall), "AiMap: AiMapApi.handle stands in the default of the dispatch, before AiConsole");
		check(dispatch.indexOf("AiMapApi.handle") == dispatch.lastIndexOf("AiMapApi.handle"), "AiMap: one call of AiMapApi.handle");
		check(dispatch.contains("api != null ? api :"), "AiMap: null from AiMapApi goes on as before");
		final int header = dispatch.indexOf("X-AiMap");
		check((header > 0) && (header < def), "AiMap: the X-AiMap check stays before the dispatch");

		final String addEdit = body(map, "private static String addEdit(Object body)");
		check(addEdit.contains("\"wall\"") && addEdit.contains("\"move\""), "AiMap.addEdit knows wall and move");
		check(addEdit.contains("\"road\"") && addEdit.contains("\"block\"") && addEdit.contains("\"reshape\""), "AiMap.addEdit still knows road, block, reshape");
		check(addEdit.contains("pts.size() != 2"), "AiMap.addEdit: move needs exactly 2 points");
		check(addEdit.contains("AiData.getBoolean(body, \"oneway\", false)"), "AiMap.addEdit keeps the oneway of the request");

		final String learned = body(map, "private static String learned()");
		check(learned.contains("AiLearned.key(r)"), "AiMap.learned gives key (AiLearned.key)");
		check(learned.contains("AiLearned.junkWhy(r)") && learned.contains("\\\"junk\\\":") && learned.contains("\\\"why\\\":") && learned.contains("\\\"key\\\":"), "AiMap.learned gives key, junk, why");
		check(learned.contains("\\\"to\\\":") && learned.contains("\\\"pts\\\":[") && learned.contains("\\\"traps\\\":["), "AiMap.learned keeps its old fields");

		check(!api.contains("import org.l2jmobius"), "AiMapApi imports nothing of the core");
		final String handle = body(api, "static String handle(String path, boolean post");
		final int postCheck = handle.indexOf("WRITES.contains(path)");
		final int sw = handle.indexOf("return switch");
		final int rep = handle.indexOf("report(");
		check((postCheck > 0) && (sw > postCheck) && (rep > postCheck), "AiMapApi: POST is checked before any dispatch");
		final String report = body(api, "static String report(String name)");
		check(report.contains("REPORTS.get(name)") && report.contains("reportsDir.resolve(file)") && !report.contains("resolve(name)"), "AiMapApi: the report file is the constant of the white list, not the request text");
		check(api.contains("AiQuestLab.command(null, sub, rest)"), "AiMapApi: the lab command is called without a GM");
		check(api.contains("AiLearned.removeRoutes(keys)") && api.contains("AiLearned.junkCounts()"), "AiMapApi: bulk delete and counts through AiLearned");
	}
}
